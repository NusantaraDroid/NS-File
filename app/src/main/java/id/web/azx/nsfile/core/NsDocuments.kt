package id.web.azx.nsfile.core

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import id.web.azx.nsfile.R
import java.io.File
import java.io.FileNotFoundException

/** Menampilkan NS-File di pemilih file bawaan Android (ACTION_OPEN_DOCUMENT). Hanya baca. */
class NsDocuments : DocumentsProvider() {
    private val rootColumns = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE,
        Root.COLUMN_SUMMARY, Root.COLUMN_ICON, Root.COLUMN_FLAGS, Root.COLUMN_MIME_TYPES)
    private val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)

    override fun onCreate() = true

    private fun volumes(): List<Pair<File, String>> {
        val c = context ?: return emptyList()
        if (!hasFileAccess(c)) return emptyList()
        return storageVolumes(c).map { File(it.path).canonicalFile to it.name }
    }

    /** Hanya file di dalam penyimpanan, di luar folder data aplikasi. */
    private fun file(id: String): File {
        val f = File(id).canonicalFile
        val inside = volumes().any { (root, _) -> f.path == root.path || f.path.startsWith(root.path + "/") }
        if (!inside || "/Android/data" in f.path || "/Android/obb" in f.path) throw FileNotFoundException(id)
        return f
    }

    private fun MatrixCursor.add(f: File) {
        val mime = if (f.isDirectory) Document.MIME_TYPE_DIR
        else MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase())
            ?: "application/octet-stream"
        newRow()
            .add(Document.COLUMN_DOCUMENT_ID, f.path)
            .add(Document.COLUMN_DISPLAY_NAME, f.name)
            .add(Document.COLUMN_MIME_TYPE, mime)
            .add(Document.COLUMN_SIZE, f.length())
            .add(Document.COLUMN_LAST_MODIFIED, f.lastModified())
            .add(Document.COLUMN_FLAGS, 0)
    }

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: rootColumns)
        volumes().forEach { (root, name) ->
            cursor.newRow()
                .add(Root.COLUMN_ROOT_ID, root.path)
                .add(Root.COLUMN_DOCUMENT_ID, root.path)
                .add(Root.COLUMN_TITLE, "NS-File")
                .add(Root.COLUMN_SUMMARY, name)
                .add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
                .add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY)
                .add(Root.COLUMN_MIME_TYPES, "*/*")
        }
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: columns).apply { add(file(documentId)) }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?,
        sortOrder: String?): Cursor {
        val cursor = MatrixCursor(projection ?: columns)
        file(parentDocumentId).listFiles()?.forEach { if (!it.name.startsWith(".")) cursor.add(it) }
        return cursor
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Hanya baca")
        return ParcelFileDescriptor.open(file(documentId), ParcelFileDescriptor.MODE_READ_ONLY)
    }
}
