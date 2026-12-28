package tv.gen.os.ui

import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import kotlin.math.abs

/**
 * One-finger drag along one axis. Feed it from both onInterceptTouchEvent and onTouchEvent:
 * [move] receives the distance to scroll, [end] the scroll speed in pixels per second.
 */
class Drag(ctx: Context, private val vertical: Boolean, private val move: (Float) -> Unit, private val end: (Float) -> Unit) {
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val fastest = ViewConfiguration.get(ctx).scaledMaximumFlingVelocity.toFloat()
    private var x0 = 0f
    private var y0 = 0f
    private var last = 0f
    private var speed: VelocityTracker? = null
    var dragging = false
        private set

    /** Returns true while the finger is dragging along this axis. */
    fun feed(e: MotionEvent): Boolean {
        val at = if (vertical) e.y else e.x
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = false
                x0 = e.x
                y0 = e.y
                speed?.recycle()
                speed = VelocityTracker.obtain()
            }
            MotionEvent.ACTION_MOVE -> {
                val along = abs(if (vertical) e.y - y0 else e.x - x0)
                val across = abs(if (vertical) e.x - x0 else e.y - y0)
                if (!dragging && along > slop && along > across) {
                    dragging = true
                    // On a busy device the first report may already be far away; that distance counts too.
                    val from = if (vertical) y0 else x0
                    last = if (at > from) from + slop else from - slop
                }
                if (dragging) {
                    move(last - at)
                    last = at
                }
            }
            // The next finger continues where it is instead of making the content jump.
            MotionEvent.ACTION_POINTER_UP -> if (e.actionIndex == 0 && e.pointerCount > 1) last = if (vertical) e.getY(1) else e.getX(1)
        }
        speed?.addMovement(e)
        val was = dragging
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (dragging) {
                speed?.computeCurrentVelocity(1000, fastest)
                val v = speed?.let { if (vertical) it.yVelocity else it.xVelocity } ?: 0f
                end(if (e.actionMasked == MotionEvent.ACTION_UP) -v else 0f)
            }
            dragging = false
            speed?.recycle()
            speed = null
        }
        return was
    }

    companion object {
        /** Lets content follow the finger past its end with growing resistance. */
        fun pull(value: Float, by: Float, max: Float) = value + if (value + by < 0f || value + by > max) by * 0.35f else by
    }
}
