package id.web.azx.nsfile.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import id.web.azx.nsfile.term.Desktop
import id.web.azx.nsfile.term.X11
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Layar desktop. Ketuk = klik kiri, tahan = klik kanan, geser satu jari = seret,
 * geser dua jari = gulir.
 */
class XView(context: Context, private val desk: Desktop.Display) : View(context) {
    var ctrl = false
    var alt = false
    var onModifiersUsed: () -> Unit = {}

    private val screen = desk.screen
    private val bitmap = Bitmap.createBitmap(screen.width, screen.height, Bitmap.Config.ARGB_8888)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val area = RectF()
    private var reader: Thread? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        // Bukan drawColor: di dalam AndroidView itu bisa menimpa bilah tombol di luar batas View.
        setBackgroundColor(Color.BLACK)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        reader = Thread {
            var now = IntArray(screen.width * screen.height)
            var old = IntArray(now.size)
            while (!Thread.currentThread().isInterrupted) {
                if (windowVisibility == VISIBLE) {
                    screen.read(now)
                    // Gambar ulang hanya bila ada yang berubah, supaya hemat baterai.
                    if (!now.contentEquals(old)) {
                        synchronized(bitmap) {
                            bitmap.setPixels(now, 0, screen.width, 0, 0, screen.width, screen.height)
                        }
                        now = old.also { old = now }
                        postInvalidate()
                    }
                }
                try { Thread.sleep(40) } catch (e: InterruptedException) { break }
            }
        }.also { it.start() }
    }

    override fun onDetachedFromWindow() {
        reader?.interrupt()
        reader = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val scale = minOf(width.toFloat() / screen.width, height.toFloat() / screen.height)
        val w = screen.width * scale
        val h = screen.height * scale
        area.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
        synchronized(bitmap) { canvas.drawBitmap(bitmap, null, area, paint) }
    }

    private fun toX(x: Float, y: Float): Pair<Int, Int> =
        ((x - area.left) * screen.width / area.width()).toInt().coerceIn(0, screen.width - 1) to
            ((y - area.top) * screen.height / area.height()).toInt().coerceIn(0, screen.height - 1)

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var scrollY = 0f
    private var dragging = false
    private var consumed = false

    private fun move(x: Float, y: Float) {
        val (px, py) = toX(x, y)
        Desktop.input { move(px, py) }
    }

    private val longPress = Runnable {
        consumed = true
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        move(downX, downY)
        Desktop.input { click(3) }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                dragging = false
                consumed = false
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(longPress)
                if (dragging) Desktop.input { button(1, false) }
                dragging = false
                consumed = true
                scrollY = (e.getY(0) + e.getY(1)) / 2
            }
            MotionEvent.ACTION_MOVE -> if (e.pointerCount >= 2) {
                val y = (e.getY(0) + e.getY(1)) / 2
                val step = 24 * resources.displayMetrics.density
                if (abs(y - scrollY) >= step) {
                    // Jari ke atas = gulir ke bawah (tombol 5), seperti di Android.
                    val button = if (y < scrollY) 5 else 4
                    scrollY = y
                    move(e.getX(0), e.getY(0))
                    Desktop.input { click(button) }
                }
            } else if (dragging) {
                move(e.x, e.y)
            } else if (!consumed && hypot(e.x - downX, e.y - downY) > slop) {
                removeCallbacks(longPress)
                dragging = true
                move(downX, downY)
                Desktop.input { button(1, true) }
                move(e.x, e.y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (dragging) Desktop.input { button(1, false) }
                else if (!consumed && e.actionMasked == MotionEvent.ACTION_UP) {
                    move(downX, downY)
                    Desktop.input { click(1) }
                }
                dragging = false
            }
        }
        return true
    }

    fun showKeyboard() {
        requestFocus()
        context.getSystemService(InputMethodManager::class.java)!!.showSoftInput(this, 0)
    }

    private fun used() {
        ctrl = false
        alt = false
        onModifiersUsed()
    }

    fun key(sym: Int) {
        val c = ctrl
        val a = alt
        Desktop.input { key(sym, c, a) }
        used()
    }

    private fun type(text: String) {
        val c = ctrl
        val a = alt
        Desktop.input { type(text, c, a) }
        used()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val sym = when (keyCode) {
            KeyEvent.KEYCODE_DEL -> X11.BACKSPACE
            KeyEvent.KEYCODE_FORWARD_DEL -> X11.DELETE
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> X11.RETURN
            KeyEvent.KEYCODE_TAB -> X11.TAB
            KeyEvent.KEYCODE_ESCAPE -> X11.ESCAPE
            KeyEvent.KEYCODE_DPAD_LEFT -> X11.LEFT
            KeyEvent.KEYCODE_DPAD_UP -> X11.UP
            KeyEvent.KEYCODE_DPAD_RIGHT -> X11.RIGHT
            KeyEvent.KEYCODE_DPAD_DOWN -> X11.DOWN
            KeyEvent.KEYCODE_MOVE_HOME -> X11.HOME
            KeyEvent.KEYCODE_MOVE_END -> X11.END
            KeyEvent.KEYCODE_PAGE_UP -> X11.PAGE_UP
            KeyEvent.KEYCODE_PAGE_DOWN -> X11.PAGE_DOWN
            else -> {
                // Keyboard fisik: ambil hurufnya, Ctrl/Alt diteruskan terpisah.
                if (event.isCtrlPressed) ctrl = true
                if (event.isAltPressed) alt = true
                val c = event.getUnicodeChar(event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK).inv())
                if (c <= 0) return super.onKeyDown(keyCode, event)
                type(String(Character.toChars(c)))
                return true
            }
        }
        key(sym)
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
                if (editable.isNullOrEmpty()) repeat(beforeLength) { key(X11.BACKSPACE) }
                else super.deleteSurroundingText(beforeLength, afterLength)
                return true
            }
        }
    }
}
