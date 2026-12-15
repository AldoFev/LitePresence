# LitePresence

Discord Rich Presence untuk Android yang **mendeteksi aplikasi yang sedang kamu buka** dan menampilkannya di profil Discord, seperti Kizzy, tetapi dibuat sekecil dan seringan mungkin supaya bisa menyala 24 jam. Semua tampilan presence bisa diatur sesukamu.

> **Baca dulu**
> 1. **Risiko akun.** Seperti Kizzy, aplikasi ini terhubung ke gateway Discord memakai token akunmu. Discord tidak mengizinkan itu secara resmi (dianggap *self-bot*). Risikonya kecil, tetapi nyata. Bila ragu, pakai akun cadangan.
> 2. **Status verifikasi.** Kode ini ditulis tanpa Android SDK di lingkungan pembuatnya, jadi **APK belum pernah dibangun dan belum pernah dicoba di ponsel**. Bagian inti yang tidak bergantung pada Android (klien WebSocket, parser JSON, logika Gateway) sudah diuji otomatis; bagian Android baru diperiksa secara statis. Lihat bagian [Status pengujian](#status-pengujian) dan siapkan diri untuk kemungkinan perbaikan kecil saat build pertama.

## Fitur

- **Deteksi aplikasi tanpa polling** lewat Accessibility Service (hanya mendengar event pergantian jendela, tidak membaca isi layar). Alternatif tanpa aksesibilitas: polling Usage Stats yang hanya berjalan saat layar menyala.
- **Aktif 24 jam**: foreground service, mulai otomatis setelah ponsel menyala, sambung ulang otomatis saat jaringan berganti atau putus (backoff eksponensial, *resume* sesi bila memungkinkan), deteksi koneksi "zombie".
- **Hemat baterai dan RAM**: saat layar mati koneksi bisa diputus sepenuhnya (bawaan, setelah 60 detik) dan tersambung lagi saat layar menyala. Bisa juga Wi-Fi saja dan berhenti di bawah baterai tertentu.
- **Konfigurasi sangat bebas**:
  - status (online / idle / jangan ganggu / tak terlihat), AFK, jenis aktivitas (Bermain, Menyiarkan, Mendengarkan, Menonton, Berkompetisi)
  - nama, baris detail dan baris status berupa **templat** dengan variabel
  - timer (sejak aplikasi dibuka / sejak layanan dinyalakan / tanpa timer)
  - gambar besar dan kecil dari URL, atau ikon aplikasi dari Play Store (eksperimental), beserta teks hover
  - sampai 2 tombol dengan tautan sendiri
  - **aturan per aplikasi**: sembunyikan, paksa tampil, atau teks dan gambar khusus untuk aplikasi tertentu
  - mode "hanya aplikasi yang ditandai", daftar abaikan, perilaku di layar utama
  - salin/tempel seluruh pengaturan (tanpa token) sebagai cadangan
- **Token aman**: disimpan terenkripsi (AES-GCM, Android Keystore), tidak ikut ekspor, tidak masuk log, hanya dikirim ke `discord.com` dan gateway Discord.
- **Tanpa library pihak ketiga**: Java murni dengan API bawaan Android. Tanpa AndroidX, Kotlin, Ktor, Compose, atau Hilt.

## Kenapa lebih ringan

Angka RAM **belum diukur**, jadi tidak ada klaim persentase di sini. Yang dibuat berbeda secara desain:

- Tidak ada dependensi, sehingga APK dan jumlah kelas yang dimuat kecil.
- Hanya satu thread kontrol (`lp-ctl`) untuk seluruh mesin; satu thread pembaca soket hanya ada selama terhubung; pool thread gambar kosong saat idle.
- Klien WebSocket buatan sendiri dan pembaca JSON streaming dengan buffer tetap 4 KB. Pesan READY dari Discord bisa berukuran megabyte, dan itu **tidak pernah dimuat utuh ke memori** (diuji dengan pesan 8 MB di heap 64 MB).
- Deteksi berbasis event, bukan polling, sehingga CPU nyaris tidak bekerja saat kamu tidak berpindah aplikasi.
- Tidak ada layar, tampilan, atau cache besar yang dipertahankan di latar belakang. Saat layar mati koneksi dapat diputus.
- Pembaruan presence digabung (maksimal satu kiriman per 4 detik) agar tidak kena pembatas laju Discord.

Untuk mengukur sendiri setelah terpasang:

```
adb shell dumpsys meminfo dev.litepresence
```

## Membangun APK

Kamu butuh salah satu dari tiga cara berikut.

**A. GitHub Actions (paling mudah, tanpa instalasi apa pun)**
1. Buat repositori GitHub baru lalu unggah seluruh isi folder ini. Paling aman lewat `git push` supaya folder tersembunyi `.github` ikut terunggah (bit eksekusi `gradlew` tidak masalah; workflow memakai `bash ./gradlew`).
2. Buka tab **Actions** → workflow **Build APK** (jalan otomatis saat push, atau tekan *Run workflow*).
3. Setelah selesai, unduh artifact **LitePresence-apk** dan ekstrak untuk mendapat file `.apk`.

**B. Android Studio**
Buka folder ini sebagai proyek, tunggu sinkronisasi Gradle, lalu *Build → Build Bundle(s) / APK(s) → Build APK(s)*.

**C. Baris perintah**
Perlu JDK 17 dan Android SDK (platform 35, build-tools 35.0.0; set `ANDROID_HOME`).

```
./gradlew :app:assembleRelease
```

Hasilnya ada di `app/build/outputs/apk/release/`. APK rilis ditandatangani dengan kunci debug supaya bisa langsung dipasang. Untuk dibagikan ke orang lain, ganti dengan keystore milikmu sendiri di `app/build.gradle.kts`.

## Menyiapkan di ponsel

1. **Pasang APK** (izinkan "Pasang aplikasi tidak dikenal" bila diminta; Play Protect bisa memberi peringatan untuk APK di luar Play Store).
2. Buka **LitePresence**, lalu ikuti daftar langkah di layar utama:
   1. **Akun Discord → Login.** Masuk di halaman Discord yang terbuka; token diambil otomatis. Bila tidak berhasil (Discord kadang mengubah halamannya), pakai **Tempel token secara manual**.
   2. **Deteksi aplikasi.** Buka pengaturan aksesibilitas dan nyalakan **LitePresence (deteksi aplikasi)**. Di Android 13+ untuk APK di luar Play Store, saklar bisa abu-abu: buka *Info aplikasi → menu ⋮ → Izinkan setelan terbatas*, lalu ulangi.
   3. **Agar tahan 24 jam.** Izinkan pengecualian baterai (tanpa pembatasan), lalu cek pembatas milik merek ponselmu (lihat di bawah).
   4. **Notifikasi** (Android 13+). Service tetap jalan tanpa izin ini, tetapi status dan tombol Jeda/Berhenti tidak terlihat.
3. Nyalakan **Aktifkan Rich Presence**. Buka aplikasi lain; statusmu di Discord akan berubah dalam beberapa detik.
4. Di Discord, pastikan berbagi aktivitas aktif (*Pengaturan → Privasi Aktivitas*), kalau tidak presence tidak akan terlihat oleh siapa pun.

Notifikasi tetap punya tombol **Jeda/Lanjut** dan **Berhenti**.

### Agar benar-benar 24 jam

Android dan pabrikan ponsel sering mematikan aplikasi latar belakang. Selain pengecualian baterai di atas:

- **Xiaomi / Redmi / POCO**: aktifkan *Autostart*, dan atur *Penghemat baterai* aplikasi ke *Tanpa batasan*; kunci aplikasi di layar recent.
- **Samsung**: tambahkan ke *Aplikasi yang tidak pernah tidur* dan keluarkan dari *Aplikasi tidur*.
- **OPPO / Realme / OnePlus / Vivo**: izinkan *Mulai otomatis* dan *Aktivitas latar belakang*; tanpa pembatasan baterai.
- **Lainnya**: lihat panduan per merek di dontkillmyapp.com (ada tombol langsung di aplikasi).

Setelah ponsel di-restart, layanan mulai sendiri bila sakelar utama masih aktif dan opsi *Mulai otomatis saat ponsel menyala* menyala. Layanan aksesibilitas juga ikut menyalakan mesin begitu aktif.

## Gambar dan tombol: Application ID

Gambar dari URL dan tombol memerlukan **Application ID**:

1. Buka Discord Developer Portal, buat aplikasi baru (nama bebas).
2. Salin **Application ID** di halaman *General Information*.
3. Tempel di *Pengaturan → Akun & koneksi → Application ID*.

Tidak perlu mengunggah aset ke portal: URL gambar didaftarkan lewat endpoint `external-assets` milik Discord. Tanpa Application ID, presence tetap tampil sebagai teks saja (tanpa gambar, tanpa tombol). Tombol biasanya tidak terlihat di profilmu sendiri, hanya oleh orang lain.

## Templat

Dipakai di nama aktivitas, detail, status, teks gambar, dan aturan per aplikasi:

| Variabel | Isi |
|---|---|
| `{app}` | nama aplikasi yang sedang dibuka |
| `{pkg}` | nama paket aplikasi |
| `{battery}` | persen baterai |
| `{charging}` | ⚡ saat mengisi daya, kosong bila tidak |
| `{net}` | Wi-Fi / Seluler / Offline |
| `{model}` | model ponsel |
| `{time}` | jam sekarang |

Contoh: detail `Pakai {app}`, status `Baterai {battery} {charging}`. Kolom yang dikosongkan disembunyikan dari presence.

## Peta pengaturan

Dari layar utama, **Pengaturan tampilan & hemat daya**:

| Kategori | Isi |
|---|---|
| Akun & koneksi | status, AFK, perangkat yang dilaporkan, Application ID |
| Deteksi aplikasi | aksesibilitas atau Usage Stats, interval polling, tunda perubahan (debounce), perilaku di layar utama, mode semua/terdaftar, daftar abaikan |
| Tampilan presence | jenis aktivitas, nama, detail, status, timer, gambar besar dan kecil beserta teks, dua tombol, URL siaran |
| Hemat daya & aktif 24 jam | aksi saat layar mati (putus / hapus presence / biarkan) dan jedanya, wake lock, Wi-Fi saja, baterai minimum, kirim ulang berkala, mulai otomatis saat boot |
| Cadangan | salin/tempel pengaturan, kembalikan ke bawaan |

**Aturan per-aplikasi** (layar utama): ketuk aplikasi untuk menyembunyikannya, memaksanya tampil, atau memberi nama, detail, status, dan gambar khusus.

Catatan: AFK bawaannya aktif agar notifikasi Discord tetap masuk ke ponselmu saat presence tampil.

## Pemecahan masalah

| Gejala | Yang dicek |
|---|---|
| "Token ditolak: login ulang" | Token sudah tidak berlaku (ganti kata sandi, keluar dari semua perangkat). Login ulang. |
| Presence tidak muncul | Privasi Aktivitas di Discord; status jangan "Tak terlihat"; lihat **Lihat log** di layar utama. |
| Aplikasi tidak terdeteksi | Layanan aksesibilitas mati (sistem mematikannya setelah force stop atau crash). Nyalakan lagi. |
| Mati sendiri setelah beberapa jam | Pembatas baterai pabrikan; ikuti bagian "Agar benar-benar 24 jam". |
| Gambar tidak tampil | Application ID kosong, URL bukan `https://`, atau gambar tidak bisa diunduh Discord. Log menyimpan alasannya. |
| Ikon Play Store tidak ketemu | Fitur ini eksperimental (membaca halaman Play Store); pakai gambar tetap. |
| Switch aksesibilitas abu-abu | Android 13+: *Info aplikasi → ⋮ → Izinkan setelan terbatas*. |

Log menyimpan 150 baris terakhir di memori saja, token disamarkan, dan bisa disalin dari layar utama.

## Privasi dan jaringan

Aplikasi hanya menghubungi:

- `gateway.discord.gg` (WebSocket) untuk presence
- `discord.com/api/v9/users/@me` untuk memverifikasi login, dan `discord.com/api/v9/applications/{id}/external-assets` untuk gambar
- `play.google.com`, hanya bila mode gambar "Ikon dari Play Store" dipilih

Tidak ada analitik, iklan, atau server milik pihak ketiga. `allowBackup` dimatikan. Token tidak pernah masuk ekspor pengaturan, log, atau notifikasi.

## Status pengujian

Sudah dijalankan dan lulus:

- Parser JSON streaming: uji diferensial pada ratusan dokumen acak (urutan kunci acak, noise bersarang, kunci umpan, unicode/escape) dibaca utuh, 1 byte, 7 byte, dan 4093 byte sekaligus, termasuk READY 8 MB di heap 64 MB.
- Klien WebSocket + Gateway melawan server Discord tiruan independen berbahasa Python: READY terfragmentasi 3 MB dengan ping terselip, IDENTIFY/RESUME, INVALID_SESSION, reconnect (op 7), kode tutup fatal 4004, deteksi koneksi zombie, penggabungan pembaruan presence, penutupan bersih (kode 1000).
- Pemeriksa konsistensi statis: kunci dan nilai bawaan pengaturan sama dengan kode, semua referensi resource ada, semua kelas di manifest ada.
- Kompilasi `javac` seluruh kode Java tanpa Android SDK: tidak ada kesalahan sintaks, dan tidak ada panggilan antar-kelas milik proyek yang tidak cocok (selama tidak melibatkan tipe Android, yang tidak bisa diperiksa tanpa SDK).
- Pembacaan baris demi baris seluruh lapisan Android terhadap API Android (manual, bukan kompilator): tanda tangan metode, level API vs `minSdk 26`, aturan foreground service Android 8 sampai 15, siklus hidup, dan alur token.

**Belum** dilakukan (butuh Android SDK dan perangkat):

- Build APK nyata (AGP/aapt2/R8) dan kompilasi terhadap `android.jar`.
- Review oleh orang lain atau alat otomatis yang berbeda dari penulis kode.
- Uji di perangkat: perilaku foreground service, aksesibilitas, boot, login WebView, dan pengaturan, di berbagai versi Android dan merek.
- Pengukuran RAM/baterai.
- Ekstraksi token otomatis dan pemindaian ikon Play Store bergantung pada halaman Discord/Google yang bisa berubah; keduanya punya jalur cadangan.

Kalau build atau uji pertama menemukan masalah, log `Lihat log` dan pesan error Gradle adalah titik awal yang paling berguna.

## Struktur proyek

```
app/src/main/java/dev/litepresence/
  core/        Java murni, tanpa Android: Ws (WebSocket), MiniJson, Gateway, Sched
  Engine       otak: menyusun presence, aturan layar/baterai/jaringan, jadwal
  PresenceService, A11yService, UsagePoller, BootReceiver
  Net, Assets, Rules, Cfg, Vault, Logx, State, HandlerSched, App
  MainActivity, SettingsActivity, AppsActivity, LoginActivity, Ui
app/src/main/res/   settings.xml (layar pengaturan), arrays.xml, ikon, tema
tools/              uji inti JVM dan pemeriksa konsistensi
.github/workflows/  build APK otomatis
```

Untuk pengembang:

```
bash tools/run_core_tests.sh        # perlu JDK 17+ dan python3
python3 tools/check_consistency.py  # kunci/default pengaturan, resource, manifest
```

Menambah pengaturan baru: tambahkan kunci dan nilai bawaan di `Cfg.java`, preferensinya di `res/xml/settings.xml`, dan pemeriksa konsistensi akan memastikan keduanya cocok.

## Catatan hukum

Proyek ini tidak berafiliasi dengan Discord maupun Kizzy. Protokol gateway dipelajari dari dokumentasi publik dan kode referensi KizzyRPC (Apache-2.0); tidak ada kode yang disalin. "Discord" adalah merek dagang pemiliknya. Pakai dengan risiko sendiri.
