package tv.gen.os.glass

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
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
 * still, blurred picture with a rim, MEDIUM bends light, HIGH adds shadows and growing ice, ULTRA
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

    /** How far glass is frozen over: 0 = clear, 0.25 = rime along the rim, 1 = a winter window. */
    var ice = 0f
        private set
    var contrast = false

    /** Reduce Transparency: panels in one plain colour. */
    var solid = false
        private set
    val gpuCapable = Build.VERSION.SDK_INT >= 33

    private val panels = WeakHashMap<GlassPanel, Unit>()
    private var frames = 0
    private var late = 0
    private var ignoreUntil = 0L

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
        ice = if (s[Prefs.reduceTransparency] || s[Prefs.contrast]) 0f else s[Prefs.glassIce] / 100f
        contrast = s[Prefs.contrast]
        strength = s[Prefs.refraction] / 100f
        resetPacing()
        panels.keys.toList().forEach { it.stale() }
    }

    private fun pickEngine(): Engine {
        val asked = Os.store[Prefs.engine]
        return when {
            Build.VERSION.SDK_INT < 29 || asked == "cpu" -> Engine.CPU
            !gpuCapable || asked == "mesh" -> Engine.MESH
            asked == "shader" || !Os.store[Prefs.engineWeak] -> Engine.SHADER
            else -> Engine.MESH
        }
    }

    private fun automatic(): Tier {
        val saved = Os.store[Prefs.autoTier]
        if (saved in Tier.values().indices) return Tier.values()[saved]
        val am = Os.app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return when {
            am.isLowRamDevice -> Tier.MEDIUM
            else -> Tier.HIGH
        }
    }

    internal fun register(p: GlassPanel) {
        panels[p] = Unit
    }

    internal fun unregister(p: GlassPanel) {
        panels.remove(p)
    }

    /** Called once per animation frame; panels redraw only if what lies behind them changed. */
    fun sync() {
        if (panels.isEmpty()) return
        val visible = panels.keys.filter { it.isShown && it.alpha > 0f }
        visible.mapNotNullTo(HashSet()) { p -> p.source?.takeIf { it.live } }.forEach { it.touch() }
        visible.forEach { it.sync() }
    }

    private fun resetPacing() {
        frames = 0
        late = 0
        ignoreUntil = SystemClock.uptimeMillis() + 1500
    }

    /**
     * Sustained late frames first change the engine, which keeps the look the user chose. Only when
     * that was not enough, and only in automatic quality, the look becomes simpler by one step.
     */
    fun pacing(frameSeconds: Float) {
        if (!Os.booted || tier == Tier.LOW) return
        val lighter = shaded && Os.store[Prefs.engine] == "auto"
        if (!lighter && Os.store[Prefs.quality] != "auto") return
        if (SystemClock.uptimeMillis() < ignoreUntil || frameSeconds > 0.4f) return
        frames++
        if (frameSeconds > 0.026f) late++
        if (frames >= 150) {
            if (late > frames * 0.4f) {
                if (lighter) Os.store[Prefs.engineWeak] = true
                else Os.store[Prefs.autoTier] = tier.ordinal - 1
                configure()
            } else resetPacing().also { ignoreUntil = 0L }
        }
    }
}
