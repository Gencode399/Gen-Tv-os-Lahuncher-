package tv.gen.os.glass

import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The lens for weak TVs. Instead of asking the graphics chip to work out the bending of light for
 * every pixel, Gen works it out once for a net of about 250 points that is dense where the rim curves
 * and the chip only stretches a small blurred picture over it, which even the oldest ones do for free.
 * The optics are those of [ShaderLens], so both look the same from the sofa.
 */
@TargetApi(29)
internal class MeshLens {
    private val at = FloatArray(POINTS * 2)
    private val plain = FloatArray(POINTS * 2)
    private val red = FloatArray(POINTS * 2)
    private val blue = FloatArray(POINTS * 2)
    private val light = IntArray(POINTS)
    private val outline = Path()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        style = Paint.Style.STROKE
        colorFilter = ColorMatrixColorFilter(floatArrayOf(1.45f, 0f, 0f, 0f, 51f, 0f, 1.45f, 0f, 0f, 51f, 0f, 0f, 1.45f, 0f, 51f, 0f, 0f, 0f, 1f, 0f))
    }
    private val place = Matrix()
    private var shader: BitmapShader? = null
    private var picture: Bitmap? = null
    private var spec: LensSpec? = null

    fun draw(canvas: Canvas, snap: Bitmap, x: Float, y: Float, s: LensSpec, form: Float) {
        if (spec != s) {
            spec = s
            build(s)
        }
        if (picture !== snap) {
            picture = snap
            shader = BitmapShader(snap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        val source = shader!!
        place.setScale(GlassScene.SHRINK.toFloat(), GlassScene.SHRINK.toFloat())
        place.postTranslate(-x, -y)
        source.setLocalMatrix(place)
        // The picture behind the glass is already soft, so glass that is still forming has to let the sharp one through.
        val alpha = (form * 2.5f).coerceIn(0f, 1f)
        paint.shader = source
        paint.alpha = (255 * alpha).roundToInt()

        val save = canvas.save()
        canvas.clipPath(outline)
        if (s.dispersion > 0f && alpha == 1f) {
            // Red bends less and blue more than green: three thin rings of light over one another, only at the rim.
            net(canvas, plain, INNER, INNER.size, null, null)
            net(canvas, plain, OUTER, OUTER.size, GREEN, null)
            net(canvas, red, OUTER, OUTER.size, RED, BlendMode.PLUS)
            net(canvas, blue, OUTER, OUTER.size, BLUE, BlendMode.PLUS)
        } else {
            net(canvas, plain, INNER, INNER.size, null, null)
            net(canvas, plain, OUTER, OUTER.size, null, null)
        }
        if (s.edge > 0f) {
            glow.alpha = 255
            canvas.drawVertices(Canvas.VertexMode.TRIANGLES, at.size, at, 0, null, 0, light, 0, OUTER, 0, OUTER.size, glow)
        }
        canvas.restoreToCount(save)
        paint.shader = null

        if (s.edge > 0f) {
            // The very edge takes on the colour of what lies behind it.
            rim.shader = source
            rim.strokeWidth = 2f * s.pixel
            rim.alpha = (120 * s.edge.coerceAtMost(1.6f)).roundToInt().coerceIn(0, 255)
            canvas.drawPath(outline, rim)
            rim.shader = null
        }
    }

    private fun net(c: Canvas, from: FloatArray, index: ShortArray, count: Int, only: ColorMatrixColorFilter?, mode: BlendMode?) {
        paint.colorFilter = only
        paint.blendMode = mode
        c.drawVertices(Canvas.VertexMode.TRIANGLES, at.size, at, 0, from, 0, null, 0, index, 0, count, paint)
    }

    private fun build(s: LensSpec) {
        val hw = s.w / 2f
        val hh = s.h / 2f
        val r = s.radius.coerceAtMost(minOf(hw, hh))
        val depth = s.depth.coerceIn(1f, max(1f, minOf(hw, hh)))
        outline.reset()
        outline.addRoundRect(0f, 0f, s.w.toFloat(), s.h.toFloat(), r, r, Path.Direction.CW)
        var i = 0
        for (ring in RINGS.indices) {
            val t = RINGS[ring]
            // The outermost ring lies just outside the glass, so its straight pieces never cut into the round edge.
            val inset = if (ring == 0) -1.5f else depth * (1 - t)
            val corner = max(r - inset, 0f)
            val cx = hw - inset - corner
            val cy = hh - inset - corner
            val bend = (1f - sqrt(max(0f, 1f - t * t))) * s.refraction
            for (q in 0 until 4) {
                val sx = if (q == 0 || q == 1) 1f else -1f
                val sy = if (q == 1 || q == 2) 1f else -1f
                for (k in 0..ARC) {
                    val a = (q * 90 - 90 + 90f * k / ARC) * PI.toFloat() / 180f
                    val nx = cos(a)
                    val ny = sin(a)
                    val px = hw + sx * cx + nx * corner
                    val py = hh + sy * cy + ny * corner
                    at[2 * i] = px
                    at[2 * i + 1] = py
                    val far = 1f + s.dispersion * 0.35f
                    val near = 1f - s.dispersion * 0.35f
                    plain[2 * i] = px - nx * bend
                    plain[2 * i + 1] = py - ny * bend
                    red[2 * i] = px - nx * bend * far
                    red[2 * i + 1] = py - ny * bend * far
                    blue[2 * i] = px - nx * bend * near
                    blue[2 * i + 1] = py - ny * bend * near
                    // Light enters from the top left and leaves at the bottom right; just inside the edge glass turns darker.
                    val facing = nx * -0.627f + ny * -0.779f
                    val shine = t.toDouble().pow(7.0).toFloat() * (max(facing, 0f) * 0.30f + max(-facing, 0f) * 0.17f) * s.edge
                    val turn = if (t in 0.65f..0.96f) 0.10f * minOf(s.edge, 1f) else 0f
                    val l = shine - turn
                    light[i] = ((if (l > 0) l else -l).coerceIn(0f, 1f) * 255).roundToInt() shl 24 or if (l > 0) 0xffffff else 0
                    i++
                }
            }
        }
    }

    private companion object {
        const val ARC = 6
        const val LOOP = 4 * (ARC + 1)
        val RINGS = floatArrayOf(1f, 0.985f, 0.95f, 0.9f, 0.82f, 0.7f, 0.5f, 0.25f, 0f)
        val POINTS = RINGS.size * LOOP

        /** From this ring inwards colours no longer part visibly. */
        const val CALM = 6

        fun bands(from: Int, to: Int) = buildList {
            for (ring in from until to) for (k in 0 until LOOP) {
                val a = ring * LOOP + k
                val b = ring * LOOP + (k + 1) % LOOP
                addAll(listOf(a, b, a + LOOP, b, b + LOOP, a + LOOP))
            }
        }

        fun shorts(l: List<Int>) = ShortArray(l.size) { l[it].toShort() }

        val OUTER = shorts(bands(0, CALM))
        val INNER = shorts(bands(CALM, RINGS.size - 1) + buildList {
            val first = (RINGS.size - 1) * LOOP
            for (k in 1 until LOOP - 1) addAll(listOf(first, first + k, first + k + 1))
        })

        fun channel(n: Int) = ColorMatrixColorFilter(FloatArray(20).apply {
            this[n * 6] = 1f
            this[18] = 1f
        })

        val RED = channel(0)
        val GREEN = channel(1)
        val BLUE = channel(2)
    }
}
