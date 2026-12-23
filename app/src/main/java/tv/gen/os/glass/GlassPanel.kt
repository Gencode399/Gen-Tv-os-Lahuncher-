package tv.gen.os.glass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.widget.FrameLayout
import tv.gen.os.core.Native
import tv.gen.os.core.black
import tv.gen.os.core.mix
import tv.gen.os.core.u
import tv.gen.os.core.white
import kotlin.math.min
import kotlin.math.roundToInt

/** A slab of Liquid Glass. Children are drawn on top of it. */
open class GlassPanel(ctx: Context, var source: GlassScene?, radius: Number) : FrameLayout(ctx) {
    var radius = radius.u
        set(v) {
            field = v
            stale()
        }

    /** Backdrop blur. Small values keep the scene recognisable, as on the dock and Control Center. */
    var blur = 7.u
    var depth = 26.u
    var refraction = 46.u

    /** Fill on top of the glass; white glass for the dock, dark glass behind text. */
    var tint = black(0.22f)

    /** 0 = glass, 1 = solid white. Focused controls fill with light like on tvOS. */
    var lit = 0f
        set(v) {
            field = v
            invalidate()
        }
    var rim = 1f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()
    private var lens: Any? = null
    private var lensBitmap: Bitmap? = null
    private var lensKey = 0L
    private val here = IntArray(2)
    private val there = IntArray(2)
    private var seenVersion = -1
    private var seenX = Int.MIN_VALUE
    private var seenY = Int.MIN_VALUE

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Glass.register(this)
    }

    override fun onDetachedFromWindow() {
        Glass.unregister(this)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        line.shader = LinearGradient(
            0f, 0f, w * 0.75f + h * 0.25f, h.toFloat(),
            intArrayOf(white(0.78f), white(0.26f), white(0.14f), white(0.50f)), floatArrayOf(0f, 0.32f, 0.68f, 1f), Shader.TileMode.CLAMP,
        )
        stale()
    }

    /** Forces a redraw on the next frame, for changes the animation clock cannot see. */
    fun stale() {
        lensKey = 0L
        seenVersion = -1
        invalidate()
    }

    internal fun sync() {
        val s = source ?: return
        if (Glass.tier == Tier.LOW) return
        getLocationInWindow(here)
        if (s.version != seenVersion || here[0] != seenX || here[1] != seenY ||
            (Glass.tier == Tier.MEDIUM && s.snapshotIsStale)
        ) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        box.set(0f, 0f, w, h)
        val r = min(radius, min(w, h) / 2)
        val solid = lit >= 0.995f
        val drewLens = !solid && drawLens(canvas, r)

        var color = tint
        if (Glass.tinted || Glass.contrast) color = mix(color or 0, black(0.62f), if (Glass.contrast) 1f else 0.7f)
        if (!drewLens) color = if (Glass.tier == Tier.LOW) 0xf22a2c31.toInt() else mix(color, 0x99505560.toInt(), 0.5f)
        color = mix(color, -1, lit)
        fill.color = color
        canvas.drawRoundRect(box, r, r, fill)

        if (rim > 0f && lit < 1f) {
            val sw = 1.8f.u.coerceAtLeast(1f)
            line.strokeWidth = sw
            line.alpha = (255 * rim * (1f - lit)).roundToInt()
            box.inset(sw / 2, sw / 2)
            canvas.drawRoundRect(box, r - sw / 2, r - sw / 2, line)
        }
    }

    private fun drawLens(canvas: Canvas, r: Float): Boolean {
        val scene = source ?: return false
        val tier = Glass.tier
        if (tier == Tier.LOW || GlassScene.snapshotting) return false
        getLocationInWindow(here)
        scene.getLocationInWindow(there)
        seenX = here[0]
        seenY = here[1]
        seenVersion = scene.version
        val x = (here[0] - there[0]).toFloat()
        val y = (here[1] - there[1]).toFloat()
        val spec = LensSpec(
            width, height, r, min(depth, min(width, height) / 2f), refraction * Glass.strength, blur,
            if (tier == Tier.ULTRA) 1f else 0f, 1.45f, 0.02f,
        )
        if (tier >= Tier.HIGH && Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated) {
            val node = scene.node() ?: return false
            val l = lens as? ShaderLens ?: ShaderLens().also { lens = it }
            l.draw(canvas, node, x, y, spec, if (tier == Tier.ULTRA) 1 else 2)
            return true
        }
        return drawNative(canvas, scene, x, y, spec)
    }

    private fun drawNative(canvas: Canvas, scene: GlassScene, x: Float, y: Float, s: LensSpec): Boolean {
        val snap = scene.snapshot() ?: return false
        // Twice the snapshot resolution keeps the bent rim smooth on a big screen.
        val k = 2f / GlassScene.SHRINK
        val w = (s.w * k).roundToInt().coerceAtLeast(2)
        val h = (s.h * k).roundToInt().coerceAtLeast(2)
        var out = lensBitmap
        if (out == null || out.width != w || out.height != h) {
            out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            lensBitmap = out
            lensKey = 0L
        }
        val key = (((scene.version.toLong() * 31 + x.toInt()) * 4099 + y.toInt()) * 31 + s.hashCode()) or 1L
        if (key != lensKey) {
            lensKey = key
            Native.refract(snap, out, x / GlassScene.SHRINK, y / GlassScene.SHRINK, 2f, s.radius * k, s.depth * k, s.refraction * k, 0f, s.saturation, s.brightness)
        }
        canvas.drawBitmap(out, null, box, image)
        // Snapshots are throttled; catch up once the animation that outran them has ended.
        if (scene.snapshotIsStale) postInvalidateDelayed(100)
        return true
    }
}
