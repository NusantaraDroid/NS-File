package id.web.azx.nsfile.core

import android.os.Build
import android.provider.MediaStore
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * Membaca indeks file bawaan Android (MediaStore). Jauh lebih cepat daripada menelusuri
 * folder satu per satu. Dengan akses semua file, semua jenis file ikut terbaca.
 */
object MediaIndex {
    /** Indeks hanya berisi penyimpanan biasa; folder terbatas dan sistem tetap lewat Engine. */
    fun covers(path: String): Boolean =
        Engine.volumeRoot(path) != null && !Engine.needsPrivilege(path) && "/Android/data" !in path &&
            "/Android/obb" !in path && "/.NsTrash" !in path

    /**
     * Pakai indeks, dan kembali ke cara lama kalau indeks gagal dibaca. Di Android 8–10 indeks sering
     * tertinggal dari isi disk, jadi langsung pindai folder.
     */
    fun <T> orElse(fast: () -> T, slow: () -> T): T {
        if (Build.VERSION.SDK_INT < 30) return slow()
        return try {
            fast()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            slow()
        }
    }

    private fun like(text: String) = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    /** Panggil [row] untuk tiap entri di bawah [root] sampai ia mengembalikan false. */
    private fun scan(
        root: String,
        query: String = "",
        exts: Set<String> = emptySet(),
        newest: Boolean = false,
        row: (path: String, size: Long, time: Long, mime: String?) -> Boolean,
    ) {
        val data = MediaStore.MediaColumns.DATA
        val match = "$data LIKE ? ESCAPE '\\'"
        val where = StringBuilder(match)
        val args = mutableListOf(like(root.trimEnd('/')) + "/%")
        // LIKE hanya mengabaikan besar-kecil huruf untuk ASCII; sisanya disaring di Kotlin.
        if (query.isNotEmpty() && query.all { it.code < 128 }) {
            where.append(" AND ").append(match)
            args += "%" + like(query) + "%"
        }
        if (exts.isNotEmpty()) {
            where.append(exts.joinToString(" OR ", " AND (", ")") { match })
            exts.forEach { args += "%." + like(it) }
        }
        val columns = arrayOf(data, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.MIME_TYPE)
        val order = if (newest) "${MediaStore.MediaColumns.DATE_MODIFIED} DESC" else null
        val cursor = Engine.app.contentResolver.query(MediaStore.Files.getContentUri("external"), columns,
            where.toString(), args.toTypedArray(), order) ?: throw NsException("Indeks tidak tersedia")
        cursor.use {
            while (it.moveToNext()) {
                val path = it.getString(0) ?: continue
                if ("/.NsTrash" in path) continue
                if (!row(path, it.getLong(1), it.getLong(2) * 1000, it.getString(3))) break
            }
        }
    }

    private fun extension(path: String) = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()

    /** Hanya entri tanpa MIME yang mungkin folder, jadi pengecekan disk sangat sedikit. */
    private fun isFolder(path: String, mime: String?) = mime == null && File(path).isDirectory

    fun search(root: String, query: String, exts: Set<String>?, limit: Int, check: () -> Unit): List<Item> {
        val out = ArrayList<Item>()
        scan(root, query, exts.orEmpty(), newest = true) { path, size, time, mime ->
            check()
            if (path.substringAfterLast('/').contains(query, ignoreCase = true)) {
                val dir = isFolder(path, mime)
                if (exts == null || !dir) out.add(Item(dir, if (dir) 0 else size, time, 0, false, path))
            }
            out.size < limit
        }
        return out
    }

    fun recent(root: String, check: () -> Unit): List<Item> {
        val out = ArrayList<Item>()
        scan(root, newest = true) { path, size, time, mime ->
            check()
            val hidden = path.removePrefix(root).split('/').any { it.startsWith(".") }
            if (!hidden && !isFolder(path, mime)) out.add(Item(false, size, time, 0, false, path))
            out.size < 200
        }
        return out
    }

    /** Jumlah byte per kelompok ekstensi; elemen terakhir = file lainnya. */
    fun usage(root: String, types: List<Set<String>>, check: () -> Unit): LongArray {
        val sum = LongArray(types.size + 1)
        val folders = HashSet<String>()
        val unknown = ArrayList<Pair<String, Long>>()
        scan(root) { path, size, _, mime ->
            check()
            folders.add(path.substringBeforeLast('/'))
            val ext = extension(path)
            if (mime == null && ext.isEmpty()) unknown.add(path to size)
            else {
                val i = types.indexOfFirst { ext in it && ext != "ts" }
                sum[if (i < 0) types.size else i] += size
            }
            true
        }
        // Entri yang punya isi adalah folder, bukan file.
        unknown.forEach { (path, size) -> if (path !in folders) sum[types.size] += size }
        return sum
    }
}
