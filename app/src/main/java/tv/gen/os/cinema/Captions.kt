package tv.gen.os.cinema

import android.graphics.Typeface
import android.text.SpannableString
import android.text.style.BackgroundColorSpan
import android.util.TypedValue
import android.widget.TextView
import tv.gen.os.R
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.Ui
import tv.gen.os.core.u

/** How subtitles look: one of four ready styles, or everything chosen by hand as on Apple TV. */
class Captions private constructor(private val size: Int, private val font: String, private val color: Int, private val back: Int, private val edge: Boolean) {
    fun dress(t: TextView) {
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, 44.u * size / 100)
        t.typeface = when (font) {
            "serif" -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
            "mono" -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            "light" -> Ui.face(t.context, 450)
            else -> Ui.face(t.context, 650)
        }
        t.setTextColor(color)
        if (edge) t.setShadowLayer(6.u, 0f, 2.u, 0xff000000.toInt()) else t.setShadowLayer(0f, 0f, 0f, 0)
    }

    /** The box follows the lines instead of filling the width of the picture. */
    fun boxed(text: String): CharSequence = if (back ushr 24 == 0 || text.isEmpty()) text else SpannableString(text).apply { setSpan(BackgroundColorSpan(back), 0, length, 0) }

    companion object {
        val FONTS = listOf("sans" to R.string.font_sans, "light" to R.string.font_light, "serif" to R.string.font_serif, "mono" to R.string.font_mono)
        val COLORS = listOf("white" to 0xffffffff, "yellow" to 0xffffe14d, "cyan" to 0xff7fe3ff, "green" to 0xff8ff0a4, "pink" to 0xffffa8d0)
        val BACKS = listOf("black" to 0x000000, "gray" to 0x3a3d43, "blue" to 0x0b2a55)
        val NAMES = mapOf(
            "white" to R.string.color_white, "yellow" to R.string.color_yellow, "cyan" to R.string.color_cyan, "green" to R.string.color_green, "pink" to R.string.color_pink,
            "black" to R.string.color_black, "gray" to R.string.color_gray, "blue" to R.string.color_blue,
        )

        fun current(): Captions = when (Os.store[Prefs.captions]) {
            "classic" -> Captions(100, "sans", -1, 0xd9000000.toInt(), false)
            "large" -> Captions(140, "sans", -1, 0, true)
            "clear" -> Captions(100, "sans", -1, 0x66000000, false)
            "own" -> {
                val alpha = (Os.store[Prefs.captionOpacity].coerceIn(0, 100) * 255 / 100) shl 24
                Captions(
                    Os.store[Prefs.captionSize].coerceIn(50, 200), Os.store[Prefs.captionFont], COLORS.toMap()[Os.store[Prefs.captionColor]]?.toInt() ?: -1,
                    alpha or (BACKS.toMap()[Os.store[Prefs.captionBack]] ?: 0), Os.store[Prefs.captionOpacity] < 50,
                )
            }
            else -> Captions(100, "sans", -1, 0, true)
        }
    }
}
