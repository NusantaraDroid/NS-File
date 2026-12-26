@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package id.web.azx.nsfile

import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import id.web.azx.nsfile.core.*
import id.web.azx.nsfile.ui.*
import java.io.File
import kotlinx.coroutines.*

/** Pemilih file untuk aplikasi lain (mis. tombol unggah di web): ACTION_GET_CONTENT. */
class PickerActivity : ComponentActivity() {
    private var granted by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Engine.init(this)
        Opts.load(this)
        enableEdgeToEdge()
        val types = (intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList() ?: listOfNotNull(intent.type))
            .ifEmpty { listOf("*/*") }
        val multiple = intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
        setContent {
            NsTheme {
                SystemBars()
                Surface(Modifier.fillMaxSize()) {
                    if (granted) Picker(types, multiple, ::finish, ::deliver)
                    else Box(contentAlignment = Alignment.Center) { FileAccessButton() }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        granted = hasFileAccess(this)
    }

    private fun deliver(files: List<File>) {
        runCatching {
            val uris = files.map { FileProvider.getUriForFile(this, "$packageName.files", it) }
            val result = Intent().addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            result.data = uris.first()
            if (uris.size > 1) {
                result.clipData = ClipData.newUri(contentResolver, "file", uris.first()).apply {
                    uris.drop(1).forEach { addItem(ClipData.Item(it)) }
                }
            }
            setResult(RESULT_OK, result)
            finish()
        }.onFailure { Toast.makeText(this, "File ini tidak bisa dikirim", Toast.LENGTH_LONG).show() }
    }
}

private fun accepts(types: List<String>, ext: String): Boolean {
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase()) ?: "application/octet-stream"
    return types.any { it == "*/*" || it == mime || it.endsWith("/*") && mime.startsWith(it.dropLast(1)) }
}

@Composable
private fun Picker(types: List<String>, multiple: Boolean, cancel: () -> Unit, done: (List<File>) -> Unit) {
    val context = LocalContext.current
    val home = BrowserState.home
    val places = remember {
        val cards = storageVolumes(context).filter { !it.primary }.map { it.path to it.name }
        listOf(home to "Internal", "$home/Download" to "Download", "$home/DCIM" to "Kamera") + cards
    }
    // null = daftar file terbaru.
    var dir by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = remember { mutableStateListOf<String>() }
    val items by produceState<List<Item>?>(null, dir) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching {
                val path = dir
                val all = if (path == null) MediaIndex.recent(home) { ensureActive() }
                else Engine.list(path).filter { Opts.hidden || !it.name.startsWith(".") }
                    .sortedWith(compareByDescending<Item> { it.dir }.thenBy { it.name.lowercase() })
                all.filter { !Engine.needsPrivilege(it.path) && (it.dir || accepts(types, it.ext)) }
            }.getOrDefault(emptyList())
        }
    }
    fun up() {
        val path = dir ?: return cancel()
        dir = if (places.any { it.first == path }) null else File(path).parent
    }
    BackHandler(dir != null) { up() }

    val title = dir?.let { path -> places.find { it.first == path }?.second ?: File(path).name } ?: "Pilih file"
    Page(title, onBack = { up() }) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = dir == null, onClick = { dir = null }, label = { Text("Terbaru") })
            places.forEach { (path, name) ->
                FilterChip(selected = dir == path, onClick = { dir = path }, label = { Text(name) })
            }
        }
        val list = items
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when {
                list == null -> CircularProgressIndicator()
                list.isEmpty() -> Text("Tidak ada file yang cocok")
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(list, key = { it.path }) { item ->
                        Tile({
                            when {
                                item.dir -> dir = item.path
                                !multiple -> done(listOf(File(item.path)))
                                !selected.remove(item.path) -> selected.add(item.path)
                            }
                        }, selected = item.path in selected) {
                            FileIcon(item, 40.dp)
                            Label(item.name, if (item.dir) "Folder" else fmtSize(context, item.size))
                        }
                    }
                }
            }
        }
        if (selected.isNotEmpty()) Button({ done(selected.map { File(it) }) },
            Modifier.fillMaxWidth().padding(12.dp)) { Text("Pilih (${selected.size})") }
    }
}
