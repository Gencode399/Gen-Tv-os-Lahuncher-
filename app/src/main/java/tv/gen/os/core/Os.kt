package tv.gen.os.core

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import tv.gen.os.glass.Glass
import tv.gen.os.home.Apps
import java.util.Locale
import java.util.concurrent.Executors

/** Process-wide services shared by the launcher, the global Control Center and the screen saver. */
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
    private val pool = Executors.newFixedThreadPool(4)

    fun boot(application: Application) {
        app = application
        store = Store(application)
        profiles = Profiles(store)
        booted = true
        Ui.measure(application)
        Touch.detect(application)
        sounds = Sounds(application)
        apps = Apps(application)
        applyProfile()
        Thread(tv.gen.os.glass.Ice::load, "ice").start()
        async({ tv.gen.os.setup.Access.heal(application) }) {}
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
        Os.boot(this)
    }
}
