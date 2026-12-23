package tv.gen.os.glass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.widget.FrameLayout
import tv.gen.os.core.Motion
import tv.gen.os.core.Native
import tv.gen.os.core.Os
import tv.gen.os.core.Ramp
import tv.gen.os.core.Ui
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

    /** True while a flow behind the panel carries the light of [lit], so the panel must not fill itself. */
    internal open val carried get() = false

    /**
     * How far the glass has taken shape. It does not fade in: at 0 it bends no light and is
     * invisible, on the way it bends more than it will in the end, and at 1 it is at rest.
     */
    var form = 1f
        set(v) {
            field = v.coerceIn(0f, 1.2f)
            invalidate()
        }

    /** Frost of this surface in relation to the user's setting. Small controls keep little or none. */
    var chill = 0f
        set(v) {
            field = v
            invalidate()
        }

    /** Ice melts here, for example around the app in focus. */
    var warm: Warm? = null
        set(v) {
            field = v
            if (chill > 0f && Glass.ice > 0f) invalidate()
        }

    private var frozen = 0f

    /** Lets ice grow in from the rim over a few seconds, up to [to]. */
    fun freeze(to: Float = 1f, from: Float = 0f) {
        if (chill >= to) return
        if (Glass.ice <= 0f || Motion.reduced || Glass.tier < Tier.HIGH) {
            chill = to
            return
        }
        frozen = to
        frozeFrom = from
        frozeAt = SystemClock.uptimeMillis()
        removeCallbacks(frostbite)
        frostbite.run()
    }

    private var frozeFrom = 0f
    private var frozeAt = 0L

    /**
     * Not a [Spring]: the animation clock redraws all glass on the screen, ice only needs this panel.
     * Crystals fade in softly, so with little ice ten steps already look continuous.
     */
    private val frostbite = object : Runnable {
        override fun run() {
            val t = ((SystemClock.uptimeMillis() - frozeAt) / 2600f).coerceAtMost(1f)
            chill = frozeFrom + (frozen - frozeFrom) * (1f - (1f - t) * (1f - t))
            if (t < 1f) postDelayed(this, (2600 / (Glass.ice * 40).coerceIn(10f, 30f)).toLong())
            else chill = frozen
        }
    }

    /**
     * Shows the panel by letting its glass take shape. Its content follows once there is something
     * to carry it. Without the GPU lens it fades in as a whole.
     */
    fun emerge(t: Float, content: Float = t) {
        val a = content.coerceIn(0f, 1f)
        if (lensed) {
            form = t
            alpha = if (t > 0.004f) 1f else 0f
            for (i in 0 until childCount) getChildAt(i).alpha = ((a - 0.35f) * 1.8f).coerceIn(0f, 1f)
        } else alpha = t.coerceIn(0f, 1f)
    }

    /** Whether the GPU draws this glass, which is what [form] needs. */
    val lensed get() = Glass.engine != Engine.CPU && Glass.tier >= Tier.HIGH && !Glass.solid && source != null

    /** Set when a [Liquid] draws this panel's glass together with its neighbours. */
    internal var pool: Liquid? = null

    /** A soft shadow lifts the glass off the picture. */
    var floats = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { style = Paint.Style.STROKE }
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
        removeCallbacks(frostbite)
        if (frozen > 0f) chill = frozen
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        line.shader = RIM.between(0f, 0f, w * 0.75f + h * 0.25f, h.toFloat())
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
        if (Glass.solid) return
        pool?.let {
            it.invalidate()
            if (it.works) return
        }
        getLocationInWindow(here)
        if (s.version != seenVersion || here[0] != seenX || here[1] != seenY ||
            (!Glass.shaded && s.snapshotIsStale)
        ) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        box.set(0f, 0f, w, h)
        val r = min(radius, min(w, h) / 2)
        val lit = if (carried) 0f else lit
        val solid = lit >= 0.995f
        val pooled = pool?.works == true
        if (floats && !solid && Glass.tier >= Tier.HIGH) {
            val s = form.coerceIn(0f, 1f)
            fill.color = black(0.19f * s)
            fill.setShadowLayer(34.u, 0f, 12.u, black(0.35f * s))
            canvas.drawRoundRect(box, r, r, fill)
            fill.clearShadowLayer()
        }
        val drewLens = pooled || (!solid && drawLens(canvas, r))
        // The GPU lens has already tinted the glass and lit its edge.
        val finished = pooled || (drewLens && Glass.shaded)
        val shape = if (Glass.engine == Engine.MESH) form.coerceIn(0f, 1f) else 1f

        var color = shade()
        if (finished) color = color and 0xffffff
        else if (!drewLens && source != null || Glass.solid) color = if (Glass.solid) (if (light) 0xf2e4e7ec.toInt() else 0xf22a2c31.toInt()) else mix(color, 0x99505560.toInt(), 0.5f)
        else color = faint(color)
        color = mix(color, -1, lit)
        fill.color = color
        if (color ushr 24 > 0) canvas.drawRoundRect(box, r, r, fill)
        if (!finished && !solid) drawIce(canvas, r)

        if (rim > 0f && lit < 1f && !finished && Glass.edge > 0f) {
            val sw = 1.8f.u.coerceAtLeast(1f)
            line.strokeWidth = sw
            line.alpha = (255 * rim * (1f - lit) * Glass.edge.coerceAtMost(1f) * shape).roundToInt()
            box.inset(sw / 2, sw / 2)
            canvas.drawRoundRect(box, r - sw / 2, r - sw / 2, line)
        }
    }

    private val light get() = (tint and 255) > 160

    /** The panel's own tint after the user's choice between invisible and solid glass. */
    private fun shade(): Int {
        val o = Glass.opacity
        val solid = if (light) 0xf0e9ecf1.toInt() else 0xf015171b.toInt()
        if (Glass.contrast) return solid
        if (o <= 0.25f) return (tint and 0xffffff) or (((tint ushr 24) * (0.15f + 0.85f * o / 0.25f)).roundToInt() shl 24)
        return mix(tint, solid, (o - 0.25f) / 0.75f)
    }

    internal fun optics(w: Int, h: Int, r: Float) = LensSpec(
        w, h, r, min(depth, min(width, height) / 2f), refraction * Glass.strength * form * (1f + 1.6f * (1f - form).coerceAtLeast(0f)),
        blur * Glass.frost * form, if (Glass.tier == Tier.ULTRA) 1f else 0f, 1f + 0.45f * form, 0.02f * form, faint(shade()),
        Glass.edge * rim * form, 1f.u.coerceAtLeast(0.7f), Glass.ice * hold() * chill * form.coerceAtMost(1f), warm?.takeIf { chill > 0f && Glass.ice > 0f },
    )

    /** Small controls are mostly text and symbols, so ice stays nearer to their rim. */
    private fun hold() = if (pool != null) 0.55f else (min(width, height) / 190.u).coerceIn(0.4f, 1f)

    private fun faint(c: Int) = (c and 0xffffff) or (((c ushr 24) * form.coerceIn(0f, 1f)).roundToInt() shl 24)

    private var icing: Bitmap? = null
    private var icingKey = 0
    private var icingBusy = false

    /** Frost for the paths without a shader: one layer, drawn again only when the ice has changed. */
    private fun drawIce(canvas: Canvas, r: Float) {
        // Full growth in 24 steps is smooth enough and spares the processor.
        val amount = (Glass.ice * hold() * chill * 24).roundToInt() / 24f
        if (amount <= 0f || Glass.solid || GlassScene.snapshotting || Glass.contrast) return
        val ice = Ice.bitmap() ?: return
        val k = 0.5f
        val w = (width * k).roundToInt()
        val h = (height * k).roundToInt()
        if (w < 2 || h < 2) return
        if (icing?.let { it.width != w || it.height != h } == true) {
            icing = null
            icingKey = 0
        }
        val key = (amount * 1000).roundToInt() * 31 + left * 7 + top + 1
        if (key != icingKey && !icingBusy) {
            // Too slow for the main thread on a weak TV: the next stage of the ice is grown aside and then swapped in.
            icingBusy = true
            val x = left * k
            val y = top * k
            Os.async({
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { Native.frost(ice, it, x, y, Ice.SCALE / Ui.scale / k * 0.8f, Ui.scale * k, r * k, amount) }
            }) { result ->
                icingBusy = false
                result.onSuccess {
                    icing = it
                    icingKey = key
                    invalidate()
                }
            }
        }
        val out = icing ?: return
        image.alpha = (255 * form.coerceIn(0f, 1f)).roundToInt()
        canvas.drawBitmap(out, null, box.apply { set(0f, 0f, width.toFloat(), height.toFloat()) }, image)
        image.alpha = 255
    }

    private fun drawLens(canvas: Canvas, r: Float): Boolean {
        val scene = source ?: return false
        val tier = Glass.tier
        if (Glass.solid || GlassScene.snapshotting) return false
        getLocationInWindow(here)
        scene.getLocationInWindow(there)
        seenX = here[0]
        seenY = here[1]
        seenVersion = scene.version
        val x = (here[0] - there[0]).toFloat()
        val y = (here[1] - there[1]).toFloat()
        val spec = optics(width, height, r)
        if (Glass.shaded && Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated) {
            val node = scene.node() ?: return false
            val l = lens as? ShaderLens ?: ShaderLens().also { lens = it }
            l.draw(canvas, node, x, y, spec, if (tier == Tier.ULTRA) 1 else 2)
            return true
        }
        if (tier == Tier.LOW) return drawFrost(canvas, scene, x, y, r)
        if (Glass.engine != Engine.CPU && Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated) {
            val snap = scene.snapshot() ?: return false
            val l = lens as? MeshLens ?: MeshLens().also { lens = it }
            l.draw(canvas, snap, x, y, spec, form)
            if (scene.snapshotIsStale) postInvalidateDelayed(scene.pause + 10)
            return true
        }
        return drawNative(canvas, scene, x, y, spec)
    }

    private var frost: BitmapShader? = null
    private var frosted: Bitmap? = null
    private val place = Matrix()

    /** Frosted glass without a lens: one textured rounded rectangle, cheap on any TV. */
    private fun drawFrost(canvas: Canvas, scene: GlassScene, x: Float, y: Float, r: Float): Boolean {
        val snap = scene.snapshot() ?: return false
        if (frosted !== snap) {
            frosted = snap
            frost = BitmapShader(snap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        place.setScale(GlassScene.SHRINK.toFloat(), GlassScene.SHRINK.toFloat())
        place.postTranslate(-x, -y)
        frost!!.setLocalMatrix(place)
        image.shader = frost
        canvas.drawRoundRect(box, r, r, image)
        image.shader = null
        if (scene.snapshotIsStale) postInvalidateDelayed(scene.pause + 10)
        return true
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
            Native.refract(snap, out, x / GlassScene.SHRINK, y / GlassScene.SHRINK, 2f, s.radius * k, s.depth * k, s.refraction * k, s.dispersion)
        }
        canvas.drawBitmap(out, null, box, image)
        // Snapshots are throttled; catch up once the animation that outran them has ended.
        if (scene.snapshotIsStale) postInvalidateDelayed(scene.pause + 10)
        return true
    }

    private companion object {
        /** Light along the edge: bright at the top left, weaker again at the bottom right. */
        val RIM = Ramp(white(0.78f), white(0.26f), white(0.14f), white(0.50f), stops = floatArrayOf(0f, 0.32f, 0.68f, 1f))
    }
}
