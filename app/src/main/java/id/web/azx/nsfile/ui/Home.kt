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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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

@Composable
private fun Modifier.card(): Modifier = elevatedCard(RoundedCornerShape(22.dp))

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
                                fun entry(label: String, last: Boolean = false, go: () -> Unit) {
                                    DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; go() })
                                    if (!last) Separator()
                                }
                                entry(if (Opts.hidden) "Sembunyikan file tersembunyi" else "Tampilkan file tersembunyi") {
                                    Opts.hidden = !Opts.hidden; Opts.save()
                                }
                                entry("Android/data") { browse("$home/Android/data") }
                                entry("Android/obb") { browse("$home/Android/obb") }
                                entry("Root ( / )") { browse("/") }
                                entry("Tentang", last = true) { Nav.go(Screen.About) }
                            }
                        }
                    }

                    // Kartu penyimpanan: ketuk untuk menjelajah.
                    Column(Modifier.fillMaxWidth().card().clickable { browse() }.padding(20.dp)) {
                        val total = space?.first ?: 0L
                        val free = space?.second ?: 0L
                        fun size(b: Long) = if (space == null) "…" else Formatter.formatFileSize(context, b)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FolderGlyph(FolderColor, 76.dp)
                            Column(Modifier.padding(start = 18.dp)) {
                                Text("Penyimpanan", color = muted, fontSize = 15.sp)
                                Text(size(total - free), fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold)
                                Text("dari ${size(total)}", color = muted, fontSize = 13.sp)
                            }
                        }
                        StorageBar(total, total - free, changes)
                        Text("${size(free)} tersedia", Modifier.padding(top = 8.dp), color = muted, fontSize = 13.sp)
                    }

                    Heading("Akses cepat")
                    Tiles(listOf(
                        Quick("adb", "ADB & root", Accent.Blue) { Nav.go(Screen.Adb) },
                        Quick("analyze", "Analisis", Accent.Violet) { Nav.go(Screen.Analyzer) },
                        Quick("apps", "Aplikasi", Accent.Green) { Nav.go(Screen.Apps) },
                        Quick("ftp", "FTP", Accent.Orange) { Nav.go(Screen.Ftp) },
                        Quick("trash", "Sampah", Accent.Blue) { Nav.go(Screen.Trash) },
                        Quick("settings", "Pengaturan", Accent.Slate) { Nav.go(Screen.Options) },
                    ))

                    Heading("Kategori")
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                        Arrangement.spacedBy(8.dp)) {
                        CATEGORIES.filter { it.exts != null }.forEach { c ->
                            CategoryChip(c) { browse(category = c) }
                        }
                    }

                    Row(Modifier.fillMaxWidth().clickable { sourcesOpen = !sourcesOpen },
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Heading("Sumber") }
                        Icon(ic(if (sourcesOpen) "up" else "down"), if (sourcesOpen) "Tutup" else "Buka")
                    }
                    if (sourcesOpen) {
                        val volumes = remember(changes) { storageVolumes(context).filter { !it.primary } }
                        Column(Modifier.fillMaxWidth().card()) {
                            Source("drive", "Penyimpanan internal") { browse() }
                            volumes.forEach { v -> Source("drive", v.name) { browse(v.path) } }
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
            BarItem("home", "Beranda") {},
            BarItem("folder", "Files") { browse() },
            BarItem("reload", "Terbaru") { browse(category = CATEGORIES.first()) },
            BarItem("terminal", "Terminal") { openTerminalAt(home) },
            BarItem("gear", "Pengaturan") { Nav.go(Screen.Options) },
        ), haze, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp, 8.dp).widthIn(max = 420.dp),
            selected = 0)
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, Modifier.padding(top = 8.dp, start = 4.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)

@Composable
private fun CategoryChip(c: Category, go: () -> Unit) {
    val icon = when (c.title) {
        "Gambar" -> "image"
        "Video" -> "video"
        "Audio" -> "music"
        "APK" -> "cube"
        "Arsip" -> "archive"
        else -> "file"
    }
    Row(Modifier.elevatedCard(RoundedCornerShape(16.dp)).clickable(onClick = go).padding(14.dp, 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(ic(icon), null, Modifier.size(22.dp))
        Text(c.title, Modifier.padding(start = 8.dp), fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

private class Quick(val icon: String, val title: String, val color: Color, val go: () -> Unit)

@Composable
private fun Tiles(items: List<Quick>) {
    items.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(10.dp)) {
            row.forEach { q ->
                Column(Modifier.weight(1f).fillMaxHeight().card().clickable(onClick = q.go).padding(6.dp, 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(duo(q.icon), null, Modifier.size(36.dp), tint = q.color)
                    Text(q.title, Modifier.padding(top = 10.dp), fontSize = 13.sp, lineHeight = 16.sp,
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
        Icon(ic(icon), null, Modifier.size(22.dp))
        Text(label, Modifier.weight(1f).padding(start = 14.dp), maxLines = 1, fontSize = 14.sp)
        Icon(ic("chevron"), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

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
    LaunchedEffect(changes) {
        val prefs = Prefs(context)
        if (usageCache == null) usageCache = prefs.usage
        val fresh = withContext(Dispatchers.IO) {
            val home = BrowserState.home
            val check = { ensureActive() }
            MediaIndex.orElse(
                { MediaIndex.usage(home, CATEGORIES.mapNotNull { it.exts }, check) },
                { scanUsage(home) })
        }
        usageCache = fresh
        prefs.usage = fresh
    }
    val scan = usageCache
    val names = CATEGORIES.filter { it.exts != null }.map { it.title } + "Lainnya" + "Sistem & aplikasi"
    // Sisa dari yang terpakai (tidak bisa dipindai) dianggap sistem dan aplikasi.
    val parts = if (scan == null) emptyList() else scan.toList() + (used - scan.sum()).coerceAtLeast(0)
    // Urut dari yang terbesar, dipakai oleh bar dan keterangan.
    val order = parts.indices.filter { parts[it] > 0 }.sortedByDescending { parts[it] }
    Canvas(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 12.dp).height(12.dp)
        .clip(RoundedCornerShape(6.dp)).background(Accent.Slate.copy(.20f))) {
        if (total <= 0) return@Canvas
        // Sebelum hasil pindai ada, tampilkan yang terpakai dengan warna netral.
        if (scan == null) return@Canvas drawRect(Accent.Slate, size = Size(size.width * used / total, size.height))
        val scale = size.width / maxOf(total, parts.sum())
        var x = 0f
        order.forEach { i ->
            // Bagian kecil tetap terlihat minimal 3dp.
            val w = maxOf(parts[i] * scale, 3.dp.toPx())
            drawRect(categoryColor(names[i]), Offset(x, 0f), Size(w - 1.dp.toPx(), size.height))
            x += w
        }
    }
    if (scan == null) Text("Menghitung isi…", fontSize = 12.sp)
    else order.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
            pair.forEach { i ->
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(categoryColor(names[i])))
                    Text(" ${names[i]} ${Formatter.formatShortFileSize(context, parts[i])}", fontSize = 12.sp, maxLines = 1)
                }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}
