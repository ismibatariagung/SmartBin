# Dokumentasi Alat (Firmware ESP32)

Sistem memakai dua tipe perangkat. Keduanya memakai ESP32, terhubung ke Firebase lewat WiFi, dan dikonfigurasi dari aplikasi tanpa mengubah kode.

| | Smart Bin Indoor | Smart Bin Outdoor |
|---|---|---|
| Fungsi | Memantau gas dari sampah di dalam rumah | Memantau gas **dan** volume tempat sampah di luar rumah |
| Sensor | MQ-135 | MQ-135 + HC-SR04 |
| Aktuator | Buzzer | Buzzer (opsional) |
| Firmware | [`firmware/indoor_bin`](../firmware/indoor_bin) | [`firmware/outdoor_bin`](../firmware/outdoor_bin) |
| ID alat | `bin_in_XXXXXX` | `bin_out_XXXXXX` |
| Hotspot setup | `SmartBin-In-XXXXXX` | `SmartBin-Out-XXXXXX` |
| Dilihat petugas | Tidak | Ya |

`XXXXXX` adalah 3 byte terakhir MAC address ESP32, sehingga setiap alat punya ID unik tanpa perlu diatur manual.

## Komponen

| Komponen | Jumlah | Keterangan |
|---|---|---|
| ESP32 DevKit V1 | 1 | Mikrokontroler + WiFi |
| Sensor gas MQ-135 | 1 | Mendeteksi gas hasil pembusukan (NH₃, CO₂, alkohol, asap) |
| Sensor ultrasonik HC-SR04 | 1 | Outdoor saja, mengukur jarak permukaan sampah |
| Buzzer aktif | 1 | Peringatan lokal |
| Resistor pembagi tegangan | 2 | Untuk pin Echo HC-SR04 (5V → 3,3V) |
| Breadboard & kabel jumper | — | |

## Rangkaian

| Komponen | Pin komponen | Pin ESP32 |
|---|---|---|
| MQ-135 | VCC / GND / AO | 5V (VIN) / GND / **GPIO34** |
| HC-SR04 | VCC / GND | 5V (VIN) / GND |
| HC-SR04 | Trig | **GPIO26** |
| HC-SR04 | Echo | **GPIO27** (lewat pembagi tegangan) |
| Buzzer | + / − | **GPIO32** / GND |

<table>
<tr>
<td align="center"><img src="images/rangkaian-indoor.jpg" width="380"><br><b>(a)</b> Indoor</td>
<td align="center"><img src="images/rangkaian-outdoor.jpg" width="380"><br><b>(b)</b> Outdoor</td>
</tr>
</table>

Sensor HC-SR04 dipasang di tutup tempat sampah menghadap ke bawah. `BIN_HEIGHT_CM` adalah jarak dari sensor ke dasar tempat sampah (default 40 cm).

## Prototipe

<table>
<tr>
<td align="center"><img src="images/prototipe-indoor.jpg" width="380"><br><b>(a)</b> Indoor</td>
<td align="center"><img src="images/prototipe-outdoor.jpg" width="380"><br><b>(b)</b> Outdoor</td>
</tr>
</table>

## Logika status

Status ditentukan dari **nilai ADC** MQ-135, rata-rata 10 sampel. Ambangnya diperoleh dari kalibrasi terhadap sampah organik pada berbagai tahap pembusukan (lihat [hasil pengujian](pengujian.md)).

**Gas (MQ-135), indoor & outdoor**

| Status | Nilai ADC | Estimasi ppm | Buzzer |
|---|---|---|---|
| AMAN | < 1.500 | 0 – 5 | Mati |
| WASPADA | 1.500 – 1.599 | 5 – 10 | Bunyi pendek tiap 2 detik |
| BERBAHAYA | ≥ 1.600 | > 10 | Berbunyi cepat (toggle 500 ms) |

Nilai ppm adalah **estimasi linear**: baseline udara bersih = 0 ppm dan `ADC_DANGER` = 10 ppm. Status tidak dihitung dari ppm, melainkan dari ADC.

**Volume (HC-SR04), khusus outdoor**

```
fill_percent = ((BIN_HEIGHT_CM − distance_cm) / BIN_HEIGHT_CM) × 100
```

| Status | Isi | Jarak terukur (bin 40 cm) |
|---|---|---|
| AMAN | < 60% | > 16 cm |
| WASPADA | 60% – 84% | 6,4 – 16 cm |
| BERBAHAYA | ≥ 85% | ≤ 6 cm |

Pada outdoor, status akhir adalah yang **paling parah** antara gas dan volume.

## Alur kerja firmware

Firmware berjalan sebagai *state machine*:

```
          ┌──────────────── belum dikonfigurasi ────────────────┐
 boot ────┤                                                      ▼
          └── konfigurasi tersimpan ──► CONNECTING_WIFI ◄── WAITING_CONFIG
                                            │   │  gagal        (hotspot + web server
                                            │   └────────────►   192.168.4.1)
                                            ▼ berhasil
                                       REGISTERING  ── alat sudah dilepas ──► reset ke WAITING_CONFIG
                                            ▼
                                         WARMUP  (pemanasan MQ-135 2 menit + kalibrasi baseline)
                                            ▼
                                       MONITORING  (kirim data tiap 30 detik)
```

| State | Yang dilakukan |
|---|---|
| `WAITING_CONFIG` | Membuka hotspot dan web server, menunggu `POST /config` dari aplikasi |
| `CONNECTING_WIFI` | Konek ke WiFi rumah. Konfigurasi baru **hanya disimpan jika berhasil konek**. Jika WiFi tersimpan gagal (router mati, password diganti), hotspot cadangan dibuka 3 menit, lalu alat mencoba lagi |
| `REGISTERING` | Pendaftaran pertama: membuat `/trash_bins/{binID}` (nama dan lokasi disalin dari profil pemilik) dan `/users/{uid}/bin_ids/{binID}`. Boot berikutnya: hanya memastikan alat belum dilepas |
| `WARMUP` | Pemanasan sensor 2 menit, lalu kalibrasi baseline ADC dari 50 sampel. Jika baseline ≥ ambang WASPADA (udara tidak bersih), dipakai nilai default `ADC_CLEAN` |
| `MONITORING` | Tiap 30 detik membaca sensor, mengirim data, dan menulis `/history/{binID}` setiap kali status berubah. Jika node bin sudah dihapus dari aplikasi (**Lepas Alat**), alat menghapus konfigurasinya dan kembali ke mode hotspot |

### API web server (mode hotspot)

| Method | Endpoint | Body / respons |
|---|---|---|
| `POST` | `/config` | Body `{"ssid","password","uid","bin_type"}` → `{"status":"ok","bin_id":"bin_out_2BB2D8","bin_type":"outdoor"}` |
| `GET` | `/status` | `{"state":0,"bin_id":"...","status":"AMAN"}` |
| `POST` | `/reset` | Menghapus konfigurasi tersimpan lalu restart |

### Data yang dikirim

`/trash_bins/{binID}`, diperbarui tiap 30 detik:

| Field | Tipe | Keterangan |
|---|---|---|
| `gas_ppm` | float | Estimasi ppm |
| `adc_value` | int | Nilai ADC MQ-135 (rata-rata 10 sampel) |
| `distance_cm` | float | Outdoor: jarak sensor ke sampah |
| `fill_percent` | int | Outdoor: persentase isi |
| `status` | string | `AMAN` / `WASPADA` / `BERBAHAYA` |
| `last_updated` | int | Epoch detik (NTP) |

Field statis yang diisi saat registrasi: `owner_uid`, `owner_name`, `location`, `house_number`, `type`, `is_configured`.

`/history/{binID}/{pushId}` berisi `status`, `note`, `gas_ppm`, `fill_percent`, `distance_cm`, `bin_type`, dan `timestamp` (epoch detik).

## Instalasi firmware

1. Arduino IDE → Board Manager → **esp32 by Espressif**, pilih board **ESP32 Dev Module**.
2. Library Manager, install:
   - **Firebase Arduino Client Library for ESP8266 and ESP32** (Mobizt) v4.x
   - **ArduinoJson** (Benoit Blanchon)
3. Di folder `indoor_bin/` atau `outdoor_bin/`, salin `secrets.example.h` menjadi `secrets.h` lalu isi:
   ```cpp
   #define FIREBASE_HOST "nama-project-default-rtdb.asia-southeast1.firebasedatabase.app"
   #define FIREBASE_AUTH "database-secret"   // Project settings > Service accounts > Database secrets
   ```
4. Sesuaikan `config_indoor.h` / `config_outdoor.h` bila perlu (pin, `BIN_HEIGHT_CM`, ambang ADC).
5. Buka `.ino`, lalu **Upload**. Buka Serial Monitor pada **115200 baud**.

Contoh log Serial saat alat outdoor berjalan:

```
=== Smart Bin OUTDOOR ===
Bin ID: bin_out_2BB2D8
Konfigurasi ditemukan: WiFi-Rumah
Konek ke: WiFi-Rumah....
WiFi OK: 192.168.1.23
Sinkronisasi NTP.. OK
Menunggu Firebase siap OK
Bin sudah terdaftar: bin_out_2BB2D8
Warm-up sensor dimulai (2 menit)...
Baseline ADC: 1398 (dipakai: 1398)
Monitoring dimulai!
ADC:1412 | PPM:0.69 | Jarak:31.2cm | Fill:22% | AMAN
Data terkirim
```

## Troubleshooting

| Gejala | Penyebab & solusi |
|---|---|
| Hotspot `SmartBin-...` tidak muncul di aplikasi | Alat sudah punya konfigurasi WiFi. Lepas alat dari aplikasi, atau kirim `POST /reset` saat hotspot cadangan aktif |
| Setelah kirim WiFi, alat kembali membuka hotspot | SSID/password salah. Ulangi setup dengan data yang benar |
| `fill_percent` tidak berubah | Jarak di luar 2–400 cm atau Echo tidak terbaca. Cek pembagi tegangan pin Echo. Nilai lama dipertahankan |
| Status selalu WASPADA/BERBAHAYA | Ambang ADC perlu dikalibrasi ulang untuk sensor/lingkungan Anda. Ubah `ADC_WARN`/`ADC_DANGER` |
| `Firebase ... TIMEOUT — restart` | `FIREBASE_HOST`/`FIREBASE_AUTH` salah, atau internet terputus |
