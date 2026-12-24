package com.example.nsfile.ui

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.StatFs
import android.os.storage.StorageManager
import android.text.format.Formatter
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import com.example.nsfile.core.*
import dev.chrisbanes.haze.*
import java.io.File
import kotlinx.coroutines.*

// Disimpan di luar composable supaya posisi beranda tidak hilang saat kembali.
private val homeScroll = ScrollState(0)
private var sourcesOpen by mutableStateOf(true)

private val BLUE = Color(0xFF0A74FF)
private val GREEN = Color(0xFF12B83F)
private val PURPLE = Color(0xFF7C4DFF)
private val ORANGE = Color(0xFFFF8A2A)
private val GRAY = Color(0xFF8E98A8)

@Composable
private fun Modifier.card(): Modifier {
    val dark = isDark()
    val shape = RoundedCornerShape(22.dp)
    return clip(shape).background(if (dark) Color.White.copy(.07f) else Color.White.copy(.85f))
        .border(1.dp, (if (dark) Color(0xFF9AA8D0) else Color.Black).copy(if (dark) .25f else .08f), shape)
}

/** Total dan sisa penyimpanan internal, sesuai angka di Pengaturan Android. */
private fun storage(context: Context): Pair<Long, Long> = runCatching {
    val s = context.getSystemService(StorageStatsManager::class.java)!!
    s.getTotalBytes(StorageManager.UUID_DEFAULT) to s.getFreeBytes(StorageManager.UUID_DEFAULT)
}.getOrElse { StatFs(BrowserState.home).let { it.totalBytes to it.availableBytes } }

private fun browse(dir: String = BrowserState.home, category: Category? = null, search: Boolean = false) {
    BrowserState.enter(dir, category)
    BrowserState.searching = search
    Nav.go(Screen.Browser)
}

@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val haze = remember { HazeState() }
    val home = BrowserState.home
    val changes by Ops.changes.collectAsState()
    val space by produceState<Pair<Long, Long>?>(null, changes) {
        value = withContext(Dispatchers.IO) { runCatching { storage(context) }.getOrNull() }
    }
    var menu by remember { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxSize().hazeSource(haze), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Backdrop()
                Column(Modifier.widthIn(max = 600.dp).fillMaxSize().statusBarsPadding()
                    .verticalScroll(homeScroll).navigationBarsPadding().padding(16.dp, 4.dp, 16.dp, 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("NS-File", Modifier.weight(1f), fontSize = 34.sp, fontWeight = FontWeight.Bold)
                        IconBtn("search", "Cari file") { browse(search = true) }
                        Box {
                            IconBtn("more", "Opsi lain") { menu = true }
                            DropdownMenu(menu, { menu = false }) {
                                @Composable
                                fun entry(label: String, go: () -> Unit) =
                                    DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; go() })
                                entry(if (Opts.hidden) "Sembunyikan file tersembunyi" else "Tampilkan file tersembunyi") {
                                    Opts.hidden = !Opts.hidden; Opts.save()
                                }
                                entry("Android/data") { browse("$home/Android/data") }
                                entry("Android/obb") { browse("$home/Android/obb") }
                                entry("Root ( / )") { browse("/") }
                                entry("Tentang") { Nav.go(Screen.About) }
                            }
                        }
                    }

                    // Kartu penyimpanan: ketuk untuk menjelajah.
                    Column(Modifier.fillMaxWidth().card().clickable { browse() }.padding(20.dp)) {
                        val total = space?.first ?: 0L
                        val free = space?.second ?: 0L
                        fun size(b: Long) = if (space == null) "…" else Formatter.formatFileSize(context, b)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(ic("folder"), null, Modifier.size(48.dp), tint = BLUE)
                            Column(Modifier.padding(start = 16.dp)) {
                                Text("Penyimpanan")
                                Text(size(total - free), fontSize = 30.sp, fontWeight = FontWeight.Bold)
                                Text("dari ${size(total)}", color = muted, fontSize = 13.sp)
                            }
                        }
                        LinearProgressIndicator(
                            { if (total > 0) ((total - free).toFloat() / total).coerceIn(0f, 1f) else 0f },
                            Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp).height(8.dp),
                            color = BLUE, drawStopIndicator = {}, gapSize = 0.dp)
                        Text("${size(free)} tersedia", color = muted, fontSize = 13.sp)
                    }

                    Heading("Akses cepat")
                    Tiles(listOf(
                        Quick("terminal", BLUE, "ADB & Root", "Akses perangkat") { Nav.go(Screen.Adb) },
                        Quick("pie", BLUE, "Analisis penyimpanan", "Ukuran & duplikat") { Nav.go(Screen.Analyzer) },
                        Quick("cube", PURPLE, "Kelola aplikasi", "Cadangkan APK") { Nav.go(Screen.Apps) },
                    ))
                    Tiles(listOf(
                        Quick("server", GREEN, "Server FTP", "Akses dari PC") { Nav.go(Screen.Ftp) },
                        Quick("delete", ORANGE, "Tempat sampah", "Pulihkan file") { Nav.go(Screen.Trash) },
                        Quick("gear", GRAY, "Pengaturan", "Preferensi aplikasi") { Nav.go(Screen.Options) },
                    ))

                    Heading("Kategori")
                    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                        CATEGORIES.filter { it.exts != null }.forEach { c ->
                            AssistChip({ browse(category = c) }, { Text(c.title) })
                        }
                    }

                    Row(Modifier.fillMaxWidth().clickable { sourcesOpen = !sourcesOpen },
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Heading("Sumber") }
                        Icon(ic(if (sourcesOpen) "up" else "down"), if (sourcesOpen) "Tutup" else "Buka")
                    }
                    if (sourcesOpen) {
                        val volumes = remember(changes) {
                            context.getSystemService(StorageManager::class.java)!!.storageVolumes
                                .filter { !it.isPrimary }.mapNotNull { v ->
                                    v.directory?.let { v.getDescription(context) to it.absolutePath }
                                }
                        }
                        Column(Modifier.fillMaxWidth().card()) {
                            Source("drive", BLUE, "Penyimpanan internal") { browse() }
                            volumes.forEach { (name, dir) -> Source("drive", PURPLE, name) { browse(dir) } }
                            Source("download", GREEN, "Unduhan") { browse("$home/Download") }
                            listOf("$home/Download/Bluetooth", "$home/Bluetooth").firstOrNull { File(it).isDirectory }
                                ?.let { dir -> Source("bluetooth", BLUE, "Bluetooth") { browse(dir) } }
                            remember(changes) { Prefs(context).bookmarks.sorted() }.forEach { m ->
                                Source("folder", ORANGE, File(m).name.ifEmpty { "/" }) { browse(m) }
                            }
                        }
                    }
                }
            }
        }
        LiquidBar(listOf(
            BarItem("folder", "Berkas") { browse() },
            BarItem("reload", "Terbaru") { browse(category = CATEGORIES.first()) },
            BarItem("terminal", "Terminal") { openTerminalAt(home) },
        ), haze, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(8.dp).widthIn(max = 360.dp))
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, Modifier.padding(top = 8.dp, start = 4.dp), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)

private class Quick(val icon: String, val color: Color, val title: String, val info: String, val go: () -> Unit)

@Composable
private fun Tiles(items: List<Quick>) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(10.dp)) {
        items.forEach { q ->
            Column(Modifier.weight(1f).fillMaxHeight().card().clickable(onClick = q.go).padding(6.dp, 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(ic(q.icon), null, Modifier.size(34.dp), tint = q.color)
                Text(q.title, Modifier.padding(top = 10.dp, bottom = 4.dp), fontSize = 13.sp, lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                Text(q.info, fontSize = 11.sp, lineHeight = 14.sp, textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Source(icon: String, color: Color, label: String, go: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = go).padding(16.dp, 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(color), Alignment.Center) {
            Icon(ic(icon), null, Modifier.size(22.dp), tint = Color.White)
        }
        Text(label, Modifier.weight(1f).padding(start = 16.dp), maxLines = 1)
        Icon(ic("chevron"), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
