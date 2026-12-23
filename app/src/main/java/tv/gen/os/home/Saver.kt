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

/** Slow drifting landscapes with a clock. Shared by the idle overlay and the system screen saver. */
class SaverView(ctx: Context) : FrameLayout(ctx), Wide {
    override val lift get() = 1f
    private val picture = Backdrop(ctx)
    private val time = ctx.label("", 120, 650)
    private val date = ctx.label("", 34, 550, white(0.85f))
    private var index = 0
    private var clock = 0f
    private val drift: (Float) -> Unit = { dt ->
        clock += dt
        picture.zoom = 1.02f + 0.0018f * (clock % SECONDS)
    }
    private val scenes = Os.store[Prefs.saverScene].let { if (it == "all") Art.WALLPAPERS else listOf(it) }
    private val next = object : Runnable {
        override fun run() {
            val name = scenes[index++ % scenes.size]
            picture.show("s:$name") { Art.wallpaper(context, name) }
            time.text = Clock.now(context)
            date.text = Clock.date(context)
            // The clock wanders a little to spare OLED panels.
            time.translationX = (index % 5) * 6f
            date.translationX = time.translationX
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
        if (Os.store[Prefs.saverClock]) {
            place(time, 110, 790)
            place(date, 118, 930)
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
