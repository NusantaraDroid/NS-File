package id.web.azx.nsfile.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import id.web.azx.nsfile.R
import id.web.azx.nsfile.core.*
import java.io.File
import kotlinx.coroutines.*

private const val QRIS = "qris.jpg"
private const val TIKTOK = "https://www.tiktok.com/@azxgov"
private const val CHANNEL = "https://whatsapp.com/channel/0029VbEFUuxCBtx7fbNUhF0M"

/** Buka tautan; Android mengarahkannya ke aplikasinya bila terpasang, kalau tidak ke browser. */
private fun openLink(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        .onFailure { Ops.say("Tidak bisa membuka tautan") }
}

/**
 * Semua gambar dikocok lalu dipakai bergiliran, jadi tidak muncul gambar yang sama dua kali
 * berturut-turut. Antrean disimpan supaya tetap bergantian setelah aplikasi ditutup.
 */
private fun nextThumbnail(context: Context): String? {
    val prefs = context.getSharedPreferences("about", Context.MODE_PRIVATE)
    val all = context.assets.list("about").orEmpty().toList()
    if (all.isEmpty()) return null
    val last = prefs.getString("last", null)
    var queue = prefs.getString("queue", "").orEmpty().split(',').filter { it in all }
    if (queue.isEmpty()) {
        queue = all.shuffled()
        if (queue.size > 1 && queue.first() == last) queue = queue.drop(1) + queue.first()
    }
    val pick = queue.first()
    prefs.edit().putString("last", pick).putString("queue", queue.drop(1).joinToString(",")).apply()
    return pick
}

/** Simpan QRIS ke galeri (Pictures/NS-File). */
private fun saveQris(context: Context) {
    if (Build.VERSION.SDK_INT < 29) {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "NS-File")
        val out = File(dir.apply { mkdirs() }, "QRIS-Dukung-NS-File.jpg")
        context.assets.open(QRIS).use { input -> out.outputStream().use { input.copyTo(it) } }
        MediaScannerConnection.scanFile(context, arrayOf(out.path), arrayOf("image/jpeg"), null)
        return
    }
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "QRIS-Dukung-NS-File.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/NS-File")
    }
    val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
        ?: throw NsException("Tidak bisa membuat file")
    try {
        context.assets.open(QRIS).use { input ->
            val output = resolver.openOutputStream(uri) ?: throw NsException("Tidak bisa menulis file")
            output.use { input.copyTo(it) }
        }
    } catch (e: Exception) {
        resolver.delete(uri, null, null) // jangan tinggalkan file kosong
        throw e
    }
}

@Composable
private fun assetImage(path: String?): ImageBitmap? {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, path) {
        value = path?.let {
            withContext(Dispatchers.IO) {
                runCatching { context.assets.open(it).use(BitmapFactory::decodeStream).asImageBitmap() }.getOrNull()
            }
        }
    }
    return bitmap
}

@Composable
fun AboutScreen() {
    val context = LocalContext.current
    val picked = remember { nextThumbnail(context) }
    val thumbnail = assetImage(picked?.let { "about/$it" })
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
    }
    var support by remember { mutableStateOf(false) }

    Page("Tentang") {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Rasio mengikuti gambar supaya tidak ada bagian yang terpotong.
            Box(Modifier.fillMaxWidth()
                .aspectRatio(thumbnail?.let { it.width.toFloat() / it.height } ?: (16f / 9f))
                .clip(RoundedCornerShape(24.dp)).background(cardColor(isDark()))) {
                thumbnail?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            Text("NS-File", style = MaterialTheme.typography.headlineMedium)
            version?.let { Text("Versi $it", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            DocsSection()
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cardColor(isDark()))
                .padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Pengembang", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Irul Azam", style = MaterialTheme.typography.titleMedium)
                Text("Follow TikTok @azxgov", Modifier.clickable { openLink(context, TIKTOK) }.padding(vertical = 8.dp),
                    fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)
                Spacer(Modifier.height(8.dp))
                Image(painterResource(R.drawable.logo_nsd), "Logo NusantaraDroid",
                    Modifier.height(64.dp), contentScale = ContentScale.Fit)
                Text("Support by NusantaraDroid", style = MaterialTheme.typography.titleMedium)
            }
            Button({ support = true }, Modifier.fillMaxWidth()) { Text("Dukung pengembang") }
            OutlinedButton({ openLink(context, CHANNEL) }, Modifier.fillMaxWidth()) { Text("Gabung saluran") }
            Text("Ikuti saluran NusantaraDroid di WhatsApp", color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center)
        }
    }

    if (support) {
        val qris = assetImage(QRIS)
        AlertDialog(onDismissRequest = { support = false }, title = { Text("Dukung pengembang") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    if (qris == null) CircularProgressIndicator()
                    else Image(qris, "QRIS", Modifier.fillMaxWidth().heightIn(max = 460.dp)
                        .clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Fit)
                    Text("Pindai QRIS, atau unduh lalu pilih dari galeri di e-wallet / m-banking.",
                        Modifier.padding(top = 8.dp), textAlign = TextAlign.Center)
                }
            },
            confirmButton = {
                TextButton({
                    val app = context.applicationContext
                    Ops.scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { saveQris(app) } }
                        Ops.say(result.fold({ "QRIS disimpan di Pictures/NS-File" },
                            { "Gagal mengunduh: ${it.message}" }))
                    }
                }) { Text("Unduh QRIS") }
            },
            dismissButton = { TextButton({ support = false }) { Text("Tutup") } })
    }
}
