package tv.gen.os.control

import android.view.InputDevice
import tv.gen.os.ui.catchTaps
import tv.gen.os.core.Touch
import android.view.MotionEvent
import tv.gen.os.core.Layer
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import tv.gen.os.core.Ui
import tv.gen.os.HomeActivity
import tv.gen.os.R
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.Spring
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.mix
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import tv.gen.os.ui.Avatar
import tv.gen.os.ui.Clock
import tv.gen.os.ui.Overlay
import tv.gen.os.ui.PillRow
import tv.gen.os.ui.drawIn
import tv.gen.os.ui.focusable
import tv.gen.os.ui.glyph

/** Glass control: icon with an optional one or two line label. Turns white when focused. */
@SuppressLint("ViewConstructor")
private class Tile(
    ctx: Context, scene: GlassScene, radius: Number, var icon: Int, var title: String, var sub: String = "",
    private val shape: Shape, press: () -> Unit,
) : GlassPanel(ctx, scene, radius) {
    enum class Shape { SQUARE, PILL, ROUND }

    /** Icon colour when the control is on, for example blue Wi-Fi. */
    var accent = 0
    private val big = ctx.label("", 26, 600).paint
    private val face = object : View(ctx) {
        override fun onDraw(c: Canvas) = drawFace(c)
    }
    private val focus = Spring(0f, 0.3f, 0.72f) {
        lit = it.coerceIn(0f, 1f)
        scaleX = 1f + 0.07f * it
        scaleY = 1f + 0.07f * it
        translationZ = it
        face.invalidate()
    }

    init {
        tint = 0x47202329
        blur = 13.u
        depth = if (shape == Shape.SQUARE) 40.u else 26.u
        refraction = if (shape == Shape.SQUARE) 70.u else 50.u
        outlineProvider = null
        focusable(focus, press)
        addView(face, LayoutParams(-1, -1))
        describe()
    }

    private fun describe() {
        contentDescription = "$title $sub".trim()
    }

    fun update(icon: Int = this.icon, title: String = this.title, sub: String = this.sub, accent: Int = this.accent) {
        this.icon = icon
        this.title = title
        this.sub = sub
        this.accent = accent
        describe()
        face.invalidate()
    }

    private fun drawFace(c: Canvas) {
        val f = lit
        val ink = mix(-1, 0xff0b0c0e.toInt(), f)
        val g = context.glyph(icon, if (accent != 0) accent else ink)
        val w = width.toFloat()
        val h = height.toFloat()
        big.color = ink
        when (shape) {
            Shape.ROUND -> g.drawIn(c, w / 2 - 25.u, h / 2 - 25.u, 50.u)
            Shape.SQUARE -> {
                g.drawIn(c, w / 2 - 52.u, 32.u, 104.u)
                big.textAlign = Paint.Align.CENTER
                big.textSize = fit(title, w - 24.u, 26.u)
                c.drawText(title, w / 2, h - 34.u, big)
            }
            Shape.PILL -> {
                g.drawIn(c, if (Ui.rtl) w - 64.u else 20.u, h / 2 - 22.u, 44.u)
                big.textAlign = if (Ui.rtl) Paint.Align.RIGHT else Paint.Align.LEFT
                val x = if (Ui.rtl) w - 74.u else 74.u
                val room = w - 74.u - 14.u
                big.textScaleX = 1f
                big.textSize = 24.u
                val lines = if (sub.isNotEmpty()) listOf(title, sub) else title.split(' ', limit = 2).takeIf { it.size == 2 && big.measureText(title) > room } ?: listOf(title)
                big.textSize = fit(lines.maxByOrNull { big.measureText(it) }!!, room, 24.u)
                val mid = h / 2 - (big.ascent() + big.descent()) / 2
                if (lines.size == 1) c.drawText(lines[0], x, mid, big)
                else {
                    c.drawText(lines[0], x, mid - 15.u, big)
                    if (sub.isNotEmpty()) big.alpha = 170
                    c.drawText(lines[1], x, mid + 15.u, big)
                }
            }
        }
    }

    private fun fit(s: String, room: Float, size: Float): Float {
        big.textSize = size
        big.textScaleX = 1f
        val w = big.measureText(s)
        if (w <= room) return size
        // Long words are narrowed a little before they are made smaller.
        big.textScaleX = (room / w).coerceAtLeast(0.84f)
        return (size * room / (w * big.textScaleX)).coerceIn(size * 0.62f, size)
    }
}

/** Volume bar driven with left and right. */
@SuppressLint("ViewConstructor")
private class VolumeBar(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = android.graphics.Path()
    private val level = Spring(SystemControls.volume(ctx), 0.3f, 0.9f) { invalidate() }
    private val focus = Spring(0f, 0.3f, 0.8f) {
        scaleY = 1f + 0.1f * it
        scaleX = 1f + 0.02f * it
        invalidate()
    }
    private val icon = ctx.glyph(R.drawable.ic_speaker_high_fill)

    init {
        focusable(focus, {
            SystemControls.mute(ctx)
            refresh()
        })
        contentDescription = ctx.getString(R.string.volume)
    }

    fun refresh() = level.to(if (SystemControls.muted(context)) 0f else SystemControls.volume(context))

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            SystemControls.stepVolume(context, code == KeyEvent.KEYCODE_DPAD_RIGHT)
            refresh()
            return true
        }
        return super.onKeyDown(code, e)
    }

    /** The bar is wide enough to set the volume directly with a finger. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
            parent.requestDisallowInterceptTouchEvent(true)
            val v = (e.x / width).coerceIn(0f, 1f)
            SystemControls.setVolume(context, v)
            level.snap(v)
        } else refresh()
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        clip.reset()
        clip.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), h / 2f, h / 2f, android.graphics.Path.Direction.CW)
    }

    override fun onDraw(c: Canvas) {
        c.save()
        c.clipPath(clip)
        c.drawColor(white(0.16f))
        val w = width * level.value.coerceIn(0f, 1f)
        p.color = white(0.72f + 0.28f * focus.value.coerceIn(0f, 1f))
        c.drawRect(0f, 0f, w, height.toFloat(), p)
        c.restore()
        icon.setTint(if (w > 60.u) 0xff0b0c0e.toInt() else -1)
        icon.drawIn(c, 24.u, height / 2f - 20.u, 40.u)
    }
}

/** Control Center, with the proportions of the tvOS panel. */
@SuppressLint("ViewConstructor")
class ControlCenter(ctx: Context, private val scene: GlassScene, private val host: Host) : Overlay(ctx) {
    interface Host {
        fun search()
        fun profiles()
        fun settings(section: String)
        fun message(text: String)
    }

    private val tiles = ArrayList<View>()
    private val time = ctx.label(Clock.now(ctx), 30, 650)
    private val header = Layer(ctx)
    private var detail: GlassPanel? = null
    private val show = Spring(0f, 0.42f, 0.78f) {
        // Tiles pour out of the corner one after another.
        tiles.forEachIndexed { i, v ->
            val t = ((it - i * 0.045f) / (1f - i * 0.045f)).coerceAtLeast(0f)
            v.alpha = t.coerceIn(0f, 1f)
            v.translationX = (1f - t) * 70.u * Ui.dir
            v.translationY = -(1f - t) * (30 + 16 * i).u
        }
        header.alpha = it.coerceIn(0f, 1f)
        detail?.alpha = it.coerceIn(0f, 1f)
    }

    private lateinit var power: Tile
    private lateinit var wifi: Tile
    private lateinit var dnd: Tile
    private lateinit var audio: Tile
    private lateinit var sleep: Tile

    init {
        clipChildren = false
        val p = Os.profiles.current
        fill(header)
        header.place(time, X + 6, 62)
        header.place(ImageView(ctx).apply { setImageDrawable(ctx.glyph(R.drawable.ic_sliders_horizontal_bold)) }, X + 314, 60, 40, 40)
        header.place(Avatar(ctx, p.initial, p.color), X + 380, 54, 52, 52)

        fun s(id: Int) = ctx.getString(id)
        power = Tile(ctx, scene, 54, R.drawable.ic_power, s(R.string.power_off), "", Tile.Shape.SQUARE) { powerOff() }
        val net = SystemControls.network(ctx)
        wifi = Tile(ctx, scene, 48, net.first, s(R.string.network), net.second, Tile.Shape.PILL) {
            close()
            if (!SystemControls.openWifi(ctx)) host.message(s(R.string.not_supported))
        }
        if (net.first != R.drawable.ic_wifi_slash_bold) wifi.accent = 0xff3d9bff.toInt()
        dnd = Tile(ctx, scene, 48, R.drawable.ic_moon_fill, s(R.string.dnd), "", Tile.Shape.PILL) { toggleDnd() }
        audio = Tile(ctx, scene, 48, R.drawable.ic_speaker_high_fill, s(R.string.audio), "", Tile.Shape.PILL) { openAudio() }
        sleep = Tile(ctx, scene, 48, R.drawable.ic_timer_bold, s(R.string.sleep_timer), "", Tile.Shape.PILL) { openSleep() }
        add(power, X, 132, 210, 210)
        add(wifi, X + 230, 132, 210, 95)
        add(dnd, X + 230, 247, 210, 95)
        add(audio, X, 362, 210, 95)
        add(sleep, X + 230, 362, 210, 95)
        val round = listOf(
            Triple(R.drawable.ic_game_controller_fill, R.string.remotes) {
                close()
                if (!SystemControls.openBluetooth(ctx)) host.message(s(R.string.not_supported))
            },
            Triple(R.drawable.ic_person_arms_spread_fill, R.string.accessibility) { go { host.settings("accessibility") } },
            Triple(R.drawable.ic_users_three_fill, R.string.profiles) { go { host.profiles() } },
            Triple(R.drawable.ic_magnifying_glass_bold, R.string.search) { go { host.search() } },
        )
        round.forEachIndexed { i, (icon, name, act) ->
            add(Tile(ctx, scene, 48, icon, s(name), "", Tile.Shape.ROUND, act), X + i * 115, 477, 95, 95)
        }
        refresh()
        show.snap(0f)
    }

    private fun add(v: View, x: Int, y: Int, w: Int, h: Int) {
        tiles += v
        place(v, x, y, w, h)
    }

    private fun go(next: () -> Unit) {
        close()
        next()
    }

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            postDelayed(this, 1000)
        }
    }

    private fun refresh() {
        time.text = Clock.now(context)
        val on = Os.store[Prefs.doNotDisturb]
        dnd.update(accent = if (on) 0xffa58bff.toInt() else 0)
        sleep.update(
            title = if (SleepTimer.running) SleepTimer.remaining() else context.getString(R.string.sleep_timer),
            accent = if (SleepTimer.running) 0xff3fc7d6.toInt() else 0,
        )
    }

    private fun powerOff() {
        if (SystemControls.sleep()) close() else needService()
    }

    /** Sleep is only available to the accessibility service, so say so and take the user there. */
    private fun needService() {
        close()
        host.settings("control")
        host.message(context.getString(R.string.need_service))
    }

    private fun toggleDnd() {
        if (SystemControls.toggleDnd(context)) refresh()
        else {
            close()
            if (!SystemControls.requestDnd(context)) host.message(context.getString(R.string.not_supported))
        }
    }

    private fun openAudio() {
        if (SystemControls.volumeFixed(context)) {
            close()
            if (!SystemControls.openSound(context)) host.message(context.getString(R.string.not_supported))
            return
        }
        val bar = VolumeBar(context)
        openDetail(audio, 362, 258, context.getString(R.string.audio)) { p ->
            p.place(bar, 30, 82, 400, 72)
            p.place(PillRow(context, context.getString(R.string.sound_settings), chevron = true) {
                close()
                if (!SystemControls.openSound(context)) host.message(context.getString(R.string.not_supported))
            }, 24, 172, 412, 62)
        }
        bar.requestFocus()
    }

    private fun openSleep() {
        if (!SystemControls.serviceEnabled(context)) return needService()
        val options = listOf(15, 30, 45, 60, 120)
        val rows = ArrayList<PillRow>()
        openDetail(sleep, 247, 82 + (options.size + 1) * 74 + 20, context.getString(R.string.sleep_timer)) { p ->
            options.forEachIndexed { i, m ->
                rows += p.place(PillRow(context, context.getString(R.string.minutes, m)) {
                    SleepTimer.start(m)
                    closeDetail()
                }, 24, 82 + i * 74, 412, 62)
            }
            rows += p.place(PillRow(context, context.getString(R.string.off)) {
                SleepTimer.cancel()
                closeDetail()
            }, 24, 82 + options.size * 74, 412, 62)
        }
        rows.first().requestFocus()
    }

    private var from: View? = null

    private fun openDetail(origin: View, y: Int, h: Int, title: String, build: (GlassPanel) -> Unit) {
        closeDetail()
        from = origin
        val p = GlassPanel(context, scene, 50).apply {
            tint = 0x66181b20
            blur = 20.u
            depth = 36.u
            catchTaps()
        }
        p.place(context.label(title, 28, 650), 34, 30)
        build(p)
        place(p, X - 484, y, 460, h)
        p.pivotX = if (Ui.rtl) 0f else 460.u
        p.pivotY = h.u / 3
        detail = p
        Spring(0f, 0.36f, 0.76f) {
            p.alpha = it.coerceIn(0f, 1f)
            p.scaleX = 0.7f + 0.3f * it
            p.scaleY = 0.7f + 0.3f * it
        }.to(1f)
    }

    private fun closeDetail() {
        val p = detail ?: return
        detail = null
        from?.requestFocus()
        refresh()
        p.descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        Spring(1f, 0.28f, 1f) {
            p.alpha = it.coerceIn(0f, 1f)
            p.scaleX = 0.85f + 0.15f * it
            p.scaleY = 0.85f + 0.15f * it
        }.to(0f) { removeView(p) }
    }

    override fun back(): Boolean {
        if (detail == null) return false
        closeDetail()
        return true
    }

    override fun enter() {
        show.to(1f)
        if (findFocus() == null) power.requestFocus()
        removeCallbacks(ticker)
        postDelayed(ticker, 1000)
    }

    override fun leave(done: () -> Unit) {
        removeCallbacks(ticker)
        show.to(0f, done)
    }

    companion object {
        const val X = 1408
    }
}

/** Hosts Control Center in its own window above other apps. Created by GenAccessibilityService. */
@SuppressLint("ViewConstructor")
class GlobalPanel(ctx: Context, behind: Bitmap?, private val dismiss: Runnable) : FrameLayout(ctx) {
    private val scene = GlassScene(ctx).apply { shown = false }
    private val center: ControlCenter

    init {
        if (behind != null) scene.fill(ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            setImageBitmap(behind)
        })
        fill(scene)
        center = ControlCenter(ctx, scene, object : ControlCenter.Host {
            override fun search() = HomeActivity.open(ctx, "search")
            override fun profiles() = HomeActivity.open(ctx, "profiles")
            override fun settings(section: String) = HomeActivity.open(ctx, "settings/$section")
            override fun message(text: String) = android.widget.Toast.makeText(ctx, text, android.widget.Toast.LENGTH_LONG).show()
        })
        center.close = { dismiss.run() }
        fill(center)
    }

    fun open() = center.enter()
    fun close(done: Runnable) = center.leave { done.run() }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) Touch.use(!e.isFromSource(InputDevice.SOURCE_MOUSE), this)
        return super.dispatchTouchEvent(e)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_BACK && !e.isSystem) Touch.use(false, this)
        if (e.keyCode == KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_UP && !center.back()) dismiss.run()
            return true
        }
        return super.dispatchKeyEvent(e)
    }
}
