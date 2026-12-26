package id.web.azx.nsfile.core

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.Settings
import android.util.Size
import java.io.File

/** Perbedaan antarversi Android (8 sampai terbaru) dikumpulkan di sini. */

data class Volume(val name: String, val path: String, val primary: Boolean)

/** Android 11+: "akses semua file". Android 8–10: izin penyimpanan biasa. */
fun hasFileAccess(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

/** Buka halaman pengaturan izin. Sebagian HP (mis. Android Go) tidak punya semua halaman, jadi ada cadangan. */
fun openFileAccessSettings(context: Context) {
    val app = Uri.parse("package:${context.packageName}")
    val pages = buildList {
        if (Build.VERSION.SDK_INT >= 30) {
            add(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, app))
            add(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
        add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
    }
    if (pages.none { runCatching { context.startActivity(it) }.isSuccess }) Ops.say("Buka Pengaturan lalu izinkan akses file")
}

/** Penyimpanan yang sedang terpasang (internal, kartu SD, USB). */
fun storageVolumes(context: Context): List<Volume> {
    val manager = context.getSystemService(StorageManager::class.java)!!
    if (Build.VERSION.SDK_INT >= 30) {
        return manager.storageVolumes.mapNotNull { v ->
            v.directory?.let { Volume(v.getDescription(context), it.absolutePath, v.isPrimary) }
        }
    }
    // Android 8–10 belum punya StorageVolume.directory.
    val appDirs = context.getExternalFilesDirs(null).filterNotNull()
    return manager.storageVolumes.mapNotNull { v ->
        if (v.state != Environment.MEDIA_MOUNTED && v.state != Environment.MEDIA_MOUNTED_READ_ONLY) return@mapNotNull null
        val path = if (v.isPrimary) Environment.getExternalStorageDirectory().absolutePath
        else v.uuid?.let { "/storage/$it" }?.takeIf { File(it).isDirectory }
            ?: appDirs.firstOrNull { manager.getStorageVolume(it)?.uuid == v.uuid }?.path?.substringBefore("/Android/data/")
        path?.let { Volume(v.getDescription(context), it, v.isPrimary) }
    }
}

/** ImageDecoder baru ada di Android 9; di Android 8 pakai BitmapFactory lalu putar sesuai EXIF. */
fun decodeImage(file: File, maxSide: Int = Int.MAX_VALUE): Bitmap {
    if (Build.VERSION.SDK_INT >= 28) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val big = maxOf(w, h)
            if (big > maxSide) decoder.setTargetSize(maxOf(1, w * maxSide / big), maxOf(1, h * maxSide / big))
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
    val raw = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: throw NsException("Gambar tidak bisa dibuka")
    val orientation = runCatching {
        ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val m = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
    }
    return if (m.isIdentity) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
}

fun imageThumbnail(file: File): Bitmap =
    if (Build.VERSION.SDK_INT >= 29) ThumbnailUtils.createImageThumbnail(file, Size(192, 192), null)
    else decodeImage(file, 256)

fun videoThumbnail(file: File): Bitmap? {
    if (Build.VERSION.SDK_INT >= 29) return ThumbnailUtils.createVideoThumbnail(file, Size(192, 192), null)
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.path)
        val frame = retriever.frameAtTime ?: return null
        val scale = 256f / maxOf(frame.width, frame.height)
        if (scale >= 1f) return frame
        return Bitmap.createScaledBitmap(frame, maxOf(1, (frame.width * scale).toInt()),
            maxOf(1, (frame.height * scale).toInt()), true)
    } finally {
        retriever.release()
    }
}

/**
 * Android 11+ memperbarui indeks media sendiri. Di Android 8–10 harus diberi tahu, supaya hasil
 * salin/pindah/hapus ikut terlihat di galeri dan pemutar musik.
 */
fun syncMedia(cmd: String, args: List<String>) {
    if (Build.VERSION.SDK_INT >= 30) return
    val paths = when (cmd) {
        "copy", "move" -> {
            val sources = args.drop(2)
            sources.map { "${args[0].trimEnd('/')}/${it.substringAfterLast('/')}" } +
                if (cmd == "move") sources else emptyList()
        }
        "delete", "rename", "touch" -> args
        "trash" -> args.drop(1)
        "zip" -> args.take(1)
        "extract" -> listOfNotNull(args.getOrNull(1))
        else -> return
    }.filter { "/Android/data/" !in it && "/.NsTrash" !in it } // cache jembatan & sampah jangan masuk galeri
    val files = paths.asSequence().flatMap { path ->
        val f = File(path)
        if (f.isDirectory) f.walkTopDown().filter { it.isFile }.map { it.path } else sequenceOf(path)
    }.take(1000).toList()
    if (files.isNotEmpty()) MediaScannerConnection.scanFile(Engine.app, files.toTypedArray(), null, null)
}
