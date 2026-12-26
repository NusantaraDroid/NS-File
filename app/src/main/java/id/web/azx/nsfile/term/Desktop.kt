package id.web.azx.nsfile.term

import android.net.LocalSocket
import android.net.LocalSocketAddress
import id.web.azx.nsfile.core.Engine
import id.web.azx.nsfile.core.KeepAlive
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * XFCE minimal di atas Xvfb (server X11 tanpa layar fisik) di dalam proot. NS-File membaca
 * layarnya dari memori dan mengirim input lewat XTEST; tanpa VNC dan tanpa aplikasi lain.
 */
object Desktop {
    const val PACKAGES = "xvfb dbus xfwm4 xfce4-panel xfdesktop xfce4-settings xfce4-terminal thunar mousepad " +
        "adwaita-icon-theme font-dejavu shared-mime-info librsvg rofi"
    const val ALPINE = "3.23"
    val WIDTHS = listOf(800, 960, 1280)

    class Display(val x: X11, val screen: Framebuffer, val socket: LocalSocket)

    /** Terisi bila desktop sudah siap. */
    val display = MutableStateFlow<Display?>(null)
    val error = MutableStateFlow<String?>(null)
    @Volatile private var process: Process? = null
    private val shell = Executors.newSingleThreadExecutor()
    private val pointer = Executors.newSingleThreadExecutor()
    val running get() = process != null
    private val log get() = File(Engine.app.cacheDir, "desktop.log")
    private val root get() = Modules.dir(Modules.desktop)

    private val prefs get() = Engine.app.getSharedPreferences("nsfile", 0)
    var width: Int get() = prefs.getInt("deskWidth", 960); set(v) = prefs.edit().putInt("deskWidth", v).apply()

    /** Tinggi layar X mengikuti perbandingan layar HP dalam posisi melebar, dikurangi bilah atas. */
    private fun height(): Int {
        val m = Engine.app.resources.displayMetrics
        val long = maxOf(m.widthPixels, m.heightPixels)
        val short = minOf(m.widthPixels, m.heightPixels) - (72 * m.density).toInt()
        return (width * short / long).coerceIn(360, 900) / 2 * 2
    }

    private fun clean() {
        File(root, "tmp/nsd").deleteRecursively()
        File(root, "tmp/.X7-lock").delete()
        File(root, "tmp/.X11-unix/X7").delete()
    }

    /** Tema ala macOS dari assets/desktop, dipasang sekali; ubahan pengguna sesudahnya tidak ditimpa. */
    private fun theme() {
        val mark = File(root, "root/.config/nsfile-theme")
        if (mark.exists()) return
        fun copy(from: String, to: File) {
            val children = Engine.app.assets.list(from).orEmpty()
            if (children.isNotEmpty()) children.forEach { copy("$from/$it", File(to, it)) }
            else {
                to.parentFile!!.mkdirs()
                Engine.app.assets.open(from).use { input -> to.outputStream().use { input.copyTo(it) } }
            }
        }
        copy("desktop/config", File(root, "root/.config"))
        copy("desktop/themes", File(root, "root/.themes"))
        mark.createNewFile()
    }

    @Synchronized
    fun start() {
        if (process != null) return
        error.value = null
        try {
            check(File(root, "usr/bin/Xvfb").exists()) {
                "Paket X11 belum ada. Hapus modul Desktop (Lainnya → Hapus), lalu Install desktop lagi."
            }
            val release = runCatching { File(root, "etc/alpine-release").readText().trim() }.getOrDefault("")
            check(release.startsWith("$ALPINE.")) {
                "Desktop terpasang di Alpine $release, yang membuat layar hitam. Hapus modul Desktop " +
                    "(Lainnya → Hapus), lalu Install desktop lagi."
            }
            clean()
            theme()
            val fb = File(root, "tmp/nsd/fb")
            check(fb.mkdirs()) { "Tidak bisa membuat folder kerja" }
            File(root, "tmp/.X11-unix").mkdirs()
            val (argv, env) = Modules.launch(Modules.desktop, TermOptions.sdcard)
            val pb = ProcessBuilder(*argv).redirectErrorStream(true).redirectOutput(log)
            pb.environment().putAll(env)
            val p = pb.start()
            process = p
            // -nolisten local/tcp: hanya soket di folder privat aplikasi yang tersisa.
            val script = """
                export DISPLAY=:7 XDG_RUNTIME_DIR=/tmp/nsd XDG_CURRENT_DESKTOP=XFCE XDG_MENU_PREFIX=xfce-
                export XFCE_PANEL_MIGRATE_DEFAULT=1 SHELL=/bin/sh NO_AT_BRIDGE=1
                export MOZ_DISABLE_CONTENT_SANDBOX=1 CHROMIUM_FLAGS=--no-sandbox
                export DBUS_SESSION_BUS_ADDRESS=unix:path=/tmp/nsd/bus
                chmod 700 /tmp/nsd
                dbus-daemon --session --fork --address=${'$'}DBUS_SESSION_BUS_ADDRESS
                Xvfb :7 -screen 0 ${width}x${height()}x24 -fbdir /tmp/nsd/fb -nolisten tcp -nolisten local -ac &
                i=0; while [ ! -S /tmp/.X11-unix/X7 ] && [ ${'$'}i -lt 100 ]; do sleep 0.2; i=${'$'}((i+1)); done
                xfsettingsd &
                xfwm4 --compositor=off &
                xfce4-panel &
                xfdesktop &
                command -v rofi >/dev/null || apk add rofi &
            """.trimIndent()
            shell.execute { runCatching { p.outputStream.apply { write("$script\n".toByteArray()); flush() } } }
            KeepAlive.update()
            thread { connect(p, File(fb, "Xvfb_screen0")) }
            thread {
                p.waitFor()
                fail(p, "Desktop berhenti")
            }
        } catch (e: Exception) {
            stop()
            error.value = e.message
        }
    }

    private fun connect(p: Process, screenFile: File) {
        val sock = File(root, "tmp/.X11-unix/X7")
        var last = ""
        var tries = 0
        while (process === p && tries++ < 150) {
            if (sock.exists() && screenFile.length() > 4096) {
                val s = LocalSocket()
                try {
                    s.connect(LocalSocketAddress(sock.path, LocalSocketAddress.Namespace.FILESYSTEM))
                    s.soTimeout = 5000
                    val d = Display(X11(s.inputStream, s.outputStream), Framebuffer(screenFile), s)
                    synchronized(this) { if (process === p) display.value = d else s.close() }
                    return
                } catch (e: Exception) {
                    s.close()
                    last = e.message.orEmpty()
                }
            }
            Thread.sleep(200)
        }
        fail(p, "Desktop tidak mau jalan. $last")
    }

    @Synchronized
    private fun fail(p: Process, reason: String) {
        if (process !== p) return
        val tail = runCatching { log.readLines().takeLast(6).joinToString("\n") }.getOrDefault("")
        stop()
        error.value = "$reason\n$tail"
    }

    @Synchronized
    fun stop() {
        val p = process ?: return
        process = null
        runCatching { display.value?.socket?.close() }
        display.value = null
        clean()
        shell.execute {
            runCatching { p.outputStream.apply { write("exit\n".toByteArray()); flush() } }
            if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroyForcibly()
        }
        KeepAlive.update()
    }

    fun logText(): String = runCatching { log.readText().takeLast(6000) }.getOrDefault("").ifBlank { "Log masih kosong" }

    /** Semua perintah X dikirim dari satu thread. */
    fun input(action: X11.() -> Unit) {
        val d = display.value ?: return
        pointer.execute { runCatching { d.x.action() } }
    }
}
