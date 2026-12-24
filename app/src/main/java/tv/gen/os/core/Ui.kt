package tv.gen.os.core

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.min
import kotlin.math.roundToInt
import tv.gen.os.BuildConfig

/**
 * Every measurement in Gen TV OS is written for a 1920 x 1080 canvas and scaled to the panel,
 * so 720p, 1080p and 4K TVs show the same layout. On other shapes the canvas keeps its size and
 * the rest is spread around it: [ox] on both sides of wide phones, [below] under it on tablets.
 */
object Ui {
    var scale = 1f
        private set

    /** The whole screen in design units; at least 1920 x 1080. */
    var width = 1920f
        private set
    var height = 1080f
        private set
    val ox get() = (width - 1920f) / 2
    val below get() = height - 1080f

    private var pixels = 0L

    /** Android TV draws interfaces in 1080p even on 4K panels. The film camera of debug builds asks for a window twice as large. */
    val zoom get() = if (BuildConfig.DEBUG && Os.store.raw("film.zoom") == "2") 2 else 1

    /** Returns true when the screen changed since the last call. */
    @Suppress("DEPRECATION")
    fun measure(ctx: Context): Boolean {
        val m = DisplayMetrics()
        ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m)
        // The interface is always landscape, also when it starts before the screen has turned.
        val w = maxOf(m.widthPixels, m.heightPixels) * zoom
        val h = min(m.widthPixels, m.heightPixels) * zoom
        scale = min(w / 1920f, h / 1080f)
        width = w / scale
        height = h / scale
        val now = w * 100_000L + h
        return (now != pixels).also { pixels = now }
    }

    /** The user's text size. Headlines grow only half as much, so they keep their place. */
    var text = 1f
    val TEXT = floatArrayOf(0.88f, 0.94f, 1f, 1.08f, 1.16f, 1.24f, 1.32f)

    /** Settings, dialogs and menus on light instead of dark glass. */
    var light = false

    fun ink(alpha: Float = 1f, light: Boolean = this.light) = if (light) (white(alpha * 0.9f + if (alpha > 0.9f) 0.1f else 0f) and 0xff000000.toInt()) or 0x101216 else white(alpha)

    /** Changes when text size, weight or colours do, so open screens know that they must be drawn again. */
    val look get() = (Os.store[Prefs.textSize] * 2 + (if (light) 1 else 0)) * 2 + if (Os.store[Prefs.boldText]) 1 else 0

    /** Arabic, Persian, Hebrew and Urdu read from the right, so [place] mirrors the whole layout. */
    var rtl = false

    /** 1, or -1 when the layout is mirrored: for horizontal motion and arrow keys. */
    val dir get() = if (rtl) -1 else 1

    private val faces = HashMap<Int, Typeface>()

    /** Inter covers Latin, Greek, Cyrillic and Vietnamese; other scripts fall back to the system font. */
    fun face(ctx: Context, weight: Int): Typeface = faces.getOrPut(weight) {
        Typeface.Builder(ctx.applicationContext.assets, "fonts/inter.ttf")
            .setFontVariationSettings("'wght' $weight, 'opsz' 28")
            .build() ?: Typeface.create(Typeface.SANS_SERIF, if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)
    }
}

val Number.u: Float get() = toFloat() * Ui.scale
val Number.ui: Int get() = (toFloat() * Ui.scale).roundToInt()

fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

fun mix(a: Int, b: Int, t: Float): Int {
    val k = t.coerceIn(0f, 1f)
    fun ch(s: Int) = lerp(((a ushr s) and 255).toFloat(), ((b ushr s) and 255).toFloat(), k).roundToInt() shl s
    return ch(24) or ch(16) or ch(8) or ch(0)
}

fun white(alpha: Float) = ((alpha.coerceIn(0f, 1f) * 255).roundToInt() shl 24) or 0xffffff
fun black(alpha: Float) = (alpha.coerceIn(0f, 1f) * 255).roundToInt() shl 24

/** A view that covers the screen. [place] centres the canvas in it; [lift] says how much of the spare height goes above. */
interface Wide {
    val lift: Float get() = 0f
}

/** A part of the interface that follows the light or dark appearance. Everything else is always dark. */
interface Toned {
    val light: Boolean
}

val View.onLight: Boolean
    get() {
        var p: android.view.ViewParent? = parent
        while (p != null) {
            if (p is Toned) return p.light
            p = p.parent
        }
        return false
    }

/** Full-screen group for content that moves together. */
@SuppressLint("ViewConstructor")
class Layer(ctx: Context, override val lift: Float = 0f) : FrameLayout(ctx), Wide {
    init {
        clipChildren = false
        clipToPadding = false
    }
}

/** Places a child at absolute design coordinates, counted from the right in mirrored layouts. Omitted width/height wrap the content. */
fun <V : View> ViewGroup.place(view: V, x: Number, y: Number, w: Number? = null, h: Number? = null, mirror: Boolean = true): V {
    val lp = FrameLayout.LayoutParams(w?.ui ?: ViewGroup.LayoutParams.WRAP_CONTENT, h?.ui ?: ViewGroup.LayoutParams.WRAP_CONTENT)
    val left = (x.toFloat() + if (this is Wide) Ui.ox else 0f).ui
    if (mirror && Ui.rtl) {
        lp.gravity = Gravity.TOP or Gravity.RIGHT
        lp.rightMargin = left
    } else lp.leftMargin = left
    lp.topMargin = (y.toFloat() + if (this is Wide) Ui.below * lift else 0f).ui
    addView(view, lp)
    return view
}

fun ViewGroup.fill(view: View) = addView(view, FrameLayout.LayoutParams(-1, -1))

fun Context.label(text: CharSequence, size: Number, weight: Int = 500, color: Int = -1, fixed: Boolean = false): TextView {
    val base = this
    return TextView(this).apply {
        this.text = text
        typeface = Ui.face(base, if (Os.booted && Os.store[Prefs.boldText]) weight + 150 else weight)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size.u * if (fixed) 1f else 1f + (Ui.text - 1f) * if (size.toFloat() > 34f) 0.5f else 1f)
        setTextColor(color)
        includeFontPadding = false
        if (Ui.rtl) gravity = Gravity.TOP or Gravity.RIGHT
        letterSpacing = if (size.toFloat() > 40) -0.02f else -0.008f
    }
}
