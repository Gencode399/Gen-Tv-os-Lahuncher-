package tv.gen.os.store

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.view.View
import android.widget.LinearLayout
import tv.gen.os.R
import tv.gen.os.core.Core
import tv.gen.os.core.Jelly
import tv.gen.os.core.Os
import tv.gen.os.core.Spring
import tv.gen.os.core.Ui
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.mix
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.glass.GlassScene
import tv.gen.os.ui.Page
import tv.gen.os.ui.PillList
import tv.gen.os.ui.PillRow
import tv.gen.os.ui.Shade
import tv.gen.os.ui.Stage
import tv.gen.os.ui.TextPage
import tv.gen.os.ui.Wordmark
import tv.gen.os.ui.den
import tv.gen.os.ui.drawIn
import tv.gen.os.ui.focusable
import tv.gen.os.ui.glyph
import tv.gen.os.ui.lines

/** Gen's original, remote-first app catalogue. It never turns a catalog entry into an install request. */
@SuppressLint("ViewConstructor")
class StorePage(stage: Stage) : Page(stage) {
    private val ground = GlassScene(context)
    private val list = PillList(context)
    private val status = context.label("", 24, 500, white(0.68f)).lines(2)
    private val rows = ArrayList<StoreRow>()
    private var source: StoreSource? = null
    private var query = ""
    private var apps = GenStore.featured()
    private var generation = 0
    private var loading = false
    private var failed = false

    private val allButton = PillRow(context, context.getString(R.string.store_all), centered = true) { choose(null) }
    private val githubButton = PillRow(context, context.getString(R.string.store_github), centered = true) { choose(StoreSource.GITHUB) }
    private val fdroidButton = PillRow(context, context.getString(R.string.store_fdroid), centered = true) { choose(StoreSource.FDROID) }
    private val searchButton = PillRow(context, context.getString(R.string.store_search), icon = context.glyph(R.drawable.ic_magnifying_glass_bold), chevron = true) {
        stage.push(TextPage(stage, context.getString(R.string.store_search), query) { query = it; reload() })
    }
    private val refreshButton = PillRow(context, context.getString(R.string.store_refresh), icon = context.glyph(R.drawable.ic_arrow_clockwise), chevron = true) { reload() }
    private val filters = listOf(allButton, githubButton, fdroidButton, searchButton, refreshButton)

    init {
        clipChildren = false
        val backdrop = tv.gen.os.home.Backdrop(context).apply {
            scene = ground
            melt = 1f
            dim = 0.62f
        }
        backdrop.show("w") { tv.gen.os.home.Art.wallpaper(context, tv.gen.os.home.Art.current()) }
        ground.fill(backdrop)
        fill(ground)
        fill(Shade(context, 0.72f, 0.8f, 0.5f))

        place(context.label(context.getString(R.string.store_title), 56, 750), 96, 58, 1300, 82)
        place(context.label(context.getString(R.string.store_subtitle), 27, 500, white(0.72f)), 100, 145, 1450, 48)
        val mark = Wordmark(context)
        mark.contentDescription = context.getString(R.string.app_name)
        mark.write()
        place(mark, 1480, 48, 340, 96)
        place(status, 100, 282, 1600, 62)

        val widths = listOf(280, 250, 250, 360, 320)
        var x = 96
        filters.forEachIndexed { i, button ->
            place(button, x, 218, widths[i], 64)
            x += widths[i] + 18
        }
        place(list, 72, 354, 1776, 690 + Ui.below)
        build()
        reload()
    }

    private fun choose(next: StoreSource?) {
        source = next
        apps = GenStore.featured(next)
        failed = false
        build()
        reload()
    }

    /** A new request invalidates the old one, so a slow GitHub answer cannot replace a newer search. */
    private fun reload() {
        val mine = ++generation
        val wantedSource = source
        val wantedQuery = query
        loading = true
        failed = false
        status.text = context.getString(R.string.store_loading)
        build()
        Os.async({ GenStore.search(wantedQuery, wantedSource) }) { result ->
            if (mine != generation || leaving) return@async
            loading = false
            result.onSuccess { found ->
                apps = found.ifEmpty { if (wantedQuery.isBlank()) GenStore.featured(wantedSource) else emptyList() }
            }
            result.onFailure {
                failed = true
                status.text = context.getString(R.string.store_error)
            }
            if (!failed && mine == generation) status.text = ""
            build()
        }
    }

    private fun build() {
        rows.clear()
        list.body.removeAllViews()
        allButton.checked = source == null
        githubButton.checked = source == StoreSource.GITHUB
        fdroidButton.checked = source == StoreSource.FDROID
        apps.take(GenStore.MAX_RESULTS).forEach { app ->
            val row = StoreRow(context, app) { stage.push(StoreDetailPage(stage, app)) }
            rows += row
            list.row(row, 112, 12)
        }
        if (apps.isEmpty() && !loading) {
            list.header(context.getString(R.string.store_empty))
            val hint = context.label(context.getString(R.string.store_empty_hint), 26, 500, white(0.65f)).apply {
                setPadding(30.ui, 28.ui, 30.ui, 30.ui)
            }
            list.body.addView(hint, LinearLayout.LayoutParams(-1, -2))
        } else if (loading && apps.isEmpty()) list.header(context.getString(R.string.store_loading))
    }

    override fun focusFirst() {
        if (!stage.isTop(this)) return
        rows.firstOrNull()?.requestFocus() ?: searchButton.requestFocus()
    }

    override fun gone() {
        generation++
        Core.deaf(this)
    }
}

/** A two-line catalog card with a Gen-drawn source glyph, rather than copied store artwork. */
@SuppressLint("ViewConstructor")
private class StoreRow(ctx: android.content.Context, private val app: StoreApp, open: () -> Unit) : View(ctx) {
    private val box = RectF()
    private val tile = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val name = ctx.label("", 30, 650).paint
    private val summary = ctx.label("", 23, 450, white(0.68f)).paint
    private val meta = ctx.label("", 20, 550, white(0.52f)).paint
    private val sourceIcon = ctx.glyph(if (app.source == StoreSource.GITHUB) R.drawable.ic_globe_simple else R.drawable.ic_store_fill)
    private val jelly = Jelly(this)
    private val focus = Spring(0f, 0.28f, 0.72f) {
        jelly.lift(1f + 0.018f * it, 1f + 0.045f * it)
        invalidate()
    }
    private val facts = buildList {
        add(if (app.source == StoreSource.GITHUB) ctx.getString(R.string.store_github) else ctx.getString(R.string.store_fdroid))
        if (app.stars > 0) add(ctx.getString(R.string.store_stars, app.stars))
        if (app.updated.isNotEmpty()) add(ctx.getString(R.string.store_updated, app.updated))
    }.joinToString("  ·  ")

    init {
        focusable(focus, open)
        contentDescription = listOf(app.name, app.summary, facts).filter { it.isNotEmpty() }.joinToString(". ")
    }

    override fun onDraw(c: Canvas) {
        val f = focus.value.coerceIn(0f, 1f)
        val w = width.toFloat()
        val h = height.toFloat()
        box.set(0f, 0f, w, h)
        tile.color = mix(white(0.10f), -1, f)
        tile.setShadowLayer(if (f > 0.01f) 20.u * f else 0f, 0f, 8.u * f, 0x55000000)
        c.drawRoundRect(box, 28.u, 28.u, tile)
        tile.clearShadowLayer()
        edge.strokeWidth = 1.4f.u
        edge.color = white(0.12f + 0.34f * f)
        c.drawRoundRect(box, 28.u, 28.u, edge)

        val iconX = if (Ui.rtl) w - 86.u else 30.u
        sourceIcon.setTint(mix(-1, 0xff0b0c0e.toInt(), f))
        sourceIcon.drawIn(c, iconX, h / 2f - 25.u, 50.u)
        val textStart = if (Ui.rtl) 30.u else 104.u
        val textEnd = if (Ui.rtl) w - 104.u else w - 30.u
        val room = (textEnd - textStart).coerceAtLeast(1f)
        val x = if (Ui.rtl) textEnd else textStart
        name.textAlign = if (Ui.rtl) Paint.Align.RIGHT else Paint.Align.LEFT
        summary.textAlign = name.textAlign
        meta.textAlign = name.textAlign
        name.color = mix(-1, 0xff0b0c0e.toInt(), f)
        summary.color = mix(white(0.68f), 0x99000000.toInt(), f)
        meta.color = mix(white(0.52f), 0x88000000.toInt(), f)
        c.drawText(TextUtils.ellipsize(app.name, name, room, TextUtils.TruncateAt.END).toString(), x, 39.u, name)
        c.drawText(TextUtils.ellipsize(app.summary, summary, room, TextUtils.TruncateAt.END).toString(), x, 73.u, summary)
        c.drawText(TextUtils.ellipsize(facts, meta, room, TextUtils.TruncateAt.END).toString(), x, 99.u, meta)
    }
}

/** Official project information only: no APK URL, download button, or package installation flow. */
@SuppressLint("ViewConstructor")
class StoreDetailPage(stage: Stage, private val app: StoreApp) : Page(stage) {
    private val list = PillList(context)
    private var first: PillRow? = null

    init {
        den(0.66f)
        fill(Shade(context, 0.72f, 0.8f, 0.5f))
        place(context.label(app.name, 60, 750), 96, 82, 1500, 90)
        place(context.label(if (app.source == StoreSource.GITHUB) context.getString(R.string.store_github) else context.getString(R.string.store_fdroid), 28, 600, white(0.72f)), 100, 184, 900, 44)
        place(context.label(app.summary, 32, 500, white(0.88f)).lines(4), 100, 260, 700, 190)
        place(context.label(app.url, 23, 500, white(0.62f)).lines(2), 100, 480, 700, 90)
        place(context.label(context.getString(R.string.store_links_note), 26, 450, white(0.72f)).lines(4), 100, 620, 700, 180)
        place(list, 900, 190, 900, 850 + Ui.below)

        val project = PillRow(context, context.getString(R.string.store_open_project), icon = context.glyph(R.drawable.ic_arrow_square_out), chevron = true) { open(app.url) }
        first = project
        list.row(project, 72)
        app.releasesUrl?.let { releases ->
            list.row(PillRow(context, context.getString(R.string.store_open_releases), icon = context.glyph(R.drawable.ic_arrow_clockwise), chevron = true) { open(releases) }, 72)
        }
        val facts = buildList {
            if (app.language.isNotEmpty()) add(app.language)
            if (app.license.isNotEmpty()) add(app.license)
            if (app.packageName.isNotEmpty()) add(app.packageName)
        }
        if (facts.isNotEmpty()) list.header(facts.joinToString("  ·  "))
    }

    private fun open(url: String) {
        if (!StoreLinks.open(context, url)) stage.toast(context.getString(R.string.app_failed))
    }

    override fun focusFirst() {
        if (stage.isTop(this)) first?.requestFocus() ?: requestFocus()
    }
}
