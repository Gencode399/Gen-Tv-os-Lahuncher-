package tv.gen.os.home

import tv.gen.os.core.Wide
import android.content.Context
import android.view.View
import android.widget.FrameLayout
import tv.gen.os.core.Motion
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.Spring
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.white
import tv.gen.os.ui.Clock
import tv.gen.os.ui.Overlay
import kotlin.random.Random

/** Slow drifting landscapes with a clock. Shared by the idle overlay and the system screen saver. */
class SaverView(ctx: Context) : FrameLayout(ctx), Wide {
    override val lift get() = 1f
    private val picture = Backdrop(ctx)
    private val time = ctx.label("", 120, 650)
    private val date = ctx.label("", 34, 550, white(0.85f))
    private var index = 0
    private var clock = 0f

    /** A slow flight into a point of the picture, or back out of it. */
    private class Flight(val start: Float, val inward: Boolean) {
        val x = Random.nextFloat() * 1.4f - 0.7f
        val y = Random.nextFloat() * 1f - 0.5f
        fun zoom(clock: Float): Float {
            val p = ((clock - start) / SECONDS).coerceIn(0f, 1.2f)
            return 1.04f + 0.34f * (if (inward) p else 1.2f - p)
        }
    }

    private var flight = Flight(0f, true)
    private var last = flight
    private val drift: (Float) -> Unit = { dt ->
        clock += dt
        picture.past[0] = last.zoom(clock)
        picture.past[1] = last.x
        picture.past[2] = last.y
        picture.pan[0] = flight.x
        picture.pan[1] = flight.y
        picture.zoom = flight.zoom(clock)
    }
    private val spot = ctx.label("", 28, 600, white(0.8f))
    private val chosen = Os.store[Prefs.saverScenes].split(',').filter { it in Art.WALLPAPERS }.ifEmpty { Art.WALLPAPERS }
    private val shuffle = Os.store[Prefs.saverShuffle]
    private var queue = ArrayList<String>()

    /** Shuffle prefers scenes that match the light outside and shows every one before any repeats. */
    private fun upNext(): String {
        if (!shuffle) return chosen[index % chosen.size]
        if (queue.isEmpty()) {
            val fits = Art.forHour(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
            queue.addAll(chosen.shuffled().sortedBy { it !in fits })
        }
        return queue.removeAt(0)
    }

    private val next = object : Runnable {
        override fun run() {
            val name = upNext()
            index++
            spot.text = Art.nameOf(context, name)
            picture.show("s:$name") { if (Motion.reduced) Art.wallpaper(context, name) else Art.close(context, name) }
            time.text = Clock.now(context)
            date.text = Clock.date(context)
            // The clock wanders a little to spare OLED panels.
            time.translationX = (index % 5) * 6f
            date.translationX = time.translationX
            spot.translationX = -time.translationX
            postDelayed(this, (SECONDS * 1000).toLong())
        }
    }
    private val minute = object : Runnable {
        override fun run() {
            time.text = Clock.now(context)
            postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 50)
        }
    }

    init {
        setBackgroundColor(0xff000000.toInt())
        fill(picture)
        picture.turned = {
            last = flight
            flight = Flight(clock, !last.inward)
            drift(0f)
        }
        if (Os.store[Prefs.saverClock]) {
            place(time, 110, 790)
            place(date, 118, 930)
        }
        if (Os.store[Prefs.saverPlace]) {
            spot.gravity = android.view.Gravity.END
            place(spot, 1110, 936, 700, 40)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        next.run()
        minute.run()
        if (!Motion.reduced) Motion.loop(drift)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(next)
        removeCallbacks(minute)
        Motion.stop(drift)
        super.onDetachedFromWindow()
    }

    companion object {
        const val SECONDS = 40f
    }
}

class Saver(ctx: Context) : Overlay(ctx) {
    private val show = Spring(0f, 1.1f, 1f) { alpha = it.coerceIn(0f, 1f) }

    init {
        alpha = 0f
        fill(SaverView(ctx) as View)
        keepScreenOn = false
    }

    override fun enter() = show.to(1f)
    override fun leave(done: () -> Unit) = show.to(0f, done)
}
