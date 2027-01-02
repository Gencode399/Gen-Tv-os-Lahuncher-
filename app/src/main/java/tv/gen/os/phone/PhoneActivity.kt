package tv.gen.os.phone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import org.json.JSONObject
import org.json.JSONArray
import tv.gen.os.R
import tv.gen.os.ai.Ai
import tv.gen.os.widgets.WidgetSpec
import tv.gen.os.widgets.WidgetStore
import tv.gen.os.widgets.WidgetView
import tv.gen.os.cinema.Accounts
import tv.gen.os.cinema.Cinema
import tv.gen.os.cinema.Episode
import tv.gen.os.cinema.Film
import tv.gen.os.cinema.History
import tv.gen.os.cinema.Source
import tv.gen.os.cinema.Title
import tv.gen.os.cinema.Watch
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.Profile
import tv.gen.os.core.Ui
import tv.gen.os.glass.Glass
import tv.gen.os.glass.GlassScene
import tv.gen.os.settings.Catalog
import tv.gen.os.settings.Looks
import tv.gen.os.settings.Updater
import tv.gen.os.setup.Adb
import tv.gen.os.ui.Wordmark
import java.io.IOException

/** Gen TV's touch-first cinema, with the Apple TV-style phone navigation and local TV tools. */
class PhoneActivity : Activity() {
    private enum class Tab(val label: Int, val icon: Int) {
        HOME(R.string.phone_home_title, R.drawable.ic_house_simple_fill),
        CAST(R.string.phone_cast, R.drawable.ic_cast_fill),
        TV(R.string.phone_tab_tv, R.drawable.ic_television_simple_fill),
        LIBRARY(R.string.phone_tab_library, R.drawable.ic_film_slate_fill),
        CUSTOMIZE(R.string.phone_ai_studio, R.drawable.ic_sparkle_fill),
        // Search stays last: the dock draws the final tab as its detached round lens.
        SEARCH(R.string.search, R.drawable.ic_magnifying_glass_bold),
    }

    private lateinit var root: FrameLayout
    private lateinit var glassScene: GlassScene
    private lateinit var list: androidx.recyclerview.widget.RecyclerView
    private lateinit var body: PhoneBody
    private var tabs: FrameLayout? = null
    private var player: PhonePlayer? = null
    private var playerReturn: (() -> Unit)? = null
    private var scan: PhoneScanView? = null
    private var avatarCam: PhoneAvatarCamView? = null
    private var color: PhoneColorView? = null
    private var cameraWant = ""
    private var watchSeq = 0L
    private var watching = false
    // What the TV is playing for us (Gen Cast), kept current by the ecosystem events and status.
    private var castNowTitle = ""
    private var castNowUrl = ""
    private var bootNoteShown = false
    private var adbHost: EditText? = null
    private var adbPort: EditText? = null
    private var adbCommand: EditText? = null
    // AI Studio: the picture the user chose, the last widget the AI made, and what they typed.
    private var aiImageB64: String? = null
    private var aiImageBytes: ByteArray? = null
    private var aiPreview: WidgetSpec? = null
    private var aiPromptText = ""
    private var advanced: Boolean = false

    private var tab = Tab.HOME
    private val REQ_AI_IMAGE = 47
    private var screen = "home"
    // How this page arrives: +1 pushed deeper, -1 returned, 0 a tab switch. Forward is the default
    // because almost every page here opens from a tap.
    private var navDir = 1
    private var navigation = 0
    private var destroyed = false
    private var titles: List<Title> = emptyList()
    private var catalogsLoaded = false
    private var loadingLibrary = false
    private val libraryWaiters = ArrayList<() -> Unit>()
    private var detailTitle: Title? = null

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
            // Pages carry their own springs; the stock item animator only adds work.
            itemAnimator = null
            setItemViewCacheSize(8)
        }
        root.addView(list, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        ready(0)
    }

    /**
     * The shared core starts its services in the background; the phone waits for its preferences.
     * Waiting never gives up into a dead screen: after a few seconds it says so plainly and
     * keeps waiting, so a slow first boot still lands on the home page by itself.
     */
    private fun ready(tries: Int) {
        if (destroyed) return
        if (Os.booted) {
            arrive()
            return
        }
        if (tries == 8 && !bootNoteShown) {
            bootNoteShown = true
            begin("starting")
            body.addView(this.mobileText(s(R.string.phone_starting), 16f, dim = true))
        }
        Os.main.postDelayed({ ready(tries + 1) }, if (tries < 12) 250 else 1_000)
    }

    /** First landing: the TV's pairing link, when the QR page or the scanner sent one. */
    private fun arrive() {
        val deep = intent?.data?.toString().orEmpty()
        if (deep.startsWith("gentv://pair?")) {
            tab = Tab.TV
            showTV()
            pairFromCode(deep)
        } else {
            showTab(Tab.HOME)
        }
        // Handoff, Gen style: from now on the TV's actions arrive here in the same second.
        watchEvents()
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
        scan?.release()
        scan?.let { root.removeView(it) }
        scan = null
        avatarCam?.release()
        avatarCam?.let { root.removeView(it) }
        avatarCam = null
        color?.release()
        color?.let { root.removeView(it) }
        color = null
        tabs?.let { root.removeView(it) }
        tabs = null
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
        // The TV's page transition, carried over: every screen arrives with a directional spring slide.
        val dir = navDir
        navDir = 1
        list.post { list.pageEnter(dir) }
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
        body.addView(mobileBackButton(this, glassScene) { goBack() })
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
        navDir = 0
        tab = next
        detailTitle = null
        when (next) {
            Tab.HOME -> showHome()
            Tab.CAST -> showCast()
            Tab.TV -> showTV()
            Tab.LIBRARY -> showLibrary()
            Tab.CUSTOMIZE -> showCustomize()
            Tab.SEARCH -> showSearch()
        }
    }

    /** The long-press menu of the reference app: go to the title, share it, forget it. */
    private fun titleMenu(title: Title) {
        if (destroyed) return
        mobileContextMenu(this, glassScene, listOf(
            s(R.string.info) to R.drawable.ic_info,
            s(R.string.phone_share) to R.drawable.ic_share,
            s(R.string.phone_forget) to R.drawable.ic_trash,
            s(R.string.phone_cast) to R.drawable.ic_television_simple_fill,
        )) { index ->
            when (index) {
                1 -> runCatching {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, title.name + " — Gen TV OS")
                    }, s(R.string.phone_share)))
                }
                2 -> {
                    History.forget(title.id)
                    say(s(R.string.phone_forget))
                    if (screen in mediaScreens) showTab(tab)
                }
                3 -> playTitle(title, cast = true)
                else -> showDetail(title)
            }
        }
    }

    /** The film sources the way the reference home shows its channels: artwork plates with names. */
    private fun addChannelsSection() {
        val addons = Cinema.addons().filter { it.on }.take(8)
        if (addons.isEmpty()) return
        val head = sectionHead(s(R.string.channels), s(R.string.phone_channels_note))
        body.addView(head)
        val refs = Cinema.shelves(addons, s(R.string.continue_watching), s(R.string.my_library)).filter { it.browsable }
        val channels = ArrayList<Triple<String, String, () -> Unit>>()
        addons.forEach { addon ->
            val ref = refs.firstOrNull { it.addon.id == addon.id }
            channels.add(Triple(addon.name, "", {
                if (ref != null) {
                    say(s(R.string.phone_loading_library))
                    val at = navigation
                    Os.async({ Cinema.catalog(ref).take(30) }) { result ->
                        if (destroyed || navigation != at) return@async
                        result.onSuccess { showTitleList(ref.name, it) }
                        result.onFailure { say(it.message ?: s(R.string.phone_library_failed)) }
                    }
                } else say(s(R.string.phone_no_addon))
            }))
        }
        val row = mobileChannelRow(this, channels, ::changed)
        row.layoutParams = LinearLayout.LayoutParams(-1, -2)
        body.addView(row)
    }

    private fun sectionHead(label: String, subtitle: String = ""): LinearLayout {
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 22.dp(this@PhoneActivity), 0, 4.dp(this@PhoneActivity))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(mobileText(label, 23f, true))
        if (subtitle.isNotEmpty()) texts.addView(mobileText(subtitle, 13f, dim = true).apply { setPadding(0, 3.dp(this@PhoneActivity), 0, 0) })
        head.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        return head
    }

    private fun showHome() {
        begin("home")
        brand()
        personChip()
        heading(s(R.string.phone_home_title), s(R.string.phone_home_subtitle))
        val featured = titles.firstOrNull { it.background.isNotEmpty() } ?: titles.firstOrNull()
        // No fake hero for an empty library: the honest empty state below asks for a library.
        if (featured != null) addHero(featured, { playTitle(featured) }, { showDetail(featured) })

        val history = History.open().filter { it.named }.distinctBy { it.content }
        if (history.isNotEmpty()) {
            body.addView(sectionHead(s(R.string.continue_watching)))
            val row = mobileRankRow(this, history.map { it.title }, history.associate { it.content to it.part }, ::changed,
                { showDetail(it) }, { titleMenu(it) })
            row.layoutParams = LinearLayout.LayoutParams(-1, -2)
            body.addView(row)
        }
        addChannelsSection()
        val series = titles.filter { it.type == "series" }.take(10)
        val movies = titles.filter { it.type == "movie" }.take(10)
        if (series.isNotEmpty()) addPosterSection(s(R.string.phone_top_series), series, ranked = true, more = { browseType("series") })
        if (movies.isNotEmpty()) addPosterSection(s(R.string.phone_top_movies), movies, ranked = true, more = { browseType("movie") })
        if (titles.isNotEmpty() && series.isEmpty() && movies.isEmpty()) addPosterSection(s(R.string.phone_new_popular), titles.take(12), more = { showLibrary() })
        // The ranked list of the reference app: ten lines, each with its number worn plainly.
        if (titles.size >= 5) {
            body.addView(sectionHead(s(R.string.phone_top_now)))
            val top = mobileTop10List(this, titles.take(10), ::changed) { showDetail(it) }
            body.addView(top, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 4.dp(this@PhoneActivity) })
        }
        if (titles.isEmpty()) {
            card(s(R.string.phone_empty), s(R.string.phone_home_empty))
            button(s(R.string.phone_load_library), R.drawable.ic_arrow_clockwise) { loadLibrary() }
            button(s(R.string.phone_direct), R.drawable.ic_plus) { showDirect() }
        }
        ensureLibrary()
    }

    /** The TV page: connection status, three plain actions, everything else under Advanced. */
    private fun showTV() {
        begin("tv")
        heading(s(R.string.phone_tab_tv), s(R.string.phone_tv_subtitle))
        val target = PhoneLink.tv
        card(
            s(R.string.phone_tv),
            if (target != null) {
                s(R.string.phone_paired_with, target.name) + "\n" + s(R.string.phone_status_connected) + " · " + target.host + ":" + target.port
            } else s(R.string.phone_status_not_connected),
        )
        // The person: create once, tap to edit. The avatar comes from the Tapback generator.
        val person = PhonePerson.load()
        if (person == null) {
            button(s(R.string.phone_person), R.drawable.ic_user_circle_fill) { showPerson() }
        } else personCard(person)
        button(if (target == null) s(R.string.phone_find_tv) else s(R.string.phone_refresh), R.drawable.ic_wifi_high_bold) { findTV() }
        button(s(R.string.phone_scan), R.drawable.ic_magnifying_glass_bold, primary = true) { openScan() }
        if (target != null) {
            button(s(R.string.phone_remote), R.drawable.ic_game_controller_fill) { showRemote() }
            button(s(R.string.color_balance), R.drawable.ic_drop_half_fill) { startColor() }
            button(s(R.string.phone_finish_setup)) { openOnTv("access") }
        }
        val advancedHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 16.dp(this@PhoneActivity), 0, 0)
        }
        advancedHead.addView(this.mobileText(s(R.string.phone_advanced), 19f, true))
        advancedHead.isClickable = true
        advancedHead.contentDescription = s(R.string.phone_advanced)
        advancedHead.setOnClickListener { advanced = !advanced; showTV() }
        body.addView(advancedHead)
        if (advanced) {
            button(s(R.string.phone_connect_address), R.drawable.ic_network_bold) { showConnect() }
            button(s(R.string.phone_adb_setup), R.drawable.ic_keyboard_fill) { showAdb() }
            button(s(R.string.phone_direct), R.drawable.ic_plus) { showDirect() }
        }
        // This phone, the tvOS settings it shares with the TV: profile, appearance, language, update.
        body.addView(sectionHead(s(R.string.phone_this_phone)))
        button(s(R.string.profiles) + " · " + Os.profiles.current.name, R.drawable.ic_users_three_fill) { showProfiles() }
        button(s(R.string.appearance) + " · " + s(Looks.theme(Os.store[Prefs.theme])), R.drawable.ic_paint_brush_fill) { showAppearance() }
        button(s(R.string.language) + " · " + languageLabel(), R.drawable.ic_globe_simple) { showLanguage() }
        button(s(R.string.version) + " · " + Updater.version(this), R.drawable.ic_arrow_clockwise) { checkPhoneUpdate() }
        button(s(R.string.phone_ai_studio) + " · " + s(R.string.widgets), R.drawable.ic_sparkle_fill) { tab = Tab.CUSTOMIZE; showTab(Tab.CUSTOMIZE) }
        ensureLibrary()
    }

    private fun languageLabel(): String {
        val tag = Os.store[Prefs.language]
        return if (tag.isEmpty()) s(R.string.automatic) else Catalog.nativeName(tag)
    }

    /** Gen Cast's own place: the paired TV, what it is playing, and everything one tap can send. */
    private fun showCast() {
        begin("cast")
        heading(s(R.string.phone_cast), s(R.string.phone_cast_subtitle))
        val target = PhoneLink.tv
        if (target == null) {
            card(s(R.string.phone_tv), s(R.string.phone_status_not_connected))
            button(s(R.string.phone_find_tv), R.drawable.ic_wifi_high_bold) { findTV() }
            button(s(R.string.phone_scan), R.drawable.ic_magnifying_glass_bold, primary = true) { openScan() }
            button(s(R.string.phone_connect_address), R.drawable.ic_network_bold) { showConnect() }
            ensureLibrary()
            return
        }
        card(
            s(R.string.phone_tv),
            s(R.string.phone_paired_with, target.name) + "\n" + target.host + ":" + target.port,
        )
        button(s(R.string.phone_remote), R.drawable.ic_game_controller_fill) { showRemote() }
        // Now Playing, the way the TV reports it through the ecosystem core.
        if (castNowTitle.isNotEmpty()) {
            card(s(R.string.phone_cast_now), castNowTitle)
            button(s(R.string.phone_play_pause), R.drawable.ic_play_fill) { sendKey("MEDIA_PLAY_PAUSE") }
            button(s(R.string.phone_cast_stop), R.drawable.ic_pause_fill) { stopCast() }
        } else {
            card(s(R.string.phone_cast_now), s(R.string.phone_cast_nothing))
        }
        button(s(R.string.phone_cast_refresh), R.drawable.ic_arrow_clockwise) { refreshCastStatus() }
        button(s(R.string.phone_open_cinema_tv)) { openOnTv("cinema") }
        // Cast a film from this phone: an address, or anything already in Continue Watching.
        body.addView(sectionHead(s(R.string.phone_cast_from_phone)))
        val url = mobileInput(this, s(R.string.phone_film_address))
        val name = mobileInput(this, s(R.string.cinema))
        body.addView(url)
        body.addView(name)
        button(s(R.string.phone_cast_send_link), R.drawable.ic_cast_fill, primary = true) {
            val address = url.text.toString().trim()
            if (!address.startsWith("http://") && !address.startsWith("https://")) {
                say(s(R.string.phone_http_address))
                return@button
            }
            val filmName = name.text.toString().trim().ifEmpty { s(R.string.cinema) }
            GenCast.send(this, address, filmName) { sent ->
                if (destroyed) return@send
                say(s(if (sent) R.string.phone_cast_sent else R.string.phone_cast_failed))
                if (sent) {
                    castNowTitle = filmName
                    castNowUrl = address
                    if (screen == "cast") showCast()
                }
            }
        }
        val history = History.open().filter { it.named }.distinctBy { it.content }
        if (history.isNotEmpty()) {
            body.addView(sectionHead(s(R.string.continue_watching)))
            val row = mobileRankRow(this, history.map { it.title }, history.associate { it.content to it.part }, ::changed,
                { showDetail(it) }, { titleMenu(it) })
            row.layoutParams = LinearLayout.LayoutParams(-1, -2)
            body.addView(row)
        }
        val recent = GenCast.recent(this)
        if (recent.isNotEmpty()) {
            body.addView(sectionHead(s(R.string.phone_cast_recent)))
            recent.forEach { (filmName, link) ->
                body.add {
                    mobileListItem(this, "", filmName, link.take(72), ::changed, {
                        GenCast.send(this@PhoneActivity, link, filmName) { sent ->
                            if (destroyed) return@send
                            say(s(if (sent) R.string.phone_cast_sent else R.string.phone_cast_failed))
                            if (sent) {
                                castNowTitle = filmName
                                castNowUrl = link
                                if (screen == "cast") showCast()
                            }
                        }
                    })
                }
            }
        }
        ensureLibrary()
        refreshCastStatus()
    }

    /** Asked the TV what it is playing; the Gen Cast place rebuilds only when that changed. */
    private fun refreshCastStatus() {
        val target = PhoneLink.tv ?: return
        Os.async({ PhoneLink.request(target, "GET", "/gen/status") }) { result ->
            if (destroyed) return@async
            val np = result.getOrNull()?.optJSONObject("nowPlaying") ?: return@async
            val title = np.optString("title")
            val link = np.optString("url")
            if (title == castNowTitle && link == castNowUrl) return@async
            castNowTitle = title
            castNowUrl = link
            if (screen == "cast") showCast()
        }
    }

    /** Tells the TV to stop casting and go home; its state clears here through the same answer. */
    private fun stopCast() {
        val target = PhoneLink.tv ?: return
        Os.async({ PhoneLink.request(target, "POST", "/gen/cast/stop") }) { result ->
            if (destroyed) return@async
            result.onSuccess {
                castNowTitle = ""
                castNowUrl = ""
                say(s(R.string.phone_cast_stopped))
                if (screen == "cast") showCast()
            }
            result.onFailure { say(it.message ?: s(R.string.phone_cast_failed)) }
        }
    }

    /** The TV's appearance, on the phone: theme, text size, motion — the same preferences. */
    private fun showAppearance() {
        begin("appearance")
        back()
        heading(s(R.string.appearance), s(R.string.look_note))
        val theme = Os.store[Prefs.theme]
        listOf("dark" to R.string.theme_dark, "light" to R.string.theme_light, "auto" to R.string.automatic).forEach { (value, label) ->
            button((if (value == theme) "✓ " else "") + s(label), if (value == theme) R.drawable.ic_check else null) {
                Os.store[Prefs.theme] = value
                Os.applyProfile()
                recreate()
            }
        }
        val size = Os.store[Prefs.textSize]
        button(s(R.string.text_size) + " · " + (size + 1) + " / " + Ui.TEXT.size, R.drawable.ic_text_aa_bold) {
            Os.store[Prefs.textSize] = (size + 1).coerceAtMost(Ui.TEXT.lastIndex)
            Os.applyProfile()
            recreate()
        }
        val motion = Os.store[Prefs.motion]
        button(s(R.string.motion) + " · " + s(Looks.motion(motion)), R.drawable.ic_waves_fill) {
            val next = when (motion) {
                "calm" -> "fluid"
                "fluid" -> "playful"
                else -> "calm"
            }
            Os.store[Prefs.motion] = next
            Os.applyProfile()
            showAppearance()
        }
        val reduced = Os.store[Prefs.reduceMotion]
        button(s(R.string.reduce_motion) + " · " + s(if (reduced) R.string.off else R.string.on), R.drawable.ic_pause_fill) {
            Os.store[Prefs.reduceMotion] = !reduced
            Os.applyProfile()
            showAppearance()
        }
    }

    /** The phone speaks the TV's language menu, the same saved choice on both devices. */
    private fun showLanguage() {
        begin("language")
        back()
        heading(s(R.string.language))
        val current = Os.store[Prefs.language]
        Catalog.languages(this).forEach { tag ->
            val label = if (tag.isEmpty()) s(R.string.automatic) else Catalog.nativeName(tag)
            button((if (tag == current) "✓ " else "") + label) {
                Os.store[Prefs.language] = tag
                recreate()
            }
        }
    }

    /** The shared profiles: switch between them here, create a new one, PIN where the TV asks. */
    private fun showProfiles() {
        begin("profiles")
        back()
        heading(s(R.string.profiles), s(R.string.profiles_note))
        val current = Os.profiles.current
        Os.profiles.all.forEach { p ->
            val label = (if (p.id == current.id) "✓ " else "") + p.name + if (p.locked) " · PIN" else ""
            button(label, if (p.locked) R.drawable.ic_lock_simple_fill else R.drawable.ic_user_circle_fill) {
                when {
                    p.id == current.id -> say(s(R.string.phone_profile_switched))
                    p.locked -> showProfilePin(p)
                    else -> switchProfile(p)
                }
            }
        }
        val name = mobileInput(this, s(R.string.phone_new_profile))
        body.addView(name)
        button(s(R.string.add_profile), R.drawable.ic_plus, primary = true) {
            val chosen = name.text.toString().trim().take(40)
            if (chosen.isEmpty()) {
                say(s(R.string.phone_new_profile))
                return@button
            }
            Os.profiles.put(Os.profiles.create(chosen))
            showProfiles()
        }
    }

    private fun showProfilePin(p: Profile) {
        begin("profilepin")
        back()
        heading(p.name, s(R.string.enter_pin))
        val pin = mobileInput(this, s(R.string.enter_pin), secret = true)
        body.addView(pin)
        button(s(R.string.enter_pin), R.drawable.ic_lock_simple_fill, primary = true) {
            if (p.unlocks(pin.text.toString())) switchProfile(p) else say(s(R.string.phone_wrong_pin))
        }
    }

    private fun switchProfile(p: Profile) {
        Os.profiles.activate(p.id)
        Os.applyProfile()
        say(s(R.string.phone_profile_switched))
        recreate()
    }

    /** Software updates from the phone, for the phone package — Android confirms the install. */
    private fun checkPhoneUpdate() {
        say(s(R.string.update_checking))
        Updater.check(this) { result ->
            if (destroyed) return@check
            val release = result.getOrNull()
            if (release == null) {
                say(s(R.string.phone_update_current))
                return@check
            }
            begin("update")
            back()
            heading(s(R.string.update), "Gen TV OS " + release.version)
            if (release.notes.isNotEmpty()) card(s(R.string.version), release.notes.take(900))
            button(s(R.string.update_install), R.drawable.ic_arrow_clockwise, primary = true) {
                say(s(R.string.update_downloading))
                Updater.install(this, release) { ok ->
                    if (!destroyed) say(s(if (ok) R.string.phone_update_installing else R.string.update_failed))
                }
            }
        }
    }

    /** A small header row with the person's avatar and name; tapping it opens the account page. */
    private fun personChip() {
        val person = PhonePerson.load()
        val chip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 99f
                setColor(0x24ffffff)
            }
            isClickable = true
            isFocusable = true
            contentDescription = s(R.string.phone_person)
            setPadding(10.dp(this@PhoneActivity), 6.dp(this@PhoneActivity), 16.dp(this@PhoneActivity), 6.dp(this@PhoneActivity))
            setOnClickListener { showPerson() }
        }
        val picture = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 99f
                setColor(0xff2a2d33.toInt())
            }
            clipToOutline = true
        }
        if (person != null) {
            PhonePerson.avatar(this, person, 160) { picture.setImageBitmap(it); changed() }
            chip.addView(picture, LinearLayout.LayoutParams(38.dp(this), 38.dp(this)))
            chip.addView(mobileText(person.name.ifEmpty { s(R.string.phone_person) }, 15f, true).apply { setPadding(12.dp(this@PhoneActivity), 0, 0, 0) })
        } else {
            chip.addView(mobileIcon(R.drawable.ic_user_circle_fill, 20))
            chip.addView(mobileText(s(R.string.phone_person), 14f, true).apply { setPadding(10.dp(this@PhoneActivity), 0, 0, 0) })
        }
        body.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 4.dp(this@PhoneActivity) })
    }

    /** A TV page row with the saved person; tapping opens the account page. */
    private fun personCard(person: PhonePerson.Person) {
        val row = mobileListItem(this, "", person.name.ifEmpty { s(R.string.phone_person) }, s(R.string.phone_person), ::changed, { showPerson() })
        val holder = FrameLayout(this)
        val picture = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 99f
                setColor(0xff2a2d33.toInt())
            }
            clipToOutline = true
        }
        PhonePerson.avatar(this, person, 160) { picture.setImageBitmap(it); changed() }
        holder.addView(picture, FrameLayout.LayoutParams(68.dp(this), 68.dp(this)))
        holder.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 99f }
        (row.getChildAt(0) as? LinearLayout)?.let { group ->
            group.removeViewAt(0)
            group.addView(holder, 0, LinearLayout.LayoutParams(68.dp(this), 68.dp(this)))
        }
        row.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12.dp(this@PhoneActivity) }
        body.addView(row)
    }

    /** Create the phone's person: Tapback avatar, name, and the scan section to reach the TV. */
    private fun showPerson() {
        begin("person")
        back()
        heading(s(R.string.phone_person), s(R.string.phone_person_hint))
        val current = PhonePerson.load() ?: PhonePerson.Person("", PhonePerson.seed(), 4)
        var seed = current.seed
        var color = current.color
        val name = mobileInput(this, s(R.string.phone_person_name), current.name)
        body.addView(name)
        val picture = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 999f
                setColor(0xff2a2d33.toInt())
                setStroke(2.dp(this@PhoneActivity), 0x55ffffff)
            }
            clipToOutline = true
        }
        val box = FrameLayout(this)
        box.addView(picture, FrameLayout.LayoutParams(148.dp(this), 148.dp(this)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        body.addView(box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 14.dp(this@PhoneActivity) })
        fun refresh() {
            PhonePerson.avatar(this@PhoneActivity, PhonePerson.Person(name.text.toString(), seed, color), 320) {
                picture.setImageBitmap(it)
                picture.popIn(0.9f)
                changed()
            }
        }
        refresh()
        button(s(R.string.phone_person_new), R.drawable.ic_arrow_clockwise) { seed = PhonePerson.seed(); refresh() }
        // The avatar can simply be born from the phone's camera: one picture, one person.
        button(s(R.string.phone_person_camera), R.drawable.ic_image_fill) { openAvatarCam() }
        val chips = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val chipViews = ArrayList<View>()
        PhonePerson.colors.forEach { index ->
            val chip = View(this).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(tapbackChip(index))
                }
                isClickable = true
                isFocusable = true
                contentDescription = "${s(R.string.phone_person_avatar)} $index"
                setOnClickListener {
                    color = index
                    refresh()
                    chipViews.forEachIndexed { position, view ->
                        (view.background as? android.graphics.drawable.GradientDrawable)?.setStroke(
                            if (position + 1 == color) 4.dp(this@PhoneActivity) else 1.dp(this@PhoneActivity),
                            if (position + 1 == color) -1 else 0x66ffffff,
                        )
                    }
                }
            }
            chipViews.add(chip)
            row.addView(chip, LinearLayout.LayoutParams(30.dp(this), 30.dp(this)).apply { rightMargin = 10.dp(this@PhoneActivity) })
        }
        chips.addView(row, FrameLayout.LayoutParams(-2, -2))
        body.addView(chips, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12.dp(this@PhoneActivity) })
        button(s(R.string.phone_person_save), null, primary = true) {
            val chosen = name.text.toString().trim().take(40)
            if (chosen.isEmpty()) {
                say(s(R.string.phone_person_name))
                return@button
            }
            PhonePerson.save(PhonePerson.Person(chosen, seed, color))
            say(s(R.string.phone_person_saved))
            showTab(tab)
        }
        // The scan section: one special place to reach the TV, right where the person is made.
        val scanCard = mobileCard(this, s(R.string.phone_scan), s(R.string.phone_scan_note), scene = glassScene)
        scanCard.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16.dp(this@PhoneActivity) }
        body.addView(scanCard)
        button(s(R.string.phone_scan), R.drawable.ic_magnifying_glass_bold, primary = true) { openScan() }
    }

    /** A readable chip colour per Tapback palette slot. */
    private fun tapbackChip(color: Int): Int = when (color) {
        1 -> 0xffc7d0d8.toInt(); 2 -> 0xff9da9c0.toInt(); 3 -> 0xff7c9de0.toInt(); 4 -> 0xff5c7cd9.toInt()
        5 -> 0xff75c9f2.toInt(); 6 -> 0xff63c3a6.toInt(); 7 -> 0xff87c96f.toInt(); 8 -> 0xffe0c763.toInt()
        9 -> 0xffe0a063.toInt(); 10 -> 0xffe07c63.toInt(); 11 -> 0xffd96c8f.toInt(); else -> 0xffa87cd9.toInt()
    }

    /** The camera page: read the TV's QR code, or fall back to typing the address. */
    private fun openScan() {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            showScan()
        } else {
            cameraWant = "scan"
            requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 47637)
        }
    }

    /** The avatar camera: one picture becomes the person's identity. */
    private fun openAvatarCam() {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            showAvatarCam()
        } else {
            cameraWant = "avatar"
            requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 47637)
        }
    }

    private fun showScan() {
        navigation++
        navDir = 1
        clear()
        screen = "scan"
        list.visibility = View.GONE
        val v = PhoneScanView(this, glassScene, { code -> closeScan(code) }, { closeScan(null) })
        scan = v
        root.addView(v, FrameLayout.LayoutParams(-1, -1))
        v.start()
        val dir = navDir
        v.post { v.pageEnter(dir) }
        changed()
    }

    private fun closeScan(code: String?) {
        val answer = code
        scan?.release()
        scan?.let { root.removeView(it) }
        scan = null
        when {
            answer == null -> showTab(tab)
            answer.startsWith("gentv://pair?") -> pairFromCode(answer)
            answer.startsWith("http://") || answer.startsWith("https://") -> openCodePage(answer)
            else -> {
                say(s(R.string.phone_scan_bad))
                showTab(tab)
            }
        }
    }

    /** gentv://pair?host=…&port=…&key=…&name=… — the TV hands the phone its whole identity. */
    private fun pairFromCode(uri: String) {
        val q = android.net.Uri.parse(uri)
        val host = q.getQueryParameter("host").orEmpty()
        val port = q.getQueryParameter("port")?.toIntOrNull() ?: 0
        val key = q.getQueryParameter("key").orEmpty()
        val name = q.getQueryParameter("name").orEmpty().ifEmpty { "Gen TV" }
        val target = runCatching { PhoneLink.connect(host, port, key, name) }.getOrNull()
        if (target == null) {
            say(s(R.string.phone_scan_bad))
            showTab(tab)
            return
        }
        say(s(R.string.phone_pairing))
        val at = navigation
        Os.async({ PhoneLink.request(target, "GET", "/gen/status") }) { result ->
            if (destroyed || navigation != at) return@async
            result.onSuccess { showTV(); say(s(R.string.phone_connected_success)) }
            result.onFailure {
                say(it.message ?: s(R.string.phone_connection_failed))
                showTV()
            }
        }
    }

    /** The avatar camera page: preview, one shutter press, and the person is born. */
    private fun showAvatarCam() {
        navigation++
        navDir = 1
        clear()
        screen = "avatarcam"
        list.visibility = View.GONE
        val v = PhoneAvatarCamView(this, glassScene, { onAvatarCaptured(it) }, { closeAvatarCam() })
        avatarCam = v
        root.addView(v, FrameLayout.LayoutParams(-1, -1))
        v.start()
        val dir = navDir
        v.post { v.pageEnter(dir) }
        changed()
    }

    private fun closeAvatarCam() {
        avatarCam?.release()
        avatarCam?.let { root.removeView(it) }
        avatarCam = null
        showTab(tab)
    }

    /** The TV opened Color Balance: the phone answers with its measuring screen, by itself. */
    private fun startColor() {
        val target = PhoneLink.tv
        if (target == null) {
            say(s(R.string.phone_color_needs_tv))
            return
        }
        Os.async({ PhoneLink.request(target, "POST", "/gen/calibrate/start") }) { result ->
            if (destroyed) return@async
            result.onSuccess {
                // The TV opens its page; this phone opens the measuring screen without another tap.
                openColor()
            }
            result.onFailure { say(it.message ?: s(R.string.phone_color_needs_tv)) }
        }
    }

    private fun openColor() {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            showColor()
        } else {
            cameraWant = "color"
            requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 47637)
        }
    }

    private fun showColor() {
        navigation++
        navDir = 1
        clear()
        screen = "color"
        list.visibility = View.GONE
        val v = PhoneColorView(this, glassScene, 9, { index, rgb -> sendSample(index, rgb) }, { closeColor() })
        color = v
        root.addView(v, FrameLayout.LayoutParams(-1, -1))
        v.start()
        val dir = navDir
        v.post { v.pageEnter(dir) }
        changed()
    }

    private fun sendSample(index: Int, rgb: IntArray) {
        val target = PhoneLink.tv ?: return
        Os.async({
            PhoneLink.request(target, "POST", "/gen/calibrate/sample",
                org.json.JSONObject().put("index", index).put("r", rgb[0]).put("g", rgb[1]).put("b", rgb[2]))
        }) { result ->
            if (destroyed) return@async
            // A measurement the TV could not place is simply measured again.
            result.onFailure { Os.main.post { if (!destroyed && color != null) say(it.message ?: s(R.string.phone_color_failed)) } }
        }
    }

    private fun closeColor() {
        color?.release()
        color?.let { root.removeView(it) }
        color = null
        if (screen == "color") showTab(tab)
    }

    /**
     * The push side of the ecosystem: one long poll held open while the app is alive, the way
     * Handoff holds an ear for the other device. The TV's actions land here in the same second.
     */
    private fun watchEvents() {
        if (destroyed || watching) return
        watching = true
        nextEvent()
    }

    private fun nextEvent() {
        val target = PhoneLink.tv
        if (destroyed) {
            watching = false
            return
        }
        if (target == null) {
            watching = false
            Os.main.postDelayed({ watchEvents() }, 8_000)
            return
        }
        Os.async({ PhoneLink.request(target, "GET", "/gen/events?since=$watchSeq", readMs = 33_000) }) { result ->
            if (destroyed) return@async
            result.onSuccess { o ->
                watchSeq = o.optLong("seq", watchSeq)
                val arr = o.optJSONArray("events")
                if (arr != null) for (i in 0 until arr.length()) hear(arr.optJSONObject(i) ?: continue)
            }
            // A failed poll retries quietly; the link being down must never shout at the person.
            Os.main.postDelayed({ nextEvent() }, if (result.isSuccess) 200 else 4_000)
        }
    }

    /** One event from the TV. Everything the two devices share arrives through here. */
    private fun hear(e: JSONObject) {
        when (e.optString("type")) {
            "calibration" -> Os.main.post {
                if (destroyed) return@post
                when (e.optString("action")) {
                    "start" -> if (screen != "color") openColor()
                    "patch" -> color?.setPatch(
                        e.optInt("index"),
                        IntArray(3) { e.optJSONArray("color")?.optInt(it) ?: 0 },
                    )
                    "done" -> {
                        say(if (e.optBoolean("balanced")) s(R.string.phone_color_done) else s(R.string.phone_color_failed))
                        closeColor()
                    }
                    "abort" -> closeColor()
                }
            }
            "play" -> {
                castNowTitle = e.optString("title")
                castNowUrl = e.optString("url")
                if (screen == "cast") showCast() else say(s(R.string.phone_playing_on_tv, castNowTitle))
            }
            "cast" -> if (e.optString("action") == "stop") {
                castNowTitle = ""
                castNowUrl = ""
                if (screen == "cast") showCast()
            }
        }
    }

    /** The captured picture seeds the person; the name and colour stay as they were. */
    private fun onAvatarCaptured(seed: String) {
        if (seed.isEmpty()) {
            say(s(R.string.phone_avatar_failed))
            showPerson()
            return
        }
        val current = PhonePerson.load() ?: PhonePerson.Person("", seed, 4)
        PhonePerson.save(PhonePerson.Person(current.name, seed, current.color))
        say(s(R.string.phone_avatar_from_camera))
        showPerson()
    }

    /** A TV page URL: the browser shows the TV's own install-and-pair page. */
    private fun openCodePage(url: String) {
        say(s(R.string.phone_scan_page))
        runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
            .onFailure { say(s(R.string.phone_scan_bad)) }
        showTab(tab)
    }

    /** AI Studio: connect any AI provider, describe a widget (with a picture of your own), and put it on this phone and the TV. */
    private fun showCustomize() {
        begin("aistudio")
        heading(s(R.string.phone_ai_studio), s(R.string.phone_ai_settings_note))
        val cfg = Ai.config(this)
        body.addView(sectionHead(s(R.string.phone_ai_provider)))
        val baseField = mobileInput(this, s(R.string.ai_base_url), cfg.baseUrl)
        val modelField = mobileInput(this, s(R.string.ai_model), cfg.model)
        // The key is write-only on screen: filled means "a key is stored", never its value.
        val keyField = mobileInput(this, s(R.string.ai_key), "", secret = true)
        body.addView(baseField)
        body.addView(modelField)
        body.addView(keyField)
        Ai.PRESETS.forEach { (name, base, model) ->
            button(name + " · " + model, R.drawable.ic_sparkle_fill) {
                baseField.setText(base)
                modelField.setText(model)
            }
        }
        fun saveAi(): Ai.Config {
            val key = keyField.text.toString().trim()
            val next = Ai.Config(baseField.text.toString().trim(), modelField.text.toString().trim(), key.ifEmpty { cfg.key })
            Ai.save(this, next)
            return next
        }
        button(s(R.string.phone_ai_save), R.drawable.ic_check) { saveAi(); say(s(R.string.ai_saved)); showCustomize() }
        button(s(R.string.ai_test), R.drawable.ic_wifi_high_bold) {
            val saved = saveAi()
            if (!saved.ready) { say(s(R.string.ai_unconfigured)); return@button }
            Ai.test(this) { r ->
                say(if (r.isSuccess) s(R.string.ai_test_ok) else s(R.string.ai_test_fail, (r.exceptionOrNull()?.message ?: "").take(160)))
            }
        }
        body.addView(sectionHead(s(R.string.ai_generate)))
        if (!cfg.ready) card(s(R.string.ai_unconfigured), "")
        val promptField = mobileInput(this, s(R.string.phone_ai_prompt_hint), aiPromptText)
        promptField.isSingleLine = false
        promptField.maxLines = 3
        body.addView(promptField)
        if (aiImageB64 != null) card(s(R.string.phone_ai_image_attached), s(R.string.phone_ai_image_attached))
        button(if (aiImageB64 == null) s(R.string.phone_ai_choose_image) else s(R.string.phone_ai_choose_image) + " ✓", R.drawable.ic_image_fill) { pickAiImage() }
        button(s(R.string.phone_ai_generate_btn), R.drawable.ic_sparkle_fill, primary = true) {
            aiPromptText = promptField.text.toString()
            val saved = saveAi()
            if (!saved.ready) { say(s(R.string.ai_unconfigured)); return@button }
            if (aiPromptText.isBlank() && aiImageB64 == null) { say(s(R.string.ai_prompt)); return@button }
            say(s(R.string.phone_ai_generating))
            Ai.generateWidget(this, aiPromptText.ifBlank { "A beautiful widget built around the attached image." }, aiImageB64) { r ->
                if (destroyed) return@generateWidget
                r.onSuccess { spec ->
                    aiPreview = spec
                    showCustomize()
                }
                r.onFailure {
                    say(s(R.string.phone_ai_failed, (it.message ?: "").take(160)))
                }
            }
        }
        aiPreview?.let { spec ->
            body.addView(sectionHead(s(R.string.phone_ai_preview)))
            val preview = WidgetView(this, spec, glassScene) {}
            preview.layoutParams = LinearLayout.LayoutParams(-1, 150.dp(this)).apply { topMargin = 10.dp(this@PhoneActivity) }
            body.addView(preview)
            button(s(R.string.phone_ai_add_here), R.drawable.ic_plus, primary = true) {
                val withImage = attachAiImage(spec)
                WidgetStore.add(withImage)
                say(s(R.string.phone_ai_added))
                showCustomize()
            }
            if (PhoneLink.tv != null) {
                button(s(R.string.phone_ai_send_tv_btn), R.drawable.ic_television_simple_fill) {
                    val withImage = attachAiImage(spec)
                    WidgetStore.add(withImage)
                    sendWidgetToTv(withImage) { ok -> if (ok) { say(s(R.string.phone_ai_sent)); showCustomize() } }
                }
            }
        }
        body.addView(sectionHead(s(R.string.widgets_current)))
        val mine = WidgetStore.all()
        if (mine.isEmpty()) {
            card(s(R.string.widgets_empty), s(R.string.widgets_empty_note))
        } else {
            mine.forEach { w ->
                card(w.title.ifEmpty { s(R.string.widget_custom) }, widgetKindWord(w.kind))
                if (PhoneLink.tv != null) {
                    button(s(R.string.phone_ai_send_tv_btn), R.drawable.ic_television_simple_fill) {
                        sendWidgetToTv(w) { ok -> if (ok) say(s(R.string.phone_ai_sent)) }
                    }
                }
                button(s(R.string.phone_ai_remove), R.drawable.ic_trash) {
                    WidgetStore.remove(w.id)
                    if (aiPreview?.id == w.id) aiPreview = null
                    showCustomize()
                }
            }
            if (PhoneLink.tv != null) {
                button(s(R.string.phone_ai_send_all), R.drawable.ic_television_simple_fill, primary = true) {
                    sendAllWidgetsToTv()
                }
            }
        }
    }

    private fun widgetKindWord(kind: String): String = when (kind) {
        "weather" -> s(R.string.widget_weather)
        "continue" -> s(R.string.continue_watching)
        "photos" -> s(R.string.widget_photos)
        "rss" -> s(R.string.widget_news)
        "stat" -> s(R.string.widget_stat)
        "clock" -> s(R.string.widget_clock)
        else -> s(R.string.widget_custom) + " · AI"
    }

    /** If the user brought a picture, the widget keeps it locally; the TV gets the same bytes on send. */
    private fun attachAiImage(spec: WidgetSpec): WidgetSpec {
        val bytes = aiImageBytes ?: return spec
        if (spec.imageUrl.isNotEmpty() || spec.imageFile.isNotEmpty()) return spec
        val f = WidgetStore.imageFile(this, spec.id)
        runCatching { f.writeBytes(bytes) }
        return spec.copy(imageFile = "photo")
    }

    private fun pickAiImage() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        startActivityForResult(Intent.createChooser(intent, s(R.string.phone_ai_choose_image)), REQ_AI_IMAGE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_AI_IMAGE || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        Os.async({
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw java.io.IOException("image")
            val b64 = Ai.jpegBase64(bytes) ?: throw java.io.IOException("image")
            bytes to b64
        }) { r ->
            if (destroyed) return@async
            r.onSuccess { (bytes, b64) ->
                aiImageB64 = b64
                aiImageBytes = runCatching { android.util.Base64.decode(b64, android.util.Base64.NO_WRAP) }.getOrNull() ?: bytes
                say(s(R.string.phone_ai_image_attached))
                showCustomize()
            }.onFailure {
                say(s(R.string.phone_ai_failed, (it.message ?: "").take(160)))
            }
        }
    }

    /** Sends one widget (and its picture, when it has one) to the paired TV. */
    private fun sendWidgetToTv(spec: WidgetSpec, done: (Boolean) -> Unit) {
        val target = PhoneLink.tv ?: return done(false)
        Os.async({
            val image = if (spec.imageFile.isNotEmpty()) {
                val f = WidgetStore.imageFile(this@PhoneActivity, spec.id)
                if (f.exists()) android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP) else ""
            } else ""
            PhoneLink.request(target, "POST", "/gen/widgets/add", JSONObject().put("widget", spec.toJson()))
            if (image.isNotEmpty()) {
                PhoneLink.request(target, "POST", "/gen/widgets/image", JSONObject().put("id", spec.id).put("image", image), 30_000)
            }
            true
        }) { r -> done(r.getOrDefault(false)) }
    }

    private fun sendAllWidgetsToTv() {
        val target = PhoneLink.tv ?: return
        val all = WidgetStore.all()
        Os.async({
            all.forEach { spec ->
                PhoneLink.request(target, "POST", "/gen/widgets/add", JSONObject().put("widget", spec.toJson()))
                if (spec.imageFile.isNotEmpty()) {
                    val f = WidgetStore.imageFile(this@PhoneActivity, spec.id)
                    if (f.exists()) {
                        PhoneLink.request(target, "POST", "/gen/widgets/image",
                            JSONObject().put("id", spec.id).put("image", android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP)), 30_000)
                    }
                }
            }
            true
        }) { r ->
            if (!destroyed && r.isSuccess) { say(s(R.string.phone_ai_sent)); showCustomize() }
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
                body.add { mobileTitleItem(this, entry.title, ::changed, { showDetail(entry.title) }, { titleMenu(entry.title) }) }
            }
        }
        if (titles.isEmpty()) card(s(R.string.phone_empty), s(R.string.phone_no_titles))
        else {
            body.addView(this.mobileText(s(R.string.phone_all_titles), 23f, true).apply { setPadding(0, 20.dp(this@PhoneActivity), 0, 4.dp(this@PhoneActivity)) })
            titles.forEach { title -> body.add { mobileTitleItem(this, title, ::changed, { showDetail(title) }, { titleMenu(title) }) } }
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
        else history.forEach { entry -> body.add { mobileTitleItem(this, entry.title, ::changed, { showDetail(entry.title) }, { titleMenu(entry.title) }) } }
    }

    private fun showTitleList(label: String, list: List<Title>) {
        begin("results")
        back()
        heading(label, s(R.string.phone_titles_subtitle))
        if (list.isEmpty()) card(s(R.string.phone_empty), s(R.string.phone_no_results))
        else list.forEach { title -> body.add { mobileTitleItem(this, title, ::changed, { showDetail(title) }, { titleMenu(title) }) } }
    }

    private fun showDetail(title: Title, fetch: Boolean = true) {
        begin("detail")
        detailTitle = title
        val generation = navigation
        back()
        addHero(title, { playTitle(title) }, { if (title.episodes.isNotEmpty()) showEpisodes(title) }, showInfo = false)
        if (title.description.isNotEmpty()) card(s(R.string.info), title.description)
        if (title.type == "series" || title.episodes.isNotEmpty()) button(s(R.string.episodes), R.drawable.ic_film_slate_fill) { showEpisodes(title) }
        // Gen Cast has a visible place here too, not only in the long-press menu.
        button(s(R.string.phone_cast), R.drawable.ic_cast_fill) { playTitle(title, cast = true) }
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
            body.add { mobileEpisodeItem(this, episode, ::changed, { playTitle(title, episode) }) }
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
        val head = sectionHead(label)
        if (more != null) head.addView(this.mobileText("›", 28f, dim = true).apply {
            isClickable = true
            contentDescription = label
            setOnClickListener { more() }
        })
        body.addView(head)
        val row = mobilePosterRow(this, list, ::changed, { showDetail(it) }, ranked, parts, { titleMenu(it) })
        row.layoutParams = LinearLayout.LayoutParams(-1, -2)
        body.addView(row)
    }

    private val mediaScreens = setOf("home", "tv", "cast", "library", "search")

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
                if (navigation == at && screen == "tv") showTV()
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

    private fun playTitle(title: Title, episode: Episode? = null, cast: Boolean = false) {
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
                if (cast) {
                    GenCast.send(this, film.source.url, film.name) { sent ->
                        say(s(if (sent) R.string.phone_cast_sent else R.string.phone_cast_failed))
                    }
                    return@onSuccess
                }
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
        p.view.post { p.view.pageEnter(1) }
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
            s(R.string.phone_play_pause) to "MEDIA_PLAY_PAUSE", s(R.string.phone_vol_up) to "VOLUME_UP", s(R.string.phone_vol_down) to "VOLUME_DOWN",
        )
        keys.forEach { (label, key) -> button(label) { sendKey(key) } }
        button(s(R.string.phone_open_cinema_tv)) { openOnTv("cinema") }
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
        navDir = -1
        when {
            color != null -> closeColor()
            avatarCam != null -> closeAvatarCam()
            scan != null -> closeScan(null)
            player != null -> closePlayer()
            screen == "episodes" -> detailTitle?.let { showDetail(it, fetch = false) } ?: showTab(tab)
            screen == "detail" -> showTab(tab)
            screen in setOf("appearance", "language", "profiles", "profilepin", "update") -> showTab(Tab.TV)
            screen in setOf("direct", "connect", "remote", "adb", "results", "error", "person") -> showTab(tab)
            tab != Tab.HOME -> showHome()
            else -> super.onBackPressed()
        }
    }

    override fun onBackPressed() = goBack()

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == 47637 && grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            when (cameraWant) {
                "avatar" -> showAvatarCam()
                "color" -> showColor()
                else -> showScan()
            }
        } else {
            say(s(R.string.phone_scan_denied))
            showTab(tab)
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        val deep = intent?.data?.toString().orEmpty()
        if (Os.booted && !destroyed && deep.startsWith("gentv://pair?")) {
            tab = Tab.TV
            showTV()
            pairFromCode(deep)
        }
    }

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
