package tv.gen.os.phone

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import org.json.JSONObject
import tv.gen.os.R
import tv.gen.os.cinema.Accounts
import tv.gen.os.cinema.Cinema
import tv.gen.os.cinema.Episode
import tv.gen.os.cinema.Film
import tv.gen.os.cinema.History
import tv.gen.os.cinema.Source
import tv.gen.os.cinema.Title
import tv.gen.os.cinema.Watch
import tv.gen.os.core.Os
import tv.gen.os.core.Ui
import tv.gen.os.glass.Glass
import tv.gen.os.glass.GlassScene
import tv.gen.os.setup.Adb
import tv.gen.os.store.GenStore
import tv.gen.os.store.StoreApp
import tv.gen.os.store.StoreLinks
import tv.gen.os.store.StoreSource
import tv.gen.os.ui.Wordmark
import java.io.IOException

/** Gen TV's touch-first cinema, with the Apple TV-style phone navigation and local TV tools. */
class PhoneActivity : Activity() {
    private enum class Tab(val label: Int, val icon: Int) {
        HOME(R.string.phone_home_title, R.drawable.ic_house_simple_fill),
        GEN(R.string.phone_tab_gen_tv, R.drawable.ic_television_simple_fill),
        STORE(R.string.phone_tab_store, R.drawable.ic_store_fill),
        LIBRARY(R.string.phone_tab_library, R.drawable.ic_film_slate_fill),
        SEARCH(R.string.search, R.drawable.ic_magnifying_glass_bold),
    }

    private lateinit var root: FrameLayout
    private lateinit var glassScene: GlassScene
    private lateinit var list: androidx.recyclerview.widget.RecyclerView
    private lateinit var body: PhoneBody
    private var tabs: FrameLayout? = null
    private var player: PhonePlayer? = null
    private var playerReturn: (() -> Unit)? = null
    private var adbHost: EditText? = null
    private var adbPort: EditText? = null
    private var adbCommand: EditText? = null

    private var tab = Tab.HOME
    private var screen = "home"
    private var navigation = 0
    private var destroyed = false
    private var titles: List<Title> = emptyList()
    private var catalogsLoaded = false
    private var loadingLibrary = false
    private val libraryWaiters = ArrayList<() -> Unit>()
    private var detailTitle: Title? = null
    private var storeSource: StoreSource? = null
    private var storeQuery = ""
    private var storeApps: List<StoreApp> = GenStore.featured()
    private var storeDetail: StoreApp? = null
    private var storeLoaded = false
    private var storeLoading = false
    private var storeFailed = false
    private var storeRequest = 0

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(Os.localized(base))
    }

    private fun s(id: Int, vararg args: Any?): String = getString(id, *args)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Ui.measure(this)
        // Glass reads only this background scene. The UI, including its panels, stays outside the
        // source scene so a lens can never sample its own output recursively.
        glassScene = GlassScene(this)
        glassScene.addView(MobileBackdrop(this), FrameLayout.LayoutParams(-1, -1))
        root = FrameLayout(this)
        root.addView(glassScene, FrameLayout.LayoutParams(-1, -1))
        body = PhoneBody(this)
        list = body.view.apply {
            setPadding(20.dp(this@PhoneActivity), 24.dp(this@PhoneActivity), 20.dp(this@PhoneActivity), 120.dp(this@PhoneActivity))
            clipToPadding = false
        }
        root.addView(list, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        ready(0)
    }

    /** The shared core starts its services in the background; the phone waits for its store. */
    private fun ready(tries: Int) {
        if (destroyed) return
        if (Os.booted) {
            showTab(Tab.HOME)
            return
        }
        if (tries >= 40) {
            begin("error")
            body.addView(this.mobileText(s(R.string.phone_core_failed), 18f))
            return
        }
        Os.main.postDelayed({ ready(tries + 1) }, 250)
    }

    private fun changed() {
        if (destroyed) return
        glassScene.touch()
        root.invalidate()
        Glass.sync()
    }

    private fun clear() {
        player?.view?.let { root.removeView(it) }
        playerReturn = null
        player?.release()
        player = null
        tabs?.let { root.removeView(it) }
        tabs = null
        storeRequest++
        storeLoading = false
        list.visibility = View.VISIBLE
        body.removeAllViews()
        adbHost = null
        adbPort = null
        adbCommand = null
    }

    private fun begin(name: String) {
        navigation++
        clear()
        screen = name
        addTabs()
        body.post { changed() }
    }

    private fun addTabs() {
        val visible = Tab.values()
        val selected = visible.indexOf(tab)
        val bar = mobileTabBar(this, glassScene, visible.map { s(it.label) to it.icon }, selected,
            { index -> showTab(visible[index]) })
        tabs = bar
        root.addView(bar, FrameLayout.LayoutParams(-1, 94.dp(this)).apply { gravity = Gravity.BOTTOM })
    }

    private fun heading(title: String, subtitle: String = "") {
        body.addView(this.mobileText(title, 34f, true))
        if (subtitle.isNotEmpty()) body.addView(this.mobileText(subtitle, 15f, dim = true).apply {
            setPadding(0, 7.dp(this@PhoneActivity), 0, 0)
            maxLines = 3
        })
    }

    private fun brand() {
        val mark = Wordmark(this)
        mark.contentDescription = s(R.string.app_name)
        mark.write()
        body.addView(mark, LinearLayout.LayoutParams(170.dp(this), 70.dp(this)).apply { bottomMargin = 12.dp(this@PhoneActivity) })
    }

    private fun back() {
        body.addView(mobileButton(this, s(R.string.button_back), R.drawable.ic_caret_left, wide = false, scene = glassScene) { goBack() })
    }

    private fun card(title: String, text: String = ""): FrameLayout {
        val card = mobileCard(this, title, text, scene = glassScene)
        card.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12.dp(this@PhoneActivity) }
        body.addView(card)
        return card
    }

    private fun button(text: String, icon: Int? = null, primary: Boolean = false, action: () -> Unit) {
        body.addView(mobileButton(this, text, icon, primary = primary, scene = glassScene, onClick = action))
    }

    private fun say(text: String) {
        if (!destroyed) Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    private fun showTab(next: Tab) {
        if (destroyed) return
        tab = next
        detailTitle = null
        when (next) {
            Tab.HOME -> showHome()
            Tab.GEN -> showGen()
            Tab.STORE -> {
                storeDetail = null
                showStore()
                if (!storeLoaded) loadStore()
            }
            Tab.LIBRARY -> showLibrary()
            Tab.SEARCH -> showSearch()
        }
    }

    private fun showHome() {
        begin("home")
        brand()
        heading(s(R.string.phone_home_title), s(R.string.phone_home_subtitle))
        val featured = titles.firstOrNull { it.background.isNotEmpty() } ?: titles.firstOrNull()
        if (featured != null) addHero(featured, { playTitle(featured) }, { showDetail(featured) })
        else addHero(placeholder(s(R.string.cinema), s(R.string.phone_home_empty)), { showDirect() }, { loadLibrary() }, showInfo = false)

        val history = History.open().filter { it.named }.distinctBy { it.content }
        if (history.isNotEmpty()) addPosterSection(s(R.string.continue_watching), history.map { it.title },
            parts = history.associate { it.content to it.part }, more = { showHistory() })
        val series = titles.filter { it.type == "series" }.take(10)
        val movies = titles.filter { it.type == "movie" }.take(10)
        if (series.isNotEmpty()) addPosterSection(s(R.string.phone_top_series), series, ranked = true, more = { browseType("series") })
        if (movies.isNotEmpty()) addPosterSection(s(R.string.phone_top_movies), movies, ranked = true, more = { browseType("movie") })
        if (titles.isNotEmpty() && series.isEmpty() && movies.isEmpty()) addPosterSection(s(R.string.phone_new_popular), titles.take(12), more = { showLibrary() })
        if (titles.isEmpty()) {
            card(s(R.string.phone_empty), s(R.string.phone_home_empty))
            button(s(R.string.phone_load_library), R.drawable.ic_arrow_clockwise) { loadLibrary() }
            button(s(R.string.phone_direct), R.drawable.ic_plus) { showDirect() }
        }
        ensureLibrary()
    }

    private fun showGen() {
        begin("gen")
        heading(s(R.string.phone_tab_gen_tv), s(R.string.phone_home_subtitle))
        val featured = titles.firstOrNull { it.background.isNotEmpty() } ?: titles.firstOrNull()
        if (featured != null) addHero(featured, { playTitle(featured) }, { showDetail(featured) })
        card(s(R.string.cinema), s(R.string.phone_cinema_subtitle))
        button(s(R.string.phone_load_library), R.drawable.ic_arrow_clockwise) { loadLibrary() }
        button(s(R.string.phone_direct), R.drawable.ic_plus) { showDirect() }

        val target = PhoneLink.tv
        card(s(R.string.phone_tv), target?.let { "${it.name}\n${it.host}:${it.port}" } ?: s(R.string.phone_no_tv))
        button(if (target == null) s(R.string.phone_find_tv) else s(R.string.phone_refresh), R.drawable.ic_wifi_high_bold) { findTV() }
        button(s(R.string.phone_connect_address), R.drawable.ic_network_bold) { showConnect() }
        button(s(R.string.phone_finish_setup)) { openOnTv("access") }
        button(s(R.string.phone_open_store_tv)) { openOnTv("store") }
        button(s(R.string.phone_remote), R.drawable.ic_game_controller_fill) { showRemote() }
        button(s(R.string.phone_adb_setup), R.drawable.ic_keyboard_fill) { showAdb() }
        card(s(R.string.phone_privacy), s(R.string.phone_privacy_note))
        card(s(R.string.phone_account_sync), s(R.string.phone_library_sync_note))
        button(s(R.string.phone_account_sync), R.drawable.ic_arrow_clockwise) { syncAccounts() }
        card(s(R.string.phone_accounts_linked, Accounts.all.count { it.linked }, Accounts.all.size), s(R.string.phone_library_sync_note))
        ensureLibrary()
    }

    private fun showStore() {
        begin("store")
        heading(s(R.string.phone_tab_store), s(R.string.phone_store_note))
        val input = mobileInput(this, s(R.string.store_search_hint), storeQuery)
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                storeQuery = input.text.toString().trim()
                showStore()
                loadStore()
                true
            } else false
        }
        body.addView(input)
        button(s(R.string.store_search), R.drawable.ic_magnifying_glass_bold, primary = true) {
            storeQuery = input.text.toString().trim()
            showStore()
            loadStore()
        }

        val choices = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 12.dp(this@PhoneActivity), 0, 0)
        }
        val sources = listOf(null to s(R.string.store_all), StoreSource.GITHUB to s(R.string.store_github), StoreSource.FDROID to s(R.string.store_fdroid))
        sources.forEach { (source, label) ->
            choices.addView(mobileButton(this, label, primary = storeSource == source, wide = false, scene = glassScene) {
                storeSource = source
                storeApps = GenStore.featured(source)
                storeLoaded = false
                showStore()
                loadStore()
            })
        }
        body.addView(choices)
        button(s(R.string.phone_store_refresh), R.drawable.ic_arrow_clockwise) { loadStore() }
        if (storeLoading) card(s(R.string.store_loading), s(R.string.store_subtitle))
        if (storeFailed) {
            card(s(R.string.store_error), s(R.string.store_empty_hint))
            button(s(R.string.store_refresh), R.drawable.ic_arrow_clockwise) { loadStore() }
        }
        if (storeApps.isEmpty() && !storeLoading) card(s(R.string.store_empty), s(R.string.store_empty_hint))
        else storeApps.take(12).forEach { app ->
            val item = mobileCard(this, app.name, "${app.source.label}  ·  ${app.summary}", scene = glassScene)
            item.isClickable = true
            item.isFocusable = true
            item.contentDescription = "${app.name}. ${app.summary}"
            item.setOnClickListener { showStoreApp(app) }
            item.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12.dp(this@PhoneActivity) }
            body.addView(item)
        }
    }

    private fun showStoreApp(app: StoreApp) {
        begin("store-detail")
        storeDetail = app
        back()
        heading(app.name, app.source.label)
        card(s(R.string.store_details), app.summary)
        card(s(R.string.store_links_note), app.url)
        button(s(R.string.store_open_project), R.drawable.ic_arrow_square_out, primary = true) { openStoreLink(app.url) }
        app.releasesUrl?.let { releases ->
            button(s(R.string.store_open_releases), R.drawable.ic_arrow_clockwise) { openStoreLink(releases) }
        }
    }

    private fun openStoreLink(url: String) {
        if (!StoreLinks.open(this, url)) say(s(R.string.app_failed))
    }

    /** The phone and TV share the same bounded catalogue; only the visible phone list is built. */
    private fun loadStore() {
        if (destroyed) return
        val at = ++storeRequest
        val screenAt = navigation
        val wantedQuery = storeQuery
        val wantedSource = storeSource
        storeLoading = true
        storeFailed = false
        Os.async({ GenStore.search(wantedQuery, wantedSource) }) { result ->
            if (destroyed || at != storeRequest || screenAt != navigation) return@async
            storeLoading = false
            result.onSuccess {
                storeApps = it.ifEmpty { if (wantedQuery.isBlank()) GenStore.featured(wantedSource) else emptyList() }
                storeLoaded = true
            }
            result.onFailure { storeFailed = true }
            if (screen == "store") showStore()
        }
    }

    private fun showLibrary() {
        begin("library")
        heading(s(R.string.phone_tab_library), s(R.string.phone_titles_subtitle))
        button(s(R.string.phone_load_library), R.drawable.ic_arrow_clockwise) { loadLibrary() }
        button(s(R.string.phone_account_sync), R.drawable.ic_arrow_clockwise) { syncAccounts() }
        button(s(R.string.phone_direct), R.drawable.ic_plus) { showDirect() }
        button(s(R.string.phone_connect_address), R.drawable.ic_network_bold) { showConnect() }
        button(s(R.string.phone_remote), R.drawable.ic_game_controller_fill) { showRemote() }
        button(s(R.string.phone_adb_setup), R.drawable.ic_keyboard_fill) { showAdb() }
        val history = History.open().filter { it.named }.distinctBy { it.content }
        if (history.isNotEmpty()) {
            body.addView(this.mobileText(s(R.string.continue_watching), 23f, true).apply { setPadding(0, 20.dp(this@PhoneActivity), 0, 4.dp(this@PhoneActivity)) })
            history.forEach { entry ->
                body.add { mobileTitleItem(this, entry.title, ::changed) { showDetail(entry.title) } }
            }
        }
        if (titles.isEmpty()) card(s(R.string.phone_empty), s(R.string.phone_no_titles))
        else {
            body.addView(this.mobileText(s(R.string.phone_all_titles), 23f, true).apply { setPadding(0, 20.dp(this@PhoneActivity), 0, 4.dp(this@PhoneActivity)) })
            titles.forEach { title -> body.add { mobileTitleItem(this, title, ::changed) { showDetail(title) } } }
        }
        card(s(R.string.phone_privacy), s(R.string.phone_privacy_note))
        ensureLibrary()
    }

    private fun showSearch() {
        begin("search")
        heading(s(R.string.search), s(R.string.phone_search_media_hint))
        val input = mobileInput(this, s(R.string.phone_search_media_hint))
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                search(input.text.toString())
                true
            } else false
        }
        body.addView(input)
        button(s(R.string.search), R.drawable.ic_magnifying_glass_bold, primary = true) { search(input.text.toString()) }
        button(s(R.string.store_search), R.drawable.ic_store_fill) {
            storeQuery = input.text.toString().trim()
            tab = Tab.STORE
            showStore()
            loadStore()
        }
        body.addView(this.mobileText(s(R.string.phone_browse), 23f, true).apply {
            setPadding(0, 22.dp(this@PhoneActivity), 0, 4.dp(this@PhoneActivity))
        })
        button(s(R.string.movies), R.drawable.ic_film_slate_fill) { browseType("movie") }
        button(s(R.string.series), R.drawable.ic_television_simple_fill) { browseType("series") }
        button(s(R.string.continue_watching), R.drawable.ic_play_fill) { showHistory() }
        button(s(R.string.phone_direct), R.drawable.ic_plus) { showDirect() }
    }

    private fun search(query: String) {
        val q = query.trim()
        if (q.isEmpty()) {
            say(s(R.string.phone_search_media_hint))
            return
        }
        say(s(R.string.phone_searching))
        withLibrary {
            val at = navigation
            Os.async({ Cinema.search(q) }) { result ->
                if (destroyed || navigation != at) return@async
                result.onSuccess { showTitleList(q, it) }
                result.onFailure { say(it.message ?: s(R.string.phone_library_failed)) }
            }
        }
    }

    private fun browseType(type: String) {
        withLibrary {
            val filtered = titles.filter { it.type == type }
            showTitleList(if (type == "series") s(R.string.series) else s(R.string.movies), filtered)
        }
    }

    private fun showHistory() {
        begin("results")
        back()
        heading(s(R.string.continue_watching))
        val history = History.open().filter { it.named }.distinctBy { it.content }
        if (history.isEmpty()) card(s(R.string.phone_empty), s(R.string.phone_no_titles))
        else history.forEach { entry -> body.add { mobileTitleItem(this, entry.title, ::changed) { showDetail(entry.title) } } }
    }

    private fun showTitleList(label: String, list: List<Title>) {
        begin("results")
        back()
        heading(label, s(R.string.phone_titles_subtitle))
        if (list.isEmpty()) card(s(R.string.phone_empty), s(R.string.phone_no_results))
        else list.forEach { title -> body.add { mobileTitleItem(this, title, ::changed) { showDetail(title) } } }
    }

    private fun showDetail(title: Title, fetch: Boolean = true) {
        begin("detail")
        detailTitle = title
        val generation = navigation
        back()
        addHero(title, { playTitle(title) }, { if (title.episodes.isNotEmpty()) showEpisodes(title) }, showInfo = false)
        if (title.description.isNotEmpty()) card(s(R.string.info), title.description)
        if (title.type == "series" || title.episodes.isNotEmpty()) button(s(R.string.episodes), R.drawable.ic_film_slate_fill) { showEpisodes(title) }
        if (fetch) Os.async({ Cinema.details(title) }) { result ->
            if (destroyed || generation != navigation) return@async
            val detailed = result.getOrNull() ?: title
            if (detailed.name.isNotEmpty()) showDetail(detailed, fetch = false)
        }
    }

    private fun showEpisodes(title: Title) {
        begin("episodes")
        detailTitle = title
        back()
        heading(title.name, s(R.string.episodes))
        if (title.episodes.isEmpty()) {
            card(s(R.string.phone_empty), s(R.string.phone_no_titles))
            return
        }
        var season = Int.MIN_VALUE
        title.episodes.forEach { episode ->
            if (episode.season != season) {
                season = episode.season
                val label = if (season == 0) s(R.string.specials) else s(R.string.season, season)
                body.add {
                    this.mobileText(label, 23f, true).apply {
                        setPadding(0, 20.dp(this@PhoneActivity), 0, 4.dp(this@PhoneActivity))
                    }
                }
            }
            body.add { mobileEpisodeItem(this, episode, ::changed) { playTitle(title, episode) } }
        }
    }

    private fun addHero(title: Title, play: () -> Unit, open: () -> Unit, showInfo: Boolean = true) {
        val hero = mobileHero(this, title, ::changed, play, open, showInfo, scene = glassScene)
        hero.layoutParams = LinearLayout.LayoutParams(-1, 390.dp(this)).apply { topMargin = 12.dp(this@PhoneActivity) }
        body.addView(hero)
    }

    private fun addPosterSection(
        label: String,
        list: List<Title>,
        ranked: Boolean = false,
        parts: Map<String, Float> = emptyMap(),
        more: (() -> Unit)? = null,
    ) {
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 22.dp(this@PhoneActivity), 0, 4.dp(this@PhoneActivity))
        }
        head.addView(this.mobileText(label, 23f, true), LinearLayout.LayoutParams(0, -2, 1f))
        if (more != null) head.addView(this.mobileText("›", 28f, dim = true).apply {
            isClickable = true
            contentDescription = label
            setOnClickListener { more() }
        })
        body.addView(head)
        val row = mobilePosterRow(this, list, ::changed, { showDetail(it) }, ranked, parts)
        row.layoutParams = LinearLayout.LayoutParams(-1, -2)
        body.addView(row)
    }

    private fun placeholder(name: String, description: String): Title = Title(JSONObject()
        .put("id", "phone-placeholder")
        .put("type", "movie")
        .put("name", name)
        .put("description", description))

    private val mediaScreens = setOf("home", "gen", "library", "search")

    private fun ensureLibrary() {
        if (!catalogsLoaded && !loadingLibrary) loadLibrary()
    }

    private fun withLibrary(after: () -> Unit) {
        if (catalogsLoaded) {
            after()
            return
        }
        libraryWaiters += after
        if (!loadingLibrary) loadLibrary()
    }

    private fun loadLibrary() {
        if (loadingLibrary || destroyed) return
        loadingLibrary = true
        say(s(R.string.phone_loading_library))
        Cinema.prepare { prepared ->
            if (destroyed) return@prepare
            prepared.onFailure {
                loadingLibrary = false
                say(it.message ?: s(R.string.phone_library_failed))
                finishLibrary()
            }
            prepared.onSuccess {
                // Nuvio, Stremio and the media servers all feed the same shelves on both devices.
                Accounts.sync {
                    if (destroyed) return@sync
                    val refs = Cinema.shelves(Cinema.addons(), s(R.string.continue_watching), s(R.string.my_library))
                        .filter { it.browsable && it.id != "going" }
                        .take(6)
                    if (refs.isEmpty()) {
                        loadingLibrary = false
                        catalogsLoaded = true
                        say(s(R.string.phone_no_addon))
                        finishLibrary()
                        return@sync
                    }
                    Os.async({
                        refs.flatMap { ref -> runCatching { Cinema.catalog(ref).take(40) }.getOrDefault(emptyList()) }
                    }) { result ->
                        if (destroyed) return@async
                        result.onSuccess { list ->
                            titles = list.distinctBy { it.id }.take(80)
                            catalogsLoaded = true
                        }
                        result.onFailure { say(it.message ?: s(R.string.phone_library_failed)) }
                        loadingLibrary = false
                        finishLibrary()
                    }
                }
            }
        }
    }

    private fun syncAccounts() {
        val linked = Accounts.all.count { it.linked }
        if (linked == 0) {
            say(s(R.string.phone_accounts_none))
            return
        }
        say(s(R.string.phone_account_sync))
        Accounts.sync { changed ->
            if (destroyed) return@sync
            if (changed) {
                catalogsLoaded = false
                say(s(R.string.phone_accounts_synced))
                if (screen in mediaScreens) showTab(tab)
            } else say(s(R.string.phone_accounts_sync_failed))
        }
    }

    private fun finishLibrary() {
        if (destroyed) return
        val waiting = libraryWaiters.toList()
        libraryWaiters.clear()
        if (waiting.isNotEmpty()) waiting.forEach { it() }
        else if (screen in mediaScreens && catalogsLoaded) showTab(tab)
    }

    private fun findTV() {
        say(s(R.string.phone_finding_tv))
        val at = navigation
        Os.async({ PhoneLink.discover() }) { result ->
            if (destroyed) return@async
            result.onSuccess {
                if (navigation == at && screen == "gen") showGen()
                say(s(R.string.phone_connected, it.name, it.host, it.port))
            }
            result.onFailure { say(it.message ?: s(R.string.phone_tv_not_found)) }
        }
    }

    private fun showConnect() {
        begin("connect")
        back()
        heading(s(R.string.phone_connect_title), s(R.string.phone_connect_note))
        val host = mobileInput(this, s(R.string.phone_tv_address), PhoneLink.tv?.host.orEmpty())
        val port = mobileInput(this, s(R.string.phone_http_port), PhoneLink.tv?.port?.toString() ?: "47638")
        val token = mobileInput(this, s(R.string.phone_connection_key), PhoneLink.tv?.token.orEmpty(), secret = true)
        listOf(host, port, token).forEach { body.addView(it) }
        button(s(R.string.phone_connect), primary = true) {
            val target = runCatching {
                PhoneLink.connect(host.text.toString(), port.text.toString().toInt(), token.text.toString())
            }.getOrNull()
            if (target == null) {
                say(s(R.string.phone_invalid_connection))
                return@button
            }
            val at = navigation
            Os.async({ PhoneLink.request(target, "GET", "/gen/status") }) { result ->
                if (destroyed || navigation != at) return@async
                result.onSuccess { showTab(tab); say(s(R.string.phone_connected_success)) }
                result.onFailure { say(it.message ?: s(R.string.phone_connection_failed)) }
            }
        }
        card(s(R.string.phone_note), s(R.string.phone_key_note))
    }

    private fun openOnTv(destination: String) {
        val target = PhoneLink.tv
        if (target == null) {
            findTV()
            return
        }
        say(s(R.string.phone_sending_tv))
        Os.async({ PhoneLink.request(target, "POST", "/gen/open", JSONObject().put("destination", destination)) }) { result ->
            if (destroyed) return@async
            result.onSuccess { say(s(R.string.phone_opened_tv)) }
            result.onFailure { say(it.message ?: s(R.string.phone_tv_unreachable)) }
        }
    }

    private fun showDirect() {
        begin("direct")
        back()
        heading(s(R.string.cinema), s(R.string.phone_cinema_subtitle))
        val url = mobileInput(this, s(R.string.phone_film_address))
        val title = mobileInput(this, s(R.string.phone_film_name), s(R.string.cinema))
        listOf(url, title).forEach { body.addView(it) }
        button(s(R.string.phone_play), R.drawable.ic_play_fill, primary = true) {
            val address = url.text.toString().trim()
            if (!address.startsWith("http://") && !address.startsWith("https://")) {
                say(s(R.string.phone_http_address))
                return@button
            }
            val source = Source(JSONObject().put("url", address).put("name", title.text.toString()).put("own", true), s(R.string.cinema))
            openPlayer(Film("direct:" + address, title.text.toString(), "", source)) { showDirect() }
        }
        button(s(R.string.phone_load_library), R.drawable.ic_arrow_clockwise) { loadLibrary() }
        body.addView(this.mobileText(s(R.string.phone_cinema_note), 15f, dim = true).apply { setPadding(0, 14.dp(this@PhoneActivity), 0, 0) })
    }

    private fun playTitle(title: Title, episode: Episode? = null) {
        say(s(R.string.phone_finding_source))
        val at = navigation
        Os.async({
            val detailed = detailTitle?.takeIf { it.id == title.id } ?: Cinema.details(title)
            val id = episode?.id ?: detailed.id
            val watch = Watch(detailed, episode)
            val fromServers = Accounts.servers().flatMap { server ->
                runCatching { server.sources(watch) }.getOrDefault(emptyList())
            }
            val fromAddons = Cinema.sourceAddons(detailed.type, id)
                .flatMap { Cinema.sources(it, detailed.type, id) }
            val source = (fromServers + fromAddons).firstOrNull { it.playable } ?: throw IOException(s(R.string.phone_no_source))
            Film(id, episode?.name?.ifEmpty { detailed.name } ?: detailed.name, detailed.facts, source, watch)
        }) { result ->
            if (destroyed || navigation != at) return@async
            result.onSuccess { film ->
                val returnTo: () -> Unit = if (episode != null) {
                    { showEpisodes(film.what?.title ?: title) }
                } else {
                    { showDetail(film.what?.title ?: title, fetch = false) }
                }
                openPlayer(film, returnTo)
            }
            result.onFailure { say(it.message ?: s(R.string.phone_film_failed)) }
        }
    }

    private fun openPlayer(film: Film, returnTo: () -> Unit) {
        clear()
        list.visibility = View.GONE
        playerReturn = returnTo
        val p = PhonePlayer(this, glassScene)
        player = p
        root.addView(p.view, FrameLayout.LayoutParams(-1, -1))
        p.start(film) { closePlayer() }
        changed()
    }

    private fun closePlayer() {
        val returnTo = playerReturn ?: { showTab(tab) }
        clear()
        returnTo()
    }

    private fun showRemote() {
        val target = PhoneLink.tv
        if (target == null) {
            say(s(R.string.phone_connect_first))
            return
        }
        begin("remote")
        back()
        heading(target.name, s(R.string.phone_remote_subtitle, target.host))
        val keys = listOf(
            s(R.string.phone_up) to "DPAD_UP", s(R.string.phone_down) to "DPAD_DOWN", s(R.string.phone_left) to "DPAD_LEFT", s(R.string.phone_right) to "DPAD_RIGHT",
            s(R.string.key_enter) to "ENTER", s(R.string.button_back) to "BACK", s(R.string.button_home) to "HOME",
        )
        keys.forEach { (label, key) -> button(label) { sendKey(key) } }
        button(s(R.string.phone_open_cinema_tv)) { openOnTv("cinema") }
        button(s(R.string.phone_open_store_tv)) { openOnTv("store") }
        button(s(R.string.phone_open_setup_tv)) { openOnTv("access") }
        body.addView(this.mobileText(s(R.string.phone_remote_note), 15f, dim = true).apply { setPadding(0, 14.dp(this@PhoneActivity), 0, 0) })
    }

    private fun sendKey(key: String) {
        if (PhoneLink.tv == null) return
        say(s(R.string.phone_sending_command))
        Os.async({
            PhoneLink.sendKey(key) { runOnUiThread { say(s(R.string.phone_approve_adb)) } }
        }) { result ->
            if (destroyed) return@async
            result.onSuccess { say(s(R.string.phone_command_sent)) }
            result.onFailure { say(it.message ?: s(R.string.phone_command_failed)) }
        }
    }

    private fun showAdb() {
        begin("adb")
        back()
        heading(s(R.string.phone_adb_title), s(R.string.phone_adb_subtitle))
        val address = PhoneLink.adbAddress(PhoneLink.tv)
        adbHost = mobileInput(this, s(R.string.phone_tv_address), address.first)
        adbPort = mobileInput(this, s(R.string.phone_adb_port), address.second.toString())
        adbCommand = mobileInput(this, s(R.string.phone_adb_command))
        listOf(adbHost!!, adbPort!!, adbCommand!!).forEach { body.addView(it) }
        button(s(R.string.phone_apply_setup)) { runAdb(setup = true) }
        button(s(R.string.phone_only_home)) { runAdb(setup = false, command = "cmd package set-home-activity tv.gen.os/.HomeActivity") }
        button(s(R.string.phone_only_keyboard)) { runAdb(setup = false, command = "ime set tv.gen.os/.keyboard.GenKeyboard") }
        button(s(R.string.phone_run_command)) { runAdb(setup = false) }
        body.addView(this.mobileText(s(R.string.phone_adb_note), 14f, dim = true).apply { setPadding(0, 14.dp(this@PhoneActivity), 0, 0) })
    }

    private fun runAdb(setup: Boolean, command: String? = null) {
        val host = adbHost?.text?.toString()?.trim().orEmpty()
        val port = adbPort?.text?.toString()?.toIntOrNull()
        if (host.isEmpty()) {
            say(s(R.string.phone_tv_address_required))
            return
        }
        if (port == null || port !in 1..65535) {
            say(s(R.string.phone_link_adb_address))
            return
        }
        PhoneLink.rememberAdb(host, port)
        say(s(R.string.phone_adb_connecting))
        Os.async({
            Adb.connect(PhoneLink.adbKey(), "Gen TV OS Phone", port, host = host, asking = {
                runOnUiThread { say(s(R.string.phone_approve_adb)) }
            }).use { adb ->
                adb.patience(300_000)
                val commands = if (setup) setupCommands(adb) else listOf(command ?: adbCommand?.text?.toString().orEmpty())
                if (commands.any { it.isBlank() }) throw IOException(s(R.string.phone_adb_empty))
                val output = commands.map { adb.shell(it) }
                val bad = output.firstOrNull { it.code != 0 }
                if (bad != null) throw IOException("ADB: ${bad.text.take(300)}")
                output.joinToString("\n") { it.text }
            }
        }) { result ->
            if (destroyed) return@async
            result.onSuccess { say(s(R.string.phone_adb_done, it.take(500))) }
            result.onFailure { say(it.message ?: s(R.string.phone_adb_failed)) }
        }
    }

    private fun setupCommands(adb: Adb): List<String> {
        val current = adb.shell("settings get secure enabled_accessibility_services").text
        val services = (current.split(':').filter { it.isNotEmpty() && it != "null" } +
            "tv.gen.os/tv.gen.os.system.GenAccessibilityService").distinct().joinToString(":")
        val api = adb.shell("getprop ro.build.version.sdk").text.toIntOrNull() ?: 28
        return buildList {
            add("pm grant tv.gen.os android.permission.WRITE_SECURE_SETTINGS")
            if (api >= 29) add("cmd role add-role-holder android.app.role.HOME tv.gen.os")
            add("cmd package set-home-activity tv.gen.os/.HomeActivity")
            add("settings put secure enabled_accessibility_services '$services'")
            add("settings put secure accessibility_enabled 1")
            add("ime enable tv.gen.os/.keyboard.GenKeyboard")
            add("ime set tv.gen.os/.keyboard.GenKeyboard")
            add("cmd notification allow_dnd tv.gen.os")
            add("settings put secure screensaver_components tv.gen.os/tv.gen.os.system.GenDream")
            add("settings put secure screensaver_enabled 1")
            add("appops set tv.gen.os REQUEST_INSTALL_PACKAGES allow")
        }
    }

    private fun goBack() {
        when {
            player != null -> closePlayer()
            screen == "episodes" -> detailTitle?.let { showDetail(it, fetch = false) } ?: showTab(tab)
            screen == "detail" -> showTab(tab)
            screen == "store-detail" -> showStore()
            screen in setOf("direct", "connect", "remote", "adb", "results", "error") -> showTab(tab)
            tab != Tab.HOME -> showHome()
            else -> super.onBackPressed()
        }
    }

    override fun onBackPressed() = goBack()

    override fun onResume() {
        super.onResume()
        player?.resume()
    }

    override fun onPause() {
        // A companion must not keep audio or a decoder alive in another app.
        player?.pause()
        super.onPause()
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        val changedSize = Ui.measure(this)
        // A running film keeps its player and position. Other pages rebuild at the new canvas size.
        if (changedSize && player == null) recreate() else changed()
    }

    override fun onDestroy() {
        destroyed = true
        if (::body.isInitialized) body.dispose()
        player?.release()
        player = null
        super.onDestroy()
    }
}
