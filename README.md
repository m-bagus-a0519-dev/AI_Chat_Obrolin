# Obrolin — klien chat AI native Android (pribadi)

Kotlin + Jetpack Compose (Material 3), Room, OkHttp (SSE). Memakai API yang OpenAI-compatible
(`POST /chat/completions`, `GET /models`): NusaGate bawaan, plus penyedia lain seperti Kenari.

## Cara build

1. Buka folder ini di **Android Studio** (Ladybug 2024.2 atau lebih baru) › *Open*.
2. Tunggu Gradle sync (Gradle 8.11.1, AGP 8.7.3, Kotlin 2.1.0).
3. *Run* ke HP (minSdk 26 = Android 8.0). Update menimpa versi lama; data tetap aman (migrasi database).
4. Tes otomatis: panel Gradle › `app › Tasks › verification › testDebugUnitTest`, atau `./gradlew testDebugUnitTest`.

> Proyek ditulis tanpa bisa dikompilasi di lingkungan pembuatnya. Kalau build/run error,
> kirim pesan error-nya (Logcat, filter `FATAL`).

## Catatan versi

- **0.4.0**: **agen + visual**.
  - **Jalankan kode**: model yang mendukung function calling bisa memanggil `run_javascript` untuk menghitung
    dengan tepat (sandbox `androidx.javascriptengine`, proses terisolasi, tanpa internet, maks 10 detik & 64 MB,
    `Decimal` dari decimal.js, isi lampiran teks di `ATTACHMENTS`). Kode & hasilnya tampil di "Kode yang dijalankan".
  - **Batas agen**: maks langkah (3/5/8) dan batas biaya per jawaban (Pengaturan › Agen & alat). Model yang menolak
    alat (error 400) otomatis diingat dan dijawab tanpa alat.
  - **Grafik** (blok ```chart, Chart.js) dan **diagram/flowchart** (blok ```mermaid, Mermaid) digambar langsung di
    chat, offline. Layar penuh dengan zoom, simpan/bagikan PNG (dan SVG untuk diagram), tombol "Perbaiki" bila gagal.
  - **Pratinjau HTML/CSS/JS**: tombol ▶ Pratinjau di blok ```html (blok css/js digabung). Berjalan di proses
    terpisah tanpa akses data app; internet diblokir (bisa izinkan CDN), ukuran HP/Tablet/Desktop, konsol,
    edit cepat, simpan/bagikan .html, "Perbaiki" mengirim error ke kolom ketik.
  - Versi iPhone ikut menampilkan grafik, diagram, pratinjau HTML (iframe sandbox), dan jejak kode.
  - Database v5 (kolom `toolTrace`, `toolCall`) dengan migrasi dari v4.

- **0.3.0**: **akses dari iPhone/perangkat lain** lewat Wi-Fi/hotspot yang sama atau Tailscale. Android menjadi server
  (server HTTP kecil di dalam app), iPhone membuka tampilan web di Safari: chat (streaming), riwayat + cari,
  pilih model, Cari web/Baca link (Kenari), pemakaian, lampiran file teks kecil, chat privat dengan PIN khusus.

- **0.2.0**: ringkasan & judul otomatis, Bandingkan 2 model, folder & tag, backup ekspor/impor (opsional bersandi),
  batas harian + notifikasi (jawaban selesai, saldo habis), dukungan Kenari (harga otomatis, model non-chat disaring,
  Cari web/Baca link/Cari di X/Waktu sekarang + daftar sumber), streaming tetap jalan di latar belakang
  (foreground service), markdown lengkap (tabel, link bisa diketuk, kutipan, checklist, rumus), proses berpikir,
  edit 5 pesan terakhir & edit jawaban, foto dari kamera, Bagikan ke Obrolin, tema manual, tes otomatis.
- **0.1.1**: perbaikan force close setelah update (indeks database di luar skema Room). Format "16,0K" → "16K".

## Fitur

**Chat**
- Streaming, Stop, ulangi, salin / salin teks polos, simpan (bintang), bacakan (TTS), input suara.
- Markdown: judul, tebal/miring, daftar & checklist, kode + blok kode, **tabel**, **link bisa diketuk**, kutipan, garis, blok rumus.
- **Proses berpikir** model (reasoning) dalam kotak yang bisa dibuka-tutup.
- **Edit pesan**: 5 pesan user terakhir bisa diedit di tempat (jawaban sesudahnya dibuat ulang); jawaban AI bisa diedit;
  pesan lama: "Edit & buat cabang".
- **Cabang percakapan** dari jawaban mana pun.
- **Bandingkan 2 model** (≈2× biaya): dua jawaban berdampingan, pilih yang dipakai sebagai konteks.
- Lampiran: TXT/kode/CSV/JSON, PDF berteks, DOCX, gambar, **foto dari kamera**; **Bagikan ke Obrolin** dari app lain.
- **Jawaban tetap ditulis saat app ditinggal** (notifikasi "sedang menulis"), lalu notifikasi saat selesai.

**Hemat token**
- Anggaran konteks 8K/16K/32K/Maks + **ringkasan otomatis** pesan lama (sekali, dengan model murah).
- **Judul otomatis** setelah jawaban pertama.
- Biaya per pesan, layar Pemakaian (per model / per percakapan), Info percakapan per model (termasuk judul & ringkasan).
- **Batas harian & bulanan** dengan konfirmasi; notifikasi saldo habis (402).

**Penyedia**
- Multi-penyedia, satu aktif. NusaGate bawaan; tambah penyedia OpenAI-compatible lain.
- **Kenari** (`https://kenari.id/v1`, key `kn-...`): harga dibaca otomatis (micro-IDR → Rp per 1 jt token),
  model gambar/audio/video disaring, badge **Gratis** untuk model `:free`, tombol alat:
  **Cari web**, **Baca isi link**, **Cari di X**, **Waktu sekarang** (`kenari:web_search` dll), sumber tampil sebagai link.
- API key di Pengaturan, simpan **Mudah** atau **Aman** (Keystore).

**Pengelolaan**
- Riwayat dengan cari judul & isi, sematkan, ganti nama, **folder & tag** (filter di drawer).
- **Chat privat** (sidik jari/PIN, terenkripsi, screenshot diblokir).
- **Backup ekspor/impor** JSON, opsional bersandi (AES-GCM). Chat privat hanya ikut bila bersandi. API key tidak ikut.
- Tema: ikuti sistem / terang / gelap.

## Akses dari iPhone (0.3.0)

1. Di Android: **Pengaturan › Akses dari iPhone / perangkat lain › Atur**, nyalakan **Aktifkan server**.
2. Layar itu menampilkan **PIN pairing** dan **alamat + QR** (Wi-Fi, Hotspot HP ini, Tailscale).
3. Di iPhone: scan QR atau ketik alamatnya di Safari (mis. `http://192.168.1.5:8080`), masukkan PIN, beri nama perangkat.
4. Supaya terasa seperti app: Safari › Bagikan › **Tambahkan ke Layar Utama**.
5. Chat privat dari iPhone: atur **PIN privat** di layar yang sama; di iPhone buka menu Chat privat lalu masukkan PIN (sesi 15 menit).

Keamanan: server menolak alamat di luar jaringan lokal & Tailscale (100.64.0.0/10, fd00::/8), tiap perangkat wajib pairing
(token per perangkat, bisa dicabut), PIN salah 5× = dikunci 5 menit, API key tidak pernah keluar dari Android.
Server mati otomatis bila tidak dipakai (15/30/60 menit atau tidak pernah) dan bisa dimatikan dari notifikasi.

### Tailscale (akses dari jauh)

1. Buat akun Tailscale (paket Personal gratis untuk pemakaian pribadi), mis. login dengan Google.
2. Pasang app Tailscale di HP Android ini dan iPhone, login dengan akun yang sama, nyalakan di keduanya.
3. Nyalakan server Obrolin; alamat berlabel **Tailscale** (100.x.x.x) muncul. Buka alamat itu di Safari iPhone.

Catatan: Android harus menyala & online (sebaiknya dicas di rumah); Android hanya bisa satu VPN aktif;
jangan aktifkan Tailscale Funnel. Lalu lintas di dalam Tailscale sudah terenkripsi, jadi HTTP biasa tetap aman.

## Belum ada

- Pilihan "kirim penuh / pilih halaman / ringkas dulu" untuk file besar (sekarang: peringatan).
- PDF hasil scan (OCR).
- Pencarian web untuk penyedia selain Kenari (butuh search API sendiri).
- Agen hanya punya satu alat (jalankan JavaScript); belum ada baca/tulis file, ambil halaman web, atau Python.
- NusaGate belum terkonfirmasi mendukung function calling; bila ditolak, jawaban otomatis tanpa alat.
- Rumus LaTeX dirender sebagai teks monospace, belum sebagai notasi matematika.
- File gambar lampiran tidak ikut backup.
- Versi iPhone (web) belum punya: lampiran gambar/PDF, Bandingkan model, folder/tag, edit/cabang, ulangi otomatis.
- Server web memakai HTTP (bukan HTTPS); aman di jaringan rumah & Tailscale, jangan dipakai di Wi-Fi publik.

## Struktur

```
app/src/main/java/com/obrolin/
├─ ObrolinApp.kt            // AppContainer (DI manual)
├─ data/db/                 // Entities, DAO, AppDatabase (Room v5 + migrasi)
├─ data/remote/ApiClient.kt // SSE (konten, reasoning, sumber), non-stream, /models, error parser
├─ data/secure/Secure.kt    // ApiKeyStore (Mudah/Aman), PrivateCrypto, PrivateVault
├─ data/repo/               // Provider, Model (+ ModelParser, tabel NusaGate), Chat, Settings
├─ domain/                  // ContextBuilder, Cost, Tokens, UtilityPrompts, FileExtractor, Agent (tool call, jejak, pembungkus JS)
├─ engine/                  // ChatEngine (streaming + putaran agen), JsSandbox, StreamService, Notifier, BackupManager
├─ server/                  // MiniHttpServer, WebServer (API), WebAccess (pairing/PIN/IP), WebServerService
└─ ui/                      // MainActivity + navigasi, chat/ (Markdown, Visuals), preview/ (PreviewActivity), screens/, theme/
app/src/main/assets/web/   // Tampilan web untuk iPhone (index.html) + lib/ (Chart.js, Mermaid, obrolin-visual.js)
app/src/main/assets/sandbox/ // decimal.js untuk sandbox JavaScript
app/src/test/               // Unit test: biaya, konteks, parser model, error, markdown, filter IP, agen & pratinjau
```

Semua biaya di app adalah perkiraan (token × harga per 1 juta, dibulatkan ke atas). Angka resmi ada di Console penyedia.
Jangan bagikan APK berisi key; untuk orang lain pakai backend proxy (ubah Base URL penyedia).

Library pihak ketiga yang dibundel (MIT): Chart.js 4.6.3, Mermaid 12.4.1, decimal.js 10.6.0 — lihat `assets/web/lib/LICENSES.txt`.
