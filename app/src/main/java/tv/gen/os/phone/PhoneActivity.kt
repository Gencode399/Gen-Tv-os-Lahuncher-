package tv.gen.os.phone

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import tv.gen.os.R
import tv.gen.os.cinema.Cinema
import tv.gen.os.cinema.Film
import tv.gen.os.cinema.Source
import tv.gen.os.cinema.Title
import tv.gen.os.cinema.Watch
import tv.gen.os.core.Os
import tv.gen.os.core.Ui
import tv.gen.os.glass.Glass
import tv.gen.os.glass.GlassScene
import tv.gen.os.setup.Adb
import tv.gen.os.ui.Wordmark
import java.io.IOException

/** Gen TV's companion: a touch-first cinema, TV remote, and a phone-originated ADB setup. */
class PhoneActivity : Activity() {
    private lateinit var scene: GlassScene
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private var status: TextView? = null
    private var player: PhonePlayer? = null
    private var playerBack: Button? = null
    private var adbHost: EditText? = null
    private var adbPort: EditText? = null
    private var adbCommand: EditText? = null

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(Os.localized(base))
    }

    private fun s(id: Int, vararg args: Any?): String = getString(id, *args)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Ui.measure(this)
        scene = GlassScene(this)
        scene.addView(MobileBackdrop(this), FrameLayout.LayoutParams(-1, -1))
        scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24.dp(this@PhoneActivity), 28.dp(this@PhoneActivity), 24.dp(this@PhoneActivity), 40.dp(this@PhoneActivity))
        }
        scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
        scene.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        setContentView(scene)
        ready(0)
    }

    /** The shared core starts its services in the background; the phone waits for its store. */
    private fun ready(tries: Int) {
        if (Os.booted) {
            showHome()
            return
        }
        if (tries >= 40) {
            body.removeAllViews()
            body.addView(this.mobileText(s(R.string.phone_core_failed), 18f))
            return
        }
        Os.main.postDelayed({ ready(tries + 1) }, 250)
    }

    private fun clear() {
        player?.view?.let { scene.removeView(it) }
        playerBack?.let { scene.removeView(it) }
        playerBack = null
        player?.release()
        player = null
        scroll.visibility = View.VISIBLE
        body.removeAllViews()
        status = null
        adbHost = null
        adbPort = null
        adbCommand = null
        // A new screen must not refract the previous screen's cached snapshot.
        body.post {
            scene.touch()
            scene.invalidate()
            Glass.sync()
        }
    }

    private fun heading(title: String, subtitle: String = "") {
        val mark = Wordmark(this)
        body.addView(mark, LinearLayout.LayoutParams(220.dp(this), 92.dp(this)))
        mark.write()
        body.addView(this.mobileText(title, 30f, true).apply { setPadding(0, 4.dp(this@PhoneActivity), 0, 0) })
        if (subtitle.isNotEmpty()) body.addView(this.mobileText(subtitle, 16f, dim = true).apply { setPadding(0, 6.dp(this@PhoneActivity), 0, 0) })
    }

    private fun back() {
        body.addView(mobileButton(this, scene, s(R.string.button_back)) { showHome() })
    }

    private fun card(title: String, text: String = ""): tv.gen.os.glass.GlassPanel {
        val card = mobileCard(this, scene, title, text)
        card.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12.dp(this@PhoneActivity) }
        body.addView(card)
        return card
    }

    private fun button(text: String, action: () -> Unit) {
        body.addView(mobileButton(this, scene, text, action))
    }

    private fun say(text: String) {
        status?.text = text
        if (status == null) Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    private fun showHome() {
        clear()
        heading(s(R.string.app_name), s(R.string.phone_home_subtitle))
        val target = PhoneLink.tv
        val card = card(s(R.string.phone_tv), target?.let { "${it.name}\n${it.host}:${it.port}" } ?: s(R.string.phone_no_tv))
        // The card's second child is the status line when a body was supplied.
        status = if (target == null) null else (card.getChildAt(0) as LinearLayout).getChildAt(1) as TextView
        button(if (target == null) s(R.string.phone_find_tv) else s(R.string.phone_refresh)) { findTV() }
        button(s(R.string.phone_connect_address)) { showConnect() }
        button(s(R.string.phone_finish_setup)) { openOnTv("access") }
        button(s(R.string.cinema)) { showCinema() }
        button(s(R.string.phone_remote)) { showRemote() }
        button(s(R.string.phone_adb_setup)) { showAdb() }
        card(s(R.string.phone_privacy), s(R.string.phone_privacy_note))
    }

    private fun findTV() {
        say(s(R.string.phone_finding_tv))
        Os.async({ PhoneLink.discover() }) { result ->
            result.onSuccess {
                showHome()
                say(s(R.string.phone_connected, it.name, it.host, it.port))
            }
            result.onFailure { say(it.message ?: s(R.string.phone_tv_not_found)) }
        }
    }

    private fun showConnect() {
        clear()
        heading(s(R.string.phone_connect_title), s(R.string.phone_connect_note))
        back()
        val host = mobileInput(this, s(R.string.phone_tv_address), PhoneLink.tv?.host.orEmpty())
        val port = mobileInput(this, s(R.string.phone_http_port), PhoneLink.tv?.port?.toString() ?: "47638")
        val token = mobileInput(this, s(R.string.phone_connection_key), PhoneLink.tv?.token.orEmpty(), secret = true)
        listOf(host, port, token).forEach { body.addView(it) }
        button(s(R.string.phone_connect)) {
            val target = runCatching {
                PhoneLink.connect(host.text.toString(), port.text.toString().toInt(), token.text.toString())
            }.getOrNull()
            if (target == null) {
                say(s(R.string.phone_invalid_connection))
                return@button
            }
            Os.async({ PhoneLink.request(target, "GET", "/gen/status") }) { result ->
                result.onSuccess { showHome(); say(s(R.string.phone_connected_success)) }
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
            result.onSuccess { say(s(R.string.phone_opened_tv)) }
            result.onFailure { say(it.message ?: s(R.string.phone_tv_unreachable)) }
        }
    }

    private fun showCinema() {
        clear()
        heading(s(R.string.cinema), s(R.string.phone_cinema_subtitle))
        back()
        val url = mobileInput(this, s(R.string.phone_film_address))
        val title = mobileInput(this, s(R.string.phone_film_name), s(R.string.cinema))
        listOf(url, title).forEach { body.addView(it) }
        button(s(R.string.phone_play)) {
            val address = url.text.toString().trim()
            if (!address.startsWith("http://") && !address.startsWith("https://")) {
                say(s(R.string.phone_http_address))
                return@button
            }
            val source = Source(JSONObject().put("url", address).put("name", title.text.toString()).put("own", true), s(R.string.cinema))
            openPlayer(Film("direct:" + address, title.text.toString(), "", source))
        }
        button(s(R.string.phone_load_library)) { loadCatalog() }
        status = this.mobileText(s(R.string.phone_cinema_note), 15f, dim = true)
        status?.let { body.addView(it) }
    }

    private fun loadCatalog() {
        say(s(R.string.phone_loading_library))
        Cinema.prepare { prepared ->
            prepared.onFailure { say(it.message ?: s(R.string.phone_library_failed)) }
            prepared.onSuccess {
                Os.async({
                    val addon = Cinema.addons().firstOrNull { a -> a.catalogs.any { it.browsable } }
                        ?: throw IOException(s(R.string.phone_no_addon))
                    val catalog = addon.catalogs.first { it.browsable }
                    Cinema.catalog(catalog)
                }) { result ->
                    result.onSuccess { showTitles(it) }
                    result.onFailure { say(it.message ?: s(R.string.phone_library_failed)) }
                }
            }
        }
    }

    private fun showTitles(titles: List<Title>) {
        clear()
        heading(s(R.string.cinema), s(R.string.phone_titles_subtitle))
        back()
        if (titles.isEmpty()) card(s(R.string.phone_empty), s(R.string.phone_no_titles))
        titles.take(40).forEach { title -> button(title.name.ifEmpty { title.id }) { openTitle(title) } }
    }

    private fun openTitle(title: Title) {
        say(s(R.string.phone_finding_source))
        Os.async({
            val detailed = Cinema.details(title)
            val source = Cinema.sourceAddons(detailed.type, detailed.id)
                .flatMap { Cinema.sources(it, detailed.type, detailed.id) }
                .firstOrNull { it.playable } ?: throw IOException(s(R.string.phone_no_source))
            Film(detailed.id, detailed.name, detailed.facts, source, Watch(detailed, null))
        }) { result ->
            result.onSuccess { openPlayer(it) }
            result.onFailure { say(it.message ?: s(R.string.phone_film_failed)) }
        }
    }

    private fun openPlayer(film: Film) {
        clear()
        scroll.visibility = View.GONE
        val p = PhonePlayer(this)
        player = p
        scene.addView(p.view, FrameLayout.LayoutParams(-1, -1))
        val back = Button(this).apply {
            text = s(R.string.button_back)
            setTextColor(Color.WHITE)
            setBackgroundColor(0x66000000.toInt())
            setOnClickListener { closePlayer() }
            contentDescription = s(R.string.button_back)
        }
        playerBack = back
        scene.addView(back, FrameLayout.LayoutParams(100.dp(this), 48.dp(this)).apply {
            leftMargin = 16.dp(this@PhoneActivity)
            topMargin = 16.dp(this@PhoneActivity)
        })
        p.start(film)
    }

    private fun closePlayer() {
        player?.release()
        player = null
        showCinema()
    }

    private fun showRemote() {
        val target = PhoneLink.tv
        if (target == null) {
            say(s(R.string.phone_connect_first))
            return
        }
        clear()
        heading(target.name, s(R.string.phone_remote_subtitle, target.host))
        back()
        val keys = listOf(
            s(R.string.phone_up) to "DPAD_UP", s(R.string.phone_down) to "DPAD_DOWN", s(R.string.phone_left) to "DPAD_LEFT", s(R.string.phone_right) to "DPAD_RIGHT",
            s(R.string.key_enter) to "ENTER", s(R.string.button_back) to "BACK", s(R.string.button_home) to "HOME",
        )
        keys.forEach { (label, key) -> button(label) { sendKey(key) } }
        button(s(R.string.phone_open_cinema_tv)) { openOnTv("cinema") }
        button(s(R.string.phone_open_setup_tv)) { openOnTv("access") }
        status = this.mobileText(s(R.string.phone_remote_note), 15f, dim = true)
        status?.let { body.addView(it) }
    }

    private fun sendKey(key: String) {
        if (PhoneLink.tv == null) return
        say(s(R.string.phone_sending_command))
        Os.async({
            PhoneLink.sendKey(key) { runOnUiThread { say(s(R.string.phone_approve_adb)) } }
        }) { result ->
            result.onSuccess { say(s(R.string.phone_command_sent)) }
            result.onFailure { say(it.message ?: s(R.string.phone_command_failed)) }
        }
    }

    private fun showAdb() {
        clear()
        heading(s(R.string.phone_adb_title), s(R.string.phone_adb_subtitle))
        back()
        val address = PhoneLink.adbAddress(PhoneLink.tv)
        adbHost = mobileInput(this, s(R.string.phone_tv_address), address.first)
        adbPort = mobileInput(this, s(R.string.phone_adb_port), address.second.toString())
        adbCommand = mobileInput(this, s(R.string.phone_adb_command))
        listOf(adbHost!!, adbPort!!, adbCommand!!).forEach { body.addView(it) }
        button(s(R.string.phone_apply_setup)) { runAdb(setup = true) }
        button(s(R.string.phone_only_home)) { runAdb(setup = false, command = "cmd package set-home-activity tv.gen.os/.HomeActivity") }
        button(s(R.string.phone_only_keyboard)) { runAdb(setup = false, command = "ime set tv.gen.os/.keyboard.GenKeyboard") }
        button(s(R.string.phone_run_command)) { runAdb(setup = false) }
        status = this.mobileText(s(R.string.phone_adb_note), 14f, dim = true)
        status?.let { body.addView(it) }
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

    override fun onBackPressed() {
        if (player != null) closePlayer() else super.onBackPressed()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }
}
