package tv.gen.os.settings

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import tv.gen.os.R
import tv.gen.os.core.Jelly
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.Spring
import tv.gen.os.core.Toned
import tv.gen.os.core.Ui
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.glass.GlassScene
import tv.gen.os.home.Art
import tv.gen.os.home.Backdrop
import tv.gen.os.ui.Page
import tv.gen.os.ui.Stage
import tv.gen.os.ui.focusable
import kotlin.math.abs
import kotlin.math.roundToInt

/** Names of the choices that change how Gen TV OS looks. */
object Looks {
    fun theme(v: String) = when (v) {
        "light" -> R.string.theme_light
        "auto" -> R.string.automatic
        else -> R.string.theme_dark
    }

    fun icon(v: String) = when (v) {
        "dark" -> R.string.theme_dark
        "clear" -> R.string.glass_clear
        "tinted" -> R.string.glass_tinted
        else -> R.string.icon_color
    }

    fun motion(v: String) = when (v) {
        "calm" -> R.string.motion_calm
        "playful" -> R.string.motion_playful
        else -> R.string.motion_fluid
    }
}

/** Full-screen text size setting with a sample that changes along, as in tvOS 27. */
@SuppressLint("ViewConstructor")
class TextSizePage(stage: Stage) : Page(stage), Toned {
    override val light = Ui.light
    override val lift get() = 0.5f
    private val sample = context.label("", 30, 500, Ui.ink(1f, light))
    private val scale = Scale()

    init {
        clipChildren = false
        val ground = GlassScene(context)
        val back = Backdrop(context).apply {
            scene = ground
            bright = light
            melt = 1f
            dim = if (light) 0.66f else 0.72f
        }
        back.show("w") { Art.wallpaper(context, Art.current()) }
        ground.fill(back)
        fill(ground)
        fun line(text: Int, size: Int, weight: Int, alpha: Float, y: Int, h: Int) =
            place(context.label(context.getString(text), size, weight, Ui.ink(alpha, light), fixed = true).apply { gravity = Gravity.CENTER_HORIZONTAL }, 360, y, 1200, h)
        line(R.string.text_size, 76, 750, 1f, 190, 100)
        line(R.string.text_size_note, 30, 450, 0.6f, 300, 90)
        place(scale, 460, 470, 1000, 130)
        sample.gravity = Gravity.CENTER_HORIZONTAL
        sample.setLineSpacing(10.u, 1f)
        place(sample, 360, 690, 1200, 240)
        show()
    }

    private fun show() {
        sample.text = context.getString(R.string.text_size_sample)
        sample.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 30.u * Ui.text)
    }

    override fun focusFirst() {
        scale.requestFocus()
    }

    private inner class Scale : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val t = context.label("", 30, 650).paint
        private val last = Ui.TEXT.size - 1
        private var value = Os.store[Prefs.textSize].coerceIn(0, last)
        private val jelly = Jelly(this, 0.3f)
        private val focus = Spring(0f, 0.3f, 0.75f) {
            jelly.lift(1f + 0.02f * it, 1f + 0.02f * it)
            invalidate()
        }
        private val at = Spring(value.toFloat(), 0.34f, 0.55f) { invalidate() }

        init {
            focusable(focus, { stage.back() })
            describe()
        }

        private fun describe() {
            contentDescription = "${context.getString(R.string.text_size)}, ${value + 1}"
        }

        private fun set(v: Int) {
            if (v !in 0..last) return at.push(if (v < 0) -5f else 5f)
            if (v == value) return
            value = v
            Os.store[Prefs.textSize] = v
            Os.applyProfile()
            Os.sounds.move()
            at.to(v.toFloat())
            describe()
            show()
        }

        override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> set(value - Ui.dir)
                KeyEvent.KEYCODE_DPAD_RIGHT -> set(value + Ui.dir)
                else -> return super.onKeyDown(code, e)
            }
            return true
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val x = if (Ui.rtl) width - e.x else e.x
            set(((x - EDGE.u) / (width - 2 * EDGE.u) * last).roundToInt().coerceIn(0, last))
            return true
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val y = height / 2f
            val f = focus.value.coerceIn(0f, 1f)
            fun x(i: Float) = (EDGE.u + (w - 2 * EDGE.u) * i / last).let { if (Ui.rtl) w - it else it }
            t.color = Ui.ink(0.8f, light)
            for ((size, side) in listOf(30 to 40f, 62 to w / Ui.scale - 46)) {
                t.textSize = size.u
                val a = side.u
                val px = if (Ui.rtl) w - a else a
                c.drawText("A", px - t.measureText("A") / 2, y - (t.ascent() + t.descent()) / 2, t)
            }
            p.color = Ui.ink(0.22f, light)
            c.drawRoundRect(minOf(x(0f), x(last.toFloat())), y - 4.u, maxOf(x(0f), x(last.toFloat())), y + 4.u, 4.u, 4.u, p)
            for (i in 0..last) {
                p.color = Ui.ink(if (i == 2) 0.9f else 0.45f, light)
                c.drawCircle(x(i.toFloat()), y, 9.u, p)
            }
            // The thumb is a drop: the faster it travels, the longer it gets.
            val here = x(at.value)
            val pull = (abs(at.velocity) * 2.6f.u).coerceAtMost(46.u)
            val rx = (30 + 6 * f).u + pull
            val ry = (24 + 6 * f).u - pull * 0.2f
            p.color = -1
            p.setShadowLayer((16 + 14 * f).u, 0f, 6.u, 0x73000000)
            c.drawRoundRect(here - rx, y - ry, here + rx, y + ry, ry, ry, p)
            p.clearShadowLayer()
        }
    }

    private companion object {
        const val EDGE = 130
    }
}
