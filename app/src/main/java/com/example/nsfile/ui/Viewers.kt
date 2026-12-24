@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.example.nsfile.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import com.example.nsfile.core.*
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import kotlinx.coroutines.*

@Composable
fun ViewerScreen(screen: Screen.Viewer) {
    if (screen.kind == Kind.ARCHIVE) return ArchiveViewer(screen.path)
    if (screen.kind == Kind.IMAGE) return ImageViewer(screen.path)
    // File di folder terbatas disalin dulu ke cache.
    val loaded by produceState<Result<File>?>(null, screen.path) {
        value = withContext(Dispatchers.IO) { runCatching { Engine.materialize(screen.path) } }
    }
    val result = loaded
    val file = result?.getOrNull()
    if (file == null) {
        Page(File(screen.path).name) {
            Text(result?.exceptionOrNull()?.message ?: "Membuka…", Modifier.padding(16.dp))
        }
        return
    }
    when (screen.kind) {
        Kind.TEXT -> TextViewer(screen.path, file)
        Kind.MEDIA -> MediaViewer(file)
        Kind.PDF -> PdfViewer(file)
        else -> HexViewer(file)
    }
}

private class Loaded(val text: String, val editable: Boolean, val note: String)

private fun readText(file: File): Loaded? {
    val limit = 1_500_000
    val bytes = file.inputStream().use { input -> // readNBytes baru ada di Android 13
        val buf = ByteArray(minOf(file.length(), limit + 1L).toInt().coerceAtLeast(4096))
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        buf.copyOf(minOf(n, limit + 1))
    }
    if (bytes.take(8000).any { it == 0.toByte() }) return null
    val strict = runCatching {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    }.getOrNull()
    val note = when {
        bytes.size > limit -> "Terlalu besar: hanya bagian awal, hanya-baca"
        strict == null -> "Bukan UTF-8: hanya-baca"
        bytes.size > 200_000 -> "File besar: hanya-baca"
        else -> ""
    }
    return Loaded(strict ?: String(bytes, Charsets.UTF_8), note.isEmpty(), note)
}

private fun save(origin: String, file: File, text: String) {
    if (!Engine.needsPrivilege(origin)) {
        // Tulis ke file sementara lalu rename, supaya isi lama tidak hilang bila gagal.
        val tmp = File(file.parentFile, ".nsfile-save-${System.nanoTime()}")
        try {
            tmp.writeText(text)
            if (!tmp.renameTo(file)) throw NsException("Gagal menyimpan")
        } finally {
            tmp.delete()
        }
    } else {
        val mode = runCatching { Engine.call("stat", listOf(origin)).split('\u001f')[3] }.getOrNull()
        val staged = if (file.path != origin) file else File(Engine.bridgeDir(origin), file.name)
        staged.writeText(text)
        Engine.call("copy", listOf(File(origin).parent ?: "/", "1", staged.path))
        if (mode != null) runCatching { Engine.call("chmod", listOf(mode, origin)) }
    }
}

@Composable
private fun TextViewer(origin: String, file: File) {
    val loaded by produceState<Result<Loaded?>?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { readText(file) } }
    }
    var text by remember { mutableStateOf<String?>(null) }
    var dirty by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val content = loaded?.getOrNull()
    LaunchedEffect(loaded) {
        val r = loaded ?: return@LaunchedEffect
        if (r.isSuccess && r.getOrNull() == null) Nav.replace(Screen.Viewer(origin, Kind.HEX))
        text = r.getOrNull()?.text
    }
    BackHandler(dirty) { leaving = true }
    Page(File(origin).name, actions = {
        if (dirty) TextButton({
            val value = text ?: return@TextButton
            Ops.run("Menyimpan", { save(origin, file, value) }) {
                dirty = false
                Ops.say("Tersimpan")
            }
        }) { Text("Simpan") }
    }, onBack = { if (dirty) leaving = true else Nav.back() }) {
        val style = TextStyle(color = LocalContentColor.current, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        val current = text
        when {
            content == null || current == null -> Text(loaded?.exceptionOrNull()?.message ?: "Membaca…", Modifier.padding(16.dp))
            content.editable -> BasicTextField(current, { text = it; dirty = true },
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                textStyle = style, cursorBrush = SolidColor(LocalContentColor.current))
            else -> {
                Text(content.note, Modifier.padding(horizontal = 12.dp))
                val lines = remember(current) { current.lines().flatMap { it.chunked(2000).ifEmpty { listOf("") } } }
                LazyColumn(Modifier.weight(1f).padding(12.dp)) { items(lines) { Text(it, style = style) } }
            }
        }
    }
    if (leaving) Confirm("Buang perubahan?", "Perubahan belum disimpan.", { leaving = false }) { Nav.back() }
}

@Composable
private fun ImageViewer(start: String) {
    val context = LocalContext.current
    var path by remember { mutableStateOf(start) }
    val siblings by produceState(listOf(start), start) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                Engine.list(File(start).parent ?: "/").filter { it.ext in IMAGE_EXT }
                    .sortedBy { it.name.lowercase() }.map { it.path }
            }.getOrDefault(listOf(start))
        }
    }
    val bitmap by produceState<Result<Bitmap>?>(null, path) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(Engine.materialize(path))) { decoder, info, _ ->
                    val longest = maxOf(info.size.width, info.size.height)
                    if (longest > 2560) decoder.setTargetSampleSize(longest / 2560 + 1)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }
        }
    }
    var scale by remember(path) { mutableFloatStateOf(1f) }
    var offset by remember(path) { mutableStateOf(Offset.Zero) }
    val index = siblings.indexOf(path)
    Page(File(path).name, actions = { TextButton({ share(context, listOf(path)) }) { Text("Bagikan") } }) {
        Box(Modifier.weight(1f).fillMaxWidth().pointerInput(path) {
            detectTransformGestures { _, pan, zoom, _ ->
                scale = (scale * zoom).coerceIn(1f, 8f)
                offset = if (scale == 1f) Offset.Zero else offset + pan
            }
        }, contentAlignment = Alignment.Center) {
            val result = bitmap
            val image = result?.getOrNull()
            if (image != null) Image(image.asImageBitmap(), null,
                Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale,
                    translationX = offset.x, translationY = offset.y), contentScale = ContentScale.Fit)
            else Text(if (result == null) "Memuat…" else "Gambar tidak bisa dibuka")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically) {
            TextButton({ path = siblings[index - 1] }, enabled = index > 0) { Text("‹ Sebelumnya") }
            Text("${index + 1} / ${siblings.size}")
            TextButton({ path = siblings[index + 1] }, enabled = index >= 0 && index < siblings.lastIndex) {
                Text("Berikutnya ›")
            }
        }
    }
}

@Composable
private fun MediaViewer(file: File) {
    Page(file.name) {
        AndroidView(factory = { context ->
            VideoView(context).apply {
                val controls = MediaController(context)
                controls.setAnchorView(this)
                setMediaController(controls)
                setVideoPath(file.absolutePath)
                setOnPreparedListener {
                    start()
                    controls.show(0)
                }
                setOnErrorListener { _, _, _ ->
                    Ops.say("Format tidak didukung pemutar bawaan")
                    true
                }
            }
        }, modifier = Modifier.weight(1f).fillMaxWidth(), onRelease = { it.stopPlayback() })
    }
}

@Composable
private fun PdfViewer(file: File) {
    val opened = remember(file) {
        runCatching { PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)) }
    }
    val renderer = opened.getOrNull()
    DisposableEffect(renderer) {
        onDispose { if (renderer != null) synchronized(renderer) { renderer.close() } }
    }
    Page(file.name) {
        if (renderer == null) Text("PDF rusak atau terkunci password", Modifier.padding(16.dp))
        else LazyColumn(Modifier.weight(1f)) {
            items(renderer.pageCount) { i ->
                val page by produceState<Bitmap?>(null, i) {
                    value = withContext(Dispatchers.IO) {
                        runCatching {
                            synchronized(renderer) {
                                renderer.openPage(i).use { p ->
                                    val width = 1400
                                    val bitmap = Bitmap.createBitmap(width, width * p.height / p.width, Bitmap.Config.ARGB_8888)
                                    bitmap.eraseColor(android.graphics.Color.WHITE)
                                    p.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    bitmap
                                }
                            }
                        }.getOrNull()
                    }
                }
                val b = page
                if (b != null) Image(b.asImageBitmap(), "Halaman ${i + 1}", Modifier.fillMaxWidth().padding(4.dp),
                    contentScale = ContentScale.FillWidth)
                else Box(Modifier.fillMaxWidth().height(400.dp))
            }
        }
    }
}

@Composable
private fun HexViewer(file: File) {
    val pageSize = 4096
    var page by remember { mutableIntStateOf(0) }
    val pages = ((file.length() + pageSize - 1) / pageSize).toInt().coerceAtLeast(1)
    val lines by produceState(emptyList<String>(), page) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                RandomAccessFile(file, "r").use { f ->
                    f.seek(page.toLong() * pageSize)
                    val buf = ByteArray(pageSize)
                    val n = f.read(buf).coerceAtLeast(0)
                    (0 until n step 8).map { at ->
                        val row = buf.copyOfRange(at, minOf(at + 8, n))
                        val hex = row.joinToString(" ") { "%02x".format(it) }.padEnd(23)
                        val ascii = row.map { b -> if (b in 32..126) b.toInt().toChar() else '.' }.joinToString("")
                        "%08x  %s  %s".format(page.toLong() * pageSize + at, hex, ascii)
                    }
                }
            }.getOrDefault(listOf("Gagal membaca"))
        }
    }
    Page("Hex · ${file.name}") {
        LazyColumn(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            items(lines) { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically) {
            TextButton({ page-- }, enabled = page > 0) { Text("‹ Sebelumnya") }
            Text("${page + 1} / $pages")
            TextButton({ page++ }, enabled = page < pages - 1) { Text("Berikutnya ›") }
        }
    }
}

@Composable
private fun ArchiveViewer(path: String) {
    val context = LocalContext.current
    var password by remember { mutableStateOf("") }
    var asking by remember { mutableStateOf<String?>(null) }
    val result by produceState<Result<List<String>>?>(null, path, password) {
        value = withContext(Dispatchers.IO) {
            runCatching { Engine.call("arlist", listOf(path, password)).split('\u001e').filter { it.isNotEmpty() } }
        }
    }
    LaunchedEffect(result) { if (result?.exceptionOrNull()?.message == "PASSWORD") asking = "list" }
    fun extract(pw: String) {
        extractArchive(path, File(path).parent ?: "/", pw) { asking = "extract" }
    }
    Page(File(path).name, actions = { TextButton({ extract(password) }) { Text("Ekstrak") } }) {
        val entries = result?.getOrNull()
        if (entries == null) Text(result?.exceptionOrNull()?.message ?: "Membaca arsip…", Modifier.padding(16.dp))
        else LazyColumn(Modifier.weight(1f)) {
            items(entries) { line ->
                val f = line.split('\u001f', limit = 3)
                if (f.size == 3) Row(Modifier.fillMaxWidth().padding(16.dp, 6.dp)) {
                    Text(if (f[0] == "1") "📁 " else "📄 ")
                    Text(f[2], Modifier.weight(1f))
                    if (f[0] != "1") Text(fmtSize(context, f[1].toLongOrNull() ?: 0))
                }
            }
        }
    }
    asking?.let { reason ->
        Ask("Password arsip", secret = true, valid = { it.isNotEmpty() }, onDismiss = { asking = null }) {
            password = it
            if (reason == "extract") extract(it)
        }
    }
}
