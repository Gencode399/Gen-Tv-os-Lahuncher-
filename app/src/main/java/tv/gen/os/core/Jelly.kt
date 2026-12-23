package tv.gen.os.core

import android.view.View
import tv.gen.os.R
import kotlin.math.abs

/**
 * Makes a view behave like a drop of liquid: it stretches along its motion and gets thinner across
 * it, gives way under a press, and pulls towards an edge it cannot cross. Owns the view's scale;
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

    private val alongX = Spring(0f, 0.46f, 0.36f) { apply() }
    private val alongY = Spring(0f, 0.46f, 0.36f) { apply() }
    private val press = Spring(0f, 0.3f, 0.5f) { apply() }
    private val shoveX = Spring(0f, 0.42f, 0.42f) { shove() }
    private val shoveY = Spring(0f, 0.42f, 0.42f) { shove() }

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
        if (x != 0) alongX.push(2.2f * Motion.stretch * amount)
        if (y != 0) alongY.push(2.2f * Motion.stretch * amount)
    }

    /** Sinks in and springs back, for the OK button. */
    fun poke() {
        if (on) press.push(24f * Motion.stretch.coerceAtMost(1.3f))
    }

    /** Stays pressed while a finger rests on the view. */
    fun hold(down: Boolean) = press.to(if (down && on) 0.5f else 0f)

    /** The remote asked for a direction in which there is nothing more. */
    fun bump(x: Int, y: Int) {
        // Holding the key down must not pile up.
        if (!on || abs(shoveX.value) + abs(shoveY.value) > 2f) return
        if (x != 0) {
            shoveX.push(x * 330f * Motion.stretch)
            alongX.push(0.9f * Motion.stretch * amount)
        }
        if (y != 0) {
            shoveY.push(y * 330f * Motion.stretch)
            alongY.push(0.9f * Motion.stretch * amount)
        }
    }

    private fun apply() {
        val x = (alongX.value * 0.55f).coerceIn(-0.14f, 0.14f)
        val y = (alongY.value * 0.55f).coerceIn(-0.14f, 0.14f)
        // Volume is kept: longer one way means thinner the other way.
        val sink = 1f - press.value * 0.09f
        v.scaleX = grow * liftX * sink * (1f + x) / (1f + y * 0.7f).coerceAtLeast(0.6f)
        v.scaleY = grow * liftY * sink * (1f + y) / (1f + x * 0.7f).coerceAtLeast(0.6f)
    }

    private fun shove() {
        dx = shoveX.value.u
        dy = shoveY.value.u
        val m = moved
        if (m != null) m(dx, dy) else {
            v.translationX = dx
            v.translationY = dy
        }
    }

    val still get() = abs(alongX.value) < 0.001f && abs(alongY.value) < 0.001f
}

val View.jelly: Jelly? get() = getTag(R.id.jelly) as? Jelly
