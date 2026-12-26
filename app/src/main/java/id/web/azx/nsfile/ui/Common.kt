@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package id.web.azx.nsfile.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.text.format.Formatter
import android.util.LruCache
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.content.FileProvider
import id.web.azx.nsfile.core.*
import dev.chrisbanes.haze.*
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*

enum class Kind { TEXT, IMAGE, MEDIA, PDF, HEX, ARCHIVE }

sealed class Screen {
    data object Home : Screen()
    data object Browser : Screen()
    data object Terminal : Screen()
    data object Adb : Screen()
    data object Trash : Screen()
    data object Analyzer : Screen()
    data object Apps : Screen()
    data object Ftp : Screen()
    data object Options : Screen()
    data object About : Screen()
    data class Viewer(val path: String, val kind: Kind) : Screen()
}

object Nav {
    val stack = mutableStateListOf<Screen>(Screen.Home)
    fun go(screen: Screen) { stack.add(screen) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun replace(screen: Screen) { stack[stack.lastIndex] = screen }
    fun home() { while (stack.size > 1) back() }
    /** Kembali ke beranda lalu buka penjelajah file. */
    fun browse() { home(); go(Screen.Browser) }
}

/** Pengaturan yang langsung memengaruhi tampilan. */
object Opts {
    private var prefs: Prefs? = null
    var theme by mutableIntStateOf(1)
    var hidden by mutableStateOf(false)
    var grid by mutableStateOf(false)
    var sortBy by mutableIntStateOf(0)
    var sortDesc by mutableStateOf(false)
    var trash by mutableStateOf(true)
    /** HP RAM kecil: blur dimatikan dan thumbnail dibatasi. */
    var lowEnd = false
        private set

    /** Blur asli hanya di Android 12L ke atas (batas bawaan Haze); selain itu pakai kaca tiruan. */
    val blur: Boolean get() = !lowEnd && Build.VERSION.SDK_INT >= 32

    fun load(context: Context) {
        val p = Prefs(context.applicationContext)
        prefs = p
        val manager = context.getSystemService(android.app.ActivityManager::class.java)!!
        val memory = android.app.ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        lowEnd = manager.isLowRamDevice || memory.totalMem < (4L shl 30)
        theme = p.theme
        hidden = p.showHidden
        grid = p.grid
        sortBy = p.sortBy
        sortDesc = p.sortDesc
        trash = p.useTrash
    }

    fun save() {
        val p = prefs ?: return
        p.theme = theme
        p.showHidden = hidden
        p.grid = grid
        p.sortBy = sortBy
        p.sortDesc = sortDesc
        p.useTrash = trash
    }
}

val IMAGE_EXT = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp")
val VIDEO_EXT = setOf("mp4", "mkv", "webm", "3gp", "mov", "avi", "ts")
val AUDIO_EXT = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "amr", "mid")
val DOC_EXT = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "epub", "odt")
val ARCHIVE_EXT = setOf("zip", "7z", "tar", "gz", "bz2", "xz", "tgz", "tbz2", "txz", "jar", "apks", "xapk", "apkm", "aar", "cbz", "rar")
val TEXT_EXT = setOf("txt", "md", "json", "xml", "log", "kt", "kts", "java", "py", "rs", "sh", "conf", "cfg", "ini",
    "csv", "html", "htm", "css", "js", "ts", "yml", "yaml", "toml", "gradle", "properties", "prop", "c", "cpp",
    "h", "go", "jsx", "tsx", "mjs", "cjs", "pyw", "cc", "cxx", "hpp", "cs", "swift", "dart", "lua", "r", "pl",
    "bash", "zsh", "ps1", "bat", "cmd", "scss", "sass", "less", "vue", "svg", "env", "gitignore", "rb", "php", "sql", "srt", "vtt", "smali", "markdown", "tsv")

fun kindFor(ext: String): Kind? = when {
    ext in IMAGE_EXT -> Kind.IMAGE
    ext in VIDEO_EXT && ext != "ts" -> Kind.MEDIA
    ext in AUDIO_EXT -> Kind.MEDIA
    ext == "pdf" -> Kind.PDF
    ext in ARCHIVE_EXT && ext != "rar" -> Kind.ARCHIVE
    ext in TEXT_EXT -> Kind.TEXT
    else -> null
}

private fun iconColor(item: Item) = when {
    item.ext in IMAGE_EXT -> Accent.Green
    item.ext in AUDIO_EXT -> Accent.Orange
    item.ext in VIDEO_EXT -> Accent.Red
    item.ext == "apk" -> Accent.Teal
    item.ext in ARCHIVE_EXT -> Accent.Amber
    item.ext in DOC_EXT -> Accent.Blue
    else -> Accent.Slate
}

private fun iconName(item: Item) = when {
    item.dir -> "folder"
    item.ext in IMAGE_EXT -> "image"
    item.ext in AUDIO_EXT -> "music"
    item.ext in VIDEO_EXT -> "video"
    item.ext == "apk" -> "cube"
    item.ext in ARCHIVE_EXT -> "archive"
    else -> "file"
}

fun fmtSize(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)
fun fmtTime(millis: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(millis))

fun copyText(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)!!.setPrimaryClip(ClipData.newPlainText("NS-File", text))
    Ops.say("Disalin")
}

private fun mime(file: File) =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"

private fun uriFor(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.files", file)

fun openExternal(context: Context, file: File) {
    runCatching {
        val type = if (file.extension.equals("apk", true)) "application/vnd.android.package-archive" else mime(file)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uriFor(context, file), type)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, null))
    }.onFailure { Ops.say("Tidak bisa membuka file ini") }
}

/** Bagikan satu atau banyak file (folder diabaikan). */
fun share(context: Context, paths: List<String>) {
    Ops.scope.launch {
        runCatching {
            val files = withContext(Dispatchers.IO) { paths.map { Engine.materialize(it) }.filter { it.isFile } }
            if (files.isEmpty()) return@launch Ops.say("Folder tidak bisa dibagikan, kompres dulu")
            val uris = ArrayList(files.map { uriFor(context, it) })
            val intent = if (uris.size == 1) Intent(Intent.ACTION_SEND).setType(mime(files[0]))
                .putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(intent, null))
        }.onFailure { Ops.say("Gagal membagikan: ${it.message}") }
    }
}

private object Thumbs {
    val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8)
        .coerceIn(8L shl 20, 32L shl 20).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    val io = Dispatchers.IO.limitedParallelism(if (Opts.lowEnd) 2 else 4)

    fun load(context: Context, item: Item): Bitmap? = runCatching {
        val file = File(item.path)
        if (!file.canRead()) return@runCatching null
        when {
            item.ext in IMAGE_EXT -> imageThumbnail(file)
            item.ext in VIDEO_EXT -> videoThumbnail(file)
            item.ext == "apk" -> {
                val pm = context.packageManager
                val info = pm.getPackageArchiveInfo(item.path, 0)?.applicationInfo
                if (info == null) null else {
                    info.sourceDir = item.path
                    info.publicSourceDir = item.path
                    val icon = info.loadIcon(pm)
                    Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888).also {
                        icon.setBounds(0, 0, 144, 144)
                        icon.draw(android.graphics.Canvas(it))
                    }
                }
            }
            else -> null
        }
    }.getOrNull()
}

@Composable
fun FileIcon(item: Item, size: Dp) {
    val context = LocalContext.current
    val key = "${item.path}:${item.time}"
    val bitmap by produceState<Bitmap?>(Thumbs.cache.get(key), key) {
        if (value == null && !item.dir && (item.ext in IMAGE_EXT || item.ext in VIDEO_EXT || item.ext == "apk")) {
            value = withContext(Thumbs.io) {
                Thumbs.load(context, item)?.also { it.prepareToDraw(); Thumbs.cache.put(key, it) }
            }
        }
    }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        val b = bitmap
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)),
            contentScale = ContentScale.Crop)
        else if (item.dir) FolderGlyph(FolderColor, size)
        else if (langOf(item.path.substringAfterLast('/')) != null)
            Badge(langOf(item.path.substringAfterLast('/'))!!, size)
        else Box(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp))
            .background(iconColor(item).copy(alpha = .14f)), contentAlignment = Alignment.Center) {
            Icon(ic(iconName(item)), null, Modifier.size(size * .58f), tint = iconColor(item))
        }
    }
}

@Composable
fun isDark(): Boolean = when (Opts.theme) {
    1 -> false
    2 -> true
    else -> isSystemInDarkTheme()
}

@Composable
fun Backdrop(modifier: Modifier = Modifier.fillMaxSize()) {
    Box(modifier.background(MaterialTheme.colorScheme.background))
}

@Composable
fun Modifier.glass(haze: HazeState): Modifier {
    val dark = isDark()
    val shape = RoundedCornerShape(28.dp)
    return clip(shape)
        .then(if (!Opts.blur) Modifier.background(if (dark) Color(0xF21C1C1C) else Color(0xF2F7F7F7))
        else Modifier.hazeEffect(haze, HazeStyle(backgroundColor = if (dark) Color(0xFF121212) else Color(0xFFF7F7F7),
            tint = HazeTint(Color.White.copy(alpha = if (dark) .08f else .50f)), blurRadius = 32.dp, noiseFactor = .03f)))
        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(.6f),
            Color.White.copy(.05f), Color.White.copy(.3f))), shape)
}

fun cardColor(dark: Boolean, selected: Boolean = false): Color = when {
    selected -> if (dark) Color.White.copy(.18f) else Color.Black.copy(.09f)
    dark -> Color.White.copy(.08f)
    else -> Color.White
}

@Composable
fun Tile(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)
        .clip(RoundedCornerShape(18.dp))
        .background(cardColor(isDark(), selected))
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)
        .padding(12.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable
fun RowScope.Label(title: String, subtitle: String) {
    Column(Modifier.weight(1f).padding(start = 12.dp)) {
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotEmpty()) Text(subtitle, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = LocalContentColor.current.copy(alpha = .65f))
    }
}

/** Kerangka halaman alat: latar kaca, tombol kembali, judul. */
@Composable
fun Page(
    title: String,
    actions: @Composable RowScope.() -> Unit = {},
    onBack: () -> Unit = { Nav.back() },
    content: @Composable ColumnScope.() -> Unit,
) {
    val haze = remember { HazeState() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Backdrop(Modifier.fillMaxSize().hazeSource(haze))
        Column(Modifier.widthIn(max = 840.dp).fillMaxSize().systemBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp).glass(haze).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconBtn("back", "Kembali", onClick = onBack)
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                actions()
            }
            content()
        }
    }
}

/** Android 11+ membuka halaman "akses semua file"; Android 8–10 memunculkan dialog izin biasa. */
@Composable
fun FileAccessButton() {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        // Ditolak permanen: dialog tidak muncul lagi, jadi arahkan ke pengaturan aplikasi.
        val canAskAgain = (context as? Activity)
            ?.shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE) == true
        if (result.values.any { !it } && !canAskAgain) openFileAccessSettings(context)
    }
    Button({
        if (Build.VERSION.SDK_INT >= 30) openFileAccessSettings(context)
        else launcher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE))
    }) { Text("Izinkan akses file") }
}

@Composable
fun Confirm(title: String, text: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton({ onDismiss(); onOk() }) { Text("Ya") } },
        dismissButton = { TextButton(onDismiss) { Text("Batal") } })
}

@Composable
fun Ask(
    title: String,
    initial: String = "",
    secret: Boolean = false,
    valid: (String) -> Boolean = { it.isNotBlank() && '/' !in it && it != "." && it != ".." },
    onDismiss: () -> Unit,
    onOk: (String) -> Unit,
) {
    var text by remember(title, initial) { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            OutlinedTextField(text, { text = it }, singleLine = true,
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
        },
        confirmButton = { TextButton({ onDismiss(); onOk(text) }, enabled = valid(text)) { Text("OK") } },
        dismissButton = { TextButton(onDismiss) { Text("Batal") } })
}

@Composable
fun Menu(title: String, actions: List<Pair<String, () -> Unit>>, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title, maxLines = 2) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                actions.forEach { (label, go) ->
                    TextButton({ onDismiss(); go() }, Modifier.fillMaxWidth()) { Text(label) }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Tutup") } })
}

@Composable
fun Info(title: String, text: String, onDismiss: () -> Unit, extra: @Composable () -> Unit = {}) {
    val context = LocalContext.current
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title, maxLines = 2) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { SelectionContainer { Text(text) }; extra() } },
        confirmButton = { TextButton(onDismiss) { Text("Tutup") } },
        dismissButton = { TextButton({ copyText(context, text) }) { Text("Salin") } })
}
