# Smart Bin — IoT Manajemen Sampah Real-Time

Prototipe sistem tempat sampah pintar berbasis IoT untuk kawasan perumahan. **ESP32** membaca kadar gas pembusukan (MQ-135) dan volume sampah (HC-SR04), mengirim data ke **Firebase Realtime Database** setiap 30 detik, lalu **aplikasi Android** multi-role menampilkannya secara realtime kepada pemilik rumah dan petugas kebersihan.

> Project Based Learning — Mata Kuliah Aplikasi IoT, Semester 6
> Jurusan Teknik Informatika dan Komputer, Politeknik Negeri Ujung Pandang

## Latar belakang

Di Perumahan Bumi Findaria Mas 2, Maros, sampah diangkut terjadwal 2–3 kali seminggu tanpa informasi kondisi tempat sampah. Penghuni tidak tahu kapan sampah mulai berbau atau penuh, sedangkan petugas harus memeriksa seluruh area tanpa tahu lokasi mana yang paling mendesak. Smart Bin menyediakan data objektif dan realtime untuk keduanya.

## Arsitektur

<p align="center"><img src="docs/images/arsitektur.jpg" width="600" alt="Arsitektur empat lapisan Smart Bin"></p>

| Lapisan | Komponen |
|---|---|
| Sensor | MQ-135, HC-SR04, ESP32 |
| Komunikasi | WiFi internal ESP32 + library Firebase ESP Client (HTTPS) |
| Cloud | Firebase Realtime Database + Authentication |
| Aplikasi | Android (Kotlin) dengan role *homeowner* dan *officer* |

## Perangkat

| Smart Bin Indoor | Smart Bin Outdoor |
|---|---|
| <img src="docs/images/prototipe-indoor.jpg" width="300"> | <img src="docs/images/prototipe-outdoor.jpg" width="300"> |
| MQ-135 + buzzer: memantau gas sampah di dalam rumah | MQ-135 + HC-SR04: memantau gas **dan** volume, terlihat oleh petugas |

| Status | Gas (ADC MQ-135) | Volume (outdoor) |
|---|---|---|
| 🟢 AMAN | < 1.500 (≈ 0–5 ppm) | < 60% |
| 🟡 WASPADA | 1.500 – 1.599 (≈ 5–10 ppm) | 60% – 84% |
| 🔴 BERBAHAYA | ≥ 1.600 (> 10 ppm) | ≥ 85% |

## Aplikasi

| Home | Konfigurasi | Riwayat | Petugas |
|---|---|---|---|
| <img src="docs/images/app-home.jpg" width="190"> | <img src="docs/images/app-konfigurasi.jpg" width="190"> | <img src="docs/images/app-riwayat.jpg" width="190"> | <img src="docs/images/app-petugas.jpg" width="190"> |

- **Pemilik rumah**: pantau semua alat sendiri secara realtime, hubungkan alat baru tanpa coding (WiFi provisioning), lihat riwayat perubahan status, dan terima notifikasi saat WASPADA/BERBAHAYA.
- **Petugas**: dashboard semua tempat sampah outdoor, diurutkan otomatis dari prioritas angkut tertinggi, lengkap dengan nama pemilik dan alamat.

## Hasil pengujian

| Aspek | Hasil |
|---|---|
| Akurasi deteksi gas MQ-135 | 92,3% |
| Error pengukuran jarak HC-SR04 | rata-rata 0,65 cm |
| Latensi ESP32 → aplikasi | rata-rata 1,23 detik |
| Keberhasilan pairing | 100% (rata-rata 28,9 detik) |
| Fungsionalitas multi-role | 100% |

Detail lengkap ada di [docs/pengujian.md](docs/pengujian.md).

## Dokumentasi

| Dokumen | Isi |
|---|---|
| [docs/alat.md](docs/alat.md) | Komponen, rangkaian, logika status, state machine firmware, API provisioning, instalasi, troubleshooting |
| [docs/aplikasi.md](docs/aplikasi.md) | Role, tampilan, alur pairing/lepas alat, notifikasi, struktur kode, rules keamanan, build |
| [docs/pengujian.md](docs/pengujian.md) | Tabel hasil pengujian sensor, latensi, pairing, dan fungsionalitas |

## Struktur repo

```
SmartBin/
├── app/                    # Aplikasi Android (Kotlin)
├── firmware/
│   ├── indoor_bin/         # Firmware Smart Bin Indoor  (MQ-135 + buzzer)
│   └── outdoor_bin/        # Firmware Smart Bin Outdoor (MQ-135 + HC-SR04)
├── docs/                   # Dokumentasi + gambar
└── database.rules.json     # Security rules Firebase Realtime Database
```

## Mulai cepat

1. **Firebase**: buat project, aktifkan *Authentication (Email/Password)* dan *Realtime Database*, lalu tempel isi [`database.rules.json`](database.rules.json) ke tab **Rules**.
2. **Aplikasi**: unduh `google-services.json` (package `com.smartbin.monitoring`) ke folder `app/`, buka di Android Studio, lalu **Run**.
3. **Alat**: di `firmware/indoor_bin` atau `firmware/outdoor_bin`, salin `secrets.example.h` menjadi `secrets.h` dan isi kredensial Firebase, lalu upload lewat Arduino IDE. Library yang dibutuhkan: *Firebase Arduino Client Library for ESP8266 and ESP32* dan *ArduinoJson*.
4. **Pairing**: nyalakan alat, buka tab **Konfigurasi** → **Cari Alat Smart Bin**, sambungkan HP ke hotspot `SmartBin-...` (password `smartbin123`), lalu kirim SSID/password WiFi rumah.

Untuk membuat akun petugas, daftar lewat aplikasi lalu ubah `users/{uid}/role` menjadi `"officer"` di Firebase Console.

## Struktur data Firebase

```
users/{uid}          name, owner_name, house_number, location, role, fcm_token, bin_ids/{binId}: true
trash_bins/{binId}   owner_uid, owner_name, location, house_number, type,
                     gas_ppm, adc_value, distance_cm, fill_percent, status, last_updated
history/{binId}/{id} status, note, gas_ppm, fill_percent, distance_cm, bin_type, timestamp
```

## Tim

Kelompok 2:
- Ismi Batari Agung
- Muhammad Athaillah Baharuddin
- Agustinus Rioland
- Muh. Iqbal Azzahir
