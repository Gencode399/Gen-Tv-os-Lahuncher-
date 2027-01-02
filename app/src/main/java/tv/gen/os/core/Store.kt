package tv.gen.os.core

import android.content.Context
import android.content.SharedPreferences

/** A typed setting. Profile settings are stored once per profile. */
class Pref<T : Any>(val key: String, val def: T, val perProfile: Boolean = true)

object Prefs {
    // Device
    val setupDone = Pref("setup.done", false, false)
    val language = Pref("language", "", false)
    val deviceName = Pref("device.name", "Gen TV", false)
    /** The color balance correction, twelve numbers: a 3×3 matrix and an offset per channel. Empty means untouched. */
    val colorCoef = Pref("color.coef", "", false)
    val quality = Pref("glass.quality", "auto", false)
    val autoTier = Pref("glass.auto", -1, false)
    /** "auto", or "shader", "mesh" and "cpu" to insist on one. */
    val engine = Pref("glass.engine", "auto", false)
    /** The graphics chip turned out too slow for the shader. */
    val engineWeak = Pref("glass.weak", false, false)
    val askProfile = Pref("profiles.ask", true, false)
    val globalControl = Pref("control.global", true, false)
    val homeButton = Pref("home.button", true, false)
    val controlKey = Pref("control.key", "home", false)
    val sleepAfter = Pref("sleep.after", 0, false)
    val updateCheck = Pref("update.auto", true, false)
    val boostAuto = Pref("boost.auto", true, false)
    /** Packages Gen Boost never closes, one per line. */
    val boostKeep = Pref("boost.keep", "", false)
    /** How many apps were optimised, empty = none. */
    val boostDone = Pref("boost.done", "", false)

    // Profile
    val wallpaper = Pref("home.wallpaper", "alpine")
    val topShelf = Pref("home.shelf", "app")
    val columns = Pref("home.columns", 6)
    val order = Pref("home.order", "")
    val hidden = Pref("home.hidden", "")
    val clock24 = Pref("clock.24", true)
    val sounds = Pref("sounds", true)
    /** 0 = almost invisible glass, 25 = like tvOS, 100 = solid. */
    val glassOpacity = Pref("glass.opacity", 25)
    val glassFrost = Pref("glass.frost", 100)
    val refraction = Pref("glass.bend", 100)
    val glassEdge = Pref("glass.edge", 100)
    val motion = Pref("motion.style", "fluid")
    val theme = Pref("theme", "dark")
    val textSize = Pref("text.size", 2)
    val focusStyle = Pref("focus.style", "lift")
    val focusLift = Pref("focus.lift", 100)
    val iconStyle = Pref("icon.style", "color")
    val iconTint = Pref("icon.tint", 0)
    val iconCorner = Pref("icon.corner", 17)
    val iconNames = Pref("icon.names", "focus")
    val dockGlass = Pref("dock.glass", true)
    /** The Home Screen widgets, as one JSON array (widgets/WidgetStore). Device-level: the home is shared. */
    val widgets = Pref("home.widgets", "", false)
    /** Whether the widget shelf shows on the Home Screen at all. */
    val widgetsOn = Pref("home.widgetsOn", true, false)
    val showClock = Pref("home.clock", true)
    val folders = Pref("home.folders", "")
    /** Gen Keyboard: "grid" is a compact block, "line" one long row of letters as on tvOS. */
    val keyLayout = Pref("keyboard.layout", "grid", false)
    val keyPlace = Pref("keyboard.place", "center", false)
    val recent = Pref("home.recent", "")
    val wallShuffle = Pref("home.shuffle", "off")
    val wallBlur = Pref("home.blur", 0)
    val wallDim = Pref("home.dim", 0)
    val reduceMotion = Pref("a11y.motion", false)
    val reduceTransparency = Pref("a11y.transparency", false)
    val boldText = Pref("a11y.bold", false)
    val contrast = Pref("a11y.contrast", false)
    val saverAfter = Pref("saver.after", 5)
    /** "scenes" keeps the landscape/provider saver; "dog" uses the original Canvas animation. */
    val saverStyle = Pref("saver.style", "scenes")
    /** Scenes to show, separated by commas; empty = all. */
    val saverScenes = Pref("saver.scenes", "")
    val saverShuffle = Pref("saver.shuffle", true)
    val saverClock = Pref("saver.clock", true)
    val saverPlace = Pref("saver.place", true)
    /** A Projectivy wallpaper description; empty keeps Gen Dream's own scenes. */
    val saverProjectivy = Pref("saver.projectivy", "")
    val homeIconPack = Pref("home.icon_pack", "")
    val doNotDisturb = Pref("dnd", false)
    val addons = Pref("cinema.addons", "")
    val progress = Pref("cinema.progress", "")
    val history = Pref("cinema.history", "")
    val plugins = Pref("cinema.plugins", "")
    val pluginsOff = Pref("cinema.plugins.off", "")
    val addonsOff = Pref("cinema.addons.off", "")
    /** Which person of the Nuvio account this profile is; 0 = not chosen yet. */
    val nuvioPerson = Pref("cinema.nuvio.person", 0)
    val nuvioName = Pref("cinema.nuvio.name", "")
    val nuvioLibrary = Pref("cinema.nuvio.library", "")
    val nuvioUnsent = Pref("cinema.nuvio.unsent", "")
    val nuvioServer = Pref("nuvio.server", "", false)
    val resume = Pref("cinema.resume", true)
    /** "outline", "classic", "large", "clear", or "own" for the five below. */
    val captions = Pref("cinema.captions", "outline")
    val captionSize = Pref("captions.size", 100)
    val captionFont = Pref("captions.font", "sans")
    val captionColor = Pref("captions.color", "white")
    val captionBack = Pref("captions.back", "black")
    val captionOpacity = Pref("captions.opacity", 60)
    /** Clearer speech in films: 0 off, 1 more, 2 most. */
    val speech = Pref("cinema.speech", 0)
    val softSound = Pref("cinema.soft", false)
}

class Store(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("gen", Context.MODE_PRIVATE)
    private val listeners = LinkedHashMap<Any, (Pref<*>) -> Unit>()
    var profileId = "main"

    private fun key(p: Pref<*>, profile: String = profileId) = if (p.perProfile) "$profile/${p.key}" else p.key

    @Suppress("UNCHECKED_CAST")
    operator fun <T : Any> get(p: Pref<T>): T = when (val d = p.def) {
        is Boolean -> sp.getBoolean(key(p), d)
        is Int -> sp.getInt(key(p), d)
        else -> sp.getString(key(p), d as String)!!
    } as T

    operator fun <T : Any> set(p: Pref<T>, v: T) {
        sp.edit().apply {
            when (v) {
                is Boolean -> putBoolean(key(p), v)
                is Int -> putInt(key(p), v)
                else -> putString(key(p), v as String)
            }
        }.apply()
        listeners.values.toList().forEach { it(p) }
    }

    fun raw(key: String, def: String = ""): String = sp.getString(key, def)!!
    fun raw(key: String, v: String, @Suppress("UNUSED_PARAMETER") write: Unit) = sp.edit().putString(key, v).apply()

    fun watch(owner: Any, l: (Pref<*>) -> Unit) {
        listeners[owner] = l
    }

    fun unwatch(owner: Any) {
        listeners.remove(owner)
    }

    fun forgetProfile(id: String) {
        val e = sp.edit()
        sp.all.keys.filter { it.startsWith("$id/") }.forEach { e.remove(it) }
        e.apply()
    }

    fun wipe() {
        sp.edit().clear().commit()
    }
}
