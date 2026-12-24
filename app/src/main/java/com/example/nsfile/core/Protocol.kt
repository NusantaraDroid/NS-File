package com.example.nsfile.core

import java.io.ByteArrayOutputStream

/** Logika murni (tanpa Android) supaya bisa diuji di JVM biasa. */
class NsException(message: String) : Exception(message)

data class Item(val dir: Boolean, val size: Long, val time: Long, val mode: Int, val link: Boolean, val path: String) {
    val name: String get() = path.substringAfterLast('/')
    val ext: String get() = if (dir) "" else name.substringAfterLast('.', "").lowercase()
}

fun parseItems(s: String): List<Item> = s.split('\u001e').mapNotNull {
    val f = it.split('\u001f', limit = 6)
    if (f.size < 6) null
    else Item(f[0] == "1", f[1].toLongOrNull() ?: 0, f[2].toLongOrNull() ?: 0, f[3].toIntOrNull() ?: 0, f[4] == "1", f[5])
}

data class Progress(val done: Long, val total: Long, val name: String)

fun parseProgress(s: String): Progress {
    val f = s.split('\u001f', limit = 3)
    return Progress(f.getOrNull(0)?.toLongOrNull() ?: 0, f.getOrNull(1)?.toLongOrNull() ?: 0, f.getOrElse(2) { "" })
}

/** Kutip untuk /system/bin/sh. */
fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

/** Protokol ke helper `nsd` (lihat rust/src/bin/nsd.rs). */
object Helper {
    fun encodeArgs(args: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("${args.size}\n".toByteArray())
        for (a in args) {
            val b = a.toByteArray(Charsets.UTF_8)
            out.write("${b.size}\n".toByteArray())
            out.write(b)
        }
        return out.toByteArray()
    }

    class Reader(private val onProgress: (Progress) -> Unit) {
        private val line = ByteArrayOutputStream()
        private val noise = StringBuilder()
        private val result = ByteArrayOutputStream()
        private var inResult = false

        /** Mengembalikan hasil begitu lengkap, selain itu null. */
        fun feed(buf: ByteArray, n: Int): String? {
            var i = 0
            while (i < n) {
                if (inResult) {
                    var j = i
                    while (j < n && buf[j] != 3.toByte()) j++
                    result.write(buf, i, j - i)
                    return if (j < n) result.toString("UTF-8") else null
                }
                when (buf[i].toInt()) {
                    2 -> inResult = true
                    3 -> throw failure()
                    10 -> {
                        val s = line.toString("UTF-8")
                        if (s.startsWith("\u0001")) onProgress(parseProgress(s.drop(1))) else noise.appendLine(s)
                        line.reset()
                    }
                    else -> line.write(buf[i].toInt())
                }
                i++
            }
            return null
        }

        fun failure() = NsException(
            "Helper gagal: " + (noise.toString() + line.toString("UTF-8")).trim().ifEmpty { "koneksi terputus" }.take(300))
    }
}

/** Protokol "shell,v2" adbd: [id 1 byte][panjang 4 byte LE][isi]. */
object ShellV2 {
    const val STDIN = 0
    const val STDOUT = 1
    const val STDERR = 2
    const val EXIT = 3
    const val WINDOW = 5

    fun packet(id: Int, data: ByteArray): ByteArray {
        val p = ByteArray(5 + data.size)
        p[0] = id.toByte()
        for (i in 0..3) p[1 + i] = (data.size shr (8 * i)).toByte()
        data.copyInto(p, 5)
        return p
    }

    class Decoder(private val onPacket: (Int, ByteArray) -> Unit) {
        private var pending = ByteArray(0)

        fun feed(buf: ByteArray, n: Int) {
            pending += buf.copyOf(n)
            var at = 0
            while (pending.size - at >= 5) {
                var len = 0
                for (i in 0..3) len = len or ((pending[at + 1 + i].toInt() and 0xff) shl (8 * i))
                if (len < 0 || len > 1 shl 22) throw NsException("Paket shell rusak")
                if (pending.size - at - 5 < len) break
                onPacket(pending[at].toInt(), pending.copyOfRange(at + 5, at + 5 + len))
                at += 5 + len
            }
            if (at > 0) pending = pending.copyOfRange(at, pending.size)
        }
    }
}
