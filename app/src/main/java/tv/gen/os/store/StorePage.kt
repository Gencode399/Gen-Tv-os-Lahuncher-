package tv.gen.os.store

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import tv.gen.os.R
import tv.gen.os.core.Core
import tv.gen.os.core.Jelly
import tv.gen.os.core.Os
import tv.gen.os.core.Spring
import tv.gen.os.core.Ui
import tv.gen.os.core.fill
import tv.gen.os.core.label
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
import tv.gen.os.ui.focusable
import tv.gen.os.ui.glyph
import tv.gen.os.ui.lines
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** F-Droid discovery with automatic monthly picks and real application artwork. */
@SuppressLint("ViewConstructor")
class StorePage(stage: Stage, private val openPackage: String = "") : Page(stage) {
    private val ground = den(0.66f)
    private val list = PillList(context)
    private val status = context.label("", 23, 500, white(0.68f)).lines(2)
    private val month = context.label("", 20, 650, white(0.62f)).lines(1)
    private val cards = ArrayList<StoreCard>()
    private var category = "discover"
    private var query = ""
    private var apps = emptyList<StoreApp>()
    private var generation = 0
    private var loading = false
    private var failed = false
    private var lastError: String? = null
    private var openedLinked = false

    private val discoverButton = categoryButton("discover", R.string.store_discover)
    private val gamesButton = categoryButton("games", R.string.store_games)
    private val appsButton = categoryButton("apps", R.string.store_apps)
    private val arcadeButton = categoryButton("arcade", R.string.store_arcade)
    private val purchasedButton = categoryButton("purchased", R.string.store_purchased)
    private val categories = listOf(discoverButton, gamesButton, appsButton, arcadeButton, purchasedButton)

    private val searchButton = PillRow(context, context.getString(R.string.store_search), icon = context.glyph(R.drawable.ic_magnifying_glass_bold), chevron = true) {
        stage.push(TextPage(stage, context.getString(R.string.store_search), query) {
            query = it
            category = "discover"
            reload()
        })
    }
    private val refreshButton = PillRow(context, context.getString(R.string.store_refresh), icon = context.glyph(R.drawable.ic_arrow_clockwise), chevron = true) { reload(force = true) }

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
        apps.firstOrNull()?.let { stage.push(StoreDetailPage(stage, it)) }
    }

    init {
        fill(Shade(context, 0.72f, 0.8f, 0.5f))
        place(context.label(context.getString(R.string.store_title), 56, 750), 96, 38, 1300, 82)
        place(context.label(context.getString(R.string.store_subtitle), 27, 500, white(0.72f)), 100, 124, 1500, 44)
        val mark = Wordmark(context)
        mark.contentDescription = context.getString(R.string.app_name)
        mark.write()
        place(mark, 1480, 42, 340, 96)

        place(navigation, 72, 182, 1776, 72)
        val widths = listOf(250, 210, 190, 220, 260)
        var x = 24
        categories.forEachIndexed { index, button ->
            navigation.place(button, x, 8, widths[index], 56)
            x += widths[index] + 14
        }

        place(filters, 72, 272, 1776, 66)
        filters.place(searchButton, 20, 7, 570, 52)
        filters.place(refreshButton, 610, 7, 360, 52)
        filters.place(month, 1060, 17, 680, 36)
        place(status, 100, 350, 1650, 42)
        place(hero, 72, 396, 1776, 246)
        place(list, 72, 662, 1776, 388 + Ui.below)
        build()
        reload()
    }

    private fun monthName(): String = YearMonth.now().format(DateTimeFormatter.ofPattern("MMMM uuuu", Locale.getDefault()))
    private fun purchasedApps() = StoreLibrary.all(context)

    private fun categoryButton(id: String, label: Int) = PillRow(context, context.getString(label), centered = true) {
        generation++
        loading = false
        category = id
        query = ""
        if (id == "purchased") {
            apps = purchasedApps()
            failed = false
            status.text = if (apps.isEmpty()) context.getString(R.string.store_purchased_empty) else ""
            build()
        } else {
            apps = emptyList()
            failed = false
            reload()
        }
    }

    /** A new request invalidates the old one, so a slow answer cannot replace a newer search. */
    private fun reload(force: Boolean = false) {
        if (category == "purchased") {
            generation++
            loading = false
            apps = purchasedApps()
            build()
            return
        }
        val mine = ++generation
        val wantedQuery = query
        val wantedCategory = category
        loading = true
        failed = false
        lastError = null
        status.text = context.getString(R.string.store_loading)
        build()
        Os.async({ GenStore.search(context, wantedQuery, wantedCategory, force = force) }) { result ->
            if (mine != generation || leaving) return@async
            loading = false
            result.onSuccess { found ->
                apps = found
                Log.i("GenStore", "catalog=${found.size};category=$wantedCategory")
                status.text = if (wantedQuery.isBlank() && wantedCategory == "discover" && found.isNotEmpty()) {
                    context.getString(R.string.store_monthly_status, monthName())
                } else ""
                openLinked()
            }
            result.onFailure { error ->
                failed = true
                lastError = error.message?.take(160) ?: error.javaClass.simpleName
                Log.w("GenStore", "catalog failed", error)
                status.text = context.getString(R.string.store_error)
            }
            build()
        }
    }

    /** tools/tour.sh opens one entry of the same signed catalog directly, so the walk cannot drift. */
    private fun openLinked() {
        if (openPackage.isEmpty() || openedLinked || !tv.gen.os.BuildConfig.DEBUG) return
        openedLinked = true
        val target = apps.firstOrNull { it.id == openPackage || it.packageName == openPackage }
        if (target == null) {
            Log.w("GenStore", "open missing=$openPackage")
            return
        }
        Log.i("GenStore", "open=${target.id}")
        stage.push(StoreDetailPage(stage, target))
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
        month.text = if (category == "discover" && query.isBlank()) {
            context.getString(R.string.store_monthly_picks, monthName())
        } else context.getString(R.string.store_verified_owner)
        hero.monthLabel = if (category == "discover" && query.isBlank()) {
            context.getString(R.string.store_monthly_picks, monthName())
        } else context.getString(R.string.store_featured)
        hero.app = apps.firstOrNull()

        val visible = apps.take(GenStore.MAX_RESULTS)
        visible.chunked(3).forEach { rowApps ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }
            rowApps.forEach { app ->
                val card = StoreCard(context, ground, app) { stage.push(StoreDetailPage(stage, app)) }
                card.layoutParams = LinearLayout.LayoutParams(560.ui, 168.ui).apply { rightMargin = 16.ui }
                row.addView(card)
                cards += card
            }
            list.row(row, 168, 14)
        }
        if (visible.isEmpty() && !loading) {
            if (failed) {
                list.header(context.getString(R.string.store_error))
                // A real reason and one plain action beat a dead end: the walk and the store
                // both stay honest about what failed and how to try again.
                status.text = context.getString(R.string.store_error_cause, lastError ?: context.getString(R.string.store_error))
                val retry = PillRow(context, context.getString(R.string.store_retry)) { reload(force = true) }
                list.row(retry, 74, 14)
            } else list.header(context.getString(if (category == "purchased") R.string.store_purchased_empty else R.string.store_empty))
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

/** A wide featured slab with F-Droid feature artwork, icon and automatic-month context. */
@SuppressLint("ViewConstructor")
private class StoreHero(ctx: Context, scene: GlassScene, open: () -> Unit) : GlassPanel(ctx, scene, 42) {
    private val artwork = StoreArtworkView(ctx).apply { radius(42.u) }
    private val icon = StoreArtworkView(ctx).apply { radius(28.u) }
    private val eyebrow = ctx.label("", 20, 700, white(0.72f)).lines(1)
    private val name = ctx.label("", 43, 750).lines(1)
    private val summary = ctx.label("", 25, 450, white(0.82f)).lines(2)
    private val sourceLabel = ctx.label(ctx.getString(R.string.store_fdroid), 20, 650, white(0.66f)).lines(1)
    private val jelly = Jelly(this)
    private val focus = Spring(0f, 0.28f, 0.72f) {
        val f = it.coerceIn(0f, 1f)
        lit = 0.08f * f
        jelly.lift(1f + 0.008f * f, 1f + 0.022f * f)
    }

    var monthLabel: String = ""
        set(value) {
            field = value
            bind()
        }
    var app: StoreApp? = null
        set(value) {
            field = value
            bind()
        }

    init {
        tint = 0x68101216
        blur = 24.u
        depth = 34.u
        floats = true
        clipChildren = false
        fill(artwork)
        fill(Shade(ctx, 0.82f, 0.30f, 0.82f))
        place(icon, 38, 53, 132, 132)
        place(eyebrow, 196, 30, 1510, 32)
        place(name, 196, 70, 1510, 58)
        place(summary, 196, 137, 1510, 58)
        place(sourceLabel, 196, 204, 1510, 28)
        focusable(focus, open)
        bind()
    }

    private fun bind() {
        val current = app
        eyebrow.text = monthLabel.ifEmpty { context.getString(R.string.store_featured) }
        name.text = current?.name.orEmpty()
        summary.text = current?.summary.orEmpty()
        icon.fallback = current?.name.orEmpty()
        icon.show(current?.icon.orEmpty(), 264)
        val feature = current?.let { it.featureGraphic.ifEmpty { it.tvBanner } }.orEmpty()
        artwork.scaleType = if (feature.isEmpty()) android.widget.ImageView.ScaleType.CENTER_INSIDE else android.widget.ImageView.ScaleType.CENTER_CROP
        artwork.show(if (feature.isEmpty()) current?.icon.orEmpty() else feature, 1400)
        contentDescription = current?.let {
            "${eyebrow.text}: ${it.name}. ${it.summary}. ${context.getString(R.string.store_fdroid)}"
        }.orEmpty()
    }
}

/** A compact app card with its real F-Droid icon and Liquid Glass focus. */
@SuppressLint("ViewConstructor")
private class StoreCard(ctx: Context, scene: GlassScene, private val app: StoreApp, open: () -> Unit) : GlassPanel(ctx, scene, 30) {
    private val icon = StoreArtworkView(ctx).apply { radius(25.u) }
    private val ring = View(ctx).apply {
        background = GradientDrawable().apply {
            cornerRadius = 30.u
            setStroke(3.u.toInt().coerceAtLeast(1), -1)
        }
        alpha = 0f
    }
    private val jelly = Jelly(this)
    private val focus = Spring(0f, 0.28f, 0.72f) {
        val f = it.coerceIn(0f, 1f)
        lit = 0.10f * f
        ring.alpha = f
        jelly.lift(1f + 0.014f * f, 1f + 0.035f * f)
    }

    init {
        tint = 0x48101216
        blur = 14.u
        depth = 20.u
        floats = true
        clipChildren = false
        icon.fallback = app.name
        icon.show(app.icon, 208)
        place(icon, 24, 30, 104, 104)
        place(ctx.label(app.name, 28, 700).lines(1), 150, 22, 382, 42)
        place(ctx.label(app.summary, 20, 450, white(0.74f)).lines(2), 150, 70, 382, 52)
        val category = when (app.category) {
            "games" -> ctx.getString(R.string.store_games)
            "arcade" -> ctx.getString(R.string.store_arcade)
            else -> ctx.getString(R.string.store_apps)
        }
        val facts = listOf(ctx.getString(R.string.store_fdroid), category, app.license).filter { it.isNotEmpty() }.joinToString("  ·  ")
        place(ctx.label(facts, 17, 550, white(0.56f)).lines(1), 150, 130, 382, 26)
        fill(ring)
        focusable(focus, open)
        contentDescription = listOf(app.name, app.summary, facts).filter { it.isNotEmpty() }.joinToString(". ")
    }
}

/** Official artwork, package information and an explicit, verified Android install handoff. */
@SuppressLint("ViewConstructor")
class StoreDetailPage(stage: Stage, private val original: StoreApp) : Page(stage) {
    private val ground = den(0.66f)
    private val actions = PillList(context)
    private val status = context.label("", 24, 500, white(0.78f)).lines(4)
    private val cover = StoreArtworkView(context).apply { radius(30.u) }
    private val icon = StoreArtworkView(context).apply { radius(28.u) }
    private val name = context.label("", 43, 750).lines(1)
    private val sourceLabel = context.label("", 22, 600, white(0.68f)).lines(1)
    private val summary = context.label("", 27, 450, white(0.86f)).lines(3)
    private val facts = context.label("", 20, 500, white(0.60f)).lines(2)
    private val screenshotsTitle = context.label("", 22, 650, white(0.72f)).lines(1)
    private val gallery = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipChildren = false
        clipToPadding = false
    }
    private val galleryRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        clipChildren = false
        clipToPadding = false
    }
    private var resolved = original
    private var resolving = false
    private var loadFailed = false
    private var installButton: PillRow? = null
    private var first: PillRow? = null
    private var request = 0
    @Volatile
    private var installRequest = 0

    init {
        fill(Shade(context, 0.76f, 0.82f, 0.6f))
        place(context.label(context.getString(R.string.store_details), 42, 720), 72, 42, 1200, 64)
        val info = GlassPanel(context, ground, 44).apply {
            tint = 0x38101216
            blur = 18.u
            floats = true
        }
        place(info, 72, 126, 1130, 874 + Ui.below)
        info.place(cover, 28, 26, 1074, 252)
        info.place(icon, 52, 188, 120, 120)
        info.place(name, 196, 292, 890, 58)
        info.place(sourceLabel, 198, 352, 880, 34)
        info.place(summary, 36, 408, 1050, 96)
        info.place(facts, 36, 514, 1050, 58)
        info.place(screenshotsTitle, 36, 590, 1050, 34)
        gallery.addView(galleryRow, FrameLayout.LayoutParams(-2, -1))
        info.place(gallery, 36, 636, 1050, 194)

        val actionPanel = GlassPanel(context, ground, 44).apply {
            tint = 0x58101216
            blur = 24.u
            floats = true
        }
        place(actionPanel, 1230, 126, 618, 548)
        actionPanel.addView(actions, FrameLayout.LayoutParams(-1, -1))
        place(status, 1260, 700, 560, 132)
        place(context.label(context.getString(R.string.store_links_note), 21, 450, white(0.58f)).lines(4), 1260, 848, 560, 120)

        val project = PillRow(context, context.getString(R.string.store_open_project), icon = context.glyph(R.drawable.ic_arrow_square_out), chevron = true) { open(resolved.url) }
        first = project
        actions.row(project, 72)
        installButton = PillRow(context, context.getString(R.string.store_download_install), icon = context.glyph(R.drawable.ic_store_fill), chevron = true) { install() }
        actions.row(installButton!!, 72)
        bindApp()
        rebuildStatus()
        resolve()
    }

    private fun bindApp() {
        val app = resolved
        name.text = app.name
        sourceLabel.text = context.getString(R.string.store_fdroid)
        summary.text = app.summary
        val details = buildList {
            if (app.packageName.isNotEmpty()) add(app.packageName)
            if (app.license.isNotEmpty()) add(app.license)
            app.apk?.versionName?.takeIf { it.isNotEmpty() }?.let { add(it) }
        }
        facts.text = details.joinToString("  ·  ")
        icon.fallback = app.name
        icon.show(app.icon, 240)
        val feature = app.featureGraphic.ifEmpty { app.tvBanner }
        cover.scaleType = if (feature.isEmpty()) android.widget.ImageView.ScaleType.CENTER_INSIDE else android.widget.ImageView.ScaleType.CENTER_CROP
        cover.show(if (feature.isEmpty()) app.icon else feature, 1600)
        galleryRow.removeAllViews()
        screenshotsTitle.text = context.getString(if (app.screenshots.isEmpty()) R.string.store_no_screenshots else R.string.store_screenshots)
        gallery.visibility = if (app.screenshots.isEmpty()) View.GONE else View.VISIBLE
        app.screenshots.forEachIndexed { index, url ->
            val landscape = listOf("tvscreenshots", "seveninchscreenshots", "teninchscreenshots").any { url.lowercase().contains(it) }
            val shot = StoreScreenshot(context, ground, url, context.getString(R.string.store_screenshot, index + 1), landscape) {
                stage.push(StoreGalleryPage(stage, app.name, url))
            }
            val width = if (landscape) 326 else 154
            galleryRow.addView(shot, LinearLayout.LayoutParams(width.ui, 184.ui).apply { rightMargin = 14.ui })
        }
    }

    private fun rebuildStatus() {
        status.text = when {
            resolving -> context.getString(R.string.store_resolving)
            loadFailed -> context.getString(R.string.store_error)
            !resolved.installable -> context.getString(R.string.store_no_apk)
            else -> context.getString(R.string.store_verified_ready, resolved.apk?.versionName.orEmpty())
        }
        installButton?.isEnabled = resolved.installable && !resolving && !loadFailed
    }

    private fun resolve() {
        if (resolving) return
        resolving = true
        val mine = ++request
        rebuildStatus()
        Os.async({ GenStore.resolveApk(context, original) }) { result ->
            if (mine != request || leaving) return@async
            resolving = false
            result.onSuccess {
                resolved = it
                loadFailed = false
                Log.i("GenStore", "resolved=${it.packageName};installable=${it.installable}")
                val apk = it.apk
                if (apk != null) {
                    val abis = if (apk.abis.isEmpty()) "none" else apk.abis.joinToString("|")
                    Log.i("GenStore", "expected=${it.packageName};versionCode=${apk.versionCode};version=${apk.versionName};apk=${apk.fileName};sha256=${apk.sha256};signer=${apk.signer};size=${apk.size};abis=$abis;device=${Build.SUPPORTED_ABIS.joinToString("|")}")
                }
                bindApp()
            }
            result.onFailure { error ->
                loadFailed = true
                Log.w("GenStore", "resolve failed for ${original.packageName}", error)
            }
            rebuildStatus()
        }
    }

    private fun install() {
        if (!resolved.installable) {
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
        if (!resolved.installable) return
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
                    Log.w("GenStore", "install failed for ${resolved.packageName}", it)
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

/** One focusable screenshot in the detail page's horizontal gallery. */
@SuppressLint("ViewConstructor")
private class StoreScreenshot(
    ctx: Context,
    scene: GlassScene,
    url: String,
    description: String,
    landscape: Boolean,
    open: () -> Unit,
) : FrameLayout(ctx) {
    private val ring = View(ctx).apply {
        background = GradientDrawable().apply {
            cornerRadius = 22.u
            setStroke(3.u.toInt().coerceAtLeast(1), -1)
        }
        alpha = 0f
    }
    private val focus = Spring(0f, 0.26f, 0.74f) {
        val f = it.coerceIn(0f, 1f)
        ring.alpha = f
        scaleX = 1f + 0.035f * f
        scaleY = 1f + 0.035f * f
    }

    init {
        clipChildren = false
        contentDescription = description
        val image = StoreArtworkView(ctx).apply {
            radius(20.u)
            scaleType = if (landscape) android.widget.ImageView.ScaleType.CENTER_CROP else android.widget.ImageView.ScaleType.CENTER_INSIDE
            show(url, if (landscape) 652 else 308)
        }
        fill(image)
        fill(ring)
        focusable(focus, open)
    }
}

/** Full-screen, fully contained artwork; Back returns to the app details. */
@SuppressLint("ViewConstructor")
class StoreGalleryPage(stage: Stage, title: String, url: String) : Page(stage) {
    private val artwork = StoreArtworkView(context).apply {
        radius(26.u)
        scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        isFocusable = true
        contentDescription = title
        show(url, 1800)
    }

    init {
        setBackgroundColor(0xe8050609.toInt())
        place(context.label(title, 38, 700), 90, 38, 1500, 58)
        place(artwork, 150, 116, 1620, 860 + Ui.below)
    }

    override fun focusFirst() {
        if (stage.isTop(this)) artwork.requestFocus()
    }

    override fun gone() = Core.deaf(this)
}
