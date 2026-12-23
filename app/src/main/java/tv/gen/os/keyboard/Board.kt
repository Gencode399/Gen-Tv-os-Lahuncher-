package tv.gen.os.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.view.FocusFinder
import android.view.View
import android.widget.FrameLayout
import tv.gen.os.R
import tv.gen.os.core.Motion
import tv.gen.os.core.Os
import tv.gen.os.core.jelly
import tv.gen.os.core.place
import tv.gen.os.ui.Flow
import tv.gen.os.ui.Key
import tv.gen.os.ui.Letters
import java.util.Locale

/** What kind of text the field in the other app wants. */
enum class Kind { TEXT, EMAIL, WEB, NUMBER, PASSWORD }

/** Where the keys send what is typed. */
interface Typist {
    fun type(s: String)
    fun erase()
    fun move(by: Int)
    fun act()

    /** Whether a sentence begins at the caret. */
    fun capital(): Boolean
    fun phone(key: View)

    /** Shows [choices] above [key]. */
    fun more(key: View, choices: List<String>, pick: (String) -> Unit)
}

/** The key that ends the input, as the other app wants it. */
class Action(val label: String, val icon: Int)

/**
 * The keys of Gen Keyboard. `grid` is a compact block as on a computer, `line` puts the alphabet into
 * one long row as tvOS does. All sizes are design units; [wide] and [high] say how much room it takes.
 */
@SuppressLint("ViewConstructor")
class Board(ctx: Context, private val line: Boolean, private val kind: Kind, private val action: Action, private val out: Typist, private val step: Float = PITCH) : FrameLayout(ctx) {
    private val language = ctx.resources.configuration.locales[0].language
    private val locale = if (language == "tr" || language == "az") Locale.forLanguageTag("tr") else Locale.ROOT
    private val pages = listOfNotNull(Letters.own(language).takeIf { kind == Kind.TEXT }, Letters.latin(language))
    private var page = 0
    private var symbols = false
    private val digits = kind == Kind.NUMBER

    private enum class Shift { OFF, ONCE, LOCKED }

    private var shift = Shift.OFF
    private var shiftAt = 0L
    private val letters = ArrayList<Pair<Key, String>>()
    private var shiftKey: Key? = null
    private var spaceKey: Key? = null

    val wide = if (digits) 5 * PITCH - GAP else if (line) 1744f else 12 * PITCH - GAP
    val high = (if (digits) 4 else if (line) 3 else 5) * step - GAP

    init {
        clipChildren = false
        background = Flow()
        build()
        caps()
    }

    private fun key(k: Key, x: Float, y: Float, w: Float) = place(k, x, y, w, step - GAP, mirror = false)

    /** Fills short rows with the signs this kind of text needs most. */
    private fun full(row: String, spare: MutableList<Char>): List<String> {
        val r = row.toMutableList()
        while (r.size < 12 && spare.isNotEmpty()) spare.removeAt(0).let { if (it !in r) r += it }
        return r.map { it.toString() }
    }

    private fun rows(): List<List<String>> {
        val signs = when (kind) {
            Kind.EMAIL -> "@._-+"
            Kind.WEB -> "/.:-_?=&"
            Kind.PASSWORD -> "@.!#-_?$%&*+"
            else -> ",?!'\":;()&@/"
        }
        val abc = if (symbols) SYMBOLS else pages[page]
        val spare = signs.filter { c -> abc.none { c in it } }.toMutableList()
        return listOf(full("1234567890", spare)) + if (symbols) abc.map { r -> r.map { it.toString() } } else abc.map { full(it, spare) }
    }

    private fun build() {
        removeAllViews()
        letters.clear()
        shiftKey = null
        if (digits) return pad()
        val rows = rows()
        if (line) {
            // The alphabet in its own order, then figures and signs.
            val abc = rows.drop(1).flatten().filter { it[0].isLetter() }.sortedWith(java.text.Collator.getInstance(context.resources.configuration.locales[0]))
            val rest = rows.flatten().filter { !it[0].isLetter() }.distinct()
            (if (abc.isEmpty()) rest.chunked((rest.size + 1) / 2) else listOf(abc, rest)).forEachIndexed { r, row ->
                val pitch = (wide + GAP) / row.size.coerceAtLeast(18)
                row.forEachIndexed { i, s -> letter(s, i * pitch, r * step, pitch - minOf(GAP, pitch * 0.1f)) }
            }
        } else rows.forEachIndexed { r, row -> row.forEachIndexed { i, s -> letter(s, i * PITCH, r * step, SIZE) } }
        functions(if (line) 2 * step else 4 * step)
        caps()
    }

    private fun letter(s: String, x: Float, y: Float, w: Float) {
        lateinit var k: Key
        val others = VARIANTS[s].orEmpty()
        k = Key(context, s, held = if (others.isEmpty()) null else {
            { out.more(k, others.map { cased(it.toString()) }) { type(it) } }
        }) { type(cased(s)) }
        k.contentDescription = upper(s)
        letters += k to s
        key(k, x, y, w)
    }

    private fun functions(y: Float) {
        val unit = (wide + GAP) / 12
        var x = 0f
        fun put(k: Key, units: Number): Key {
            key(k, x, y, units.toFloat() * unit - GAP)
            x += units.toFloat() * unit
            return k
        }
        fun icon(name: Int, icon: Int, act: () -> Unit) = Key(context, context.getString(name), icon, Key.Tone.FUNCTION, press = act)
        shiftKey = put(icon(R.string.shift, R.drawable.ic_arrow_fat_up) { turnShift() }, 1)
        put(Key(context, if (symbols) "abc" else "#+=", tone = Key.Tone.FUNCTION) {
            symbols = !symbols
            rebuild(1)
        }, 1)
        var space = 4
        if (pages.size > 1 && !symbols) {
            space--
            put(icon(R.string.language, R.drawable.ic_globe_simple) {
                page = 1 - page
                rebuild(2)
            }, 1)
        }
        if (kind == Kind.EMAIL || kind == Kind.WEB) {
            space--
            lateinit var k: Key
            k = Key(context, ".com", tone = Key.Tone.FUNCTION, held = { out.more(k, listOf(".net", ".org", ".tv", ".com.tr", "www.")) { type(it) } }) { type(".com") }
            put(k, 1)
        }
        put(Key(context, context.getString(R.string.space), tone = Key.Tone.FUNCTION) { type(" ") }.also { spaceKey = it }, space)
        lateinit var phone: Key
        phone = icon(R.string.phone_type_title, R.drawable.ic_device_mobile) { out.phone(phone) }
        put(phone, 1)
        put(icon(R.string.caret_left, R.drawable.ic_caret_left) { out.move(-1) }.apply { repeats = true }, 1)
        put(icon(R.string.caret_right, R.drawable.ic_caret_right) { out.move(1) }.apply { repeats = true }, 1)
        put(icon(R.string.delete, R.drawable.ic_backspace) { erase() }.apply { repeats = true }, 1)
        put(Key(context, action.label, action.icon, Key.Tone.ACTION) { out.act() }, 2)
    }

    /** Figures only: a telephone's block with the rest beside it. */
    private fun pad() {
        listOf("123", "456", "789", ".0-").forEachIndexed { r, row -> row.forEachIndexed { i, c -> letter(c.toString(), i * PITCH, r * step, SIZE) } }
        val side = listOf(
            Key(context, context.getString(R.string.delete), R.drawable.ic_backspace, Key.Tone.FUNCTION) { erase() }.apply { repeats = true },
            Key(context, ":", tone = Key.Tone.FUNCTION) { type(":") },
            Key(context, "/", tone = Key.Tone.FUNCTION) { type("/") },
            Key(context, action.label, action.icon, Key.Tone.ACTION) { out.act() },
        )
        side.forEachIndexed { r, k -> key(k, 3 * PITCH, r * step, 2 * PITCH - GAP) }
    }

    /** Swaps the keys and leaves focus on the function key that asked for it. */
    private fun rebuild(function: Int) {
        build()
        getChildAt(letters.size + function)?.requestFocus()
    }

    private fun erase() {
        out.erase()
        caps()
    }

    private fun type(s: String) {
        out.type(s)
        if (shift == Shift.ONCE) shift = Shift.OFF
        // A space after signs usually means that words follow.
        if (s == " " && symbols) {
            symbols = false
            build()
            spaceKey?.requestFocus()
        }
        caps()
    }

    /** One press for one capital, two quick ones to keep them. */
    private fun turnShift() {
        val now = android.os.SystemClock.uptimeMillis()
        shift = when {
            shift == Shift.LOCKED -> Shift.OFF
            shift == Shift.ONCE && now - shiftAt < 500 -> Shift.LOCKED
            shift == Shift.ONCE -> Shift.OFF
            else -> Shift.ONCE
        }
        shiftAt = now
        show()
    }

    /** Capital letters at the beginning of a sentence, and back when the caret is somewhere else. */
    fun caps() {
        if (shift != Shift.LOCKED && android.os.SystemClock.uptimeMillis() - shiftAt > 500) shift = if (kind == Kind.TEXT && out.capital()) Shift.ONCE else Shift.OFF
        show()
    }

    private fun show() {
        letters.forEach { (k, s) -> k.text = cased(s) }
        shiftKey?.on = shift != Shift.OFF
    }

    private fun upper(s: String) = s.uppercase(locale).takeIf { it.length == s.length } ?: s
    private fun cased(s: String) = if (shift == Shift.OFF) s else upper(s)

    /** The first letter, where fingers would rest. */
    fun home() {
        (if (digits) getChildAt(4) else getChildAt(if (line) 0 else 12))?.requestFocus()
    }

    /** Moves focus; past the end of a row it comes in again on the other side. */
    fun steer(dir: Int): Boolean {
        val now = findFocus() ?: return home().let { true }
        val next = FocusFinder.getInstance().findNextFocus(this, now, dir) ?: when (dir) {
            View.FOCUS_LEFT -> row(now).maxByOrNull { it.left }
            View.FOCUS_RIGHT -> row(now).minByOrNull { it.left }
            else -> null
        }
        if (next == null || next === now) {
            now.jelly?.bump(Motion.towardsX, Motion.towardsY)
            return false
        }
        return next.requestFocus(dir)
    }

    private fun row(v: View) = (0 until childCount).map { getChildAt(it) }.filter { it.top == v.top }

    companion object {
        const val PITCH = 78f
        const val GAP = 8f
        const val SIZE = PITCH - GAP
        private val SYMBOLS = listOf("@#$%&*-+=_/\\", "()[]{}<>|~^°", "!?.,:;'\"…€₺£")
        private val VARIANTS = mapOf(
            "a" to "àáâäãåæā", "c" to "çćč", "d" to "ðđď", "e" to "éèêëēęė", "g" to "ğģ", "i" to "ıíìîïī", "ı" to "iíìîï", "l" to "łľ", "n" to "ñńňŋ",
            "o" to "öóòôõøœ", "r" to "řŕ", "s" to "şśšßș", "t" to "ťțþ", "u" to "üúùûūů", "y" to "ýÿ", "z" to "žźż",
            "е" to "ё", "и" to "й", "ь" to "ъ", "-" to "–—_", "." to "…·•", "'" to "’‘`", "\"" to "“”„«»", "?" to "¿", "!" to "¡", "₺" to "€$£¥₽₹",
        ).mapValues { it.value.toList() }
    }
}
