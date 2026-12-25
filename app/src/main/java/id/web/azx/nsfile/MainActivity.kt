package id.web.azx.nsfile

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import id.web.azx.nsfile.adb.Adb
import id.web.azx.nsfile.core.*
import id.web.azx.nsfile.ui.*

class MainActivity : ComponentActivity() {
    private var granted by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Engine.init(this)
        Opts.load(this)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(this, intent)
        setContent {
            NsTheme {
                Surface(Modifier.fillMaxSize()) {
                    if (granted) App() else Box(contentAlignment = Alignment.Center) {
                        Button({
                            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:$packageName")))
                        }) { Text("Izinkan akses file") }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(this, intent)
    }

    override fun onResume() {
        super.onResume()
        granted = Environment.isExternalStorageManager()
        // Sambung ulang otomatis bila sebelumnya memakai ADB dan debugging nirkabel masih menyala.
        if (Prefs(this).adbAuto && !Adb.isConnected()) {
            val app = applicationContext
            Thread { runCatching { Adb.connect(app) } }.start()
        }
    }
}

@Composable
private fun App() {
    val context = LocalContext.current
    val message by Ops.message.collectAsState()
    val job by Ops.job.collectAsState()

    LaunchedEffect(message) {
        message?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            Ops.message.value = null
        }
    }
    // Didaftarkan lebih dulu, jadi BackHandler milik layar punya prioritas lebih tinggi.
    BackHandler(Nav.stack.size > 1) { Nav.back() }

    androidx.compose.animation.Crossfade(Nav.stack.last(), label = "layar") { screen -> when (screen) {
        Screen.Home -> HomeScreen()
        Screen.Browser -> BrowserScreen()
        Screen.Terminal -> TerminalScreen()
        Screen.Adb -> AdbScreen()
        Screen.Trash -> TrashScreen()
        Screen.Analyzer -> AnalyzerScreen()
        Screen.Apps -> AppsScreen()
        Screen.Ftp -> FtpScreen()
        Screen.Options -> OptionsScreen()
        Screen.About -> AboutScreen()
        is Screen.Viewer -> key(screen) { ViewerScreen(screen) }
    } }

    Updater.found?.let { u ->
        AlertDialog(onDismissRequest = { Updater.found = null }, title = { Text("Versi ${u.version} tersedia") },
            text = { Text(u.notes.take(600).ifBlank { "Unduh ${u.size / 1_000_000} MB" }) },
            confirmButton = { TextButton({ Updater.found = null; Updater.download(context, u) }) { Text("Unduh & pasang") } },
            dismissButton = { TextButton({ Updater.found = null }) { Text("Nanti") } })
    }

    job?.let { j ->
        AlertDialog(onDismissRequest = {}, title = { Text(j.title) },
            text = {
                Column {
                    Text(j.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (j.total > 0) {
                        LinearProgressIndicator({ (j.done.toFloat() / j.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                        Text("${(j.done * 100 / j.total).coerceIn(0, 100)}%")
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = { TextButton({ Ops.cancel() }) { Text("Batal") } })
    }
}
