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
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import tv.gen.os.core.Ui
import tv.gen.os.R
import tv.gen.os.core.Os
import tv.gen.os.core.Spring
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.glass.GlassScene
import tv.gen.os.home.Art
import tv.gen.os.home.Backdrop
import tv.gen.os.system.PairServer
import tv.gen.os.ui.Page
import tv.gen.os.ui.PillList
import tv.gen.os.ui.PillRow
import tv.gen.os.ui.QrView
import tv.gen.os.ui.Shade
import tv.gen.os.ui.Stage
import tv.gen.os.ui.StatusPill
import tv.gen.os.ui.focusable
import tv.gen.os.ui.lines

/** Vertical poster in the tvOS 26 style. */
@SuppressLint("ViewConstructor")
private class Poster(ctx: Context, val title: Title, open: () -> Unit) : View(ctx) {
    private val art = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xff24272d.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = ctx.label("", 24, 600).paint
    private val box = RectF()
    private var ready = false
    private val focus = Spring(0f, 0.32f, 0.74f) {
        scaleX = 1f + 0.1f * it
        scaleY = 1f + 0.1f * it
        translationZ = it
        invalidate()
    }

    init {
        focusable(focus, open)
        outlineProvider = null
        contentDescription = title.name
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Images.into(title.poster, W) { show(it) }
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
        else c.drawText(TextUtils.ellipsize(title.name, text, width - 32.u, TextUtils.TruncateAt.END).toString(), 16.u, height - 24.u, text)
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
        val slide = Spring(0f, 0.42f, 0.92f) { strip.translationX = -it * Ui.dir }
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
        }
    }
    private val open = PillRow(context, context.getString(R.string.cinema_connect), centered = true) { stage.push(LinkPage(stage, LinkPage.Mode.STREMIO)) }
    private val apply: Runnable = Runnable {
        val t = current()?.title ?: return@Runnable
        name.text = t.name
        facts.text = t.facts
        story.text = t.description
        if (t.background.isNotEmpty()) backdrop.show(t.id) { Art.of(t.id, Images.load(t.background, 1280)) }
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
        load()
    }

    private fun load() {
        Cinema.prepare { r ->
            if (r.isFailure) return@prepare problem()
            loadedFor = r.getOrThrow().joinToString { it.url }
            val refs = r.getOrThrow().flatMap { it.catalogs }.filter { it.browsable }.take(16)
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
        val keepRow = row
        val keepAt = shelves.map { it.at }
        shelves.clear()
        body.removeAllViews()
        refs.forEachIndexed { i, c ->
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
                Poster(context, t) {
                    row = index
                    shelves.getOrNull(index)?.at = k
                    stage.push(DetailPage(stage, t))
                }
            }
            posters.forEachIndexed { k, p -> strip.place(p, 96 + k * STEP, 0, Poster.W, Poster.H) }
            shelves += Shelf(c.name, head, strip, posters).apply { at = keepAt.getOrElse(shelves.size) { 0 }.coerceIn(posters.indices) }
        }
        if (shelves.isEmpty()) return problem()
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
            !(e.y < pill.bottom && e.x >= pill.left && e.x <= pill.right)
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
        val now = Cinema.addons().joinToString { it.url }
        if (loadedFor.isNotEmpty() && now != loadedFor) {
            shelves.clear()
            body.removeAllViews()
            row = 0
            status.text = context.getString(R.string.loading)
            status.visibility = VISIBLE
            open.visibility = INVISIBLE
            load()
        }
    }

    override fun gone() {
        removeCallbacks(apply)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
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
        }
        return true
    }

    override fun back(): Boolean {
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
    }
}

/** A film with its sources, a series with its episodes, or one episode with its sources. */
@SuppressLint("ViewConstructor")
class DetailPage(stage: Stage, private val title: Title, private val episode: Episode? = null) : Page(stage) {
    private val ground = GlassScene(context)
    private val list = PillList(context)
    private val name = context.label(title.name, 62, 750).lines(2)
    private val facts = context.label(title.facts, 27, 600, white(0.75f)).lines(2)
    private val story = context.label(episode?.overview ?: title.description, 27, 450, white(0.85f)).lines(9).apply { setLineSpacing(8.u, 1f) }
    private val rows = ArrayList<PillRow>()
    private var closed = false

    init {
        clipChildren = false
        val back = Backdrop(context).apply {
            scene = ground
            dim = 0.55f
        }
        if (title.background.isNotEmpty()) back.show(title.id) { Art.of(title.id, Images.load(title.background, 1280)) }
        ground.fill(back)
        fill(ground)
        fill(Shade(context, 0.75f, 0.8f, 0.5f))
        place(name, 110, 190, 800, 160)
        place(facts, 112, 360, 800, 80)
        place(story, 112, 440, 800, 420)
        place(list, 1010, 120, 850, 960 + Ui.below)
        if (episode != null) facts.text = "${label(episode)}  ${episode.name}"
        loading()
        if (episode != null) loadSources(title.type, episode.id, title.name + "  " + label(episode))
        else Os.async({ Cinema.details(title) }) { r ->
            if (closed) return@async
            val t = r.getOrNull() ?: title
            facts.text = t.facts
            if (t.description.isNotEmpty()) story.text = t.description
            if (t.episodes.isNotEmpty() && t.type != "movie") episodes(t)
            else loadSources(t.type, t.id, t.name)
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

    private fun loadSources(type: String, id: String, heading: String) {
        val from = Cinema.sourceAddons(type, id)
        if (from.isEmpty()) return none(R.string.no_source_addon)
        var left = from.size
        var first = true
        from.forEach { a ->
            Os.async({ Cinema.sources(a, type, id) }) { r ->
                if (closed) return@async
                left--
                val playable = r.getOrNull().orEmpty().filter { it.playable }
                if (playable.isNotEmpty()) {
                    if (first) {
                        list.body.removeAllViews()
                        rows.clear()
                    }
                    list.header(a.name)
                    playable.take(40).forEach { s ->
                        add(PillRow(context, s.name.ifEmpty { a.name }) { play(stage, id, heading, s.url, s.headers) })
                    }
                    if (first && stage.isTop(this)) rows.first().requestFocus()
                    first = false
                }
                if (left == 0 && first) none(R.string.no_sources)
            }
        }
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
    }
}

/** QR pairing: Stremio's own sign-in page, or a form served by the TV for add-on addresses. */
@SuppressLint("ViewConstructor")
class LinkPage(stage: Stage, private val mode: Mode) : Page(stage) {
    override val lift get() = 0.5f
    enum class Mode { STREMIO, ADDON }

    private val qr = QrView(context)
    private val code = context.label("", 40, 700)
    private var address = ""
    private val state = context.label("", 27, 500, white(0.65f)).lines(3)
    private var server: PairServer? = null
    private var closed = false

    init {
        setBackgroundColor(0xfa0c0d10.toInt())
        isFocusableInTouchMode = true
        val stremio = mode == Mode.STREMIO
        place(qr, 250, 260, 520, 520)
        place(context.label(context.getString(if (stremio) R.string.link_stremio else R.string.add_addon), 60, 750).lines(2), 920, 270, 860, 150)
        place(context.label(context.getString(if (stremio) R.string.link_stremio_steps else R.string.link_addon_steps), 30, 450, white(0.85f)).apply {
            setLineSpacing(12.u, 1f)
        }, 922, 430, 820, 260)
        place(code, 922, 700, 800, 60)
        place(state, 922, 770, 820, 120)
        // A tablet cannot scan its own screen.
        if (Touch.active) place(PillRow(context, context.getString(R.string.open_here), centered = true) {
            val open = Intent(Intent.ACTION_VIEW, Uri.parse(address)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (address.isNotEmpty() && runCatching { context.startActivity(open) }.isFailure) stage.toast(context.getString(R.string.not_supported))
        }, 922, 900, 500, 74)
        if (stremio) startStremio() else startAddon()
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

    private fun startAddon() {
        server?.stop()
        val s = PairServer(context.getString(R.string.add_addon), listOf(PairServer.Field("url", context.getString(R.string.addon_url), ""))) { form ->
            state.text = context.getString(R.string.loading)
            Os.async({ Cinema.fetchAddon(form["url"].orEmpty()) }) { r ->
                if (closed) return@async
                r.onSuccess {
                    Cinema.install(it)
                    stage.pop()
                    stage.toast(context.getString(R.string.addon_added, it.name))
                }
                r.onFailure {
                    // A submission closes the form, so offer a fresh code for another try.
                    startAddon()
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
        requestFocus()
    }

    override fun gone() {
        closed = true
        server?.stop()
    }
}
