package id.web.azx.nsfile.term

import id.web.azx.nsfile.adb.Adb
import id.web.azx.nsfile.core.*
import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.Executors

/**
 * Sesi shell asli. Biasa = /system/bin/sh di PTY (uid aplikasi), ADB = shell adbd (uid shell),
 * Root = su di PTY.
 */
class TermSession(val kind: Access, private val cwd: String, val id: Int,
    val module: Module? = null, private val initial: String? = null) {
    val title = "${module?.label ?: kind.label} $id"
    private val handle = Native.termNew(24, 80)
    private var fd = -1
    private var pid = -1
    private var stream: AdbStream? = null
    private var rows = 24
    private var cols = 80
    private var freed = false
    @Volatile var alive = true
        private set

    /** Naik setiap ada keluaran baru. */
    val revision = MutableStateFlow(0)
    private val writer = Executors.newSingleThreadExecutor()

    // Harus setelah semua properti di atas, karena thread ini langsung memakainya.
    init {
        Thread { run() }.start()
    }

    private fun changed() = revision.update { it + 1 }

    private fun print(data: ByteArray, len: Int = data.size) {
        synchronized(this) { if (!freed) Native.termFeed(handle, data, len) }
        changed()
    }

    private fun run() {
        try {
            if (kind == Access.ADB) runAdb() else runLocal()
        } catch (e: Exception) {
            if (alive) print("\r\n[${e.message}]\r\n".toByteArray())
        }
        alive = false
        changed()
    }

    private fun runLocal() {
        val env = HashMap(System.getenv())
        env["TERM"] = "xterm-256color"
        env["HOME"] = Engine.app.filesDir.absolutePath
        env["TMPDIR"] = Engine.app.cacheDir.absolutePath
        val argv = if (kind == Access.ROOT) arrayOf("/system/bin/sh", "-c", "exec su") else arrayOf("/system/bin/sh")
        val launch = module?.let { Modules.launch(it, TermOptions.sdcard) }
        launch?.let { env.putAll(it.second) }
        val r = Native.ptySpawn(launch?.first ?: argv, env.map { "${it.key}=${it.value}" }.toTypedArray(), cwd, rows, cols)
        if (r < 0) throw NsException("Tidak bisa membuat PTY")
        synchronized(this) {
            fd = r.toInt()
            pid = (r shr 32).toInt()
            Native.ptyResize(fd, rows, cols)
        }
        if (!alive) Native.ptyKill(pid)
        initial?.let { send("$it\r") }
        val buf = ByteArray(8192)
        while (true) {
            val n = Native.ptyRead(fd, buf)
            if (n < 0) break
            print(buf, n)
        }
        val code = synchronized(this) {
            val f = fd
            val p = pid
            fd = -1
            pid = -1
            f to p
        }.let { (f, p) -> Native.ptyFinish(f, p) }
        if (alive) print("\r\n[proses selesai: $code]\r\n".toByteArray())
    }

    private fun runAdb() {
        val s = Adb.open("shell,v2,TERM=xterm-256color,pty:")
        synchronized(this) { stream = s }
        resize(rows, cols, force = true)
        send("cd ${shellQuote(cwd)} 2>/dev/null; clear\r")
        var done = false
        val decoder = ShellV2.Decoder { id, data ->
            when (id) {
                ShellV2.STDOUT, ShellV2.STDERR -> print(data)
                ShellV2.EXIT -> {
                    print("\r\n[proses selesai: ${data.firstOrNull()?.toInt() ?: 0}]\r\n".toByteArray())
                    done = true
                }
            }
        }
        val buf = ByteArray(1 shl 16)
        while (alive && !done) {
            val n = try { s.read(buf, 0, buf.size) } catch (e: java.io.IOException) { -1 }
            if (n < 0) break
            decoder.feed(buf, n)
        }
        runCatching { s.close() }
    }

    private fun write(packetId: Int, data: ByteArray) {
        if (!alive || writer.isShutdown) return
        writer.execute {
            runCatching {
                if (kind == Access.ADB) {
                    val s = synchronized(this) { stream } ?: return@execute
                    var at = 0
                    while (at < data.size) {
                        val part = data.copyOfRange(at, minOf(at + 2048, data.size))
                        val p = ShellV2.packet(packetId, part)
                        s.write(p, 0, p.size)
                        s.flush()
                        at += part.size
                    }
                } else {
                    val f = synchronized(this) { fd }
                    if (f >= 0) Native.ptyWrite(f, data)
                }
            }
        }
    }

    fun send(data: ByteArray) {
        scroll(0)
        write(ShellV2.STDIN, data)
    }

    fun send(text: String) = send(text.toByteArray(Charsets.UTF_8))

    fun resize(newRows: Int, newCols: Int, force: Boolean = false) {
        if (newRows < 2 || newCols < 4 || (!force && newRows == rows && newCols == cols)) return
        rows = newRows
        cols = newCols
        synchronized(this) {
            if (!freed) Native.termResize(handle, rows, cols)
            if (fd >= 0) Native.ptyResize(fd, rows, cols)
        }
        if (kind == Access.ADB) write(ShellV2.WINDOW, "${rows}x$cols,0x0\u0000".toByteArray())
        changed()
    }

    @Synchronized
    fun snapshot(): IntArray? = if (freed) null else Native.termSnapshot(handle)

    @Synchronized
    fun scroll(offset: Int): Int {
        if (freed) return 0
        val r = Native.termScroll(handle, offset)
        changed()
        return r
    }

    fun close() {
        alive = false
        synchronized(this) {
            if (pid > 0) Native.ptyKill(pid)
            if (!freed) Native.termFree(handle)
            freed = true
        }
        val s = synchronized(this) { stream }
        if (s != null) Thread { runCatching { s.close() } }.start()
        writer.shutdown()
    }
}

object Terminals {
    val sessions = MutableStateFlow<List<TermSession>>(emptyList())
    private var next = 1

    fun open(kind: Access, cwd: String, module: Module? = null, initial: String? = null): TermSession {
        val s = TermSession(kind, cwd, next++, module, initial)
        sessions.update { it + s }
        KeepAlive.update()
        return s
    }

    fun close(session: TermSession) {
        session.close()
        sessions.update { it - session }
        KeepAlive.update()
    }
}

object TermOptions {
    private val p get() = Engine.app.getSharedPreferences("nsfile", 0)
    var antiKill: Boolean get() = p.getBoolean("termAntiKill", false); set(v) = p.edit().putBoolean("termAntiKill", v).apply()
    var font: Int get() = p.getInt("termFont", 13); set(v) = p.edit().putInt("termFont", v).apply()
    var sdcard: Boolean get() = p.getBoolean("termSd", true); set(v) = p.edit().putBoolean("termSd", v).apply()
    var awake: Boolean get() = p.getBoolean("termAwake", false); set(v) = p.edit().putBoolean("termAwake", v).apply()
}
