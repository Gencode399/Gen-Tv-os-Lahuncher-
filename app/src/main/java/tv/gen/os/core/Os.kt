package tv.gen.os.core

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import tv.gen.os.BuildConfig
import tv.gen.os.R
import tv.gen.os.cinema.Accounts
import tv.gen.os.cinema.Images
import tv.gen.os.glass.Glass
import tv.gen.os.home.Apps
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** The parts of the system by name, for everything that uses them. [Core] starts and watches them. */
object Os {
    lateinit var app: Application
        private set
    lateinit var store: Store
        private set
    lateinit var profiles: Profiles
        private set
    lateinit var apps: Apps
        private set
    lateinit var sounds: Sounds
        private set
    var booted = false
        private set

    val main = Handler(Looper.getMainLooper())
    // The phone does not need four simultaneous catalog, artwork and player lookups. Keeping the
    // TV's wider pool avoids changing its established loading behavior.
    private val pool = Executors.newFixedThreadPool(if (BuildConfig.FLAVOR == "phone") 2 else 4)

    /** What the TV can reach right now, kept current by the "network" service. */
    @Volatile var online = true
        private set

    fun boot(application: Application) {
        app = application
        Core.boot(parts())
    }

    /** Every part of Gen OS and what it stands on. TV-only permissions never start on a phone. */
    private fun parts() = buildList {
        add(Core.Service("engine", R.string.core_engine, state = {
            Glass.engine.name + " · " + Glass.tier.name + if (Glass.smooth.median > 0f) " · ${(1 / Glass.smooth.median).roundToInt()} fps" else ""
        }) { Native.load() })
        add(Core.Service("store", R.string.core_store) { store = Store(app) })
        add(Core.Service("profiles", R.string.profiles, listOf("store"), state = { profiles.all.size.toString() }) {
            profiles = Profiles(store)
            booted = true
        })
        add(Core.Service("screen", R.string.core_screen, listOf("store"), state = { "${Ui.width.roundToInt()} × ${Ui.height.roundToInt()}" }) {
            Ui.measure(app)
            Touch.detect(app)
        })
        add(Core.Service("sound", R.string.ui_sounds, listOf("store")) { sounds = Sounds(app) })
        add(Core.Service("apps", R.string.apps, listOf("engine", "profiles"), state = { if (apps.loaded) apps.all().size.toString() else "" }) { apps = Apps(app) })
        add(Core.Service("look", R.string.appearance, listOf("engine", "profiles", "screen")) { applyProfile() })
        if (BuildConfig.FLAVOR != "phone") add(Core.Service("access", R.string.core_access, listOf("store"), early = false) { tv.gen.os.setup.Access.heal(app) })
        add(Core.Service("network", R.string.network, early = false, state = { localized(app).getString(if (online) R.string.connected else R.string.not_connected) }) { watchNetwork() })
        // The phone link (discovery, pairing, Gen Cast) is a core service like everything else:
        // Core starts it when the screen is quiet and starts it again when its bind failed.
        // The phone flavor never listens for TVs.
        if (BuildConfig.FLAVOR != "phone") add(Core.Service("companion", R.string.phone_cast, listOf("store"), early = false,
            state = { if (tv.gen.os.system.CompanionService.running) localized(app).getString(R.string.phone_status_connected) else localized(app).getString(R.string.phone_status_not_connected) }) {
            tv.gen.os.system.CompanionService.start(app)
        })
        add(Core.Service("pictures", R.string.core_pictures, early = false, trim = { Images.trim(it) }, state = { "${Images.held() shr 20} MB" }) {})
        // Memory and device tuning are core services, not a separate Gen Boost screen.
        add(Core.Service("memory", R.string.core_memory, listOf("apps"), early = false, state = { Boost.memory().let { (free, _) -> Boost.size(free) } }) { Boost.start() })
        add(Core.Service("accounts", R.string.core_accounts, listOf("profiles", "network"), early = false, trim = { if (it) Accounts.trim() },
            state = { Accounts.all.count { a -> a.linked }.toString() + "/" + Accounts.all.size }) { Accounts.start() })
    }

    private fun watchNetwork() {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) = change(true)
            override fun onLost(n: Network) = change(false)
            private fun change(now: Boolean) {
                if (now == online) return
                online = now
                Core.note(if (now) "network is back" else "network lost")
                Core.tell(Core.Signal.NETWORK)
                if (now) Core.heal()
            }
        })
        online = cm.activeNetwork != null
    }

    fun applyProfile() {
        Motion.reduced = store[Prefs.reduceMotion]
        Motion.stretch = when (store[Prefs.motion]) {
            "calm" -> 0f
            "playful" -> 1.7f
            else -> 1f
        }
        Ui.text = Ui.TEXT[store[Prefs.textSize].coerceIn(Ui.TEXT.indices)]
        applyTheme()
        Glass.configure()
    }

    /** Automatic follows the clock. Returns true when it changed. */
    fun applyTheme(): Boolean {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val light = when (store[Prefs.theme]) {
            "light" -> true
            "auto" -> hour in 7..18
            else -> false
        }
        return (light != Ui.light).also { Ui.light = light }
    }

    /** Changes with everything the Home Screen draws once and keeps. */
    fun homeLook(): Int = listOf(
        Ui.look, store[Prefs.dockGlass], store[Prefs.showClock], store[Prefs.iconStyle], store[Prefs.iconTint], store[Prefs.iconCorner],
        store[Prefs.iconNames], store[Prefs.focusStyle], store[Prefs.focusLift], store[Prefs.wallBlur], store[Prefs.wallDim],
        store[Prefs.widgetsOn], store[Prefs.widgets].length, store[Prefs.widgets].hashCode(),
    ).hashCode()

    /** Runs [work] off the main thread and delivers its result back on it. */
    fun <T> async(work: () -> T, done: (Result<T>) -> Unit) {
        pool.execute {
            val r = runCatching(work)
            main.post { done(r) }
        }
    }

    fun localized(base: Context): Context {
        val tag = base.applicationContext?.let { if (booted) store[Prefs.language] else it.getSharedPreferences("gen", 0).getString("language", "") }
            ?: base.getSharedPreferences("gen", 0).getString("language", "")
        val c = if (tag.isNullOrEmpty()) base else {
            val locale = Locale.forLanguageTag(tag)
            Locale.setDefault(locale)
            base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocale(locale) })
        }
        Ui.rtl = c.resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
        return c
    }
}

class GenApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // CompanionService moved into Gen OS Core (the "companion" part in Os.parts):
        // it starts with the rest and is restarted by Core when it fails.
        Os.boot(this)
    }

    /** The system is short of memory, or another app came to the front and needs it more. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        Glass.trim()
        if (level >= TRIM_MEMORY_MODERATE) Images.trim(false)
        Core.trim(level >= TRIM_MEMORY_UI_HIDDEN)
    }
}
