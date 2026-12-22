package tv.gen.os.core

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Every measurement in Gen TV OS is written for a 1920 x 1080 canvas and scaled to the panel,
 * so 720p, 1080p and 4K TVs show the same layout.
 */
object Ui {
    var scale = 1f
        private set
    var width = 1920
        private set
    var height = 1080
        private set

    /** Arabic, Persian, Hebrew and Urdu read from the right, so [place] mirrors the whole layout. */
    var rtl = false

    /** 1, or -1 when the layout is mirrored: for horizontal motion and arrow keys. */
    val dir get() = if (rtl) -1 else 1

    private val faces = HashMap<Int, Typeface>()

    fun measure(ctx: Context) {
        val m = ctx.resources.displayMetrics
        width = maxOf(m.widthPixels, m.heightPixels)
        height = min(m.widthPixels, m.heightPixels)
        scale = width / 1920f
    }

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

/** Places a child at absolute design coordinates, counted from the right in mirrored layouts. Omitted width/height wrap the content. */
fun <V : View> ViewGroup.place(view: V, x: Number, y: Number, w: Number? = null, h: Number? = null, mirror: Boolean = true): V {
    val lp = FrameLayout.LayoutParams(w?.ui ?: ViewGroup.LayoutParams.WRAP_CONTENT, h?.ui ?: ViewGroup.LayoutParams.WRAP_CONTENT)
    if (mirror && Ui.rtl) {
        lp.gravity = Gravity.TOP or Gravity.RIGHT
        lp.rightMargin = x.ui
    } else lp.leftMargin = x.ui
    lp.topMargin = y.ui
    addView(view, lp)
    return view
}

fun ViewGroup.fill(view: View) = addView(view, FrameLayout.LayoutParams(-1, -1))

fun Context.label(text: CharSequence, size: Number, weight: Int = 500, color: Int = -1): TextView {
    val base = this
    return TextView(this).apply {
        this.text = text
        typeface = Ui.face(base, if (Os.booted && Os.store[Prefs.boldText]) weight + 150 else weight)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size.u)
        setTextColor(color)
        includeFontPadding = false
        if (Ui.rtl) gravity = Gravity.TOP or Gravity.RIGHT
        letterSpacing = if (size.toFloat() > 40) -0.02f else -0.008f
    }
}
