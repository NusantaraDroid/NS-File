# NS-File (Android 11+)

File manager Jetpack Compose + core Rust, dengan ADB nirkabel bawaan dan terminal shell asli.

## Build
1. Pasang Android Studio, NDK (lewat SDK Manager), dan Rust (rustup).
2. `rustup target add aarch64-linux-android x86_64-linux-android` lalu `cargo install cargo-ndk`
3. `sh rust/build.sh` (Windows: `powershell -File rust\build.ps1`)
4. Buka folder ini di Android Studio, Sync, lalu Run.

Ulangi langkah 3 setiap kode Rust berubah. Tanpa Android Studio: push ke GitHub, workflow `APK`
akan membangun dan mengunggah APK release (artefak `NSFile-release`).
Workflow butuh secret `NSFILE_KEYSTORE_B64` (keystore dalam base64) dan `NSFILE_PASS`; alias kunci `nsfile`.

## Fitur
- Jelajah: daftar/kotak, thumbnail, tab, breadcrumb, penanda, kartu SD/USB, file tersembunyi, urutkan.
- Operasi: pilih banyak, salin/pindah (progres, batal, konflik), ganti nama massal, tempat sampah,
  properti, chmod, checksum MD5/SHA-1/SHA-256.
- Arsip: buat ZIP (AES), ekstrak ZIP/7z/TAR/GZ/BZ2/XZ.
- Cari, kategori, file terbaru, analisis penyimpanan dan duplikat.
- Penampil: teks (edit), gambar, audio/video, PDF, hex, isi arsip, info APK.
- Aplikasi: cadangkan APK, copot; dengan ADB: paksa berhenti, nonaktifkan, hapus data.
- Server FTP untuk akses dari PC.
- Terminal: shell PTY, shell ADB, dan root.

## Akses folder terbatas
Menu > Akses ADB / root > Mulai pairing. Buka Debugging nirkabel > "Sambungkan perangkat dengan kode",
lalu ketik kodenya di notifikasi. Butuh Wi-Fi. Setelah HP dinyalakan ulang, nyalakan lagi Debugging
nirkabel (pairing tidak perlu diulang).

ADB memberi hak user `shell`: `Android/data`, `Android/obb`. Data privat `/data/data` butuh root.

## Tangkapan layar

| | | |
|---|---|---|
| ![Berkas](docs/berkas.jpg) | ![Beranda](docs/beranda.jpg) | ![Analisis](docs/analisis.jpg) |
| *Berkas* | *Beranda* | *Analisis penyimpanan* |
| ![Menu alat](docs/menu-alat.jpg) | ![FTP](docs/ftp.jpg) | ![ADB/root](docs/adb-root.jpg) |
| *Menu alat* | *Server FTP* | *Akses ADB/root* |

## Keamanan
- Kunci ADB aplikasi ini setara akses shell ke HP. Disimpan di penyimpanan privat, backup dimatikan.
- Matikan Debugging nirkabel bila tidak dipakai.
- FTP tidak terenkripsi: hanya untuk jaringan tepercaya.

## Belum ada
RAR, klien SMB/SFTP/FTP, cloud, dua panel, brankas terenkripsi, menjadi pemilih file untuk aplikasi lain.

## Struktur
- `rust/src/ops.rs`, `arch.rs`: operasi file (dipakai langsung maupun lewat ADB/root)
- `rust/src/pty.rs`, `term.rs`, `ftp.rs`, `bin/nsd.rs`
- `app/src/main/java/id/web/azx/nsfile/{core,adb,term,ui}`

## Lisensi
Copyright © 2026 Irul Azam (NusantaraDroid). Proyek NS-File dirilis di bawah lisensi Apache-2.0. Lihat berkas `LICENSE`.
