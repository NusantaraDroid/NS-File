package id.web.azx.nsfile.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import id.web.azx.nsfile.adb.Adb
import kotlinx.coroutines.launch
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import id.web.azx.nsfile.core.*
import id.web.azx.nsfile.term.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private fun openModule(m: Module, command: String? = null) {
    if (Modules.working == m.id) return
    TerminalRequest.current = Terminals.open(Access.APP, BrowserState.home, m, command).id
}

@Composable
private fun Line(title: String, sub: String = "", content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall)
        }
        content()
    }

@Composable
private fun Head(text: String) = Text(text, Modifier.padding(16.dp, 16.dp, 16.dp, 4.dp), style = MaterialTheme.typography.titleMedium)

internal fun allowBattery(context: Context) {
    if (context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)) return
    runCatching {
        context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")))
    }
}

private suspend fun disablePhantomKiller(): String = withContext(Dispatchers.IO) {
    val key = "settings_enable_monitor_phantom_procs"
    val out = StringBuilder()
    runCatching {
        val s = Adb.open("shell:settings put global $key false; settings get global $key")
        val buf = ByteArray(256)
        runCatching {
            while (true) {
                val n = s.read(buf, 0, buf.size)
                if (n < 0) break
                out.append(String(buf, 0, n))
            }
        }
        s.close()
    }
    if (out.trim().toString() == "false") "Pembatas proses anak sudah dimatikan" else "Gagal mematikan pembatas"
}

@Composable
private fun ManualInstall(m: Module, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf("/sdcard/Download/${Modules.fileName(m)}") }
    var note by remember { mutableStateOf("Unduh filenya lewat browser atau curl, lalu tekan Pasang.") }
    fun copy(curl: Boolean) {
        scope.launch {
            note = withContext(Dispatchers.IO) { runCatching { Modules.url(m) } }.fold({
                copyText(context, if (curl) "curl -L -o '$path' '$it'" else it)
                "Tersalin"
            }, { "Gagal mengambil link: ${it.message}" })
        }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Pasang ${m.label} manual") },
        text = {
            Column {
                Text(note)
                OutlinedTextField(path, { path = it }, label = { Text("Lokasi file") })
                Row {
                    TextButton({ copy(false) }) { Text("Salin link") }
                    TextButton({ copy(true) }) { Text("Salin curl") }
                }
            }
        },
        confirmButton = { TextButton({ onDismiss(); Modules.install(m, File(path.trim())) }) { Text("Pasang") } },
        dismissButton = { TextButton(onDismiss) { Text("Batal") } })
}

@Composable
fun ModulePage(onClose: () -> Unit, onDesktop: () -> Unit) {
    BackHandler(onBack = onClose)
    val installed by Modules.installed.collectAsState()
    val status by Modules.status.collectAsState()
    val sessions by Terminals.sessions.collectAsState()
    var pick by remember { mutableStateOf<Pair<String, String>?>(null) }
    var delete by remember { mutableStateOf<Module?>(null) }
    val busy by Modules.busy.collectAsState()
    val context = LocalContext.current
    val backups = remember(busy) { Modules.backups() }
    var more by remember { mutableStateOf<Module?>(null) }
    var restore by remember { mutableStateOf<Pair<Module, File>?>(null) }
    var manual by remember { mutableStateOf<Module?>(null) }
    LaunchedEffect(Unit) { Modules.refresh() }
    Page("Modul & sesi", onBack = onClose) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            status?.let { s ->
                Line(s) {
                    if (!busy) TextButton({ Modules.status.value = null }) { Text("OK") }
                    else if (!s.startsWith("Menghapus")) TextButton({ Modules.cancel() }) { Text("Batal") }
                }
            }
            Head("Sesi aktif (${sessions.size})")
            sessions.forEach { s ->
                Line(s.title) {
                    TextButton({ TerminalRequest.current = s.id; onClose() }) { Text("Buka") }
                    TextButton({ Terminals.close(s) }) { Text("Tutup") }
                }
            }
            Head("Desktop")
            val desk = Modules.desktop
            val hasDesk = desk.id in installed
            Line("Desktop ringan", (if (hasDesk) "Terpasang" else "Alpine + XFCE minimal, terpasang ${Modules.moduleSize[desk.id]}") +
                " • X11, tanpa VNC") {}
            Row(Modifier.padding(horizontal = 8.dp)) {
                if (hasDesk) {
                    Button(onDesktop, enabled = !busy) { Text("Jalankan desktop") }
                    TextButton({ openModule(desk); onClose() }, enabled = !busy) { Text("Shell") }
                    TextButton({ more = desk }, enabled = !busy) { Text("Lainnya") }
                } else {
                    Button({ Modules.install(desk) }, enabled = !busy) { Text("Install desktop") }
                    TextButton({ manual = desk }, enabled = !busy) { Text("Manual") }
                }
            }
            Head("Modul rekomendasi • kosong ${fmtSize(context, Modules.freeSpace())}")
            Line("Opsional", "Shell biasa, ADB, dan Root tetap jalan tanpa memasang modul.") {}
            Modules.all.filter { it != Modules.desktop }.forEach { m ->
                val has = m.id in installed
                val info by key(m.id) {
                    produceState("Mengecek ukuran…", has) {
                        value = withContext(Dispatchers.IO) {
                            if (has) "Terpasang • ${fmtSize(context, Modules.stat(m).bytes)}"
                            else {
                                val n = Modules.downloadSize(m)
                                val down = if (n > 0) fmtSize(context, n) else "tidak diketahui"
                                "Unduh $down • terpasang ${Modules.moduleSize[m.id]}"
                            }
                        }
                    }
                }
                Line(m.label, info) {
                    if (has) {
                        TextButton({ openModule(m); onClose() }) { Text("Buka") }
                        TextButton({ more = m }, enabled = !busy) { Text("Lainnya") }
                    } else {
                        TextButton({ Modules.install(m) }, enabled = !busy) { Text("Unduh") }
                        TextButton({ manual = m }, enabled = !busy) { Text("Manual") }
                    }
                }
            }
            if (backups.isNotEmpty()) Head("Backup tersimpan")
            backups.forEach { f ->
                Modules.all.find { f.name.startsWith(it.id + "-") }?.let { m ->
                    Line(f.name, fmtSize(context, f.length())) {
                        TextButton({ restore = m to f }, enabled = !busy) { Text("Pulihkan") }
                    }
                }
            }
            Head("Bahasa pemrograman & alat")
            Modules.packages.forEach { p -> Line(p.first, "Perkiraan ${Modules.packageSize[p.first]}") { TextButton({ pick = p }) { Text("Pasang") } } }
        }
    }
    more?.let { m -> Menu(m.label, listOf("Backup" to { Modules.backup(m) }, "Hapus" to { delete = m })) { more = null } }
    restore?.let { (m, f) ->
        Confirm("Pulihkan ${m.label}?", "Isi modul saat ini diganti dengan ${f.name}.", { restore = null }) { Modules.restore(m, f) }
    }
    manual?.let { m -> ManualInstall(m) { manual = null } }
    pick?.let { (name, spec) ->
        val targets = Modules.all.filter { it.id in installed }
        if (targets.isEmpty()) Info(name, "Pasang Termux atau salah satu Linux dulu.", { pick = null })
        else Menu("Pasang $name di…", targets.map { m -> m.label to { openModule(m, Modules.command(m, spec)); onClose() } }) { pick = null }
    }
    delete?.let { m -> Confirm("Hapus ${m.label}?", "Semua file di dalam modul ini hilang.", { delete = null }) { Modules.remove(listOf(m)) } }
}

@Composable
fun TerminalSettings(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val installed by Modules.installed.collectAsState()
    val status by Modules.status.collectAsState()
    val busy by Modules.busy.collectAsState()
    var font by remember { mutableFloatStateOf(TermOptions.font.toFloat()) }
    var sdcard by remember { mutableStateOf(TermOptions.sdcard) }
    var awake by remember { mutableStateOf(TermOptions.awake) }
    var anti by remember { mutableStateOf(TermOptions.antiKill) }
    var result by remember { mutableStateOf<String?>(null) }
    val adbOn by Adb.connected.collectAsState()
    val scope = rememberCoroutineScope()
    var reset by remember { mutableStateOf(false) }
    var stats by remember { mutableStateOf<List<Pair<Module, Modules.Stat>>?>(null) }
    LaunchedEffect(Unit) { Modules.refresh() }
    LaunchedEffect(installed, busy) {
        stats = null
        stats = withContext(Dispatchers.IO) { Modules.all.filter { it.id in installed }.map { it to Modules.stat(it) } }
    }
    Page("Pengaturan terminal", onBack = onClose) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Head("Tampilan & sesi")
            Line("Ukuran huruf: ${font.toInt()}") {}
            Slider(font, { font = it; TermOptions.font = it.toInt() }, Modifier.padding(horizontal = 16.dp), valueRange = 8f..28f)
            Line("Akses /sdcard di modul", "Berlaku untuk sesi baru") { Switch(sdcard, { sdcard = it; TermOptions.sdcard = it }) }
            Line("Layar tetap menyala") { Switch(awake, { awake = it; TermOptions.awake = it }) }
            Head("Proses latar belakang")
            Line("Anti kill sesi", "Sesi tetap jalan saat layar mati. Baterai lebih boros.") {
                Switch(anti, {
                    anti = it
                    TermOptions.antiKill = it
                    KeepAlive.update()
                    if (it) allowBattery(context)
                })
            }
            Line("Pembatas proses anak (Android 12+)", if (adbOn) "Matikan lewat ADB" else "Sambungkan ADB dulu") {
                TextButton({ scope.launch { result = disablePhantomKiller() } }, enabled = adbOn) { Text("Matikan") }
            }
            result?.let { Line(it) {} }
            Head("Statistik modul")
            val list = stats
            if (list == null) Line("Menghitung…") {} else {
                Line("Total: ${list.size} modul", "${list.sumOf { it.second.files }} file • ${fmtSize(context, list.sumOf { it.second.bytes })}") {}
                list.forEach { (m, s) ->
                    Line(m.label, "${s.files} file • ${fmtSize(context, s.bytes)}" + (s.packages?.let { " • $it paket" } ?: "")) {}
                }
            }
            status?.let { Line(it) {} }
            TextButton({ reset = true }, Modifier.padding(8.dp), enabled = !busy) {
                Text("Reset semua modul", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (reset) Confirm("Reset semua modul?", "Semua modul, paket, dan file di dalamnya dihapus permanen.", { reset = false }) {
        Modules.remove(Modules.all)
    }
}
