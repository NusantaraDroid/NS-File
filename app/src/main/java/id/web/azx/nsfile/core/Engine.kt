package id.web.azx.nsfile.core

import android.content.Context
import android.os.Build
import id.web.azx.nsfile.adb.Adb
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class Access(val label: String) { APP("Biasa"), ADB("ADB"), ROOT("Root") }

/**
 * Satu pintu untuk semua operasi file. Path biasa diproses langsung lewat JNI;
 * Android/data, Android/obb, dan path sistem dialihkan ke helper lewat ADB atau root.
 */
object Engine {
    lateinit var app: Context
        private set

    @Volatile var rootAllowed = false
    @Volatile private var current: Closeable? = null
    private var rootResult: Boolean? = null

    fun init(context: Context) {
        app = context.applicationContext
        rootAllowed = Prefs(app).useRoot
    }

    val helper: String get() = app.applicationInfo.nativeLibraryDir + "/libnsd.so"

    private val restricted = Regex("^/storage/(emulated/\\d+|[^/]+)/Android/(data|obb)(/.*)?$")

    fun isRestricted(path: String): Boolean {
        // Android/data dan obb baru dikunci mulai Android 11.
        if (Build.VERSION.SDK_INT < 30) return false
        val m = restricted.matchEntire(path) ?: return false
        val rest = m.groupValues[3]
        return rest != "/${app.packageName}" && !rest.startsWith("/${app.packageName}/")
    }

    fun needsPrivilege(path: String): Boolean = path.startsWith("/") && (isRestricted(path) ||
        !(path.startsWith("/storage/") || path.startsWith("/sdcard") || path.startsWith(app.applicationInfo.dataDir)))

    fun hasRoot(): Boolean = rootResult ?: runCatching {
        val p = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
        val done = p.waitFor(15, TimeUnit.SECONDS)
        if (!done) p.destroy()
        done && p.inputStream.bufferedReader().readText().contains("uid=0")
    }.getOrDefault(false).also { rootResult = it }

    fun privileged(): Access? = when {
        rootAllowed && hasRoot() -> Access.ROOT
        Adb.isConnected() -> Access.ADB
        else -> null
    }

    fun accessFor(args: List<String>): Access =
        if (args.any { needsPrivilege(it) }) privileged() ?: Access.APP else Access.APP

    /** Blocking: panggil dari thread IO. */
    fun call(cmd: String, args: List<String>, onProgress: ((Progress) -> Unit)? = null): String {
        val out = when (accessFor(args)) {
            Access.APP -> local(cmd, args, onProgress)
            Access.ADB -> adb(listOf(cmd) + args, onProgress ?: {})
            Access.ROOT -> root(listOf(cmd) + args, onProgress ?: {})
        }
        return unwrap(out).also { runCatching { syncMedia(cmd, args) } }
    }

    private fun unwrap(out: String): String {
        if (out.startsWith("+")) return out.substring(1)
        throw NsException(out.removePrefix("!"))
    }

    private val systemPath = Regex("^(/(system|system_ext|vendor|product|odm)(/.*)?|/(build|default)\\.prop)$")

    fun isSystem(path: String): Boolean = systemPath.matches(path)

    /** Perintah yang wajib root (mount, tulis file sistem); ADB shell tidak cukup. Blocking. */
    fun asRoot(cmd: String, vararg args: String): String {
        if (!rootAllowed || !hasRoot()) {
            throw NsException("Butuh root. Aktifkan \"Pakai root (su)\" di Akses ADB / root. ADB saja tidak cukup.")
        }
        return unwrap(root(listOf(cmd) + args) {})
    }

    fun list(path: String): List<Item> = parseItems(call("list", listOf(path)))

    fun cancel() {
        Native.cancel()
        // Menutup stream ADB mengirim paket, jadi tidak boleh di thread utama.
        val closing = current ?: return
        Thread { runCatching { closing.close() } }.start()
    }

    private fun local(cmd: String, args: List<String>, onProgress: ((Progress) -> Unit)?): String {
        if (onProgress == null) return Native.call(cmd, args.toTypedArray())
        var running = true
        val poll = Thread {
            while (running) {
                try { Thread.sleep(250) } catch (e: InterruptedException) { break }
                if (running) onProgress(parseProgress(Native.progress()))
            }
        }.apply { start() }
        try {
            return Native.call(cmd, args.toTypedArray())
        } finally {
            running = false
            poll.interrupt()
            poll.join() // kalau tidak, laporan telat bisa memunculkan lagi dialog progres
        }
    }

    private fun remoteCommand() = "${shellQuote(helper)} - 2>&1; printf '\\003'"

    private fun adb(args: List<String>, onProgress: (Progress) -> Unit): String {
        val long = args[0] in LONG
        try {
            Adb.open("exec:${remoteCommand()}").use { stream ->
                if (long) current = stream
                val input = Helper.encodeArgs(args)
                var at = 0
                while (at < input.size) {
                    val n = minOf(4096, input.size - at)
                    stream.write(input, at, n)
                    stream.flush()
                    at += n
                }
                val reader = Helper.Reader(onProgress)
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = try { stream.read(buf, 0, buf.size) } catch (e: IOException) { -1 }
                    if (n < 0) throw reader.failure()
                    reader.feed(buf, n)?.let { return it }
                }
            }
        } catch (e: IOException) {
            Adb.lost()
            throw NsException("Koneksi ADB terputus: ${e.message}")
        } finally {
            if (long) current = null
        }
    }

    private fun root(args: List<String>, onProgress: (Progress) -> Unit): String {
        val p = ProcessBuilder("su", "-c", remoteCommand()).redirectErrorStream(true).start()
        val long = args[0] in LONG
        if (long) current = Closeable { p.destroy() }
        try {
            p.outputStream.write(Helper.encodeArgs(args))
            p.outputStream.flush()
            val reader = Helper.Reader(onProgress)
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = p.inputStream.read(buf)
                if (n < 0) throw reader.failure()
                reader.feed(buf, n)?.let { return it }
            }
        } catch (e: IOException) {
            throw NsException("Root gagal: ${e.message}")
        } finally {
            p.destroy()
            if (long) current = null
        }
    }

    private val LONG = setOf("copy", "move", "delete", "trash", "restore", "empty_trash", "zip", "extract", "hash", "analyze")

    /**
     * File di folder terbatas tidak bisa dibuka langsung oleh penampil. Salin dulu ke cache
     * aplikasi (bisa diakses aplikasi maupun shell).
     */
    fun materialize(path: String): File {
        if (!needsPrivilege(path) || File(path).canRead()) return File(path)
        val dir = bridgeDir(path)
        call("copy", listOf(dir.absolutePath, "1", path))
        return File(dir, path.substringAfterLast('/'))
    }

    fun bridgeDir(path: String): File =
        File(app.externalCacheDir ?: app.cacheDir, "bridge/${path.hashCode().toUInt()}").apply { mkdirs() }

    fun previewDir() = File(app.cacheDir, "preview")

    /** Salin satu entri arsip ke cache untuk dilihat. Selalu lewat proses aplikasi. */
    fun preview(archive: String, entry: String, password: String): String {
        val src = materialize(archive)
        val dir = File(previewDir(), "${(archive + '/' + entry).hashCode().toUInt()}")
        val out = Native.call("arread", arrayOf(src.path, entry, password, dir.path))
        if (out.startsWith("+")) return out.substring(1)
        throw NsException(out.removePrefix("!"))
    }

    fun clearBridge() {
        previewDir().deleteRecursively()
        File(app.externalCacheDir ?: app.cacheDir, "bridge").deleteRecursively()
    }

    /** Akar volume (untuk tempat sampah), atau null kalau di luar penyimpanan. */
    fun volumeRoot(path: String): String? =
        Regex("^/storage/(emulated/\\d+|(?!emulated|self)[^/]+)").find(path)?.value
}
