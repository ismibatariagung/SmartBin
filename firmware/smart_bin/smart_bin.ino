/*
 * Smart Bin — firmware ESP32
 *
 * Alur:
 *  1. Belum dikonfigurasi  -> buka hotspot "SmartBin-Out-XXXX"/"SmartBin-In-XXXX"
 *     dan tunggu aplikasi mengirim POST http://192.168.4.1/config
 *     body: {"ssid","password","uid","bin_type"}
 *  2. Sudah dikonfigurasi  -> konek WiFi, daftarkan diri ke Firebase:
 *       /trash_bins/{binId}            (data sensor + owner_uid)
 *       /users/{uid}/bin_ids/{binId}   = true
 *  3. Tiap SEND_INTERVAL_MS -> baca sensor, kirim ke /trash_bins/{binId},
 *     catat perubahan status ke /history/{binId}.
 *  4. Jika node bin dihapus dari aplikasi ("Lepas Alat") -> reset konfigurasi
 *     dan kembali ke mode hotspot.
 *
 * Library: Firebase Arduino Client Library for ESP8266 and ESP32 (mobizt) v4.x
 */

#include <WiFi.h>
#include <WebServer.h>
#include <Preferences.h>
#include <Firebase_ESP_Client.h>
#include <time.h>
#include <math.h>
#include "config.h"

// =====================
// OBJEK GLOBAL
// =====================
FirebaseData   fbdo;
FirebaseAuth   fbAuth;
FirebaseConfig fbConfig;
Preferences    prefs;
WebServer      server(80);

const bool IS_OUTDOOR = (strcmp(BIN_TYPE, "outdoor") == 0);

// Didefinisikan sebelum fungsi apa pun: Arduino IDE menyisipkan prototipe
// fungsi otomatis, dan prototipe yang memakai struct ini harus sudah mengenalnya.
struct GasReading { float ppm; int adc; float rsKohm; };

String binId;            // unik per chip, contoh "bin_a1b2c3d4e5f6"
String wifiSsid;
String wifiPass;
String ownerUid;
bool   registered = false;
float  r0Kohm     = 0;

String lastStatus     = "";   // "" = belum diketahui
int    lastValidFill  = 0;
unsigned long lastSendTime = 0;
bool   configReceived = false;

// =====================
// UTIL
// =====================
String binPath()   { return "/trash_bins/" + binId; }
String userPath()  { return "/users/" + ownerUid; }

String makeBinId() {
  uint64_t mac = ESP.getEfuseMac();
  char buf[20];
  snprintf(buf, sizeof(buf), "bin_%04x%08x",
           (uint16_t)(mac >> 32), (uint32_t)(mac & 0xFFFFFFFF));
  return String(buf);
}

String apSsid() {
  String suffix = binId.substring(binId.length() - 4);
  suffix.toUpperCase();
  return String(IS_OUTDOOR ? "SmartBin-Out-" : "SmartBin-In-") + suffix;
}

long nowEpoch() {
  time_t now;
  time(&now);
  return (long)now;
}

// =====================
// PENYIMPANAN KONFIGURASI (NVS)
// =====================
void loadPrefs() {
  wifiSsid   = prefs.getString("ssid", "");
  wifiPass   = prefs.getString("pass", "");
  ownerUid   = prefs.getString("uid", "");
  registered = prefs.getBool("reg", false);
  r0Kohm     = (MQ135_R0_KOHM > 0) ? MQ135_R0_KOHM : prefs.getFloat("r0", 0);
}

// Hapus konfigurasi WiFi/pemilik (nilai kalibrasi R0 tetap disimpan)
void clearConfigAndRestart() {
  prefs.remove("ssid");
  prefs.remove("pass");
  prefs.remove("uid");
  prefs.remove("reg");
  Serial.println("Konfigurasi dihapus. Restart ke mode setup...");
  delay(500);
  ESP.restart();
}

void checkResetButton() {
  pinMode(RESET_BUTTON_PIN, INPUT_PULLUP);
  if (digitalRead(RESET_BUTTON_PIN) != LOW) return;
  Serial.println("Tombol reset ditekan, tahan 5 detik untuk reset...");
  unsigned long start = millis();
  while (digitalRead(RESET_BUTTON_PIN) == LOW) {
    if (millis() - start > 5000) clearConfigAndRestart();
    delay(50);
  }
}

// =====================
// MODE PROVISIONING (HOTSPOT + HTTP)
// =====================
void sendJson(int code, const String& body) {
  server.send(code, "application/json", body);
}

void handleConfig() {
  FirebaseJson json;
  json.setJsonData(server.arg("plain"));
  FirebaseJsonData r;

  String ssid, pass, uid;
  if (json.get(r, "ssid"))     ssid = r.stringValue;
  if (json.get(r, "password")) pass = r.stringValue;
  if (json.get(r, "uid"))      uid  = r.stringValue;
  ssid.trim();
  uid.trim();

  if (ssid.isEmpty() || uid.isEmpty()) {
    sendJson(400, "{\"status\":\"error\",\"message\":\"ssid dan uid wajib diisi\"}");
    return;
  }

  prefs.putString("ssid", ssid);
  prefs.putString("pass", pass);
  prefs.putString("uid",  uid);
  prefs.putBool("reg", false);   // daftar ulang ke akun (bisa jadi akun baru)

  sendJson(200, "{\"status\":\"ok\",\"bin_id\":\"" + binId +
                "\",\"bin_type\":\"" + String(BIN_TYPE) + "\"}");
  Serial.println("Konfigurasi diterima untuk SSID: " + ssid);
  configReceived = true;
}

void handleInfo() {
  sendJson(200, "{\"bin_id\":\"" + binId + "\",\"bin_type\":\"" + String(BIN_TYPE) + "\"}");
}

// timeoutMs = 0 -> tunggu selamanya
void runProvisioningPortal(unsigned long timeoutMs) {
  WiFi.disconnect(true);
  WiFi.mode(WIFI_AP);
  WiFi.softAP(apSsid().c_str(), AP_PASSWORD);   // IP default 192.168.4.1

  server.on("/config", HTTP_POST, handleConfig);
  server.on("/info",   HTTP_GET,  handleInfo);
  server.onNotFound([]() { sendJson(404, "{\"status\":\"not_found\"}"); });
  server.begin();

  Serial.println("Mode setup. Hotspot: " + apSsid() + " | IP: " + WiFi.softAPIP().toString());

  unsigned long start = millis();
  while (timeoutMs == 0 || millis() - start < timeoutMs) {
    server.handleClient();
    if (configReceived) {
      delay(1500);          // beri waktu respons HTTP terkirim
      ESP.restart();
    }
    delay(2);
  }
  Serial.println("Timeout mode setup, mencoba ulang WiFi...");
  ESP.restart();
}

// =====================
// WIFI, WAKTU, FIREBASE
// =====================
bool connectWiFi(unsigned long timeoutMs) {
  WiFi.mode(WIFI_STA);
  WiFi.setAutoReconnect(true);
  WiFi.begin(wifiSsid.c_str(), wifiPass.c_str());
  Serial.print("Menghubungkan ke " + wifiSsid);
  unsigned long start = millis();
  while (WiFi.status() != WL_CONNECTED) {
    if (millis() - start > timeoutMs) { Serial.println(" gagal."); return false; }
    delay(500);
    Serial.print(".");
  }
  Serial.println("\nWiFi terhubung: " + WiFi.localIP().toString());
  return true;
}

bool syncTime() {
  configTime(7 * 3600, 0, "pool.ntp.org", "time.google.com");   // WIB
  Serial.print("Sinkronisasi waktu");
  unsigned long start = millis();
  while (nowEpoch() < 1700000000L) {
    if (millis() - start > 20000) { Serial.println(" gagal."); return false; }
    delay(500);
    Serial.print(".");
  }
  Serial.println(" OK.");
  return true;
}

void initFirebase() {
  fbConfig.database_url = FIREBASE_HOST;
  fbConfig.signer.tokens.legacy_token = FIREBASE_AUTH;
  Firebase.reconnectWiFi(true);
  Firebase.begin(&fbConfig, &fbAuth);
  Serial.println("Firebase siap. Bin ID: " + binId);
}

String readString(const String& path) {
  if (Firebase.RTDB.getString(&fbdo, path)) return fbdo.to<String>();
  return "";
}

// 1 = ada, 0 = tidak ada, -1 = error jaringan (tidak bisa dipastikan)
int nodeExists(const String& path) {
  if (Firebase.RTDB.get(&fbdo, path)) {
    return (fbdo.dataType() == "null") ? 0 : 1;
  }
  if (fbdo.errorReason().indexOf("not exist") >= 0) return 0;
  return -1;
}

// =====================
// REGISTRASI ALAT KE AKUN
// =====================
bool registerDevice() {
  Serial.println("Mendaftarkan alat ke akun " + ownerUid + "...");

  // Jika alat sebelumnya milik akun lain, lepaskan dari akun lama
  String prevOwner = readString(binPath() + "/owner_uid");
  if (prevOwner.length() > 0 && prevOwner != ownerUid) {
    Firebase.RTDB.deleteNode(&fbdo, "/users/" + prevOwner + "/bin_ids/" + binId);
    Firebase.RTDB.deleteNode(&fbdo, "/history/" + binId);
  }

  // Salin profil pemilik agar petugas bisa melihat nama & lokasi
  String ownerName = readString(userPath() + "/owner_name");
  if (ownerName.isEmpty()) ownerName = readString(userPath() + "/name");
  String location  = readString(userPath() + "/location");
  String house     = readString(userPath() + "/house_number");

  FirebaseJson bin;
  bin.set("owner_uid",    ownerUid);
  bin.set("owner_name",   ownerName);
  bin.set("location",     location);
  bin.set("house_number", house);
  bin.set("type",         BIN_TYPE);
  bin.set("lat",          0);
  bin.set("lng",          0);
  bin.set("gas_ppm",      0);
  bin.set("adc_value",    0);
  bin.set("distance_cm",  0);
  bin.set("fill_percent", 0);
  bin.set("status",       "AMAN");
  bin.set("last_updated", (int)nowEpoch());

  if (!Firebase.RTDB.setJSON(&fbdo, binPath(), &bin)) {
    Serial.println("Gagal membuat node bin: " + fbdo.errorReason());
    return false;
  }
  if (!Firebase.RTDB.setBool(&fbdo, userPath() + "/bin_ids/" + binId, true)) {
    Serial.println("Gagal menautkan bin ke user: " + fbdo.errorReason());
    return false;
  }

  registered = true;
  prefs.putBool("reg", true);
  lastStatus = "AMAN";
  Serial.println("Registrasi berhasil.");
  return true;
}

// Dipanggil jika pemilik menekan "Lepas Alat" di aplikasi
void handleRemovedFromApp() {
  Serial.println("Alat dilepas dari aplikasi.");
  Firebase.RTDB.deleteNode(&fbdo, binPath());   // bersihkan sisa data bila ada
  clearConfigAndRestart();
}

// =====================
// SENSOR MQ-135
// =====================
GasReading readGas() {
  const int N = 10;
  long adcSum = 0;
  long mvSum  = 0;
  for (int i = 0; i < N; i++) {
    adcSum += analogRead(MQ135_PIN);
    mvSum  += analogReadMilliVolts(MQ135_PIN);
    delay(10);
  }
  GasReading g;
  g.adc = adcSum / N;

  float vPin = (mvSum / (float)N) / 1000.0;
  float vOut = vPin * MQ135_DIVIDER_RATIO;          // tegangan asli keluaran modul
  if (vOut < 0.01) { g.rsKohm = 0; g.ppm = 0; return g; }

  g.rsKohm = MQ135_RL_KOHM * (MQ135_VCC - vOut) / vOut;
  if (r0Kohm <= 0 || g.rsKohm <= 0) { g.ppm = 0; return g; }

  float ratio = g.rsKohm / r0Kohm;
  g.ppm = MQ135_CURVE_A * pow(ratio, MQ135_CURVE_B);
  if (isnan(g.ppm) || isinf(g.ppm)) g.ppm = 0;
  return g;
}

void calibrateIfNeeded() {
  if (r0Kohm > 0) {
    Serial.println("R0 MQ-135 = " + String(r0Kohm, 2) + " kOhm");
    return;
  }
  Serial.println("Kalibrasi MQ-135: pastikan sensor di udara bersih. Pemanasan...");
  delay(MQ135_WARMUP_MS);

  float sum = 0;
  int ok = 0;
  for (int i = 0; i < 50; i++) {
    GasReading g = readGas();
    if (g.rsKohm > 0) { sum += g.rsKohm; ok++; }
    delay(100);
  }
  if (ok == 0) {
    Serial.println("Kalibrasi gagal: tidak ada sinyal dari MQ-135. Cek kabel.");
    return;
  }
  r0Kohm = (sum / ok) / MQ135_CLEAN_AIR_RATIO;
  prefs.putFloat("r0", r0Kohm);
  Serial.println("Kalibrasi selesai. R0 = " + String(r0Kohm, 2) + " kOhm");
}

// =====================
// SENSOR ULTRASONIK
// =====================
float readDistanceOnce() {
  digitalWrite(TRIG_PIN, LOW);
  delayMicroseconds(2);
  digitalWrite(TRIG_PIN, HIGH);
  delayMicroseconds(10);
  digitalWrite(TRIG_PIN, LOW);
  long duration = pulseIn(ECHO_PIN, HIGH, 30000);   // timeout 30 ms
  return duration * 0.0343 / 2.0;
}

// Median 5 sampel; 0 = tidak valid
float readDistanceCM() {
  float s[5];
  for (int i = 0; i < 5; i++) { s[i] = readDistanceOnce(); delay(60); }
  for (int i = 1; i < 5; i++) {               // insertion sort
    float k = s[i]; int j = i - 1;
    while (j >= 0 && s[j] > k) { s[j + 1] = s[j]; j--; }
    s[j + 1] = k;
  }
  float d = s[2];
  if (d < 2 || d > 400) return 0;
  return d;
}

int calcFillPercent(float distanceCm) {
  // Jarak tidak valid (mis. sampah menempel sensor) -> pakai nilai valid terakhir
  if (distanceCm <= 0) return lastValidFill;
  float filled = BIN_HEIGHT_CM - distanceCm;
  if (filled < 0) filled = 0;
  int percent = (int)((filled / BIN_HEIGHT_CM) * 100);
  if (percent > 100) percent = 100;
  lastValidFill = percent;
  return percent;
}

// =====================
// STATUS & CATATAN
// =====================
String getStatus(float ppm, int fill) {
  bool gasDanger  = ppm > GAS_WARN;
  bool gasWarn    = ppm > GAS_SAFE;
  bool fillDanger = IS_OUTDOOR && fill >= FILL_DANGER;
  bool fillWarn   = IS_OUTDOOR && fill >= FILL_WARN;

  if (gasDanger || fillDanger) return "BERBAHAYA";
  if (gasWarn   || fillWarn)   return "WASPADA";
  return "AMAN";
}

String buildNote(const String& status, float ppm, int fill) {
  String fillTxt = String(fill) + "%";
  if (status == "BERBAHAYA") {
    bool gas = ppm > GAS_WARN;
    bool vol = IS_OUTDOOR && fill >= FILL_DANGER;
    if (gas && vol) return "Gas berbahaya & volume kritis (" + fillTxt + ")";
    if (vol)        return "Volume sampah kritis (" + fillTxt + ")";
    return "Gas melebihi ambang batas berbahaya (>" + String(GAS_WARN, 0) + " ppm)";
  }
  if (status == "WASPADA") {
    bool gas = ppm > GAS_SAFE;
    bool vol = IS_OUTDOOR && fill >= FILL_WARN;
    if (gas && vol) return "Gas meningkat & sampah hampir penuh (" + fillTxt + ")";
    if (vol)        return "Sampah hampir penuh (" + fillTxt + ")";
    return "Gas memasuki zona waspada (" + String(GAS_SAFE, 0) + "-" + String(GAS_WARN, 0) + " ppm)";
  }
  return "Status kembali aman";
}

// =====================
// KIRIM DATA
// =====================
void sendReading(const GasReading& gas, float distance, int fill, const String& status) {
  long ts = nowEpoch();

  FirebaseJson data;
  data.set("gas_ppm",      gas.ppm);
  data.set("adc_value",    gas.adc);
  data.set("distance_cm",  distance);
  data.set("fill_percent", fill);
  data.set("status",       status);
  data.set("type",         BIN_TYPE);
  data.set("last_updated", (int)ts);

  if (!Firebase.RTDB.updateNode(&fbdo, binPath(), &data)) {
    Serial.println("Gagal kirim data: " + fbdo.errorReason());
    return;
  }

  // Riwayat dicatat oleh alat, jadi tetap tercatat walau aplikasi tertutup
  if (lastStatus.length() > 0 && status != lastStatus) {
    FirebaseJson entry;
    entry.set("status",       status);
    entry.set("gas_ppm",      gas.ppm);
    entry.set("timestamp",    (int)ts);
    entry.set("note",         buildNote(status, gas.ppm, fill));
    entry.set("bin_type",     BIN_TYPE);
    entry.set("fill_percent", fill);
    entry.set("distance_cm",  distance);
    if (!Firebase.RTDB.pushJSON(&fbdo, "/history/" + binId, &entry)) {
      Serial.println("Gagal catat riwayat: " + fbdo.errorReason());
      return;   // coba lagi di siklus berikutnya
    }
  }
  lastStatus = status;

  Serial.printf("[%s] Gas: %.2f ppm (ADC %d) | Jarak: %.1f cm | Isi: %d%%\n",
                status.c_str(), gas.ppm, gas.adc, distance, fill);
}

// =====================
// BUZZER
// =====================
void handleBuzzer(const String& status) {
  if (status == "BERBAHAYA") {
    for (int i = 0; i < 3; i++) {
      digitalWrite(BUZZER_PIN, HIGH); delay(200);
      digitalWrite(BUZZER_PIN, LOW);  delay(150);
    }
  } else {
    digitalWrite(BUZZER_PIN, LOW);
  }
}

// =====================
// SETUP
// =====================
void setup() {
  Serial.begin(115200);
  delay(200);

  pinMode(TRIG_PIN, OUTPUT);
  pinMode(ECHO_PIN, INPUT);
  pinMode(BUZZER_PIN, OUTPUT);
  digitalWrite(BUZZER_PIN, LOW);
  analogReadResolution(12);
  analogSetPinAttenuation(MQ135_PIN, ADC_11db);

  binId = makeBinId();
  prefs.begin("smartbin", false);
  checkResetButton();
  loadPrefs();

  Serial.println("\n=== Smart Bin " + String(BIN_TYPE) + " | " + binId + " ===");

  if (wifiSsid.isEmpty()) runProvisioningPortal(0);              // belum dikonfigurasi
  if (!connectWiFi(WIFI_CONNECT_TIMEOUT_MS)) runProvisioningPortal(PORTAL_TIMEOUT_MS);
  if (!syncTime()) ESP.restart();

  initFirebase();
  calibrateIfNeeded();

  if (!registered) {
    registerDevice();       // jika gagal, dicoba lagi di loop()
  } else {
    lastStatus = readString(binPath() + "/status");
  }
}

// =====================
// LOOP
// =====================
void loop() {
  if (millis() - lastSendTime < SEND_INTERVAL_MS && lastSendTime != 0) return;
  lastSendTime = millis();

  if (WiFi.status() != WL_CONNECTED || !Firebase.ready()) {
    Serial.println("Menunggu koneksi...");
    return;
  }

  if (!registered) {
    if (!registerDevice()) return;
  } else if (nodeExists(binPath() + "/owner_uid") == 0) {
    handleRemovedFromApp();
    return;
  }

  GasReading gas = readGas();
  float distance = IS_OUTDOOR ? readDistanceCM() : 0;
  int   fill     = IS_OUTDOOR ? calcFillPercent(distance) : 0;
  String status  = getStatus(gas.ppm, fill);

  handleBuzzer(status);
  sendReading(gas, distance, fill, status);
}
