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
import tv.gen.os.core.Motion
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
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = ctx.label("", 26, 550).paint
    private val box = RectF()
    private val corner = h * 0.17f
    private val name: String
    private var lean = 0f

    private val focus = Spring(0f, 0.34f, 0.72f) {
        val s = 1f + LIFT * it
        scaleX = s
        scaleY = s
        translationZ = it * 10
        invalidate()
    }
    private val tilt = Spring(0f, 0.55f, 0.55f) {
        rotationY = it * 9f
        lean = it
        invalidate()
    }
    private val px = Spring(0f, 0.4f, 0.82f) { translationX = it }
    private val py = Spring(0f, 0.4f, 0.82f) { translationY = it }
    private var placed = false
    private var wiggle = 0f
    private val jiggle: (Float) -> Unit = {
        wiggle += it
        rotation = sin(wiggle * 17f) * 1.1f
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
        text.textAlign = Paint.Align.CENTER
        name = TextUtils.ellipsize(app.label, text, w * 1.15f, TextUtils.TruncateAt.END).toString()
        pivotX = w / 2
        pivotY = h / 2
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
        c.drawRoundRect(box, corner, corner, shadow)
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

        // Under a finger nothing is focused, so every app shows its name.
        val label = if (Touch.active) maxOf(f, 0.9f) else f
        if (label > 0.02f) {
            text.color = white(label)
            text.setShadowLayer(8.u, 0f, 2.u, 0x99000000.toInt())
            text.textSize = 25.u / (1 + LIFT)
            c.drawText(name, w / 2, h + 34.u, text)
        }
    }

    companion object {
        const val LIFT = 0.16f
    }
}
