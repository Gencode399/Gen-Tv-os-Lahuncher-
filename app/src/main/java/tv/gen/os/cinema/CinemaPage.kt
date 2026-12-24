package tv.gen.os.cinema

import android.net.Uri
import android.content.Intent
import kotlin.math.roundToInt
import kotlin.math.ceil
import android.view.MotionEvent
import tv.gen.os.ui.Drag
import tv.gen.os.core.Touch
import tv.gen.os.core.Layer
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.StaticLayout
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import tv.gen.os.core.Ui
import tv.gen.os.R
import tv.gen.os.core.Jelly
import tv.gen.os.core.Motion
import tv.gen.os.core.lerp
import tv.gen.os.core.Core
import tv.gen.os.core.Os
import tv.gen.os.core.Spring
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import tv.gen.os.ui.Avatar
import tv.gen.os.ui.Clock
import tv.gen.os.ui.drawIn
import tv.gen.os.ui.glyph
import tv.gen.os.home.Art
import tv.gen.os.home.Backdrop
import tv.gen.os.system.PairServer
import tv.gen.os.ui.Page
import tv.gen.os.ui.PillList
import tv.gen.os.ui.PillRow
import tv.gen.os.ui.den
import tv.gen.os.ui.QrView
import tv.gen.os.ui.Shade
import tv.gen.os.ui.Stage
import tv.gen.os.ui.StatusPill
import tv.gen.os.core.jelly
import tv.gen.os.ui.catchTaps
import tv.gen.os.ui.focusable
import tv.gen.os.ui.lines

/** Vertical poster in the tvOS 26 style. */
@SuppressLint("ViewConstructor")
internal class Poster(ctx: Context, val title: Title, private val rank: Int = 0, private val part: Float = 0f, open: () -> Unit) : View(ctx) {
    private val art = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xff24272d.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = ctx.label("", 24, 600).paint.apply { color = white(0.85f) }

    /** The name of a title whose picture is missing or still on its way. */
    private val named by lazy(LazyThreadSafetyMode.NONE) {
        StaticLayout.Builder.obtain(title.name, 0, title.name.length, text, (W.u - 36.u).toInt()).setMaxLines(4).setEllipsize(TextUtils.TruncateAt.END).build()
    }
    private val box = RectF()
    private var ready = false
    private val jelly = Jelly(this)
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99101216.toInt() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1 }
    private val number = if (rank > 0) ctx.label("", 150, 850).paint else null
    private val focus = Spring(0f, 0.32f, 0.72f) {
        jelly.lift(1f + 0.1f * it, 1f + 0.1f * it)
        translationZ = it.coerceAtLeast(0f) // Below zero it would sink behind the liquid and lose its text.
        invalidate()
    }

    init {
        focusable(focus, open)
        outlineProvider = null
        contentDescription = title.name
    }

    /** Only posters on or next to the screen hold their picture: hundreds of them would fill a small TV's memory. */
    var near = false
        set(v) {
            if (v == field) return
            field = v
            if (v) Images.into(title.poster, W) { if (near) show(it) } else {
                art.shader = null
                ready = false
                invalidate()
            }
        }

    private fun show(b: Bitmap) {
        val k = maxOf(W.u / b.width, H.u / b.height)
        art.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setScale(k, k)
                postTranslate((W.u - b.width * k) / 2, (H.u - b.height * k) / 2)
            })
        }
        ready = true
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val f = focus.value.coerceIn(0f, 1f)
        box.set(0f, 0f, width.toFloat(), height.toFloat())
        base.setShadowLayer((8 + 26 * f).u, 0f, (4 + 16 * f).u, 0x66000000)
        c.drawRoundRect(box, 24.u, 24.u, base)
        if (ready) c.drawRoundRect(box, 24.u, 24.u, art)
        else {
            c.save()
            c.translate(18.u, 20.u)
            named.draw(c)
            c.restore()
        }
        number?.let { n ->
            // Top 10: a large numeral stands in the lower corner of the poster.
            n.textSize = 150.u
            n.shader = LinearGradient(0f, height - 130.u, 0f, height.toFloat(), -1, white(0.55f), Shader.TileMode.CLAMP)
            n.setShadowLayer(18.u, 0f, 4.u, 0xcc000000.toInt())
            val s = rank.toString()
            c.drawText(s, if (Ui.rtl) width - n.measureText(s) - 14.u else 14.u, height - 20.u, n)
        }
        if (part > 0f) {
            // How far it was watched.
            val y = height - 20.u
            c.drawRoundRect(18.u, y - 7.u, width - 18.u, y + 7.u, 7.u, 7.u, track)
            c.drawRoundRect(18.u, y - 7.u, 18.u + (width - 36.u) * part.coerceAtLeast(0.06f), y + 7.u, 7.u, 7.u, line)
        }
        edge.strokeWidth = 1.6f.u
        edge.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), white(0.24f + 0.5f * f), white(0.05f + 0.2f * f), Shader.TileMode.CLAMP)
        box.inset(edge.strokeWidth / 2, edge.strokeWidth / 2)
        c.drawRoundRect(box, 23.u, 23.u, edge)
    }

    companion object {
        const val W = 214
        const val H = 321
    }
}

/** Gen Cinema's home: the focused title fills the top, catalogs scroll below it. */
@SuppressLint("ViewConstructor")
class CinemaPage(stage: Stage) : Page(stage) {
    private class Shelf(val name: String, val head: View, val strip: FrameLayout, val posters: List<Poster>) {
        var at = 0
        val slide = Spring(0f, 0.42f, 0.92f) {
            strip.translationX = -it * Ui.dir
            window()
        }
        private var shown = false
        private var first = -1

        fun near(on: Boolean) {
            if (on == shown) return
            shown = on
            first = -1
            window()
        }

        private fun window() {
            val from = (slide.value / STEP.u).toInt() - 2
            if (first == from && shown) return
            first = from
            val until = from + (Ui.width / STEP).toInt() + 5
            posters.forEachIndexed { i, p -> p.near = shown && i in from..until }
        }
    }

    private val ground = GlassScene(context)
    private val backdrop = Backdrop(context).also {
        it.scene = ground
        it.dim = 0.25f
    }
    override val pill = StatusPill(context, ground) { stage.openControl() }.apply { isFocusable = false }
    private val name = context.label("", 66, 750).lines(1)
    private val facts = context.label("", 26, 600, white(0.75f))
    private val story = context.label("", 27, 450, white(0.85f)).lines(3).apply { setLineSpacing(6.u, 1f) }
    private val body = Layer(context)
    private val status = context.label(context.getString(R.string.loading), 30, 550, white(0.6f)).apply { gravity = Gravity.CENTER }
    private val shelves = ArrayList<Shelf>()
    private var row = 0
    private var loadedFor = ""
    private val scroll = Spring(0f, 0.5f, 0.95f) {
        body.translationY = -it
        shelves.forEachIndexed { i, s ->
            // Shelves above the current one fade away instead of running over the title.
            val y = i * PITCH.u - it
            val a = (1f + y / 160.u).coerceIn(0f, 1f)
            s.head.alpha = a
            s.strip.alpha = a
            s.near(y > -PITCH.u * 1.2f && y < Ui.height.u)
        }
    }
    private val open = PillRow(context, context.getString(R.string.cinema_connect), centered = true) { stage.openSettings("cinema") }
    private val apply: Runnable = Runnable {
        val t = current()?.title ?: return@Runnable
        name.text = t.name
        facts.text = t.facts
        story.text = t.description
        if (t.background.isNotEmpty()) backdrop.show(t.id) { Art.of(t.id, Images.load(t.background, Art.wide)) }
    }

    // Sidebar ------------------------------------------------------------------------------------

    private var refs: List<CatalogRef> = emptyList()
    private var results: Array<List<Title>?> = emptyArray()

    /** What the sidebar narrows the shelves to: "" = everything, a type, or an add-on's address. */
    private var part = ""

    private fun shows(c: CatalogRef) = part.isEmpty() || c.type == part || c.addon.url == part

    private val side: Side = Side()
    private val capsule: Capsule = Capsule(context, ground) { side.open() }

    /** The collapsed sidebar: a small piece of glass with an arrow and the name of this place. */
    private class Capsule(ctx: Context, scene: GlassScene, open: () -> Unit) : GlassPanel(ctx, scene, 32) {
        private val t = ctx.label("", 28, 650, fixed = true).paint.apply { color = -1 }
        private val arrow = ctx.glyph(R.drawable.ic_caret_right)
        private var icon = ctx.glyph(R.drawable.ic_house_simple_fill)
        var text = ctx.getString(R.string.home)
            private set
        val wide get() = (112.u + t.measureText(text) + 30.u).coerceAtMost(520.u)

        init {
            tint = 0x33000000
            blur = 12.u
            depth = 16.u
            isSoundEffectsEnabled = false
            setOnClickListener { open() }
            isFocusable = false
            contentDescription = ctx.getString(R.string.sidebar)
        }

        fun name(text: String, icon: Int) {
            this.text = text
            this.icon = context.glyph(icon)
            layoutParams = layoutParams?.also { it.width = wide.roundToInt() }
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val mid = height / 2f
            canvas.save()
            if (!Ui.rtl) canvas.scale(-1f, 1f, 30.u, 0f)
            arrow.setTint(white(0.6f))
            arrow.drawIn(canvas, if (Ui.rtl) width - 42.u else 18.u, mid - 12.u, 24.u)
            canvas.restore()
            icon.drawIn(canvas, if (Ui.rtl) width - 88.u else 54.u, mid - 17.u, 34.u)
            canvas.drawText(text, if (Ui.rtl) width - 102.u - t.measureText(text) else 102.u, mid - (t.ascent() + t.descent()) / 2, t)
        }
    }

    /** Places of the cinema on a floating sheet of dark glass that swells out of the capsule. */
    private inner class Side {
        private val card = GlassPanel(context, ground, 56).apply {
            tint = 0x8c14161a.toInt()
            blur = 30.u
            depth = 40.u
            floats = true
            visibility = INVISIBLE
        }
        private val time = context.label("", 27, 600, white(0.6f), fixed = true)
        private val list = PillList(context)
        private var chosen: PillRow? = null
        private val fluid = !Motion.reduced && Motion.stretch > 0f
        var shown = false
            private set
        private var tx = 0f
        private val across = Spring(0f, 0.36f, if (fluid) 0.72f else 1f) { tx = it }
        private val down = Spring(0f, 0.5f, if (fluid) 0.7f else 1f) { t ->
            card.scaleX = lerp(capsule.width / WIDE.u, 1f, tx).coerceAtLeast(0.05f)
            card.scaleY = lerp(64f / TALL, 1f, t).coerceAtLeast(0.03f)
            card.alpha = (t * 5f).coerceIn(0f, 1f)
            capsule.alpha = 1f - (t * 4f).coerceIn(0f, 1f)
            card.visibility = if (t > 0.01f || shown) VISIBLE else INVISIBLE
            for (i in 0 until card.childCount) card.getChildAt(i).alpha = ((t - 0.4f) * 2.2f).coerceIn(0f, 1f)
            // The shelves step aside a little.
            val push = t.coerceIn(0f, 1.1f)
            for (v in listOf(body, name, facts, story)) {
                v.translationX = push * 130.u * Ui.dir
                if (v !== body) v.alpha = 1f - 0.75f * push.coerceIn(0f, 1f)
            }
            body.alpha = 1f - 0.45f * push.coerceIn(0f, 1f)
        }

        /** On touchscreens the round back button comes first. */
        private val lead = if (Touch.active) 62 else 0

        fun attach() {
            place(capsule, 48 + lead, 34, capsule.wide / Ui.scale, 64)
            place(card, 40 + lead, 28, WIDE, TALL + Ui.below)
            card.pivotX = if (Ui.rtl) WIDE.u else 0f
            card.pivotY = 0f
            val p = Os.profiles.current
            card.place(Avatar(context, p.initial, p.color), 34, 30, 60, 60)
            card.place(context.label(p.name, 29, 650).lines(1), 110, 42, 190, 40)
            card.place(time, 312, 44, 100, 40).gravity = Gravity.END
            card.place(list, 6, 112, WIDE - 12, TALL - 130 + Ui.below)
            card.catchTaps()
        }

        private fun row(name: String, icon: Int, key: String) {
            val r = PillRow(context, name, icon = context.glyph(icon)) {
                part = key
                capsule.name(name, icon)
                close()
                row = 0
                if (refs.isNotEmpty()) show(refs, results)
            }
            if (key == part) {
                r.checked = true
                chosen = r
            }
            list.row(r, 64, 8)
        }

        private fun fill() {
            list.body.removeAllViews()
            chosen = null
            row(context.getString(R.string.home), R.drawable.ic_house_simple_fill, "")
            row(context.getString(R.string.movies), R.drawable.ic_film_slate_fill, "movie")
            row(context.getString(R.string.series), R.drawable.ic_television_simple_fill, "series")
            val from = refs.map { it.addon }.filter { it.url != Nuvio.ADDRESS }.distinctBy { it.url }
            if (from.isNotEmpty()) list.header(context.getString(R.string.channels))
            from.forEach { row(it.name, R.drawable.ic_puzzle_piece_fill, it.url) }
            list.row(PillRow(context, context.getString(R.string.add_addon), icon = context.glyph(R.drawable.ic_plus)) {
                close()
                stage.push(LinkPage(stage, LinkPage.Mode.ADDON))
            }, 64, 8)
            list.row(PillRow(context, context.getString(R.string.settings), icon = context.glyph(R.drawable.ic_gear_six_fill)) {
                close()
                stage.openSettings("cinema")
            }, 64, 8)
        }

        fun open() {
            if (shown) return
            shown = true
            time.text = Clock.now(context)
            fill()
            body.descendantFocusability = FOCUS_BLOCK_DESCENDANTS
            this@CinemaPage.open.isFocusable = false
            across.to(1f)
            down.to(1f)
            Os.sounds.move()
            chosen?.requestFocus()
        }

        fun close() {
            if (!shown) return
            shown = false
            body.descendantFocusability = FOCUS_AFTER_DESCENDANTS
            this@CinemaPage.open.isFocusable = true
            this@CinemaPage.focusFirst()
            across.to(0f)
            down.to(0f)
        }

        fun covers(e: MotionEvent) = shown && if (Ui.rtl) e.x > width - (WIDE + 40 + lead + Ui.ox).u else e.x < (WIDE + 40 + lead + Ui.ox).u
    }

    init {
        clipChildren = false
        ground.fill(backdrop)
        fill(ground)
        fill(Shade(context, 0.8f, 0f, 0.9f))
        place(name, 96, 110, 1200, 90)
        place(facts, 98, 214, 1200, 40)
        place(story, 98, 264, 900, 140)
        addView(body, LayoutParams(-1, -1).apply { topMargin = TOP.ui })
        place(status, 360, 640, 1200, 100)
        place(open, 730, 760, 460, 72)
        place(pill, 1640, 56, 224, 60)
        open.visibility = INVISIBLE
        side.attach()
        load()
        Nuvio.syncIfOld { if (it?.isSuccess == true && stage.isTop(this)) shown() }
        Accounts.sync { if (it && stage.isTop(this)) shown() }
        // The internet came back while this page said that it was gone.
        Core.hear(this, Core.Signal.NETWORK) { if (Os.online && shelves.isEmpty()) load() }
    }

    private fun load() {
        Cinema.prepare { r ->
            if (r.isFailure) return@prepare problem()
            loadedFor = Cinema.signature()
            part = ""
            capsule.name(context.getString(R.string.home), R.drawable.ic_house_simple_fill)
            val refs = Cinema.shelves(r.getOrThrow(), context.getString(R.string.keep_watching), context.getString(R.string.my_library))
            if (refs.isEmpty()) return@prepare problem(R.string.cinema_empty)
            var left = refs.size
            val results = arrayOfNulls<List<Title>>(refs.size)
            refs.forEachIndexed { i, c ->
                Os.async({ Cinema.catalog(c).take(30) }) { list ->
                    results[i] = list.getOrNull()
                    left--
                    // Keep catalog order stable no matter which request finishes first.
                    if (shelves.isEmpty() && results[0]?.isNotEmpty() == true || left == 0) show(refs, results)
                }
            }
        }
    }

    private fun problem(text: Int = R.string.cinema_offline) {
        status.text = context.getString(text)
        open.visibility = VISIBLE
        if (stage.isTop(this)) open.requestFocus()
    }

    private fun show(refs: List<CatalogRef>, results: Array<List<Title>?>) {
        this.refs = refs
        this.results = results
        val keepRow = row
        val keepAt = shelves.map { it.at }
        shelves.clear()
        body.removeAllViews()
        val parts = History.open().associate { it.content to it.part }
        refs.forEachIndexed { i, c ->
            if (!shows(c)) return@forEachIndexed
            val titles = results[i]?.takeIf { it.isNotEmpty() } ?: return@forEachIndexed
            val kind = when (c.type) {
                "movie" -> context.getString(R.string.movies)
                "series" -> context.getString(R.string.series)
                else -> c.type
            }
            val y = shelves.size * PITCH
            val heading = listOf(c.name, kind).filter { it.isNotEmpty() }.joinToString("  ·  ")
            val head = body.place(context.label(heading, 30, 650), 96, y)
            // As wide as its posters: scrolled ones only receive touches inside the strip.
            val strip = Layer(context)
            body.addView(strip, LayoutParams(maxOf(Ui.width, Ui.ox + 192 + titles.size * STEP).ui, Poster.H.ui, if (Ui.rtl) Gravity.RIGHT else Gravity.LEFT).apply { topMargin = (y + 56).ui })
            val index = shelves.size
            val posters = titles.mapIndexed { k, t ->
                Poster(context, t, if (c.id == "top" && k < 10) k + 1 else 0, if (c.id == "going") parts[t.id] ?: 0f else 0f) {
                    row = index
                    shelves.getOrNull(index)?.at = k
                    stage.push(DetailPage(stage, t))
                }
            }
            posters.forEachIndexed { k, p -> strip.place(p, 96 + k * STEP, 0, Poster.W, Poster.H) }
            shelves += Shelf(c.name, head, strip, posters).apply { at = keepAt.getOrElse(shelves.size) { 0 }.coerceIn(posters.indices) }
        }
        if (shelves.isEmpty()) return problem(if (part.isEmpty()) R.string.cinema_offline else R.string.cinema_empty)
        body.layoutParams = body.layoutParams.apply { height = maxOf(shelves.size * PITCH, Ui.height.toInt()).ui }
        status.visibility = INVISIBLE
        open.visibility = INVISIBLE
        shelves.first().posters.map { it.title }.let { Cinema.offerHero(it) }
        row = keepRow.coerceIn(shelves.indices)
        if (stage.isTop(this) && !stage.hasOverlay) select() else apply.run()
        scroll.snap(row * PITCH.u)
    }

    // Touch --------------------------------------------------------------------------------------

    private var under: Shelf? = null

    private val rows = Drag(context, true, { by -> scroll.snap(Drag.pull(scroll.value, by, ((shelves.size - 1) * PITCH).u)) }) { v ->
        row = ((scroll.value + v * 0.18f) / PITCH.u).roundToInt().coerceIn(shelves.indices)
        scroll.fling(row * PITCH.u, v)
        apply.run()
    }

    private fun farthest(s: Shelf) = (2 * Ui.ox + 192 + s.posters.size * STEP - (STEP - Poster.W) - Ui.width).coerceAtLeast(0f).u

    private val across = Drag(context, false, { by ->
        under?.let { it.slide.snap(Drag.pull(it.slide.value, by * Ui.dir, farthest(it))) }
    }) { v ->
        under?.let { s ->
            val rest = (s.slide.value + v * Ui.dir * 0.25f).coerceIn(0f, farthest(s))
            s.slide.fling(rest, v * Ui.dir)
            // The first poster that is fully visible fills the top of the page.
            s.at = ceil(rest / STEP.u - 0.2f).toInt().coerceIn(s.posters.indices)
            if (s === shelves.getOrNull(row)) apply.run()
        }
    }

    private fun drag(e: MotionEvent): Boolean {
        if (side.shown) {
            if (side.covers(e)) return false
            if (e.actionMasked == MotionEvent.ACTION_DOWN) side.close()
            return true
        }
        if (shelves.isEmpty()) return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            val y = (e.y - TOP.u + scroll.value) / PITCH.u
            under = if (y < 0) null else shelves.getOrNull(y.toInt())
        }
        // Whichever direction the finger takes first wins.
        val a = !across.dragging && rows.feed(e)
        val b = !rows.dragging && across.feed(e)
        // Rows that faded out behind the title are still there, but must not be tapped.
        val faded = e.actionMasked == MotionEvent.ACTION_DOWN && e.y < (TOP + 30).u &&
            !(e.y < pill.bottom && e.x >= pill.left && e.x <= pill.right) &&
            !(e.y < capsule.bottom && e.x >= capsule.left && e.x <= capsule.right)
        return a || b || faded
    }

    override fun onInterceptTouchEvent(e: MotionEvent) = drag(e)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        drag(e)
        return true
    }

    private fun current() = shelves.getOrNull(row)?.let { it.posters[it.at] }

    private fun select() {
        val s = shelves.getOrNull(row) ?: return
        s.posters[s.at].requestFocus()
        s.slide.to((maxOf(0, s.at - 1) * STEP).u)
        scroll.to(row * PITCH.u)
        removeCallbacks(apply)
        postDelayed(apply, 180)
    }

    override fun focusFirst() {
        if (shelves.isEmpty()) {
            isFocusableInTouchMode = true
            if (open.visibility == VISIBLE) open.requestFocus() else requestFocus()
        } else select()
    }

    override fun shown() {
        // Add-ons may have changed in Settings or on the link screen.
        val now = Cinema.signature()
        if (loadedFor.isNotEmpty() && now != loadedFor) {
            shelves.clear()
            body.removeAllViews()
            row = 0
            status.text = context.getString(R.string.loading)
            status.visibility = VISIBLE
            open.visibility = INVISIBLE
            if (stage.isTop(this)) focusFirst()
            load()
        }
    }

    override fun gone() {
        Core.deaf(this)
        removeCallbacks(apply)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val inward = if (Ui.rtl) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        val outward = if (Ui.rtl) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        if (side.shown) {
            if (e.keyCode == inward) {
                if (e.action == KeyEvent.ACTION_DOWN) side.close()
                return true
            }
            return super.dispatchKeyEvent(e)
        }
        // Left of the first poster lies the sidebar.
        if (e.keyCode == outward && e.repeatCount == 0 && (shelves.isEmpty() || shelves[row].at == 0)) {
            if (e.action == KeyEvent.ACTION_DOWN) side.open()
            return true
        }
        if (shelves.isEmpty()) return super.dispatchKeyEvent(e)
        val s = shelves[row]
        val moved = when (e.keyCode) {
            if (Ui.rtl) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT -> if (s.at > 0) { { s.at-- } } else null
            if (Ui.rtl) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT -> if (s.at < s.posters.size - 1) { { s.at++ } } else null
            KeyEvent.KEYCODE_DPAD_UP -> if (row > 0) { { row-- } } else null
            KeyEvent.KEYCODE_DPAD_DOWN -> if (row < shelves.size - 1) { { row++ } } else null
            else -> return super.dispatchKeyEvent(e)
        }
        if (e.action == KeyEvent.ACTION_DOWN && moved != null) {
            moved()
            select()
        } else if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) findFocus()?.jelly?.bump(Motion.towardsX, Motion.towardsY)
        return true
    }

    override fun back(): Boolean {
        if (side.shown) {
            side.close()
            return true
        }
        val s = shelves.getOrNull(row) ?: return false
        if (Touch.active) return false // The finger scrolls back by itself.
        if (row == 0 && s.at == 0) return false
        if (s.at > 0) s.at = 0 else row = 0
        select()
        return true
    }

    companion object {
        const val TOP = 452
        const val PITCH = 436
        const val STEP = 246
        const val WIDE = 440
        const val TALL = 1024
    }
}

/** A film with its sources, a series with its episodes, or one episode with its sources. */
@SuppressLint("ViewConstructor")
class DetailPage(
    stage: Stage, private val title: Title, private val episode: Episode? = null,
    /** Starts by itself with the first source of this add-on, or with any other when it has none. */
    private var auto: String? = null,
) : Page(stage) {
    private val ground = GlassScene(context)
    private val list = PillList(context)
    private val name = context.label(title.name, 62, 750).lines(2).apply { gravity = Gravity.BOTTOM }
    private val facts = context.label(title.facts, 27, 600, white(0.75f)).lines(2)
    private val story = context.label(episode?.overview ?: title.description, 27, 450, white(0.85f)).lines(9).apply { setLineSpacing(8.u, 1f) }
    private val rows = ArrayList<PillRow>()
    private val state = context.label("", 25, 550, white(0.6f)).lines(2)
    private var search: Plugins.Search? = null
    private var extra: List<Subtitle> = emptyList()
    private var closed = false

    init {
        clipChildren = false
        val back = Backdrop(context).apply {
            scene = ground
            dim = 0.3f
        }
        if (title.background.isNotEmpty()) back.show(title.id) { Art.of(title.id, Images.load(title.background, Art.wide)) }
        ground.fill(back)
        fill(ground)
        fill(Shade(context, 0.75f, 0.8f, 0.5f))
        place(name, 110, 180, 800, 165)
        place(facts, 112, 360, 800, 80)
        place(story, 112, 440, 800, 420)
        place(state, 112, 900, 800, 80)
        place(list, 1010, 120, 850, 960 + Ui.below)
        if (episode != null) facts.text = "${label(episode)}  ${episode.name}"
        loading()
        if (episode != null) loadSources(Watch(title, episode))
        else Os.async({ Cinema.details(title) }) { r ->
            if (closed) return@async
            val t = r.getOrNull() ?: title
            facts.text = t.facts
            if (t.description.isNotEmpty()) story.text = t.description
            if (t.episodes.isNotEmpty() && t.type != "movie") episodes(t)
            else loadSources(Watch(t, null))
        }
    }

    private fun label(e: Episode) = context.getString(R.string.episode_short, e.season, e.number)

    private fun loading() {
        list.body.removeAllViews()
        rows.clear()
        list.header(context.getString(R.string.loading))
    }

    private fun add(r: PillRow) {
        rows += r
        list.row(r)
    }

    private fun episodes(t: Title) {
        list.body.removeAllViews()
        rows.clear()
        // Go on where the series was left, or with the next episode once that one was finished.
        History.all().firstOrNull { it.content == t.id }?.let { h ->
            val at = t.episodes.indexOfFirst { it.id == h.video || it.season == h.season && it.number == h.number }
            val e = t.episodes.getOrNull(if (h.done && at >= 0) at + 1 else at) ?: return@let
            add(PillRow(context, context.getString(R.string.go_on, label(e)), icon = context.glyph(R.drawable.ic_play_fill), chevron = true) { stage.push(DetailPage(stage, t, e)) })
        }
        var season = Int.MIN_VALUE
        for (e in t.episodes.take(600)) {
            if (e.season != season) {
                season = e.season
                list.header(if (season == 0) context.getString(R.string.specials) else context.getString(R.string.season, season))
            }
            add(PillRow(context, "${e.number}. ${e.name}", if (Cinema.position(e.id) > 0) context.getString(R.string.resume_short) else "", chevron = true) {
                stage.push(DetailPage(stage, t, e))
            })
        }
        focusFirst()
    }

    /** Add-ons and plugins are all asked at once; whoever answers appears, the first one gets the focus. */
    private fun loadSources(w: Watch) {
        val type = w.title.type
        // What only a server at home knows is nobody else's business.
        val home = Accounts.homemade(w.title.id)
        val servers = Accounts.servers().filter { !home || w.title.id.startsWith(it.id + ":") }
        val from = if (home) emptyList() else Cinema.sourceAddons(type, w.id)
        val scripts = if (home) emptyList() else Plugins.forType(type)
        if (servers.isEmpty() && from.isEmpty() && scripts.isEmpty()) return none(R.string.no_source_addon)
        var left = servers.size + from.size + scripts.size
        var first = true
        val seen = HashSet<String>()
        val all = ArrayList<Source>()
        fun start(s: Source) {
            auto = null
            play(stage, Film(w.id, w.episode?.name?.ifEmpty { w.title.name } ?: w.title.name, w.episode?.let { w.title.name + "  ·  " + label(it) } ?: w.title.facts, s, w, { all.toList() }, { extra }) { t, e, addon ->
                // The player and this page both make room for the next title.
                stage.pop()
                if (stage.isTop(this) && (e != null || t.id != title.id)) stage.pop()
                stage.push(DetailPage(stage, t, e, addon))
            })
        }

        /** Waits a little for the add-on that was used last before it takes somebody else's. */
        fun chain(late: Boolean) {
            val want = auto ?: return
            if (closed || !stage.isTop(this)) return
            (all.firstOrNull { it.addon == want } ?: all.firstOrNull().takeIf { late || left == 0 })?.let { start(it) }
        }

        fun count() {
            state.text = if (left > 0) context.getString(R.string.still_searching, left) else ""
        }

        fun arrived(name: String, found: List<Source>) {
            if (closed) return
            left--
            count()
            val playable = found.filter { it.playable && seen.add(it.url) }
            if (playable.isNotEmpty()) {
                if (first) {
                    list.body.removeAllViews()
                    rows.clear()
                }
                list.header(name)
                all += playable
                playable.take(40).forEach { s -> add(PillRow(context, s.name.ifEmpty { name }) { start(s) }) }
                if (first && stage.isTop(this)) rows.first().requestFocus()
                first = false
            }
            if (left == 0 && first) none(R.string.no_sources)
            chain(false)
        }
        if (auto != null) postDelayed({ chain(true) }, 9000)
        count()
        servers.forEach { m ->
            Os.async({ m.sources(w) }) {
                if (it.exceptionOrNull() is SignedOut && !closed) stage.toast(context.getString(R.string.server_signed_out, m.name))
                arrived(m.name, it.getOrNull().orEmpty())
            }
        }
        from.forEach { a -> Os.async({ Cinema.sources(a, type, w.id) }) { arrived(a.name, it.getOrNull().orEmpty()) } }
        if (scripts.isNotEmpty()) search = Plugins.search(scripts, w) { s, found -> arrived(s.name, found) }
        if (!home) Os.async({ Cinema.subtitles(type, w.id) }) { extra = it.getOrNull().orEmpty() }
    }

    private fun none(text: Int) {
        list.body.removeAllViews()
        rows.clear()
        list.body.addView(context.label(context.getString(text), 28, 500, white(0.75f)).apply {
            setPadding(30.ui, 40.ui, 30.ui, 30.ui)
            setLineSpacing(8.u, 1f)
        })
        add(PillRow(context, context.getString(R.string.add_addon), chevron = true) { stage.push(LinkPage(stage, LinkPage.Mode.ADDON)) })
        focusFirst()
    }

    override fun focusFirst() {
        if (!stage.isTop(this)) return
        isFocusableInTouchMode = true
        rows.firstOrNull()?.requestFocus() ?: requestFocus()
    }

    override fun gone() {
        closed = true
        search?.cancel()
    }
}

/** QR pairing: the service's own sign-in page, or a form served by the TV for add-on and plugin addresses. */
@SuppressLint("ViewConstructor")
class LinkPage(stage: Stage, private val mode: Mode) : Page(stage) {
    override val lift get() = 0.5f
    enum class Mode { STREMIO, NUVIO, ADDON, PLUGIN, PLEX, JELLYFIN, EMBY }

    private val qr = QrView(context)
    private val code = context.label("", 40, 700)
    private var address = ""
    private val state = context.label("", 27, 500, white(0.65f)).lines(3)
    private var server: PairServer? = null
    private var closed = false
    private val how: android.widget.TextView
    private var other: PillRow? = null

    init {
        val ground = den()
        place(GlassPanel(context, ground, 64).apply { tint = 0x40101216 }, 160, 170, 1600, 740)
        isFocusableInTouchMode = true
        val (title, steps) = when (mode) {
            Mode.STREMIO -> R.string.link_stremio to R.string.link_stremio_steps
            Mode.NUVIO -> R.string.link_nuvio to R.string.link_nuvio_steps
            Mode.ADDON -> R.string.add_addon to R.string.link_addon_steps
            Mode.PLUGIN -> R.string.add_plugins to R.string.link_plugin_steps
            Mode.PLEX -> 0 to R.string.link_plex_steps
            Mode.JELLYFIN, Mode.EMBY -> 0 to R.string.link_server_steps
        }
        val heading = if (title != 0) context.getString(title) else context.getString(R.string.link_server, when (mode) {
            Mode.PLEX -> "Plex"
            Mode.EMBY -> "Emby"
            else -> "Jellyfin"
        })
        place(qr, 250, 260, 520, 520)
        place(context.label(heading, 60, 750).lines(2).apply { gravity = Gravity.BOTTOM }, 920, 240, 800, 150)
        how = context.label(context.getString(steps), 30, 450, white(0.85f)).apply { setLineSpacing(12.u, 1f) }
        place(how, 922, 420, 780, 260)
        place(code, 922, 700, 800, 60)
        place(state, 922, 766, 780, 110)
        // A tablet cannot scan its own screen.
        if (Touch.active) place(PillRow(context, context.getString(R.string.open_here), centered = true) {
            val open = Intent(Intent.ACTION_VIEW, Uri.parse(address)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (address.isNotEmpty() && runCatching { context.startActivity(open) }.isFailure) stage.toast(context.getString(R.string.not_supported))
        }, 922, 930, 500, 74)
        when (mode) {
            Mode.STREMIO -> startStremio()
            Mode.NUVIO -> startNuvio()
            Mode.PLEX -> startPlex()
            Mode.JELLYFIN -> startServer(Accounts.jellyfin)
            Mode.EMBY -> startServer(Accounts.emby)
            else -> startForm()
        }
    }

    private fun fail(text: Int) {
        state.text = context.getString(text)
    }

    private fun startStremio() = Os.async({ Cinema.createLink() }) { r ->
        if (closed) return@async
        r.onFailure { fail(R.string.cinema_offline) }
        r.onSuccess {
            address = it.url
            qr.show(it.url)
            code.text = it.url.removePrefix("https://")
            state.text = context.getString(R.string.waiting_phone)
            poll(it, 0)
        }
    }

    private fun poll(l: Cinema.Link, tries: Int) {
        if (closed) return
        if (tries > 150) return fail(R.string.link_expired)
        Os.main.postDelayed({
            if (!closed) Os.async({
                // The service answers with an error until the link is approved.
                val token = runCatching { Cinema.pollLink(l) }.getOrNull()
                token?.let { it to Cinema.accountAddons(it) }
            }) { r ->
                if (closed) return@async
                val got = r.getOrNull()
                if (r.isFailure) fail(R.string.link_failed)
                else if (got == null) poll(l, tries + 1)
                else {
                    val saved = runCatching { Cinema.attach(got.first, got.second) }
                    if (saved.isFailure) return@async fail(R.string.link_failed)
                    stage.pop()
                    stage.toast(context.getString(R.string.linked, got.second.size))
                }
            }
        }, 2000)
    }

    private fun startNuvio() = Os.async({ Nuvio.begin() }) { r ->
        if (closed) return@async
        r.onFailure { fail(R.string.cinema_offline) }
        r.onSuccess {
            address = it.url
            qr.show(it.url)
            code.text = it.shown
            state.text = context.getString(R.string.waiting_phone)
            watch(it, System.currentTimeMillis())
        }
    }

    private fun watch(l: Nuvio.Login, since: Long) {
        if (closed) return
        Os.main.postDelayed({
            if (!closed) Os.async({ if (Nuvio.poll(l) == Nuvio.Step.IN) Nuvio.Step.IN to Nuvio.people() else null }) { r ->
                if (closed) return@async
                val got = r.getOrNull()
                val e = r.exceptionOrNull()
                when {
                    got != null -> {
                        stage.pop()
                        PeoplePage.open(stage, got.second)
                    }
                    e is Nuvio.Over || System.currentTimeMillis() - since > 600_000 -> fail(R.string.link_expired)
                    // Signed in, but the people could not be read: nothing is half connected.
                    Nuvio.linked && e != null -> {
                        Nuvio.unlink()
                        fail(R.string.link_failed)
                    }
                    else -> watch(l, since)
                }
            }
        }, (l.wait * 1000).coerceIn(2000, 10_000))
    }

    // Media servers ------------------------------------------------------------------------------

    private fun joined(a: Account) {
        stage.pop()
        stage.toast(context.getString(R.string.server_linked, a.name, a.who))
        // Gets to know the library right away, so that the first film finds its source at once.
        Os.async({ Accounts.look() }) {}
    }

    private fun startPlex() = Os.async({ Accounts.plex.begin() }) { r ->
        if (closed) return@async
        r.onFailure { fail(R.string.cinema_offline) }
        r.onSuccess {
            address = it.url
            qr.show(it.url)
            code.text = "plex.tv"
            state.text = context.getString(R.string.waiting_phone)
            await(Accounts.plex, 2000, System.currentTimeMillis() + 900_000) { Accounts.plex.approved(it) }
        }
    }

    /** Asks again and again whether the phone has approved this TV. A lost answer is not the end. */
    private fun await(a: Account, every: Long, until: Long, approved: () -> Boolean) {
        val mine = ++turn
        fun again() {
            Os.main.postDelayed({
                if (!closed && mine == turn) Os.async(approved) { r ->
                    if (closed || mine != turn) return@async
                    val e = r.exceptionOrNull()
                    when {
                        r.getOrNull() == true -> joined(a)
                        e is Plex.Alone -> fail(R.string.server_none)
                        e is HttpError && e.code in listOf(400, 401, 404) || System.currentTimeMillis() > until -> fail(R.string.link_expired)
                        else -> again()
                    }
                }
            }, every)
        }
        again()
    }

    /** Counts what is waited for, so that a second way of signing in ends the first. */
    private var turn = 0

    private fun startServer(s: HomeServer) {
        state.text = context.getString(R.string.server_looking)
        Os.async({ s.discover().firstOrNull()?.let { it to runCatching { s.code(it) }.getOrNull() } }) { r ->
            if (closed) return@async
            val found = r.getOrNull()
            val c = found?.second
            if (c != null) byCode(s, c) else serverForm(s, found?.first?.url.orEmpty())
        }
    }

    /** Jellyfin's Quick Connect: the TV shows a code, a signed-in phone confirms it. */
    private fun byCode(s: HomeServer, c: HomeServer.Code) {
        address = c.server.url + "/web/#/quickconnect"
        qr.show(address)
        how.text = context.getString(R.string.link_code_steps, c.server.name)
        code.text = c.shown.chunked(3).joinToString(" ")
        if (tv.gen.os.BuildConfig.DEBUG) android.util.Log.i("GenPair", "code ${c.shown}")
        state.text = context.getString(R.string.waiting_phone)
        await(s, 4000, System.currentTimeMillis() + 600_000) { s.approved(c) }
        if (other != null) return
        other = PillRow(context, context.getString(R.string.with_password), centered = true) { serverForm(s, c.server.url) }.also {
            place(it, 250, 930, 560, 74)
            if (stage.isTop(this)) it.requestFocus()
        }
    }

    private fun serverForm(s: HomeServer, url: String) {
        turn++
        other?.visibility = INVISIBLE
        requestFocus()
        server?.stop()
        val codes = s === Accounts.jellyfin
        val form = PairServer(context.getString(R.string.link_server, s.name), listOf(
            PairServer.Field("url", context.getString(R.string.server_address), url),
            PairServer.Field("user", context.getString(R.string.user_name), "", false, codes),
            PairServer.Field("word", context.getString(R.string.try_password), "", true, true),
        )) { f ->
            state.text = context.getString(R.string.loading)
            val typed = f["url"].orEmpty()
            Os.async({
                val at = s.reach(typed)
                val user = f["user"].orEmpty().trim()
                if (user.isEmpty()) s.code(at) ?: throw java.io.IOException("no codes") else {
                    s.signIn(at, user, f["word"].orEmpty())
                    null
                }
            }) { r ->
                if (closed) return@async
                r.onSuccess { c -> if (c == null) joined(s) else byCode(s, c) }
                r.onFailure {
                    serverForm(s, typed)
                    fail(if (it is HttpError && it.code in listOf(400, 401, 403)) R.string.server_wrong else R.string.server_unreachable)
                }
            }
        }
        val local = form.start() ?: return fail(R.string.no_local_network)
        server = form
        address = local
        // For tools/tour.sh, which cannot scan a code; absent from release builds.
        if (tv.gen.os.BuildConfig.DEBUG) android.util.Log.i("GenPair", "form $local")
        qr.show(local)
        how.text = context.getString(R.string.link_server_steps)
        code.text = ""
        state.text = context.getString(R.string.waiting_phone)
    }

    private fun startForm() {
        server?.stop()
        val plugin = mode == Mode.PLUGIN
        val s = PairServer(context.getString(if (plugin) R.string.add_plugins else R.string.add_addon), listOf(PairServer.Field("url", context.getString(if (plugin) R.string.plugin_url else R.string.addon_url), ""))) { form ->
            state.text = context.getString(R.string.loading)
            Os.async({
                val url = form["url"].orEmpty()
                if (plugin) Plugins.fetch(url).let { it.name to { Plugins.install(it) } } else Cinema.fetchAddon(url).let { it.name to { Cinema.install(it) } }
            }) { r ->
                if (closed) return@async
                r.onSuccess { (name, install) ->
                    install()
                    stage.pop()
                    stage.toast(context.getString(R.string.addon_added, name))
                }
                r.onFailure {
                    // A submission closes the form, so offer a fresh code for another try.
                    startForm()
                    fail(R.string.addon_failed)
                }
            }
        }
        val url = s.start() ?: return fail(R.string.no_local_network)
        server = s
        address = url
        qr.show(url)
        state.text = context.getString(R.string.waiting_phone)
    }

    override fun focusFirst() {
        other?.takeIf { it.visibility == VISIBLE }?.requestFocus() ?: requestFocus()
    }

    override fun gone() {
        closed = true
        server?.stop()
    }
}
