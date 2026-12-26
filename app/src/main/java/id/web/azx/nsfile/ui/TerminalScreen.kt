@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package id.web.azx.nsfile.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import id.web.azx.nsfile.adb.Adb
import id.web.azx.nsfile.core.*
import id.web.azx.nsfile.term.TermSession
import id.web.azx.nsfile.term.TermOptions
import id.web.azx.nsfile.term.TerminalView
import id.web.azx.nsfile.term.Terminals
import kotlinx.coroutines.launch

object TerminalRequest {
    var cwd: String? = null
    var current by mutableIntStateOf(0)
}

private fun start(kind: Access, cwd: String) {
    TerminalRequest.current = Terminals.open(kind, cwd).id
}

@Composable
fun TerminalScreen() {
    val context = LocalContext.current
    val sessions by Terminals.sessions.collectAsState()
    val adbOn by Adb.connected.collectAsState()
    var view by remember { mutableStateOf<TerminalView?>(null) }
    var ctrl by remember { mutableStateOf(false) }
    var alt by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val cwd = TerminalRequest.cwd ?: BrowserState.path
    var page by remember { mutableIntStateOf(0) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    if (page == 1) return ModulePage({ page = 0 }) { page = 3 }
    if (page == 3) return DesktopScreen { page = 1 }
    if (page == 2) return TerminalSettings { page = 0 }

    // Sekali per kunjungan: buka sesi bila belum ada, atau bila diminta "terminal di sini".
    LaunchedEffect(Unit) {
        if (Terminals.sessions.value.isEmpty() || TerminalRequest.cwd != null && TerminalRequest.cwd != BrowserState.home) {
            start(if (Adb.isConnected()) Access.ADB else Access.APP, cwd)
        }
        TerminalRequest.cwd = null
    }

    val session: TermSession? = sessions.find { it.id == TerminalRequest.current } ?: sessions.lastOrNull()

    SystemBars(forceDark = true)
    NsTheme(dark = true) {
    Box(Modifier.fillMaxSize().background(Color(0xFF000000))) {
        ModalNavigationDrawer(
            drawerState = drawer,
            drawerContent = {
                // Warna panel diatur langsung; kalau lewat background() tertutup panel putih di mode terang.
                ModalDrawerSheet(drawerContainerColor = Color(0xFF141414), drawerContentColor = Color.White) {
                    Text("Terminal NS-File", Modifier.padding(16.dp),
                        style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text("SESI", Modifier.padding(16.dp, 4.dp), fontSize = 11.sp, color = Color(0xFFA0A0A0))
                    sessions.forEach { s ->
                        Row(Modifier.fillMaxWidth()
                            .background(if (s === session) Color.White.copy(.08f) else Color.Transparent)
                            .clickable { TerminalRequest.current = s.id; scope.launch { drawer.close() } }
                            .padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(ic("terminal"), null, Modifier.size(18.dp), tint = Color(0xFFA0A0A0))
                            Text(s.title, Modifier.weight(1f).padding(start = 12.dp), maxLines = 1, color = Color.White)
                            IconButton({ Terminals.close(s) }) {
                                Icon(ic("close"), "Tutup", Modifier.size(16.dp), tint = Color(0xFFA0A0A0))
                            }
                        }
                    }
                    HorizontalDivider(color = Color.White.copy(.1f))
                    Text("SESI BARU", Modifier.padding(16.dp, 8.dp), fontSize = 11.sp, color = Color(0xFFA0A0A0))
                    @Composable
                    fun dentry(label: String, icon: String, enabled: Boolean = true, go: () -> Unit) =
                        NavigationDrawerItem(label = { Text(label, color = if (enabled) Color.White else Color(0xFF666666)) },
                            icon = { Icon(ic(icon), null, Modifier.size(18.dp), tint = Color(0xFFA0A0A0)) },
                            selected = false, onClick = { if (enabled) { scope.launch { drawer.close() }; go() } },
                            colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent))
                    dentry("Shell biasa", "terminal") { start(Access.APP, cwd) }
                    dentry("Shell ADB", "drive", adbOn) { start(Access.ADB, cwd) }
                    dentry("Shell root", "cube", Engine.rootAllowed) { start(Access.ROOT, cwd) }
                    dentry("Atur ADB / root…", "gear") { Nav.go(Screen.Adb) }
                    HorizontalDivider(color = Color.White.copy(.1f), modifier = Modifier.padding(vertical = 8.dp))
                    dentry("Modul", "download") { page = 1 }
                    dentry("Pengaturan terminal", "gear") { page = 2 }
                }
            }) {
            CompositionLocalProvider(LocalContentColor provides Color.White) {
                Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBtn("menu", "Menu terminal") { scope.launch { drawer.open() } }
                        IconBtn("back", "Kembali") { Nav.back() }
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                        sessions.forEach { s ->
                            TextButton({ TerminalRequest.current = s.id }) {
                                Text(s.title, color = if (s === session) Color(0xFFFFFFFF) else Color.Gray)
                            }
                        }
                    }
                    TextButton({ page = 1 }) { Text("Modul") }
                    IconBtn("gear", "Pengaturan terminal") { page = 2 }
                    Box {
                        IconBtn("add", "Sesi baru") { menu = true }
                        DropdownMenu(menu, { menu = false }) {
                            @Composable
                            fun entry(label: String, enabled: Boolean, go: () -> Unit) =
                                DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; go() }, enabled = enabled)
                            entry("Shell biasa", true) { start(Access.APP, cwd) }
                            entry("Shell ADB", adbOn) { start(Access.ADB, cwd) }
                            entry("Shell root", Engine.rootAllowed) { start(Access.ROOT, cwd) }
                            entry("Atur ADB / root…", true) { Nav.go(Screen.Adb) }
                        }
                    }
                    IconBtn("close", "Tutup sesi") { session?.let { Terminals.close(it) } }
                }
                if (session != null) {
                    val revision by session.revision.collectAsState()
                    AndroidView(
                        factory = { c ->
                            TerminalView(c).also {
                                view = it
                                it.keepScreenOn = TermOptions.awake
                                it.post { it.showKeyboard() }
                            }
                        },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        update = {
                            it.session = session
                            it.onModifiersUsed = { ctrl = false; alt = false }
                            if (revision >= 0) it.invalidate()
                        },
                    )
                } else {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Button({ start(Access.APP, cwd) }) { Text("Buka shell") }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    @Composable
                    fun key(label: String, go: () -> Unit, on: Boolean) {
                        TextButton(go, contentPadding = PaddingValues(8.dp)) {
                            if (label in PATHS) Icon(ic(label), label) else Text(label, if (on) Modifier.background(Color.White.copy(.22f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp) else Modifier, color = Color.White)
                        }
                    }
                    key("ESC", { view?.key("ESC") }, false)
                    key("TAB", { view?.key("TAB") }, false)
                    key("CTRL", { ctrl = !ctrl; view?.ctrl = ctrl }, ctrl)
                    key("ALT", { alt = !alt; view?.alt = alt }, alt)
                    listOf("back" to "LEFT", "down" to "DOWN", "up" to "UP", "chevron" to "RIGHT", "HOME" to "HOME",
                        "END" to "END", "PGUP" to "PGUP", "PGDN" to "PGDN").forEach { (label, name) ->
                        key(label, { view?.key(name) }, false)
                    }
                    listOf("|", "/", "-", "~", ">", "&").forEach { ch -> key(ch, { view?.type(ch) }, false) }
                    key("Tempel", { view?.paste() }, false)
                    key("Salin layar", { view?.let { copyText(context, it.visibleText()) } }, false)
                    key("keyboard", { view?.showKeyboard() }, false)
                }
                }
            }
        }
    }
    }
}
