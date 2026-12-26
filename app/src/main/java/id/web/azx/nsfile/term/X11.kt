package id.web.azx.nsfile.term

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer
import java.nio.channels.FileChannel

/**
 * Klien X11 sekecil mungkin: hanya untuk mengirim tombol dan sentuhan lewat ekstensi XTEST.
 * Tidak thread-safe; panggil dari satu thread.
 */
class X11(input: InputStream, private val out: OutputStream) {
    private val din = DataInputStream(input.buffered())
    private val root: Int
    private val minKey: Int
    private val maxKey: Int
    private val xtest: Int
    private var perKey = 0
    private var keys = IntArray(0)
    private val spares: List<Int>
    private var nextSpare = 0

    private fun request(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    private fun send(b: ByteBuffer) { out.write(b.array()); out.flush() }
    private fun read(n: Int) = ByteBuffer.wrap(ByteArray(n).also { din.readFully(it) }).order(ByteOrder.LITTLE_ENDIAN)

    /** Lewati event sampai balasan datang. */
    private fun reply(): Pair<ByteBuffer, ByteBuffer> {
        while (true) {
            val head = read(32)
            when (head.get(0).toInt()) {
                1 -> return head to read(head.getInt(4) * 4)
                0 -> error("Galat X11 ${head.get(1)}")
            }
        }
    }

    init {
        send(request(12).put(0x6c).put(0).putShort(11).putShort(0))
        val head = read(8)
        val body = read((head.getShort(6).toInt() and 0xffff) * 4)
        check(head.get(0).toInt() == 1) { "Server X menolak koneksi" }
        val vendor = body.getShort(16).toInt() and 0xffff
        val formats = body.get(21).toInt() and 0xff
        root = body.getInt(32 + (vendor + 3) / 4 * 4 + formats * 8)
        minKey = body.get(26).toInt() and 0xff
        maxKey = body.get(27).toInt() and 0xff

        val name = "XTEST".toByteArray()
        send(request(16).put(98).put(0).putShort(4).putShort(name.size.toShort()).putShort(0).put(name))
        val ext = reply().first
        check(ext.get(8).toInt() == 1) { "XTEST tidak tersedia" }
        xtest = ext.get(9).toInt() and 0xff

        val count = maxKey - minKey + 1
        send(request(8).put(101).put(0).putShort(2).put(minKey.toByte()).put(count.toByte()))
        val (h, data) = reply()
        perKey = h.get(1).toInt() and 0xff
        keys = IntArray(count * perKey) { data.getInt(it * 4) }
        // Kode tombol kosong dipakai untuk huruf yang tidak ada di peta (emoji, aksara lain).
        spares = (maxKey downTo minKey).filter { k -> (0 until perKey).all { keys[(k - minKey) * perKey + it] == 0 } }.take(8)
    }

    private fun fake(type: Int, detail: Int, x: Int = 0, y: Int = 0) {
        val b = request(36).put(xtest.toByte()).put(2).putShort(9).put(type.toByte()).put(detail.toByte())
        b.putShort(0).putInt(0).putInt(if (type == 6) root else 0)
        b.position(24)
        b.putShort(x.toShort()).putShort(y.toShort())
        send(b)
        drain()
    }

    /** Buang event yang tidak dipakai (MappingNotify) supaya tidak menumpuk. */
    private fun drain() {
        while (din.available() >= 32) read(32)
    }

    fun move(x: Int, y: Int) = fake(6, 0, x, y)
    fun button(n: Int, down: Boolean) = fake(if (down) 4 else 5, n)
    fun click(n: Int) { button(n, true); button(n, false) }

    private fun find(sym: Int): Pair<Int, Boolean> {
        for (column in 0..minOf(1, perKey - 1)) for (k in minKey..maxKey) {
            if (keys[(k - minKey) * perKey + column] == sym) return k to (column == 1)
        }
        check(spares.isNotEmpty()) { "Tidak ada kode tombol kosong" }
        val k = spares[nextSpare++ % spares.size]
        send(request(16).put(100).put(1).putShort(4).put(k.toByte()).put(2).putShort(0).putInt(sym).putInt(sym))
        for (i in 0 until perKey) keys[(k - minKey) * perKey + i] = if (i < 2) sym else 0
        // GetInputFocus: tunggu sampai server selesai mengganti peta.
        send(request(4).put(43).put(0).putShort(1))
        reply()
        return k to false
    }

    fun key(sym: Int, ctrl: Boolean = false, alt: Boolean = false) {
        val (code, shift) = find(sym)
        val mods = listOfNotNull(if (ctrl) CTRL else null, if (alt) ALT else null, if (shift) SHIFT else null)
            .map { find(it).first }
        mods.forEach { fake(2, it) }
        fake(2, code)
        fake(3, code)
        mods.reversed().forEach { fake(3, it) }
    }

    fun type(text: String, ctrl: Boolean = false, alt: Boolean = false) {
        var i = 0
        while (i < text.length) {
            val c = text.codePointAt(i)
            i += Character.charCount(c)
            val sym = when {
                c == '\n'.code -> RETURN
                c == '\t'.code -> TAB
                c in 0x20..0x7e || c in 0xa0..0xff -> c
                else -> 0x01000000 or c
            }
            key(sym, ctrl, alt)
        }
    }

    companion object {
        const val BACKSPACE = 0xff08
        const val TAB = 0xff09
        const val RETURN = 0xff0d
        const val ESCAPE = 0xff1b
        const val DELETE = 0xffff
        const val HOME = 0xff50
        const val LEFT = 0xff51
        const val UP = 0xff52
        const val RIGHT = 0xff53
        const val DOWN = 0xff54
        const val PAGE_UP = 0xff55
        const val PAGE_DOWN = 0xff56
        const val END = 0xff57
        const val SHIFT = 0xffe1
        const val CTRL = 0xffe3
        const val ALT = 0xffe9
    }
}

/** Layar Xvfb (`-fbdir`): berkas XWD yang dipetakan ke memori, piksel 32 bit BGRX. */
class Framebuffer(file: File) {
    val width: Int
    val height: Int
    private val pixels: IntBuffer

    init {
        val map = RandomAccessFile(file, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }
        // Header XWD: 25 angka 32 bit; versinya selalu 7, dipakai untuk menebak urutan byte.
        if (map.getInt(4) != 7) map.order(ByteOrder.LITTLE_ENDIAN)
        fun field(i: Int) = map.getInt(i * 4)
        check(field(1) == 7 && field(11) == 32) { "Format layar tidak dikenal" }
        width = field(4)
        height = field(5)
        check(field(12) == width * 4) { "Format layar tidak dikenal" }
        map.position(field(0) + field(19) * 12)
        pixels = map.slice().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
    }

    /** Salin layar ke [into] sebagai warna ARGB. */
    fun read(into: IntArray) {
        pixels.position(0)
        pixels.get(into, 0, width * height)
        for (i in into.indices) into[i] = into[i] or -0x1000000
    }
}
