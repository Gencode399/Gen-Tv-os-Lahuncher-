package tv.gen.os.cinema

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import tv.gen.os.R
import tv.gen.os.core.Jelly
import tv.gen.os.core.Os
import tv.gen.os.core.Spring
import tv.gen.os.core.Touch
import tv.gen.os.core.Ui
import tv.gen.os.core.black
import tv.gen.os.core.label
import tv.gen.os.core.mix
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.glass.Glass
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import tv.gen.os.glass.Tier
import tv.gen.os.ui.drawIn
import tv.gen.os.ui.focusable
import tv.gen.os.ui.glyph
import kotlin.math.cos
import kotlin.math.sin

/**
 * The film as the glass above it sees it. The film itself plays in a layer of its own, which keeps it
 * sharp and cheap but out of reach for any lens, so while controls are in view small copies of it
 * are taken and shown to the glass alone.
 */
@SuppressLint("ViewConstructor")
internal class Mirror(ctx: Context, private val film: SurfaceView, private val scene: GlassScene) : View(ctx) {
    private val pair = arrayOfNulls<Bitmap>(2)
    private var at = 0
    private var ready = false
    private var on = false
    private var busy = false
    private val p = Paint(Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()
    private val shade = Paint()
    private val again = Runnable { shoot() }

    fun run(on: Boolean) {
        if (on == this.on) return
        this.on = on
        removeCallbacks(again)
        if (on) shoot()
    }

    private fun shoot() {
        if (!on || busy) return
        val b = pair[1 - at] ?: Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888).also { pair[1 - at] = it }
        // Also tells the graphics chip that the picture it still holds is out of date.
        b.eraseColor(0xff000000.toInt())
        busy = true
        val asked = runCatching {
            PixelCopy.request(film, b, { r ->
                busy = false
                if (r == PixelCopy.SUCCESS && on) {
                    at = 1 - at
                    ready = true
                    invalidate()
                    scene.touch()
                    Glass.sync()
                }
                // A protected film shows itself to nobody; asking often would be for nothing.
                if (on) postDelayed(again, if (r != PixelCopy.SUCCESS) 700 else if (Glass.tier == Tier.LOW) 200 else 60)
            }, Os.main)
        }.isSuccess
        if (!asked) {
            busy = false
            postDelayed(again, 250)
        }
    }

    fun free() {
        run(false)
        ready = false
        if (!busy) pair.fill(null)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        shade.shader = LinearGradient(0f, h * SHADE, 0f, h.toFloat(), 0, black(DARK), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(0xff000000.toInt())
        val b = pair[at]
        if (ready && b != null) {
            box.set(film.left.toFloat(), film.top.toFloat(), film.right.toFloat(), film.bottom.toFloat())
            c.drawBitmap(b, null, box, p)
        }
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shade)
    }

    companion object {
        /** Where the picture starts to get darker towards the controls, and how dark it gets. */
        const val SHADE = 0.48f
        const val DARK = 0.68f
    }
}

/** Round button or capsule of the player: glass over the film, solid white in focus. */
@SuppressLint("ViewConstructor")
internal class GlassButton(ctx: Context, scene: GlassScene, icon: Int, val text: String, private val glyphSize: Int = 38, press: (GlassButton) -> Unit) : GlassPanel(ctx, scene, 90) {
    private var glyph = if (icon != 0) ctx.glyph(icon) else null
    private val t = ctx.label("", 27, 600).paint.apply { textAlign = Paint.Align.CENTER }

    /** The width its text asks for, in design units. */
    val wide get() = (t.measureText(text) / Ui.scale).toInt() + 56
    private val face = object : View(ctx) {
        override fun onDraw(c: Canvas) {
            val ink = mix(-1, 0xff0b0c0e.toInt(), focus.value.coerceIn(0f, 1f))
            val g = glyph
            if (g != null) {
                g.setTint(ink)
                g.drawIn(c, (width - glyphSize.u) / 2, (height - glyphSize.u) / 2, glyphSize.u)
            } else {
                t.color = ink
                c.drawText(text, width / 2f, height / 2f - (t.ascent() + t.descent()) / 2, t)
            }
        }
    }
    private val jelly = Jelly(this)
    private val focus: Spring = Spring(0f, 0.28f, 0.72f) {
        jelly.lift(1f + 0.1f * it, 1f + 0.1f * it)
        light()
    }

    /** Lit softly while what it opened is in view. */
    var open = false
        set(v) {
            field = v
            light()
        }

    init {
        tint = 0x40202329
        blur = 9.u
        depth = 20.u
        refraction = 44.u
        addView(face, LayoutParams(-1, -1))
        focusable(focus, { press(this) })
        contentDescription = text
    }

    private fun light() {
        lit = maxOf(focus.value.coerceIn(0f, 1f), if (open) 0.34f else 0f)
        face.invalidate()
    }

    fun show(icon: Int) {
        glyph = context.glyph(icon)
        face.invalidate()
    }
}

/** The line of time: a thin glass rail, what was seen in white, and an upright mark for now. */
@SuppressLint("ViewConstructor")
internal class TimeLine(ctx: Context, private val host: Host) : View(ctx) {
    interface Host {
        val total: Long
        val now: Long
        val loaded: Long

        /** Where the search stands, or -1. */
        val scrub: Long
        val paused: Boolean

        /** 2 to 4 while winding, negative backwards. */
        val winding: Int
        fun drag(to: Long, done: Boolean): Boolean
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val t = ctx.label("", 24, 650, fixed = true).paint.apply {
        color = -1
        fontFeatureSettings = "tnum"
    }
    private val play = ctx.glyph(R.drawable.ic_play_fill)
    private val pause = ctx.glyph(R.drawable.ic_pause_fill)
    private val ahead = ctx.glyph(R.drawable.ic_fast_forward_fill)

    /** Thicker while somebody searches. */
    private val thick = Spring(0f, 0.3f, 0.8f) { invalidate() }

    fun searching(on: Boolean) = thick.to(if (on) 1f else 0f)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val total = host.total
        if (total <= 0) return false
        val to = (total * (e.x / width).coerceIn(0f, 1f)).toLong()
        return when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> host.drag(to, false)
            MotionEvent.ACTION_UP -> host.drag(to, true)
            else -> host.drag(-1, true)
        }
    }

    override fun onDraw(c: Canvas) {
        val total = host.total
        val here = if (host.scrub >= 0) host.scrub else host.now
        val w = width.toFloat()
        val y = 26.u
        val r = (7 + 3 * thick.value).u
        p.color = white(0.26f)
        c.drawRoundRect(0f, y - r, w, y + r, r, r, p)
        val line = 1.4f.u.coerceAtLeast(1f)
        if (total > 0) {
            fun x(ms: Long) = (w * ms / total).coerceIn(0f, w)
            p.color = white(0.16f)
            c.drawRoundRect(0f, y - r, x(host.loaded).coerceAtLeast(2 * r), y + r, r, r, p)
            p.color = white(0.86f)
            c.save()
            c.clipRect(0f, y - r, x(here), y + r)
            c.drawRoundRect(0f, y - r, w, y + r, r, r, p)
            c.restore()
            // Where the film goes on when the search is given up.
            if (host.scrub >= 0) {
                p.color = white(0.6f)
                c.drawRect(x(host.now) - 1.5f.u, y - r, x(host.now) + 1.5f.u, y + r, p)
            }
        }
        edge.strokeWidth = line
        edge.color = white(0.3f)
        c.drawRoundRect(line / 2, y - r + line / 2, w - line / 2, y + r - line / 2, r, r, edge)
        if (total <= 0) return
        val x = (w * here / total).coerceIn(2.u, w - 2.u)
        val up = r + (3 + 6 * thick.value).u
        p.color = -1
        c.drawRoundRect(x - 2.u, y - up, x + 2.u, y + up, 2.u, 2.u, p)
        val now = clock(here)
        val size = t.measureText(now)
        val rest = "-" + clock(total - here)
        val far = t.measureText(rest)
        val room = 40.u
        val left = (x - size / 2).coerceIn(0f, w - far - size - room * 2)
        c.drawText(now, left, y + 42.u, t)
        c.drawText(rest, w - far, y + 42.u, t)
        // Beside the time stands what the remote's play button would find: winding, or a pause.
        val by = host.winding
        if (by != 0) {
            c.save()
            if (by < 0) c.scale(-1f, 1f, left + size + 26.u, 0f)
            ahead.drawIn(c, left + size + 12.u, y + 19.u, 28.u)
            c.restore()
            c.drawText(kotlin.math.abs(by).toString() + "×", left + size + 44.u, y + 42.u, t)
        } else if (host.paused) pause.drawIn(c, left + size + 12.u, y + 20.u, 27.u)
        else if (host.scrub >= 0) play.drawIn(c, left + size + 12.u, y + 20.u, 27.u)
    }

    companion object {
        fun clock(ms: Long): String {
            val s = ms.coerceAtLeast(0) / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
        }
    }
}

/** Twelve spokes that light up one after the other. */
internal class Wheel(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    override fun onDraw(c: Canvas) {
        val r = width / 2f
        val turn = (android.os.SystemClock.uptimeMillis() / 80 % 12).toInt()
        p.strokeWidth = r * 0.16f
        for (i in 0 until 12) {
            val a = Math.PI * i / 6
            val late = (turn - i + 12) % 12
            p.color = white(1f - late * 0.075f)
            val x = sin(a).toFloat()
            val y = -cos(a).toFloat()
            c.drawLine(r + x * r * 0.5f, r + y * r * 0.5f, r + x * r * 0.88f, r + y * r * 0.88f, p)
        }
        if (isShown && alpha > 0f) postInvalidateDelayed(80)
    }
}

/** A card in one of the player's tabs. */
internal class Card(
    ctx: Context, private val shape: Shape, private val title: String, private val sub: String, picture: String = "", private val part: Float = 0f,
    private val chosen: Boolean = false, press: () -> Unit,
) : View(ctx) {
    enum class Shape(val w: Int, val h: Int) { PICTURE(300, 238), PERSON(170, 238), TEXT(400, 238) }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val art = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bold = ctx.label("", 24, 600).paint
    private val soft = ctx.label("", 21, 480).paint
    private val tick = ctx.glyph(R.drawable.ic_check)
    private var ready = false
    private val jelly = Jelly(this, 0.6f)
    private val focus = Spring(0f, 0.3f, 0.72f) {
        jelly.lift(1f + 0.06f * it, 1f + 0.06f * it)
        invalidate()
    }

    init {
        focusable(focus, press)
        contentDescription = "$title $sub".trim()
        if (picture.isNotEmpty()) Images.into(picture, 300) { fit(it) }
    }

    private val box get() = if (shape == Shape.PERSON) RectF(20.u, 6.u, 150.u, 136.u) else RectF(0f, 0f, width.toFloat(), 168.u)

    private fun fit(b: Bitmap) {
        val r = if (shape == Shape.PERSON) RectF(20.u, 6.u, 150.u, 136.u) else RectF(0f, 0f, shape.w.u, 168.u)
        val k = maxOf(r.width() / b.width, r.height() / b.height)
        art.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setScale(k, k)
                // Faces sit in the upper part of a portrait.
                postTranslate(r.centerX() - b.width * k / 2, r.top + (r.height() - b.height * k) * if (shape == Shape.PERSON) 0.2f else 0.4f)
            })
        }
        ready = true
        invalidate()
    }

    private fun lines(c: Canvas, s: String, t: TextPaint, x: Float, y: Float, w: Float, most: Int, center: Boolean = false): Float {
        if (s.isEmpty()) return y
        val l = StaticLayout.Builder.obtain(s, 0, s.length, t, w.toInt()).setMaxLines(most).setEllipsize(TextUtils.TruncateAt.END)
            .setAlignment(if (center) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL).setLineSpacing(3.u, 1f).setIncludePad(false).build()
        c.save()
        c.translate(x, y)
        l.draw(c)
        c.restore()
        return y + l.height
    }

    override fun onDraw(c: Canvas) {
        val f = focus.value.coerceIn(0f, 1f)
        val w = width.toFloat()
        if (shape == Shape.TEXT) {
            p.color = mix(white(0.12f), -1, f)
            c.drawRoundRect(0f, 0f, w, height.toFloat(), 30.u, 30.u, p)
            bold.color = mix(-1, 0xff0b0c0e.toInt(), f)
            soft.color = mix(white(0.65f), 0xa0000000.toInt(), f)
            if (chosen) {
                tick.setTint(bold.color)
                tick.drawIn(c, w - 54.u, 22.u, 30.u)
            }
            lines(c, sub, soft, 26.u, 26.u, w - 90.u, 1)
            lines(c, title, bold, 26.u, 62.u, w - 52.u, 5)
            return
        }
        val b = box
        val r = if (shape == Shape.PERSON) b.width() / 2 else 22.u
        p.color = white(0.14f)
        if (f > 0f) p.setShadowLayer(18.u * f, 0f, 8.u * f, black(0.5f)) else p.clearShadowLayer()
        c.drawRoundRect(b, r, r, p)
        p.clearShadowLayer()
        if (ready) c.drawRoundRect(b, r, r, art)
        else if (shape == Shape.PERSON) {
            bold.color = white(0.8f)
            lines(c, title.take(1), bold, b.left, b.centerY() - 14.u, b.width(), 1, true)
        }
        if (part > 0f) {
            p.color = black(0.45f)
            c.drawRoundRect(b.left + 16.u, b.bottom - 22.u, b.right - 16.u, b.bottom - 14.u, 4.u, 4.u, p)
            p.color = -1
            c.drawRoundRect(b.left + 16.u, b.bottom - 22.u, b.left + 16.u + (b.width() - 32.u) * part.coerceIn(0.02f, 1f), b.bottom - 14.u, 4.u, 4.u, p)
        }
        if (f > 0f) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = 5.u
            p.color = white(f)
            c.drawRoundRect(b.left - 5.u, b.top - 5.u, b.right + 5.u, b.bottom + 5.u, r + 5.u, r + 5.u, p)
            p.style = Paint.Style.FILL
        }
        bold.color = white(0.8f + 0.2f * f)
        soft.color = white(0.6f)
        val center = shape == Shape.PERSON
        val y = lines(c, title, bold, 2.u, b.bottom + 14.u, w - 4.u, if (center) 2 else 1, center)
        lines(c, sub, soft, 2.u, y + 4.u, w - 4.u, 1, center)
    }
}

/** Cards side by side. */
internal class Strip(ctx: Context) : HorizontalScrollView(ctx) {
    val cards = ArrayList<View>()
    private val row = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
        setPadding(36.ui, 0, 36.ui, 0)
        if (Ui.rtl) layoutDirection = LAYOUT_DIRECTION_RTL
    }

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        isFocusable = false
        clipToPadding = false
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(50.ui)
        // Cards end where the sheet of glass they lie on ends, round corners included.
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(2.ui, 2.ui, v.width - 2.ui, v.height - 2.ui, 46.u)
        }
        clipToOutline = true
        addView(row, LayoutParams(-2, -1))
    }

    fun add(c: Card, shape: Card.Shape) {
        cards += c
        row.addView(c, LinearLayout.LayoutParams(shape.w.ui, shape.h.ui).apply { marginEnd = 26.ui })
    }

    override fun computeScrollDeltaToGetChildRectOnScreen(r: android.graphics.Rect): Int {
        if (Touch.active) return 0
        r.left -= 220.ui
        r.right += 220.ui
        return super.computeScrollDeltaToGetChildRectOnScreen(r)
    }
}
