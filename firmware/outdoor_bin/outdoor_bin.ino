/*
 * Smart Bin OUTDOOR — ESP32 + MQ-135 + HC-SR04
 *
 * State machine:
 *   WAITING_CONFIG  -> hotspot "SmartBin-Out-XXXXXX", tunggu POST /config dari aplikasi
 *   CONNECTING_WIFI -> konek ke WiFi rumah (konfigurasi disimpan hanya jika berhasil)
 *   REGISTERING     -> daftarkan bin ke /trash_bins/{binID} & /users/{uid}/bin_ids
 *   WARMUP          -> pemanasan MQ-135 2 menit + kalibrasi baseline ADC
 *   MONITORING      -> kirim data tiap 30 detik, catat riwayat saat status berubah
 *
 * Library: Firebase Arduino Client Library for ESP8266 and ESP32 (Mobizt) v4.x,
 *          ArduinoJson v6/v7
 */

#include <WiFi.h>
#include <WebServer.h>
#include <Preferences.h>
#include <Firebase_ESP_Client.h>
#include <time.h>
#include <ArduinoJson.h>
#include "config_outdoor.h"

#define BIN_TYPE "outdoor"

// ============================================================
//  OBJEK GLOBAL
// ============================================================
FirebaseData    fbdo;
FirebaseAuth    firebaseAuth;
FirebaseConfig  firebaseConfig;
WebServer       server(80);
Preferences     prefs;

// ============================================================
//  STATE MACHINE
// ============================================================
enum State { WAITING_CONFIG, CONNECTING_WIFI, REGISTERING, WARMUP, MONITORING };
State currentState = WAITING_CONFIG;

// ============================================================
//  VARIABEL GLOBAL
// ============================================================
String              savedSSID       = "";
String              savedPassword   = "";
String              ownerUID        = "";
String              binID           = "";
float               cleanADC        = ADC_CLEAN;
String              currentStatus   = "";      // "" = belum diketahui (tidak dicatat ke riwayat)
const unsigned long SEND_INTERVAL   = 30000UL;
const unsigned long WARMUP_MS       = 120000UL;
const unsigned long PORTAL_RETRY_MS = 180000UL; // hotspot cadangan saat WiFi tersimpan gagal
unsigned long       lastSendTime    = 0;
unsigned long       warmupStartTime = 0;
unsigned long       portalDeadline  = 0;       // 0 = tunggu tanpa batas
bool                configReceived  = false;
bool                serverRunning   = false;
bool                buzzerState     = false;
unsigned long       lastBuzzerToggle = 0;

// ============================================================
//  GENERATE BIN ID — dari 3 byte terakhir MAC (format bin_out_XXXXXX)
// ============================================================
String generateBinID() {
  WiFi.mode(WIFI_STA);
  delay(100);
  uint8_t mac[6];
  WiFi.macAddress(mac);
  WiFi.mode(WIFI_OFF);
  delay(300);
  char id[25];
  sprintf(id, "bin_out_%02X%02X%02X", mac[3], mac[4], mac[5]);
  return String(id);
}

String binPath() { return "/trash_bins/" + binID; }

// ============================================================
//  BUZZER (non-blocking, opsional pada outdoor)
//  WASPADA: bunyi pendek tiap 2 detik | BERBAHAYA: toggle tiap 500 ms
// ============================================================
void handleBuzzer() {
#ifdef BUZZER_PIN
  unsigned long now = millis();
  if (currentStatus == "BERBAHAYA") {
    if (now - lastBuzzerToggle >= 500) {
      buzzerState = !buzzerState;
      digitalWrite(BUZZER_PIN, buzzerState);
      lastBuzzerToggle = now;
    }
  } else if (currentStatus == "WASPADA") {
    if (now - lastBuzzerToggle >= 2000) {
      digitalWrite(BUZZER_PIN, HIGH); delay(100);
      digitalWrite(BUZZER_PIN, LOW);
      lastBuzzerToggle = now;
    }
  } else {
    digitalWrite(BUZZER_PIN, LOW);
    buzzerState = false;
  }
#endif
}

// ============================================================
//  KONFIGURASI TERSIMPAN (NVS / Preferences)
// ============================================================
void clearConfigAndRestart(const String& reason) {
  Serial.println(reason + " — konfigurasi dihapus, kembali ke mode setup.");
  prefs.begin("smartbin", false);
  prefs.clear();
  prefs.end();
  delay(500);
  ESP.restart();
}

// ============================================================
//  WEB SERVER (mode hotspot)
// ============================================================
void stopServer() {
  if (serverRunning) {
    server.stop();
    serverRunning = false;
    delay(200);
  }
}

void handleConfig();
void handleStatus();
void handleReset();

void startServer() {
  stopServer();
  server.on("/config", HTTP_POST, handleConfig);
  server.on("/status", HTTP_GET,  handleStatus);
  server.on("/reset",  HTTP_POST, handleReset);
  server.begin();
  serverRunning = true;
}

// Matikan WiFi sepenuhnya — mencegah error netstack saat ganti mode AP <-> STA
void wifiOff() {
  stopServer();
  WiFi.softAPdisconnect(true);
  WiFi.disconnect(true, true);
  WiFi.mode(WIFI_OFF);
  delay(1000);
}

void startAP() {
  wifiOff();
  WiFi.mode(WIFI_AP);
  delay(500);
  String apName = "SmartBin-Out-" + binID.substring(8);   // bin_out_2BB2D8 -> 2BB2D8
  WiFi.softAP(apName.c_str(), AP_PASSWORD);
  delay(500);
  Serial.println("Hotspot aktif : " + apName);
  Serial.println("IP            : " + WiFi.softAPIP().toString());
  startServer();
  Serial.println("Web server aktif, menunggu konfigurasi...");
}

void handleConfig() {
  String body = server.arg("plain");
  StaticJsonDocument<384> doc;
  if (deserializeJson(doc, body)) {
    server.send(400, "application/json",
      "{\"status\":\"error\",\"message\":\"JSON tidak valid\"}");
    return;
  }
  String ssid = doc["ssid"] | "";
  String uid  = doc["uid"]  | "";
  if (ssid.isEmpty() || uid.isEmpty()) {
    server.send(400, "application/json",
      "{\"status\":\"error\",\"message\":\"Field ssid dan uid wajib diisi\"}");
    return;
  }

  savedSSID      = ssid;
  savedPassword  = doc["password"] | "";
  ownerUID       = uid;
  configReceived = true;
  Serial.println("Config diterima untuk SSID: " + savedSSID);   // password tidak dicetak

  // bin_id dikirim balik agar aplikasi tahu alat mana yang ditunggu online
  server.send(200, "application/json",
    "{\"status\":\"ok\",\"bin_id\":\"" + binID + "\",\"bin_type\":\"" BIN_TYPE "\"}");

  delay(500);   // beri waktu respons sampai ke aplikasi
  currentState = CONNECTING_WIFI;
}

void handleStatus() {
  server.send(200, "application/json",
    "{\"state\":" + String(currentState) + ",\"bin_id\":\"" + binID +
    "\",\"status\":\"" + currentStatus + "\"}");
}

void handleReset() {
  server.send(200, "text/plain", "Reset OK, restart...");
  delay(500);
  clearConfigAndRestart("Reset via HTTP");
}

// ============================================================
//  SENSOR — MQ-135
// ============================================================
float readAvgADC(int samples = 10) {
  long sum = 0;
  for (int i = 0; i < samples; i++) {
    sum += analogRead(MQ135_PIN);
    delay(10);
  }
  return sum / (float)samples;
}

// Estimasi ppm linear: baseline = 0 ppm, ADC_DANGER = 10 ppm
float adcToPPM(float adc) {
  if (adc <= cleanADC) return 0.0f;
  return constrain(((adc - cleanADC) / (float)(ADC_DANGER - cleanADC)) * 10.0f, 0.0f, 500.0f);
}

// ============================================================
//  SENSOR — HC-SR04
// ============================================================
float readDistanceCM() {
  digitalWrite(TRIG_PIN, LOW);
  delayMicroseconds(4);
  digitalWrite(TRIG_PIN, HIGH);
  delayMicroseconds(10);
  digitalWrite(TRIG_PIN, LOW);
  long duration = pulseIn(ECHO_PIN, HIGH, 30000UL);
  if (duration == 0) return -1.0f;
  float dist = duration * 0.034f / 2.0f;
  return (dist >= 2.0f && dist <= 400.0f) ? dist : -1.0f;
}

int calcFillPercent(float distCm) {
  if (distCm < 0) return -1;
  float filled = BIN_HEIGHT_CM - distCm;
  if (filled < 0) filled = 0;
  return (int)constrain((filled / BIN_HEIGHT_CM) * 100.0f, 0.0f, 100.0f);
}

// ============================================================
//  STATUS & CATATAN RIWAYAT
// ============================================================
String getStatus(float adc, int fill) {
  if (adc >= ADC_DANGER || (fill >= 0 && fill >= FILL_DANGER)) return "BERBAHAYA";
  if (adc >= ADC_WARN   || (fill >= 0 && fill >= FILL_WARN))   return "WASPADA";
  return "AMAN";
}

String buildNote(const String& status, float adc, int fill) {
  String fillTxt = String(fill) + "%";
  if (status == "BERBAHAYA") {
    bool gas = adc >= ADC_DANGER;
    bool vol = fill >= FILL_DANGER;
    if (gas && vol) return "Gas berbahaya & volume kritis (" + fillTxt + ")";
    if (vol)        return "Volume sampah kritis (" + fillTxt + "), segera angkut";
    return "Gas melebihi ambang batas berbahaya (>10 ppm)";
  }
  if (status == "WASPADA") {
    bool gas = adc >= ADC_WARN;
    bool vol = fill >= FILL_WARN;
    if (gas && vol) return "Gas meningkat & sampah hampir penuh (" + fillTxt + ")";
    if (vol)        return "Sampah hampir penuh (" + fillTxt + ")";
    return "Gas memasuki zona waspada (5-10 ppm)";
  }
  return "Status kembali aman";
}

// ============================================================
//  NTP & FIREBASE
// ============================================================
void syncNTP() {
  configTime(7 * 3600, 0, "pool.ntp.org", "time.nist.gov");
  struct tm ti;
  Serial.print("Sinkronisasi NTP");
  for (int i = 0; i < 20 && !getLocalTime(&ti); i++) {
    delay(500); Serial.print(".");
  }
  Serial.println(getLocalTime(&ti) ? " OK" : " GAGAL (lanjut tanpa NTP)");
}

long nowEpoch() { time_t now; time(&now); return (long)now; }

void initFirebase() {
  firebaseConfig.database_url               = FIREBASE_HOST;
  firebaseConfig.signer.tokens.legacy_token = FIREBASE_AUTH;
  Firebase.begin(&firebaseConfig, &firebaseAuth);
  Firebase.reconnectWiFi(true);
  Serial.print("Menunggu Firebase siap");
  for (int i = 0; i < 40 && !Firebase.ready(); i++) {
    delay(500); Serial.print(".");
  }
  if (Firebase.ready()) {
    Serial.println(" OK");
  } else {
    Serial.println(" TIMEOUT — restart");
    ESP.restart();
  }
}

String readString(const String& path) {
  if (Firebase.RTDB.getString(&fbdo, path)) return fbdo.to<String>();
  return "";
}

// 1 = ada, 0 = tidak ada, -1 = tidak bisa dipastikan (error jaringan)
int nodeExists(const String& path) {
  if (Firebase.RTDB.get(&fbdo, path)) return (fbdo.dataType() == "null") ? 0 : 1;
  if (fbdo.errorReason().indexOf("not exist") >= 0) return 0;
  return -1;
}

// ============================================================
//  REGISTRASI BIN
//  Hanya dilakukan sekali per pemilik (bukan setiap boot) agar data
//  nama/lokasi tidak tertimpa dan alat yang sudah dilepas tidak muncul lagi.
// ============================================================
void startWarmup() {
  currentState    = WARMUP;
  warmupStartTime = millis();
  Serial.println("Warm-up sensor dimulai (2 menit)...");
}

void registerBinToFirebase() {
  prefs.begin("smartbin", true);
  String registeredUID = prefs.getString("reg_uid", "");
  prefs.end();

  // Sudah terdaftar ke pemilik ini: pastikan belum dilepas saat alat mati
  if (registeredUID == ownerUID) {
    int exists = nodeExists(binPath() + "/owner_uid");
    if (exists == 0) clearConfigAndRestart("Alat sudah dilepas dari aplikasi");
    currentStatus = readString(binPath() + "/status");
    Serial.println("Bin sudah terdaftar: " + binID);
    startWarmup();
    return;
  }

  Serial.println("Mendaftarkan bin ke Firebase...");
  String userBase = "/users/" + ownerUID;

  for (int attempt = 1; attempt <= 5; attempt++) {
    Serial.printf("Percobaan %d/5...\n", attempt);

    // Jika alat sebelumnya milik akun lain, lepaskan dari akun lama
    String prevOwner = readString(binPath() + "/owner_uid");
    if (prevOwner.length() > 0 && prevOwner != ownerUID) {
      Firebase.RTDB.deleteNode(&fbdo, "/users/" + prevOwner + "/bin_ids/" + binID);
      Firebase.RTDB.deleteNode(&fbdo, "/history/" + binID);
    }

    // Salin profil pemilik agar petugas langsung melihat nama & lokasi
    String ownerName = readString(userBase + "/owner_name");
    if (ownerName.isEmpty()) ownerName = readString(userBase + "/name");
    String location = readString(userBase + "/location");
    String house    = readString(userBase + "/house_number");

    FirebaseJson json;
    json.set("owner_uid",     ownerUID);
    json.set("type",          BIN_TYPE);
    json.set("owner_name",    ownerName.isEmpty() ? "-" : ownerName);
    json.set("location",      location.isEmpty()  ? "-" : location);
    json.set("house_number",  house.isEmpty()     ? "-" : house);
    json.set("gas_ppm",       0.0);
    json.set("adc_value",     0);
    json.set("distance_cm",   0.0);
    json.set("fill_percent",  0);
    json.set("status",        "AMAN");
    json.set("last_updated",  (int)nowEpoch());   // aplikasi memakai ini untuk tahu alat sudah online
    json.set("is_configured", true);

    if (!Firebase.RTDB.setJSON(&fbdo, binPath(), &json)) {
      Serial.println("Gagal: " + fbdo.errorReason());
      delay(2000); continue;
    }
    if (!Firebase.RTDB.setBool(&fbdo, userBase + "/bin_ids/" + binID, true)) {
      Serial.println("Gagal bin_ids: " + fbdo.errorReason());
      delay(2000); continue;
    }

    prefs.begin("smartbin", false);
    prefs.putString("reg_uid", ownerUID);
    prefs.end();

    currentStatus = "AMAN";
    Serial.println("Bin terdaftar: " + binID);
    startWarmup();
    return;
  }

  Serial.println("Gagal 5x, restart...");
  delay(3000);
  ESP.restart();
}

// ============================================================
//  KIRIM DATA SENSOR
// ============================================================
void saveHistory(float ppm, float adc, int fill, float distance, const String& status, long ts) {
  FirebaseJson entry;
  entry.set("status",       status);
  entry.set("gas_ppm",      ppm);
  entry.set("timestamp",    (int)ts);            // epoch DETIK (aplikasi mengalikan 1000)
  entry.set("note",         buildNote(status, adc, fill));
  entry.set("bin_type",     BIN_TYPE);
  entry.set("fill_percent", fill < 0 ? 0 : fill);
  entry.set("distance_cm",  distance < 0 ? 0.0f : distance);

  if (Firebase.RTDB.pushJSON(&fbdo, "/history/" + binID, &entry)) {
    Serial.println("History tersimpan: " + status);
  } else {
    Serial.println("History gagal: " + fbdo.errorReason());
  }
}

void sendSensorData() {
  // Alat dilepas dari aplikasi ("Lepas Alat") -> kembali ke mode setup
  if (nodeExists(binPath() + "/owner_uid") == 0) {
    Firebase.RTDB.deleteNode(&fbdo, binPath());   // bersihkan sisa data bila ada
    clearConfigAndRestart("Alat dilepas dari aplikasi");
  }

  float  adc      = readAvgADC();
  float  ppm      = adcToPPM(adc);
  float  distance = readDistanceCM();
  int    fill     = calcFillPercent(distance);
  String status   = getStatus(adc, fill);
  long   ts       = nowEpoch();

  Serial.printf("ADC:%.0f | PPM:%.2f | Jarak:%.1fcm | Fill:%d%% | %s\n",
                adc, ppm, distance, fill, status.c_str());

  FirebaseJson data;
  data.set("gas_ppm",      ppm);
  data.set("adc_value",    (int)adc);
  data.set("distance_cm",  distance < 0 ? 0.0f : distance);
  if (fill >= 0) data.set("fill_percent", fill);   // jarak tidak valid: pertahankan nilai lama
  data.set("status",       status);
  data.set("last_updated", (int)ts);

  // Kirim data utama, retry sekali jika koneksi SSL terputus
  bool ok = Firebase.RTDB.updateNode(&fbdo, binPath(), &data);
  if (!ok) {
    Serial.println("Retry setelah SSL drop...");
    fbdo.clear();
    delay(1000);
    ok = Firebase.RTDB.updateNode(&fbdo, binPath(), &data);
  }
  Serial.println(ok ? "Data terkirim" : "Gagal: " + fbdo.errorReason());
  if (!ok) return;   // status lama dipertahankan, perubahan dicatat di siklus berikutnya

  // Catat setiap perubahan status (termasuk kembali AMAN)
  if (currentStatus.length() > 0 && status != currentStatus) {
    saveHistory(ppm, adc, fill, distance, status, ts);
  }
  currentStatus = status;
}

// ============================================================
//  SETUP
// ============================================================
void setup() {
  Serial.begin(115200);
  delay(500);
  Serial.println("\n=== Smart Bin OUTDOOR ===");

  pinMode(TRIG_PIN, OUTPUT);
  pinMode(ECHO_PIN, INPUT);
  pinMode(MQ135_PIN, INPUT);
#ifdef BUZZER_PIN
  pinMode(BUZZER_PIN, OUTPUT);
  digitalWrite(BUZZER_PIN, LOW);
#endif

  WiFi.persistent(false);
  WiFi.mode(WIFI_OFF);
  delay(500);

  binID = generateBinID();
  Serial.println("Bin ID: " + binID);

  prefs.begin("smartbin", true);
  if (prefs.getBool("configured", false)) {
    savedSSID     = prefs.getString("ssid",     "");
    savedPassword = prefs.getString("password", "");
    ownerUID      = prefs.getString("uid",      "");
    Serial.println("Konfigurasi ditemukan: " + savedSSID);
    currentState = CONNECTING_WIFI;
  }
  prefs.end();

  if (currentState == WAITING_CONFIG) startAP();
}

// ============================================================
//  LOOP
// ============================================================
void loop() {
  switch (currentState) {

    case WAITING_CONFIG:
      server.handleClient();
      // Hotspot cadangan habis waktunya -> coba lagi WiFi tersimpan
      if (portalDeadline != 0 && millis() > portalDeadline) {
        Serial.println("Tidak ada konfigurasi baru, mencoba WiFi tersimpan lagi...");
        ESP.restart();
      }
      break;

    case CONNECTING_WIFI: {
      Serial.println("\n[STATE] CONNECTING_WIFI");
      wifiOff();
      WiFi.persistent(false);
      WiFi.mode(WIFI_STA);
      WiFi.setAutoReconnect(false);
      delay(500);

      WiFi.begin(savedSSID.c_str(), savedPassword.c_str());
      Serial.print("Konek ke: " + savedSSID);
      int retry = 0;
      while (WiFi.status() != WL_CONNECTED && retry < 40) {
        delay(500); Serial.print("."); retry++;
      }

      if (WiFi.status() == WL_CONNECTED) {
        Serial.println("\nWiFi OK: " + WiFi.localIP().toString());

        // Simpan konfigurasi HANYA setelah berhasil konek
        if (configReceived) {
          prefs.begin("smartbin", false);
          prefs.putString("ssid",     savedSSID);
          prefs.putString("password", savedPassword);
          prefs.putString("uid",      ownerUID);
          prefs.putBool("configured", true);
          prefs.end();
          configReceived = false;
          Serial.println("Konfigurasi disimpan");
        }

        syncNTP();
        initFirebase();
        currentState = REGISTERING;

      } else {
        Serial.println("\nGagal konek WiFi.");
        if (configReceived) {
          // Konfigurasi baru salah (mis. password) — jangan disimpan, kembali ke hotspot
          configReceived = false;
          Serial.println("Kembali ke mode provisioning...");
          portalDeadline = 0;
        } else {
          // WiFi tersimpan gagal (router mati / password berubah):
          // buka hotspot 3 menit untuk konfigurasi ulang, lalu coba lagi
          Serial.println("Hotspot cadangan dibuka selama 3 menit...");
          portalDeadline = millis() + PORTAL_RETRY_MS;
        }
        startAP();
        currentState = WAITING_CONFIG;
      }
      break;
    }

    case REGISTERING:
      registerBinToFirebase();
      break;

    case WARMUP: {
      static unsigned long lastPrint = 0;
      unsigned long elapsed   = millis() - warmupStartTime;
      unsigned long remaining = (WARMUP_MS > elapsed) ? (WARMUP_MS - elapsed) / 1000 : 0;
      if (millis() - lastPrint >= 1000) {
        lastPrint = millis();
        Serial.printf("  Warm-up: %lu detik lagi...\r", remaining);
      }
      if (elapsed >= WARMUP_MS) {
        Serial.println("\nKalibrasi baseline...");
        float baseline = readAvgADC(50);
        // Baseline di atas ambang WASPADA berarti udara tidak bersih saat kalibrasi
        cleanADC = (baseline < ADC_WARN) ? baseline : ADC_CLEAN;
        Serial.printf("Baseline ADC: %.0f (dipakai: %.0f)\n", baseline, cleanADC);
        Serial.println("Monitoring dimulai!");
        lastSendTime = millis() - SEND_INTERVAL;   // kirim data pertama segera
        currentState = MONITORING;
      }
      break;
    }

    case MONITORING: {
      if (WiFi.status() != WL_CONNECTED) {
        Serial.println("WiFi terputus, reconnect...");
        WiFi.reconnect();
        int r = 0;
        while (WiFi.status() != WL_CONNECTED && r < 20) { delay(500); r++; }
        if (WiFi.status() != WL_CONNECTED) ESP.restart();
        Serial.println("WiFi kembali terhubung.");
      }
      if (!Firebase.ready()) {
        Serial.println("Firebase tidak ready, reinit...");
        initFirebase();
      }
      handleBuzzer();
      if (millis() - lastSendTime >= SEND_INTERVAL) {
        lastSendTime = millis();
        sendSensorData();
      }
      break;
    }
  }
}
