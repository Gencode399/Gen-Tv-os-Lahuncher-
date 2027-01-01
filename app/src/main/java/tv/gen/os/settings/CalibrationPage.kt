package tv.gen.os.settings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.widget.FrameLayout
import tv.gen.os.R
import tv.gen.os.core.Ecosystem
import tv.gen.os.core.Os
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.white
import tv.gen.os.glass.GlassScene
import tv.gen.os.home.Art
import tv.gen.os.home.Backdrop
import tv.gen.os.ui.Page
import tv.gen.os.ui.PillRow
import tv.gen.os.ui.lines
import tv.gen.os.ui.Stage

/**
 * Color Balance on the TV — the tvOS 14.5 feature, ported whole. The TV shows a glowing area
 * and the colour patches inside it, the paired phone measures them with its camera over the
 * ecosystem link, and the correction the least squares finds is applied to Gen's own output
 * only — the television's settings are never touched. Apple's flow, on Android:
 * hold the phone close, let it measure, compare the balanced picture with the original, choose.
 */
@SuppressLint("ViewConstructor")
class CalibrationPage(stage: Stage) : Page(stage) {
    private val ground = GlassScene(context)
    private val runBox = FrameLayout(context)
    private val resultsBox = FrameLayout(context).apply { visibility = GONE }
    private val patch = PatchView(context)
    private val hold = context.label(context.getString(R.string.color_balance_hold), 34, 600).lines(2)
    private val waiting = context.label(context.getString(R.string.color_balance_waiting), 28, 500, white(0.7f)).lines(1)
    private val openPhone = context.label(context.getString(R.string.color_balance_open_phone), 26, 400, white(0.6f)).lines(2)
    private val head = context.label(context.getString(R.string.color_balance), 64, 750).lines(1)
    private val note = context.label(context.getString(R.string.color_balance_note), 28, 400, white(0.7f)).lines(3)
    private val cancel = PillRow(context, context.getString(R.string.button_back), centered = true) { close() }
    private val use = PillRow(context, context.getString(R.string.color_balance_use), centered = true) { choose(true) }
    private val keep = PillRow(context, context.getString(R.string.color_balance_original), centered = true) { choose(false) }
    private var finished = false
    private var startedAt = 0L

    init {
        clipChildren = false
        val back = Backdrop(context).apply { scene = ground }
        back.show("w") { Art.wallpaper(context, Art.current()) }
        ground.fill(back)
        fill(ground)
        fill(runBox)
        fill(resultsBox)
        place(head, 140, 60, 1640, 90)
        place(note, 140, 168, 1300, 130)
        runBox.place(patch, 560, 120, 800, 500)
        runBox.place(hold, 460, 660, 1000, 110)
        runBox.place(waiting, 460, 790, 1000, 50)
        runBox.place(openPhone, 460, 850, 1000, 90)
        place(cancel, 760, 950, 400, 80)
        Os.main.postDelayed({ if (!finished) refresh() }, 60)
    }

    private var lastState = ""

    /** The session state drives the page: which patch glows, when the phone finishes. */
    private fun refresh() {
        if (finished) return
        val st = Ecosystem.calibrationState()
        val key = st.toString()
        if (key != lastState) {
            lastState = key
            waiting.text = if (st.optBoolean("active")) {
                context.getString(R.string.phone_color_patch, st.optInt("index") + 1, st.optInt("count"))
            } else context.getString(R.string.color_balance_waiting)
            patch.color = st.optJSONArray("color")?.let { a -> IntArray(a.length()) { i -> a.optInt(i) } } ?: IntArray(0)
            patch.invalidate()
            if (st.optBoolean("done")) {
                finished = true
                if (st.optBoolean("balanced")) results() else failed()
                return
            }
        }
        if (!isAttachedToWindow) return
        if (startedAt != 0L && System.currentTimeMillis() - startedAt > 180_000) {
            Ecosystem.calibrationAbort()
            finished = true
            failed()
            return
        }
        Os.main.postDelayed({ refresh() }, 250)
    }

    override fun shown() {
        startedAt = System.currentTimeMillis()
        lastState = ""
        finished = false
        Ecosystem.calibrationStart()
    }

    override fun onDetachedFromWindow() {
        if (!finished) Ecosystem.calibrationAbort()
        super.onDetachedFromWindow()
    }

    /** A wrong answer is not an error to hide: the page says what to change and goes back. */
    private fun failed() {
        stage.dialog(context.getString(R.string.color_balance), context.getString(R.string.color_balance_failed),
            context.getString(R.string.button_back) to { close() })
    }

    /** Apple's last step: the same scene, the original on the left and the balanced on the right. */
    private fun results() {
        runBox.visibility = GONE
        cancel.visibility = GONE
        resultsBox.visibility = VISIBLE
        resultsBox.removeAllViews()
        val scene = Beach(context)
        resultsBox.place(scene, 240, 60, 1440, 640)
        resultsBox.place(context.label(context.getString(R.string.color_balance_results), 30, 500, white(0.75f)).lines(1), 340, 720, 1240, 46)
        resultsBox.place(use, 560, 820, 380, 76)
        resultsBox.place(keep, 980, 820, 380, 76)
        resultsBox.place(context.label(context.getString(R.string.color_balance_reset), 24, 400, white(0.55f)).lines(1), 760, 930, 400, 40)
        use.requestFocus()
    }

    private fun choose(balanced: Boolean) {
        if (!balanced) Ecosystem.clear()
        Ecosystem.apply(stage)
        stage.renew()
        close()
    }

    private fun close() {
        finished = true
        Ecosystem.calibrationAbort()
        stage.pop()
    }

    override fun focusFirst() {
        if (finished) use.requestFocus() else cancel.requestFocus()
    }

    override fun fresh() = CalibrationPage(stage)

    /** The glowing area the phone is held against; the patch the TV shows sits inside it. */
    private class PatchView(ctx: Context) : View(ctx) {
        var color: IntArray = IntArray(0)
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 10f
        }
        private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val box = RectF()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val r = 42f
            halo.color = 0x2e2f6df6
            box.set(-46f, -46f, w + 46f, h + 46f)
            c.drawRoundRect(box, r + 20f, r + 20f, halo)
            glow.color = 0xff2f6df6.toInt()
            c.drawRoundRect(0f, 0f, w, h, r, r, glow)
            val rgb = if (color.size == 3) 0xff000000.toInt() or
                (color[0].coerceIn(0, 255) shl 16) or (color[1].coerceIn(0, 255) shl 8) or color[2].coerceIn(0, 255)
            else 0xff101216.toInt()
            fill.color = rgb
            box.set(10f, 10f, w - 10f, h - 10f)
            c.drawRoundRect(box, r - 12f, r - 12f, fill)
        }
    }

    /**
     * The comparison scene, drawn with the platform's primitives — sky, sea, sun and sand — the
     * left half through the untouched pipeline, the right half through the balanced matrix.
     */
    private class Beach(ctx: Context) : View(ctx) {
        private val sky = Paint()
        private val sea = Paint()
        private val sand = Paint()
        private val sun = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xfff6d365.toInt() }
        private val sail = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xfff2f2f2.toInt() }
        private val path = Path()
        private val balanced = Paint(Paint.ANTI_ALIAS_FLAG)
        private var matrix: ColorMatrixColorFilter? = null

        init {
            Ecosystem.load()?.let { k ->
                matrix = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                    k[0], k[1], k[2], 0f, k[3] * 255f,
                    k[4], k[5], k[6], 0f, k[7] * 255f,
                    k[8], k[9], k[10], 0f, k[11] * 255f,
                    0f, 0f, 0f, 1f, 0f,
                )))
                balanced.colorFilter = matrix
            }
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val half = w / 2f
            drawHalf(c, 0f, half, null)
            drawHalf(c, half, half, balanced)
            // The hairline between the two pictures, so the eye has a place to start.
            val line = Paint().apply { color = 0x66ffffff }
            c.drawLine(half, 0f, half, h, line)
        }

        private fun drawHalf(c: Canvas, at: Float, w: Float, carry: Paint?) {
            fun paint(p: Paint): Paint {
                carry?.let { q ->
                    val copy = Paint(p)
                    copy.colorFilter = q.colorFilter
                    return copy
                }
                return p
            }
            val hh = height.toFloat()
            sky.shader = LinearGradient(0f, 0f, 0f, hh * 0.52f, 0xff8ec8ef.toInt(), 0xffd9ecf9.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(at, 0f, at + w, hh * 0.52f, paint(sky))
            c.drawCircle(at + w * 0.72f, hh * 0.18f, w * 0.075f, paint(sun))
            sea.shader = LinearGradient(0f, hh * 0.52f, 0f, hh * 0.78f, 0xff2a7fbe.toInt(), 0xff3f97d2.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(at, hh * 0.52f, at + w, hh * 0.78f, paint(sea))
            sand.shader = LinearGradient(0f, hh * 0.78f, 0f, hh, 0xffe8d9a8.toInt(), 0xffd9c68f.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(at, hh * 0.78f, at + w, hh, paint(sand))
            // One sail on the water: a mid-tone that shows a wrong green or magenta at a glance.
            path.reset()
            path.moveTo(at + w * 0.30f, hh * 0.62f)
            path.lineTo(at + w * 0.30f, hh * 0.46f)
            path.lineTo(at + w * 0.40f, hh * 0.60f)
            path.close()
            c.drawPath(path, paint(sail))
        }
    }
}
