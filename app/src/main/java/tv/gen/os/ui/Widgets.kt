package tv.gen.os.ui

import android.view.MotionEvent
import tv.gen.os.core.Wide
import tv.gen.os.core.Touch
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Shader
import android.graphics.LinearGradient
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import tv.gen.os.R
import tv.gen.os.core.Os
import tv.gen.os.core.Spring
import tv.gen.os.core.Ui
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.mix
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene

fun Context.glyph(id: Int, color: Int = -1): Drawable = resources.getDrawable(id, theme).mutate().apply { setTint(color) }

fun Drawable.drawIn(c: Canvas, x: Float, y: Float, size: Float) {
    setBounds(x.toInt(), y.toInt(), (x + size).toInt(), (y + size).toInt())
    draw(c)
}

/**
 * Wires a view into the focus engine: lift animation, sounds, click and long press. A finger works
 * the same view with one tap; the lift then shows the press instead of the focus.
 */
@SuppressLint("ClickableViewAccessibility")
fun View.focusable(focus: Spring, onClick: () -> Unit, onLong: (() -> Unit)? = null) {
    isFocusable = true
    isFocusableInTouchMode = true
    isClickable = true
    defaultFocusHighlightEnabled = false
    tag = focus
    setOnFocusChangeListener { _, has ->
        focus.to(if (has && !Touch.active) 1f else 0f)
        if (has && !Touch.active) Os.sounds.move()
    }
    setOnClickListener {
        Os.sounds.select()
        onClick()
    }
    var held = false
    if (onLong != null) setOnLongClickListener {
        held = true
        if (Touch.active) {
            requestFocus()
            focus.to(0f)
        }
        onLong()
        true
    }
    val press = Runnable { focus.to(1f) }
    val release = Runnable { if (Touch.active || !isFocused) focus.to(0f) }
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                held = false
                removeCallbacks(release)
                // A short wait, so items do not light up when a scroll starts on them.
                if (Touch.active) postDelayed(press, 70)
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(press)
                if (!held && e.x >= 0 && e.y >= 0 && e.x < v.width && e.y < v.height) {
                    // Android would spend the first tap on focus alone.
                    requestFocus()
                    if (Touch.active) focus.to(1f)
                }
                postDelayed(release, 110)
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(press)
                release.run()
            }
        }
        false
    }
    isSoundEffectsEnabled = false
}

/** Taps between the buttons of a card must not count as outside, and the remote must not stop on the card. */
fun View.catchTaps() {
    isClickable = true
    isFocusable = false
}

/** A settings-style row: a translucent capsule that turns solid white in focus. */
@SuppressLint("ViewConstructor")
class PillRow(
    ctx: Context, var title: String, value: String = "", var chevron: Boolean = false,
    private val icon: Drawable? = null, private val centered: Boolean = false, onClick: () -> Unit,
) : View(ctx) {
    var value = value
        set(v) {
            field = v
            describe()
            invalidate()
        }
    var destructive = false
    var onFocus: (() -> Unit)? = null
    var checked: Boolean? = null
        set(v) {
            field = v
            invalidate()
        }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = ctx.label("", 29, 500).paint
    private val box = RectF()
    private val focus = Spring(0f, 0.28f, 0.8f) {
        scaleX = 1f + 0.022f * it
        scaleY = 1f + 0.06f * it
        invalidate()
    }
    private val chevronIcon = ctx.glyph(R.drawable.ic_caret_right)
    private val checkIcon = ctx.glyph(R.drawable.ic_check)

    init {
        focusable(focus, onClick)
        val base = onFocusChangeListener
        setOnFocusChangeListener { v, has ->
            base.onFocusChange(v, has)
            if (has) onFocus?.invoke()
        }
        describe()
    }

    private fun describe() {
        contentDescription = if (value.isEmpty()) title else "$title, $value"
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Button"
        checked?.let {
            info.isCheckable = true
            info.isChecked = it
        }
    }

    override fun onDraw(c: Canvas) {
        val f = focus.value.coerceIn(0f, 1f)
        box.set(0f, 0f, width.toFloat(), height.toFloat())
        p.color = mix(white(0.10f), -1, f)
        if (f > 0.01f) p.setShadowLayer(22.u * f, 0f, 10.u * f, 0x55000000) else p.clearShadowLayer()
        c.drawRoundRect(box, height / 2f, height / 2f, p)

        val ink = mix(if (destructive) 0xffff6b62.toInt() else -1, if (destructive) 0xffd3261d.toInt() else 0xff0b0c0e.toInt(), f)
        val soft = mix(white(0.5f), 0x99000000.toInt(), f)
        val mid = height / 2f - (t.ascent() + t.descent()) / 2
        val w = width.toFloat()
        // Laid out from the reading edge; mirrored when the language reads from the right.
        fun at(x: Float, size: Float) = if (Ui.rtl) w - x - size else x
        var left = 30.u
        if (icon != null) {
            icon.setTint(ink)
            icon.drawIn(c, at(left, 34.u), height / 2f - 17.u, 34.u)
            left += 50.u
        }
        var right = w - 30.u
        if (chevron) {
            chevronIcon.setTint(soft)
            c.save()
            if (Ui.rtl) c.scale(-1f, 1f, w / 2, 0f)
            chevronIcon.drawIn(c, right - 22.u, height / 2f - 13.u, 26.u)
            c.restore()
            right -= 36.u
        }
        if (checked == true) {
            checkIcon.setTint(ink)
            checkIcon.drawIn(c, at(right - 28.u, 30.u), height / 2f - 15.u, 30.u)
            right -= 40.u
        }
        if (value.isNotEmpty()) {
            t.color = soft
            val room = (right - left) * 0.55f
            val shown = TextUtils.ellipsize(value, t, room, TextUtils.TruncateAt.END).toString()
            val size = t.measureText(shown)
            right -= size
            c.drawText(shown, at(right, size), mid, t)
            right -= 18.u
        }
        t.color = ink
        val shown = TextUtils.ellipsize(title, t, right - left, TextUtils.TruncateAt.END).toString()
        val size = t.measureText(shown)
        c.drawText(shown, if (centered) (w - size) / 2 else at(left, size), mid, t)
    }
}

/** Vertical list that keeps the focused row clear of the fading edges. */
class PillList(ctx: Context) : ScrollView(ctx) {
    val body = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.VERTICAL }

    init {
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(90.ui)
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        isFocusable = false
        clipToPadding = false
        clipChildren = false
        body.clipChildren = false
        body.clipToPadding = false
        body.setPadding(24.ui, 16.ui, 24.ui, 60.ui)
        addView(body, LayoutParams(-1, -2))
    }

    /** Rows may bulge sideways in focus but must not show above or below the list. */
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        clipBounds = android.graphics.Rect(-60.ui, 0, w + 60.ui, h)
    }

    fun row(v: View, height: Number = 66, gap: Number = 14) = add(v, height.ui, gap.ui)

    fun header(text: String) {
        val l = context.label(text.uppercase(resources.configuration.locales[0]), 22, 600, white(0.42f))
        l.setPadding(30.ui, 22.ui, 30.ui, 0)
        add(l, 60.ui, 6.ui)
    }

    private fun add(v: View, h: Int, gap: Int) {
        body.addView(v, android.widget.LinearLayout.LayoutParams(-1, h).apply { bottomMargin = gap })
    }

    override fun computeScrollDeltaToGetChildRectOnScreen(r: android.graphics.Rect): Int {
        if (Touch.active) return 0 // The finger can already see what it taps.
        r.top -= 130.ui
        r.bottom += 130.ui
        return super.computeScrollDeltaToGetChildRectOnScreen(r)
    }
}

/** Anything shown above the pages. The stage removes it on Back. */
abstract class Overlay(ctx: Context) : FrameLayout(ctx), Wide {
    var close: () -> Unit = {}

    /** Set while it fades out, so it cannot swallow or act on taps any more. */
    var leaving = false

    override fun dispatchTouchEvent(e: MotionEvent) = !leaving && super.dispatchTouchEvent(e)

    /** A tap beside the content closes it, like Back. Nothing falls through to the page below. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP && !back()) close()
        return true
    }

    abstract fun enter()
    abstract fun leave(done: () -> Unit)
    open fun back(): Boolean = false
}

/** Centred glass sheet with a title, a message and stacked capsule buttons. */
@SuppressLint("ViewConstructor")
class Dialog(
    ctx: Context, scene: GlassScene, title: String, message: String, private val buttons: List<Pair<String, () -> Unit>>,
    private val custom: View? = null, customHeight: Number = 0,
) : Overlay(ctx) {
    private val card = GlassPanel(ctx, scene, 52).apply {
        blur = 26.u
        tint = 0x8016181c.toInt()
    }
    private val veil = View(ctx).apply { setBackgroundColor(0x66000000) }
    private val show = Spring(0f, 0.34f, 0.8f) {
        val a = it.coerceIn(0f, 1f)
        veil.alpha = a
        card.alpha = a
        card.scaleX = 0.9f + 0.1f * it
        card.scaleY = 0.9f + 0.1f * it
    }
    private val rows = ArrayList<View>()

    init {
        fill(veil)
        val col = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(44.ui, 44.ui, 44.ui, 40.ui)
            clipChildren = false
            clipToPadding = false
        }
        col.addView(ctx.label(title, 34, 700))
        if (message.isNotEmpty()) col.addView(ctx.label(message, 27, 450, white(0.82f)).apply {
            setPadding(0, 18.ui, 0, 0)
            setLineSpacing(6.u, 1f)
        })
        if (custom != null) col.addView(custom, android.widget.LinearLayout.LayoutParams(-1, customHeight.ui).apply { topMargin = 26.ui })
        buttons.forEachIndexed { i, (name, act) ->
            val b = PillRow(ctx, name, centered = true) {
                close()
                act()
            }
            rows += b
            col.addView(b, android.widget.LinearLayout.LayoutParams(-1, 66.ui).apply { topMargin = if (i == 0) 34.ui else 14.ui })
        }
        card.catchTaps()
        card.addView(col, LayoutParams(-1, -2))
        addView(card, LayoutParams(600.ui, -2, Gravity.CENTER))
        show.snap(0f)
    }

    override fun enter() {
        show.to(1f)
        rows.firstOrNull()?.requestFocus()
    }

    override fun leave(done: () -> Unit) = show.to(0f, done)
}

/** Small glass menu that grows out of the item it belongs to. */
@SuppressLint("ViewConstructor")
class ContextMenu(
    ctx: Context, scene: GlassScene, anchor: RectF, items: List<Triple<Int, String, () -> Unit>>,
) : Overlay(ctx) {
    private val card = GlassPanel(ctx, scene, 40).apply {
        blur = 22.u
        tint = 0x70181a1f
    }
    private val rows = ArrayList<PillRow>()
    private val show = Spring(0f, 0.32f, 0.78f) {
        card.alpha = it.coerceIn(0f, 1f)
        card.scaleX = 0.8f + 0.2f * it
        card.scaleY = 0.8f + 0.2f * it
    }

    init {
        val w = 440
        val h = items.size * 76 + 36
        val s = Ui.scale
        val toRight = if (Ui.rtl) anchor.left / s - 24 - w < 30 else anchor.right / s + 24 + w < Ui.width - 30
        val x = if (toRight) anchor.right / s + 24 else anchor.left / s - 24 - w
        val y = (anchor.centerY() / s - h / 2f).coerceIn(40f, Ui.height - 40f - h)
        addView(card, LayoutParams(w.ui, h.ui).apply { leftMargin = x.ui; topMargin = y.ui })
        items.forEachIndexed { i, (icon, name, act) ->
            val r = PillRow(ctx, name, icon = ctx.glyph(icon)) {
                close()
                act()
            }
            rows += r
            card.addView(r, LayoutParams((w - 40).ui, 64.ui).apply { leftMargin = 20.ui; topMargin = (22 + i * 76).ui })
        }
        card.catchTaps()
        card.pivotX = if (toRight) 0f else w.u
        card.pivotY = h.u / 2
        show.snap(0f)
    }

    override fun enter() {
        show.to(1f)
        rows.first().requestFocus()
    }

    override fun leave(done: () -> Unit) = show.to(0f, done)
}

/** Round profile picture: the initial on a two-tone disc. */
@SuppressLint("ViewConstructor")
class Avatar(ctx: Context, initial: String, private val color: Int) : View(ctx) {
    var initial = initial
        set(v) {
            field = v
            invalidate()
        }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Ui.face(ctx, 650)
        color = -1
        textAlign = Paint.Align.CENTER
    }

    override fun onDraw(c: Canvas) {
        val r = width / 2f
        p.shader = android.graphics.LinearGradient(0f, 0f, 0f, height.toFloat(), mix(color, -1, 0.22f), mix(color, 0xff000000.toInt(), 0.18f), android.graphics.Shader.TileMode.CLAMP)
        c.drawCircle(r, height / 2f, r, p)
        t.textSize = r * 0.95f
        c.drawText(initial, r, height / 2f - (t.ascent() + t.descent()) / 2, t)
    }
}

/** Draws a QR matrix produced by the Rust core. */
class QrView(ctx: Context) : View(ctx) {
    private var bits: ByteArray? = null
    private var n = 0
    private val p = Paint().apply { color = 0xff0b0c0e.toInt() }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1 }

    fun show(text: String) {
        bits = tv.gen.os.core.Native.qrMatrix(text)
        n = bits?.let { kotlin.math.sqrt(it.size.toDouble()).toInt() } ?: 0
        contentDescription = text
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 34.u, 34.u, bg)
        val b = bits ?: return
        // Whole pixels per module keep the code sharp for phone cameras; 4 modules of quiet zone.
        val m = width / (n + 8)
        if (m < 1) return
        val o = (width - m * n) / 2
        for (y in 0 until n) {
            var x = 0
            while (x < n) {
                if (b[y * n + x].toInt() == 0) {
                    x++
                    continue
                }
                val s = x
                while (x < n && b[y * n + x].toInt() != 0) x++
                c.drawRect((o + s * m).toFloat(), (o + y * m).toFloat(), (o + x * m).toFloat(), (o + (y + 1) * m).toFloat(), p)
            }
        }
    }
}

fun TextView.lines(max: Int) = apply {
    maxLines = max
    ellipsize = TextUtils.TruncateAt.END
}

/** Darkens artwork towards the reading edge ([left]), the far edge ([right]) and the bottom so text on it stays readable. */
class Shade(ctx: Context, private val left: Float, private val right: Float, private val bottom: Float) : View(ctx) {
    private val paints = ArrayList<Paint>()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        paints.clear()
        fun add(a: Float, x0: Float, y0: Float, x1: Float, y1: Float) {
            if (a > 0f) paints += Paint().apply { shader = LinearGradient(x0, y0, x1, y1, (a * 255).toInt() shl 24, 0, Shader.TileMode.CLAMP) }
        }
        val x = if (Ui.rtl) w.toFloat() else 0f
        add(left, x, 0f, x + w * 0.62f * Ui.dir, 0f)
        add(right, x + w * 0.85f * Ui.dir, 0f, x + w * 0.4f * Ui.dir, 0f)
        add(bottom, 0f, h * 0.78f, 0f, h * 0.32f)
    }

    override fun onDraw(c: Canvas) = paints.forEach { c.drawPaint(it) }
}
