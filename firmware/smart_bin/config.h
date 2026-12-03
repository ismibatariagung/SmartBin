// config.h — konfigurasi perangkat Smart Bin (aman di-commit, TANPA secret)
#ifndef CONFIG_H
#define CONFIG_H

// Kredensial Firebase ada di secrets.h (tidak ikut di-commit).
// Salin secrets.example.h menjadi secrets.h lalu isi nilainya.
#include "secrets.h"

// =====================
// TIPE ALAT
// =====================
// "outdoor" = gas + volume (pakai sensor ultrasonik)
// "indoor"  = gas saja
#define BIN_TYPE "outdoor"

// =====================
// PROVISIONING (hotspot setup)
// =====================
// SSID hotspot otomatis: "SmartBin-Out-XXXX" / "SmartBin-In-XXXX"
// (prefix ini yang dicari aplikasi Android saat "Cari Alat").
#define AP_PASSWORD        "smartbin123"   // min. 8 karakter, sama dengan teks di aplikasi
#define WIFI_CONNECT_TIMEOUT_MS  30000UL   // batas waktu konek ke WiFi rumah
#define PORTAL_TIMEOUT_MS       180000UL   // jika WiFi gagal, buka hotspot selama 3 menit lalu restart
#define RESET_BUTTON_PIN   0               // tombol BOOT; tahan 5 detik saat menyala = reset konfigurasi

// =====================
// PIN SENSOR
// =====================
#define MQ135_PIN   34   // AO MQ-135 (lewat pembagi tegangan, lihat README)
#define TRIG_PIN    26
#define ECHO_PIN    27   // echo HC-SR04 5V -> pakai pembagi tegangan ke 3.3V
#define BUZZER_PIN  32

// =====================
// MQ-135
// =====================
// Rs = RL * (Vc - Vout) / Vout ;  ppm = A * (Rs/R0)^B
// Kurva NH3 dari datasheet MQ-135 (gas dominan dari sampah membusuk).
#define MQ135_VCC            5.0     // tegangan pemanas/rangkaian modul (V)
#define MQ135_RL_KOHM        10.0    // resistor beban di modul (umumnya 10k, cek modulmu)
#define MQ135_DIVIDER_RATIO  1.5     // Vout_modul / V_pin_ESP32 (10k:20k = 1.5; tanpa pembagi = 1.0)
#define MQ135_CURVE_A        102.2
#define MQ135_CURVE_B        -2.473
#define MQ135_CLEAN_AIR_RATIO 3.6    // Rs/R0 di udara bersih (datasheet)
#define MQ135_WARMUP_MS      60000UL // pemanasan sebelum kalibrasi otomatis
// Isi > 0 untuk memakai R0 hasil kalibrasi manual (kOhm).
// 0 = kalibrasi otomatis sekali saat pertama menyala (letakkan di udara bersih!).
#define MQ135_R0_KOHM        0.0

// =====================
// GEOMETRI TEMPAT SAMPAH
// =====================
// Jarak sensor ultrasonik (di tutup) ke dasar tempat sampah, cm
#define BIN_HEIGHT_CM 40

// =====================
// AMBANG STATUS (harus sama dengan teks di aplikasi)
// =====================
#define GAS_SAFE     5.0   // ppm  > GAS_SAFE  -> WASPADA
#define GAS_WARN     10.0  // ppm  > GAS_WARN  -> BERBAHAYA
#define FILL_WARN    60    // %   >= FILL_WARN   -> WASPADA   (outdoor)
#define FILL_DANGER  85    // %   >= FILL_DANGER -> BERBAHAYA (outdoor)

// =====================
// INTERVAL
// =====================
#define SEND_INTERVAL_MS 30000UL   // kirim data tiap 30 detik

#endif
