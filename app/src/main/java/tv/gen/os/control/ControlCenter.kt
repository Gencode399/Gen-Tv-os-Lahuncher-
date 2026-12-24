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
import tv.gen.os.core.Boost
import tv.gen.os.core.Jelly
import tv.gen.os.core.Motion
import tv.gen.os.core.Os
import tv.gen.os.core.Pref
import tv.gen.os.core.Profile
import tv.gen.os.core.lerp
import tv.gen.os.glass.Glass
import tv.gen.os.glass.Liquid
import tv.gen.os.home.Art
import tv.gen.os.settings.Looks
import tv.gen.os.ui.Shade
import tv.gen.os.ui.SlideRow
import tv.gen.os.ui.lines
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
import tv.gen.os.core.jelly
import tv.gen.os.ui.Avatar
import tv.gen.os.ui.Flow
import tv.gen.os.ui.FlowLayer
import tv.gen.os.ui.FlowHome
import tv.gen.os.ui.Flowing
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
    private val shape: Shape, private val press: () -> Unit,
) : GlassPanel(ctx, scene, radius), Flowing {
    override val corner get() = minOf(radius * scaleX, height * scaleY / 2)

    /** The white of the focus runs from tile to tile in one drop while the liquid draws the glass. */
    override val carried get() = flow?.works == true

    enum class Shape { SQUARE, PILL, ROUND }

    /** Icon colour when the control is on, for example blue Wi-Fi. */
    var accent = 0
    private val big = ctx.label("", 26, 600).paint
    private val face = object : View(ctx) {
        override fun onDraw(c: Canvas) = drawFace(c)
    }
    private val jelly = Jelly(this)
    private val focus = Spring(0f, 0.3f, 0.7f) {
        lit = it.coerceIn(0f, 1f)
        jelly.lift(1f + 0.07f * it, 1f + 0.07f * it)
        translationZ = it.coerceAtLeast(0f) // Below zero it would sink behind the liquid and lose its text.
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
                val lines = if (sub.isNotEmpty()) listOf(title, sub) else if (big.measureText(title) > room) halves(title) else listOf(title)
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

    /** Breaks a long name at the space that leaves the shortest lines. */
    private fun halves(s: String): List<String> = s.indices.filter { s[it] == ' ' }
        .minByOrNull { maxOf(big.measureText(s, 0, it), big.measureText(s, it + 1, s.length)) }
        ?.let { listOf(s.substring(0, it), s.substring(it + 1)) } ?: listOf(s)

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
    private val jelly = Jelly(this, 0.5f)
    private val focus = Spring(0f, 0.3f, 0.7f) {
        jelly.lift(1f + 0.02f * it, 1f + 0.1f * it)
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

/** Round tab in the header. The one that is open is a white disc, as on tvOS. */
@SuppressLint("ViewConstructor")
private class Tab(ctx: Context, name: Int, private val icon: Int, private val avatar: Avatar?, private val open: () -> Unit) : FrameLayout(ctx), Flowing {
    override val corner get() = height * scaleY / 2
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val jelly = Jelly(this)
    private val focus = Spring(0f, 0.3f, 0.7f) {
        jelly.lift(1f + 0.14f * it, 1f + 0.14f * it)
        invalidate()
    }
    private val on = Spring(0f, 0.3f, 1f) { invalidate() }
    private var disc: Flow? = null
    private val glyph = if (icon != 0) ctx.glyph(icon) else null

    init {
        setWillNotDraw(false)
        clipChildren = false
        contentDescription = ctx.getString(name)
        focusable(focus, open)
        val base = onFocusChangeListener
        setOnFocusChangeListener { v, has ->
            base.onFocusChange(v, has)
            // Moving along the header is enough to look into a tab.
            if (has && !Touch.active) open()
        }
        if (avatar != null) place(avatar, 5, 5, 50, 50)
    }

    fun active(v: Boolean, disc: Flow) {
        isSelected = v
        this.disc = disc
        if (v) disc.move(this)
        on.to(if (v) 1f else 0f)
    }

    override fun onDraw(c: Canvas) {
        val a = on.value.coerceIn(0f, 1f)
        val f = focus.value.coerceIn(0f, 1f)
        val r = width / 2f
        p.color = white(if (disc?.works == true) 0.28f * f * (1f - a) else maxOf(a, 0.28f * f))
        if (f > 0.01f) p.setShadowLayer(20.u * f, 0f, 6.u * f, 0x66000000) else p.clearShadowLayer()
        c.drawCircle(r, height / 2f, r, p)
        if (glyph != null) {
            glyph.setTint(mix(-1, 0xff0b0c0e.toInt(), a))
            glyph.drawIn(c, r - 18.u, height / 2f - 18.u, 36.u)
        }
    }
}

/** A person in the profiles tab: large round picture, name below, green tick on the current one. */
@SuppressLint("ViewConstructor")
private class Person(ctx: Context, name: String, avatar: View, private val current: Boolean, locked: Boolean, press: () -> Unit) : FrameLayout(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val jelly = Jelly(this)
    private val tick = ctx.glyph(R.drawable.ic_check)
    private val focus = Spring(0f, 0.32f, 0.7f) {
        jelly.lift(1f + 0.1f * it, 1f + 0.1f * it)
        invalidate()
    }

    init {
        setWillNotDraw(false)
        clipChildren = false
        focusable(focus, press)
        contentDescription = name
        place(avatar, 29, 8, 152, 152)
        val l = place(ctx.label(name, 25, 600).lines(1), 0, 176, 210, 34)
        l.gravity = android.view.Gravity.CENTER_HORIZONTAL
        if (locked) place(View(ctx).apply { background = ctx.glyph(R.drawable.ic_lock_simple_fill, white(0.8f)) }, 30, 132, 26, 26)
    }

    override fun dispatchDraw(c: Canvas) {
        super.dispatchDraw(c)
        val f = focus.value.coerceIn(0f, 1f)
        val x = width / 2f
        if (f > 0f) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = 6.u
            p.color = white(f)
            c.drawCircle(x, 84.u, 84.u, p)
            p.style = Paint.Style.FILL
        }
        if (current) {
            val cx = x + 54.u * Ui.dir
            p.color = 0xff34c759.toInt()
            c.drawCircle(cx, 138.u, 22.u, p)
            tick.drawIn(c, cx - 14.u, 124.u, 28.u)
        }
    }
}

/** Control Center, with the proportions and the tabs of the tvOS panel. All of its glass is one liquid. */
@SuppressLint("ViewConstructor")
class ControlCenter(ctx: Context, private val scene: GlassScene, private val host: Host) : Overlay(ctx), FlowHome {
    interface Host {
        fun search()
        fun profiles()
        fun settings(section: String)
        fun message(text: String)

        /** [p] was picked; the host asks for its PIN when it has one. */
        fun choose(p: Profile)
        fun addProfile()

        /** Something about the look of the interface changed. */
        fun changed()
    }

    private val shade = Shade(ctx, 0f, 0.5f, 0f)
    private val liquid = Liquid(ctx, scene)
    private val light = FlowLayer(ctx, Flow { liquid.works })
    override val drop get() = light.drop

    /** Marks the open tab. It has nothing to do with the focus, so it also works for a finger. */
    private val disc = FlowLayer(ctx, Flow(always = true))

    /** The status pill of the Home Screen: what the panel is made of when it opens and closes. */
    private val seed = GlassPanel(ctx, scene, 30).apply {
        tint = 0x47202329
        blur = 13.u
    }
    private var tiles = ArrayList<View>()
    private val time = ctx.label(Clock.now(ctx), 30, 650, fixed = true)
    private val header = Layer(ctx)
    private val tabs = ArrayList<Tab>()
    private var tab = -1
    private var detail: GlassPanel? = null
    private val fluid = !Motion.reduced && Motion.stretch > 0f

    /** Tiles pour out of the corner as one body of water and come apart. */
    private val show = Spring(0f, 0.5f, if (fluid) 0.7f else 1f) {
        spill(it)
        header.alpha = it.coerceIn(0f, 1f)
        shade.alpha = it.coerceIn(0f, 1f)
        detail?.alpha = it.coerceIn(0f, 1f)
        join(it)
    }

    /** Everything comes out of the status pill and runs back into it. */
    private fun spill(t: Float) {
        val left = if (fluid) (1f - t * 1.25f).coerceIn(0f, 1f) else 0f
        seed.alpha = if (left > 0f) 1f else 0f
        seed.scaleX = left.coerceAtLeast(0.01f)
        seed.scaleY = lerp(0.55f, 1f, left)
        if (!fluid) return pour(tiles, t, 70f, 30f, 16f)
        val px = (Ui.ox + if (Ui.rtl) 1920 - PILL_X else PILL_X).u
        tiles.forEachIndexed { i, v ->
            // The nearest tiles leave first, so the rest is pulled behind them on a string.
            val late = (tiles.size - 1 - i).coerceAtMost(8) * 0.035f
            val k = ((t - late) / (1f - late)).coerceAtLeast(0f)
            val lp = v.layoutParams as LayoutParams
            val x = (if (Ui.rtl) Ui.width.u - lp.rightMargin - lp.width else lp.leftMargin.toFloat()) + lp.width / 2f
            v.translationX = (px - x) * (1f - k)
            v.translationY = (PILL_Y.u - lp.topMargin - lp.height / 2f) * (1f - k)
            v.alpha = (k * 2.2f).coerceIn(0f, 1f)
            val size = lerp(0.24f, 1f, k)
            val j = v.jelly
            if (j != null) j.grow = size else {
                v.scaleX = size
                v.scaleY = size
            }
        }
    }

    private fun pour(list: List<View>, t: Float, dx: Float, dy: Float, more: Float) = list.forEachIndexed { i, v ->
        val k = ((t - i * 0.04f) / (1f - i * 0.04f)).coerceAtLeast(0f)
        v.alpha = k.coerceIn(0f, 1f)
        v.translationX = (1f - k) * dx.u * Ui.dir
        v.translationY = -(1f - k) * (dy + more * i).u
    }

    private fun join(t: Float) {
        liquid.melt = if (fluid) (1f - t).coerceIn(0f, 1f) * 90.u else 0f
        liquid.invalidate()
    }

    private var power: Tile? = null
    private var dnd: Tile? = null
    private var audio: Tile? = null
    private var sleep: Tile? = null

    private fun s(id: Int) = context.getString(id)

    init {
        clipChildren = false
        val p = Os.profiles.current
        fill(shade)
        place(liquid, X - 560, 0, 1072, 1000)
        place(seed, 1640, 56, 224, 60)
        fill(light)
        fill(header)
        header.fill(disc)
        header.place(time, X + 6, 64)
        tabs += Tab(ctx, R.string.control_center, R.drawable.ic_sliders_horizontal_bold, null) { select(0) }
        tabs += Tab(ctx, R.string.appearance, R.drawable.ic_drop_half_fill, null) { select(1) }
        tabs += Tab(ctx, R.string.profiles, 0, Avatar(ctx, p.initial, p.color)) { select(2) }
        tabs.forEachIndexed { i, t -> header.place(t, X + 236 + i * 72, 50, 60, 60) }
        select(0)
        liquid.add(seed)
        show.snap(0f)
    }

    private fun add(v: View, x: Int, y: Int, w: Int, h: Int): View {
        tiles += v
        place(v, x, y, w, h)
        if (v is GlassPanel) liquid.add(v)
        return v
    }

    private fun select(i: Int) {
        if (i == tab) return
        val before = tab
        tab = i
        closeDetail(false)
        tabs.forEachIndexed { k, t -> t.active(k == i, disc.drop) }
        val old = tiles
        tiles = ArrayList()
        liquid.clear()
        power = null
        dnd = null
        audio = null
        sleep = null
        when (i) {
            0 -> general()
            1 -> look()
            else -> people()
        }
        refresh()
        if (before < 0) return
        // The old tiles run off to one side while the new ones flow in from the other.
        val side = if (i > before) 1f else -1f
        old.forEach { it.isFocusable = false }
        Spring(1f, 0.24f, 1f) { k ->
            old.forEach {
                it.alpha = k.coerceIn(0f, 1f)
                it.translationX = -(1f - k) * 90.u * side * Ui.dir
            }
        }.to(0f) { old.forEach { removeView(it) } }
        val now = tiles
        now.forEach { it.jelly?.grow = 1f }
        Spring(0f, 0.44f, if (fluid) 0.72f else 1f) { k ->
            pour(now, k, 120f * side, 0f, 0f)
            join(k)
        }.also { it.snap(0f) }.to(1f)
    }

    // General ------------------------------------------------------------------------------------

    private fun general() {
        val ctx = context
        power = Tile(ctx, scene, 54, R.drawable.ic_power, s(R.string.power_off), "", Tile.Shape.SQUARE, { powerOff() })
        val net = SystemControls.network(ctx)
        val wifi = Tile(ctx, scene, 48, net.first, s(R.string.network), net.second, Tile.Shape.PILL, {
            close()
            if (!SystemControls.openWifi(ctx)) host.message(s(R.string.not_supported))
        })
        if (net.first != R.drawable.ic_wifi_slash_bold) wifi.update(accent = 0xff3dc6ff.toInt())
        dnd = Tile(ctx, scene, 48, R.drawable.ic_moon_fill, s(R.string.dnd), "", Tile.Shape.PILL, { toggleDnd() })
        audio = Tile(ctx, scene, 48, R.drawable.ic_speaker_high_fill, s(R.string.audio), "", Tile.Shape.PILL, { openAudio() })
        sleep = Tile(ctx, scene, 48, R.drawable.ic_timer_bold, s(R.string.sleep_timer), "", Tile.Shape.PILL, { openSleep() })
        add(power!!, X, TOP, 210, 210)
        add(wifi, X + 230, TOP, 210, 95)
        add(dnd!!, X + 230, TOP + 115, 210, 95)
        add(audio!!, X, TOP + 230, 210, 95)
        add(sleep!!, X + 230, TOP + 230, 210, 95)
        val round = listOf(
            Triple(R.drawable.ic_game_controller_fill, R.string.remotes) {
                close()
                if (!SystemControls.openBluetooth(ctx)) host.message(s(R.string.not_supported))
            },
            Triple(R.drawable.ic_person_arms_spread_fill, R.string.accessibility) { go { host.settings("accessibility") } },
            Triple(R.drawable.ic_gear_six_fill, R.string.settings) { go { host.settings("") } },
            Triple(R.drawable.ic_magnifying_glass_bold, R.string.search) { go { host.search() } },
        )
        round.forEachIndexed { i, (icon, name, act) ->
            add(Tile(ctx, scene, 48, icon, s(name), "", Tile.Shape.ROUND, act), X + i * 115, TOP + 345, 95, 95)
        }
        // Memory of the TV, freed with one press. Runs from here above other apps, too.
        val ultra = tv.gen.os.setup.Access.trusted
        lateinit var boost: Tile
        fun free() = ctx.getString(R.string.boost_free, Boost.size(Boost.memory().first))
        boost = Tile(ctx, scene, 48, R.drawable.ic_gauge_fill, s(if (ultra) R.string.boost_ultra else R.string.boost_clean), free(), Tile.Shape.PILL, {
            if (!Boost.working) {
                boost.update(sub = s(R.string.boost_working))
                Boost.clean(ultra) {
                    boost.update(sub = free())
                    host.message(Boost.told(ctx, it))
                }
            }
        })
        add(boost, X, TOP + 460, 440, 95)
        // Only there while something is restricted, like the tab of parental controls on Apple TV.
        if (Os.profiles.current.restricted) add(
            Tile(ctx, scene, 48, R.drawable.ic_lock_simple_fill, s(R.string.restrictions), Os.profiles.current.name, Tile.Shape.PILL, { go { host.settings("restrictions") } }), X, TOP + 575, 440, 95,
        )
    }

    // Look ---------------------------------------------------------------------------------------

    private fun <T : Any> next(p: Pref<T>, of: List<T>) {
        Os.store[p] = of[(of.indexOf(Os.store[p]) + 1) % of.size]
        Os.applyProfile()
        host.changed()
    }

    /** The most visible settings, applied to the Home Screen behind the panel at once. */
    private fun look() {
        val ctx = context
        fun pick(x: Int, y: Int, icon: Int, title: Int, value: () -> Int, change: () -> Unit) {
            lateinit var t: Tile
            t = Tile(ctx, scene, 48, icon, s(title), s(value()), Tile.Shape.PILL, {
                change()
                t.update(sub = s(value()))
            })
            add(t, x, y, 210, 95)
        }
        pick(X, TOP, R.drawable.ic_moon_stars_fill, R.string.theme, { Looks.theme(Os.store[Prefs.theme]) }) { next(Prefs.theme, listOf("dark", "light", "auto")) }
        pick(X + 230, TOP, R.drawable.ic_image_fill, R.string.wallpaper, { Art.NAMES[Art.current()] ?: R.string.wall_alpine }) {
            val now = Art.current()
            Os.store[Prefs.wallShuffle] = "off"
            Os.store[Prefs.wallpaper] = Art.WALLPAPERS[(Art.WALLPAPERS.indexOf(now) + 1) % Art.WALLPAPERS.size]
        }
        pick(X, TOP + 115, R.drawable.ic_squares_four_fill, R.string.icons, { Looks.icon(Os.store[Prefs.iconStyle]) }) { next(Prefs.iconStyle, listOf("color", "dark", "clear", "tinted")) }
        pick(X + 230, TOP + 115, R.drawable.ic_waves_fill, R.string.motion, { Looks.motion(Os.store[Prefs.motion]) }) { next(Prefs.motion, listOf("calm", "fluid", "playful")) }
        // The sliders lie on one sheet of glass.
        add(GlassPanel(ctx, scene, 54).apply {
            tint = 0x47202329
            blur = 13.u
            catchTaps()
        }, X - 14, TOP + 224, 468, 338)
        add(SlideRow(ctx, s(R.string.glass), 0..100, 5, Os.store[Prefs.glassOpacity], { "$it%" }, ctx.glyph(R.drawable.ic_drop_half_fill)) {
            Os.store[Prefs.glassOpacity] = it
            Glass.configure()
        }, X, TOP + 238, 440, 104)
        add(SlideRow(ctx, s(R.string.text_size), 0..Ui.TEXT.size - 1, 1, Os.store[Prefs.textSize], { "${it + 1}" }, ctx.glyph(R.drawable.ic_text_aa_bold)) {
            Os.store[Prefs.textSize] = it
            Os.applyProfile()
            host.changed()
        }, X, TOP + 354, 440, 104)
        add(PillRow(ctx, s(R.string.more_looks), chevron = true) { go { host.settings("look") } }, X, TOP + 470, 440, 76)
    }

    // Profiles -----------------------------------------------------------------------------------

    private fun people() {
        val ctx = context
        val all = Os.profiles.all
        val current = Os.profiles.current.id
        all.forEachIndexed { i, p ->
            add(Person(ctx, p.name, Avatar(ctx, p.initial, p.color), p.id == current, p.locked) {
                close()
                if (p.id != current) host.choose(p)
            }, X + i % 2 * 230, TOP + i / 2 * 232, 210, 220)
        }
        if (all.size >= 6) return
        val i = all.size
        val plus = object : View(ctx) {
            val g = ctx.glyph(R.drawable.ic_plus, white(0.9f))
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = white(0.2f) }
            override fun onDraw(c: Canvas) {
                c.drawCircle(width / 2f, height / 2f, width / 2f, p)
                g.drawIn(c, width / 2f - 28.u, height / 2f - 28.u, 56.u)
            }
        }
        add(Person(ctx, s(R.string.add_profile), plus, false, false) { go { host.addProfile() } }, X + i % 2 * 230, TOP + i / 2 * 232, 210, 220)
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
        dnd?.update(accent = if (on) 0xffa58bff.toInt() else 0)
        sleep?.update(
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
        openDetail(audio!!, TOP + 230, 258, context.getString(R.string.audio)) { p ->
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
        openDetail(sleep!!, TOP + 115, 82 + (options.size + 1) * 74 + 20, context.getString(R.string.sleep_timer)) { p ->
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

    /**
     * Pulls a panel out of its tile. It begins with the tile's own shape, stays joined to it by a
     * neck of glass on the way out, and tears off when it arrives.
     */
    private fun openDetail(origin: View, y: Int, h: Int, title: String, build: (FrameLayout) -> Unit) {
        closeDetail()
        from = origin
        val p = GlassPanel(context, scene, 50).apply {
            tint = 0x66181b20
            blur = 20.u
            depth = 36.u
            catchTaps()
        }
        val body = FrameLayout(context).apply {
            clipChildren = false
            background = Flow()
        }
        body.place(context.label(title, 28, 650), 34, 30)
        build(body)
        p.fill(body)
        place(p, X - 484, y, 460, h)
        liquid.add(p)
        detail = p
        flow(p, origin, 0f, 1f) {}
    }

    private fun flow(p: GlassPanel, origin: View, a: Float, b: Float, done: () -> Unit) {
        val lp = p.layoutParams as LayoutParams
        val w = lp.width.toFloat()
        val h = lp.height.toFloat()
        p.pivotX = w / 2
        p.pivotY = h / 2
        val ol = origin.layoutParams as LayoutParams
        fun left(l: LayoutParams) = if (Ui.rtl) width - l.rightMargin - l.width else l.leftMargin
        // Centre to centre, from the layout itself: the panel has not been laid out yet.
        val dx = left(ol) + ol.width / 2f - (left(lp) + w / 2)
        val dy = ol.topMargin + ol.height / 2f - (lp.topMargin + h / 2)
        val out = b > a
        var tx = a
        val across = Spring(a, if (out) 0.4f else 0.3f, if (fluid && out) 0.7f else 1f) { tx = it }
        val grow = Spring(a, if (out) 0.52f else 0.32f, if (fluid && out) 0.68f else 1f) { t ->
            p.translationX = dx * (1f - tx)
            p.scaleX = lerp(ol.width / w, 1f, tx).coerceAtLeast(0.05f)
            p.translationY = dy * (1f - t)
            p.scaleY = lerp(ol.height / h, 1f, t).coerceAtLeast(0.05f)
            p.alpha = if (Motion.reduced) t.coerceIn(0f, 1f) else (t * 6f).coerceIn(0f, 1f)
            for (i in 0 until p.childCount) p.getChildAt(i).alpha = ((t - 0.45f) * 2.4f).coerceIn(0f, 1f)
            join(minOf(tx, t) * 0.4f + 0.6f * minOf(tx, t) * minOf(tx, t))
        }
        across.snap(a)
        grow.snap(a)
        across.to(b)
        grow.to(b, done)
    }

    private fun closeDetail(focus: Boolean = true) {
        val p = detail ?: return
        detail = null
        val origin = from
        if (focus) origin?.requestFocus()
        refresh()
        p.descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        if (origin == null || !focus) return removeView(p)
        flow(p, origin, 1f, 0f) {
            liquid.remove(p)
            removeView(p)
        }
    }

    override fun back(): Boolean {
        if (detail == null) return false
        closeDetail()
        return true
    }

    override fun enter() {
        show.to(1f)
        if (findFocus() == null) tiles.firstOrNull()?.requestFocus()
        removeCallbacks(ticker)
        postDelayed(ticker, 1000)
    }

    /** From the tabs, down always enters the panel at its first tile. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && header.hasFocus()) {
            if (e.action == KeyEvent.ACTION_DOWN) tiles.firstOrNull()?.requestFocus()
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    override fun leave(done: () -> Unit) {
        removeCallbacks(ticker)
        liquid.add(seed) // Tabs may have taken it out.
        show.to(0f, done)
    }

    companion object {
        const val X = 1408
        const val TOP = 136
        private const val PILL_X = 1752
        private const val PILL_Y = 86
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
            override fun choose(p: Profile) = HomeActivity.open(ctx, "profile:${p.id}")
            override fun addProfile() = HomeActivity.open(ctx, "profiles")
            override fun changed() = HomeActivity.changed()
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
        Motion.towards(e)
        if (e.keyCode == KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_UP && !center.back()) dismiss.run()
            return true
        }
        return super.dispatchKeyEvent(e)
    }
}
