@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package id.web.azx.nsfile.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import id.web.azx.nsfile.adb.Adb
import id.web.azx.nsfile.adb.PairingNotice
import id.web.azx.nsfile.core.*
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlinx.coroutines.*

private fun volumes(context: Context): List<Pair<String, String>> = storageVolumes(context).map { it.name to it.path }

private data class Trashed(val root: String, val id: String, val origin: String, val time: Long, val size: Long)

@Composable
fun TrashScreen() {
    val context = LocalContext.current
    val changes by Ops.changes.collectAsState()
    val selected = remember { mutableStateListOf<Trashed>() }
    var confirm by remember { mutableStateOf<String?>(null) }
    val entries by produceState(emptyList<Trashed>(), changes) {
        selected.clear()
        value = withContext(Dispatchers.IO) {
            volumes(context).flatMap { (_, root) ->
                runCatching {
                    Engine.call("trash_list", listOf(root)).split('\u001e').mapNotNull {
                        val f = it.split('\u001f')
                        if (f.size < 5) null else Trashed(root, f[0], f[1], f[2].toLongOrNull() ?: 0, f[3].toLongOrNull() ?: 0)
                    }
                }.getOrDefault(emptyList())
            }.sortedByDescending { it.time }
        }
    }
    fun apply(title: String, cmd: String, targets: List<Trashed>) {
        val grouped = targets.groupBy { it.root }
        Ops.run(title, { report ->
            grouped.forEach { (root, list) -> Engine.call(cmd, listOf(root) + list.map { it.id }, report) }
        })
    }
    Page("Tempat sampah", actions = {
        if (entries.isNotEmpty()) TextButton({ confirm = "all" }) { Text("Kosongkan") }
    }) {
        LazyColumn(Modifier.weight(1f)) {
            if (entries.isEmpty()) item { Text("Kosong", Modifier.padding(16.dp)) }
            items(entries, key = { it.root + it.id }) { t ->
                val toggle = { if (!selected.remove(t)) selected.add(t) }
                Tile({ toggle() }, selected = t in selected) {
                    Label(File(t.origin).name, "${fmtSize(context, t.size)} · dihapus ${fmtTime(t.time)}")
                }
            }
        }
        if (selected.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Button({ apply("Memulihkan", "restore", selected.toList()) }) { Text("Pulihkan") }
            OutlinedButton({ confirm = "selected" }) { Text("Hapus permanen") }
        }
    }
    confirm?.let { what ->
        Confirm("Hapus permanen?", "Tidak bisa dibatalkan.", { confirm = null }) {
            if (what == "all") Ops.run("Mengosongkan sampah", { report ->
                entries.map { it.root }.distinct().forEach { Engine.call("empty_trash", listOf(it), report) }
            }) else apply("Menghapus", "empty_trash", selected.toList())
        }
    }
}

private object AnalyzerState {
    var rows by mutableStateOf<List<List<String>>>(emptyList())
    /** 0 = memindai, 1 = mencari duplikat, 2 = selesai. */
    var stage by mutableIntStateOf(2)
}

private val CATEGORY_NAMES = listOf("Gambar", "Video", "Audio", "Dokumen", "APK", "Arsip", "Lainnya")

private fun parseRows(s: String) = s.split('\u001e').map { it.split('\u001f') }

private fun analyze(root: String) {
    var out = ""
    Ops.background("Analisis", { report ->
        AnalyzerState.rows = emptyList()
        AnalyzerState.stage = 0
        out = Engine.call("analyze", listOf(root)) { progress ->
            report(progress)
            val partial = parseRows(Native.call("analyze_partial", emptyArray()).removePrefix("+"))
            val head = partial.first()
            if (head[0] == "S") {
                AnalyzerState.rows = partial.drop(1)
                AnalyzerState.stage = head[1].toInt()
            }
        }
    }) {
        AnalyzerState.rows = parseRows(out)
        AnalyzerState.stage = 2
    }
}

@Composable
fun AnalyzerScreen() {
    val context = LocalContext.current
    var doomed by remember { mutableStateOf<String?>(null) }
    val rows = AnalyzerState.rows
    val cats = rows.filter { it[0] == "C" && it.size == 4 }.sortedByDescending { it[2].toLong() }
    val large = rows.filter { it[0] == "L" && it.size == 3 }
    val dupes = rows.filter { it[0] == "D" && it.size == 4 }.groupBy { it[1] }.values.toList()
    val total = cats.sumOf { it[2].toLong() }
    val job by Ops.job.collectAsState()
    val running = job?.quiet == true
    val stage = AnalyzerState.stage
    val counting = running && stage == 0
    // Selagi memindai, semua kategori ditampilkan; yang belum ketemu masih berputar.
    val legend = cats.map { it[1] to it } +
        if (counting) CATEGORY_NAMES.filter { name -> cats.none { it[1] == name } }.map { it to null } else emptyList()

    fun open(path: String) {
        BrowserState.enter(File(path).parent ?: "/")
        Nav.browse()
    }

    @Composable
    fun fileRow(path: String, size: Long) {
        Tile({ open(path) }) {
            Label(File(path).name, "${fmtSize(context, size)} · ${File(path).parentFile?.name}")
            TextButton({ doomed = path }, enabled = !running) { Text("Hapus") }
        }
    }

    Page("Analisis penyimpanan") {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (running) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(job?.name.orEmpty(), Modifier.weight(1f).padding(horizontal = 12.dp), fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton({ Ops.cancel() }) { Text("Batal") }
            } else volumes(context).forEach { (label, root) ->
                Button({ analyze(root) }, Modifier.padding(end = 8.dp)) { Text("Pindai $label") }
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            item {
                if (running || cats.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(12.dp)
                    .elevatedCard(RoundedCornerShape(22.dp)).padding(16.dp)) {
                    DonutChart(cats.map { it[2].toLong() }, cats.map { categoryColor(it[1]) }, fmtSize(context, total),
                        if (counting) "memindai…" else if (!running && stage < 2) "belum lengkap" else "terpindai",
                        Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp))
                    legend.forEach { (name, c) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(categoryColor(name)))
                            Text(name, Modifier.weight(1f).padding(start = 10.dp))
                            if (c != null) Text("${fmtSize(context, c[2].toLong())} (${c[3]} file)", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (counting) CircularProgressIndicator(Modifier.padding(start = 8.dp).size(12.dp),
                                strokeWidth = 1.5.dp)
                        }
                    }
                }
                if (large.isNotEmpty()) Text("File terbesar", Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
            }
            items(large) { fileRow(it[2], it[1].toLong()) }
            item {
                if (dupes.isNotEmpty()) Text("File duplikat (isi identik)", Modifier.padding(16.dp),
                    style = MaterialTheme.typography.titleMedium)
                if (running && stage == 1) Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Mencari file duplikat…", Modifier.padding(start = 12.dp))
                }
            }
            dupes.forEach { group ->
                item {
                    Text("${group.size} salinan", Modifier.padding(16.dp, 8.dp, 16.dp, 0.dp))
                    group.forEach { fileRow(it[3], it[2].toLong()) }
                }
            }
        }
    }
    doomed?.let { path ->
        val root = Engine.volumeRoot(path)
        val toTrash = Opts.trash && root != null
        Confirm(if (toTrash) "Pindahkan ke sampah?" else "Hapus permanen?", path, { doomed = null }) {
            Ops.run("Menghapus", { report ->
                if (toTrash) Engine.call("trash", listOf(root!!, path), report) else Engine.call("delete", listOf(path), report)
            }) { AnalyzerState.rows = AnalyzerState.rows.filterNot { it.last() == path } }
        }
    }
}

private class AppEntry(val info: ApplicationInfo, val label: String) {
    val system get() = info.flags and ApplicationInfo.FLAG_SYSTEM != 0
}

private fun backup(context: Context, app: AppEntry) {
    Ops.run("Mencadangkan APK", { report ->
        val dir = File(BrowserState.home, "Download/NSFile/Apk").apply { mkdirs() }
        val version = context.packageManager.getPackageInfo(app.info.packageName, 0).versionName ?: "?"
        val name = "${app.label}-$version".replace(Regex("[/\\\\:*?\"<>|]"), "_")
        val splits = app.info.splitSourceDirs.orEmpty()
        if (splits.isEmpty()) {
            File(app.info.sourceDir).copyTo(File(dir, "$name.apk"), overwrite = true)
        } else {
            val out = File(dir, "$name.apks")
            out.delete()
            Engine.call("zip", listOf(out.path, "", app.info.sourceDir) + splits, report)
        }
    }) { Ops.say("Tersimpan di Download/NSFile/Apk") }
}

private fun adbCommand(command: String) {
    Ops.scope.launch {
        val result = withContext(Dispatchers.IO) { runCatching { Adb.exec(command) } }
        Ops.say(result.fold({ it.ifEmpty { "Selesai" } }, { it.message ?: "Gagal" }))
        Ops.refresh()
    }
}

@Composable
fun AppsScreen() {
    val context = LocalContext.current
    val changes by Ops.changes.collectAsState()
    val adbOn by Adb.connected.collectAsState()
    var showSystem by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<AppEntry?>(null) }
    var wipe by remember { mutableStateOf<AppEntry?>(null) }
    val apps by produceState(emptyList<AppEntry>(), changes) {
        value = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            pm.getInstalledApplications(0).map { AppEntry(it, it.loadLabel(pm).toString()) }
                .sortedBy { it.label.lowercase() }
        }
    }
    val shown = apps.filter {
        (showSystem || !it.system) && (it.label.contains(query, true) || it.info.packageName.contains(query, true))
    }
    Page("Aplikasi (${shown.size})", actions = {
        FilterChip(selected = showSystem, onClick = { showSystem = !showSystem }, label = { Text("Sistem") })
    }) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            placeholder = { Text("Cari aplikasi") }, singleLine = true)
        LazyColumn(Modifier.weight(1f)) {
            items(shown, key = { it.info.packageName }) { app ->
                Tile({ picked = app }) {
                    val path = app.info.sourceDir
                    FileIcon(Item(false, 0, 0, 0, false, path), 40.dp)
                    Label(app.label + if (app.info.enabled) "" else " (nonaktif)",
                        "${app.info.packageName} · ${fmtSize(context, File(path).length())}")
                }
            }
        }
    }
    picked?.let { app ->
        val pkg = app.info.packageName
        val safe = pkg.matches(Regex("[A-Za-z0-9._]+"))
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        context.packageManager.getLaunchIntentForPackage(pkg)?.let { i -> actions += "Buka" to { context.startActivity(i) } }
        actions += "Info aplikasi" to {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
        }
        actions += "Cadangkan APK" to { backup(context, app) }
        if (!app.system) actions += "Copot pemasangan" to {
            context.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))
        }
        if (adbOn && safe && pkg != context.packageName) {
            actions += "Paksa berhenti (ADB)" to { adbCommand("am force-stop $pkg") }
            actions += if (app.info.enabled) "Nonaktifkan (ADB)" to { adbCommand("pm disable-user --user 0 $pkg") }
            else "Aktifkan (ADB)" to { adbCommand("pm enable $pkg") }
            actions += "Hapus data (ADB)" to { wipe = app }
        }
        Menu(app.label, actions) { picked = null }
    }
    wipe?.let { app ->
        Confirm("Hapus semua data ${app.label}?", "Tidak bisa dibatalkan.", { wipe = null }) {
            adbCommand("pm clear ${app.info.packageName}")
        }
    }
}

private object FtpState {
    var url by mutableStateOf<String?>(null)
    var port by mutableStateOf("2121")
    var password by mutableStateOf((100000 + java.security.SecureRandom().nextInt(900000)).toString())
    var readonly by mutableStateOf(false)
    var root by mutableStateOf("")
}

private fun localIp(): String? = runCatching {
    NetworkInterface.getNetworkInterfaces().toList().sortedByDescending { it.name.startsWith("wlan") }
        .flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
}.getOrNull()

@Composable
fun FtpScreen() {
    val context = LocalContext.current
    val root = FtpState.root.ifEmpty { BrowserState.home }
    Page("Server FTP") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Akses file HP dari PC di Wi-Fi yang sama. FTP tidak terenkripsi: pakai hanya di jaringan tepercaya.")
            Text("Folder: $root")
            val url = FtpState.url
            if (url == null) {
                Row {
                    volumes(context).forEach { (label, dir) ->
                        FilterChip(selected = root == dir, onClick = { FtpState.root = dir }, label = { Text(label) },
                            modifier = Modifier.padding(end = 8.dp))
                    }
                    FilterChip(selected = root == BrowserState.path, onClick = { FtpState.root = BrowserState.path },
                        label = { Text("Folder aktif") })
                }
                OutlinedTextField(FtpState.port, { FtpState.port = it.filter(Char::isDigit).take(5) },
                    label = { Text("Port") }, singleLine = true)
                OutlinedTextField(FtpState.password, { FtpState.password = it }, label = { Text("Password") },
                    singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(FtpState.readonly, { FtpState.readonly = it })
                    Text("  Hanya-baca")
                }
                Button({
                    val port = FtpState.port.toIntOrNull()?.takeIf { it in 1024..65535 } ?: return@Button Ops.say("Port 1024–65535")
                    val ip = localIp() ?: return@Button Ops.say("Sambungkan ke Wi-Fi dulu")
                    val result = Native.ftpStart(root, port, "nsfile", FtpState.password, FtpState.readonly)
                    if (result.startsWith("+")) {
                        FtpState.url = "ftp://$ip:${result.drop(1)}"
                        KeepAlive.ftpRunning = true
                        KeepAlive.update()
                    } else Ops.say(result.drop(1))
                }, enabled = FtpState.password.length >= 4) { Text("Mulai server") }
            } else {
                Text(url, style = MaterialTheme.typography.headlineSmall)
                Text("Pengguna: nsfile\nPassword: ${FtpState.password}")
                Button({ copyText(context, url) }) { Text("Salin alamat") }
                OutlinedButton({
                    Native.ftpStop()
                    FtpState.url = null
                    KeepAlive.ftpRunning = false
                    KeepAlive.update()
                }) { Text("Hentikan server") }
            }
        }
    }
}

@Composable
fun AdbScreen() {
    val context = LocalContext.current
    val connected by Adb.connected.collectAsState()
    var code by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var root by remember { mutableStateOf(Engine.rootAllowed) }

    fun work(success: String, block: () -> Unit) {
        busy = true
        Ops.scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(block) }
            busy = false
            Ops.say(result.fold({ success }, { it.message ?: "Gagal" }))
            Ops.refresh()
        }
    }

    fun startNotice() {
        PairingNotice.show(context, "Buka Debugging nirkabel → Sambungkan perangkat dengan kode pairing, " +
            "lalu ketik kodenya di sini.", true)
        Ops.say("Notifikasi dibuat")
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startNotice() else Ops.say("Izin notifikasi ditolak. Pakai isian manual dengan layar terbagi.")
    }

    Page("Akses ADB / root") {
        LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(if (connected) "ADB tersambung" else "ADB belum tersambung",
                    style = MaterialTheme.typography.titleMedium)
                Text("Dengan ADB, aplikasi punya hak user \"shell\": " +
                    (if (Adb.wireless) "Android/data dan Android/obb bisa dibuka, " else "") +
                    "terminal bisa menjalankan pm, am, settings. Data privat aplikasi (/data/data) tetap butuh root." +
                    if (Adb.wireless) "" else " Di Android 10 ke bawah, Android/data sudah terbuka tanpa ADB.")
            }
            if (!connected && !Adb.wireless) item {
                Text("Android 10 ke bawah belum punya Debugging nirkabel. Ulangi setiap HP dinyalakan ulang:\n" +
                    "1. Aktifkan Opsi developer lalu USB debugging.\n" +
                    "2. Colok HP ke PC, jalankan: adb tcpip 5555\n" +
                    "3. Cabut kabel, tekan Sambungkan, lalu pilih Izinkan di dialog HP.\n" +
                    "Port 5555 terbuka ke jaringan Wi-Fi, jadi pakai hanya di jaringan tepercaya.")
                Row {
                    TextButton({ copyText(context, "adb tcpip 5555") }) { Text("Salin perintah") }
                    TextButton({
                        runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                            .onFailure { Ops.say("Opsi developer belum aktif") }
                    }) { Text("Opsi developer") }
                }
            }
            if (!connected && Adb.wireless) item {
                Text("1. Sambungkan Wi-Fi.\n2. Aktifkan Opsi developer (ketuk Nomor build 7×).\n" +
                    "3. Nyalakan Debugging nirkabel.\n4. Tekan Mulai pairing di bawah.\n" +
                    "5. Di Debugging nirkabel pilih \"Sambungkan perangkat dengan kode penyambungan\".\n" +
                    "6. Ketik kode 6 angka di notifikasi NS-File.")
                Row {
                    Button({
                        if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else startNotice()
                    }) { Text("Mulai pairing") }
                    TextButton({
                        runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                            .onFailure { Ops.say("Opsi developer belum aktif") }
                    }) { Text("Opsi developer") }
                }
            }
            if (!connected && Adb.wireless) item {
                Text("Manual (layar terbagi)", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(code, { code = it.filter(Char::isDigit).take(6) }, label = { Text("Kode pairing") },
                    singleLine = true)
                OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) },
                    label = { Text("Port pairing (kosong = otomatis)") }, singleLine = true)
                TextButton({ work("Pairing berhasil") { Adb.pair(context, code, port.toIntOrNull()) } },
                    enabled = !busy && code.length == 6) { Text("Pasangkan") }
            }
            item {
                if (connected) OutlinedButton({ work("Terputus") { Adb.disconnect(context) } }) { Text("Putuskan") }
                else Button({ work("Tersambung") { Adb.connect(context) } }, enabled = !busy) { Text("Sambungkan") }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            item {
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(root, { wanted ->
                        work(if (wanted) "Akses root aktif" else "Root dimatikan") {
                            val ok = !wanted || Engine.hasRoot()
                            if (!ok) throw NsException("Root tidak tersedia / ditolak")
                            Engine.rootAllowed = wanted
                            Prefs(context).useRoot = wanted
                            root = wanted
                        }
                    })
                    Text("  Pakai root (su), bila HP sudah di-root")
                }
            }
        }
    }
}
