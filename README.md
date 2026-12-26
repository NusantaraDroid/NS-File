# NS-File

File manager Jetpack Compose + core Rust, dengan ADB nirkabel bawaan dan terminal shell.

## Dukungan Android
Android 8.0 (API 26) ke atas. Perbedaan di versi lama:

| Fitur | Android 8–10 | Android 11+ |
|---|---|---|
| Izin file | Izin penyimpanan biasa | Akses semua file |
| `Android/data`, `obb` | Terbuka langsung | Lewat ADB atau root |
| ADB | `adb tcpip 5555` dari PC | Pairing nirkabel |
| Kategori dan Terbaru | Pindai folder | Indeks media |
| Kartu SD | Hanya baca (tulis butuh root) | Baca dan tulis |

Blur kaca asli aktif di Android 12L ke atas dengan RAM 4 GB atau lebih; selain itu memakai kaca tanpa blur.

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
Android 8–10: aktifkan USB debugging, jalankan `adb tcpip 5555` dari PC, lalu Akses ADB / root >
Sambungkan dan pilih Izinkan. Ulangi setelah HP dinyalakan ulang.

Android 11 ke atas:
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


## Lisensi
Copyright © 2026 NS-File.
developed by Irul azam
support by NSD TEAM

Proyek NS-File dirilis di bawah lisensi Apache-2.0. Lihat berkas `LICENSE`.
