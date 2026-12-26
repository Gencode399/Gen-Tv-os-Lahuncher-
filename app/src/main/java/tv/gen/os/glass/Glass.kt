package tv.gen.os.glass

import android.content.Context
import android.os.Build
import android.os.SystemClock
import tv.gen.os.core.Native
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import java.util.WeakHashMap

/** Rendering quality, from a plain translucent fill to full refraction with colour dispersion. */
enum class Tier { LOW, MEDIUM, HIGH, ULTRA }

/**
 * How the lens is computed. It decides the cost, not the look:
 *  - SHADER: per pixel in AGSL, live every frame (Android 13+ with a graphics chip that keeps up)
 *  - MESH: a net of points over a small snapshot, almost free for any graphics chip (Android 10+)
 *  - CPU: the same optics in C++ (Android 9)
 */
enum class Engine { SHADER, MESH, CPU }

/**
 * Chooses how every glass surface looks and which engine draws it. The tier is the look: LOW is a
 * still, blurred picture with a rim, MEDIUM bends light, HIGH adds shadows and reflections, ULTRA
 * splits colours at the rim. All of them exist on every TV.
 */
object Glass {
    var tier = Tier.MEDIUM
        private set

    var engine = Engine.CPU
        private set

    /** True when the glass is drawn per pixel, which shapes that flow together need. */
    val shaded get() = engine == Engine.SHADER && tier >= Tier.HIGH && !solid

    /** The user's glass: 0 = invisible, 0.25 = like tvOS, 1 = solid. */
    var opacity = 0.25f
        private set
    var frost = 1f
        private set
    var edge = 1f
        private set
    var strength = 1f
        private set
    var contrast = false
        private set

    /** Reduce Transparency: panels in one plain colour. */
    var solid = false
        private set
    val gpuCapable = Build.VERSION.SDK_INT >= 33

    private val panels = WeakHashMap<GlassPanel, Unit>()
    // Reuse these collections: sync runs on every animation frame and must not allocate a list and
    // a set for every panel on every frame.
    private val liveScenes = HashSet<GlassScene>()
    private val visiblePanels = ArrayList<GlassPanel>()
    private var ignoreUntil = 0L
    private val verdict = FloatArray(3)

    /** The last verdict on how evenly frames arrived, for the page about the core. */
    var smooth = Smooth(0f, 0f, 0f)
        private set

    class Smooth(val late: Float, val median: Float, val slow: Float)

    /** How long the screen shows one picture, in seconds. */
    private val period by lazy {
        val d = (Os.app.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager).getDisplay(0)
        1f / (d?.refreshRate ?: 60f).coerceIn(20f, 240f)
    }

    fun configure() {
        val s = Os.store
        val wanted = when (s[Prefs.quality]) {
            "low" -> Tier.LOW
            "medium" -> Tier.MEDIUM
            "high" -> Tier.HIGH
            "ultra" -> Tier.ULTRA
            else -> automatic()
        }
        tier = if (s[Prefs.reduceTransparency]) Tier.LOW else wanted
        engine = pickEngine()
        solid = s[Prefs.reduceTransparency]
        opacity = s[Prefs.glassOpacity] / 100f
        frost = s[Prefs.glassFrost] / 100f
        edge = s[Prefs.glassEdge] / 100f
        contrast = s[Prefs.contrast]
        strength = s[Prefs.refraction] / 100f
        resetPacing()
        panels.keys.toList().forEach { it.stale() }
    }

    private fun pickEngine(): Engine {
        val asked = Os.store[Prefs.engine]
        val lightDevice = runCatching { tv.gen.os.core.Boost.device.grade == tv.gen.os.core.Boost.Grade.LIGHT }.getOrDefault(false)
        return when {
            asked == "auto" && lightDevice && Build.VERSION.SDK_INT >= 29 -> Engine.MESH
            Build.VERSION.SDK_INT < 29 || asked == "cpu" -> Engine.CPU
            !gpuCapable || asked == "mesh" -> Engine.MESH
            asked == "shader" || !Os.store[Prefs.engineWeak] -> Engine.SHADER
            else -> Engine.MESH
        }
    }

    private fun automatic(): Tier {
        val saved = Os.store[Prefs.autoTier]
        if (saved in Tier.values().indices) return Tier.values()[saved]
        // The look stays Liquid Glass on small TVs; only its cost changes.
        return when (runCatching { tv.gen.os.core.Boost.device.grade }.getOrNull()) {
            tv.gen.os.core.Boost.Grade.LIGHT, tv.gen.os.core.Boost.Grade.MIDDLE -> Tier.MEDIUM
            else -> Tier.HIGH
        }
    }

    internal fun register(p: GlassPanel) {
        panels[p] = Unit
    }

    internal fun unregister(p: GlassPanel) {
        panels.remove(p)
        visiblePanels.remove(p)
        liveScenes.clear()
    }

    /** Called once per animation frame; panels redraw only if what lies behind them changed. */
    fun sync() {
        if (panels.isEmpty()) return
        liveScenes.clear()
        visiblePanels.clear()
        for (panel in panels.keys) {
            if (!panel.isShown || panel.alpha <= 0f) continue
            visiblePanels += panel
            panel.source?.takeIf { it.live }?.let { liveScenes += it }
        }
        liveScenes.forEach { it.touch() }
        visiblePanels.forEach { it.sync() }
    }

    /** Drop renderer-owned references when Android asks the process to give memory back. */
    fun trim() {
        panels.keys.forEach { panel ->
            panel.source?.trim()
            panel.releaseLens()
        }
        visiblePanels.clear()
        liveScenes.clear()
    }

    private fun resetPacing() {
        Native.pace(0f, period, verdict)
        ignoreUntil = SystemClock.uptimeMillis() + 1500
    }

    /**
     * Sustained late frames first change the engine, which keeps the look the user chose. Only when
     * that was not enough, and only in automatic quality, the look becomes simpler by one step.
     */
    fun pacing(frameSeconds: Float) {
        if (!Os.booted || SystemClock.uptimeMillis() < ignoreUntil || frameSeconds > 0.4f) return
        if (!Native.pace(frameSeconds, period, verdict)) return
        smooth = Smooth(verdict[0], verdict[1], verdict[2])
        if (verdict[0] <= 0.4f || tier == Tier.LOW) return
        val lighter = shaded && Os.store[Prefs.engine] == "auto"
        if (!lighter && Os.store[Prefs.quality] != "auto") return
        if (lighter) Os.store[Prefs.engineWeak] = true
        else Os.store[Prefs.autoTier] = tier.ordinal - 1
        configure()
    }
}
