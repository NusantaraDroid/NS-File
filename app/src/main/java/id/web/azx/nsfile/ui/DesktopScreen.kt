package id.web.azx.nsfile.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import id.web.azx.nsfile.term.Desktop
import id.web.azx.nsfile.term.TermOptions
import id.web.azx.nsfile.term.X11

@Composable
fun DesktopScreen(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val display by Desktop.display.collectAsState()
    val error by Desktop.error.collectAsState()
    var view by remember { mutableStateOf<XView?>(null) }
    var ctrl by remember { mutableStateOf(false) }
    var alt by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current
    LaunchedEffect(Unit) { Desktop.start() }
    // Desktop jauh lebih nyaman melebar; orientasi dikembalikan saat keluar.
    val activity = LocalContext.current as? Activity
    DisposableEffect(Unit) {
        val old = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { if (old != null) activity?.requestedOrientation = old }
    }

    SystemBars(forceDark = true)
    NsTheme(dark = true) {
        Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding().imePadding()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                IconBtn("back", "Kembali") { onClose() }
                TextButton({ view?.showKeyboard() }, enabled = display != null) { Text("Keyboard") }
                TextButton({ view?.key(X11.ESCAPE) }) { Text("ESC") }
                TextButton({ view?.key(X11.TAB) }) { Text("TAB") }
                TextButton({ ctrl = !ctrl; view?.ctrl = ctrl }) { Text(if (ctrl) "[CTRL]" else "CTRL") }
                TextButton({ alt = !alt; view?.alt = alt }) { Text(if (alt) "[ALT]" else "ALT") }
                listOf("back" to X11.LEFT, "down" to X11.DOWN, "up" to X11.UP, "chevron" to X11.RIGHT).forEach { (icon, sym) ->
                    IconBtn(icon, icon) { view?.key(sym) }
                }
                Box {
                    TextButton({ menu = true }) { Text("Ukuran") }
                    DropdownMenu(menu, { menu = false }) {
                        Desktop.WIDTHS.forEach { w ->
                            DropdownMenuItem(text = { Text("Lebar $w (desktop dimulai ulang)") }, onClick = {
                                menu = false
                                Desktop.width = w
                                Desktop.stop()
                                Desktop.start()
                            })
                        }
                    }
                }
                TextButton({ log = Desktop.logText() }) { Text("Log") }
                TextButton({ Desktop.stop(); onClose() }) { Text("Matikan") }
            }
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) {
                val ready = display
                if (ready != null) key(ready) {
                    AndroidView(factory = { c ->
                        XView(c, ready).also {
                            view = it
                            it.keepScreenOn = TermOptions.awake
                            it.onModifiersUsed = { ctrl = false; alt = false }
                        }
                    }, modifier = Modifier.fillMaxSize(), onRelease = { if (view === it) view = null })
                } else if (error != null) {
                    Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error.orEmpty(), color = Color.White)
                        Button({ Desktop.start() }) { Text("Coba lagi") }
                    }
                } else CircularProgressIndicator()
            }
        }
        log?.let { text ->
            AlertDialog(onDismissRequest = { log = null }, title = { Text("Log desktop") },
                text = { Text(text, Modifier.verticalScroll(rememberScrollState()), fontSize = 11.sp, fontFamily = FontFamily.Monospace) },
                confirmButton = { TextButton({ clipboard.setText(AnnotatedString(text)); log = null }) { Text("Salin") } },
                dismissButton = { TextButton({ log = null }) { Text("Tutup") } })
        }
    }
}
