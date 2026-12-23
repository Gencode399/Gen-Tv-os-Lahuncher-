package tv.gen.os.core

import android.view.Choreographer
import tv.gen.os.glass.Glass
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min

/** Damped spring. `response` is roughly the settle time in seconds, `damping` 1 = no overshoot. */
class Spring(
    var value: Float = 0f,
    private val response: Float = 0.36f,
    private val damping: Float = 0.82f,
    private val onChange: (Float) -> Unit,
) {
    var target = value
        private set
    private var velocity = 0f
    private var onRest: (() -> Unit)? = null

    fun to(t: Float, onRest: (() -> Unit)? = null) {
        target = t
        this.onRest = onRest
        Motion.start(this)
    }

    /** Like [to], starting with the speed a finger let go with. */
    fun fling(t: Float, speed: Float) {
        velocity = speed
        to(t)
    }

    fun snap(t: Float) {
        target = t
        value = t
        velocity = 0f
        onRest = null
        onChange(t)
        Glass.sync()
    }

    /** Returns false once the spring is at rest. */
    internal fun step(dt: Float): Boolean {
        val calm = Motion.reduced
        val omega = (2 * PI / if (calm) 0.16f else response).toFloat()
        val zeta = if (calm) 1f else damping
        var left = dt
        while (left > 0f) {
            val h = min(left, 1 / 240f)
            velocity += (omega * omega * (target - value) - 2 * zeta * omega * velocity) * h
            value += velocity * h
            left -= h
        }
        val done = abs(target - value) < 0.0015f * maxOf(1f, abs(target)) && abs(velocity) < 0.02f * maxOf(1f, abs(target))
        if (done) {
            value = target
            velocity = 0f
        }
        onChange(value)
        if (done) {
            val rest = onRest
            onRest = null
            rest?.invoke()
        }
        return !done
    }
}

/**
 * The single animation clock. It stops completely when nothing moves, so an idle Home Screen
 * costs no GPU time, and it reports frame pacing so glass quality can adapt to the device.
 */
object Motion : Choreographer.FrameCallback {
    var reduced = false
    private val active = LinkedHashSet<Spring>()
    private val loops = LinkedHashSet<(Float) -> Unit>()
    private var running = false
    private var last = 0L

    fun start(s: Spring) {
        active += s
        wake()
    }

    /** Runs every frame until [stop]; receives elapsed seconds since the previous frame. */
    fun loop(l: (Float) -> Unit) {
        loops += l
        wake()
    }

    fun stop(l: (Float) -> Unit) {
        loops -= l
    }

    private fun wake() {
        if (running) return
        running = true
        last = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(now: Long) {
        val raw = if (last == 0L) 1 / 60f else (now - last) / 1e9f
        if (last != 0L) Glass.pacing(raw)
        last = now
        val dt = raw.coerceIn(0.001f, 0.05f)
        for (l in loops.toList()) l(dt)
        for (s in active.toList()) {
            // A callback may retarget the spring, which must keep it alive.
            if (!s.step(dt) && s.value == s.target) active -= s
        }
        Glass.sync()
        if (active.isEmpty() && loops.isEmpty()) running = false
        else Choreographer.getInstance().postFrameCallback(this)
    }
}
