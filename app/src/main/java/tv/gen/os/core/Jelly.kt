package tv.gen.os.core

import android.view.View
import tv.gen.os.R
import java.nio.FloatBuffer
import kotlin.math.abs

/**
 * Makes a view behave like a drop of liquid: it stretches along its motion and gets thinner across
 * it, gives way under a press, and pulls towards an edge it cannot cross. Rust works out the pose
 * of all bodies together with the springs (native/rust/src/motion.rs). Owns the view's scale;
 * views that also move by translation read [dx] and [dy] in [moved].
 */
class Jelly(private val v: View, private val amount: Float = 1f, private val moved: ((Float, Float) -> Unit)? = null) {
    private var liftX = 1f
    private var liftY = 1f

    /** Size while the view flows into place, 1 = arrived. */
    var grow = 1f
        set(v) {
            field = v
            apply()
        }

    /** Offset caused by a [bump], in pixels. */
    var dx = 0f
        private set
    var dy = 0f
        private set

    /** Stretch x, stretch y, press, shove x, shove y: value, velocity and target of each. */
    private val state = FloatArray(15)
    private var stretchX = 1f
    private var stretchY = 1f

    /** Place in the shared memory while it moves, otherwise -1. */
    internal var slot = -1

    internal fun write(b: FloatBuffer) {
        for (i in state.indices) b.put(slot * SIZE + i, state[i])
    }

    /** One pose per frame, however many of its five springs swing. */
    internal fun read(b: FloatBuffer) {
        val at = slot * SIZE
        for (i in state.indices) state[i] = b.get(at + i)
        stretchX = b.get(at + 15)
        stretchY = b.get(at + 16)
        apply()
        val x = b.get(at + 17).u
        val y = b.get(at + 18).u
        if (x != dx || y != dy) {
            dx = x
            dy = y
            shove()
        }
    }

    private fun push(channel: Int, speed: Float) {
        state[3 * channel + 1] += speed
        Motion.start(this)
    }

    init {
        v.setTag(R.id.jelly, this)
    }

    private val on get() = !Motion.reduced && Motion.stretch > 0f

    fun lift(x: Float, y: Float) {
        liftX = x
        liftY = y
        apply()
    }

    /** Focus arrived or the view started to move in this direction. */
    fun kick(x: Int, y: Int) {
        if (!on) return
        if (x != 0) push(0, 2.2f * Motion.stretch * amount)
        if (y != 0) push(1, 2.2f * Motion.stretch * amount)
    }

    /** Sinks in and springs back, for the OK button. */
    fun poke() {
        if (on) push(2, 24f * Motion.stretch.coerceAtMost(1.3f))
    }

    /** Stays pressed while a finger rests on the view. */
    fun hold(down: Boolean) {
        val t = if (down && on) 0.5f else 0f
        if (state[8] == t && slot < 0) return
        state[8] = t
        Motion.start(this)
    }

    /** The remote asked for a direction in which there is nothing more. */
    fun bump(x: Int, y: Int) {
        // Holding the key down must not pile up.
        if (!on || abs(state[9]) + abs(state[12]) > 2f) return
        if (x != 0) {
            push(3, x * 330f * Motion.stretch)
            push(0, 0.9f * Motion.stretch * amount)
        }
        if (y != 0) {
            push(4, y * 330f * Motion.stretch)
            push(1, 0.9f * Motion.stretch * amount)
        }
    }

    private fun apply() {
        v.scaleX = grow * liftX * stretchX
        v.scaleY = grow * liftY * stretchY
    }

    private fun shove() {
        val m = moved
        if (m != null) m(dx, dy) else {
            v.translationX = dx
            v.translationY = dy
        }
    }

    /** Nothing swings any more. A finger may still hold it down. */
    internal val still: Boolean
        get() {
            for (i in 0 until 5) if (state[3 * i] != state[3 * i + 2] || state[3 * i + 1] != 0f) return false
            return true
        }

    internal companion object {
        /** Floats per body, as in native/rust/src/motion.rs. */
        const val SIZE = 20
    }
}

val View.jelly: Jelly? get() = getTag(R.id.jelly) as? Jelly
