# Dokumentasi Aplikasi Android

Aplikasi **SmartBin** (Kotlin, Android 7.0+/API 24) menampilkan kondisi tempat sampah secara realtime dari Firebase Realtime Database. Aplikasi ini memiliki dua peran dengan tampilan dan hak akses berbeda.

| Peran | Pengguna | Yang bisa dilihat |
|---|---|---|
| **Homeowner** | Pemilik rumah | Hanya alat miliknya sendiri (indoor & outdoor) |
| **Officer** | Petugas kebersihan | Semua tempat sampah **outdoor** dari seluruh pengguna |

Peran disimpan di `users/{uid}/role`. Pendaftaran lewat aplikasi selalu menjadi *homeowner*. Akun petugas dibuat dengan mengubah `role` menjadi `"officer"` di Firebase Console, karena rules database melarang pengguna mengubah perannya sendiri.

## Tampilan

<table>
<tr>
<td align="center" width="25%"><img src="images/app-home.jpg"><br><b>Home</b> (pemilik)</td>
<td align="center" width="25%"><img src="images/app-konfigurasi.jpg"><br><b>Konfigurasi</b></td>
<td align="center" width="25%"><img src="images/app-riwayat.jpg"><br><b>Riwayat</b></td>
<td align="center" width="25%"><img src="images/app-petugas.jpg"><br><b>Dashboard Petugas</b></td>
</tr>
</table>

### Pemilik rumah

Navigasi bawah dengan empat tab:

| Tab | Isi |
|---|---|
| **Home** | Satu kartu per tipe alat (indoor/outdoor) berisi status, kadar gas (ppm + bar), nilai ADC, volume dan jarak (outdoor), rekomendasi tindakan, dan waktu pembaruan terakhir. Jika ada beberapa alat dengan tipe yang sama, yang ditampilkan adalah alat dengan **status terburuk**. Chip *Realtime aktif / Koneksi terputus* muncul berdasarkan data yang lebih lama dari 60 detik |
| **Konfigurasi** | Daftar alat terhubung (ID, tipe, status), tombol **Cari Alat Smart Bin** untuk menambah alat, dan menu ⋮ untuk **Lepas Alat** |
| **Riwayat** | Log perubahan status dari semua alat milik pengguna, terbaru di atas, berisi catatan penyebab, kadar gas, volume, dan jarak |
| **Profil** | Nama, email, nomor rumah, alamat, daftar ID alat, edit profil, dan logout |

### Petugas

**Dashboard Petugas** menampilkan ringkasan jumlah tempat sampah per status dan daftar semua bin outdoor yang diurutkan berdasarkan prioritas angkut:

1. Status: **BERBAHAYA → WASPADA → AMAN**
2. Volume tertinggi
3. Kadar gas tertinggi

Setiap kartu menampilkan nama pemilik, nomor rumah, alamat, gas/ADC, volume/jarak, dan saran tindakan, sehingga petugas dapat menyusun rute pengangkutan.

## Alur penggunaan

### Registrasi & login
1. **Daftar**: isi nama, nomor rumah, alamat, email, dan password. Profil ini otomatis disalin ke alat yang dihubungkan nanti, sehingga petugas langsung melihat nama dan lokasi.
2. **Login**: aplikasi membuka tampilan sesuai role. Login tersimpan, jadi tidak perlu login ulang.

### Menghubungkan alat (WiFi provisioning)

```
Aplikasi                         ESP32 (hotspot 192.168.4.1)            Firebase
   │  Cari Alat → scan WiFi             │                                   │
   │  temukan "SmartBin-Out-XXXXXX"     │                                   │
   │  user konek ke hotspot (smartbin123)                                   │
   │── POST /config {ssid,password,uid,bin_type} ─►│                        │
   │◄──────────── {"status":"ok","bin_id":...} ────│                        │
   │                                    │── konek WiFi rumah ──────────────►│
   │                                    │── buat trash_bins/{binId} ───────►│
   │                                    │── users/{uid}/bin_ids/{binId} ───►│
   │◄──────────── listener realtime: alat baru muncul ──────────────────────│
   │  "Alat berhasil terhubung!"
```

1. Nyalakan alat baru. Alat membuka hotspot `SmartBin-In-XXXXXX` atau `SmartBin-Out-XXXXXX`.
2. Buka tab **Konfigurasi** → **Cari Alat Smart Bin**. Aplikasi memindai WiFi selama ±3 detik (izin lokasi diperlukan Android untuk memindai WiFi).
3. Tekan **Hubungkan**. Aplikasi membuka pengaturan WiFi. Sambungkan HP ke hotspot alat (password `smartbin123`), lalu kembali ke aplikasi.
4. Tekan **Simpan dan Hubungkan**, lalu isi SSID dan password WiFi rumah. Request dikirim lewat jaringan WiFi, walaupun hotspot tidak punya internet dan Android cenderung memakai data seluler.
5. Aplikasi menunggu hingga 2 menit sampai alat muncul di Firebase, lalu menampilkan **"Alat berhasil terhubung!"**.

### Melepas alat
Menu ⋮ pada kartu alat → **Lepas**. Data bin, riwayatnya, dan tautan ke akun dihapus sekaligus dalam satu operasi atomik. Dalam ±30 detik, alat mendeteksi hal ini dan kembali ke mode hotspot, siap dihubungkan ke akun lain.

### Notifikasi
Selama aplikasi pemilik aktif, **BinMonitorService** (foreground service) memantau semua alat milik pengguna:
- Notifikasi muncul saat status berubah menjadi **WASPADA** atau **BERBAHAYA**, maksimal 1× per menit per alat.
- Notifikasi tetap di status bar menampilkan status terburuk saat ini.
- Dashboard petugas memberi notifikasi saat ada bin outdoor yang baru menjadi BERBAHAYA.

## Struktur kode

```
app/src/main/java/com/smartbin/monitoring/
├── MainActivity.kt                 # Login + arahkan sesuai role, simpan FCM token
├── BinMonitorService.kt            # Foreground service: notifikasi perubahan status
├── SmartBinMessagingService.kt     # Penerima push FCM
├── model/                          # TrashBin, HistoryLog, User
├── repository/
│   ├── FirebaseRepository.kt       # Semua akses Firebase (auth, user, bin, history)
│   └── ListenerRegistration.kt     # Handle untuk melepas listener realtime
└── ui/
    ├── auth/                       # SplashActivity, RegisterActivity
    ├── homeowner/                  # HomeContainerActivity + Home/Config/History/Profile fragment,
    │                               # EditProfileActivity, HistoryAdapter
    └── officer/                    # OfficerActivity, BinAdapter
```

Catatan implementasi:
- **Realtime**: `observeUserBins(uid)` memantau `users/{uid}/bin_ids` lalu memasang listener ke setiap `trash_bins/{binId}`. Alat yang ditambahkan atau dilepas langsung muncul atau hilang tanpa membuka ulang layar.
- **Listener dilepas** di `onDestroyView`/`onDestroy` melalui `ListenerRegistration.remove()`, sehingga tidak terjadi kebocoran memori atau callback ganda.
- **Riwayat ditulis oleh alat**, bukan oleh aplikasi, sehingga tetap lengkap walau aplikasi tertutup.

## Keamanan data

Rules di [`database.rules.json`](../database.rules.json):

| Node | Baca | Tulis |
|---|---|---|
| `users/{uid}` | Pemilik akun; petugas | Pemilik akun (`role` hanya boleh `homeowner` atau tidak diubah) |
| `trash_bins` (seluruhnya) | Petugas | — |
| `trash_bins/{binId}` | Pemilik bin (`owner_uid`) | Pemilik bin |
| `history/{binId}` | Pemilik bin | Pemilik bin |

ESP32 memakai *database secret* sehingga tidak terkena rules. Secret ini disimpan di `secrets.h` yang tidak ikut di-commit.

## Build

1. Letakkan `google-services.json` dari Firebase Console (package `com.smartbin.monitoring`) di folder `app/`.
2. Buka project di Android Studio, lalu **Run**. Gradle membutuhkan JDK 17 atau lebih baru; JBR bawaan Android Studio sudah cukup.

```bash
./gradlew assembleDebug        # APK: app/build/outputs/apk/debug/app-debug.apk
```

## Keterbatasan

- Notifikasi bergantung pada foreground service di HP. Di Android 15, service tipe *dataSync* dibatasi sekitar 6 jam per hari. Notifikasi yang andal walau aplikasi ditutup membutuhkan Cloud Functions + FCM.
- Lokasi bin diisi manual dari profil, belum memakai GPS.
