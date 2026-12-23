package tv.gen.os.setup

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import tv.gen.os.R
import tv.gen.os.core.Layer
import tv.gen.os.core.Os
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import tv.gen.os.ui.Page
import tv.gen.os.ui.PillRow
import tv.gen.os.ui.den
import tv.gen.os.ui.Stage
import tv.gen.os.ui.drawIn
import tv.gen.os.ui.glyph
import tv.gen.os.ui.lines

/** The guide to all permissions at once: three steps on glass at the left, what they bring at the right. */
@SuppressLint("ViewConstructor")
class AccessPanel(private val stage: Stage, private val ground: GlassScene, private val setup: Boolean, private val done: () -> Unit) : FrameLayout(stage.context) {
    private var body: FrameLayout = Layer(context, 0.5f)
    private var focus: View? = null

    init {
        clipChildren = false
        Access.reset()
        build()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Access.watch = {
            build()
            take()
            await(20_000)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        Access.watch = null
    }

    fun take() {
        focus?.requestFocus()
    }

    /** A row with a round mark in front: a number, a turning ring, or a check. */
    private inner class Mark(private val text: String, private val state: Int, private val number: String = "") : View(stage.context) {
        private val t = context.label("", 29, if (state == 1) 700 else 550).paint
        private val n = context.label("", 25, 700, fixed = true).paint
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val check = context.glyph(R.drawable.ic_check)

        override fun onDraw(c: Canvas) {
            val y = height / 2f
            p.color = if (state == 2) 0xff30d158.toInt() else white(if (state == 1) 0.95f else 0.16f)
            c.drawCircle(24.u, y, 21.u, p)
            if (state == 2) check.drawIn(c, 11.u, y - 13.u, 26.u) else {
                n.color = if (state == 1) 0xff15171b.toInt() else white(0.7f)
                c.drawText(number, 24.u - n.measureText(number) / 2, y - (n.ascent() + n.descent()) / 2, n)
            }
            t.color = white(if (state == 0) 0.6f else 1f)
            c.drawText(android.text.TextUtils.ellipsize(text, t, width - 66.u, android.text.TextUtils.TruncateAt.END).toString(), 64.u, y - (t.ascent() + t.descent()) / 2, t)
        }
    }

    private fun button(text: Int, y: Int, act: () -> Unit) {
        val r = PillRow(context, context.getString(text), centered = true) { act() }
        body.place(r, 200, y, 640, 74)
        if (focus == null) focus = r
    }

    private fun build() {
        focus = null
        removeView(body)
        body = Layer(context, 0.5f)
        fill(body)
        val c = context
        val phase = Access.phase
        val stand = Access.stand(c)
        val ready = phase == Access.Phase.DONE || Access.complete(c)
        body.place(c.label(c.getString(R.string.access_title), 60, 750).lines(2).apply { gravity = Gravity.BOTTOM }, 200, 120, 760, 150)
        body.place(c.label(c.getString(when {
            ready -> if (stand == Access.Stand.READY) R.string.access_done_open else R.string.access_done
            phase == Access.Phase.CONNECTING || phase == Access.Phase.WORKING -> R.string.access_working
            phase == Access.Phase.ASKING -> R.string.access_asking
            phase == Access.Phase.NO_PORT -> R.string.access_no_port
            phase == Access.Phase.REFUSED -> R.string.access_refused
            stand == Access.Stand.DEVELOPER -> R.string.access_step_developer
            stand == Access.Stand.DEBUGGING -> R.string.access_step_debugging
            else -> R.string.access_step_allow
        }), 28, 450, white(0.8f)).apply { setLineSpacing(9.u, 1f) }, 202, 290, 720, 250)

        val at = when {
            ready -> 3
            stand == Access.Stand.DEVELOPER -> 0
            stand == Access.Stand.DEBUGGING -> 1
            else -> 2
        }
        listOf(R.string.access_developer, R.string.access_debugging, R.string.access_allow).forEachIndexed { i, name ->
            body.place(Mark(c.getString(name), if (i < at) 2 else if (i == at) 1 else 0, "${i + 1}"), 202, 550 + i * 62, 720, 56)
        }

        val busy = phase == Access.Phase.CONNECTING || phase == Access.Phase.ASKING || phase == Access.Phase.WORKING
        if (ready) {
            if (stand == Access.Stand.READY && Access.secure(c)) {
                button(R.string.access_close, 770) {
                    if (!Access.closeDebugging(c)) stage.toast(c.getString(R.string.not_supported))
                    done()
                }
                button(R.string.access_keep, 860, done)
            } else button(if (setup) R.string.next else R.string.done, 770, done)
        } else if (!busy) {
            when {
                phase == Access.Phase.NO_PORT -> button(R.string.try_again, 770) { Access.start() }
                stand == Access.Stand.DEVELOPER -> button(R.string.access_open_about, 770) { opened(Access.openAbout(c)) }
                stand == Access.Stand.DEBUGGING -> button(R.string.access_open_developer, 770) { opened(Access.openDeveloper(c)) }
                else -> button(if (phase == Access.Phase.REFUSED) R.string.try_again else R.string.access_start, 770) { Access.start() }
            }
            button(if (setup) R.string.access_by_hand else R.string.done, 860, done)
        }

        val card = GlassPanel(c, ground, 52).apply { tint = 0x40101216 }
        val list = Access.items
        body.place(card, 1040, 180, 690, 96 + list.size * 76)
        card.place(c.label(c.getString(R.string.access_brings), 25, 650, white(0.6f)).apply { gravity = Gravity.START }, 40, 30, 600, 40)
        list.forEachIndexed { i, item -> card.place(Mark(c.getString(item.name), if (item.held(c)) 2 else 0), 38, 80 + i * 76, 620, 68) }
        if (busy) {
            isFocusableInTouchMode = true
            focus = this
        }
    }

    private fun opened(ok: Boolean) {
        if (!ok) stage.toast(context.getString(R.string.not_supported))
    }

    private val unanswered = Runnable { if (hasWindowFocus()) Access.giveUp() }

    /** While the TV's question is on screen, this window has no focus. */
    private fun await(ms: Long) {
        removeCallbacks(unanswered)
        if (Access.phase == Access.Phase.ASKING) postDelayed(unanswered, ms)
    }

    /** Back from a system screen: the next step may be open now. */
    fun refresh() {
        build()
        take()
        await(5000)
    }
}

/** The same guide outside setup, from Settings. */
@SuppressLint("ViewConstructor")
class AccessPage(stage: Stage) : Page(stage) {
    private val panel: AccessPanel

    init {
        clipChildren = false
        panel = AccessPanel(stage, den(), false) { if (stage.isTop(this)) stage.pop() }
        fill(panel)
    }

    override fun focusFirst() = panel.take()

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (has && stage.isTop(this)) panel.refresh()
    }
}
