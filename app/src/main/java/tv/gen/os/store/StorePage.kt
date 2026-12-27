package tv.gen.os.store

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.view.View
import android.widget.FrameLayout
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
import tv.gen.os.glass.GlassPanel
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

/** Gen's Android application discovery catalogue, drawn with Gen's own glass and sound engine. */
@SuppressLint("ViewConstructor")
class StorePage(stage: Stage) : Page(stage) {
    private val ground = den(0.66f)
    private val list = PillList(context)
    private val status = context.label("", 23, 500, white(0.68f)).lines(2)
    private val cards = ArrayList<StoreCard>()
    private var source: StoreSource? = null
    private var category = "discover"
    private var query = ""
    private var apps = GenStore.featured()
    private var generation = 0
    private var loading = false
    private var failed = false

    private val discoverButton = categoryButton("discover", R.string.store_discover)
    private val gamesButton = categoryButton("games", R.string.store_games)
    private val appsButton = categoryButton("apps", R.string.store_apps)
    private val arcadeButton = categoryButton("arcade", R.string.store_arcade)
    private val purchasedButton = categoryButton("purchased", R.string.store_purchased)
    private val categories = listOf(discoverButton, gamesButton, appsButton, arcadeButton, purchasedButton)

    private val allButton = PillRow(context, context.getString(R.string.store_all), centered = true) { chooseSource(null) }
    private val githubButton = PillRow(context, context.getString(R.string.store_github), centered = true) { chooseSource(StoreSource.GITHUB) }
    private val fdroidButton = PillRow(context, context.getString(R.string.store_fdroid), centered = true) { chooseSource(StoreSource.FDROID) }
    private val searchButton = PillRow(context, context.getString(R.string.store_search), icon = context.glyph(R.drawable.ic_magnifying_glass_bold), chevron = true) {
        stage.push(TextPage(stage, context.getString(R.string.store_search), query) {
            query = it
            category = "discover"
            reload()
        })
    }
    private val refreshButton = PillRow(context, context.getString(R.string.store_refresh), icon = context.glyph(R.drawable.ic_arrow_clockwise), chevron = true) { reload() }
    private val sources = listOf(allButton, githubButton, fdroidButton, searchButton, refreshButton)

    private val navigation = GlassPanel(context, ground, 38).apply {
        tint = 0x58101216
        blur = 18.u
        depth = 24.u
        floats = true
    }
    private val filters = GlassPanel(context, ground, 34).apply {
        tint = 0x38101216
        blur = 14.u
        floats = true
    }
    private var hero = StoreHero(context, ground) {
        val featured = apps.firstOrNull() ?: if (category == "discover" || category == "apps") GenStore.featured(source, category).firstOrNull() else null
        featured?.let { stage.push(StoreDetailPage(stage, it)) }
    }

    init {
        fill(Shade(context, 0.72f, 0.8f, 0.5f))
        place(context.label(context.getString(R.string.store_title), 56, 750), 96, 42, 1300, 82)
        place(context.label(context.getString(R.string.store_subtitle), 27, 500, white(0.72f)), 100, 128, 1500, 44)
        val mark = Wordmark(context)
        mark.contentDescription = context.getString(R.string.app_name)
        mark.write()
        place(mark, 1480, 42, 340, 96)

        place(navigation, 72, 184, 1776, 72)
        val widths = listOf(250, 210, 190, 220, 260)
        var x = 24
        categories.forEachIndexed { index, button ->
            navigation.place(button, x, 8, widths[index], 56)
            x += widths[index] + 14
        }

        place(filters, 72, 274, 1776, 66)
        val filterWidths = listOf(220, 210, 210, 500, 360)
        x = 20
        sources.forEachIndexed { index, button ->
            filters.place(button, x, 7, filterWidths[index], 52)
            x += filterWidths[index] + 14
        }
        place(status, 100, 354, 1650, 42)
        place(hero, 72, 398, 1776, 214)
        place(list, 72, 632, 1776, 418 + Ui.below)
        build()
        reload()
    }

    private fun purchasedApps() = StoreLibrary.all(context).filter { source == null || it.source == source }

    private fun categoryButton(id: String, label: Int) = PillRow(context, context.getString(label), centered = true) {
        generation++
        loading = false
        category = id
        if (id == "purchased") {
            apps = purchasedApps()
            failed = false
            status.text = if (apps.isEmpty()) context.getString(R.string.store_purchased_empty) else ""
            build()
        } else {
            apps = GenStore.featured(source, id)
            failed = false
            reload()
        }
    }

    private fun chooseSource(next: StoreSource?) {
        generation++
        loading = false
        source = next
        apps = GenStore.featured(next, category)
        failed = false
        if (category != "purchased") reload() else build()
    }

    /** A new request invalidates the old one, so a slow answer cannot replace a newer search. */
    private fun reload() {
        if (category == "purchased") {
            generation++
            loading = false
            apps = purchasedApps()
            build()
            return
        }
        val mine = ++generation
        val wantedSource = source
        val wantedQuery = query
        val wantedCategory = category
        loading = true
        failed = false
        status.text = context.getString(R.string.store_loading)
        build()
        Os.async({ GenStore.search(wantedQuery, wantedSource, wantedCategory) }) { result ->
            if (mine != generation || leaving) return@async
            loading = false
            result.onSuccess { found ->
                apps = found.ifEmpty {
                    if (wantedQuery.isBlank() && (wantedCategory == "discover" || wantedCategory == "apps")) {
                        GenStore.featured(wantedSource, wantedCategory)
                    } else emptyList()
                }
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
        cards.clear()
        list.body.removeAllViews()
        if (category == "purchased") apps = purchasedApps()
        categories.forEach { button ->
            val id = when (button) {
                discoverButton -> "discover"
                gamesButton -> "games"
                appsButton -> "apps"
                arcadeButton -> "arcade"
                else -> "purchased"
            }
            button.checked = category == id
        }
        allButton.checked = source == null
        githubButton.checked = source == StoreSource.GITHUB
        fdroidButton.checked = source == StoreSource.FDROID
        hero.app = apps.firstOrNull() ?: if (category == "discover" || category == "apps") GenStore.featured(source, category).firstOrNull() else null
        hero.invalidate()

        val visible = apps.take(GenStore.MAX_RESULTS)
        visible.chunked(3).forEach { rowApps ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }
            rowApps.forEach { app ->
                val card = StoreCard(context, ground, app) { stage.push(StoreDetailPage(stage, app)) }
                card.layoutParams = LinearLayout.LayoutParams(552.ui, 150.ui).apply { rightMargin = 16.ui }
                row.addView(card)
                cards += card
            }
            list.row(row, 150, 14)
        }
        if (visible.isEmpty() && !loading) {
            list.header(context.getString(if (category == "purchased") R.string.store_purchased_empty else R.string.store_empty))
            val hint = context.label(context.getString(R.string.store_empty_hint), 25, 500, white(0.65f)).apply {
                setPadding(30.ui, 24.ui, 30.ui, 30.ui)
            }
            list.body.addView(hint, LinearLayout.LayoutParams(-1, -2))
        } else if (loading && visible.isEmpty()) list.header(context.getString(R.string.store_loading))
    }

    override fun focusFirst() {
        if (!stage.isTop(this)) return
        when {
            cards.isNotEmpty() -> cards.first().requestFocus()
            hero.app != null -> hero.requestFocus()
            else -> discoverButton.requestFocus()
        }
    }

    override fun resumed() {
        if (category == "purchased") {
            apps = purchasedApps()
            build()
        }
    }

    override fun gone() {
        generation++
        Core.deaf(this)
    }
}

/** A wide featured glass slab. It opens details; it never installs by itself. */
@SuppressLint("ViewConstructor")
private class StoreHero(ctx: Context, scene: GlassScene, private val open: () -> Unit) : GlassPanel(ctx, scene, 42) {
    private val box = RectF()
    private val name = ctx.label("", 42, 700).paint
    private val summary = ctx.label("", 25, 450, white(0.78f)).paint
    private val eyebrow = ctx.label(ctx.getString(R.string.store_featured), 20, 650, white(0.62f)).paint
    private val sourceIcon = ctx.glyph(R.drawable.ic_store_fill)
    private val jelly = Jelly(this)
    private val focus = Spring(0f, 0.28f, 0.72f) {
        lit = it.coerceIn(0f, 1f)
        jelly.lift(1f + 0.008f * it, 1f + 0.025f * it)
        invalidate()
    }
    var app: StoreApp? = null

    init {
        tint = 0x68101216
        blur = 24.u
        depth = 34.u
        floats = true
        focusable(focus, open)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val current = app ?: return
        val f = focus.value.coerceIn(0f, 1f)
        val w = width.toFloat()
        val h = height.toFloat()
        box.set(0f, 0f, w, h)
        sourceIcon.setTint(mix(-1, 0xff0b0c0e.toInt(), f))
        sourceIcon.drawIn(canvas, if (Ui.rtl) w - 104.u else 42.u, 38.u, 58.u)
        val start = if (Ui.rtl) 42.u else 124.u
        val end = if (Ui.rtl) w - 190.u else w - 42.u
        val room = (end - start).coerceAtLeast(1f)
        val x = if (Ui.rtl) end else start
        name.textAlign = if (Ui.rtl) Paint.Align.RIGHT else Paint.Align.LEFT
        summary.textAlign = name.textAlign
        eyebrow.textAlign = name.textAlign
        name.color = mix(-1, 0xff0b0c0e.toInt(), f)
        summary.color = mix(white(0.78f), 0x99000000.toInt(), f)
        eyebrow.color = mix(white(0.62f), 0x88000000.toInt(), f)
        canvas.drawText(context.getString(R.string.store_featured), x, 48.u, eyebrow)
        canvas.drawText(TextUtils.ellipsize(current.name, name, room, TextUtils.TruncateAt.END).toString(), x, 105.u, name)
        canvas.drawText(TextUtils.ellipsize(current.summary, summary, room, TextUtils.TruncateAt.END).toString(), x, 153.u, summary)
        val source = ctxString(if (current.source == StoreSource.GITHUB) R.string.store_github else R.string.store_fdroid)
        canvas.drawText(source, x, 190.u, eyebrow)
        contentDescription = "${ctxString(R.string.store_featured)}: ${current.name}. ${current.summary}"
    }

    private fun ctxString(id: Int) = context.getString(id)
}

/** A compact app card with Gen-drawn source artwork and Liquid Glass focus. */
@SuppressLint("ViewConstructor")
private class StoreCard(ctx: Context, scene: GlassScene, private val app: StoreApp, open: () -> Unit) : GlassPanel(ctx, scene, 30) {
    private val box = RectF()
    private val name = ctx.label("", 29, 650).paint
    private val summary = ctx.label("", 21, 450, white(0.72f)).paint
    private val meta = ctx.label("", 18, 550, white(0.55f)).paint
    private val sourceIcon = ctx.glyph(if (app.source == StoreSource.GITHUB) R.drawable.ic_globe_simple else R.drawable.ic_store_fill)
    private val jelly = Jelly(this)
    private val focus = Spring(0f, 0.28f, 0.72f) {
        lit = it.coerceIn(0f, 1f)
        jelly.lift(1f + 0.018f * it, 1f + 0.045f * it)
        invalidate()
    }
    private val facts = buildList {
        add(ctx.getString(if (app.source == StoreSource.GITHUB) R.string.store_github else R.string.store_fdroid))
        if (app.stars > 0) add(ctx.getString(R.string.store_stars, app.stars))
        if (app.updated.isNotEmpty()) add(ctx.getString(R.string.store_updated, app.updated))
    }.joinToString("  ·  ")

    init {
        tint = 0x48101216
        blur = 14.u
        depth = 20.u
        floats = true
        focusable(focus, open)
        contentDescription = listOf(app.name, app.summary, facts).filter { it.isNotEmpty() }.joinToString(". ")
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val f = focus.value.coerceIn(0f, 1f)
        val w = width.toFloat()
        val h = height.toFloat()
        box.set(0f, 0f, w, h)
        val iconX = if (Ui.rtl) w - 82.u else 26.u
        sourceIcon.setTint(mix(-1, 0xff0b0c0e.toInt(), f))
        sourceIcon.drawIn(canvas, iconX, 28.u, 44.u)
        val textStart = if (Ui.rtl) 26.u else 88.u
        val textEnd = if (Ui.rtl) w - 88.u else w - 26.u
        val room = (textEnd - textStart).coerceAtLeast(1f)
        val x = if (Ui.rtl) textEnd else textStart
        name.textAlign = if (Ui.rtl) Paint.Align.RIGHT else Paint.Align.LEFT
        summary.textAlign = name.textAlign
        meta.textAlign = name.textAlign
        name.color = mix(-1, 0xff0b0c0e.toInt(), f)
        summary.color = mix(white(0.72f), 0x99000000.toInt(), f)
        meta.color = mix(white(0.55f), 0x88000000.toInt(), f)
        canvas.drawText(TextUtils.ellipsize(app.name, name, room, TextUtils.TruncateAt.END).toString(), x, 48.u, name)
        canvas.drawText(TextUtils.ellipsize(app.summary, summary, room, TextUtils.TruncateAt.END).toString(), x, 87.u, summary)
        canvas.drawText(TextUtils.ellipsize(facts, meta, room, TextUtils.TruncateAt.END).toString(), x, 123.u, meta)
    }
}

/** Official project information and an explicit, verified Android install handoff. */
@SuppressLint("ViewConstructor")
class StoreDetailPage(stage: Stage, private val original: StoreApp) : Page(stage) {
    private val ground = den(0.66f)
    private val actions = PillList(context)
    private val actionPanel = GlassPanel(context, ground, 48).apply {
        tint = 0x58101216
        blur = 24.u
        floats = true
    }
    private val status = context.label("", 25, 500, white(0.78f)).lines(4)
    private var resolved = original
    private var resolving = false
    private var installButton: PillRow? = null
    private var first: PillRow? = null
    private var request = 0
    @Volatile
    private var installRequest = 0

    init {
        fill(Shade(context, 0.72f, 0.8f, 0.5f))
        place(actionPanel, 1000, 190, 824, 800 + Ui.below)
        actionPanel.addView(actions, FrameLayout.LayoutParams(-1, -1))
        val info = GlassPanel(context, ground, 48).apply {
            tint = 0x38101216
            blur = 18.u
            floats = true
        }
        place(info, 72, 190, 880, 710 + Ui.below)
        info.place(context.label(original.name, 54, 750), 38, 38, 800, 76)
        info.place(context.label(sourceName(original), 25, 600, white(0.72f)), 40, 128, 760, 40)
        info.place(context.label(original.summary, 29, 500, white(0.88f)).lines(5), 40, 202, 790, 190)
        info.place(context.label(original.url, 22, 500, white(0.62f)).lines(3), 40, 420, 790, 100)
        info.place(status, 40, 552, 790, 120)
        val facts = buildList {
            if (original.language.isNotEmpty()) add(original.language)
            if (original.license.isNotEmpty()) add(original.license)
            if (original.packageName.isNotEmpty()) add(original.packageName)
        }
        if (facts.isNotEmpty()) info.place(context.label(facts.joinToString("  ·  "), 21, 500, white(0.58f)).lines(3), 40, 680, 790, 60)

        val project = PillRow(context, context.getString(R.string.store_open_project), icon = context.glyph(R.drawable.ic_arrow_square_out), chevron = true) { open(original.url) }
        first = project
        actions.row(project, 68)
        original.releasesUrl?.let { releases ->
            actions.row(PillRow(context, context.getString(R.string.store_open_releases), icon = context.glyph(R.drawable.ic_arrow_clockwise), chevron = true) { open(releases) }, 68)
        }
        installButton = PillRow(context, context.getString(R.string.store_download_install), icon = context.glyph(R.drawable.ic_store_fill), chevron = true) { install() }
        actions.row(installButton!!, 68)
        rebuildStatus()
        resolve()
    }

    private fun sourceName(app: StoreApp) = context.getString(if (app.source == StoreSource.GITHUB) R.string.store_github else R.string.store_fdroid)

    private fun rebuildStatus() {
        status.text = when {
            resolving -> context.getString(R.string.store_resolving)
            resolved.apk == null -> context.getString(R.string.store_no_apk)
            else -> context.getString(R.string.store_verified_ready, resolved.apk?.versionName.orEmpty())
        }
        installButton?.isEnabled = resolved.apk != null && !resolving
    }

    private fun resolve() {
        if (resolved.apk != null || resolving) return
        resolving = true
        val mine = ++request
        rebuildStatus()
        Os.async({ GenStore.resolveApk(context, original) }) { result ->
            if (mine != request || leaving) return@async
            resolving = false
            result.onSuccess { resolved = it }
            result.onFailure { status.text = context.getString(R.string.store_no_apk) }
            rebuildStatus()
        }
    }

    private fun install() {
        if (resolved.apk == null) {
            stage.toast(context.getString(R.string.store_no_apk))
            return
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            if (StoreInstaller.requestInstallPermission(context)) stage.toast(context.getString(R.string.store_allow_unknown))
            else stage.toast(context.getString(R.string.store_install_failed))
            return
        }
        stage.dialog(
            context.getString(R.string.store_download_install),
            context.getString(R.string.store_install_dialog, resolved.name),
            context.getString(R.string.cancel) to {},
            context.getString(R.string.store_download_install) to { download() },
        )
    }

    private fun download() {
        if (resolved.apk == null) return
        val mine = ++installRequest
        installButton?.isEnabled = false
        status.text = context.getString(R.string.store_downloading)
        StoreInstaller.install(
            context = context,
            app = resolved,
            onProgress = { bytes ->
                Os.main.post {
                    if (!leaving && mine == installRequest) {
                        status.text = context.getString(R.string.store_download_progress, bytes / (1024L * 1024))
                    }
                }
            },
            isCancelled = { leaving || mine != installRequest },
        ) { result ->
            if (!leaving && mine == installRequest) {
                installButton?.isEnabled = true
                result.onSuccess {
                    status.text = context.getString(R.string.store_confirm_install)
                    stage.toast(context.getString(R.string.store_confirm_install))
                }
                result.onFailure {
                    status.text = context.getString(R.string.store_install_failed)
                    stage.toast(context.getString(R.string.store_install_failed))
                }
            }
        }
    }

    private fun open(url: String) {
        if (!StoreLinks.open(context, url)) stage.toast(context.getString(R.string.app_failed))
    }

    override fun focusFirst() {
        if (stage.isTop(this)) first?.requestFocus() ?: requestFocus()
    }

    override fun gone() {
        request++
        installRequest++
        Core.deaf(this)
    }
}
