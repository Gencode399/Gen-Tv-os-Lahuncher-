package tv.gen.os.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Region
import android.view.FocusFinder
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import tv.gen.os.R
import tv.gen.os.core.Motion
import tv.gen.os.core.Os
import tv.gen.os.core.Spring
import tv.gen.os.core.Touch
import tv.gen.os.core.Ui
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.lerp
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import tv.gen.os.system.PairServer
import tv.gen.os.ui.Flow
import tv.gen.os.ui.Key
import tv.gen.os.ui.QrView
import tv.gen.os.ui.catchTaps

/**
 * The window of Gen Keyboard: a transparent sheet over the whole screen with one floating slab of
 * glass in it. Everything outside the glass belongs to the app behind, see [touchable].
 */
@SuppressLint("ViewConstructor")
class Deck(ctx: Context) : FrameLayout(ctx) {
    /** A still of the app behind the keyboard, only there for the glass to bend. */
    private val picture = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_XY }
    private val scene = GlassScene(ctx).apply { shown = false }
    private var panel: GlassPanel? = null
    private var board: Board? = null
    private val strip = Strip(ctx)
    private var bubble: Bubble? = null
    private var card: PhoneCard? = null
    private var typist: Typist? = null
    private var seen = false
    private var stays = false

    private val left get() = (panel?.left ?: 0) / Ui.scale
    private val room get() = width / Ui.scale
    private val top get() = (panel?.top ?: 0) / Ui.scale
    private var wide = 0f
    private var high = 0f
    private val show = Spring(0f, 0.46f, 0.74f) {
        panel?.let { p ->
            p.emerge(it)
            // It rises out of the bottom edge as a flat drop and fills up.
            if (!Motion.reduced) {
                p.translationY = (1f - it) * 120.u
                p.scaleX = lerp(0.72f, 1f, it)
                p.scaleY = lerp(0.5f, 1f, it)
            }
        }
    }

    init {
        clipChildren = false
        isFocusable = false
        scene.fill(picture)
        fill(scene)
    }

    /** Builds the keys for one text field. [side] is "left", "center" or "right". */
    fun open(kind: Kind, line: Boolean, side: String, action: Action, secret: Boolean, typist: Typist) {
        // From one field to the next the keyboard stays where it is.
        stays = seen && panel != null
        close()
        this.typist = typist
        val tall = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        val b = Board(context, line && !tall && kind != Kind.NUMBER, kind, action, typist, if (tall) TALL else Board.PITCH)
        board = b
        wide = b.wide + 2 * PAD
        high = b.high + STRIP + PAD + 28
        val at = when {
            tall || wide > 1500 || side == "center" -> android.view.Gravity.CENTER_HORIZONTAL
            side == "left" -> android.view.Gravity.LEFT
            else -> android.view.Gravity.RIGHT
        }
        val p = GlassPanel(context, scene.takeIf { picture.drawable != null }, 46).apply {
            blur = 20.u
            depth = 34.u
            refraction = 64.u
            floats = true
            // Without a picture of the app behind it the glass is smoked instead of clear.
            tint = glass
            catchTaps()
        }
        strip.secret = secret
        (strip.parent as? FrameLayout)?.removeView(strip)
        p.place(strip, PAD, 18, b.wide, STRIP - 22, mirror = false)
        p.place(b, PAD, STRIP, b.wide, b.high, mirror = false)
        panel = p
        // From the bottom of the window, which on phones ends above the navigation bar.
        addView(p, LayoutParams(wide.ui, high.ui, android.view.Gravity.BOTTOM or at).apply {
            if (at != android.view.Gravity.CENTER_HORIZONTAL) {
                leftMargin = EDGE.ui
                rightMargin = EDGE.ui
            }
            bottomMargin = (if (Touch.only) 16 else 40).ui
        })
        p.pivotX = wide.u / 2
        p.pivotY = high.u
        show.snap(0f)
        seen = false
    }

    /** [behind] is null when the glass has nothing to look through. */
    fun reveal(behind: Bitmap?) {
        if (behind != null) {
            picture.setImageBitmap(behind)
            // The picture shows the whole screen; this window may begin below a status bar.
            val at = IntArray(2)
            getLocationOnScreen(at)
            picture.layoutParams = LayoutParams(behind.width, behind.height)
            picture.translationX = -at[0].toFloat()
            picture.translationY = -at[1].toFloat()
            scene.touch()
            panel?.source = scene
            bright = light(behind)
            panel?.tint = glass
            panel?.stale()
        }
        if (seen) return
        seen = true
        board?.home()
        if (stays) {
            show.snap(1f)
            panel?.chill = 1f
        } else {
            show.to(1f)
            panel?.freeze()
        }
        requestLayout() // Android asks for our part of the screen again.
    }

    /** How bright the app behind the keyboard is, 0 to 1. White letters need darker glass on a white page. */
    var bright = 0f
        private set

    /** Without a picture of what lies behind it, the glass is smoked instead of clear. */
    private val glass get() = if (!pictured) 0xe61c1f25.toInt() else ((128 + 68 * ((bright - 0.3f) / 0.5f).coerceIn(0f, 1f)).toInt() shl 24) or 0x14161a

    private fun light(b: Bitmap): Float {
        val p = panel ?: return 0f
        val w = 8
        val h = 6
        // Only the part that will show through the glass.
        val x = p.left.coerceIn(0, b.width - 2)
        val y = (p.top + (b.height - height).coerceAtLeast(0)).coerceIn(0, b.height - 2)
        val part = Bitmap.createBitmap(b, x, y, p.width.coerceIn(1, b.width - x), p.height.coerceIn(1, b.height - y))
        val small = Bitmap.createScaledBitmap(part, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        return px.sumOf { ((it shr 16 and 255) * 0.3 + (it shr 8 and 255) * 0.59 + (it and 255) * 0.11) / 255 }.toFloat() / px.size
    }

    val pictured get() = picture.drawable != null

    fun close() {
        endCard()
        endBubble()
        panel?.let { removeView(it) }
        panel = null
        board = null
    }

    /** The keyboard left the screen: nothing of the other app is kept. */
    fun forget() {
        close()
        picture.setImageDrawable(null)
        strip.set("", "")
    }

    fun text(before: String, after: String) = strip.set(before, after)
    fun caps() = board?.caps()

    /** The parts of the screen that take touches. */
    fun touchable(r: Region) {
        r.setEmpty()
        fun add(v: View?) {
            if (v != null) r.op(v.left, v.top, v.right, v.bottom, Region.Op.UNION)
        }
        if (seen) listOf(panel, bubble, card).forEach { add(it) }
    }

    /** Where the keyboard begins, for apps that should make room on a phone. */
    val edge get() = panel?.top?.takeIf { it > 0 } ?: height

    // Keys ---------------------------------------------------------------------------------------

    /** The remote's keys arrive here from the service. Returns false for keys the app should get. */
    fun key(e: KeyEvent): Boolean {
        val b = board ?: return false
        val dir = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> FOCUS_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> FOCUS_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> FOCUS_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> FOCUS_RIGHT
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> 0
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                if (bubble == null && card == null) return false
                if (e.action == KeyEvent.ACTION_UP) if (bubble != null) endBubble() else endCard()
                return true
            }
            else -> return false
        }
        if (!seen) return true
        Touch.use(false, this)
        Motion.towards(e)
        if (dir == 0) {
            val v = (bubble ?: b).findFocus() ?: return true.also { b.home() }
            return v.dispatchKeyEvent(if (e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) e else KeyEvent(e.downTime, e.eventTime, e.action, KeyEvent.KEYCODE_DPAD_CENTER, e.repeatCount)) || true
        }
        if (e.action == KeyEvent.ACTION_DOWN) {
            val u = bubble
            if (u != null) FocusFinder.getInstance().findNextFocus(u, u.findFocus(), dir)?.requestFocus(dir) ?: if (dir == FOCUS_DOWN) endBubble() else Unit
            else b.steer(dir)
        }
        return true
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            Touch.use(!e.isFromSource(android.view.InputDevice.SOURCE_MOUSE), this)
            // A tap beside the open bubble closes it.
            bubble?.let { if (e.x < it.left || e.x > it.right || e.y < it.top || e.y > it.bottom) endBubble() }
        }
        return super.dispatchTouchEvent(e)
    }

    // Variants of a letter -------------------------------------------------------------------------

    fun more(key: View, choices: List<String>, pick: (String) -> Unit) {
        endBubble()
        val p = panel ?: return
        val u = Bubble(context, p.source, glass, choices) {
            endBubble()
            pick(it)
        }
        u.from = key
        val w = choices.sumOf { Bubble.width(it).toDouble() }.toFloat() + 2 * 14 - Board.GAP
        val b = board!!
        val x = (left + PAD + (key.left + key.width / 2f) / Ui.scale - w / 2).coerceIn(20f, maxOf(20f, room - 20 - w))
        val y = top + STRIP + key.top / Ui.scale - 112
        addView(u, LayoutParams(w.ui, 98.ui).apply {
            leftMargin = x.ui
            topMargin = y.ui
        })
        u.pivotX = (left + PAD + (key.left + key.width / 2f) / Ui.scale - x).u
        u.pivotY = 98.u
        bubble = u
        u.enter()
    }

    private fun endBubble() {
        val u = bubble ?: return
        bubble = null
        u.from?.requestFocus()
        u.leave { removeView(u) }
    }

    /** Other forms of a letter, in a drop of glass that swells out of its key. */
    private class Bubble(ctx: Context, scene: GlassScene?, shade: Int, choices: List<String>, pick: (String) -> Unit) : GlassPanel(ctx, scene, 49) {
        var from: View? = null
        private val row = FrameLayout(ctx).apply {
            clipChildren = false
            background = Flow()
        }
        private val grow = Spring(0f, 0.34f, 0.62f) {
            alpha = (it * 3f).coerceIn(0f, 1f)
            scaleX = lerp(0.2f, 1f, it).coerceAtLeast(0.02f)
            scaleY = lerp(0.35f, 1f, it).coerceAtLeast(0.02f)
            row.alpha = ((it - 0.4f) * 2f).coerceIn(0f, 1f)
        }

        init {
            tint = maxOf(shade ushr 24, 0xc0) shl 24 or 0x262a31
            blur = 16.u
            floats = true
            var x = 14f
            choices.forEach { s ->
                val w = width(s)
                row.place(Key(ctx, s) { pick(s) }, x, 14, w - Board.GAP, Board.SIZE, mirror = false)
                x += w
            }
            fill(row)
            catchTaps()
            grow.snap(0f)
        }

        fun enter() {
            grow.to(1f)
            row.getChildAt(0)?.requestFocus()
        }

        fun leave(done: () -> Unit) {
            row.descendantFocusability = FOCUS_BLOCK_DESCENDANTS
            grow.to(0f, done)
        }

        companion object {
            fun width(s: String) = if (s.length > 1) 122f else Board.PITCH
        }
    }

    // Typing with the phone ------------------------------------------------------------------------

    fun phone(hint: String) {
        if (card != null) return endCard()
        val c = PhoneCard(context, panel?.source, glass, hint) { text ->
            endCard()
            typist?.type(text)
        }
        if (!c.works) return
        val w = 340f
        val h = 440f
        // Beside the keys when there is room, otherwise above them.
        val right = left + wide + 20
        val beside = right + w < room - 20
        val before = left - 20 - w > 20
        addView(c, LayoutParams(w.ui, h.ui).apply {
            leftMargin = (if (beside) right else if (before) left - 20 - w else left + wide - w).ui
            topMargin = (if (beside || before) top + high - h else top - 20 - h).coerceAtLeast(16f).ui
        })
        card = c
        c.enter()
    }

    private fun endCard() {
        val c = card ?: return
        card = null
        c.leave { removeView(c) }
    }

    private class PhoneCard(ctx: Context, scene: GlassScene?, shade: Int, hint: String, done: (String) -> Unit) : GlassPanel(ctx, scene, 46) {
        private val server = PairServer(ctx.getString(R.string.phone_type_title), listOf(PairServer.Field("text", hint, ""))) { form ->
            form["text"]?.takeIf { it.isNotEmpty() }?.let(done)
        }
        private val url = server.start()
        val works get() = url != null
        private val grow = Spring(0f, 0.44f, 0.72f) {
            emerge(it)
            scaleX = lerp(0.6f, 1f, it)
            scaleY = lerp(0.6f, 1f, it)
        }

        init {
            tint = shade
            blur = 20.u
            floats = true
            catchTaps()
            if (url != null) place(QrView(ctx).apply { show(url) }, 40, 40, 260, 260, mirror = false)
            place(ctx.label(ctx.getString(R.string.phone_type_hint), 25, 550, white(0.85f)).apply { gravity = android.view.Gravity.CENTER }, 24, 316, 292, 100, mirror = false)
        }

        fun enter() {
            grow.snap(0f)
            grow.to(1f)
            freeze()
        }

        fun leave(gone: () -> Unit) {
            server.stop()
            grow.to(0f, gone)
        }

        override fun onDetachedFromWindow() {
            server.stop()
            super.onDetachedFromWindow()
        }
    }

    /** What has been typed so far: the field itself may be hidden behind the keyboard. */
    private class Strip(ctx: Context) : View(ctx) {
        private val t = ctx.label("", 32, 550, fixed = true).paint
        private val line = Paint().apply { color = 0xff4da3ff.toInt() }
        private var before = ""
        private var after = ""
        var secret = false
        private var on = true
        private val blink = object : Runnable {
            override fun run() {
                on = !on
                invalidate()
                postDelayed(this, 530)
            }
        }

        fun set(a: String, b: String) {
            before = if (secret) "•".repeat(a.length) else a.replace('\n', ' ')
            after = if (secret) "•".repeat(b.length) else b.replace('\n', ' ')
            on = true
            invalidate()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            postDelayed(blink, 530)
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(blink)
            super.onDetachedFromWindow()
        }

        override fun onDraw(c: Canvas) {
            val y = height / 2f - (t.ascent() + t.descent()) / 2
            val w = t.measureText(before)
            val room = width - 24.u
            // The caret stays in view; the beginning of a long text slides out.
            val x = 10.u + minOf(0f, room - w - minOf(t.measureText(after), 120.u))
            c.save()
            c.clipRect(0, 0, width, height)
            t.color = -1
            c.drawText(before, x, y, t)
            t.color = white(0.75f)
            c.drawText(after, x + w + 5.u, y, t)
            if (on) c.drawRect(x + w + 1.u, height * 0.14f, x + w + 4.u, height * 0.86f, line)
            c.restore()
        }
    }

    companion object {
        const val PAD = 28f
        const val STRIP = 84f
        const val EDGE = 60f

        /** Rows on an upright phone are taller, there is room and fingers need it. */
        const val TALL = 118f
    }
}
