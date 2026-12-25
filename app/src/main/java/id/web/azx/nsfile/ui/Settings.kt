@file:OptIn(ExperimentalMaterial3Api::class)

package id.web.azx.nsfile.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import dev.chrisbanes.haze.*
import id.web.azx.nsfile.core.*
import id.web.azx.nsfile.term.TermOptions
import java.io.File
import kotlinx.coroutines.*

private val SORTS = listOf("Nama", "Ukuran", "Tanggal", "Jenis")

@Composable
fun OptionsScreen() {
    val context = LocalContext.current
    val haze = remember { HazeState() }
    val changes by Ops.changes.collectAsState()
    var font by remember { mutableFloatStateOf(TermOptions.font.toFloat()) }
    var sdcard by remember { mutableStateOf(TermOptions.sdcard) }
    var awake by remember { mutableStateOf(TermOptions.awake) }
    var antiKill by remember { mutableStateOf(TermOptions.antiKill) }
    var wrap by remember { mutableStateOf(Prefs(context).editorWrap) }
    var adbAuto by remember { mutableStateOf(Prefs(context).adbAuto) }
    var marks by remember(changes) { mutableIntStateOf(Prefs(context).bookmarks.size) }
    var forget by remember { mutableStateOf(false) }
    var cleared by remember { mutableIntStateOf(0) }
    val cache by produceState<Long?>(null, cleared) {
        value = withContext(Dispatchers.IO) {
            listOf(Engine.previewDir(), File(context.externalCacheDir ?: context.cacheDir, "bridge"))
                .sumOf { dir -> dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.fillMaxSize().hazeSource(haze), contentAlignment = Alignment.TopCenter) {
            Backdrop()
            Column(Modifier.widthIn(max = 600.dp).fillMaxSize().statusBarsPadding()
                .verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(16.dp, 4.dp, 16.dp, 96.dp)) {
                IconBtn("back", "Kembali") { Nav.back() }
                Text("Pengaturan", Modifier.padding(4.dp, 4.dp, 4.dp, 16.dp), fontSize = 32.sp,
                    fontWeight = FontWeight.Bold)

                SettingGroup(null) {
                    SettingLine("NS-File", "Versi ${Updater.current(context)}", last = true, icon = "folder",
                        onClick = { Nav.go(Screen.About) })
                }

                SettingGroup("Tampilan") {
                    Column(Modifier.padding(16.dp, 12.dp)) {
                        Text("Tema", fontSize = 16.sp)
                        Row(Modifier.padding(top = 4.dp)) {
                            listOf("Sistem", "Terang", "Gelap").forEachIndexed { i, label ->
                                FilterChip(selected = Opts.theme == i, onClick = { Opts.theme = i; Opts.save() },
                                    label = { Text(label) }, modifier = Modifier.padding(end = 8.dp))
                            }
                        }
                    }
                    SettingRule()
                    SettingToggle("Tampilan kotak", Opts.grid) { Opts.grid = it; Opts.save() }
                    SettingLine("Urutkan berdasarkan", value = SORTS.getOrElse(Opts.sortBy) { SORTS[0] },
                        onClick = { Opts.sortBy = (Opts.sortBy + 1) % SORTS.size; Opts.save() })
                    SettingToggle("Urutan menurun", Opts.sortDesc, last = true) { Opts.sortDesc = it; Opts.save() }
                }

                SettingGroup("File") {
                    SettingToggle("Tampilkan file tersembunyi", Opts.hidden) { Opts.hidden = it; Opts.save() }
                    SettingToggle("Hapus ke tempat sampah dulu", Opts.trash) { Opts.trash = it; Opts.save() }
                    SettingLine("Tempat sampah", onClick = { Nav.go(Screen.Trash) })
                    SettingLine("Hapus semua penanda", value = "$marks", last = true,
                        onClick = { if (marks > 0) forget = true })
                }

                SettingGroup("Editor dan terminal") {
                    SettingToggle("Bungkus kata di editor", wrap) { wrap = it; Prefs(context).editorWrap = it }
                    Column(Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp)) {
                        Text("Ukuran huruf terminal: ${font.toInt()}", fontSize = 16.sp)
                        Slider(font, { font = it; TermOptions.font = it.toInt() }, valueRange = 8f..28f)
                    }
                    SettingRule()
                    SettingToggle("Akses /sdcard di modul", sdcard, "Berlaku untuk sesi baru") {
                        sdcard = it; TermOptions.sdcard = it
                    }
                    SettingToggle("Layar terminal tetap menyala", awake) { awake = it; TermOptions.awake = it }
                    SettingToggle("Anti kill sesi", antiKill, "Baterai lebih boros", last = true) {
                        antiKill = it
                        TermOptions.antiKill = it
                        KeepAlive.update()
                        if (it) allowBattery(context)
                    }
                }

                SettingGroup("Koneksi dan akses") {
                    SettingLine("Akses ADB / root", onClick = { Nav.go(Screen.Adb) })
                    SettingToggle("Sambungkan ADB otomatis", adbAuto) { adbAuto = it; Prefs(context).adbAuto = it }
                    SettingLine("Server FTP", "Akses file dari PC lewat Wi-Fi", onClick = { Nav.go(Screen.Ftp) })
                    SettingLine("Izin akses semua file", last = true, onClick = {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:${context.packageName}")))
                    })
                }

                SettingGroup("Alat") {
                    SettingLine("Analisis penyimpanan", onClick = { Nav.go(Screen.Analyzer) })
                    SettingLine("Kelola aplikasi", onClick = { Nav.go(Screen.Apps) })
                    SettingLine("Bersihkan cache sementara", value = cache?.let { fmtSize(context, it) } ?: "…",
                        last = true, onClick = {
                            Ops.scope.launch {
                                withContext(Dispatchers.IO) { Engine.clearBridge() }
                                cleared++
                                Ops.say("Cache dibersihkan")
                            }
                        })
                }

                SettingGroup("Aplikasi") {
                    SettingLine("Periksa pembaruan", onClick = { Updater.check(context) })
                    SettingLine("Tentang", last = true, onClick = { Nav.go(Screen.About) })
                }
            }
        }
        LiquidBar(listOf(
            BarItem("home", "Beranda") { Nav.home() },
            BarItem("folder", "Files") {
                BrowserState.enter(BrowserState.home)
                Nav.browse()
            },
            BarItem("reload", "Terbaru") {
                BrowserState.enter(BrowserState.home, CATEGORIES.first())
                Nav.browse()
            },
            BarItem("terminal", "Terminal") { openTerminalAt(BrowserState.home) },
            BarItem("gear", "Pengaturan") {},
        ), haze, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp, 8.dp)
            .widthIn(max = 420.dp), selected = 4)
    }

    if (forget) Confirm("Hapus semua penanda?", "Folder dan isinya tidak ikut terhapus.", { forget = false }) {
        Prefs(context).bookmarks = emptySet()
        marks = 0
        Ops.refresh()
    }
}

@Composable
private fun SettingGroup(title: String?, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) Text(title, Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp), fontSize = 13.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.fillMaxWidth().elevatedCard(RoundedCornerShape(22.dp)), content = content)
}

@Composable
private fun SettingRule() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = .5.dp,
    color = MaterialTheme.colorScheme.onSurface.copy(.12f))

@Composable
private fun SettingLine(
    title: String,
    subtitle: String? = null,
    value: String? = null,
    last: Boolean = false,
    icon: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .heightIn(min = 56.dp).padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(ic(icon), null, Modifier.padding(end = 14.dp).size(32.dp),
            tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (value != null) Text(value, Modifier.padding(start = 8.dp), fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (trailing != null) trailing()
        else if (onClick != null) Icon(ic("chevron"), null, Modifier.padding(start = 8.dp).size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (!last) SettingRule()
}

@Composable
private fun SettingToggle(
    title: String,
    checked: Boolean,
    subtitle: String? = null,
    last: Boolean = false,
    change: (Boolean) -> Unit,
) {
    SettingLine(title, subtitle, last = last, onClick = { change(!checked) }) {
        Switch(checked, change, Modifier.padding(start = 12.dp), colors = SwitchDefaults.colors(
            checkedThumbColor = androidx.compose.ui.graphics.Color.White, checkedTrackColor = Accent.Green,
            checkedBorderColor = Accent.Green, uncheckedThumbColor = androidx.compose.ui.graphics.Color.White,
            uncheckedTrackColor = Accent.Slate.copy(.35f),
            uncheckedBorderColor = androidx.compose.ui.graphics.Color.Transparent))
    }
}
