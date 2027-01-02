package tv.gen.os

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Bundle
import android.os.LocaleList
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.Ui
import tv.gen.os.home.ProfilePage
import tv.gen.os.home.SearchPage
import tv.gen.os.setup.SetupPage
import tv.gen.os.ui.Stage

/** The only activity. Android starts it for the Home button; everything inside is drawn by [Stage]. */
class HomeActivity : Activity() {
    internal lateinit var stage: Stage
        private set

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            stage.wake()
        }
    }

    /** The device's own languages, whatever Gen itself is set to. */
    private var locales: LocaleList? = null

    override fun attachBaseContext(base: Context) {
        locales = base.resources.configuration.locales
        super.attachBaseContext(Os.localized(base))
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Ui.measure(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        if (Ui.zoom > 1) {
            window.setGravity(android.view.Gravity.TOP or android.view.Gravity.LEFT)
            window.setLayout((Ui.width * Ui.scale).toInt(), (Ui.height * Ui.scale).toInt())
        }
        fullscreen()
        stage = Stage(this) { recreate() }
        setContentView(stage)
        // A saved color balance covers everything Gen draws, from the first frame of this activity on.
        tv.gen.os.core.Ecosystem.apply(stage)
        val setupDone = Os.store[Prefs.setupDone]
        if (setupDone) stage.openHome() else stage.push(SetupPage(stage))
        // A discovery request must still be answerable during first-run setup; the store may be
        // browsed before setup too (the release smoke counts on it, and so does a curious owner).
        if (setupDone || intent?.getStringExtra(GO) == "store" || intent?.getStringExtra(GO)?.startsWith("companion:") == true) route(intent)
        registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_ON))
    }

    @Suppress("DEPRECATION")
    private fun fullscreen() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (has) fullscreen()
    }

    /**
     * A folded phone or another HDMI resolution has a different canvas, another device language other texts.
     * Everything else (a SIM card being read, a new font size) must not throw away the page somebody is on.
     */
    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        val spoken = c.locales != locales
        locales = c.locales
        if (Ui.measure(this) || spoken) recreate()
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        val requested = i.getStringExtra(GO)
        // Do not navigate Home first: the request belongs above whatever screen is in front.
        if (requested?.startsWith("companion:") == true) {
            route(i)
            return
        }
        if (!Os.store[Prefs.setupDone]) return
        // Twice in a row, like the double press on Apple's remote.
        val plain = !i.hasExtra(GO) || i.getStringExtra(GO).isNullOrEmpty()
        val now = SystemClock.uptimeMillis()
        if (plain && now - homeAt < 600) {
            homeAt = 0L
            return stage.openSwitcher()
        }
        homeAt = if (plain) now else 0L
        stage.home()
        route(i)
    }

    private var homeAt = 0L

    /** Requests from the global Control Center. */
    private fun route(i: Intent?) {
        val go = i?.getStringExtra(GO) ?: return
        i.removeExtra(GO)
        if (go.startsWith("companion:")) {
            tv.gen.os.system.CompanionService.ask(stage, go.substringAfter(':'))
            return
        }
        if (stage.guarded) return
        when {
            go == "search" -> stage.push(SearchPage(stage))
            go == "profiles" -> stage.push(ProfilePage(stage))
            go == "switcher" -> stage.openSwitcher()
            go.startsWith("profile:") -> Os.profiles.all.firstOrNull { it.id == go.substringAfter(':') }?.let { stage.choose(it) }
            go == "control" -> stage.openControl()
            go == "cinema" -> stage.openCinema()
            BuildConfig.FLAVOR == "tv" && go == "store" -> stage.push(tv.gen.os.store.StorePage(stage))
            // Test hook for tools/tour.sh: one signed-catalog entry, whatever the month puts first.
            BuildConfig.FLAVOR == "tv" && BuildConfig.DEBUG && go.startsWith("store/") ->
                stage.push(tv.gen.os.store.StorePage(stage, go.substringAfter("store/")))
            go == "access" -> stage.push(tv.gen.os.setup.AccessPage(stage))
            go == "calibrate" -> stage.push(tv.gen.os.settings.CalibrationPage(stage))
            go == "film" -> {
                val url = i.getStringExtra(FILM_URL).orEmpty()
                val title = i.getStringExtra(FILM_TITLE).orEmpty().take(200).ifEmpty { "Gen Cinema" }
                val valid = runCatching {
                    val u = java.net.URL(url)
                    (u.protocol == "http" || u.protocol == "https") && u.host.isNotEmpty() && url.length <= 8192
                }.getOrDefault(false)
                if (valid) {
                    val source = tv.gen.os.cinema.Source(org.json.JSONObject().put("url", url).put("name", title), "Gen TV OS")
                    tv.gen.os.core.Ecosystem.nowPlaying(title, url)
                    tv.gen.os.cinema.play(stage, tv.gen.os.cinema.Film("companion:" + url, title, "", source))
                }
            }
            // Test hook for tools/tour.sh; absent from release builds.
            BuildConfig.DEBUG && go.startsWith("play:") ->
                tv.gen.os.cinema.play(stage, tv.gen.os.cinema.Film("test", go.substringAfter('#', "Test"), "", tv.gen.os.cinema.Source(org.json.JSONObject().put("url", go.removePrefix("play:").substringBefore('#')), "Test")))
            BuildConfig.DEBUG && go.startsWith("link:") ->
                stage.push(tv.gen.os.cinema.LinkPage(stage, tv.gen.os.cinema.LinkPage.Mode.valueOf(go.removePrefix("link:"))))
            go.startsWith("settings") -> stage.openSettings(go.substringAfter('/', ""))
        }
    }

    override fun onResume() {
        super.onResume()
        current = this
        stage.active = true
        // Whatever ran before may have left the TV short of memory. First the Home Screen, then the cleaning.
        tv.gen.os.core.Os.main.postDelayed({
            if (!stage.active) return@postDelayed
            tv.gen.os.core.Boost.ifShort()
            tv.gen.os.core.Boost.autoTune()
        }, 1500)
    }

    override fun onPause() {
        stage.active = false
        if (current === this) current = null
        super.onPause()
    }

    override fun onDestroy() {
        unregisterReceiver(screen)
        super.onDestroy()
    }

    companion object {
        private const val GO = "tv.gen.os.GO"
        private const val FILM_URL = "tv.gen.os.FILM_URL"
        private const val FILM_TITLE = "tv.gen.os.FILM_TITLE"
        internal var current: HomeActivity? = null
            private set

        /** True when the launcher is in front and showed its own Control Center. */
        @JvmStatic
        fun openControl(): Boolean {
            val a = current ?: return false
            a.stage.openControl()
            return true
        }

        /** A picture of this window for the keyboard above it. False when Gen is not in front. */
        fun picture(got: (android.graphics.Bitmap?) -> Unit): Boolean {
            val w = current?.window ?: return false
            val v = w.decorView
            if (v.width < 1 || v.height < 1) return false
            val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
            return runCatching {
                android.view.PixelCopy.request(w, b, { r -> got(b.takeIf { r == android.view.PixelCopy.SUCCESS }) }, Os.main)
            }.isSuccess
        }

        /** The look was changed from the panel above another app. */
        fun changed() {
            current?.stage?.renew()
        }

        fun open(ctx: Context, go: String) = ctx.startActivity(
            Intent(ctx, HomeActivity::class.java).putExtra(GO, go).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )

        /** A token-protected companion request opens the same player, not a second implementation. */
        fun openFilm(ctx: Context, url: String, title: String) = ctx.startActivity(
            Intent(ctx, HomeActivity::class.java).putExtra(GO, "film")
                .putExtra(FILM_URL, url).putExtra(FILM_TITLE, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )

        fun restartProcess(ctx: Context) {
            ctx.startActivity(Intent(ctx, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            Runtime.getRuntime().exit(0)
        }
    }
}
