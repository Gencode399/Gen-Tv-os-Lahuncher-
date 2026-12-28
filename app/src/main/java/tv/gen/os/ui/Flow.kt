package tv.gen.os.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import tv.gen.os.core.Motion
import tv.gen.os.core.Spring
import tv.gen.os.core.Touch
import tv.gen.os.core.black
import tv.gen.os.core.lerp
import tv.gen.os.core.u
import tv.gen.os.core.white
import kotlin.math.abs
import kotlin.math.min

/** A control whose focus is a drop of light that a [Flow] carries from one control to the next. */
interface Flowing {
    val corner: Float

    /** The flow of the group the control stands in, usually its background. */
    val flow: Flow? get() = (this as View).parent.let { (it as? FlowHome)?.drop ?: (it as? View)?.background as? Flow }
}

/** A group that keeps its flow in a [FlowLayer]. */
interface FlowHome {
    val drop: Flow
}

/**
 * The focus of a whole group as one drop. When focus moves on, the front of the drop runs ahead and
 * its tail follows, so it stretches over the gap, gets thinner and gathers again around its new
 * place. It lies behind the controls; they only change the colour of their text.
 */
class Flow(private val always: Boolean = false, private val on: () -> Boolean = { true }) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val from = RectF()
    private val to = RectF()
    private val now = RectF()
    private var fromCorner = 0f
    private var corner = 0f
    private var owner: View? = null
    private var host: View? = null
    private var left = 0f

    private val head = Spring(1f, 0.27f, 0.72f) { invalidateSelf() }
    private val tail = Spring(1f, 0.42f, 0.78f) { invalidateSelf() }
    private val shown = Spring(0f, 0.26f, 1f) { invalidateSelf() }

    /** Follows the control while it still wobbles after the drop has arrived. */
    private val follow: (Float) -> Unit = { dt -> tick(dt) }

    private fun tick(dt: Float) {
        left -= dt
        invalidateSelf()
        if (left <= 0f) Motion.stop(follow)
    }

    /** False while a finger is in use or the group cannot show a drop; controls then light up by themselves. */
    val works get() = (always || !Touch.active) && on()

    fun move(v: View) {
        val fresh = shown.target < 0.5f || owner?.isAttachedToWindow != true || now.isEmpty
        if (owner === v && !fresh) return nudge()
        owner = v
        if (fresh) {
            // Wells up from the middle of its control.
            from.setEmpty()
        } else {
            from.set(now)
            fromCorner = corner
        }
        head.snap(0f)
        tail.snap(0f)
        head.to(1f)
        tail.to(1f)
        shown.to(1f)
        nudge()
    }

    /** Keeps drawing for a moment, for controls that move by themselves. */
    fun nudge() {
        if (left <= 0f) Motion.loop(follow)
        left = 1.1f
    }

    fun leave(v: View) {
        // Focus usually turns up on a neighbour right away.
        v.post {
            if (owner === v && !v.isFocused && !always) {
                shown.to(0f)
                nudge()
            }
        }
    }

    /** The place of [v] in the coordinates of the group, with its current stretch. */
    private fun find(v: View, h: View?): Boolean {
        val w = v.width * v.scaleX
        val t = v.height * v.scaleY
        var x = v.x + v.pivotX * (1f - v.scaleX)
        var y = v.y + v.pivotY * (1f - v.scaleY)
        var q = v.parent
        while (q is View && q !== h) {
            if (q === h?.parent) break
            x += q.x - q.scrollX
            y += q.y - q.scrollY
            q = q.parent
        }
        to.set(x, y, x + w, y + t)
        return w > 0f && t > 0f
    }

    override fun draw(c: Canvas) {
        val v = owner ?: return
        val a = shown.value.coerceIn(0f, 1f)
        if (a <= 0f || !works || !v.isAttachedToWindow) return
        val h = host ?: (callback as? View)?.also { host = it }
        if (!find(v, h)) return
        val radius = (v as? Flowing)?.corner ?: (min(to.width(), to.height()) / 2)
        if (from.isEmpty) {
            from.set(to)
            from.inset(to.width() * 0.22f, to.height() * 0.3f)
            fromCorner = radius
        }
        val f = head.value
        val s = tail.value
        fun edge(a: Float, b: Float, forward: Boolean) = lerp(a, b, if (forward) f else s)
        val dx = to.centerX() - from.centerX()
        val dy = to.centerY() - from.centerY()
        now.set(
            edge(from.left, to.left, dx < 0), edge(from.top, to.top, dy < 0),
            edge(from.right, to.right, dx > 0), edge(from.bottom, to.bottom, dy > 0),
        )
        // The volume stays the same: what is long gets thin.
        val pull = abs(f - s).coerceAtMost(1f) * Motion.stretch.coerceAtMost(1.4f)
        if (abs(dy) > abs(dx)) now.inset(min(to.width() * 0.06f, 26.u) * pull, 0f) else now.inset(0f, to.height() * 0.13f * pull)
        if (now.width() < 1f || now.height() < 1f) return
        corner = min(lerp(fromCorner, radius, f.coerceIn(0f, 1f)), min(now.width(), now.height()) / 2)
        p.color = white(a)
        p.setShadowLayer(22.u, 0f, 9.u, black(0.33f * a))
        c.drawRoundRect(now, corner, corner, p)
    }

    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** A place for a [Flow] below controls that lie directly in a page or overlay. Fills that page. */
@SuppressLint("ViewConstructor")
class FlowLayer(ctx: Context, val drop: Flow) : View(ctx) {
    init {
        background = drop
    }
}
