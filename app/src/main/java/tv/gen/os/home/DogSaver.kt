package tv.gen.os.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import tv.gen.os.core.Motion
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/**
 * An original, procedurally drawn dog for Gen Dream.
 *
 * There are no bitmaps, videos, fonts or network requests in this view. The golden dog, blue collar,
 * meadow and night sky are drawn with Android primitives, so the animation also works offline and
 * does not depend on another screensaver's characters or media.
 */
class DogSaverView(ctx: Context) : View(ctx) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val sky = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val path = Path()
    private val calendar = Calendar.getInstance()
    private val stars = floatArrayOf(170f, 260f, 390f, 120f, 520f, 210f, 720f, 105f, 1110f, 170f, 1300f, 90f, 1450f, 245f, 1730f, 125f)

    private val gold = 0xffd99a4e.toInt()
    private val lightGold = 0xffe8b86b.toInt()
    private val darkGold = 0xffb87538.toInt()
    private val brown = 0xff82513b.toInt()
    private val cream = 0xffffedc9.toInt()
    private val dark = 0xff29303a.toInt()
    private val blue = 0xff397fa5.toInt()
    private val pink = 0xffe99a9a.toInt()

    private var seconds = 0.8f
    private var looping = false
    private var skyNight: Boolean? = null
    private var skyHeight = 0f

    private val tick: (Float) -> Unit = { dt ->
        seconds += dt.coerceIn(0f, 0.15f)
        invalidate()
    }

    init {
        isFocusable = false
        isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!Motion.reduced && !looping) {
            looping = true
            Motion.loop(tick)
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        if (looping) {
            Motion.stop(tick)
            looping = false
        }
        super.onDetachedFromWindow()
    }

    private fun translucent(rgb: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255).toInt() shl 24
        return (rgb and 0x00ffffff) or a
    }

    private fun oval(c: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int) {
        fill.color = color
        box.set(x, y, x + w, y + h)
        c.drawOval(box, fill)
    }

    private fun rect(c: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int) {
        fill.color = color
        c.drawRect(x, y, x + w, y + h, fill)
    }

    private fun round(c: Canvas, x: Float, y: Float, w: Float, h: Float, radius: Float, color: Int) {
        fill.color = color
        box.set(x, y, x + w, y + h)
        c.drawRoundRect(box, radius, radius, fill)
    }

    private fun line(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float) {
        stroke.color = color
        stroke.strokeWidth = width
        c.drawLine(x1, y1, x2, y2, stroke)
    }

    private fun isNight(): Boolean {
        val hour = calendar.get(Calendar.HOUR_OF_DAY)
        return hour < 7 || hour >= 19
    }

    private fun drawSky(c: Canvas, night: Boolean) {
        val h = height.toFloat()
        if (skyNight != night || skyHeight != h) {
            sky.shader = LinearGradient(
                0f, 0f, 0f, h,
                if (night) 0xff101832.toInt() else 0xff91d8e9.toInt(),
                if (night) 0xff35405e.toInt() else 0xfff7d5a3.toInt(),
                Shader.TileMode.CLAMP,
            )
            skyNight = night
            skyHeight = h
        }
        c.drawRect(0f, 0f, width.toFloat(), h, sky)
    }

    private fun drawCloud(c: Canvas, x: Float, y: Float, scale: Float, night: Boolean) {
        val color = translucent(if (night) 0x9aa5c4 else 0xffffff, if (night) 0.16f else 0.58f)
        oval(c, x, y, 150f * scale, 58f * scale, color)
        oval(c, x + 38f * scale, y - 30f * scale, 92f * scale, 82f * scale, color)
        oval(c, x + 92f * scale, y - 12f * scale, 112f * scale, 70f * scale, color)
    }

    private fun drawSkyDetails(c: Canvas, night: Boolean) {
        if (night) {
            for (i in stars.indices step 2) {
                val twinkle = 0.35f + 0.65f * (0.5f + 0.5f * sin(seconds * 1.7f + i))
                oval(c, stars[i], stars[i + 1], 5f, 5f, translucent(0xfff4d58a.toInt(), twinkle))
            }
            oval(c, 1515f, 105f, 130f, 130f, 0xfff4e7bd.toInt())
            oval(c, 1545f, 135f, 24f, 24f, translucent(0xc9c3ad, 0.55f))
            oval(c, 1590f, 180f, 34f, 34f, translucent(0xc9c3ad, 0.42f))
        } else {
            oval(c, 1490f, 80f, 190f, 190f, translucent(0xffe6a43c.toInt(), 0.16f))
            oval(c, 1520f, 110f, 130f, 130f, 0xfff5c45e.toInt())
        }

        val drift = seconds * 8f
        drawCloud(c, ((120f + drift) % 2200f) - 140f, 245f, 1.1f, night)
        drawCloud(c, ((760f + drift * 0.65f) % 2200f) - 140f, 150f, 0.72f, night)
        drawCloud(c, ((1420f + drift * 0.45f) % 2200f) - 140f, 315f, 0.86f, night)
    }

    private fun drawLand(c: Canvas, night: Boolean) {
        val far = if (night) 0xff283c4b.toInt() else 0xff81b6a0.toInt()
        val near = if (night) 0xff304b50.toInt() else 0xff5c9b78.toInt()
        val ground = if (night) 0xff28413f.toInt() else 0xff6ca66f.toInt()

        path.reset()
        path.moveTo(-120f, 805f)
        path.cubicTo(180f, 570f, 420f, 610f, 650f, 790f)
        path.cubicTo(900f, 540f, 1190f, 575f, 1430f, 790f)
        path.cubicTo(1640f, 610f, 1840f, 650f, 2040f, 805f)
        path.lineTo(2040f, 1080f)
        path.lineTo(-120f, 1080f)
        path.close()
        fill.color = far
        c.drawPath(path, fill)

        path.reset()
        path.moveTo(-120f, 850f)
        path.cubicTo(250f, 690f, 510f, 710f, 790f, 845f)
        path.cubicTo(1110f, 670f, 1470f, 700f, 2040f, 850f)
        path.lineTo(2040f, 1080f)
        path.lineTo(-120f, 1080f)
        path.close()
        fill.color = near
        c.drawPath(path, fill)
        rect(c, -120f, 815f, 2160f, 300f, ground)

        // A few deterministic flowers and grasses; their sway is part of the animation.
        for (i in 0 until 22) {
            val x = 45f + i * 88f
            val y = 855f + (i % 3) * 22f
            val sway = sin(seconds * 1.25f + i * 0.7f) * 5f
            line(c, x, y + 35f, x + sway, y, if (night) 0xff416557.toInt() else 0xff397b52.toInt(), 5f)
            if (i % 4 == 0) {
                oval(c, x - 8f + sway, y - 10f, 16f, 16f, if (night) 0xff8b759e.toInt() else 0xfff2d37a.toInt())
            }
        }
    }

    private fun drawDog(c: Canvas) {
        val bob = sin(seconds * 1.5f) * 5f
        val wag = sin(seconds * 3.2f) * 28f
        val tilt = sin(seconds * 0.7f) * 3.5f
        val ear = sin(seconds * 1.8f) * 4f

        oval(c, 745f, 865f, 450f, 48f, translucent(0x000000, 0.20f))

        // Tail, behind the body, with a slow wag rather than a repeated video clip.
        path.reset()
        path.moveTo(1090f, 690f + bob)
        path.cubicTo(1200f, 730f + bob, 1260f, 590f + wag, 1330f, 625f + wag)
        stroke.color = darkGold
        stroke.strokeWidth = 46f
        c.drawPath(path, stroke)
        oval(c, 1305f, 600f + wag, 58f, 58f, lightGold)

        // Hind legs and the seated body.
        round(c, 785f, 715f + bob, 112f, 165f, 50f, darkGold)
        round(c, 1025f, 715f + bob, 112f, 165f, 50f, darkGold)
        oval(c, 780f, 555f + bob, 370f, 270f, gold)
        oval(c, 825f, 585f + bob, 280f, 215f, lightGold)
        oval(c, 875f, 610f + bob, 170f, 200f, cream)

        // Front legs and rounded paws.
        round(c, 850f, 700f + bob, 76f, 180f, 36f, gold)
        round(c, 995f, 700f + bob, 76f, 180f, 36f, gold)
        oval(c, 835f, 850f + bob, 110f, 48f, lightGold)
        oval(c, 980f, 850f + bob, 110f, 48f, lightGold)

        // Blue collar and a plain tag make this a distinct, original character.
        round(c, 820f, 600f + bob, 280f, 48f, 24f, blue)
        oval(c, 944f, 646f + bob, 32f, 32f, 0xfff2c14e.toInt())

        c.save()
        c.translate(960f, 500f + bob)
        c.rotate(tilt)

        // Floppy ears sit behind the head.
        c.save()
        c.translate(-130f, -35f)
        c.rotate(-12f + ear)
        oval(c, -60f, -90f, 120f, 220f, brown)
        c.restore()
        c.save()
        c.translate(130f, -35f)
        c.rotate(12f - ear)
        oval(c, -60f, -90f, 120f, 220f, brown)
        c.restore()

        oval(c, -170f, -150f, 340f, 300f, gold)
        oval(c, -115f, -125f, 190f, 90f, lightGold)
        oval(c, -105f, 20f, 210f, 120f, cream)

        val blink = seconds % 4.8f > 4.55f
        val look = sin(seconds * 0.7f) * 5f
        if (blink) {
            line(c, -82f, -38f, -52f, -38f, dark, 8f)
            line(c, 52f, -38f, 82f, -38f, dark, 8f)
        } else {
            oval(c, -82f + look, -55f, 30f, 40f, dark)
            oval(c, 52f + look, -55f, 30f, 40f, dark)
            oval(c, -74f + look, -47f, 9f, 11f, 0xffffffff.toInt())
            oval(c, 60f + look, -47f, 9f, 11f, 0xffffffff.toInt())
        }

        oval(c, -30f, 35f, 60f, 40f, dark)
        oval(c, -15f, 41f, 17f, 10f, translucent(0xffffff, 0.35f))
        path.reset()
        path.moveTo(0f, 73f)
        path.lineTo(0f, 91f)
        path.cubicTo(-18f, 110f, -42f, 103f, -52f, 88f)
        path.moveTo(0f, 91f)
        path.cubicTo(18f, 110f, 42f, 103f, 52f, 88f)
        stroke.color = dark
        stroke.strokeWidth = 6f
        c.drawPath(path, stroke)
        if (sin(seconds * 0.9f) > 0.25f) oval(c, -24f, 94f, 48f, 42f, pink)
        c.restore()
    }

    private fun drawBall(c: Canvas) {
        val x = 1320f + sin(seconds * 0.8f) * 18f
        val bounce = abs(sin(seconds * 1.4f)) * 52f
        val y = 825f - bounce
        oval(c, x - 48f, 866f, 96f, 22f, translucent(0x000000, 0.16f))
        oval(c, x - 45f, y - 45f, 90f, 90f, blue)
        path.reset()
        path.moveTo(x - 42f, y - 12f)
        path.cubicTo(x - 10f, y - 35f, x + 12f, y + 35f, x + 42f, y + 12f)
        stroke.color = cream
        stroke.strokeWidth = 12f
        c.drawPath(path, stroke)
        oval(c, x - 22f, y - 30f, 20f, 14f, translucent(0xffffff, 0.35f))
    }

    override fun onDraw(c: Canvas) {
        if (width <= 0 || height <= 0) return
        val night = isNight()
        drawSky(c, night)

        // Keep the 1920 x 1080 illustration centred on other aspect ratios. The ground is
        // extended to the real view edges so wide TVs never get an empty strip.
        val scale = min(width.toFloat() / 1920f, height.toFloat() / 1080f)
        val offsetX = (width - 1920f * scale) / 2f
        val offsetY = (height - 1080f * scale) / 2f
        val groundY = (offsetY + 815f * scale).coerceIn(0f, height.toFloat())
        rect(c, 0f, groundY, width.toFloat(), height.toFloat() - groundY, if (night) 0xff28413f.toInt() else 0xff6ca66f.toInt())

        c.save()
        c.translate(offsetX, offsetY)
        c.scale(scale, scale)
        drawSkyDetails(c, night)
        drawLand(c, night)
        drawDog(c)
        drawBall(c)
        c.restore()
    }
}
