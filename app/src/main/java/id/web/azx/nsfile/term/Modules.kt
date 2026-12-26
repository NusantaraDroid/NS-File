package id.web.azx.nsfile.term

import android.os.Build
import android.system.Os
import id.web.azx.nsfile.core.Engine
import id.web.azx.nsfile.core.KeepAlive
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.InputStream
import java.net.URL
import java.util.zip.ZipInputStream

/** pm: pkg (Termux), apt, dnf, apk, pacman. */
data class Module(val id: String, val label: String, val pm: String)

object Modules {
    /** Alpine + XFCE di Xvfb, lihat [Desktop]. */
    val desktop = Module("desktop", "Desktop", "apk")
    val all = listOf(
        desktop,
        Module("termux", "Termux", "pkg"), Module("ubuntu", "Ubuntu", "apt"), Module("debian", "Debian", "apt"),
        Module("kali", "Kali Linux", "apt"), Module("fedora", "Fedora", "dnf"),
        Module("alpine", "Alpine", "apk"), Module("archlinux", "Arch Linux", "pacman"),
    )
    /** Nama rekomendasi → paket untuk pkg, apt, dnf, apk, pacman. */
    val packages = listOf(
        "Python" to "python|python3 python3-pip|python3 python3-pip|python3 py3-pip|python python-pip",
        "Node.js" to "nodejs|nodejs npm|nodejs npm|nodejs npm|nodejs npm",
        "C / C++" to "clang make|build-essential|gcc gcc-c++ make|build-base|base-devel",
        "Java" to "openjdk-17|default-jdk|java-latest-openjdk-devel|openjdk17|jdk-openjdk",
        "Go" to "golang|golang|golang|go|go",
        "Rust" to "rust|rustc cargo|rust cargo|rust cargo|rust",
        "PHP" to "php|php-cli|php-cli|php83|php",
        "Ruby" to "ruby|ruby-full|ruby|ruby|ruby",
        "Git, curl, wget" to "git curl wget|git curl wget|git curl wget|git curl wget|git curl wget",
        "Editor (nano, vim)" to "nano vim|nano vim|nano vim|nano vim|nano vim",
        "SSH" to "openssh|openssh-client openssh-server|openssh|openssh|openssh",
    )
    /** Perkiraan kasar ukuran setelah terpasang. */
    val moduleSize = mapOf("desktop" to "±400 MB", "termux" to "±100 MB", "ubuntu" to "±500 MB", "debian" to "±400 MB", "kali" to "±500 MB",
        "fedora" to "±500 MB", "alpine" to "±10 MB", "archlinux" to "±800 MB")
    val packageSize = mapOf("Python" to "±50–400 MB", "Node.js" to "±80–500 MB", "C / C++" to "±200–600 MB",
        "Java" to "±200–500 MB", "Go" to "±200–600 MB", "Rust" to "±400 MB–1 GB", "PHP" to "±30–100 MB",
        "Ruby" to "±30–300 MB", "Git, curl, wget" to "±30–150 MB", "Editor (nano, vim)" to "±10–80 MB", "SSH" to "±10–50 MB")

    private var index: Pair<Long, List<String>>? = null

    /** Daftar rootfs, disimpan 1 jam. */
    @Synchronized
    private fun index(): List<String> {
        val now = System.currentTimeMillis()
        index?.let { if (now - it.first < 3_600_000) return it.second }
        return URL("https://images.linuxcontainers.org/meta/1.0/index-system").readText().lines().also { index = now to it }
    }

    /** Ukuran unduhan asli dari server, -1 bila tidak diketahui. Jangan panggil di thread utama. */
    fun downloadSize(m: Module): Long = runCatching {
        val c = URL(url(m)).openConnection() as java.net.HttpURLConnection
        c.requestMethod = "HEAD"
        c.connectTimeout = 15_000
        c.readTimeout = 15_000
        try { if (c.responseCode == 200) c.contentLengthLong else -1L } finally { c.disconnect() }
    }.getOrDefault(-1L)

    fun command(m: Module, spec: String): String {
        val p = spec.split("|")[listOf("pkg", "apt", "dnf", "apk", "pacman").indexOf(m.pm)]
        return when (m.pm) {
            "pkg" -> "pkg update -y && pkg install -y $p"
            "apt" -> "apt update && apt install -y $p"
            "dnf" -> "dnf install -y $p"
            "apk" -> "apk add $p"
            else -> "pacman -Sy --needed --noconfirm $p"
        }
    }

    private val root get() = File(Engine.app.filesDir, "modules")
    private val native get() = Engine.app.applicationInfo.nativeLibraryDir
    fun dir(m: Module) = File(root, m.id)
    private fun marker(m: Module) = File(root, "${m.id}.ok")

    val installed = MutableStateFlow<Set<String>>(emptySet())
    val status = MutableStateFlow<String?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    fun refresh() { installed.value = all.filter { marker(it).exists() }.map { it.id }.toSet() }

    private fun prootEnv(): Map<String, String> {
        check(File(native, "libproot.so").exists()) { "proot belum ada di APK. Jalankan tools/proot.sh lalu build ulang." }
        val lib = File(Engine.app.filesDir, "lib").apply { mkdirs() }
        val talloc = File(lib, "libtalloc.so.2")
        talloc.delete()
        Os.symlink("$native/libtalloc.so", talloc.path)
        return mapOf("PROOT_LOADER" to "$native/libproot-loader.so", "PROOT_LOADER_32" to "$native/libproot-loader32.so",
            "PROOT_TMP_DIR" to Engine.app.cacheDir.path, "LD_LIBRARY_PATH" to "${lib.path}:$native")
    }

    /** argv + env untuk membuka shell di dalam modul. */
    fun launch(m: Module, sdcard: Boolean): Pair<Array<String>, Map<String, String>> {
        val a = mutableListOf("$native/libproot.so", "--link2symlink", "--kill-on-exit")
        val d = dir(m).path
        if (sdcard) a += listOf("-b", "/sdcard")
        // Banyak aplikasi desktop butuh /dev/shm, yang tidak ada di Android.
        val shm = if (m.id == desktop.id) File(d, "tmp/shm").apply { mkdirs() } else null
        if (shm != null) a += listOf("-b", "${shm.path}:/dev/shm")
        if (m.pm == "pkg") {
            val t = "/data/data/com.termux/files"
            val pre = "$t/usr"
            a += listOf("-b", "$d:$t", "-w", "$t/home", "/system/bin/env", "-i", "HOME=$t/home", "PREFIX=$pre",
                "PATH=$pre/bin", "TMPDIR=$pre/tmp", "TERM=xterm-256color", "LANG=en_US.UTF-8",
                "LD_PRELOAD=$pre/lib/libtermux-exec.so", "$pre/bin/bash", "-l")
        } else {
            a += listOf("-0", "--sysvipc", "-r", d, "-b", "/dev", "-b", "/proc", "-b", "/sys", "-w", "/root",
                "/usr/bin/env", "-i", "HOME=/root", "TERM=xterm-256color", "LANG=C.UTF-8",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", "/bin/sh", "-l")
        }
        return a.toTypedArray() to prootEnv()
    }

    val busy = MutableStateFlow(false)
    @Volatile private var cancelled = false
    @Volatile var working: String? = null
        private set
    val backupDir = File("/sdcard/Download/NSFile-backup")
    fun backups() = backupDir.listFiles()?.filter { it.name.endsWith(".tar.gz") }?.sortedByDescending { it.lastModified() }.orEmpty()
    fun freeSpace() = Engine.app.filesDir.usableSpace
    fun cancel() { cancelled = true }
    private fun checkCancel() = check(!cancelled) { "Dibatalkan" }

    private fun task(title: String, id: String?, block: () -> String?) {
        if (busy.value) return
        busy.value = true
        cancelled = false
        working = id
        status.value = title
        KeepAlive.moduleBusy = true
        KeepAlive.update()
        scope.launch {
            status.value = try { block() } catch (e: Exception) { if (cancelled) "Dibatalkan" else "Gagal: ${e.message}" }
            working = null
            busy.value = false
            KeepAlive.moduleBusy = false
            KeepAlive.update()
            refresh()
        }
    }

    private fun needSpace(at: File, bytes: Long) =
        check(at.usableSpace >= bytes) { "Ruang kosong kurang, butuh sekitar ${bytes shr 20} MB" }

    private fun pump(input: InputStream, out: java.io.OutputStream, label: String) {
        val buf = ByteArray(1 shl 16)
        var total = 0L
        while (true) {
            checkCancel()
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
            status.value = "$label: ${total shr 20} MB"
        }
    }

    fun install(m: Module, local: File? = null) = task("Menyiapkan ${m.label}…", m.id) {
        try {
            val env = prootEnv()
            check(local == null || local.canRead()) { "File tidak ditemukan atau tidak bisa dibaca" }
            // Perkiraan kasar ruang minimum.
            needSpace(Engine.app.filesDir, when (m.id) { "alpine" -> 150L; "termux" -> 500L; "desktop" -> 1200L; else -> 1500L } shl 20)
            val src = local ?: download(url(m), m)
            checkCancel()
            wipe(dir(m))
            dir(m).mkdirs()
            if (m.pm == "pkg") termux(m, src) else linux(m, env, src)
            if (m.id == desktop.id) desktopPackages()
            checkCancel()
            marker(m).createNewFile()
            null
        } catch (e: Exception) {
            wipe(dir(m))
            throw e
        } finally {
            File(Engine.app.cacheDir, "${m.id}.download").delete()
        }
    }

    private fun closeSessions(list: List<Module>) {
        if (desktop in list) Desktop.stop()
        Terminals.sessions.value.filter { it.module in list }.forEach { Terminals.close(it) }
    }

    private fun desktopPackages() {
        status.value = "Memasang paket desktop…"
        val (argv, env) = launch(desktop, false)
        // XFCE ada di repositori community.
        val script = "grep -q '^[^#].*/community' /etc/apk/repositories || " +
            "{ c=$(sed -n 's|/main$|/community|p' /etc/apk/repositories); echo \"\$c\" >> /etc/apk/repositories; }; " +
            "apk update && apk add ${Desktop.PACKAGES}"
        val pb = ProcessBuilder(*argv, "-c", script).redirectErrorStream(true)
        pb.environment().putAll(env)
        val p = pb.start()
        Thread { while (p.isAlive) { if (cancelled) p.destroyForcibly(); Thread.sleep(300) } }.start()
        var last = ""
        try {
            p.inputStream.bufferedReader().forEachLine { last = it; status.value = "Desktop: ${it.take(80)}" }
            val code = p.waitFor()
            checkCancel()
            check(code == 0) { "Paket desktop gagal dipasang. $last" }
        } finally {
            p.destroy()
        }
    }

    fun backup(m: Module) {
        if (busy.value) return
        closeSessions(listOf(m))
        task("Membackup ${m.label}…", m.id) {
            backupDir.mkdirs()
            needSpace(backupDir, stat(m).bytes / 2)
            Runtime.getRuntime().exec(arrayOf("chmod", "-R", "u+rX", dir(m).path)).waitFor()
            val time = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
            val out = File(backupDir, "${m.id}-$time.tar.gz")
            val part = File(out.path + ".part")
            val p = ProcessBuilder("/system/bin/tar", "-cf", "-", "-C", dir(m).path, ".")
                .redirectError(File(Engine.app.cacheDir, "backup.log")).start()
            try {
                java.util.zip.GZIPOutputStream(part.outputStream().buffered()).use { pump(p.inputStream, it, "Membackup") }
                check(p.waitFor() == 0 && part.renameTo(out)) { "Backup tidak lengkap" }
            } finally {
                p.destroy()
                part.delete()
            }
            "Backup tersimpan: ${out.name}"
        }
    }

    /** Modul lama baru diganti setelah ekstraksi berhasil. */
    fun restore(m: Module, file: File) {
        if (busy.value) return
        closeSessions(listOf(m))
        task("Memulihkan ${m.label}…", m.id) {
            needSpace(Engine.app.filesDir, file.length() * 3)
            val part = File(root, "${m.id}.part")
            wipe(part)
            part.mkdirs()
            val p = ProcessBuilder("/system/bin/tar", "-xpf", "-", "-C", part.path).redirectErrorStream(true)
                .redirectOutput(File(Engine.app.cacheDir, "extract.log")).start()
            try {
                java.util.zip.GZIPInputStream(file.inputStream().buffered()).use { x ->
                    p.outputStream.use { pump(x, it, "Memulihkan") }
                }
                check(p.waitFor() == 0) { "Arsip rusak atau ekstraksi gagal" }
                wipe(dir(m))
                check(part.renameTo(dir(m))) { "Tidak bisa memindahkan hasil" }
                marker(m).createNewFile()
            } finally {
                p.destroy()
                wipe(part)
            }
            "${m.label} sudah dipulihkan"
        }
    }

    private fun download(url: String, m: Module): File {
        val out = File(Engine.app.cacheDir, "${m.id}.download")
        val c = URL(url).openConnection()
        c.connectTimeout = 30_000
        c.readTimeout = 60_000
        c.getInputStream().use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(1 shl 16)
                var total = 0L
                while (true) {
                    checkCancel()
                    val n = input.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    total += n
                    status.value = "Mengunduh ${m.label}: ${total shr 20} MB"
                }
            }
        }
        return out
    }

    fun fileName(m: Module) = if (m.pm == "pkg") "bootstrap-${termuxArch()}.zip" else "${m.id}-rootfs.tar.xz"
    private fun termuxArch() = when (Build.SUPPORTED_ABIS[0]) { "arm64-v8a" -> "aarch64"; "x86_64" -> "x86_64"; else -> "arm" }

    /** Alamat unduhan modul; memakai jaringan, jangan panggil di thread utama. */
    fun url(m: Module): String {
        if (m.pm == "pkg") return "https://github.com/termux/termux-packages/releases/latest/download/${fileName(m)}"
        val arch = when (Build.SUPPORTED_ABIS[0]) { "arm64-v8a" -> "arm64"; "x86_64" -> "amd64"; else -> "armhf" }
        val host = "https://images.linuxcontainers.org"
        val distro = if (m.id == desktop.id) "alpine" else m.id
        val rows = index().map { it.split(";") }
            .filter { it.size >= 6 && it[0] == distro && it[2] == arch && it[3] == "default" }
        // Desktop dikunci ke Alpine 3.23: mulai 3.24 ikon dimuat lewat glycin/bwrap, yang tidak bisa
        // jalan di proot sehingga panel dan wallpaper XFCE crash (layar hitam).
        val row = if (m.id == desktop.id) rows.find { it[1] == Desktop.ALPINE } ?: error("Alpine ${Desktop.ALPINE} tidak tersedia untuk $arch")
        else when (distro) {
            "ubuntu" -> rows.find { it[1] == "noble" }
            "debian" -> rows.find { it[1] == "trixie" }
            "fedora", "alpine" -> rows.filter { it[1].replace(".", "").toIntOrNull() != null }
                .maxByOrNull { v -> v[1].split(".").fold(0) { a, p -> a * 1000 + p.toInt() } }
            else -> rows.find { it[1] == "current" }
        } ?: error("${m.label} tidak tersedia untuk $arch")
        return "$host${row[5]}rootfs.tar.xz"
    }

    private fun termux(m: Module, zip: File) {
        status.value = "Mengekstrak Termux…"
        val usr = File(dir(m), "usr").apply { mkdirs() }
        File(dir(m), "home").mkdirs()
        var links = ""
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                checkCancel()
                val f = File(usr, e.name)
                require(f.canonicalPath.startsWith(usr.canonicalPath + "/")) { "Arsip tidak aman" }
                if (e.name == "SYMLINKS.txt") links = z.readBytes().decodeToString()
                else if (e.isDirectory) f.mkdirs()
                else {
                    f.parentFile!!.mkdirs()
                    f.outputStream().use { z.copyTo(it) }
                    f.setExecutable(true, true)
                }
            }
        }
        links.lineSequence().filter { "←" in it }.forEach {
            val (target, path) = it.split("←")
            val f = File(usr, path)
            f.parentFile!!.mkdirs()
            Os.symlink(target, f.path)
        }
        File(usr, "tmp").mkdirs()
    }

    private fun linux(m: Module, env: Map<String, String>, tar: File) {
        status.value = "Mengekstrak ${m.label}… (bisa beberapa menit)"
        val pb = ProcessBuilder("$native/libproot.so", "--link2symlink", "/system/bin/tar", "-xf", "-",
            "-C", dir(m).path, "--exclude=dev/*").redirectErrorStream(true)
            .redirectOutput(File(Engine.app.cacheDir, "extract.log"))
        pb.environment().putAll(env)
        val p = pb.start()
        val raw = tar.inputStream().buffered()
        val stream: InputStream = when {
            tar.name.endsWith(".gz") -> java.util.zip.GZIPInputStream(raw)
            tar.name.endsWith(".tar") -> raw
            else -> org.tukaani.xz.XZInputStream(raw)
        }
        try {
            stream.use { x -> p.outputStream.use { pump(x, it, "Mengekstrak ${m.label}") } }
            p.waitFor()
        } finally {
            p.destroy()
        }
        check(File(dir(m), "usr/bin").isDirectory) { "Ekstraksi gagal" }
        File(dir(m), "etc/resolv.conf").apply { delete(); writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n") }
    }

    /** rm -rf tidak mengikuti symlink, jadi /sdcard aman. */
    private fun wipe(d: File) {
        File(root, "${d.name}.ok").delete()
        if (!d.exists()) return
        listOf(arrayOf("chmod", "-R", "u+rwX", d.path), arrayOf("rm", "-rf", d.path))
            .forEach { Runtime.getRuntime().exec(it).waitFor() }
    }

    fun remove(list: List<Module>) {
        if (busy.value) return
        closeSessions(list)
        task("Menghapus…", null) { list.forEach { wipe(dir(it)) }; null }
    }

    class Stat(val files: Int, val bytes: Long, val packages: Int?)

    fun stat(m: Module): Stat {
        var files = 0
        var bytes = 0L
        fun walk(f: File) {
            val s = runCatching { Os.lstat(f.path) }.getOrNull() ?: return
            if (android.system.OsConstants.S_ISDIR(s.st_mode)) f.listFiles()?.forEach(::walk)
            else { files++; bytes += s.st_size }
        }
        walk(dir(m))
        val d = dir(m)
        fun count(path: String, prefix: String) =
            File(d, path).takeIf { it.canRead() }?.useLines { l -> l.count { it.startsWith(prefix) } }
        val pk = when (m.pm) {
            "pkg" -> count("usr/var/lib/dpkg/status", "Status: install ok")
            "apt" -> count("var/lib/dpkg/status", "Status: install ok")
            "apk" -> count("lib/apk/db/installed", "P:")
            "pacman" -> File(d, "var/lib/pacman/local").listFiles()?.count { it.isDirectory }
            else -> null
        }
        return Stat(files, bytes, pk)
    }
}
