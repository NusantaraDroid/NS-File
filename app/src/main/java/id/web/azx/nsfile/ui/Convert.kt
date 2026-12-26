package id.web.azx.nsfile.ui

import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import id.web.azx.nsfile.core.*
import id.web.azx.nsfile.term.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** run = konversi bawaan; selain itu dijalankan di modul dengan alat tertentu. */
private class Conversion(val label: String, val ext: String, val tool: String? = null, val run: ((File) -> Unit)? = null)

private val OFFICE = setOf("doc", "docx", "ppt", "pptx", "xls", "xlsx", "odt", "odp", "ods", "rtf")

private fun group(f: File): String {
    val e = f.extension.lowercase()
    return when {
        e in OFFICE -> "office"
        e == "pdf" -> "pdf"
        e == "md" -> "md"
        e in IMAGE_EXT -> "image"
        e in AUDIO_EXT -> "audio"
        e == "ts" || e in TEXT_EXT -> "text"
        e in VIDEO_EXT -> "video"
        else -> ""
    }
}

private fun target(source: File, ext: String): File {
    val plain = File(source.parentFile, "${source.nameWithoutExtension}.$ext")
    return if (!plain.exists()) plain
    else File(source.parentFile, "${source.nameWithoutExtension}_${System.currentTimeMillis()}.$ext")
}

private fun write(out: File, block: (java.io.OutputStream) -> Unit) {
    try { out.outputStream().use(block) } catch (e: Throwable) { out.delete(); throw e }
    MediaScannerConnection.scanFile(Engine.app, arrayOf(out.path), null, null)
}

private fun picture(f: File): Bitmap = decodeImage(f)

private fun toImage(f: File, ext: String, format: Bitmap.CompressFormat) {
    var b = picture(f)
    if (ext == "jpg" && b.hasAlpha()) {
        // JPG tidak punya transparansi: latar diisi putih.
        val flat = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        Canvas(flat).apply { drawColor(Color.WHITE); drawBitmap(b, 0f, 0f, null) }
        b = flat
    }
    write(target(f, ext)) { check(b.compress(format, 92, it)) }
}

private fun imageToPdf(f: File) {
    val b = picture(f)
    val doc = PdfDocument()
    try {
        val page = doc.startPage(PdfDocument.PageInfo.Builder(b.width, b.height, 1).create())
        page.canvas.drawBitmap(b, 0f, 0f, null)
        doc.finishPage(page)
        write(target(f, "pdf")) { doc.writeTo(it) }
    } finally { doc.close() }
}

/** A4 dalam satuan poin. */
private fun textToPdf(f: File) {
    check(f.length() <= 1_000_000) { "Teks lebih dari 1 MB" }
    val text = f.readText()
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f; typeface = Typeface.MONOSPACE }
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, 515).build()
    val doc = PdfDocument()
    try {
        var line = 0
        var number = 1
        do {
            val top = layout.getLineTop(line)
            var end = line + 1
            while (end < layout.lineCount && layout.getLineBottom(end) - top <= 762) end++
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, number++).create())
            page.canvas.translate(40f, 40f - top)
            page.canvas.clipRect(0, top, 515, layout.getLineBottom(end - 1))
            layout.draw(page.canvas)
            doc.finishPage(page)
            line = end
        } while (line < layout.lineCount)
        write(target(f, "pdf")) { doc.writeTo(it) }
    } finally { doc.close() }
}

private fun pdfToPng(f: File) {
    PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
        val dir = File(f.parentFile, "${f.nameWithoutExtension}_png_${System.currentTimeMillis()}")
        check(dir.mkdirs()) { "Tidak bisa membuat folder" }
        for (i in 0 until pdf.pageCount) pdf.openPage(i).use { p ->
            val width = minOf(p.width * 2, 2000)
            val b = Bitmap.createBitmap(width, width * p.height / p.width, Bitmap.Config.ARGB_8888)
            b.eraseColor(Color.WHITE)
            p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
            write(File(dir, "hal_${i + 1}.png")) { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            b.recycle()
        }
    }
}

@Suppress("DEPRECATION") // WEBP_LOSSY baru ada di Android 11
private fun webp() = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP

private fun options(group: String): List<Conversion> {
    fun module(tool: String, vararg ext: String) = ext.map { Conversion("${it.uppercase()} (modul $tool)", it, tool) }
    return when (group) {
        "image" -> listOf("jpg" to Bitmap.CompressFormat.JPEG, "png" to Bitmap.CompressFormat.PNG,
            "webp" to webp()).map { (ext, format) ->
                Conversion(ext.uppercase(), ext) { toImage(it, ext, format) }
            } + Conversion("PDF", "pdf") { imageToPdf(it) } + module("convert", "tiff", "gif")
        "text" -> listOf(Conversion("PDF", "pdf") { textToPdf(it) })
        "md" -> listOf(Conversion("PDF (teks polos)", "pdf") { textToPdf(it) }) + module("pandoc", "docx", "html")
        "pdf" -> listOf(Conversion("PNG per halaman", "png") { pdfToPng(it) }) + module("libreoffice", "docx")
        "office" -> module("libreoffice", "pdf") + module("pandoc", "md", "html", "epub")
        "video" -> module("ffmpeg", "mp4", "mkv", "webm", "mp3")
        "audio" -> module("ffmpeg", "mp3", "wav", "ogg", "m4a")
        else -> emptyList()
    }
}

/** Paket per pengelola: pkg|apt|dnf|apk|pacman. */
private val TOOLS = mapOf(
    "convert" to "imagemagick|imagemagick|ImageMagick|imagemagick|imagemagick",
    "ffmpeg" to "ffmpeg|ffmpeg|ffmpeg-free|ffmpeg|ffmpeg",
    "pandoc" to "pandoc|pandoc|pandoc|pandoc-cli|pandoc-cli",
    "libreoffice" to "-|libreoffice-writer libreoffice-impress libreoffice-calc|libreoffice-writer libreoffice-impress libreoffice-calc|libreoffice|libreoffice-fresh",
)

private fun inModule(m: Module, c: Conversion, files: List<File>): String? {
    val shared = Environment.getExternalStorageDirectory().path
    fun guest(path: String) = shellQuote("/sdcard" + path.removePrefix(shared))
    val dir = "${files[0].parent}/Konversi_${System.currentTimeMillis()}"
    val jobs = if (c.tool == "libreoffice") {
        val filter = if (c.ext == "docx") "--infilter=writer_pdf_import " else ""
        "libreoffice --headless $filter--convert-to ${c.ext} --outdir ${guest(dir)} " + files.joinToString(" ") { guest(it.path) }
    } else files.joinToString("; ") {
        val input = guest(it.path)
        val out = guest("$dir/${it.nameWithoutExtension}.${c.ext}")
        when (c.tool) {
            "ffmpeg" -> "ffmpeg -n -i $input $out"
            "pandoc" -> "pandoc -s $input -o $out"
            else -> "convert $input $out"
        }
    }
    val command = "command -v ${c.tool} >/dev/null || { ${Modules.command(m, TOOLS.getValue(c.tool!!))}; } && " +
        "{ mkdir -p ${guest(dir)}; $jobs; }"
    // Terminal memotong baris yang terlalu panjang.
    return command.takeIf { it.toByteArray().size < 3500 }
}

@Composable
fun ConvertDialog(files: List<File>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { Modules.refresh() }
    val installed by Modules.installed.collectAsState()
    var chosen by remember { mutableStateOf<Conversion?>(null) }
    val kind = group(files[0])
    if (kind.isEmpty() || files.any { group(it) != kind || !it.isFile || !it.canRead() })
        return Info("Konversi", "Pilih file sejenis yang formatnya didukung dan bisa dibaca.", onDismiss)
    val c = chosen
    val title = if (c == null) "Ubah ${files.size} file menjadi" else "Jalankan di modul"
    val targets = Modules.all.filter { it.id in installed && !(c?.tool == "libreoffice" && it.id == "termux") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (c == null) options(kind).forEach { o ->
                    TextButton({
                        val run = o.run
                        if (run == null) chosen = o else {
                            onDismiss()
                            Ops.say("Mengonversi…")
                            Ops.scope.launch {
                                val failed = withContext(Dispatchers.IO) { files.count { runCatching { run(it) }.isFailure } }
                                MediaScannerConnection.scanFile(context.applicationContext, files.map { it.parent }.toTypedArray(), null, null)
                                Ops.say(if (failed == 0) "Konversi selesai" else "$failed file gagal dikonversi")
                            }
                        }
                    }, Modifier.fillMaxWidth()) { Text(o.label) }
                } else {
                    val shared = Environment.getExternalStorageDirectory().path
                    if (!TermOptions.sdcard) Text("Aktifkan akses /sdcard di pengaturan terminal.")
                    else if (files.any { !it.path.startsWith(shared) }) Text("Salin file ke penyimpanan internal dulu.")
                    else if (targets.isEmpty()) Text("Unduh dulu modul Linux di Terminal → Modul" +
                        if (c.tool == "libreoffice") " (Debian atau Ubuntu; butuh ruang besar)." else ".")
                    else targets.forEach { m ->
                        TextButton({
                            val command = inModule(m, c, files)
                            onDismiss()
                            if (command == null) Ops.say("Terlalu banyak file, pilih lebih sedikit")
                            else {
                                TerminalRequest.current = Terminals.open(Access.APP, shared, m, command).id
                                Nav.go(Screen.Terminal)
                            }
                        }, Modifier.fillMaxWidth()) { Text(m.label) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Tutup") } })
}
