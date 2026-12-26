package id.web.azx.nsfile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val DOCS = listOf(
    "Apa itu NS-File" to
        "Pengelola file Android dengan ADB nirkabel dan terminal bawaan. Tampilannya memakai " +
        "Jetpack Compose, pemrosesan filenya memakai inti berbahasa Rust.",
    "Cara kerja aplikasi" to
        "• File biasa diproses langsung oleh inti Rust.\n" +
        "• Android/data, Android/obb, dan folder sistem dialihkan ke helper lewat ADB atau root.\n" +
        "• Kategori, file terbaru, dan bar penyimpanan membaca indeks file bawaan Android. " +
        "Kalau indeks gagal, folder dipindai satu per satu.",
    "Mengelola file" to
        "• Tekan lama atau ketuk ⋮ untuk memilih, lalu salin, pindah, hapus, atau bagikan.\n" +
        "• Tombol Tambah membuat file atau folder baru.\n" +
        "• Saat mengunggah dari web atau aplikasi lain, pilih NS-File di pemilih file.\n" +
        "• Arsip: buat ZIP (bisa AES), ekstrak ZIP, 7z, TAR, GZ, BZ2, dan XZ.\n" +
        "• Bila \"Hapus ke tempat sampah dulu\" aktif, file di penyimpanan bisa dipulihkan dari Sampah.",
    "Editor dan pratinjau" to
        "Teks dan kode bisa diedit. Tersedia pratinjau HTML (dengan console), Markdown, SVG, JSON, " +
        "dan CSV, serta penampil gambar, audio, video, PDF, hex, dan info APK.",
    "Akses ADB dan root" to
        "Android 11 ke atas:\n" +
        "1. Buka Akses ADB / root, lalu Mulai pairing (butuh Wi-Fi).\n" +
        "2. Buka Debugging nirkabel, pilih sambungkan perangkat dengan kode.\n" +
        "3. Ketik kodenya di notifikasi NS-File.\n\n" +
        "Setelah HP dinyalakan ulang, aktifkan lagi Debugging nirkabel. ADB hanya memberi hak shell; " +
        "data privat /data/data butuh root.\n\n" +
        "Android 8–10: jalankan adb tcpip 5555 dari PC, lalu tekan Sambungkan dan pilih Izinkan.",
    "Remount dan build.prop" to
        "Butuh root (aktifkan \"Pakai root (su)\"). Keduanya ada di menu samping halaman Files. " +
        "Saat file sistem disimpan, versi asli dicadangkan sebagai .nsfile.bak. Sebagian kernel " +
        "menolak remount. Salah mengubah build.prop bisa membuat HP gagal menyala.",
    "Terminal dan modul Linux" to
        "Tersedia shell biasa, ADB, dan root. Modul Termux, Ubuntu, Debian, Kali, Fedora, Alpine, " +
        "dan Arch dijalankan lewat proot tanpa root; unduhannya sekali saja.",
    "Alat lain" to
        "• Analisis penyimpanan dan pencari file duplikat.\n" +
        "• Aplikasi: cadangkan APK dan copot; dengan ADB bisa paksa berhenti, nonaktifkan, hapus data.\n" +
        "• Server FTP untuk akses dari PC. FTP tidak terenkripsi, pakai hanya di jaringan tepercaya.",
)

/** Dokumentasi buka-tutup: hanya judul yang tampil sampai diketuk. */
@Composable
fun DocsSection() {
    val open = remember { mutableStateListOf<Int>() }
    Column(Modifier.fillMaxWidth()) {
        Text("Dokumentasi & cara kerja", Modifier.padding(start = 4.dp, bottom = 8.dp), fontWeight = FontWeight.Bold)
        Column(Modifier.fillMaxWidth().elevatedCard(RoundedCornerShape(18.dp))) {
            DOCS.forEachIndexed { i, (title, body) ->
                val expanded = i in open
                Row(Modifier.fillMaxWidth().clickable { if (!open.remove(i)) open.add(i) }.padding(16.dp, 14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Icon(ic(if (expanded) "up" else "down"), if (expanded) "Tutup" else "Buka", Modifier.size(20.dp))
                }
                AnimatedVisibility(expanded) {
                    Text(body, Modifier.padding(16.dp, 0.dp, 16.dp, 14.dp), fontSize = 13.sp, lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (i < DOCS.lastIndex) Separator()
            }
        }
    }
}
