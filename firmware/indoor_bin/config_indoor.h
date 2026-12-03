// config_indoor.h — konfigurasi Smart Bin INDOOR (aman di-commit, TANPA secret)
#ifndef CONFIG_H
#define CONFIG_H

// FIREBASE_HOST & FIREBASE_AUTH ada di secrets.h (tidak ikut di-commit).
// Salin secrets.example.h menjadi secrets.h lalu isi nilainya.
#include "secrets.h"

// Pin
#define MQ135_PIN  34
#define BUZZER_PIN 32

// Threshold ADC gas MQ-135 (hasil kalibrasi, lihat Tabel 1 artikel)
#define ADC_CLEAN  1420   // baseline default bila kalibrasi gagal
#define ADC_WARN   1500   // >= WASPADA   (~5 ppm)
#define ADC_DANGER 1600   // >= BERBAHAYA (~10 ppm)

// Hotspot provisioning
#define AP_PASSWORD "smartbin123"

#endif
