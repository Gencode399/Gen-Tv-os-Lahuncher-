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
import tv.gen.os.avatar.AvatarConfig
import tv.gen.os.avatar.AvatarThumbnail
import tv.gen.os.core.Jelly
import tv.gen.os.core.Motion
import tv.gen.os.core.Os
import tv.gen.os.core.Toned
import tv.gen.os.core.black
import tv.gen.os.core.jelly
import tv.gen.os.core.lerp
import tv.gen.os.core.onLight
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
        if (has && !Touch.active) {
            Os.sounds.move()
            jelly?.kick(Motion.towardsX, Motion.towardsY)
        }
        if (this is Flowing) if (has) flow?.move(this) else flow?.leave(this)
    }
    setOnClickListener {
        Os.sounds.select()
        if (!Touch.active) {
            jelly?.poke()
            (this as? Flowing)?.flow?.nudge()
        }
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
    val press = Runnable {
        focus.to(1f)
        jelly?.hold(true)
    }
    val release = Runnable {
        if (Touch.active || !isFocused) focus.to(0f)
        jelly?.hold(false)
    }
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

/** The view's place in its window, in pixels, as it is drawn right now. */
fun View.screenRect(): RectF {
    val p = IntArray(2)
    getLocationInWindow(p)
    return RectF(p[0].toFloat(), p[1].toFloat(), p[0] + width * scaleX, p[1] + height * scaleY)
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
) : View(ctx), Flowing {
    override val corner get() = height * scaleY / 2f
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
    private val jelly = Jelly(this, 0.45f)
    private val focus = Spring(0f, 0.28f, 0.72f) {
        jelly.lift(1f + 0.022f * it, 1f + 0.06f * it)
        invalidate()
    }
    private var light = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        light = onLight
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
        val own = if (flow?.works == true) 0f else f
        p.color = mix(if (light) white(0.5f) else white(0.10f), -1, own)
        if (own > 0.01f) p.setShadowLayer(22.u * own, 0f, 10.u * own, 0x55000000) else p.clearShadowLayer()
        c.drawRoundRect(box, height / 2f, height / 2f, p)

        val ink = mix(if (destructive) (if (light) 0xffd3261d.toInt() else 0xffff6b62.toInt()) else Ui.ink(1f, light), if (destructive) 0xffd3261d.toInt() else 0xff0b0c0e.toInt(), f)
        val soft = mix(Ui.ink(0.5f, light), 0x99000000.toInt(), f)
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

/** A capsule with a track. Left and right change the value; a finger can drag the thumb. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class SlideRow(
    ctx: Context, private val title: String, private val range: IntRange, private val step: Int, value: Int,
    private val name: (Int) -> String, private val icon: Drawable? = null, private val changed: (Int) -> Unit,
) : View(ctx), Flowing {
    override val corner get() = minOf(height / 2f, 40.u)
    var onFocus: (() -> Unit)? = null
    private var value = value.coerceIn(range)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = ctx.label("", 28, 500).paint
    private val box = RectF()
    private val jelly = Jelly(this, 0.45f)
    private val focus = Spring(0f, 0.28f, 0.72f) {
        jelly.lift(1f + 0.022f * it, 1f + 0.04f * it)
        invalidate()
    }
    private val at = Spring(part(), 0.3f, 0.62f) { invalidate() }
    private var light = false

    init {
        focusable(focus, {})
        val base = onFocusChangeListener
        setOnFocusChangeListener { v, has ->
            base.onFocusChange(v, has)
            if (has) onFocus?.invoke()
        }
        describe()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        light = onLight
    }

    private fun part() = (value - range.first) / (range.last - range.first).toFloat()

    private fun describe() {
        contentDescription = "$title, ${name(value)}"
    }

    private fun set(v: Int, sound: Boolean = true) {
        val n = v.coerceIn(range)
        if (n == value) return
        value = n
        at.to(part())
        if (sound) Os.sounds.move()
        describe()
        invalidate()
        changed(n)
    }

    override fun onKeyDown(code: Int, e: android.view.KeyEvent): Boolean {
        val by = when (code) {
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> -Ui.dir
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> Ui.dir
            else -> return super.onKeyDown(code, e)
        }
        // Past the end the thumb strains against the edge.
        if (value + by * step !in range) at.push(by * 1.6f) else set(value + by * step)
        return true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = (if (Ui.rtl) width - e.x else e.x) - PAD.u
        if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
            parent.requestDisallowInterceptTouchEvent(true)
            val f = (x / (width - 2 * PAD.u)).coerceIn(0f, 1f)
            set(range.first + ((f * (range.last - range.first)) / step).let { Math.round(it) } * step, false)
        }
        return super.onTouchEvent(e)
    }

    override fun onDraw(c: Canvas) {
        val f = focus.value.coerceIn(0f, 1f)
        val w = width.toFloat()
        val h = height.toFloat()
        box.set(0f, 0f, w, h)
        val r = minOf(h / 2, 40.u)
        val own = if (flow?.works == true) 0f else f
        p.color = mix(if (light) white(0.5f) else white(0.10f), -1, own)
        if (own > 0.01f) p.setShadowLayer(22.u * own, 0f, 10.u * own, 0x55000000) else p.clearShadowLayer()
        c.drawRoundRect(box, r, r, p)
        p.clearShadowLayer()

        val ink = mix(Ui.ink(1f, light), 0xff0b0c0e.toInt(), f)
        val soft = mix(Ui.ink(0.5f, light), 0x99000000.toInt(), f)
        val y = h * 0.36f - (t.ascent() + t.descent()) / 2
        var left = PAD.u
        if (icon != null) {
            icon.setTint(ink)
            icon.drawIn(c, if (Ui.rtl) w - left - 32.u else left, h * 0.36f - 16.u, 32.u)
            left += 44.u
        }
        val v = name(value)
        val vw = t.measureText(v)
        t.color = soft
        c.drawText(v, if (Ui.rtl) PAD.u else w - PAD.u - vw, y, t)
        t.color = ink
        val shown = TextUtils.ellipsize(title, t, w - left - PAD.u - vw - 16.u, TextUtils.TruncateAt.END).toString()
        c.drawText(shown, if (Ui.rtl) w - left - t.measureText(shown) else left, y, t)

        // Track, filled part and a thumb that stretches with its speed.
        val ty = h * 0.72f
        val th = 5.u
        val x0 = PAD.u
        val x1 = w - PAD.u
        fun x(k: Float) = if (Ui.rtl) x1 - (x1 - x0) * k else x0 + (x1 - x0) * k
        val here = x(at.value.coerceIn(-0.02f, 1.02f))
        p.color = mix(Ui.ink(0.18f, light), black(0.16f), f)
        c.drawRoundRect(x0, ty - th, x1, ty + th, th, th, p)
        p.color = mix(Ui.ink(0.75f, light), 0xff2f7bf6.toInt(), f)
        c.drawRoundRect(minOf(x(0f), here), ty - th, maxOf(x(0f), here), ty + th, th, th, p)
        val stretch = (kotlin.math.abs(at.velocity) * 5.u).coerceAtMost(16.u)
        p.color = -1
        p.setShadowLayer(8.u, 0f, 2.u, 0x66000000)
        c.drawRoundRect(here - 17.u - stretch, ty - 12.u + stretch * 0.18f, here + 17.u + stretch, ty + 12.u - stretch * 0.18f, 12.u, 12.u, p)
        p.clearShadowLayer()
    }

    private companion object {
        const val PAD = 32
    }
}

/** Vertical list that keeps the focused row clear of the fading edges. */
class PillList(ctx: Context) : ScrollView(ctx) {
    var light = false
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
        body.background = Flow()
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
        val l = context.label(text.uppercase(resources.configuration.locales[0]), 22, 600, Ui.ink(if (light) 0.6f else 0.42f, light))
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
) : Overlay(ctx), Toned {
    override val light = Ui.light
    private val card = GlassPanel(ctx, scene, 52).apply {
        blur = 26.u
        tint = if (light) 0xb0f0f2f6.toInt() else 0x8016181c.toInt()
        floats = true
    }
    private val veil = View(ctx).apply { setBackgroundColor(0x66000000) }
    private val jelly = Jelly(card)
    private val fluid = !Motion.reduced && Motion.stretch > 0f

    /** The control that opened the dialog. Its glass runs over into the sheet and back again. */
    var origin: RectF? = null
    private var wide = 0f
    private val across = Spring(0f, 0.36f, if (fluid) 0.72f else 1f) { wide = it }
    private val show = Spring(0f, 0.46f, if (fluid) 0.72f else 1f) {
        veil.alpha = it.coerceIn(0f, 1f)
        val o = origin
        if (o == null || Motion.reduced) {
            card.emerge(it)
            jelly.lift(0.9f + 0.1f * it, 0.9f + 0.1f * it)
        } else if (card.width == 0) card.emerge(0f)
        else {
            card.emerge(minOf(it * 4f, 1f), it)
            jelly.lift(lerp(o.width() / card.width, 1f, wide).coerceAtLeast(0.02f), lerp(o.height() / card.height, 1f, it).coerceAtLeast(0.02f))
            card.translationX = (o.centerX() - (card.left + card.width / 2f)) * (1f - wide)
            card.translationY = (o.centerY() - (card.top + card.height / 2f)) * (1f - it)
        }
    }
    private val rows = ArrayList<View>()

    init {
        fill(veil)
        val col = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(44.ui, 44.ui, 44.ui, 40.ui)
            clipChildren = false
            clipToPadding = false
            background = Flow()
        }
        col.addView(ctx.label(title, 34, 700, Ui.ink(1f, light)))
        if (message.isNotEmpty()) col.addView(ctx.label(message, 27, 450, Ui.ink(0.82f, light)).apply {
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
        across.to(1f)
        show.to(1f)
        Motion.towards(0, 0)
        rows.firstOrNull()?.requestFocus()
    }

    override fun leave(done: () -> Unit) {
        across.to(0f)
        show.to(0f, done)
    }
}

/** Small glass menu that grows out of the item it belongs to. */
@SuppressLint("ViewConstructor")
class ContextMenu(
    ctx: Context, scene: GlassScene, anchor: RectF, items: List<Triple<Int, String, () -> Unit>>,
) : Overlay(ctx), Toned {
    override val light = Ui.light
    private val card = GlassPanel(ctx, scene, 40).apply {
        blur = 22.u
        tint = if (light) 0xa0f0f2f6.toInt() else 0x70181a1f
        floats = true
    }
    private val body = FrameLayout(ctx).apply {
        clipChildren = false
        background = Flow()
    }
    private val rows = ArrayList<PillRow>()
    private val fluid = !Motion.reduced && Motion.stretch > 0f

    /** What is left at the item while the menu is drawn out of it; joined to the menu by a neck. */
    private val bud = GlassPanel(ctx, scene, 46)
    private val liquid = tv.gen.os.glass.Liquid(ctx, scene)

    /** The menu is pulled out of its item like a drop: first long and flat, then it fills up. */
    private val wide = Spring(0f, 0.3f, if (fluid) 0.68f else 1f) {
        card.scaleX = lerp(0.18f, 1f, it).coerceAtLeast(0.05f)
        card.alpha = (it * 2.2f).coerceIn(0f, 1f)
    }
    private val show = Spring(0f, 0.42f, if (fluid) 0.64f else 1f) {
        card.scaleY = lerp(0.14f, 1f, it).coerceAtLeast(0.05f)
        rows.forEach { r -> r.alpha = ((it - 0.45f) * 2.4f).coerceIn(0f, 1f) }
        val left = if (fluid) (1f - it).coerceIn(0f, 1f) else 0f
        bud.alpha = minOf(left * 1.5f, 1f)
        bud.scaleX = left.coerceAtLeast(0.01f)
        bud.scaleY = bud.scaleX
        liquid.melt = left * 90.u
        liquid.invalidate()
    }

    init {
        val w = 440
        val h = items.size * 76 + 36
        val s = Ui.scale
        val toRight = if (Ui.rtl) anchor.left / s - 24 - w < 30 else anchor.right / s + 24 + w < Ui.width - 30
        val x = if (toRight) anchor.right / s + 24 else anchor.left / s - 24 - w
        val y = (anchor.centerY() / s - h / 2f).coerceIn(40f, Ui.height - 40f - h)
        val seam = if (toRight) anchor.right / s else anchor.left / s
        addView(liquid, LayoutParams((w + 200).ui, (h + 80).ui).apply { leftMargin = (if (toRight) x - 140 else x - 60).ui; topMargin = (y - 40).ui })
        addView(bud, LayoutParams(92.ui, 92.ui).apply { leftMargin = (seam - 46 + if (toRight) -8 else 8).ui; topMargin = (anchor.centerY() / s - 46).coerceIn(y, y + h - 92).ui })
        addView(card, LayoutParams(w.ui, h.ui).apply { leftMargin = x.ui; topMargin = y.ui })
        liquid.add(card)
        liquid.add(bud)
        // In one pass with the bud the glass has no shadow of its own.
        card.floats = !liquid.works
        card.fill(body)
        items.forEachIndexed { i, (icon, name, act) ->
            val r = PillRow(ctx, name, icon = ctx.glyph(icon)) {
                close()
                act()
            }
            rows += r
            body.addView(r, LayoutParams((w - 40).ui, 64.ui).apply { leftMargin = 20.ui; topMargin = (22 + i * 76).ui })
        }
        card.catchTaps()
        card.pivotX = if (toRight) 0f else w.u
        card.pivotY = (anchor.centerY() - y.u).coerceIn(0f, h.u)
        wide.snap(0f)
        show.snap(0f)
    }

    override fun enter() {
        wide.to(1f)
        show.to(1f)
        rows.first().requestFocus()
    }

    override fun leave(done: () -> Unit) {
        wide.to(0f)
        show.to(0f, done)
    }
}

/** Round profile picture: the initial on a two-tone disc. */
@SuppressLint("ViewConstructor")
class Avatar(ctx: Context, initial: String, private val color: Int, private val config: AvatarConfig? = null) : View(ctx) {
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
        if (config != null) {
            AvatarThumbnail.draw(c, width, height, color, config)
            return
        }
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
