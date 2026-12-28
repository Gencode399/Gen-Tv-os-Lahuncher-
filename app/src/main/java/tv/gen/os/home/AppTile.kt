package tv.gen.os.home

import tv.gen.os.core.Touch
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextUtils
import android.view.View
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import tv.gen.os.core.Jelly
import tv.gen.os.core.Motion
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.mix
import tv.gen.os.core.Spring
import tv.gen.os.core.Ui
import tv.gen.os.core.label
import tv.gen.os.core.u
import tv.gen.os.core.white
import tv.gen.os.ui.focusable
import kotlin.math.sin

/** App card. Lifts, tilts towards the direction of travel and catches light when focused. */
@SuppressLint("ViewConstructor")
class AppTile(ctx: Context, val app: AppEntry, private val w: Float, private val h: Float, open: () -> Unit, menu: () -> Unit) : View(ctx) {
    private val art = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glass = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = ctx.label("", 26, 550).paint
    private val box = RectF()
    private val corner = h * Os.store[Prefs.iconCorner] / 100f
    private val lift = LIFT * Os.store[Prefs.focusLift] / 100f
    private val focusStyle = Os.store[Prefs.focusStyle]
    private val names = Os.store[Prefs.iconNames]

    /** See-through artwork has no solid card under it. */
    private val airy: Boolean
    private val name: String
    private var lean = 0f

    private val jelly = Jelly(this) { _, _ -> shift() }
    private val focus = Spring(0f, 0.34f, 0.72f) {
        jelly.lift(1f + lift * it, 1f + lift * it)
        translationZ = it.coerceAtLeast(0f) * 10
        invalidate()
    }
    private val tilt = Spring(0f, 0.55f, 0.55f) {
        rotationY = if (focusStyle == "lift") it * 9f else 0f
        lean = it
        invalidate()
    }
    private val px: Spring = Spring(0f, 0.42f, 0.74f) { shift() }
    private val py: Spring = Spring(0f, 0.42f, 0.74f) { shift() }
    private var placed = false
    private var wiggle = 0f
    private val jiggle: (Float) -> Unit = {
        wiggle += it
        rotation = sin(wiggle * 17f) * 1.1f
    }

    private fun shift() {
        translationX = px.value + jelly.dx
        translationY = py.value + jelly.dy
    }

    /** Where the artwork is on the screen. */
    fun frame(): RectF {
        val at = IntArray(2)
        getLocationInWindow(at)
        return RectF(at[0].toFloat(), at[1].toFloat(), at[0] + w * scaleX, at[1] + h * scaleY)
    }

    var moving = false
        set(v) {
            if (field == v) return
            field = v
            if (v && !Motion.reduced) Motion.loop(jiggle) else {
                Motion.stop(jiggle)
                rotation = 0f
            }
            invalidate()
        }

    init {
        focusable(focus, open, menu)
        contentDescription = app.label
        outlineProvider = null
        cameraDistance = 12000 * resources.displayMetrics.density
        art.shader = BitmapShader(app.card, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(w / app.card.width, h / app.card.height) })
        }
        val style = Os.store[Prefs.iconStyle]
        airy = app.folder || style == "clear"
        // System apps and folders are recoloured like all others, so the whole row matches.
        art.colorFilter = filter(style, TINTS[Os.store[Prefs.iconTint].coerceIn(TINTS.indices)])
        text.textAlign = Paint.Align.CENTER
        text.textSize = 25.u * Ui.text
        name = TextUtils.ellipsize(app.label, text, w * 1.15f, TextUtils.TruncateAt.END).toString()
        pivotX = w / 2
        pivotY = h / 2
    }

    /** In the dock the Top Shelf already names the app in focus. */
    var docked = false
        set(v) {
            if (field == v) return
            field = v
            invalidate()
        }

    /** -1 / 1 when focus arrives from the left / right. */
    fun arrive(dx: Int) {
        if (dx == 0 || Motion.reduced) return
        tilt.snap(dx.toFloat())
        tilt.to(0f)
    }

    /** Sticks to the finger that drags it. */
    fun hold(x: Float, y: Float) {
        px.snap(x)
        py.snap(y)
    }

    /** Where it is or is on its way to. */
    val goal get() = px.target

    fun moveTo(x: Float, y: Float) {
        if (placed) {
            px.to(x)
            py.to(y)
        } else {
            placed = true
            px.snap(x)
            py.snap(y)
        }
    }

    override fun onDetachedFromWindow() {
        moving = false
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val f = focus.value.coerceIn(0f, 1.2f)
        box.set(0f, 0f, w, h)
        shadow.color = 0xff000000.toInt()
        shadow.setShadowLayer((10 + 30 * f).u, 0f, (4 + 18 * f).u, if (f > 0.02f) 0x73000000 else 0x40000000)
        if (airy) {
            // Light glass: a pale body, then the artwork's own light.
            glass.color = white(0.10f + 0.10f * f)
            c.drawRoundRect(box, corner, corner, glass)
        } else c.drawRoundRect(box, corner, corner, shadow)
        if (focusStyle == "glow" && f > 0.02f) {
            glass.color = mix(app.palette.firstOrNull() ?: -1, -1, 0.35f) and 0xffffff or ((90 * f).toInt() shl 24)
            glass.setShadowLayer(46.u * f, 0f, 0f, mix(app.palette.firstOrNull() ?: -1, -1, 0.35f) or 0xff000000.toInt())
            c.drawRoundRect(box, corner, corner, glass)
            glass.clearShadowLayer()
        }
        c.drawRoundRect(box, corner, corner, art)

        if (f > 0.02f) {
            val at = 0.18f - lean * 0.35f
            sheen.shader = LinearGradient(w * at, 0f, w * (at + 0.55f), h, intArrayOf(white(0.30f * f), white(0.05f * f), 0), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
            c.drawRoundRect(box, corner, corner, sheen)
        }
        edge.strokeWidth = 1.5f.u
        edge.shader = LinearGradient(0f, 0f, w, h, white(0.22f + 0.4f * f), white(0.06f + 0.12f * f), Shader.TileMode.CLAMP)
        box.inset(edge.strokeWidth / 2, edge.strokeWidth / 2)
        c.drawRoundRect(box, corner, corner, edge)
        if (focusStyle == "ring" && f > 0.02f) {
            edge.shader = null
            edge.color = white(f)
            edge.strokeWidth = 5.u
            box.inset(-10.u, -10.u)
            c.drawRoundRect(box, corner + 10.u, corner + 10.u, edge)
        }

        // Under a finger nothing is focused, so every app shows its name.
        val label = when {
            names == "never" -> 0f
            names == "always" || Touch.active -> maxOf(f, 0.9f)
            docked && !moving -> 0f
            else -> f
        }
        if (label > 0.02f) {
            text.color = white(label)
            text.setShadowLayer(8.u, 0f, 2.u, 0x99000000.toInt())
            text.textSize = 25.u * Ui.text / (1 + lift)
            c.drawText(name, w / 2, h + (34 + (Ui.text - 1f) * 18).u, text)
        }
    }

    companion object {
        const val LIFT = 0.1f
        val TINTS = intArrayOf(
            0xff6fc3ff.toInt(), 0xff7ee0c0.toInt(), 0xffb7e36a.toInt(), 0xffffd76a.toInt(),
            0xffffa36a.toInt(), 0xffff8fa8.toInt(), 0xffc9a2ff.toInt(), 0xffe8ebf0.toInt(),
        )

        /** Recolours app artwork: darker, as light on glass, or in shades of one colour. */
        fun filter(style: String, tint: Int): ColorMatrixColorFilter? {
            val r = 0.2126f
            val g = 0.7152f
            val b = 0.0722f
            return when (style) {
                "dark" -> ColorMatrix().apply {
                    setSaturation(0.85f)
                    postConcat(ColorMatrix().apply { setScale(0.52f, 0.52f, 0.55f, 1f) })
                }
                "clear" -> ColorMatrix(floatArrayOf(
                    0f, 0f, 0f, 0f, 255f, 0f, 0f, 0f, 0f, 255f, 0f, 0f, 0f, 0f, 255f,
                    r * 0.95f, g * 0.95f, b * 0.95f, 0f, 8f,
                ))
                "tinted" -> {
                    val k = floatArrayOf((tint shr 16 and 255) / 255f, (tint shr 8 and 255) / 255f, (tint and 255) / 255f)
                    ColorMatrix(FloatArray(20) { i ->
                        val row = i / 5
                        when {
                            row == 3 -> if (i % 5 == 3) 1f else 0f
                            i % 5 == 4 -> 10f + 16f * k[row]
                            i % 5 == 3 -> 0f
                            else -> k[row] * 0.95f * floatArrayOf(r, g, b)[i % 5]
                        }
                    })
                }
                else -> null
            }?.let { ColorMatrixColorFilter(it) }
        }
    }
}
