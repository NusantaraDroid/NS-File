@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package id.web.azx.nsfile.ui

import android.os.Environment
import android.os.StatFs
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.content.pm.PackageInfoCompat
import id.web.azx.nsfile.adb.Adb
import id.web.azx.nsfile.core.*
import dev.chrisbanes.haze.*
import java.io.File
import kotlinx.coroutines.*

data class Clip(val paths: List<String>, val cut: Boolean)

/** Tampilan kategori; exts null = file terbaru. */
data class Category(val title: String, val exts: Set<String>?)

val CATEGORIES = listOf(
    Category("Terbaru", null), Category("Gambar", IMAGE_EXT), Category("Video", VIDEO_EXT),
    Category("Audio", AUDIO_EXT), Category("Dokumen", DOC_EXT), Category("APK", setOf("apk", "apks", "xapk", "apkm")),
    Category("Arsip", ARCHIVE_EXT),
)

data class Listing(val items: List<Item>, val error: String?, val locked: Boolean)

object BrowserState {
    /** Isi folder terakhir, supaya saat kembali daftar langsung tampil di posisi semula. */
    val listings = mutableStateMapOf<String, Listing>()
    private val recent = ArrayDeque<String>()
    /** Posisi gulir per folder: indeks item dan offset. */
    val positions = HashMap<String, Pair<Int, Int>>()
    /** File/folder baru yang harus digulir sampai terlihat. */
    var reveal by mutableStateOf<String?>(null)

    fun cache(key: String, listing: Listing) {
        listings[key] = listing
        recent.remove(key)
        recent.addLast(key)
        while (recent.size > 12) listings.remove(recent.removeFirst())
    }

    val home: String = Environment.getExternalStorageDirectory().absolutePath
    val tabs = mutableStateListOf(home)
    var tab by mutableIntStateOf(0)
    var category by mutableStateOf<Category?>(null)
    /** Folder yang dibuka dari tampilan kategori. */
    var folder by mutableStateOf<String?>(null)
    var query by mutableStateOf("")
    var searching by mutableStateOf(false)
    /** Saringan hasil cari: 0 semua, 1 folder, 2 file. */
    var only by mutableIntStateOf(0)
    val selected = mutableStateListOf<String>()
    var clipboard by mutableStateOf<Clip?>(null)

    val path: String get() = tabs[tab]

    /** Titik masuk dari beranda: tombol kembali di sini pulang ke beranda. */
    private var entry = home
    private var entryCategory: Category? = null

    fun enter(dir: String, from: Category? = null) {
        open(dir)
        category = from
        entry = dir
        entryCategory = from
    }

    val atEntry: Boolean
        get() = folder == null && category == entryCategory &&
            (category != null || path == entry || path == home)

    fun open(dir: String) {
        tabs[tab] = dir
        reset()
    }

    fun reset() {
        folder = null
        category = null
        query = ""
        searching = false
        only = 0
        reveal = null
        selected.clear()
    }

    fun newTab(dir: String) {
        tabs.add(dir)
        tab = tabs.lastIndex
        reset()
    }

    fun closeTab() {
        if (tabs.size < 2) return
        tabs.removeAt(tab)
        tab = tab.coerceAtMost(tabs.lastIndex)
        reset()
    }

    fun toggle(path: String) {
        if (!selected.remove(path)) selected.add(path)
    }
}

private sealed class Dialog {
    data class NewName(val folder: Boolean) : Dialog()
    data class Rename(val path: String) : Dialog()
    data class BatchRename(val items: List<Item>) : Dialog()
    data class Delete(val paths: List<String>) : Dialog()
    data class Conflict(val names: String, val dest: String, val clip: Clip) : Dialog()
    data class Compress(val paths: List<String>) : Dialog()
    data class Password(val archive: String, val dest: String) : Dialog()
    data class Properties(val item: Item) : Dialog()
    data class Result(val title: String, val text: String) : Dialog()
    data class Chmod(val item: Item) : Dialog()
    data class Apk(val path: String) : Dialog()
    data object Sort : Dialog()
    data class Remount(val path: String) : Dialog()
}

private var dialog by mutableStateOf<Dialog?>(null)

private fun parentOf(path: String) = File(path).parent ?: "/"

private fun quick(cmd: String, args: List<String>, reveal: String? = null) {
    Ops.scope.launch {
        val result = withContext(Dispatchers.IO) { runCatching { Engine.call(cmd, args) } }
        result.onFailure { Ops.say(it.message ?: "Gagal") }
        if (result.isSuccess && reveal != null) {
            BrowserState.reveal = reveal
            if (!Opts.hidden && File(reveal).name.startsWith(".")) Ops.say("Dibuat, tapi termasuk file tersembunyi")
        }
        Ops.refresh()
    }
}

private fun paste(dest: String, clip: Clip, policy: String) {
    Ops.command(if (clip.cut) "Memindahkan" else "Menyalin", if (clip.cut) "move" else "copy",
        listOf(dest, policy) + clip.paths) {
        if (clip.cut) BrowserState.clipboard = null
    }
}

private fun startPaste(dest: String) {
    val clip = BrowserState.clipboard ?: return
    Ops.scope.launch {
        withContext(Dispatchers.IO) { runCatching { Engine.call("conflicts", listOf(dest) + clip.paths) } }
            .onSuccess { if (it.isEmpty()) paste(dest, clip, "0") else dialog = Dialog.Conflict(it, dest, clip) }
            .onFailure { Ops.say(it.message ?: "Gagal") }
    }
}

fun extractArchive(archive: String, dest: String, password: String, needPassword: () -> Unit) {
    var needed = false
    Ops.run("Mengekstrak", { report ->
        try {
            Engine.call("extract", listOf(archive, dest, password), report)
        } catch (e: NsException) {
            if (e.message == "PASSWORD") needed = true else throw e
        }
    }) { if (needed) needPassword() else Ops.say("Selesai diekstrak") }
}

private fun extract(archive: String, dest: String, password: String = "") =
    extractArchive(archive, dest, password) { dialog = Dialog.Password(archive, dest) }

private fun delete(paths: List<String>, toTrash: Boolean) {
    Ops.run(if (toTrash) "Memindahkan ke sampah" else "Menghapus", { report ->
        if (toTrash) paths.groupBy { Engine.volumeRoot(it)!! }.forEach { (root, list) ->
            Engine.call("trash", listOf(root) + list, report)
        } else Engine.call("delete", paths, report)
    }) { BrowserState.selected.clear() }
}

/** Cache milik aplikasi lain tidak dimasukkan ke kategori dan "Terbaru". */
private fun List<Item>.outsideAppData() = filterNot { "/Android/data/" in it.path }

private fun sorted(items: List<Item>): List<Item> {
    var by: Comparator<Item> = when (Opts.sortBy) {
        1 -> compareBy { it.size }
        2 -> compareBy { it.time }
        3 -> compareBy<Item> { it.ext }.thenBy { it.name.lowercase() }
        else -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
    }
    if (Opts.sortDesc) by = by.reversed()
    return items.filter { Opts.hidden || !it.name.startsWith(".") }
        .sortedWith(compareByDescending<Item> { it.dir }.then(by))
}

@Composable
fun BrowserScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val haze = remember { HazeState() }
    val state = BrowserState
    val path = state.path
    val category = state.category
    val changes by Ops.changes.collectAsState()
    val adbOn by Adb.connected.collectAsState()
    var header by remember { mutableIntStateOf(0) }

    val loadKey = "$path|${category?.title}|${state.query}"
    val listing = state.listings[loadKey]
    val items = listing?.items ?: emptyList()
    val error = listing?.error
    val locked = listing?.locked == true

    LaunchedEffect(loadKey, changes, adbOn) {
        if (state.query.isNotBlank()) delay(150)
        val query = state.query
        val needsAccess = withContext(Dispatchers.IO) { Engine.needsPrivilege(path) && Engine.privileged() == null }
        val result = withContext(Dispatchers.IO) {
            val check = { ensureActive() }
            runCatching {
                when {
                    category != null && category.exts == null -> MediaIndex.orElse(
                        { MediaIndex.recent(state.home, check) },
                        { parseItems(Engine.call("recent", listOf(state.home))).outsideAppData() })
                    category != null -> MediaIndex.orElse(
                        { MediaIndex.search(state.home, query, category.exts, 20_000, check) },
                        { parseItems(Engine.call("search",
                            listOf(state.home, query, category.exts!!.joinToString(","), "0"))).outsideAppData() })
                    query.isNotBlank() -> {
                        val slow = { parseItems(Engine.call("search", listOf(path, query, "", "0"))) }
                        if (MediaIndex.covers(path))
                            MediaIndex.orElse({ MediaIndex.search(path, query, null, 3000, check) }, slow)
                        else slow()
                    }
                    else -> Engine.list(path)
                }
            }
        }
        state.cache(loadKey, Listing(result.getOrDefault(emptyList()), result.exceptionOrNull()?.message, needsAccess))
    }

    // "Terbaru" sudah terurut dari Rust.
    // Kategori dikelompokkan per folder: cukup nama foldernya, isinya tampil setelah diketuk.
    val inCategory = category?.exts != null && state.query.isBlank()
    val grouped = inCategory && state.folder == null
    val shown = remember(items, Opts.sortBy, Opts.sortDesc, Opts.hidden, category, state.folder, grouped, inCategory,
        state.only, state.query) { when {
        category != null && category.exts == null -> items
        grouped -> {
            val (loose, nested) = sorted(items).partition { parentOf(it.path) == state.home }
            sorted(nested.groupBy { parentOf(it.path) }
                .map { (dir, files) -> Item(true, 0, files.maxOf { it.time }, 0, false, dir) }) + loose
        }
        inCategory -> sorted(items.filter { parentOf(it.path) == state.folder })
        else -> sorted(items).filter {
            state.query.isBlank() || state.only == 0 || it.dir == (state.only == 1)
        }
    } }
    // Baris folder kelompok tidak boleh dipilih, supaya folder aslinya tidak ikut terhapus.
    val selectable = remember(shown, grouped) { shown.filterNot { grouped && it.dir } }

    val scrollKey = "${state.tab}|$loadKey|${state.folder}"
    val saved = state.positions[scrollKey] ?: (0 to 0)
    val listState = remember(scrollKey, Opts.grid) { LazyListState(saved.first, saved.second) }
    val gridState = remember(scrollKey, Opts.grid) { LazyGridState(saved.first, saved.second) }
    DisposableEffect(listState, gridState) {
        val grid = Opts.grid
        onDispose {
            state.positions[scrollKey] = if (grid) gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset
                else listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }
    }
    var flash by remember { mutableStateOf<String?>(null) }
    val reveal = state.reveal
    LaunchedEffect(reveal, shown) {
        val at = shown.indexOfFirst { it.path == reveal }
        if (at < 0) return@LaunchedEffect
        if (Opts.grid) gridState.scrollToItem(at) else listState.scrollToItem(at)
        flash = reveal
        state.reveal = null
    }
    LaunchedEffect(flash) { if (flash != null) { delay(2500); flash = null } }
    fun pick(item: Item) {
        if (grouped && item.dir) state.folder = item.path else state.toggle(item.path)
    }

    fun click(item: Item) {
        when {
            grouped && item.dir -> state.folder = item.path
            state.selected.isNotEmpty() -> state.toggle(item.path)
            item.dir -> state.open(item.path)
            item.ext == "apk" -> dialog = Dialog.Apk(item.path)
            else -> {
                val kind = kindFor(item.ext)
                    ?: if (langOf(item.name)?.style.let { it != null && it != "doc" }) Kind.TEXT else null
                if (kind != null) Nav.go(Screen.Viewer(item.path, kind))
                else scope.launch {
                    withContext(Dispatchers.IO) { runCatching { Engine.materialize(item.path) } }
                        .onSuccess { openExternal(context, it) }
                        .onFailure { Ops.say(it.message ?: "Gagal membuka") }
                }
            }
        }
    }

    BackHandler(drawer.isOpen || state.selected.isNotEmpty() || state.searching || !state.atEntry) {
        when {
            drawer.isOpen -> scope.launch { drawer.close() }
            state.selected.isNotEmpty() -> state.selected.clear()
            state.searching -> { state.searching = false; state.query = "" }
            state.folder != null -> state.folder = null
            category != null -> state.category = null
            path != state.home -> state.open(if (path == "/" || Engine.volumeRoot(path) == path) state.home else parentOf(path))
            else -> Nav.back()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen,
        drawerContent = { ModalDrawerSheet(drawerWidth()) { DrawerContent { scope.launch { drawer.close() } } } },
    ) {
        Box(Modifier.fillMaxSize()) {
            val top = with(LocalDensity.current) { header.toDp() }
            val padding = PaddingValues(top = top + 4.dp, bottom = 140.dp, end = 16.dp)
            Box(Modifier.fillMaxSize().hazeSource(haze)) {
                Backdrop()
                if (listing != null) key(scrollKey) {
                    if (Opts.grid) {
                        LazyVerticalGrid(GridCells.Adaptive(100.dp), Modifier.fillMaxSize(), gridState, contentPadding = padding) {
                            items(shown, key = { it.path }) { f ->
                                val mark = if (state.selected.isEmpty() || grouped && f.dir) null
                                    else f.path in state.selected
                                GridCell(f, f.path == flash, mark, { click(f) }, { pick(f) })
                            }
                        }
                    } else {
                        LazyColumn(Modifier.align(Alignment.TopCenter).widthIn(max = 840.dp).fillMaxSize(), listState,
                            contentPadding = padding) {
                            items(shown, key = { it.path }) { f ->
                                FileRow({ click(f) }, { pick(f) }, f.path in state.selected || f.path == flash, end = 0.dp) {
                                    FileIcon(f, 44.dp)
                                    val info = remember(f) {
                                        if (f.dir) fmtTime(f.time) else "${fmtSize(context, f.size)} · ${fmtTime(f.time)}"
                                    }
                                    RowText(if (f.link) "${f.name} (tautan)" else f.name,
                                        if (!grouped && (category?.exts == null && category != null || state.query.isNotBlank()))
                                            "$info · ${File(parentOf(f.path)).name}" else info)
                                    // Mode pilih: titik tiga berganti lingkaran centang.
                                    if (state.selected.isEmpty()) IconBtn("more", "Pilih") { pick(f) }
                                    else if (!(grouped && f.dir)) Box(Modifier.size(48.dp), Alignment.Center) {
                                        SelectMark(f.path in state.selected)
                                    }
                                }
                            }
                        }
                    }
                }
                if (shown.isEmpty() && listing != null) {
                    Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (locked) "Folder ini dibatasi Android." else error ?: "Tidak ada file", textAlign = TextAlign.Center)
                        if (locked) Button({ Nav.go(Screen.Adb) }) { Text("Buka dengan ADB / root") }
                    }
                }
                if (listing == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
            }

            Header(Modifier.onSizeChanged { header = it.height }.statusBarsPadding().padding(8.dp).widthIn(max = 840.dp).glass(haze),
                selectable) { scope.launch { drawer.open() } }

            val side = Modifier.align(Alignment.CenterEnd).padding(top = top + 4.dp, bottom = 140.dp)
            if (listing != null) { if (Opts.grid) FastScroller(gridState, side) else FastScroller(listState, side) }

            BottomBar(selectable, haze)
        }
    }
    BrowserDialogs()
}

/** Baris daftar berbentuk kartu. */
@Composable
fun FileRow(
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    selected: Boolean,
    end: Dp = 12.dp,
    content: @Composable RowScope.() -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = end, top = 3.dp, bottom = 3.dp)
        .clip(RoundedCornerShape(16.dp))
        .background(if (selected) cardColor(isDark(), true) else surfaceColor())
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)
        .heightIn(min = 64.dp).padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable
fun RowScope.RowText(title: String, subtitle: String) {
    Column(Modifier.weight(1f).padding(start = 12.dp)) {
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, lineHeight = 20.sp)
        Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, lineHeight = 16.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Lingkaran pilihan: kosong, atau biru bercentang bila dipilih. */
@Composable
private fun SelectMark(checked: Boolean, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    Box(modifier.size(24.dp).clip(CircleShape)
        .background(if (checked) color else surfaceColor())
        .border(2.dp, if (checked) color else MaterialTheme.colorScheme.onSurfaceVariant.copy(.5f), CircleShape),
        contentAlignment = Alignment.Center) {
        if (checked) Icon(ic("check"), "Dipilih", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimary)
    }
}

@Composable
private fun GridCell(item: Item, flash: Boolean, mark: Boolean?, onClick: () -> Unit, onLongClick: () -> Unit) {
    Box(Modifier.padding(4.dp).clip(RoundedCornerShape(16.dp))
        .background(if (flash || item.path in BrowserState.selected) cardColor(isDark(), true) else surfaceColor())
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            FileIcon(item, 60.dp)
            Text(item.name, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 12.sp,
                textAlign = TextAlign.Center)
        }
        if (mark != null) SelectMark(mark, Modifier.align(Alignment.TopEnd).padding(6.dp))
    }
}

@Composable
private fun Header(modifier: Modifier, shown: List<Item>, openDrawer: () -> Unit) {
    val state = BrowserState
    var menu by remember { mutableStateOf(false) }
    Column(modifier.padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn("menu", "Menu", onClick = openDrawer)
            val title = when {
                state.selected.isNotEmpty() -> "${state.selected.size} dipilih"
                state.folder != null -> File(state.folder!!).name
                state.category != null -> state.category!!.title
                state.path == state.home -> "Penyimpanan"
                state.path == "/" -> "Root"
                else -> File(state.path).name
            }
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            IconBtn("search", "Cari") { state.searching = !state.searching; state.query = ""; state.only = 0 }
            Box {
                IconBtn("more", "Opsi lain") { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    @Composable
                    fun entry(label: String, last: Boolean = false, go: () -> Unit) {
                        DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; go() })
                        if (!last) Separator()
                    }
                    entry("Folder baru") { dialog = Dialog.NewName(true) }
                    entry("File baru") { dialog = Dialog.NewName(false) }
                    entry("Pilih semua") { state.selected.clear(); state.selected.addAll(shown.map { it.path }) }
                    entry("Urutkan…") { dialog = Dialog.Sort }
                    entry(if (Opts.grid) "Tampilan daftar" else "Tampilan kotak") { Opts.grid = !Opts.grid; Opts.save() }
                    entry(if (Opts.hidden) "Sembunyikan file tersembunyi" else "Tampilkan file tersembunyi") {
                        Opts.hidden = !Opts.hidden; Opts.save()
                    }
                    entry("Tab baru") { state.newTab(state.path) }
                    if (state.tabs.size > 1) entry("Tutup tab") { state.closeTab() }
                    entry("Tandai folder ini") { bookmark(state.path) }
                    entry("Terminal di sini") { openTerminalAt(state.path) }
                    entry("Remount partisi…") { dialog = Dialog.Remount(remountTarget(state.path)) }
                    entry("Segarkan", last = true) { Ops.refresh() }
                }
            }
        }
        if (state.tabs.size > 1) Row(Modifier.horizontalScroll(rememberScrollState())) {
            state.tabs.forEachIndexed { i, dir ->
                FilterChip(selected = i == state.tab, onClick = { state.tab = i; state.reset() },
                    label = { Text(if (dir == state.home) "Penyimpanan" else File(dir).name.ifEmpty { "/" }) },
                    modifier = Modifier.padding(end = 6.dp))
            }
        }
        if (state.category == null) Row(Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically) {
            val path = state.path
            val base = if (path.startsWith(state.home)) state.home else "/"
            var at = base
            Text(if (base == "/") "/" else "Internal",
                Modifier.clickable { state.open(base) }.padding(horizontal = 8.dp, vertical = 4.dp))
            path.removePrefix(base).split('/').filter { it.isNotEmpty() }.forEach { part ->
                at = at.trimEnd('/') + "/" + part
                val target = at
                Icon(ic("chevron"), null, Modifier.size(16.dp))
                Text(part, Modifier.clickable { state.open(target) }.padding(horizontal = 4.dp, vertical = 4.dp))
            }
        }
        if (state.searching) {
            OutlinedTextField(state.query, { state.query = it }, Modifier.fillMaxWidth(),
                placeholder = { Text("Cari nama file") }, singleLine = true, shape = CircleShape,
                leadingIcon = { Icon(ic("search"), null) },
                colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = surfaceColor(),
                    unfocusedContainerColor = surfaceColor(), unfocusedBorderColor = Color.Transparent))
            if (state.category == null) Row {
                listOf("Semua", "Folder", "File").forEachIndexed { i, label ->
                    FilterChip(selected = state.only == i, onClick = { state.only = i },
                        label = { Text(label) }, modifier = Modifier.padding(end = 6.dp))
                }
            }
        }
    }
}

private fun bookmark(path: String) {
    val prefs = Prefs(Engine.app)
    prefs.bookmarks = prefs.bookmarks + path
    Ops.say("Ditandai")
}

@Composable
private fun BottomBar(shown: List<Item>, haze: HazeState) {
    val context = LocalContext.current
    val state = BrowserState
    var more by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var converting by remember { mutableStateOf<List<java.io.File>?>(null) }
    converting?.let { ConvertDialog(it) { converting = null } }
    val selected = state.selected.toList()
    val clip = state.clipboard
    val canAdd = selected.isEmpty() && clip == null && state.category == null
    LaunchedEffect(canAdd, state.path) { adding = false }

    val bar = when {
        selected.isNotEmpty() -> listOf(
            BarItem("copy", "Salin") { state.clipboard = Clip(selected, false); state.selected.clear() },
            BarItem("move", "Pindah") { state.clipboard = Clip(selected, true); state.selected.clear() },
            BarItem("delete", "Hapus") { dialog = Dialog.Delete(selected) },
            BarItem("share", "Bagikan") { share(context, selected) },
            BarItem("more", "Lainnya") { more = true },
        )
        clip != null -> listOf(
            BarItem("paste", "Tempel (${clip.paths.size})", state.category == null) { startPaste(state.path) },
            BarItem("close", "Batal") { state.clipboard = null },
        )
        else -> listOf(
            BarItem("home", "Beranda") { adding = false; Nav.home() },
            BarItem("folder", "Files") { adding = false; state.enter(state.home) },
            BarItem("add", "Tambah", state.category == null) { adding = !adding },
            BarItem("sort", "Urutkan") { adding = false; dialog = Dialog.Sort },
            BarItem("terminal", "Terminal") { adding = false; openTerminalAt(state.path) },
        )
    }

    Box(Modifier.fillMaxSize()) {
        if (adding && canAdd) {
            // Ketuk di luar atau tombol kembali menutup pilihan.
            BackHandler { adding = false }
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { adding = false } })
        }
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp, 8.dp)
            .widthIn(max = 420.dp).fillMaxWidth()) {
            val origin = TransformOrigin(.5f, 1f)
            AnimatedVisibility(adding && canAdd, Modifier.align(Alignment.CenterHorizontally),
                enter = fadeIn() + scaleIn(spring(.6f, 500f), initialScale = .6f, transformOrigin = origin),
                exit = fadeOut() + scaleOut(targetScale = .8f, transformOrigin = origin)) {
                LiquidBar(listOf(
                    BarItem("file", "File") { adding = false; dialog = Dialog.NewName(false) },
                    BarItem("folder", "Folder") { adding = false; dialog = Dialog.NewName(true) },
                ), haze, Modifier.padding(bottom = 12.dp).width(208.dp))
            }
            // Penanda "Files" hanya pada bar navigasi, bukan bar aksi pilih/tempel.
            LiquidBar(bar, haze, selected = if (selected.isEmpty() && clip == null) 1 else -1)
        }
    }

    if (more && selected.isNotEmpty()) {
        val single = if (selected.size == 1) shown.find { it.path == selected[0] } else null
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions += "Pilih semua" to { state.selected.clear(); state.selected.addAll(shown.map { it.path }); Unit }
        if (single != null) {
            actions += "Ganti nama" to { dialog = Dialog.Rename(single.path) }
            actions += "Properti & checksum" to { dialog = Dialog.Properties(single) }
            if (single.dir) {
                actions += "Buka di tab baru" to { state.newTab(single.path) }
                actions += "Tandai" to { bookmark(single.path); state.selected.clear() }
                actions += "Terminal di sini" to { openTerminalAt(single.path) }
            } else {
                actions += "Buka dengan aplikasi lain" to {
                    Ops.scope.launch {
                        withContext(Dispatchers.IO) { runCatching { Engine.materialize(single.path) } }
                            .onSuccess { openExternal(context, it) }
                            .onFailure { Ops.say(it.message ?: "Gagal") }
                    }
                    Unit
                }
                actions += "Buka sebagai teks" to { Nav.go(Screen.Viewer(single.path, Kind.TEXT)) }
                actions += "Buka sebagai hex" to { Nav.go(Screen.Viewer(single.path, Kind.HEX)) }
                if (single.ext in ARCHIVE_EXT || single.ext == "apk") {
                    actions += "Ekstrak di sini" to { extract(single.path, parentOf(single.path)); state.selected.clear() }
                }
            }
        } else {
            actions += "Ganti nama massal" to { dialog = Dialog.BatchRename(shown.filter { it.path in selected }) }
        }
        if (shown.none { it.dir && it.path in selected })
            actions += "Konversi file…" to { converting = selected.map { java.io.File(it) }; state.selected.clear() }
        actions += "Kompres ke ZIP" to { dialog = Dialog.Compress(selected) }
        actions += "Salin path" to { copyText(context, selected.joinToString("\n")) }
        ActionGrid("${selected.size} item", actions) { more = false }
    }
}

/** Ikon untuk tiap aksi di menu "Lainnya". */
private val ACTION_ICONS = mapOf(
    "Pilih semua" to "check", "Ganti nama" to "edit", "Ganti nama massal" to "edit",
    "Properti & checksum" to "info", "Buka di tab baru" to "add", "Tandai" to "bookmark",
    "Terminal di sini" to "terminal", "Buka dengan aplikasi lain" to "open", "Buka sebagai teks" to "file",
    "Buka sebagai hex" to "hex", "Ekstrak di sini" to "extract", "Konversi file…" to "reload",
    "Kompres ke ZIP" to "archive", "Salin path" to "copy",
)

/** Menu aksi dua kolom, tiap kotak dibatasi garis. */
@Composable
private fun ActionGrid(title: String, actions: List<Pair<String, () -> Unit>>, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title, maxLines = 2) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                HorizontalDivider()
                actions.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        row.forEachIndexed { i, (label, go) ->
                            if (i == 1) VerticalDivider()
                            Column(Modifier.weight(1f).fillMaxHeight().clickable { onDismiss(); go() }
                                .padding(6.dp, 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(ic(ACTION_ICONS[label] ?: "file"), null, Modifier.size(24.dp),
                                    tint = MaterialTheme.colorScheme.primary)
                                Text(label, Modifier.padding(top = 6.dp), fontSize = 12.sp, lineHeight = 15.sp,
                                    textAlign = TextAlign.Center)
                            }
                        }
                        if (row.size == 1) {
                            VerticalDivider()
                            Spacer(Modifier.weight(1f))
                        }
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Tutup") } })
}

fun openTerminalAt(path: String) {
    TerminalRequest.cwd = path
    Nav.go(Screen.Terminal)
}

@Composable
private fun DrawerContent(close: () -> Unit) {
    val context = LocalContext.current
    val state = BrowserState
    val changes by Ops.changes.collectAsState()
    val volumes = remember(changes) {
        storageVolumes(context).map { v ->
            val free = runCatching { StatFs(v.path) }.getOrNull()
            val space = free?.let { " · sisa ${fmtSize(context, it.availableBytes)} / ${fmtSize(context, it.totalBytes)}" }
            v.name + (space ?: "") to v.path
        }
    }
    val marks = remember(changes) { Prefs(context).bookmarks.sorted() }

    @Composable
    fun entry(label: String, icon: String = "folder", go: () -> Unit) {
        NavigationDrawerItem(icon = { Icon(ic(icon), null) },label = { Text(label) }, selected = false, onClick = { close(); go() })
        Separator()
    }

    @Composable
    fun heading(text: String) = Text(text, Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp),
        style = MaterialTheme.typography.labelLarge)

    LazyColumn(Modifier.fillMaxHeight()) {
        item {
            entry("Beranda", "home") { Nav.home() }
            entry("Pengaturan", "gear") { Nav.go(Screen.Options) }
            entry("Tentang", "info") { Nav.go(Screen.About) }
            heading("Penyimpanan")
            volumes.forEach { (label, dir) -> entry(label) { state.open(dir) } }
            listOf("Download" to "Unduhan", "DCIM" to "Kamera", "Pictures" to "Gambar", "Documents" to "Dokumen",
                "Music" to "Musik", "Movies" to "Film").forEach { (dir, label) ->
                entry(label) { state.open("${state.home}/$dir") }
            }
            heading("Kategori")
            CATEGORIES.forEach { c -> entry(c.title, "file") { state.reset(); state.category = c } }
            heading("Folder terbatas")
            entry("Android/data") { state.open("${state.home}/Android/data") }
            entry("Android/obb") { state.open("${state.home}/Android/obb") }
            entry("Root ( / )") { state.open("/") }
            if (marks.isNotEmpty()) heading("Penanda (tekan lama untuk hapus)")
            marks.forEach { m ->
                Text(File(m).name.ifEmpty { "/" }, Modifier.fillMaxWidth().combinedClickable(
                    onClick = { close(); state.open(m) },
                    onLongClick = {
                        val p = Prefs(context)
                        p.bookmarks = p.bookmarks - m
                        Ops.refresh()
                    }).padding(28.dp, 14.dp))
                Separator()
            }
            heading("Alat")
            entry("Tempat sampah", "delete") { Nav.go(Screen.Trash) }
            entry("Analisis penyimpanan", "sort") { Nav.go(Screen.Analyzer) }
            entry("Aplikasi", "file") { Nav.go(Screen.Apps) }
            entry("Server FTP", "share") { Nav.go(Screen.Ftp) }
            entry("Terminal", "terminal") { openTerminalAt(state.path) }
            entry("Akses ADB / root", "terminal") { Nav.go(Screen.Adb) }
            entry("Remount partisi (RO/RW)", "edit") { dialog = Dialog.Remount(remountTarget(state.path)) }
            entry("Edit build.prop", "edit") { Nav.go(Screen.Viewer("/system/build.prop", Kind.TEXT)) }
        }
    }
}

private fun batchName(item: Item, find: String, replace: String, pattern: String, n: Int): String {
    val dot = if (item.dir) -1 else item.name.lastIndexOf('.')
    val name = if (dot > 0) item.name.substring(0, dot) else item.name
    val ext = if (dot > 0) item.name.substring(dot) else ""
    val base = if (find.isEmpty()) name else name.replace(find, replace)
    return pattern.replace("{nama}", base).replace("{n}", n.toString()) + ext
}

@Composable
private fun BrowserDialogs() {
    val context = LocalContext.current
    val state = BrowserState
    val close = { dialog = null }
    when (val d = dialog) {
        null -> Unit
        is Dialog.NewName -> Ask(if (d.folder) "Folder baru" else "File baru", onDismiss = close) {
            val target = "${state.path.trimEnd('/')}/$it"
            state.query = ""
            state.searching = false
            quick(if (d.folder) "mkdir" else "touch", listOf(target), target)
        }
        is Dialog.Rename -> Ask("Ganti nama", File(d.path).name, onDismiss = close) {
            val target = "${parentOf(d.path).trimEnd('/')}/$it"
            quick("rename", listOf(d.path, target), target)
            state.selected.clear()
        }
        is Dialog.BatchRename -> {
            var find by remember { mutableStateOf("") }
            var replace by remember { mutableStateOf("") }
            var pattern by remember { mutableStateOf("{nama}") }
            val names = d.items.mapIndexed { i, f -> batchName(f, find, replace, pattern, i + 1) }
            val targets = d.items.zip(names).map { (f, n) -> "${parentOf(f.path).trimEnd('/')}/$n" }
            val ok = names.all { it.isNotBlank() && '/' !in it && it != "." && it != ".." } &&
                targets.toSet().size == targets.size
            AlertDialog(onDismissRequest = close, title = { Text("Ganti nama ${d.items.size} item") },
                text = {
                    Column {
                        OutlinedTextField(find, { find = it }, label = { Text("Cari") }, singleLine = true)
                        OutlinedTextField(replace, { replace = it }, label = { Text("Ganti dengan") }, singleLine = true)
                        OutlinedTextField(pattern, { pattern = it }, label = { Text("Pola: {nama} {n}") }, singleLine = true)
                        Text(names.take(3).joinToString("\n") + if (ok) "" else "\n(nama bentrok / tidak valid)")
                    }
                },
                confirmButton = {
                    TextButton({
                        close()
                        state.selected.clear()
                        Ops.run("Mengganti nama", { report ->
                            d.items.zip(targets).forEachIndexed { i, (f, to) ->
                                if (Ops.cancelled) return@forEachIndexed
                                if (f.path != to) Engine.call("rename", listOf(f.path, to))
                                report(Progress(i + 1L, d.items.size.toLong(), f.name))
                            }
                        })
                    }, enabled = ok) { Text("Ganti") }
                },
                dismissButton = { TextButton(close) { Text("Batal") } })
        }
        is Dialog.Delete -> {
            val canTrash = d.paths.all { Engine.volumeRoot(it) != null && "/.NsTrash/" !in it }
            var toTrash by remember { mutableStateOf(Opts.trash) }
            AlertDialog(onDismissRequest = close, title = { Text("Hapus ${d.paths.size} item?") },
                text = {
                    Column {
                        Text(d.paths.take(5).joinToString("\n") { File(it).name })
                        if (canTrash) Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(toTrash, { toTrash = it })
                            Text("Pindahkan ke tempat sampah")
                        }
                        if (!canTrash || !toTrash) Text("Dihapus permanen.", color = MaterialTheme.colorScheme.error)
                    }
                },
                confirmButton = { TextButton({ close(); delete(d.paths, canTrash && toTrash) }) { Text("Hapus") } },
                dismissButton = { TextButton(close) { Text("Batal") } })
        }
        is Dialog.Conflict -> Menu("Sudah ada: " + d.names.split('\u001e').let {
            it.take(3).joinToString() + if (it.size > 3) " (+${it.size - 3})" else ""
        }, listOf(
            "Timpa" to { paste(d.dest, d.clip, "1") },
            "Lewati yang sudah ada" to { paste(d.dest, d.clip, "2") },
            "Simpan keduanya" to { paste(d.dest, d.clip, "3") },
        ), close)
        is Dialog.Compress -> {
            var name by remember { mutableStateOf(File(d.paths.first()).nameWithoutExtension + ".zip") }
            var password by remember { mutableStateOf("") }
            val dest = if (state.category == null) state.path else parentOf(d.paths.first())
            AlertDialog(onDismissRequest = close, title = { Text("Kompres ZIP") },
                text = {
                    Column {
                        OutlinedTextField(name, { name = it }, label = { Text("Nama") }, singleLine = true)
                        OutlinedTextField(password, { password = it }, label = { Text("Password AES (opsional)") },
                            singleLine = true)
                    }
                },
                confirmButton = {
                    TextButton({
                        close()
                        Ops.command("Mengompres", "zip", listOf("${dest.trimEnd('/')}/$name", password) + d.paths) {
                            state.selected.clear()
                        }
                    }, enabled = name.isNotBlank() && '/' !in name) { Text("Buat") }
                },
                dismissButton = { TextButton(close) { Text("Batal") } })
        }
        is Dialog.Password -> Ask("Password arsip", secret = true, valid = { it.isNotEmpty() }, onDismiss = close) {
            extract(d.archive, d.dest, it)
        }
        is Dialog.Properties -> {
            val f = d.item
            val stat by produceState<List<String>?>(null, f.path) {
                value = withContext(Dispatchers.IO) {
                    runCatching { Engine.call("stat", listOf(f.path)).split('\u001f') }.getOrNull()
                }
            }
            val details = stat?.let { s ->
                "Lokasi: ${parentOf(f.path)}\n" +
                    "Ukuran: ${fmtSize(context, s[2].toLong())} (${s[2]} byte)\n" +
                    (if (f.dir) "Isi: ${s[0]} file, ${(s[1].toLong() - 1).coerceAtLeast(0)} folder\n" else "") +
                    "Diubah: ${fmtTime(f.time)}\nIzin: ${s[3]}\nUID/GID: ${s[4]}/${s[5]}" +
                    (if (f.link) "\nSymlink" else "")
            } ?: "Menghitung…"
            Info(f.name, details, close) {
                if (!f.dir) TextButton({
                    close()
                    Ops.command("Menghitung checksum", "hash", listOf(f.path)) {
                        val h = it.split('\u001f')
                        dialog = Dialog.Result("Checksum ${f.name}", "MD5\n${h[0]}\n\nSHA-1\n${h[1]}\n\nSHA-256\n${h[2]}")
                    }
                }) { Text("Hitung MD5 / SHA") }
                if (!f.path.startsWith("/storage/")) TextButton({ dialog = Dialog.Chmod(f) }) { Text("Ubah izin (chmod)") }
            }
        }
        is Dialog.Result -> Info(d.title, d.text, close)
        is Dialog.Chmod -> Ask("Izin oktal, mis. 644", d.item.mode.toString(8),
            valid = { it.matches(Regex("[0-7]{3,4}")) }, onDismiss = close) {
            quick("chmod", listOf(it, d.item.path))
        }
        is Dialog.Apk -> ApkDialog(d.path, close) { extract(d.path, parentOf(d.path)) }
        is Dialog.Remount -> RemountDialog(d.path, close)
        Dialog.Sort -> Menu("Urutkan", listOf("Nama", "Ukuran", "Tanggal", "Jenis").mapIndexed { i, label ->
            val mark = if (Opts.sortBy == i) (if (Opts.sortDesc) " (turun)" else " (naik)") else ""
            (label + mark) to {
                Opts.sortDesc = if (Opts.sortBy == i) !Opts.sortDesc else false
                Opts.sortBy = i
                Opts.save()
            }
        }, close)
    }
}

/** Partisi folder yang sedang dibuka; di luar partisi sistem berarti /system. */
private fun remountTarget(path: String) = if (path == "/" || Engine.isSystem(path)) path else "/system"

@Composable
private fun RemountDialog(path: String, close: () -> Unit) {
    var info by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    fun ask(cmd: String, vararg args: String) {
        busy = true
        Ops.scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { Engine.asRoot(cmd, *args).split('\u001f') } }
            result.onSuccess { info = it; error = null }.onFailure { error = it.message ?: "Gagal" }
            busy = false
        }
    }
    LaunchedEffect(path) { ask("mountinfo", path) }
    val readOnly = info?.getOrNull(2) == "1"
    AlertDialog(onDismissRequest = close, title = { Text("Remount partisi") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                info?.let { (point, type) ->
                    val status = if (readOnly) "RO (hanya baca)" else "RW (bisa ditulis)"
                    Text("Partisi: $point\nFilesystem: $type\nStatus: $status")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            if (info != null) TextButton({ ask("remount", path, if (readOnly) "rw" else "ro") }, enabled = !busy) {
                Text(if (readOnly) "Jadikan RW" else "Jadikan RO")
            }
        },
        dismissButton = { TextButton(close) { Text("Tutup") } })
}

@Composable
private fun ApkDialog(path: String, close: () -> Unit, explore: () -> Unit) {
    val context = LocalContext.current
    val loaded by produceState<Pair<File?, String>>(null to "Membaca APK…", path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val file = Engine.materialize(path)
                val pm = context.packageManager
                val info = pm.getPackageArchiveInfo(file.path, 0)
                val app = info?.applicationInfo
                val text = if (info == null || app == null) "APK tidak bisa dibaca" else {
                    app.sourceDir = file.path
                    app.publicSourceDir = file.path
                    "${app.loadLabel(pm)}\n${info.packageName}\nVersi ${info.versionName} (${PackageInfoCompat.getLongVersionCode(info)})\n" +
                        "minSdk ${app.minSdkVersion}, targetSdk ${app.targetSdkVersion}\n${fmtSize(context, file.length())}"
                }
                file as File? to text
            }.getOrElse { null to (it.message ?: "Gagal") }
        }
    }
    Info(File(path).name, loaded.second, close) {
        val file = loaded.first
        if (file != null) {
            TextButton({ close(); openExternal(context, file) }) { Text("Pasang") }
            TextButton({ close(); explore() }) { Text("Ekstrak isinya") }
            TextButton({ close(); Nav.go(Screen.Viewer(path, Kind.ARCHIVE)) }) { Text("Lihat isinya") }
        }
    }
}
