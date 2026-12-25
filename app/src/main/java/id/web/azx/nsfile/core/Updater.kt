package id.web.azx.nsfile.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.*
import org.json.JSONObject

data class Update(val version: String, val notes: String, val url: String, val size: Long, val sha256: String)

/** Pembaruan dari GitHub Releases; APK dipilih sesuai arsitektur perangkat. */
object Updater {
    private const val LATEST = "https://api.github.com/repos/NusantaraDroid/NS-File/releases/latest"
    var found by mutableStateOf<Update?>(null)

    fun current(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    private fun newer(a: String, b: String): Boolean {
        val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 20_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "NS-File")
    }

    private fun fetch(installed: String): Update? {
        val c = open(LATEST)
        try {
            when (c.responseCode) {
                200 -> {}
                404 -> throw NsException("Belum ada rilis publik")
                403, 429 -> throw NsException("Batas akses GitHub tercapai, coba lagi nanti")
                else -> throw NsException("GitHub menjawab ${c.responseCode}")
            }
            val json = JSONObject(c.inputStream.bufferedReader().readText())
            val version = json.getString("tag_name").removePrefix("v")
            if (!newer(version, installed)) return null
            val list = json.getJSONArray("assets")
            val assets = (0 until list.length()).map { list.getJSONObject(it) }
            // SUPPORTED_ABIS terurut dari yang paling cocok; universal jadi cadangan.
            val asset = (Build.SUPPORTED_ABIS.toList() + "universal").firstNotNullOfOrNull { abi ->
                assets.firstOrNull { it.getString("name").endsWith("-$abi.apk") }
            } ?: throw NsException("Rilis $version tidak punya APK untuk perangkat ini")
            return Update(version, json.optString("body"), asset.getString("browser_download_url"),
                asset.getLong("size"), asset.optString("digest").removePrefix("sha256:").takeIf { it != "null" }.orEmpty())
        } finally {
            c.disconnect()
        }
    }

    fun check(context: Context) {
        val installed = current(context)
        Ops.say("Memeriksa pembaruan…")
        Ops.scope.launch {
            withContext(Dispatchers.IO) { runCatching { fetch(installed) } }
                .onSuccess { if (it == null) Ops.say("Sudah versi terbaru ($installed)") else found = it }
                .onFailure { Ops.say(if (it is NsException) it.message!! else "Gagal terhubung ke GitHub") }
        }
    }

    private fun valid(file: File, u: Update): Boolean {
        if (file.length() != u.size) return false
        if (u.sha256.isEmpty()) return true
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }.equals(u.sha256, true)
    }

    fun download(context: Context, u: Update) {
        val app = context.applicationContext
        val dir = File(app.cacheDir, "update")
        val apk = File(dir, "NS-File-${u.version}.apk")
        Ops.run("Mengunduh pembaruan", { report ->
            if (apk.exists() && valid(apk, u)) return@run
            dir.deleteRecursively()
            dir.mkdirs()
            val part = File(dir, "unduhan.part")
            val c = open(u.url)
            try {
                if (c.responseCode != 200) throw NsException("Unduhan gagal (${c.responseCode})")
                c.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(1 shl 16)
                        var done = 0L
                        while (true) {
                            if (Ops.cancelled) throw NsException("Dibatalkan")
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            report(Progress(done, u.size, apk.name))
                        }
                    }
                }
                if (!valid(part, u) || !part.renameTo(apk)) throw NsException("File unduhan rusak, coba lagi")
            } finally {
                c.disconnect()
                part.delete()
            }
        }) { install(app, apk) }
    }

    private fun install(context: Context, apk: File) {
        runCatching {
            val intent = if (!context.packageManager.canRequestPackageInstalls()) {
                Ops.say("Izinkan pemasangan, lalu periksa pembaruan lagi")
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            } else {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Ops.say("Tidak bisa membuka pemasang") }
    }
}
