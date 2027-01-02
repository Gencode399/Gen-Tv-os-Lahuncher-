package tv.gen.os.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import tv.gen.os.R
import tv.gen.os.core.Prefs
import tv.gen.os.core.Jelly
import tv.gen.os.core.Os
import tv.gen.os.core.Spring
import tv.gen.os.core.label
import tv.gen.os.core.mix
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.system.PairServer

/** One key: bare glyph at rest; the group's [Flow] brings a white drop to it in focus. */
@SuppressLint("ViewConstructor")
internal class Key(
    ctx: Context, text: String, icon: Int = 0, private val tone: Tone = Tone.LETTER, held: (() -> Unit)? = null, private val press: () -> Unit,
) : View(ctx), Flowing {
    /** Letters are quiet, function keys a little brighter, the main action is blue. */
    enum class Tone { LETTER, FUNCTION, ACTION }

    override val corner get() = round() * scaleY

    /** Tall keys for fingers are rounded blocks instead of pills. */
    private fun round() = if (height > width) width * 0.3f else height / 2f

    /** What is written on the key. */
    var text = text
        set(v) {
            field = v
            invalidate()
        }

    /** Shift and other keys that stay switched on. */
    var on = false
        set(v) {
            field = v
            invalidate()
        }

    /** Holding the key down presses it again and again, for deleting and moving the caret. */
    var repeats = false
    private val t = ctx.label("", 34, 500, fixed = true).paint
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyph = if (icon != 0) ctx.glyph(icon) else null
    private val jelly = Jelly(this, 1.2f)
    private val focus = Spring(0f, 0.24f, 0.7f) {
        jelly.lift(1f + 0.12f * it, 1f + 0.12f * it)
        invalidate()
    }
    private val again = object : Runnable {
        override fun run() {
            press()
            postDelayed(this, 70)
        }
    }

    init {
        focusable(focus, press, held)
        contentDescription = text
        t.textAlign = Paint.Align.CENTER
    }

    /** True when this is the key that the remote's OK button just went down on. */
    private var down = false

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (repeats && (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER)) {
            if (e.repeatCount == 0) down = true
            else if (down && e.repeatCount > 2) press()
            // The first press counts on release, unless it has become a long one.
            if (e.repeatCount > 2) isPressed = false
            if (e.repeatCount > 0) return true
        }
        return super.onKeyDown(code, e)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (repeats) when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> postDelayed(again, 420)
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> removeCallbacks(again)
        }
        return super.onTouchEvent(e)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(again)
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val f = focus.value.coerceIn(0f, 1f)
        val h = height.toFloat()
        val rest = when {
            tone == Tone.ACTION -> 0xe60a84ff.toInt()
            on -> white(0.42f)
            tone == Tone.FUNCTION -> white(0.13f)
            else -> white(0.07f)
        }
        // The blue key has to give way to the drop below it.
        p.color = if (flow?.works == true) (if (tone == Tone.ACTION) mix(rest, rest and 0xffffff, f) else rest) else mix(rest, -1, f)
        c.drawRoundRect(0f, 0f, width.toFloat(), h, round(), round(), p)
        val ink = mix(-1, 0xff0b0c0e.toInt(), f)
        if (glyph != null) {
            glyph.setTint(ink)
            glyph.drawIn(c, width / 2f - 18.u, h / 2 - 18.u, 36.u)
        } else {
            t.color = ink
            // Words such as ".com" are smaller than letters.
            t.textSize = if (text.length > 1) 27.u else 34.u
            val w = t.measureText(text)
            if (w > width - 16.u) t.textSize *= (width - 16.u) / w
            c.drawText(text, width / 2f, h / 2 - (t.ascent() + t.descent()) / 2, t)
        }
    }
}

/** Three rows of up to twelve letters for each script the keyboard can type. Other scripts use the phone or a real keyboard. */
internal object Letters {
    private val extra = mapOf(
        "de" to "üöäß", "es" to "ñáéíóú", "gl" to "ñáéíóú", "ca" to "çàéèíòóú", "fr" to "éèàçêùôî", "it" to "àèéìòù",
        "pt" to "çãõáéêóí", "nl" to "éëï", "sv" to "åöä", "fi" to "åöä", "nb" to "åøæ", "no" to "åøæ", "da" to "åæø", "is" to "ðþæöáéíó",
        "pl" to "ąęłóśćńż", "cs" to "ěščřžýáí", "sk" to "ľščťžýáí", "hu" to "őúáéűíóü", "ro" to "ăâîșț", "hr" to "šđčćž", "bs" to "šđčćž",
        "sl" to "ščž", "lt" to "ąčęėįšųū", "lv" to "āčēģīķļņ", "et" to "üõöä", "sq" to "ëç", "vi" to "ăâđêôơư",
    )

    fun latin(language: String): List<String> {
        if (language == "tr" || language == "az") return listOf("qwertyuıopğü", "asdfghjklşi" + if (language == "az") "ə" else "", "zxcvbnmöç.-")
        val more = extra[language].orEmpty() + ".-"
        return listOf("qwertyuiop" + more.take(2), "asdfghjkl" + more.drop(2).take(3), "zxcvbnm" + more.drop(5)).map { it.take(12) }
    }

    fun own(language: String): List<String>? = when (language) {
        "ru", "be", "bg", "kk", "ky", "mn" -> listOf("йцукенгшщзхъ", if (language == "be") "фывапролджэі" else "фывапролджэ", if (language == "be") "ячсмитьбюёў-" else "ячсмитьбюё.-")
        "uk" -> listOf("йцукенгшщзхї", "фівапролджєґ", "ячсмитьбю.-'")
        "sr", "mk" -> listOf(if (language == "mk") "љњертѕуиопшѓ" else "љњертзуиопшђ", if (language == "mk") "асдфгхјклчќж" else "асдфгхјклчћж", if (language == "mk") "зџцвбнм.-" else "џцвбнм.-")
        "el" -> listOf("ςερτυθιοπάέ", "ασδφγηξκλήί", "ζχψωβνμόύώ.-")
        "ar" -> listOf("ضصثقفغعهخحجد", "شسيبلاتنمكطذ", "ئءؤرىةوزظأإآ")
        "fa" -> listOf("ضصثقفغعهخحجچ", "شسیبلاتنمکگپ", "ظطزرذدئوژآء-")
        "ur" -> listOf("صثقفغعہخحجچٹ", "شسیبلاتنمکگپ", "طزرڑذدڈوںآےھ")
        "he", "iw" -> listOf("קראטוןםפ", "שדגכעיחלךף", "זסבהנמצתץ.-")
        else -> null
    }
}

/** On-screen keyboard for the remote. Physical keyboards type into it as well. */
@SuppressLint("ViewConstructor")
class Keyboard(ctx: Context, private val digitsOnly: Boolean = false, private val changed: (String) -> Unit) : FrameLayout(ctx) {
    var text = ""
        set(v) {
            field = v
            changed(v)
        }
    var max = 40
    private var shift = false

    /** The interface language's own letters first; Latin is always one key away. */
    private val language = ctx.resources.configuration.locales[0].language
    private val layouts = listOfNotNull(Letters.own(language), Letters.latin(language))
    private var layout = 0
    private val locale = if (language == "tr" || language == "az") java.util.Locale.forLanguageTag("tr") else java.util.Locale.ROOT

    init {
        clipChildren = false
        background = Flow()
        build()
    }

    // Letter order never mirrors: Arabic and Hebrew keyboards run in the same direction as Latin ones.
    private fun key(k: Key, x: Int, y: Int, w: Int, h: Int) = place(k, x, y, w, h, mirror = false)

    private fun build() {
        removeAllViews()
        val rows = if (digitsOnly) listOf("123", "456", "789") else listOf("1234567890") + layouts[layout]
        val pitch = if (digitsOnly) 120 else 82
        val size = if (digitsOnly) 104 else 72
        rows.forEachIndexed { r, row ->
            row.forEachIndexed { i, ch ->
                val s = ch.toString()
                key(Key(context, upper(s)) { type(s) }, i * pitch, r * pitch, size, size)
            }
        }
        val y = rows.size * pitch
        if (digitsOnly) {
            key(Key(context, "0") { type("0") }, pitch, y, size, size)
            key(Key(context, context.getString(R.string.delete), R.drawable.ic_backspace) { erase() }, 2 * pitch, y, size, size)
            return
        }
        key(Key(context, context.getString(R.string.shift), R.drawable.ic_arrow_fat_up) { shift = !shift }, 0, y, 154, size)
        key(Key(context, context.getString(R.string.space)) { type(" ") }, 164, y, 482, size)
        key(Key(context, context.getString(R.string.delete), R.drawable.ic_backspace) { erase() }, 656, y, 154, size)
        if (layouts.size > 1) key(Key(context, context.getString(R.string.language), R.drawable.ic_globe_simple) {
            layout = 1 - layout
            build()
            getChildAt(childCount - 1).requestFocus()
        }, 820, y, 154, size)
    }

    /** Letters without a single capital form stay as they are. */
    private fun upper(s: String) = s.uppercase(locale).takeIf { it.length == 1 } ?: s

    private fun type(s: String) {
        if (text.length >= max) return
        // Names start with a capital without touching Shift.
        val big = shift || (autoCapital && (text.isEmpty() || text.last() == ' '))
        text += if (big) upper(s) else s
        shift = false
    }

    var autoCapital = false

    private fun erase() {
        text = text.dropLast(1)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) {
            if (e.keyCode == KeyEvent.KEYCODE_DEL) {
                erase()
                return true
            }
            val ch = e.unicodeChar
            if (ch > 32 && e.keyCode != KeyEvent.KEYCODE_ENTER) {
                if (text.length < max) text += ch.toChar()
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }
}

/** Full-screen text field. A phone on the same network can type into it through a QR code. */
@SuppressLint("ViewConstructor")
class TextPage(
    stage: Stage, private val title: String, initial: String,
    /** How much text the field may keep. Names needed 40; API addresses and keys need room. */
    private val limit: Int = 40,
    private val done: (String) -> Unit,
) : Page(stage) {
    override val lift get() = 0.5f
    private val field = context.label("", 46, 600)
    private val keys = Keyboard(context) { field.text = it.ifEmpty { " " } }.apply { autoCapital = true }
    private var server: PairServer? = null

    init {
        val ground = den()
        place(GlassPanel(context, ground, 56).apply { tint = 0x33101216 }, 110, 220, 1700, 740)
        place(context.label(title, 52, 700, white(0.9f)), 160, 110, 1600, 80)
        val line = View(context).apply { setBackgroundColor(white(0.25f)) }
        place(field, 174, 250, 950, 70)
        place(line, 170, 326, 954, 2)
        place(keys, 170, 372, 984, 420)
        keys.text = initial
        place(PillRow(context, context.getString(R.string.done), centered = true) { finish(keys.text) }, 170, 850, 420, 72)

        val qr = QrView(context)
        val s = PairServer(context.getString(R.string.phone_type_title), listOf(PairServer.Field("text", title, initial))) { form ->
            finish(form["text"].orEmpty())
        }
        val url = s.start()
        if (url != null) {
            server = s
            qr.show(url)
            place(qr, 1330, 350, 380, 380)
            place(context.label(context.getString(R.string.phone_type_hint), 26, 500, white(0.65f)).apply { gravity = android.view.Gravity.CENTER }, 1270, 760, 500, 110)
        }
    }

    private var finished = false

    private fun finish(text: String) {
        val t = text.trim()
        if (t.isEmpty() || finished) return
        finished = true
        stage.pop()
        done(t.take(limit))
    }

    override fun focusFirst() {
        keys.getChildAt(10).requestFocus()
    }

    override fun gone() {
        server?.stop()
    }
}

/** Four-digit PIN entry, used for locked profiles. */
@SuppressLint("ViewConstructor")
class PinPage(stage: Stage, title: String, private val ask: (String, (Boolean) -> Unit) -> Unit) : Page(stage) {
    constructor(stage: Stage, title: String, accept: (String) -> Boolean) : this(stage, title, { pin, answer -> answer(accept(pin)) })

    override val lift get() = 0.5f
    private val keys: Keyboard
    private val dots: View
    private var typed = 0
    private var asking = false
    private val shake = Spring(0f, 0.3f, 0.25f) { dots.translationX = it * 26.u }

    init {
        val ground = den()
        place(GlassPanel(context, ground, 56).apply { tint = 0x33101216 }, 700, 250, 520, 660)
        dots = object : View(context) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(c: Canvas) {
                for (i in 0 until 4) {
                    p.color = if (i < typed) -1 else white(0.2f)
                    c.drawCircle((20 + i * 60).u, 20.u, 13.u, p)
                }
            }
        }
        place(context.label(title, 48, 700).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL }, 460, 170, 1000, 70)
        place(dots, 850, 290, 220, 40)
        keys = Keyboard(context, digitsOnly = true) { check(it) }.apply { max = 4 }
        place(keys, 788, 390, 344, 464)
    }

    private fun check(pin: String) {
        typed = pin.length
        dots.invalidate()
        if (pin.length < 4 || asking) return
        asking = true
        ask(pin) { right ->
            asking = false
            if (right) return@ask
            shake.snap(1f)
            shake.to(0f)
            post { keys.text = "" }
        }
    }

    override fun focusFirst() {
        keys.getChildAt(4).requestFocus()
    }
}
