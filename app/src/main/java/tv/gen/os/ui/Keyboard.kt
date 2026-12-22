package tv.gen.os.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import tv.gen.os.R
import tv.gen.os.core.Prefs
import tv.gen.os.core.Os
import tv.gen.os.core.Spring
import tv.gen.os.core.label
import tv.gen.os.core.mix
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.white
import tv.gen.os.system.PairServer

/** One key: bare glyph at rest, white disc in focus. */
@SuppressLint("ViewConstructor")
private class Key(ctx: Context, private val text: String, icon: Int = 0, press: () -> Unit) : View(ctx) {
    private val t = ctx.label("", 34, 500).paint
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyph = if (icon != 0) ctx.glyph(icon) else null
    private val focus = Spring(0f, 0.24f, 0.8f) {
        scaleX = 1f + 0.12f * it
        scaleY = 1f + 0.12f * it
        invalidate()
    }

    init {
        focusable(focus, press)
        contentDescription = text
        t.textAlign = Paint.Align.CENTER
    }

    override fun onDraw(c: Canvas) {
        val f = focus.value.coerceIn(0f, 1f)
        val h = height.toFloat()
        p.color = mix(white(0.07f), -1, f)
        c.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, p)
        val ink = mix(-1, 0xff0b0c0e.toInt(), f)
        if (glyph != null) {
            glyph.setTint(ink)
            glyph.drawIn(c, width / 2f - 18.u, h / 2 - 18.u, 36.u)
        } else {
            t.color = ink
            c.drawText(text, width / 2f, h / 2 - (t.ascent() + t.descent()) / 2, t)
        }
    }
}

/** On-screen keyboard for the remote. Physical keyboards type into it as well. */
@SuppressLint("ViewConstructor")
class Keyboard(ctx: Context, digitsOnly: Boolean = false, private val changed: (String) -> Unit) : FrameLayout(ctx) {
    var text = ""
        set(v) {
            field = v
            changed(v)
        }
    var max = 40
    private var shift = false

    init {
        clipChildren = false
        val rows = if (digitsOnly) listOf("123", "456", "789") else listOf("1234567890", "qwertyuıopğü", "asdfghjklşi", "zxcvbnmöç.-")
        val pitch = if (digitsOnly) 120 else 82
        val size = if (digitsOnly) 104 else 72
        rows.forEachIndexed { r, row ->
            row.forEachIndexed { i, ch ->
                val key = ch.toString()
                place(Key(ctx, key.uppercase(java.util.Locale("tr"))) { type(key) }, i * pitch, r * pitch, size, size)
            }
        }
        val y = rows.size * pitch
        if (digitsOnly) {
            place(Key(ctx, "0") { type("0") }, pitch, y, size, size)
            place(Key(ctx, ctx.getString(R.string.delete), R.drawable.ic_backspace) { erase() }, 2 * pitch, y, size, size)
        } else {
            place(Key(ctx, ctx.getString(R.string.shift), R.drawable.ic_arrow_fat_up) { shift = !shift }, 0, y, 154, size)
            place(Key(ctx, ctx.getString(R.string.space)) { type(" ") }, 164, y, 482, size)
            place(Key(ctx, ctx.getString(R.string.delete), R.drawable.ic_backspace) { erase() }, 656, y, 154, size)
        }
    }

    private fun type(s: String) {
        if (text.length >= max) return
        // Names start with a capital without touching Shift.
        val upper = shift || (autoCapital && (text.isEmpty() || text.last() == ' '))
        text += if (upper) s.uppercase(java.util.Locale("tr")) else s
        shift = false
    }

    var autoCapital = false

    private fun erase() {
        text = text.dropLast(1)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) {
            if (e.keyCode == KeyEvent.KEYCODE_DEL) {
                erase()
                return true
            }
            val ch = e.unicodeChar
            if (ch > 32 && e.keyCode != KeyEvent.KEYCODE_ENTER) {
                if (text.length < max) text += ch.toChar()
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }
}

/** Full-screen text field. A phone on the same network can type into it through a QR code. */
@SuppressLint("ViewConstructor")
class TextPage(stage: Stage, private val title: String, initial: String, private val done: (String) -> Unit) : Page(stage) {
    private val field = context.label("", 46, 600)
    private val keys = Keyboard(context) { field.text = it.ifEmpty { " " } }.apply { autoCapital = true }
    private var server: PairServer? = null

    init {
        setBackgroundColor(0xf20c0d10.toInt())
        place(context.label(title, 52, 700, white(0.9f)), 160, 110, 1600, 80)
        val line = View(context).apply { setBackgroundColor(white(0.25f)) }
        place(field, 164, 250, 960, 70)
        place(line, 160, 326, 964, 2)
        place(keys, 160, 380, 984, 420)
        keys.text = initial
        place(PillRow(context, context.getString(R.string.done), centered = true) { finish(keys.text) }, 160, 850, 420, 72)

        val qr = QrView(context)
        val s = PairServer(context.getString(R.string.phone_type_title), listOf(PairServer.Field("text", title, initial))) { form ->
            finish(form["text"].orEmpty())
        }
        val url = s.start()
        if (url != null) {
            server = s
            qr.show(url)
            place(qr, 1330, 380, 380, 380)
            place(context.label(context.getString(R.string.phone_type_hint), 26, 500, white(0.65f)).apply { gravity = android.view.Gravity.CENTER }, 1270, 790, 500, 110)
        }
    }

    private var finished = false

    private fun finish(text: String) {
        val t = text.trim()
        if (t.isEmpty() || finished) return
        finished = true
        stage.pop()
        done(t.take(40))
    }

    override fun focusFirst() {
        keys.getChildAt(10).requestFocus()
    }

    override fun gone() {
        server?.stop()
    }
}

/** Four-digit PIN entry, used for locked profiles. */
@SuppressLint("ViewConstructor")
class PinPage(stage: Stage, title: String, private val accept: (String) -> Boolean) : Page(stage) {
    private val keys: Keyboard
    private val dots: View
    private var typed = 0
    private val shake = Spring(0f, 0.3f, 0.25f) { dots.translationX = it * 26.u }

    init {
        setBackgroundColor(0xf20c0d10.toInt())
        dots = object : View(context) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(c: Canvas) {
                for (i in 0 until 4) {
                    p.color = if (i < typed) -1 else white(0.2f)
                    c.drawCircle((20 + i * 60).u, 20.u, 13.u, p)
                }
            }
        }
        place(context.label(title, 48, 700).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL }, 460, 170, 1000, 70)
        place(dots, 850, 290, 220, 40)
        keys = Keyboard(context, digitsOnly = true) { check(it) }.apply { max = 4 }
        place(keys, 788, 390, 344, 464)
    }

    private fun check(pin: String) {
        typed = pin.length
        dots.invalidate()
        if (pin.length < 4) return
        if (accept(pin)) return
        shake.snap(1f)
        shake.to(0f)
        post { keys.text = "" }
    }

    override fun focusFirst() {
        keys.getChildAt(4).requestFocus()
    }
}
