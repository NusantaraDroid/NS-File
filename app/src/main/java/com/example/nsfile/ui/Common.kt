@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.example.nsfile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.net.Uri
import android.text.format.Formatter
import android.util.LruCache
import android.util.Size
import android.webkit.MimeTypeMap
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
import com.example.nsfile.core.*
import dev.chrisbanes.haze.*
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*

enum class Kind { TEXT, IMAGE, MEDIA, PDF, HEX, ARCHIVE }

sealed class Screen {
    data object Browser : Screen()
    data object Terminal : Screen()
    data object Adb : Screen()
    data object Trash : Screen()
    data object Analyzer : Screen()
    data object Apps : Screen()
    data object Ftp : Screen()
    data object Options : Screen()
    data class Viewer(val path: String, val kind: Kind) : Screen()
}

object Nav {
    val stack = mutableStateListOf<Screen>(Screen.Browser)
    fun go(screen: Screen) { stack.add(screen) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun replace(screen: Screen) { stack[stack.lastIndex] = screen }
    fun home() { while (stack.size > 1) back() }
}

/** Pengaturan yang langsung memengaruhi tampilan. */
object Opts {
    private var prefs: Prefs? = null
    var theme by mutableIntStateOf(2)
    var hidden by mutableStateOf(false)
    var grid by mutableStateOf(false)
    var sortBy by mutableIntStateOf(0)
    var sortDesc by mutableStateOf(false)
    var trash by mutableStateOf(true)

    fun load(context: Context) {
        val p = Prefs(context.applicationContext)
        prefs = p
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
    "h", "go", "rb", "php", "sql", "srt", "vtt", "smali")

fun kindFor(ext: String): Kind? = when {
    ext in IMAGE_EXT -> Kind.IMAGE
    ext in VIDEO_EXT && ext != "ts" -> Kind.MEDIA
    ext in AUDIO_EXT -> Kind.MEDIA
    ext == "pdf" -> Kind.PDF
    ext in ARCHIVE_EXT && ext != "rar" -> Kind.ARCHIVE
    ext in TEXT_EXT -> Kind.TEXT
    else -> null
}

private fun emoji(item: Item) = when {
    item.dir -> "📁"
    item.ext in IMAGE_EXT -> "🖼️"
    item.ext in AUDIO_EXT -> "🎵"
    item.ext in VIDEO_EXT -> "🎬"
    item.ext == "apk" -> "📦"
    item.ext in ARCHIVE_EXT -> "🗜️"
    item.ext == "pdf" -> "📕"
    item.ext in TEXT_EXT -> "📝"
    else -> "📄"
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
    val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    @Suppress("DEPRECATION")
    fun load(context: Context, item: Item): Bitmap? = runCatching {
        val file = File(item.path)
        if (!file.canRead()) return@runCatching null
        when {
            item.ext in IMAGE_EXT -> ThumbnailUtils.createImageThumbnail(file, Size(192, 192), null)
            item.ext in VIDEO_EXT -> ThumbnailUtils.createVideoThumbnail(file, Size(192, 192), null)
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
        if (value == null && !item.dir) {
            value = withContext(Dispatchers.IO) { Thumbs.load(context, item)?.also { Thumbs.cache.put(key, it) } }
        }
    }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        val b = bitmap
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)),
            contentScale = ContentScale.Crop)
        else Text(emoji(item), fontSize = (size.value * 0.6f).sp)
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
    val dark = isDark()
    Canvas(modifier) {
        drawRect(if (dark) Color(0xFF0B0F2A) else Color(0xFFEEF0FA))
        fun blob(c: Long, x: Float, y: Float) {
            val o = Offset(size.width * x, size.height * y)
            val color = Color(c).copy(alpha = if (dark) 1f else .35f)
            drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), o, size.width), size.width, o)
        }
        blob(0xFF7C4DFF, 0f, .1f)
        blob(0xFF00A9B8, 1f, .5f)
        blob(0xFFD9487D, .2f, 1f)
    }
}

@Composable
fun Modifier.glass(haze: HazeState): Modifier {
    val dark = isDark()
    val shape = RoundedCornerShape(28.dp)
    return clip(shape)
        .hazeEffect(haze, HazeStyle(backgroundColor = if (dark) Color(0xFF101433) else Color(0xFFF4F5FF),
            tint = HazeTint(Color.White.copy(alpha = if (dark) .10f else .55f)), blurRadius = 24.dp))
        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(.6f),
            Color.White.copy(.05f), Color.White.copy(.3f))), shape)
}

fun cardColor(dark: Boolean, selected: Boolean = false): Color = when {
    selected -> Color(0xFF7C4DFF).copy(alpha = .45f)
    dark -> Color.White.copy(.10f)
    else -> Color.White.copy(.70f)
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
    Box(Modifier.fillMaxSize()) {
        Backdrop()
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onBack) { Text("‹", fontSize = 28.sp) }
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                actions()
            }
            content()
        }
    }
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
