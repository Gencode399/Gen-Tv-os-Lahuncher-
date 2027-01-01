package tv.gen.os.core

import android.view.Choreographer
import tv.gen.os.glass.Glass
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Damped spring. `response` is roughly the settle time in seconds, `damping` 1 = no overshoot.
 * It lies still as an ordinary object; while it moves, Rust carries it (see [Motion]).
 */
class Spring(
    value: Float = 0f,
    private val response: Float = 0.36f,
    private val damping: Float = 0.82f,
    private val onChange: (Float) -> Unit,
) {
    var value = value
        private set
    var target = value
        private set
    var velocity = 0f
        private set
    private var onRest: (() -> Unit)? = null

    /** Place in the shared memory while it moves, otherwise -1. */
    internal var slot = -1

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

    /** Adds speed without changing where the spring rests, like a tap on a drop of water. */
    fun push(speed: Float) {
        velocity += speed
        Motion.start(this)
    }

    fun snap(t: Float) {
        target = t
        value = t
        velocity = 0f
        onRest = null
        if (slot >= 0) Motion.start(this)
        onChange(t)
        Glass.sync()
    }

    internal fun write(b: FloatBuffer) {
        val i = slot * SIZE
        b.put(i, value).put(i + 1, velocity).put(i + 2, target).put(i + 3, response).put(i + 4, damping).put(i + 5, 0f)
    }

    /** Takes over where Rust moved it. A callback may send it on, which writes it again. */
    internal fun read(b: FloatBuffer) {
        val i = slot * SIZE
        value = b.get(i)
        velocity = b.get(i + 1)
        val done = b.get(i + 5) != 0f
        onChange(value)
        if (done && value == target && velocity == 0f) {
            val rest = onRest
            onRest = null
            rest?.invoke()
        }
    }

    /** Also true while somebody still waits to hear of its arrival. */
    internal val moving get() = value != target || velocity != 0f || onRest != null

    internal companion object {
        /** Floats per spring, as in native/rust/src/motion.rs. */
        const val SIZE = 6
    }
}

/** A lane of direct memory that Kotlin and Rust share. Grows, never shrinks. */
internal class Lane(private val size: Int, private var room: Int) {
    var bytes: ByteBuffer = make()
        private set
    var floats: FloatBuffer = bytes.asFloatBuffer()
        private set

    private fun make() = ByteBuffer.allocateDirect(room * size * 4).order(ByteOrder.nativeOrder())

    fun need(count: Int) {
        if (count <= room) return
        while (room < count) room *= 2
        val old = floats
        bytes = make()
        floats = bytes.asFloatBuffer()
        old.rewind()
        floats.put(old)
        floats.rewind()
    }
}

/**
 * The single animation clock. Once per frame everything that moves is handed to Rust in one call
 * (native/rust/src/motion.rs), which knows the exact path of every spring, so a dropped frame never
 * changes where things go. It stops completely when nothing moves, so an idle Home Screen costs no
 * GPU time, and it reports frame pacing so glass quality can adapt to the device.
 */
object Motion : Choreographer.FrameCallback {
    var reduced = false

    // Apple's SwiftUI springs, ported 1:1 from "Animate with springs" (WWDC 2023):
    // the response equals their duration and the damping is 1 minus their bounce.
    // .smooth is the default for most movement, .snappy answers selections, and
    // .bouncy is the playful one, reserved for things that appear or get chosen.
    val smooth get() = 0.5f to 1f
    val snappy get() = 0.5f to 0.85f
    val bouncy get() = 0.5f to 0.7f

    /** How far things stretch: 0 = not at all, 1 = fluid, more = playful. */
    var stretch = 1f

    /** Direction of the last arrow key, so whatever gains focus can stretch along the way it was reached. */
    var towardsX = 0
        private set
    var towardsY = 0
        private set

    fun towards(x: Int, y: Int) {
        towardsX = x
        towardsY = y
    }

    /** Remembers the arrow of [e]. */
    fun towards(e: android.view.KeyEvent) {
        if (e.action != android.view.KeyEvent.ACTION_DOWN) return
        when (e.keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> towards(-1, 0)
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> towards(1, 0)
            android.view.KeyEvent.KEYCODE_DPAD_UP -> towards(0, -1)
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> towards(0, 1)
            android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER -> towards(0, 0)
        }
    }

    private val active = ArrayList<Spring>()
    private val lane = Lane(Spring.SIZE, 64)
    private val bodies = ArrayList<Jelly>()
    private val flesh = Lane(Jelly.SIZE, 32)
    private val loops = LinkedHashSet<(Float) -> Unit>()
    private var running = false
    private var last = 0L

    /** How many things move right now. */
    val busy get() = active.size + bodies.size + loops.size

    /** Puts the spring into motion, or tells Rust that it changed while it moved. */
    fun start(s: Spring) {
        if (s.slot < 0) {
            s.slot = active.size
            active += s
            lane.need(active.size)
        }
        s.write(lane.floats)
        wake()
    }

    internal fun start(j: Jelly) {
        if (j.slot < 0) {
            j.slot = bodies.size
            bodies += j
            flesh.need(bodies.size)
        }
        j.write(flesh.floats)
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

    /** The film camera of debug builds turns the clock itself, one picture at a time (src/debug/FilmCamera.kt). */
    var hand = false
        set(on) {
            field = on
            if (!on && running) {
                last = 0L
                next()
            }
        }

    /** The time of day; it stands still while a camera takes minutes over a few seconds. */
    val clock: Long get() {
        if (!hand) stopped = System.currentTimeMillis()
        return stopped
    }
    private var stopped = 0L

    /** How long to wait for something that should stay [ms] on screen: far longer while a camera holds the clock. */
    fun stay(ms: Long) = if (hand) ms * 25 else ms

    /** One step of [dt] seconds while [hand] holds the clock. */
    fun turn(dt: Float) {
        if (hand && running) step(dt)
    }

    private fun wake() {
        if (running) return
        running = true
        last = 0L
        next()
    }

    private fun next() {
        if (!hand) Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(now: Long) {
        if (hand) return
        val raw = if (last == 0L) 1 / 60f else (now - last) / 1e9f
        if (last != 0L) Glass.pacing(raw)
        last = now
        // The exact solution stays right over long steps, so on a slow TV everything still arrives in time.
        // The limit only keeps a single hiccup from swallowing a whole animation.
        step(raw.coerceIn(0.001f, 0.15f))
        if (running) next()
    }

    private fun step(dt: Float) {
        if (loops.isNotEmpty()) for (l in loops.toList()) l(dt)
        val n = active.size
        val m = bodies.size
        if (n + m > 0) Native.frame(lane.bytes, n, flesh.bytes, m, dt, reduced)
        // Callbacks may start more; those get their first step in the next frame.
        for (i in 0 until m) bodies[i].read(flesh.floats)
        for (i in 0 until n) active[i].read(lane.floats)
        settle()
        Glass.sync()
        if (active.isEmpty() && bodies.isEmpty() && loops.isEmpty()) running = false
    }

    /** Lets go of what came to rest and closes the gaps, keeping the order. */
    private fun settle() {
        var k = 0
        for (s in active) {
            if (!s.moving) s.slot = -1
            else {
                if (s.slot != k) {
                    s.slot = k
                    s.write(lane.floats)
                }
                active[k++] = s
            }
        }
        while (active.size > k) active.removeAt(active.size - 1)
        k = 0
        for (j in bodies) {
            if (j.still) j.slot = -1
            else {
                if (j.slot != k) {
                    j.slot = k
                    j.write(flesh.floats)
                }
                bodies[k++] = j
            }
        }
        while (bodies.size > k) bodies.removeAt(bodies.size - 1)
    }
}
