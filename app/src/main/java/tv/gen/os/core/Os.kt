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
    }

    fun applyProfile() {
        Motion.reduced = store[Prefs.reduceMotion]
        Glass.configure()
    }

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
