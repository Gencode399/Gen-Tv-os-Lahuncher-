package tv.gen.os.settings

import tv.gen.os.core.Ui
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import tv.gen.os.R
import tv.gen.os.core.Pref
import tv.gen.os.core.Toned
import tv.gen.os.core.Spring
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import tv.gen.os.home.Art
import tv.gen.os.home.Apps
import tv.gen.os.home.AppTile
import tv.gen.os.home.Backdrop
import tv.gen.os.core.Motion
import tv.gen.os.core.lerp
import tv.gen.os.core.ui
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.ui.Page
import tv.gen.os.ui.PillList
import tv.gen.os.ui.PillRow
import tv.gen.os.ui.SlideRow
import tv.gen.os.ui.Stage
import tv.gen.os.ui.drawIn
import tv.gen.os.ui.glyph
import tv.gen.os.ui.screenRect
import kotlin.math.roundToInt

/** A settings screen as data. [rows] is evaluated again every time the screen becomes visible. */
class Screen(val title: String, val icon: Int = 0, val note: String = "", val show: Show = Show.ICON, val rows: () -> List<Row>)

/** What stands beside the rows: the screen's glyph or a live sample of what they change. */
enum class Show { ICON, GLASS, ICONS, WALLPAPER, SAVER, CAPTIONS, MEMORY }

sealed interface Row {
    val note: String

    class Header(val title: String) : Row {
        override val note = ""
    }

    class Link(val title: String, val value: String = "", override val note: String = "", val open: () -> Screen) : Row
    class Toggle(val title: String, val pref: Pref<Boolean>, override val note: String = "", val on: Int = R.string.on, val off: Int = R.string.off, val then: () -> Unit = {}) : Row
    class Pick(val title: String, val checked: Boolean, override val note: String = "", val shows: String = "", val act: () -> Unit) : Row
    class Slide(val title: String, val pref: Pref<Int>, val range: IntRange, val step: Int, override val note: String = "", val name: (Int) -> String = { "$it%" }, val then: () -> Unit = {}) : Row
    class Act(val title: String, val value: String = "", override val note: String = "", val destructive: Boolean = false, val chevron: Boolean = false, val act: () -> Unit) : Row
}

/** Two-pane settings: a large glyph and an explanation on the left, capsule rows on the right. */
@SuppressLint("ViewConstructor")
class SettingsPage(stage: Stage, private val screen: Screen) : Page(stage), Toned {
    override val heading get() = screen.title
    override val light = Ui.light
    private val ground = GlassScene(context)
    private val back = Backdrop(context)
    private val art = ArtCard(this)
    private var sample: Sample? = null
    private val note = context.label("", 25, 450, Ui.ink(0.6f, light)).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        setLineSpacing(7.u, 1f)
    }
    private val list = PillList(context).also { it.light = light }
    private val rows = ArrayList<View>()
    private var at = 0

    init {
        clipChildren = false
        back.apply {
            scene = ground
            bright = light
            melt = 1f
            dim = if (light) 0.66f else 0.72f
        }
        back.show("w") { Art.wallpaper(context, Art.current()) }
        ground.fill(back)
        fill(ground)
        place(context.label(screen.title, 54, 700, Ui.ink(0.5f, light)).apply { gravity = Gravity.CENTER_HORIZONTAL }, 260, 56, 1400, 76)
        if (screen.show == Show.ICON) place(art, 255, 235 + Ui.below / 2, 540, 540)
        else sample = Sample(context, screen.show).also { place(it, 170, 220 + Ui.below / 2, 700, 540) }
        place(note, 175, 815 + Ui.below / 2, 700, 220)
        place(list, 1034, 168, 820, 912 + Ui.below)
        build()
    }

    private fun build() {
        rows.clear()
        list.body.removeAllViews()
        for (r in screen.rows()) {
            val v = when (r) {
                is Row.Header -> {
                    list.header(r.title)
                    continue
                }
                is Row.Link -> {
                    lateinit var v: PillRow
                    v = PillRow(context, r.title, r.value, chevron = true) { stage.push(SettingsPage(stage, r.open()), v.screenRect()) }
                    v
                }
                is Row.Toggle -> {
                    lateinit var v: PillRow
                    fun state() = context.getString(if (Os.store[r.pref]) r.on else r.off)
                    v = PillRow(context, r.title, state()) {
                        Os.store[r.pref] = !Os.store[r.pref]
                        r.then()
                        v.value = state()
                        sample?.renew()
                        stage.renew()
                    }
                    v
                }
                is Row.Pick -> PillRow(context, r.title) {
                    r.act()
                    refresh()
                }.apply { checked = r.checked }
                is Row.Slide -> SlideRow(context, r.title, r.range, r.step, Os.store[r.pref], r.name) {
                    Os.store[r.pref] = it
                    r.then()
                    sample?.renew()
                }
                is Row.Act -> PillRow(context, r.title, r.value, r.chevron) { r.act() }.apply { destructive = r.destructive }
            }
            val i = rows.size
            val seen = {
                at = i
                note.text = r.note.ifEmpty { screen.note }
                if (r is Row.Pick && r.shows.isNotEmpty()) sample?.wallpaper(r.shows)
            }
            if (v is PillRow) v.onFocus = seen else (v as SlideRow).onFocus = seen
            rows += v
            list.row(v, if (v is SlideRow) 108 else 66)
        }
        if (screen.note.isNotEmpty()) note.text = screen.note
    }

    override fun fresh() = SettingsPage(stage, screen).also {
        it.at = at
        it.back.adopt(back)
        val y = list.scrollY
        it.list.post { it.list.scrollTo(0, y) }
    }

    /** A row changed something: draw the rows again, or the whole page when its look changed. */
    private fun refresh() {
        sample?.renew()
        if (look != wanted() && stage.isTop(this)) return stage.renew()
        val keep = at
        val y = list.scrollY
        build()
        list.scrollTo(0, y)
        rows.getOrNull(keep.coerceAtMost(rows.size - 1))?.requestFocus()
    }

    /** Only screens that show the state of the system need it, and redrawing the rows costs little. */
    override fun resumed() = refresh()

    private var first = true

    override fun shown() {
        if (first) first = false else build()
    }

    override fun focusFirst() {
        rows.getOrNull(at.coerceAtMost(rows.size - 1))?.requestFocus()
    }

    /** Rounded device-like tile, with the screen's glyph or the Gen TV wordmark. */
    private inner class ArtCard(page: SettingsPage) : View(page.context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val g = context.glyph(if (page.screen.icon == 0) R.drawable.ic_wordmark else page.screen.icon, if (light) 0xff6b6f77.toInt() else 0xff25272b.toInt())
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            p.shader = LinearGradient(0f, 0f, w * 0.4f, h.toFloat(), if (light) 0xffffffff.toInt() else 0xff74787f.toInt(), if (light) 0xffd3d7dd.toInt() else 0xff4b4e54.toInt(), Shader.TileMode.CLAMP)
        }

        override fun onDraw(c: Canvas) {
            c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 118.u, 118.u, p)
            if (screen.icon == 0) {
                val w = width * 0.62f
                val h = w * g.intrinsicHeight / g.intrinsicWidth
                g.setBounds(((width - w) / 2).toInt(), ((height - h) / 2).toInt(), ((width + w) / 2).toInt(), ((height + h) / 2).toInt())
                g.draw(c)
            } else g.drawIn(c, width / 2f - 135.u, height / 2f - 135.u, 270.u)
        }
    }
}

/** Picture beside the rows that shows the current choice at work. */
@SuppressLint("ViewConstructor")
private class Sample(ctx: android.content.Context, private val show: Show) : android.widget.FrameLayout(ctx) {
    private val scene = GlassScene(ctx)
    private val picture = Backdrop(ctx).also { it.scene = scene }
    private val tiles = android.widget.FrameLayout(ctx).apply { clipChildren = false }
    private var lit: AppTile? = null
    private val caption = ctx.label("", 44, 600).apply { gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM }

    init {
        clipChildren = false
        scene.fill(picture)
        val frame = android.widget.FrameLayout(ctx).apply {
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, 60.u)
            }
            clipToOutline = true
        }
        if (show == Show.SAVER) frame.fill(Strips(ctx)) else frame.fill(scene)
        fill(frame)
        when (show) {
            Show.GLASS -> {
                val card = GlassPanel(ctx, scene, 70).apply {
                    tint = white(0.10f)
                    floats = true
                }
                place(card, 60, 210, 580, 180)
                val sweep = Spring(0f, 2.6f, 1f) { card.translationX = it * 34.u }
                fun swing(t: Float) {
                    if (isAttachedToWindow) sweep.to(t) { swing(-t) }
                }
                post { swing(1f) }
            }
            Show.ICONS -> {
                place(GlassPanel(ctx, scene, 58).apply {
                    tint = white(0.13f)
                    blur = 9.u
                }, 24, 292, 652, 196)
                fill(tiles)
            }
            Show.CAPTIONS -> place(caption, 30, 200, 640, 310)
            Show.MEMORY -> {
                place(GlassPanel(ctx, scene, 230).apply {
                    tint = 0x40101216
                    blur = 16.u
                    floats = true
                }, 120, 60, 460, 460)
                place(Gauge(ctx).also { gauge = it }, 120, 60, 460, 460)
            }
            else -> Unit
        }
        renew()
    }

    private var gauge: Gauge? = null

    fun renew() {
        gauge?.read()
        if (show != Show.SAVER) wallpaper(Art.current())
        if (show == Show.CAPTIONS) tv.gen.os.cinema.Captions.current().let {
            it.dress(caption)
            caption.text = it.boxed(context.getString(R.string.caption_sample))
        }
        if (show != Show.ICONS) return
        tiles.removeAllViews()
        val own = listOf(Apps.SETTINGS, Apps.SEARCH, Apps.CINEMA)
        val apps = Os.apps.visible().filter { !it.folder }.sortedBy { it.id in own }.take(3)
        apps.forEachIndexed { i, a ->
            val t = AppTile(context, a, 180.u, 108.u, {}, {})
            t.isFocusable = false
            t.isClickable = false
            tiles.place(t, 56 + i * 204, 336, 180, 170)
            if (i == 1) lit = t
        }
        // The middle one shows the focused state.
        lit?.let { t -> (t.tag as? Spring)?.to(1f) }
    }

    fun wallpaper(id: String) = picture.show("w:$id") { Art.wallpaper(context, id) }

    /** How full the memory of the TV is, as a ring that follows it. */
    private class Gauge(ctx: android.content.Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val big = ctx.label("", 74, 700).paint.apply { textAlign = Paint.Align.CENTER }
        private val small = ctx.label("", 25, 550).paint.apply { textAlign = Paint.Align.CENTER }
        private var free = 0L
        private val used = Spring(0f, 0.8f, 0.8f) { invalidate() }
        private val again = object : Runnable {
            override fun run() {
                read()
                postDelayed(this, 2000)
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            again.run()
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(again)
            super.onDetachedFromWindow()
        }

        fun read() {
            val (f, all) = tv.gen.os.core.Boost.memory()
            free = f
            used.to(1f - f.toFloat() / all.coerceAtLeast(1))
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            val m = width / 2f
            val r = m - 52.u
            val u = used.value.coerceIn(0f, 1f)
            p.strokeWidth = 26.u
            p.color = white(0.18f)
            c.drawArc(m - r, m - r, m + r, m + r, 135f, 270f, false, p)
            p.color = if (u > 0.88f) 0xffff6b5e.toInt() else if (u > 0.76f) 0xffffc247.toInt() else 0xff5fd88f.toInt()
            c.drawArc(m - r, m - r, m + r, m + r, 135f, 270f * u, false, p)
            big.color = -1
            c.drawText("${(u * 100).roundToInt()}%", m, m + 18.u, big)
            small.color = white(0.75f)
            c.drawText(context.getString(R.string.boost_free, tv.gen.os.core.Boost.size(free)), m, m + 62.u, small)
        }
    }

    /** Tall slices of the scenes side by side, like the picture beside Apple's screen saver settings. */
    private class Strips(ctx: android.content.Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val ids = listOf("alpine", "city", "aurora", "dunes", "reef")
        private val art = arrayOfNulls<android.graphics.Bitmap>(ids.size)
        private val grow = Array(ids.size) { i -> Spring(0f, 0.7f, 0.75f) { invalidate() } }

        init {
            ids.forEachIndexed { i, id ->
                Os.async({ Art.picture(ctx, id, 480) }) { r ->
                    art[i] = r.getOrNull()
                    Os.main.postDelayed({ grow[i].to(1f) }, 60L * i)
                }
            }
        }

        override fun onDraw(c: Canvas) {
            c.drawColor(0xff101216.toInt())
            val gap = 10.u
            val w = (width - gap * (ids.size - 1)) / ids.size
            art.forEachIndexed { i, b ->
                if (b == null) return@forEachIndexed
                val t = grow[i].value
                val x = i * (w + gap)
                val h = height * t.coerceIn(0f, 1.1f)
                val y = if (i % 2 == 0) 0f else height - h
                val sw = (b.height * w / height).toInt()
                val sx = ((b.width - sw) * (0.25f + 0.12f * i)).toInt()
                c.drawBitmap(b, android.graphics.Rect(sx, 0, sx + sw, b.height), android.graphics.RectF(x, y, x + w, y + h), p)
            }
        }
    }
}
