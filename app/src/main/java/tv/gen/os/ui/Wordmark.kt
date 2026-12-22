package tv.gen.os.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import tv.gen.os.core.Spring
import tv.gen.os.core.u
import tv.gen.os.core.white

/** The "gen tv" wordmark, written on screen stroke by stroke. Same strokes as in tools/assets.py. */
class Wordmark(ctx: Context) : View(ctx) {
    private val strokes: List<Path> = listOf(
        Path().apply { addArc(RectF(0f, 0f, 100f, 100f), -20f, 359.9f) },
        Path().apply { moveTo(4f, 124f); cubicTo(12f, 166f, 88f, 166f, 97f, 116f) },
        Path().apply { moveTo(138f, 50f); lineTo(232f, 50f); arcTo(RectF(138f, 1f, 232f, 99f), 0f, -315f, false) },
        Path().apply { moveTo(268f, 2f); lineTo(268f, 100f) },
        Path().apply { moveTo(268f, 46f); cubicTo(268f, -15f, 353f, -15f, 353f, 46f); lineTo(353f, 100f) },
        Path().apply { moveTo(445f, -30f); lineTo(445f, 72f); quadTo(445f, 100f, 472f, 100f); lineTo(481f, 100f) },
        Path().apply { moveTo(419f, 4f); lineTo(477f, 4f) },
        Path().apply { moveTo(510f, 4f); lineTo(553f, 98f); lineTo(596f, 4f) },
    )
    private val lengths = strokes.map { PathMeasure(it, false).length }
    private val piece = Path()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 20f
        shader = LinearGradient(0f, -40f, 600f, 170f, intArrayOf(0xffffffff.toInt(), 0xffbfe9ef.toInt(), 0xff6fd0de.toInt(), 0xffffffff.toInt()), null, Shader.TileMode.CLAMP)
    }
    private val glow = Paint(ink).apply {
        shader = null
        color = 0x3038c8dc
        strokeWidth = 44f
    }
    private val core = Paint(ink).apply {
        shader = null
        color = white(0.55f)
        strokeWidth = 5f
    }
    private val draw = Spring(0f, 2.4f, 1f) { invalidate() }

    fun write(done: (() -> Unit)? = null) {
        draw.snap(0f)
        draw.to(1f, done)
    }

    @SuppressLint("DrawAllocation")
    override fun onDraw(c: Canvas) {
        val k = width / 640f
        c.scale(k, k)
        c.translate(18f, 50f)
        val total = lengths.sum()
        var left = total * draw.value.coerceIn(0f, 1f)
        strokes.forEachIndexed { i, s ->
            if (left <= 0f) return
            piece.rewind()
            PathMeasure(s, false).getSegment(0f, minOf(left, lengths[i]), piece, true)
            c.drawPath(piece, glow)
            c.drawPath(piece, ink)
            c.drawPath(piece, core)
            left -= lengths[i]
        }
    }
}
