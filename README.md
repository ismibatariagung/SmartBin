# Smart Bin Monitoring

Sistem pemantauan tempat sampah berbasis IoT: **ESP32** membaca kadar gas (MQ-135) dan tingkat isi (HC-SR04), mengirim data ke **Firebase Realtime Database**, lalu **aplikasi Android** menampilkan status secara realtime dan memberi notifikasi.

> Project Based Learning — Mata Kuliah Aplikasi IoT, Semester 6.

```
┌────────────┐   WiFi / HTTPS   ┌──────────────────────┐   realtime   ┌─────────────────┐
│   ESP32    │ ───────────────► │ Firebase Realtime DB │ ◄──────────► │ Aplikasi Android│
│ MQ-135     │                  │  trash_bins/         │              │ Pemilik rumah   │
│ HC-SR04    │                  │  history/            │              │ Petugas         │
│ Buzzer     │                  │  users/              │              └─────────────────┘
└────────────┘                  └──────────────────────┘
```

## Fitur

**Alat (ESP32)**
- Membaca gas (ppm, kurva NH₃ MQ-135, kalibrasi R0 otomatis) dan jarak sampah (median 5 sampel).
- Menentukan status **AMAN / WASPADA / BERBAHAYA**, buzzer berbunyi saat berbahaya.
- Mengirim data tiap 30 detik dan **mencatat riwayat perubahan status** sendiri, sehingga riwayat tetap lengkap walau aplikasi tertutup.
- Setup WiFi tanpa coding ulang: alat membuka hotspot `SmartBin-Out-XXXX` / `SmartBin-In-XXXX`, lalu aplikasi mengirim SSID/password WiFi rumah.
- Saat pemilik menekan **Lepas Alat** di aplikasi, alat otomatis kembali ke mode setup.

**Aplikasi Android**
- Login/registrasi (Firebase Auth) dengan dua peran: **pemilik rumah** dan **petugas**.
- Pemilik: dashboard realtime, tambah/lepas alat, riwayat status, profil.
- Petugas: daftar semua tempat sampah *outdoor*, diurutkan dari prioritas angkut tertinggi.
- Notifikasi saat status berubah ke WASPADA/BERBAHAYA (foreground service).

## Struktur repo

```
SmartBin/
├── app/                      # Aplikasi Android (Kotlin)
│   └── src/main/java/com/smartbin/monitoring/
│       ├── repository/       # Akses Firebase
│       ├── ui/auth/          # Splash, register
│       ├── ui/homeowner/     # Home, Config, History, Profile
│       ├── ui/officer/       # Dashboard petugas
│       └── BinMonitorService.kt
├── firmware/smart_bin/       # Firmware ESP32 (Arduino)
│   ├── smart_bin.ino
│   ├── config.h              # pin, tipe alat, ambang batas
│   └── secrets.example.h     # template kredensial Firebase
└── database.rules.json       # Security rules Realtime Database
```

## Perangkat keras

| Komponen | Pin ESP32 | Catatan |
|---|---|---|
| MQ-135 AO | GPIO34 | Lewat pembagi tegangan 10k (atas) / 20k (bawah). Modul 5V, ADC ESP32 maks 3.3V |
| MQ-135 VCC | 5V (VIN) | |
| HC-SR04 Trig | GPIO26 | Hanya tipe *outdoor* |
| HC-SR04 Echo | GPIO27 | Lewat pembagi tegangan (Echo bertegangan 5V) |
| HC-SR04 VCC | 5V (VIN) | |
| Buzzer | GPIO32 | |
| Tombol BOOT | GPIO0 | Tahan 5 detik saat menyala untuk reset konfigurasi WiFi |

Sensor ultrasonik dipasang di tutup menghadap ke bawah. `BIN_HEIGHT_CM` di `config.h` = jarak sensor ke dasar tempat sampah.

## Struktur data Firebase

```
users/{uid}
  name, owner_name, house_number, location, role ("homeowner"|"officer"), fcm_token
  bin_ids/{binId}: true

trash_bins/{binId}               # binId = "bin_" + MAC ESP32
  owner_uid, owner_name, location, house_number, type ("indoor"|"outdoor")
  gas_ppm, adc_value, distance_cm, fill_percent, status, last_updated (epoch detik)

history/{binId}/{pushId}
  status, note, gas_ppm, fill_percent, distance_cm, bin_type, timestamp
```

| Status | Gas | Isi (*outdoor*) |
|---|---|---|
| AMAN | ≤ 5 ppm | < 60% |
| WASPADA | > 5 ppm | ≥ 60% |
| BERBAHAYA | > 10 ppm | ≥ 85% |

## Cara menjalankan

### 1. Firebase
1. Buat project di [Firebase Console](https://console.firebase.google.com), aktifkan **Authentication → Email/Password** dan **Realtime Database**.
2. Tempel isi `database.rules.json` ke **Realtime Database → Rules**, lalu **Publish**.
3. Tambahkan aplikasi Android dengan package `com.smartbin.monitoring`, unduh `google-services.json` ke folder `app/`.
4. Akun **petugas** dibuat manual: daftar lewat aplikasi, lalu ubah `users/{uid}/role` menjadi `"officer"` di console. Aplikasi tidak mengizinkan pengguna mengubah role sendiri.

### 2. Aplikasi Android
Buka folder ini di Android Studio, tunggu Gradle sync, lalu **Run**. Minimal Android 7.0 (API 24).

### 3. Firmware ESP32
1. Arduino IDE → Board **ESP32 Dev Module**.
2. Install library **Firebase Arduino Client Library for ESP8266 and ESP32** (Mobizt) v4.x lewat Library Manager.
3. Salin `firmware/smart_bin/secrets.example.h` menjadi `secrets.h`, isi `FIREBASE_HOST` dan `FIREBASE_AUTH` (Project settings → Service accounts → Database secrets).
4. Atur `BIN_TYPE` (`"outdoor"`/`"indoor"`) dan `BIN_HEIGHT_CM` di `config.h`, lalu upload.
5. Saat pertama menyala, letakkan sensor di **udara bersih**: alat memanaskan MQ-135 selama 60 detik lalu menyimpan nilai R0. Hasil terbaik didapat jika sensor sudah dipanaskan 24 jam sebelumnya. Nilai R0 bisa juga diisi manual lewat `MQ135_R0_KOHM`.

### 4. Menghubungkan alat ke akun
1. Nyalakan ESP32. Alat membuka hotspot `SmartBin-Out-XXXX` (password `smartbin123`).
2. Di aplikasi: tab **Config** → **Cari Alat Smart Bin** → **Hubungkan**, lalu sambungkan HP ke hotspot tersebut.
3. Kembali ke aplikasi, tekan **Simpan dan Hubungkan**, isi SSID/password WiFi rumah.
4. ESP32 restart, terhubung ke WiFi, dan mendaftarkan diri ke akun. Aplikasi menampilkan "Alat berhasil terhubung!".

Jika password WiFi salah, alat membuka hotspot lagi selama 3 menit untuk dikonfigurasi ulang.

## Keterbatasan

- **Notifikasi** dikirim oleh foreground service di HP, sehingga hanya muncul saat service berjalan. Di Android 15, service tipe *dataSync* dibatasi sekitar 6 jam per hari. Solusi permanen: Cloud Functions + FCM.
- **Firmware memakai *legacy database secret***, yang memiliki akses penuh ke database. Jangan pernah meng-commit `secrets.h`. Untuk produksi, ganti dengan akun autentikasi khusus perangkat.
- Nilai ppm adalah **estimasi** dari kurva datasheet. Untuk akurasi, kalibrasi dengan alat ukur gas pembanding.
