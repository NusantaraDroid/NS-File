package id.web.azx.nsfile.term

import android.content.ClipboardManager
import android.content.Context
import android.graphics.*
import android.text.InputType
import android.view.*
import android.view.inputmethod.*

private val ANSI = intArrayOf(
    0xFF1C1C1E.toInt(), 0xFFE5566D.toInt(), 0xFF5FD38D.toInt(), 0xFFE5C453.toInt(),
    0xFF5C9DFF.toInt(), 0xFFC678DD.toInt(), 0xFF4FD6E0.toInt(), 0xFFD7DAE0.toInt(),
    0xFF6B7089.toInt(), 0xFFFF7A90.toInt(), 0xFF86F0AE.toInt(), 0xFFFFE083.toInt(),
    0xFF86B8FF.toInt(), 0xFFE29BF5.toInt(), 0xFF86F2FA.toInt(), 0xFFFFFFFF.toInt())
private const val FOREGROUND = 0xFFE8E8E8.toInt()
private const val BACKGROUND = 0xFF000000.toInt()

private fun argb(c: Int, default: Int): Int = when {
    c < 0 -> default
    c < 16 -> ANSI[c]
    c < 232 -> {
        val n = c - 16
        fun level(v: Int) = if (v == 0) 0 else 55 + v * 40
        Color.rgb(level(n / 36), level(n / 6 % 6), level(n % 6))
    }
    c < 256 -> (8 + (c - 232) * 10).let { Color.rgb(it, it, it) }
    else -> 0xFF000000.toInt() or (c and 0xFFFFFF)
}

/** Menggambar layar dari core Rust dan meneruskan ketikan ke shell. */
class TerminalView(context: Context) : View(context) {
    var session: TermSession? = null
        set(value) {
            if (field === value) return
            field = value
            fit()
            invalidate()
        }
    var ctrl = false
    var alt = false
    var onModifiersUsed: () -> Unit = {}

    private var fontSize = TermOptions.font * resources.displayMetrics.scaledDensity
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val fill = Paint()
    private var cellW = 1f
    private var cellH = 1f
    private var drag = 0f
    private var offset = 0

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        measureFont()
    }

    private fun measureFont() {
        paint.textSize = fontSize
        cellW = paint.measureText("M").coerceAtLeast(1f)
        cellH = paint.fontSpacing.coerceAtLeast(1f)
    }

    private fun fit() {
        if (width > 0 && height > 0) session?.resize((height / cellH).toInt(), (width / cellW).toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = fit()

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            showKeyboard()
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            drag -= dy
            val lines = (drag / cellH).toInt()
            if (lines != 0) {
                drag -= lines * cellH
                offset = session?.scroll((offset + lines).coerceAtLeast(0)) ?: 0
            }
            return true
        }
    })
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val density = resources.displayMetrics.scaledDensity
            fontSize = (fontSize * d.scaleFactor).coerceIn(8f * density, 28f * density)
            measureFont()
            fit()
            invalidate()
            return true
        }
    })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        pinch.onTouchEvent(event)
        if (!pinch.isInProgress) gestures.onTouchEvent(event)
        return true
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(BACKGROUND)
        val s = session?.snapshot() ?: return
        if (s.size < 8) return
        val rows = s[0]
        val cols = s[1]
        offset = s[7]
        val ascent = -paint.ascent()
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val i = 8 + (r * cols + c) * 3
                val flags = s[i] ushr 24
                if (flags and 16 != 0) continue
                val code = s[i] and 0x1FFFFF
                var fg = argb(if (flags and 1 != 0 && s[i + 1] in 0..7) s[i + 1] + 8 else s[i + 1], FOREGROUND)
                var bg = argb(s[i + 2], BACKGROUND)
                val cursor = s[4] == 1 && offset == 0 && r == s[2] && c == s[3]
                if (flags and 8 != 0 || cursor) fg = bg.also { bg = fg }
                val x = c * cellW
                val y = r * cellH
                if (bg != BACKGROUND) {
                    fill.color = bg
                    canvas.drawRect(x, y, x + cellW, y + cellH, fill)
                }
                if (code > 32) {
                    paint.color = fg
                    paint.isFakeBoldText = flags and 1 != 0
                    paint.textSkewX = if (flags and 2 != 0) -0.2f else 0f
                    paint.isUnderlineText = flags and 4 != 0
                    canvas.drawText(String(Character.toChars(code)), x, y + ascent, paint)
                }
            }
        }
    }

    /** Teks yang sedang terlihat, untuk disalin. */
    fun visibleText(): String {
        val s = session?.snapshot() ?: return ""
        val rows = s[0]
        val cols = s[1]
        return (0 until rows).joinToString("\n") { r ->
            buildString {
                for (c in 0 until cols) {
                    val v = s[8 + (r * cols + c) * 3]
                    if ((v ushr 24) and 16 == 0) appendCodePoint(v and 0x1FFFFF)
                }
            }.trimEnd()
        }.trimEnd()
    }

    fun paste() {
        val clip = context.getSystemService(ClipboardManager::class.java)!!.primaryClip ?: return
        if (clip.itemCount == 0) return
        val text = clip.getItemAt(0).coerceToText(context).toString().replace("\u001b", "").replace("\n", "\r")
        val bracketed = session?.snapshot()?.getOrNull(6) == 1
        session?.send(if (bracketed) "\u001b[200~$text\u001b[201~" else text)
    }

    fun showKeyboard() {
        requestFocus()
        context.getSystemService(InputMethodManager::class.java)!!.showSoftInput(this, 0)
    }

    fun type(text: String) {
        var out = text.replace('\n', '\r')
        if (ctrl && out.isNotEmpty()) {
            val first = out[0]
            val code = when {
                first.lowercaseChar() in 'a'..'z' -> first.lowercaseChar() - 'a' + 1
                first == ' ' -> 0
                first in '['..'_' -> first.code - 64
                else -> first.code
            }
            out = code.toChar() + out.drop(1)
        }
        if (alt) out = "\u001b$out"
        useModifiers()
        session?.send(out)
    }

    private fun useModifiers() {
        if (ctrl || alt) {
            ctrl = false
            alt = false
            onModifiersUsed()
        }
    }

    /** Tombol khusus: UP DOWN LEFT RIGHT HOME END PGUP PGDN ESC TAB. */
    fun key(name: String) {
        val app = session?.snapshot()?.getOrNull(5) == 1
        fun arrow(c: Char) = when {
            ctrl -> "\u001b[1;5$c"
            alt -> "\u001b[1;3$c"
            app -> "\u001bO$c"
            else -> "\u001b[$c"
        }
        val seq = when (name) {
            "UP" -> arrow('A')
            "DOWN" -> arrow('B')
            "RIGHT" -> arrow('C')
            "LEFT" -> arrow('D')
            "HOME" -> arrow('H')
            "END" -> arrow('F')
            "PGUP" -> "\u001b[5~"
            "PGDN" -> "\u001b[6~"
            "DEL" -> "\u001b[3~"
            "ESC" -> "\u001b"
            "TAB" -> "\t"
            else -> return
        }
        useModifiers()
        session?.send(seq)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val name = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> "UP"
            KeyEvent.KEYCODE_DPAD_DOWN -> "DOWN"
            KeyEvent.KEYCODE_DPAD_LEFT -> "LEFT"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "RIGHT"
            KeyEvent.KEYCODE_MOVE_HOME -> "HOME"
            KeyEvent.KEYCODE_MOVE_END -> "END"
            KeyEvent.KEYCODE_PAGE_UP -> "PGUP"
            KeyEvent.KEYCODE_PAGE_DOWN -> "PGDN"
            KeyEvent.KEYCODE_FORWARD_DEL -> "DEL"
            KeyEvent.KEYCODE_ESCAPE -> "ESC"
            KeyEvent.KEYCODE_TAB -> "TAB"
            else -> null
        }
        if (name != null) {
            key(name)
            return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> session?.send("\r")
            KeyEvent.KEYCODE_DEL -> session?.send("\u007f")
            else -> {
                if (event.isCtrlPressed) ctrl = true
                val ch = event.getUnicodeChar(event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK).inv())
                if (ch == 0) return super.onKeyDown(keyCode, event)
                type(String(Character.toChars(ch)))
            }
        }
        return true
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_ACTION_NONE
        return object : BaseInputConnection(this, true) {
            private fun flush() {
                val e = editable ?: return
                if (e.isNotEmpty()) {
                    type(e.toString())
                    e.clear()
                }
            }
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                super.commitText(text, newCursorPosition)
                flush()
                return true
            }
            override fun finishComposingText(): Boolean {
                super.finishComposingText()
                flush()
                return true
            }
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (editable.isNullOrEmpty()) repeat(beforeLength.coerceAtLeast(1)) { session?.send("\u007f") }
                else super.deleteSurroundingText(beforeLength, afterLength)
                return true
            }
        }
    }
}
