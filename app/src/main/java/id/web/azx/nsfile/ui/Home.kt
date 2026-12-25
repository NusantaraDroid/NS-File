package id.web.azx.nsfile.ui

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
import id.web.azx.nsfile.core.*
import dev.chrisbanes.haze.*
import java.io.File
import kotlinx.coroutines.*

// Disimpan di luar composable supaya posisi beranda tidak hilang saat kembali.
private val homeScroll = ScrollState(0)
private var sourcesOpen by mutableStateOf(true)

private val GRAY = Color(0xFF9AA5B5)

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
                            Icon(ic("folder"), null, Modifier.size(48.dp), tint = GRAY)
                            Column(Modifier.padding(start = 16.dp)) {
                                Text("Penyimpanan")
                                Text(size(total - free), fontSize = 30.sp, fontWeight = FontWeight.Bold)
                                Text("dari ${size(total)}", color = muted, fontSize = 13.sp)
                            }
                        }
                        StorageBar(total, total - free, changes)
                        Text("${size(free)} tersedia", color = muted, fontSize = 13.sp)
                    }

                    Heading("Akses cepat")
                    Tiles(listOf(
                        Quick("terminal", "ADB & root") { Nav.go(Screen.Adb) },
                        Quick("pie", "Analisis") { Nav.go(Screen.Analyzer) },
                        Quick("cube", "Aplikasi") { Nav.go(Screen.Apps) },
                        Quick("server", "FTP") { Nav.go(Screen.Ftp) },
                        Quick("delete", "Sampah") { Nav.go(Screen.Trash) },
                        Quick("gear", "Pengaturan") { Nav.go(Screen.Options) },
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
                            Source("drive", "Penyimpanan internal") { browse() }
                            volumes.forEach { (name, dir) -> Source("drive", name) { browse(dir) } }
                            Source("download", "Unduhan") { browse("$home/Download") }
                            listOf("$home/Download/Bluetooth", "$home/Bluetooth").firstOrNull { File(it).isDirectory }
                                ?.let { dir -> Source("bluetooth", "Bluetooth") { browse(dir) } }
                            remember(changes) { Prefs(context).bookmarks.sorted() }.forEach { m ->
                                Source("folder", File(m).name.ifEmpty { "/" }) { browse(m) }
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

private class Quick(val icon: String, val title: String, val go: () -> Unit)

@Composable
private fun Tiles(items: List<Quick>) {
    val color = GRAY
    items.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(10.dp)) {
            row.forEach { q ->
                Column(Modifier.weight(1f).fillMaxHeight().card().clickable(onClick = q.go).padding(6.dp, 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(ic(q.icon), null, Modifier.size(28.dp), tint = color)
                    Text(q.title, Modifier.padding(top = 8.dp), fontSize = 11.sp, lineHeight = 13.sp,
                        fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 1)
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Source(icon: String, label: String, go: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = go).padding(16.dp, 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(GRAY), Alignment.Center) {
            Icon(ic(icon), null, Modifier.size(19.dp), tint = Color.White)
        }
        Text(label, Modifier.weight(1f).padding(start = 14.dp), maxLines = 1, fontSize = 14.sp)
        Icon(ic("chevron"), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val SEGMENT_COLORS = listOf(Color(0xFF4CAF50), Color(0xFFE53935), Color(0xFFFF9800), Color(0xFF2196F3),
    Color(0xFF9C27B0), Color(0xFFFFC107), Color(0xFF00BCD4), GRAY)

/** Hasil pindai terakhir, supaya warna langsung tampil saat kembali ke beranda. */
private var usageCache by mutableStateOf<LongArray?>(null)

/** Byte per kategori di penyimpanan bersama; elemen terakhir = file lainnya. */
private fun CoroutineScope.scanUsage(home: String): LongArray {
    val types = CATEGORIES.mapNotNull { it.exts }
    val sum = LongArray(types.size + 1)
    File(home).walkTopDown().forEach { f ->
        ensureActive()
        if (f.isFile) {
            val ext = f.extension.lowercase()
            val i = types.indexOfFirst { ext in it && ext != "ts" }
            sum[if (i < 0) types.size else i] += f.length()
        }
    }
    return sum
}

@Composable
private fun StorageBar(total: Long, used: Long, changes: Any?) {
    val context = LocalContext.current
    LaunchedEffect(changes) { usageCache = withContext(Dispatchers.IO) { scanUsage(BrowserState.home) } }
    val scan = usageCache
    val names = CATEGORIES.filter { it.exts != null }.map { it.title } + "Lainnya" + "Sistem & aplikasi"
    // Sisa dari yang terpakai (tidak bisa dipindai) dianggap sistem dan aplikasi.
    val parts = if (scan == null) emptyList() else scan.toList() + (used - scan.sum()).coerceAtLeast(0)
    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp).height(10.dp).clip(RoundedCornerShape(5.dp))
        .background(GRAY.copy(.25f))) {
        val shown = if (scan == null) listOf(used to GRAY) else parts.mapIndexed { i, b -> b to SEGMENT_COLORS[i] }
        var drawn = 0f
        if (total > 0) shown.forEach { (bytes, color) ->
            val w = (bytes.toFloat() / total).coerceIn(0f, 1f - drawn)
            if (w > 0f) {
                drawn += w
                Box(Modifier.weight(w).fillMaxHeight().background(color))
            }
        }
        if (drawn < 1f) Spacer(Modifier.weight(1f - drawn))
    }
    if (scan == null) Text("Menghitung isi…", fontSize = 12.sp)
    else parts.indices.filter { parts[it] > 0 }.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth()) {
            pair.forEach { i ->
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(SEGMENT_COLORS[i]))
                    Text(" ${names[i]} ${Formatter.formatShortFileSize(context, parts[i])}", fontSize = 12.sp, maxLines = 1)
                }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}
