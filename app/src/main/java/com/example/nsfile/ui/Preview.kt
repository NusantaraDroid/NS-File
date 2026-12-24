package com.example.nsfile.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.view.ViewGroup
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.*
import org.commonmark.Extension
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

enum class PreviewType { HTML, MARKDOWN, SVG, JSON, CSV }

fun previewType(name: String): PreviewType? = when (name.substringAfterLast('.', "").lowercase()) {
    "html", "htm" -> PreviewType.HTML
    "md", "markdown" -> PreviewType.MARKDOWN
    "svg" -> PreviewType.SVG
    "json" -> PreviewType.JSON
    "csv", "tsv" -> PreviewType.CSV
    else -> null
}

private enum class Level { LOG, WARN, ERROR, INPUT, OUTPUT }
private class LogLine(val level: Level, val text: String, val source: String = "")

/**
 * Disisipkan ke halaman HTML supaya objek tampil utuh di console. Digabung jadi satu baris agar
 * nomor baris file asli tidak bergeser, jadi setiap pernyataan wajib diakhiri titik koma.
 */
private val SHIM = """
(function(){
if(window.__nsfile)return;
function f(v,d,s){
if(typeof v==='string')return d?JSON.stringify(v):v;
if(v===null)return 'null';
if(v===undefined)return 'undefined';
if(typeof v==='function')return 'ƒ '+(v.name||'anonymous')+'()';
if(typeof v!=='object')return String(v);
if(v instanceof Error)return v.stack||String(v);
if(v instanceof Element)return '<'+v.tagName.toLowerCase()+(v.id?'#'+v.id:'')+'>';
if(s.has(v))return '[Circular]';
if(d>3)return Array.isArray(v)?'[…]':'{…}';
s.add(v);
var list=Array.isArray(v)||v instanceof Set;
var items;
if(list)items=Array.from(v).slice(0,100).map(function(x){return f(x,d+1,s);});
else if(v instanceof Map)items=Array.from(v).slice(0,100).map(function(e){return f(e[0],d+1,s)+' => '+f(e[1],d+1,s);});
else items=Object.keys(v).slice(0,100).map(function(k){return k+': '+f(v[k],d+1,s);});
s.delete(v);
var o=list?'[':'{';
var c=list?']':'}';
var one=o+items.join(', ')+c;
if(one.length<60)return one;
var pad='  '.repeat(d+1);
return o+'\n'+pad+items.join(',\n'+pad)+'\n'+'  '.repeat(d)+c;
}
window.__nsfile={r:function(v){return typeof v==='string'?JSON.stringify(v):f(v,0,new Set());}};
var debug=console.debug.bind(console);
['log','info','debug','warn','error'].forEach(function(m){
var out=console[m].bind(console);
console[m]=function(){
var a=Array.from(arguments);
if(typeof a[0]==='string'&&a[0].indexOf('%')>=0){
var i=1;
var head=a[0].replace(/%([sdifoOc%])/g,function(all,k){
if(k==='%')return '%';
if(i>=a.length)return all;
var v=a[i++];
return k==='c'?'':k==='d'||k==='i'?String(parseInt(v,10)):f(v,0,new Set());
});
a=[head].concat(a.slice(i));
}
var at=(String(new Error().stack).split('\n')[2]||'').match(/([^\/ (]*):(\d+):\d+\)?\s*$/);
out(a.map(function(x){return f(x,0,new Set());}).join(' ')+'\u0001'+(at?at[1]+':'+at[2]:''));
};
});
console.table=function(v){console.log(v);};
console.dir=console.table;
console.clear=function(){debug('\u0002');};
})();
""".trim().lines().joinToString(" ")

private val WEB_ASSETS = setOf("html", "htm", "css", "js", "mjs", "cjs", "json", "map", "png", "jpg", "jpeg",
    "gif", "webp", "svg", "ico", "avif", "bmp", "woff", "woff2", "ttf", "otf", "mp3", "mp4", "webm", "ogg",
    "wav", "wasm", "txt", "md", "csv", "xml")

private fun webMime(name: String): String = when (val e = name.substringAfterLast('.', "").lowercase()) {
    "html", "htm" -> "text/html"
    "js", "mjs", "cjs" -> "text/javascript"
    "css" -> "text/css"
    "json", "map" -> "application/json"
    "svg" -> "image/svg+xml"
    "wasm" -> "application/wasm"
    "md", "txt", "csv" -> "text/plain"
    else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(e) ?: "application/octet-stream"
}

private fun inject(html: String): String {
    val tag = Regex("<head(\\s[^>]*)?>", RegexOption.IGNORE_CASE).find(html)
        ?: Regex("<!doctype[^>]*>", RegexOption.IGNORE_CASE).find(html)
    val at = tag?.let { it.range.last + 1 } ?: 0
    return html.substring(0, at) + "<script>$SHIM</script>" + html.substring(at)
}

private fun response(mime: String, data: InputStream) = WebResourceResponse(mime, "utf-8", data)

/** "Server" kecil untuk satu folder, tanpa membuka akses file:// ke WebView. */
private class Site(
    val host: String,
    val base: File?,
    val entry: String,
    val page: ByteArray,
    val scripts: Boolean,
) {
    val url get() = "https://$host/${Uri.encode(entry)}"

    fun serve(uri: Uri): WebResourceResponse? {
        if (uri.host != host) return null // sumber internet dimuat seperti biasa
        val path = uri.path.orEmpty().removePrefix("/")
        if (path == entry) return response("text/html", ByteArrayInputStream(page))
        val found = runCatching {
            val root = base?.canonicalFile ?: return@runCatching null
            val file = File(root, path).canonicalFile
            val inside = file.path.startsWith(root.path.removeSuffix("/") + "/")
            if (!inside || !file.isFile || file.extension.lowercase() !in WEB_ASSETS) return@runCatching null
            val mime = webMime(file.name)
            if (scripts && mime == "text/html")
                response(mime, ByteArrayInputStream(inject(file.readText()).toByteArray()))
            else response(mime, file.inputStream())
        }.getOrNull()
        if (found != null) return found
        if (path == "favicon.ico") return response("image/x-icon", ByteArrayInputStream(ByteArray(0)))
        return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(),
            ByteArrayInputStream(ByteArray(0)))
    }
}

private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

private fun document(body: String, dark: Boolean): String {
    val fg = if (dark) "#e6e6e6" else "#1c1c1e"
    val bg = if (dark) "#000000" else "#ffffff"
    val line = if (dark) "#3a3a3c" else "#d1d1d6"
    val soft = if (dark) "#1c1c1e" else "#f2f2f7"
    val link = if (dark) "#6cb6ff" else "#0a5fd1"
    val css = "body{margin:16px;font:16px/1.6 system-ui,sans-serif;color:$fg;background:$bg;overflow-wrap:break-word}" +
        "a{color:$link}img{max-width:100%}code{font-family:monospace;background:$soft;padding:1px 4px;border-radius:4px}" +
        "pre{background:$soft;padding:12px;border-radius:8px;overflow:auto}pre code{padding:0}" +
        "table{border-collapse:collapse;display:block;overflow:auto}th,td{border:1px solid $line;padding:4px 10px}" +
        "th{background:$soft}blockquote{margin:0;padding-left:12px;border-left:3px solid $line;opacity:.8}" +
        "details,.v{margin-left:16px;font-family:monospace;font-size:14px}summary{margin-left:-16px}" +
        ".s{color:${if (dark) "#9ecb8f" else "#2a7a3b"}}.n{color:$link}"
    return "<!doctype html><html><head><meta charset=\"utf-8\">" +
        "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><style>$css</style></head>" +
        "<body>$body</body></html>"
}

private fun markdown(text: String): String {
    val extensions = listOf<Extension>(TablesExtension.create(), StrikethroughExtension.create(),
        TaskListItemsExtension.create())
    val tree = Parser.builder().extensions(extensions).build().parse(text)
    return HtmlRenderer.builder().extensions(extensions).build().render(tree)
}

/** Pohon JSON yang bisa dibuka-tutup. */
private fun jsonTree(text: String): String {
    val tokens = JSONTokener(text)
    val root = tokens.nextValue()
    if (tokens.nextClean() != '\u0000') throw tokens.syntaxError("Ada teks berlebih setelah JSON")
    val out = StringBuilder()
    fun node(key: String?, value: Any, depth: Int) {
        if (out.length > 2_000_000) return
        val label = if (key == null) "" else "<b>${esc(key)}</b>: "
        val open = if (depth < 2) " open" else ""
        when (value) {
            is JSONObject -> {
                out.append("<details$open><summary>$label{ ${value.length()} }</summary>")
                value.keys().forEach { node(it, value.get(it), depth + 1) }
                out.append("</details>")
            }
            is JSONArray -> {
                out.append("<details$open><summary>$label[ ${value.length()} ]</summary>")
                for (i in 0 until value.length()) node("$i", value.get(i), depth + 1)
                out.append("</details>")
            }
            is String -> out.append("<div class=\"v\">$label<span class=\"s\">\"${esc(value)}\"</span></div>")
            else -> out.append("<div class=\"v\">$label<span class=\"n\">${esc(value.toString())}</span></div>")
        }
    }
    node(null, root, 0)
    return out.toString()
}

private fun csvTable(text: String, separator: Char): String {
    val limit = 2000
    val rows = ArrayList<List<String>>()
    var row = ArrayList<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    fun endCell() { row.add(cell.toString()); cell.clear() }
    fun endRow() { endCell(); rows.add(row); row = ArrayList() }
    while (i < text.length && rows.size < limit) {
        val c = text[i]
        if (quoted) {
            if (c != '"') cell.append(c)
            else if (text.getOrNull(i + 1) == '"') { cell.append('"'); i++ }
            else quoted = false
        } else when (c) {
            '"' -> if (cell.isEmpty()) { quoted = true } else { cell.append(c) }
            separator -> endCell()
            '\n' -> endRow()
            '\r' -> {}
            else -> cell.append(c)
        }
        i++
    }
    if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
    val body = rows.mapIndexed { n, cells ->
        val tag = if (n == 0) "th" else "td"
        cells.joinToString("", "<tr>", "</tr>") { "<$tag>${esc(it)}</$tag>" }
    }.joinToString("")
    val note = if (rows.size >= limit) "<p>Hanya $limit baris pertama yang ditampilkan.</p>" else ""
    return "<table>$body</table>$note"
}

private fun buildSite(type: PreviewType, origin: String, file: File, text: String, dirty: Boolean, dark: Boolean): Site {
    val name = File(origin).name
    val page = when (type) {
        // Bila belum diubah, baca file utuh; editor hanya memuat bagian awal file yang sangat besar.
        PreviewType.HTML -> inject(if (dirty) text else file.readText())
        PreviewType.MARKDOWN -> document(markdown(text), dark)
        PreviewType.SVG -> document("<img alt=\"SVG\" style=\"width:100%\" src=\"data:image/svg+xml;base64," +
            Base64.encodeToString(text.toByteArray(), Base64.NO_WRAP) + "\">", dark)
        PreviewType.JSON -> document(jsonTree(text), dark)
        PreviewType.CSV -> document(csvTable(text, if (name.endsWith(".tsv", true)) '\t' else ','), dark)
    }
    // File hasil salinan (folder terbatas / sistem) tidak membawa file tetangganya.
    val base = if (file.path == origin) file.parentFile else null
    // Host berbeda per folder supaya localStorage antarproyek tidak bercampur.
    return Site("p${origin.substringBeforeLast('/').hashCode().toUInt()}.preview.invalid", base, name,
        page.toByteArray(), type == PreviewType.HTML)
}

@SuppressLint("SetJavaScriptEnabled")
private fun createWeb(context: Context, site: Site, log: (LogLine) -> Unit, clear: () -> Unit) = WebView(context).apply {
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    settings.javaScriptEnabled = site.scripts
    settings.domStorageEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.useWideViewPort = true
    settings.loadWithOverviewMode = true
    settings.builtInZoomControls = true
    settings.displayZoomControls = false
    webChromeClient = object : WebChromeClient() {
        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
            val raw = message.message()
            if (raw.startsWith("\u0002")) {
                clear()
                return true
            }
            val level = when (message.messageLevel()) {
                ConsoleMessage.MessageLevel.ERROR -> Level.ERROR
                ConsoleMessage.MessageLevel.WARNING -> Level.WARN
                else -> Level.LOG
            }
            val mark = raw.lastIndexOf('\u0001')
            val source = if (mark >= 0) raw.substring(mark + 1)
                else "${message.sourceId().substringAfterLast('/')}:${message.lineNumber()}"
            log(LogLine(level, if (mark >= 0) raw.substring(0, mark) else raw, source))
            return true
        }
    }
    webViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            site.serve(request.url)

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val target = request.url
            if (!request.isForMainFrame || target.host == site.host) return false
            // Tautan keluar dibuka di browser, hanya bila memang diketuk.
            if (request.hasGesture() && target.scheme in listOf("http", "https", "mailto")) {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, target)) }
            } else log(LogLine(Level.WARN, "Navigasi diblokir: $target"))
            return true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            log(LogLine(Level.ERROR, "Gagal memuat ${request.url}: ${error.description}"))
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
            log(LogLine(Level.ERROR, "${request.method} ${request.url} → ${errorResponse.statusCode}"))
        }
    }
}

@Composable
fun PreviewScreen(origin: String, file: File, text: String, dirty: Boolean, onClose: () -> Unit) {
    val type = previewType(File(origin).name) ?: return
    val dark = isDark()
    var reload by remember { mutableIntStateOf(0) }
    var console by remember { mutableStateOf(false) }
    var fraction by remember { mutableFloatStateOf(.45f) }
    var web by remember { mutableStateOf<WebView?>(null) }
    val logs = remember { mutableStateListOf<LogLine>() }
    fun log(line: LogLine) {
        logs.add(line)
        if (logs.size > 1000) logs.removeAt(0)
    }
    val site by produceState<Result<Site>?>(null, reload, dark) {
        value = null
        logs.clear()
        value = withContext(Dispatchers.IO) { runCatching { buildSite(type, origin, file, text, dirty, dark) } }
    }
    BackHandler {
        val view = web
        if (console) console = false
        else if (view != null && view.canGoBack()) view.goBack()
        else onClose()
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn("back", "Kembali ke editor", onClick = onClose)
            Text(File(origin).name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconBtn("reload", "Muat ulang") { reload++ }
            if (type == PreviewType.HTML) {
                val errors = logs.count { it.level == Level.ERROR }
                TextButton({ console = !console }) {
                    Text(if (errors > 0) "Console ($errors)" else "Console",
                        color = if (errors > 0) MaterialTheme.colorScheme.error else LocalContentColor.current)
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val total = maxHeight
            val totalPx = with(LocalDensity.current) { total.toPx() }
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) {
                    val result = site
                    val ready = result?.getOrNull()
                    if (ready != null) key(ready) {
                        AndroidView(
                            factory = { c ->
                                createWeb(c, ready, ::log, { logs.clear() }).also {
                                    web = it
                                    it.loadUrl(ready.url)
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                            onRelease = {
                                if (web === it) web = null
                                it.destroy()
                            },
                        )
                    } else if (result == null) CircularProgressIndicator()
                    else Text("Pratinjau gagal: ${result.exceptionOrNull()?.message}", Modifier.padding(24.dp))
                }
                if (console && type == PreviewType.HTML) {
                    Column(Modifier.fillMaxWidth().height(total * fraction)) {
                        ConsolePanel(logs,
                            onResize = { fraction = (fraction - it / totalPx).coerceIn(.2f, .85f) },
                            onRun = { code ->
                                log(LogLine(Level.INPUT, code))
                                val script = "(function(){try{var v=(0,eval)(${JSONObject.quote(code)});" +
                                    "return window.__nsfile?__nsfile.r(v):String(v)}catch(e){return '\\u0003'+e}})()"
                                web?.evaluateJavascript(script) { raw ->
                                    val value = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
                                        ?: "undefined"
                                    if (value.startsWith("\u0003")) log(LogLine(Level.ERROR, value.drop(1)))
                                    else log(LogLine(Level.OUTPUT, value))
                                }
                            },
                            onClear = { logs.clear() })
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.ConsolePanel(
    logs: List<LogLine>,
    onResize: (Float) -> Unit,
    onRun: (String) -> Unit,
    onClear: () -> Unit,
) {
    val context = LocalContext.current
    val dark = isDark()
    val resize by rememberUpdatedState(onResize)
    var filter by remember { mutableStateOf<Level?>(null) }
    var input by remember { mutableStateOf("") }
    val history = remember { mutableStateListOf<String>() }
    var back by remember { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    val shown = logs.filter { filter == null || it.level == filter }
    LaunchedEffect(shown.lastOrNull()) { if (shown.isNotEmpty()) list.scrollToItem(shown.lastIndex) }
    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onBackground)
    fun submit() {
        val code = input.trim()
        if (code.isEmpty()) return
        history.add(code)
        back = 0
        input = ""
        onRun(code)
    }

    // Pegangan: seret untuk mengubah tinggi panel.
    Box(Modifier.fillMaxWidth().height(20.dp).background(cardColor(dark))
        .pointerInput(Unit) { detectVerticalDragGestures { _, amount -> resize(amount) } },
        contentAlignment = Alignment.Center) {
        Box(Modifier.width(40.dp).height(4.dp).background(Color.Gray, MaterialTheme.shapes.small))
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        listOf(null to "Semua", Level.ERROR to "Error", Level.WARN to "Peringatan", Level.LOG to "Log")
            .forEach { (level, label) ->
                FilterChip(selected = filter == level, onClick = { filter = level }, label = { Text(label) },
                    modifier = Modifier.padding(end = 6.dp))
            }
        TextButton({ copyText(context, shown.joinToString("\n") { "${it.text} ${it.source}".trim() }) },
            enabled = shown.isNotEmpty()) { Text("Salin") }
        TextButton(onClear, enabled = logs.isNotEmpty()) { Text("Bersihkan") }
    }
    HorizontalDivider()
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list) {
        items(shown) { line ->
            val tint = when (line.level) {
                Level.ERROR -> Color(0xFFE5484D).copy(alpha = .16f)
                Level.WARN -> Color(0xFFF5A623).copy(alpha = .16f)
                else -> Color.Transparent
            }
            val mark = when (line.level) {
                Level.ERROR -> "✕ "
                Level.WARN -> "⚠ "
                Level.INPUT -> "› "
                Level.OUTPUT -> "‹ "
                Level.LOG -> ""
            }
            Row(Modifier.fillMaxWidth().background(tint).padding(horizontal = 10.dp, vertical = 4.dp)) {
                Text(mark + line.text, Modifier.weight(1f), style = mono)
                if (line.source.isNotEmpty()) Text(line.source, Modifier.padding(start = 8.dp), style = mono,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider()
        }
    }
    Row(Modifier.fillMaxWidth().background(cardColor(dark)).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("›", style = mono)
        BasicTextField(input, { input = it }, Modifier.weight(1f).padding(horizontal = 8.dp),
            textStyle = mono, singleLine = true, cursorBrush = SolidColor(mono.color),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { submit() }))
        IconBtn("up", "Perintah sebelumnya", history.isNotEmpty()) {
            back = back % history.size + 1
            input = history[history.size - back]
        }
        IconBtn("chevron", "Jalankan", input.isNotBlank()) { submit() }
    }
}
