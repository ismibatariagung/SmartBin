# Hasil Pengujian

Pengujian dilakukan pada prototipe fisik di Perumahan Bumi Findaria Mas 2, Maros. Ringkasan dari artikel *"Prototipe Sistem Smart Bin IoT Manajemen Sampah Real-Time di Kawasan Perumahan"* (Kelompok 2):

| Aspek | Hasil |
|---|---|
| Akurasi deteksi gas MQ-135 | **92,3%** (12 dari 13 skenario) |
| Rata-rata error jarak HC-SR04 | **0,65 cm** (akurasi status 100%) |
| Rata-rata latensi ESP32 → Firebase → Android | **1,23 detik** |
| Keberhasilan pairing perangkat | **100%** (10/10, rata-rata 28,9 detik) |
| Fungsionalitas multi-role aplikasi | **100%** (10/10 skenario) |

> Pengujian memakai firmware v2. Perbaikan setelahnya (secret terpisah, registrasi sekali, deteksi "Lepas Alat", format riwayat) tidak mengubah logika sensor maupun ambang status.

## 1. Sensor gas MQ-135

Sumber gas berupa sampah organik pada berbagai tahap pembusukan. Status sistem dibandingkan dengan status aktual.

| No | Kondisi | ADC | Status sistem | Status aktual | Hasil |
|---|---|---|---|---|---|
| 1 | Udara bersih (tanpa sampah) | 621 | AMAN | AMAN | ✓ |
| 2 | Sampah segar (< 6 jam) | 905 | AMAN | AMAN | ✓ |
| 3 | Sampah segar (< 6 jam) | 1.187 | AMAN | AMAN | ✓ |
| 4 | Sampah organik 12 jam | 1.354 | AMAN | AMAN | ✓ |
| 5 | Sampah organik 24 jam | 1.498 | AMAN | AMAN | ✓ |
| 6 | Sampah organik 24 jam | 1.521 | WASPADA | WASPADA | ✓ |
| 7 | Sampah organik 36 jam | 1.567 | WASPADA | WASPADA | ✓ |
| 8 | Sampah organik 48 jam | 1.583 | WASPADA | BERBAHAYA | ✗ |
| 9 | Sampah organik 48 jam | 1.621 | BERBAHAYA | BERBAHAYA | ✓ |
| 10 | Sampah organik 72 jam | 1.689 | BERBAHAYA | BERBAHAYA | ✓ |
| 11 | Sampah organik + plastik | 1.712 | BERBAHAYA | BERBAHAYA | ✓ |
| 12 | Sampah busuk (> 72 jam) | 1.845 | BERBAHAYA | BERBAHAYA | ✓ |
| 13 | Sampah busuk (> 72 jam) | 1.901 | BERBAHAYA | BERBAHAYA | ✓ |

Satu kesalahan terjadi pada skenario 8: ADC 1.583 sedikit di bawah ambang BERBAHAYA (1.600), padahal kondisi aktual sudah berbahaya. Ambang perlu disesuaikan dengan lingkungan tempat alat dipasang (`ADC_WARN`/`ADC_DANGER` di file config).

## 2. Sensor ultrasonik HC-SR04

Jarak sensor dibandingkan dengan pengukuran manual memakai penggaris (tinggi bin 40 cm, 3× pengulangan).

| No | Manual (cm) | Sensor (cm) | Selisih (cm) | Fill % | Status |
|---|---|---|---|---|---|
| 1 | 38,0 | 38,4 | 0,4 | 4,0% | AMAN |
| 2 | 34,0 | 34,6 | 0,6 | 13,5% | AMAN |
| 3 | 30,0 | 30,7 | 0,7 | 23,3% | AMAN |
| 4 | 25,0 | 25,5 | 0,5 | 36,3% | AMAN |
| 5 | 20,0 | 20,8 | 0,8 | 48,0% | AMAN |
| 6 | 16,0 | 16,9 | 0,9 | 57,8% | AMAN |
| 7 | 12,0 | 12,7 | 0,7 | 68,3% | WASPADA |
| 8 | 8,0 | 8,6 | 0,6 | 78,5% | WASPADA |
| 9 | 6,0 | 6,7 | 0,7 | 83,3% | WASPADA |
| 10 | 4,0 | 4,5 | 0,5 | 88,8% | BERBAHAYA |

Selisih minimum 0,4 cm, maksimum 0,9 cm, rata-rata 0,65 cm. Tidak ada salah klasifikasi status.

## 3. Latensi transmisi data

Diukur 20 kali, dari ESP32 mengirim data hingga data terbaca di aplikasi, pada WiFi perumahan.

| Percobaan | 1–5 | 6–10 | 11–15 | 16–20 |
|---|---|---|---|---|
| Latensi (detik) | 1,12 · 1,09 · 1,25 · 1,33 · 1,21 | 1,18 · 1,35 · 1,27 · 1,08 · 1,15 | 1,31 · 1,19 · 1,14 · 1,26 · 1,38 | 1,22 · 1,28 · 1,41 · 1,17 · 1,24 |

Rata-rata **1,23 detik** (min 1,08, maks 1,41, standar deviasi ±0,09 detik).

## 4. Pairing perangkat

Sepuluh skenario pairing (5 indoor, 5 outdoor) oleh lima pengguna berbeda melalui WiFi provisioning. Semua perangkat berhasil terdaftar di Firebase dengan ID unik dari MAC address, tanpa konflik ID, dengan waktu pairing 25–33 detik (rata-rata **28,9 detik**).

## 5. Fungsionalitas multi-role aplikasi

| No | Fungsi | Role | Diharapkan | Hasil |
|---|---|---|---|---|
| 1 | Login sebagai homeowner | Homeowner | Tampil halaman homeowner | ✓ |
| 2 | Login sebagai officer | Officer | Tampil halaman officer | ✓ |
| 3 | Monitoring bin milik sendiri | Homeowner | Hanya bin milik user | ✓ |
| 4 | Akses bin milik user lain | Homeowner | Ditolak / tidak tampil | ✓ |
| 5 | Monitoring semua bin outdoor | Officer | Semua bin outdoor tampil | ✓ |
| 6 | Urutan prioritas bin | Officer | BERBAHAYA > WASPADA > AMAN | ✓ |
| 7 | Notifikasi status WASPADA | Homeowner | Notifikasi diterima | ✓ |
| 8 | Notifikasi outdoor BERBAHAYA | Officer | Notifikasi diterima | ✓ |
| 9 | Riwayat kejadian bin | Homeowner | Log diurutkan terbaru | ✓ |
| 10 | Pairing alat baru | Homeowner | Alat terdaftar di akun | ✓ |

## Pengembangan selanjutnya

- **Kalibrasi adaptif MQ-135** dengan sensor suhu dan kelembaban (DHT22/BME280), karena sensitivitas MQ-135 dipengaruhi cuaca tropis.
- **Modul GPS (NEO-6M)** pada bin outdoor untuk menggantikan input lokasi manual.
- **Optimasi rute pengangkutan** (Dijkstra / TSP) berdasarkan prioritas dan lokasi bin.
