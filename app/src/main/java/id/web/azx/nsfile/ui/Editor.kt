@file:OptIn(ExperimentalMaterial3Api::class)

package id.web.azx.nsfile.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import id.web.azx.nsfile.core.*
import java.io.File
import kotlinx.coroutines.*

/** Posisi terakhir tiap file, dipakai saat file dibuka lagi. */
private data class Place(val scroll: Int = 0, val cursor: Int = 0, val row: Int = 0, val offset: Int = 0)
private val places = HashMap<String, Place>()

/** File yang terbuka; tetap di memori saat editor diperkecil. */
private class Doc(val origin: String, val file: File, loaded: Loaded) {
    var value by mutableStateOf(TextFieldValue(loaded.text,
        TextRange((places[origin]?.cursor ?: 0).coerceAtMost(loaded.text.length))))
    var saved by mutableStateOf(loaded.text)
    val dirty get() = value.text != saved
    val locked = !loaded.editable || origin.startsWith(Engine.previewDir().path)
    var readOnly by mutableStateOf(false)
    var lang by mutableStateOf(langOf(File(origin).name))
    val scroll = ScrollState(places[origin]?.scroll ?: 0)
    val list = LazyListState(places[origin]?.row ?: 0, places[origin]?.offset ?: 0)
    val undo = mutableStateListOf<TextFieldValue>()
    val redo = mutableStateListOf<TextFieldValue>()
    private var stamp = 0L
    fun edit(v: TextFieldValue) {
        if (v.text != value.text) {
            val now = System.currentTimeMillis()
            if (now - stamp > 700 || undo.isEmpty()) undo.add(value)
            if (undo.size > 100) undo.removeAt(0)
            stamp = now
            redo.clear()
        }
        value = v
    }
    fun step(from: MutableList<TextFieldValue>, to: MutableList<TextFieldValue>) {
        val v = from.removeLastOrNull() ?: return
        to.add(value)
        value = v
        stamp = 0
    }
    fun insert(s: String) {
        val a = value.selection.min
        edit(TextFieldValue(value.text.replaceRange(a, value.selection.max, s), TextRange(a + s.length)))
    }
}

private val docs = mutableStateListOf<Doc>()

@Composable
fun TextViewer(origin: String, file: File) {
    var doc by remember { mutableStateOf(docs.find { it.origin == origin && it.dirty }) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(origin) {
        if (doc != null) return@LaunchedEffect
        val result = withContext(Dispatchers.IO) { runCatching { readText(file) } }
        val loaded = result.getOrNull()
        if (loaded != null) {
            val fresh = Doc(origin, file, loaded)
            val at = docs.indexOfFirst { it.origin == origin }
            if (at >= 0) docs[at] = fresh else docs.add(fresh)
            doc = fresh
        } else if (result.isSuccess) Nav.replace(Screen.Viewer(origin, Kind.HEX))
        else error = result.exceptionOrNull()?.message
    }
    val d = doc
    if (d == null) Page(File(origin).name) { Text(error ?: "Membaca…", Modifier.padding(16.dp)) }
    else EditorScreen(d)
}

@Composable
private fun EditorScreen(doc: Doc) {
    val dark = isDark()
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val focus = remember { FocusRequester() }
    var wrap by remember { mutableStateOf(Prefs(Engine.app).editorWrap) }
    var menu by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf("") }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var query by remember { mutableStateOf("") }
    val text = doc.value.text
    val editable = !doc.locked && !doc.readOnly
    DisposableEffect(doc) {
        onDispose {
            places[doc.origin] = Place(doc.scroll.value, doc.value.selection.start,
                doc.list.firstVisibleItemIndex, doc.list.firstVisibleItemScrollOffset)
        }
    }
    var preview by remember { mutableStateOf(false) }
    val previewable = previewType(File(doc.origin).name) != null
    if (preview) {
        PreviewScreen(doc.origin, doc.file, text, doc.dirty) { preview = false }
        return
    }

    fun close() { docs.remove(doc); Nav.back() }
    fun leave() { if (doc.dirty) leaving = true else close() }
    var confirmSystem by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    fun write() {
        val value = text
        var problem: String? = null
        Ops.run("Menyimpan", {
            try {
                save(doc.origin, doc.file, value)
            } catch (e: NsException) {
                problem = e.message
            }
            Unit
        }) {
            failure = problem
            if (problem == null) { doc.saved = value; Ops.say("Tersimpan") }
        }
    }
    fun store() { if (Engine.isSystem(doc.origin)) confirmSystem = true else write() }
    fun jump(at: Int, end: Int = at) {
        doc.value = doc.value.copy(selection = TextRange(at, end))
        focus.requestFocus()
        val l = layout ?: return
        scope.launch { doc.scroll.animateScrollTo(l.getLineTop(l.getLineForOffset(at)).toInt()) }
    }
    BackHandler { if (drawer.isOpen) scope.launch { drawer.close() } else leave() }

    ModalNavigationDrawer(drawerState = drawer, gesturesEnabled = drawer.isOpen, drawerContent = {
        ModalDrawerSheet(drawerWidth()) {
            Text("Editor teks", Modifier.padding(20.dp), style = MaterialTheme.typography.titleLarge)
            LazyColumn(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                items(docs) { d ->
                    NavigationDrawerItem(selected = d === doc, icon = { Icon(ic("edit"), null) }, label = {
                        Column {
                            Text((if (d.dirty) "*" else "") + File(d.origin).name)
                            Text(File(d.origin).parentFile?.name ?: "", fontSize = 12.sp)
                        }
                    }, onClick = {
                        scope.launch { drawer.close() }
                        if (d !== doc) Nav.replace(Screen.Viewer(d.origin, Kind.TEXT))
                    })
                    Separator()
                }
            }
            Button({ Nav.back() }, Modifier.fillMaxWidth().padding(16.dp)) { Text("Perkecil") }
        }
    }) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .systemBarsPadding().imePadding()) {
            Row(Modifier.padding(8.dp).fillMaxWidth().clip(CircleShape).background(cardColor(dark)).padding(4.dp),
                horizontalArrangement = Arrangement.SpaceBetween) {
                IconBtn("menu", "File terbuka") { scope.launch { drawer.open() } }
                IconBtn("undo", "Urungkan", editable && doc.undo.isNotEmpty()) { doc.step(doc.undo, doc.redo) }
                IconBtn("redo", "Ulangi", editable && doc.redo.isNotEmpty()) { doc.step(doc.redo, doc.undo) }
                IconBtn("save", "Simpan", !doc.locked && doc.dirty) { store() }
                if (previewable) IconBtn("eye", "Pratinjau") { preview = true }
                IconToggleButton(editable, { doc.readOnly = !it }, enabled = !doc.locked) { Icon(ic("edit"), "Mode edit",
                    tint = LocalContentColor.current.copy(alpha = if (editable) 1f else .4f)) }
                Box {
                    IconBtn("more", "Opsi") { menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        @Composable
                        fun entry(icon: String, label: String, on: Boolean? = null, enabled: Boolean = true, go: () -> Unit) =
                            DropdownMenuItem(text = { Text(label) }, enabled = enabled, onClick = { menu = false; go() },
                                leadingIcon = { Icon(ic(icon), null) },
                                trailingIcon = if (on == null) null else ({ Checkbox(on, null) }))
                        entry("search", "Cari", enabled = !doc.locked) { dialog = "find" }
                        entry("chevron", "Sintaksis") { dialog = "syntax" }
                        entry("down", "Langsung ke baris", enabled = !doc.locked) { dialog = "line" }
                        entry("sort", "Bungkus kata", wrap, !doc.locked) { wrap = !wrap; Prefs(Engine.app).editorWrap = wrap }
                        entry("file", "Mode hanya baca", !editable, !doc.locked) { doc.readOnly = !doc.readOnly }
                        entry("close", "Tutup file") { leave() }
                    }
                }
            }
            val cursor = doc.value.selection.start.coerceAtMost(text.length)
            val line = remember(text, cursor) { text.take(cursor).count { it == '\n' } + 1 }
            val column = cursor - text.lastIndexOf('\n', cursor - 1).let { if (cursor == 0) -1 else it }
            Row(Modifier.fillMaxWidth().padding(16.dp, 4.dp)) {
                Text((if (doc.dirty) "*" else "") + File(doc.origin).name, Modifier.weight(1f), maxLines = 1, fontSize = 13.sp)
                Text(if (doc.locked) "Hanya-baca" else "$line:$column   UTF-8", fontSize = 13.sp)
            }
            HorizontalDivider()
            val style = TextStyle(color = MaterialTheme.colorScheme.onBackground, fontFamily = FontFamily.Monospace,
                fontSize = 13.sp, lineHeight = 20.sp)
            val gray = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
            if (doc.locked) {
                val rows = remember(text) {
                    text.lines().flatMapIndexed { i, l ->
                        l.chunked(2000).ifEmpty { listOf("") }.mapIndexed { j, s -> (if (j == 0) "${i + 1}" else "") to s }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(Modifier.fillMaxSize(), doc.list) {
                        items(rows) { (n, s) ->
                            Row(Modifier.padding(end = 28.dp)) {
                                Text(n, Modifier.width(48.dp).padding(start = 6.dp), style = style, color = Color(gray))
                                Text(remember(s, dark, doc.lang) { highlight(s, doc.lang, dark) }, style = style)
                            }
                        }
                    }
                    FastScroller(doc.list, Modifier.align(Alignment.CenterEnd))
                }
            } else Row(Modifier.weight(1f).fillMaxWidth()) {
                val starts = remember(text) { listOf(0) + text.indices.filter { text[it] == '\n' }.map { it + 1 } }
                val density = LocalDensity.current
                val paint = remember(gray, density) {
                    android.graphics.Paint().apply {
                        color = gray
                        textSize = with(density) { 12.sp.toPx() }
                        textAlign = android.graphics.Paint.Align.RIGHT
                        typeface = android.graphics.Typeface.MONOSPACE
                        isAntiAlias = true
                    }
                }
                Canvas(Modifier.width((starts.size.toString().length * 9 + 14).dp).fillMaxHeight().clipToBounds()
                    .background(cardColor(dark))) {
                    val l = layout ?: return@Canvas
                    val shift = 8.dp.toPx() - doc.scroll.value
                    // Hanya gambar nomor baris yang terlihat; file panjang tetap mulus.
                    val top = l.getLineStart(l.getLineForVerticalPosition((-shift).coerceAtLeast(0f)))
                    var i = starts.binarySearch(top).let { if (it < 0) -it - 2 else it }.coerceAtLeast(0)
                    while (i < starts.size && starts[i] <= l.layoutInput.text.length) {
                        val y = l.getLineBaseline(l.getLineForOffset(starts[i])) + shift
                        if (y > size.height + 40) break
                        if (y > 0) drawContext.canvas.nativeCanvas.drawText("${i + 1}", size.width - 6.dp.toPx(), y, paint)
                        i++
                    }
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                    val height = maxHeight
                    val colors = remember(doc.lang, dark) {
                        VisualTransformation {
                            TransformedText(if (it.length <= 40_000) highlight(it.text, doc.lang, dark) else it,
                                OffsetMapping.Identity)
                        }
                    }
                    // Saat blok teks ditarik mendekati tepi, tampilan ikut bergulir.
                    val density = LocalDensity.current
                    LaunchedEffect(doc, height) {
                        var old = doc.value.selection
                        snapshotFlow { doc.value.selection }.collect { sel ->
                            val at = if (sel.end != old.end) sel.end else sel.start
                            old = sel
                            val l = layout ?: return@collect
                            if (sel.collapsed || sel.min == 0 && sel.max == doc.value.text.length) return@collect
                            val line = l.getLineForOffset(at.coerceAtMost(l.layoutInput.text.length))
                            val (pad, zone, view) = with(density) { Triple(8.dp.toPx(), 48.dp.toPx(), height.toPx()) }
                            val top = pad + l.getLineTop(line) - doc.scroll.value
                            val bottom = pad + l.getLineBottom(line) - doc.scroll.value
                            if (bottom > view - zone) doc.scroll.scrollBy(bottom - view + zone)
                            else if (top < zone) doc.scroll.scrollBy(top - zone)
                        }
                    }
                    val current = MaterialTheme.colorScheme.onBackground.copy(alpha = .08f)
                    val side = if (wrap) Modifier.fillMaxWidth() else Modifier.horizontalScroll(rememberScrollState())
                    BasicTextField(doc.value, { doc.edit(it) },
                        side.verticalScroll(doc.scroll).heightIn(min = height).padding(8.dp, 8.dp, 28.dp, 8.dp).drawBehind {
                            val l = layout ?: return@drawBehind
                            val n = l.getLineForOffset(cursor.coerceAtMost(l.layoutInput.text.length))
                            drawRect(current, Offset(0f, l.getLineTop(n)),
                                Size(size.width, l.getLineBottom(n) - l.getLineTop(n)))
                        }.focusRequester(focus),
                        readOnly = doc.readOnly, textStyle = style, visualTransformation = colors,
                        onTextLayout = { layout = it }, cursorBrush = SolidColor(style.color))
                    FastScroller(doc.scroll, Modifier.align(Alignment.CenterEnd))
                }
            }
            if (editable) Row(Modifier.fillMaxWidth().background(cardColor(dark)).horizontalScroll(rememberScrollState())) {
                listOf("Tab", "/", "+", "-", "*", "=", "<", ">", "(", ")", "{", "}", "[", "]", "\"", "'", ";", ":").forEach {
                    TextButton({ doc.insert(if (it == "Tab") "    " else it) }) { Text(it, fontFamily = FontFamily.Monospace) }
                }
            }
        }
    }
    when (dialog) {
        "find" -> Ask("Cari", query, valid = { it.isNotEmpty() }, onDismiss = { dialog = "" }) {
            query = it
            val from = doc.value.selection.max
            val at = text.indexOf(it, from, true).let { i -> if (i < 0) text.indexOf(it, 0, true) else i }
            if (at < 0) Ops.say("Tidak ditemukan") else jump(at, at + it.length)
        }
        "line" -> Ask("Nomor baris", valid = { (it.toIntOrNull() ?: 0) > 0 }, onDismiss = { dialog = "" }) {
            var at = 0
            repeat(it.toInt() - 1) { val next = text.indexOf('\n', at); if (next >= 0) at = next + 1 }
            jump(at)
        }
        "syntax" -> Menu("Sintaksis", listOf("JavaScript" to "js", "TypeScript" to "ts", "Python" to "py", "Kotlin" to "kt",
            "Java" to "java", "Rust" to "rs", "C++" to "cpp", "HTML" to "html", "CSS" to "css", "JSON" to "json",
            "Shell" to "sh", "Teks biasa" to "txt").map { (name, ext) -> name to { doc.lang = langOf(ext) } }) { dialog = "" }
    }
    if (confirmSystem) Confirm("Simpan file sistem?",
        "Salah isi atau verified boot yang aktif bisa membuat HP gagal boot. " +
            "Versi asli dicadangkan sebagai ${File(doc.origin).name}.nsfile.bak.",
        { confirmSystem = false }) { write() }
    // Pakai dialog, bukan toast, supaya alasan penolakan terbaca utuh.
    failure?.let { Info("Gagal menyimpan", it, { failure = null }) }
    if (leaving) Confirm("Buang perubahan?", "Perubahan belum disimpan.", { leaving = false }) { close() }
}
