package tv.gen.os.home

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
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import tv.gen.os.core.Motion
import tv.gen.os.core.Native
import tv.gen.os.core.Os
import tv.gen.os.core.Spring
import tv.gen.os.core.Touch
import tv.gen.os.core.Ui
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.lerp
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.white
import tv.gen.os.ui.Drag
import tv.gen.os.ui.Overlay
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Recently used apps as a stack of cards: older ones wait at the left, newer ones peek in from the
 * right. Android shows no pictures of other apps to a launcher, so each card is painted in the
 * colours of its app. Up takes a card away.
 */
@SuppressLint("ViewConstructor")
class Switcher(ctx: Context, apps: List<AppEntry>, private val open: (AppEntry) -> Unit) : Overlay(ctx) {
    private val veil = View(ctx).apply { setBackgroundColor(0xd90a0b0e.toInt()) }
    private val cards = ArrayList<Card>()
    private var index = 0
    private val pos: Spring = Spring(0f, 0.44f, 0.76f) { arrange() }
    private val show: Spring = Spring(0f, 0.5f, 0.78f) {
        veil.alpha = it.coerceIn(0f, 1f)
        arrange()
    }

    init {
        fill(veil)
        // Older cards lie underneath.
        cards += apps.map { Card(ctx, it) }
        cards.asReversed().forEach { place(it, 430, 170, W, H + HEAD) }
        cards.forEach { c -> c.setOnClickListener { if (cards.getOrNull(index) === c) choose() else go(cards.indexOf(c)) } }
        isFocusable = true
        isFocusableInTouchMode = true
        show.snap(0f)
    }

    private fun arrange() {
        val t = show.value
        cards.forEachIndexed { i, c ->
            val d = i - pos.value + c.lag.value
            val back = d.coerceAtLeast(0f)
            val s = lerp(0.72f, 1f, t) * (1f - 0.075f * back.coerceAtMost(5f))
            // A card in quick motion is drawn out along its way.
            val pull = if (Motion.reduced) 0f else (abs(pos.velocity) * 0.012f * Motion.stretch).coerceAtMost(0.07f)
            c.scaleX = s * (1f + pull)
            c.scaleY = s * (1f - pull * 0.6f)
            val x = if (d >= 0) -(330 * back - 28 * back * back.coerceAtMost(4f)) else 1090 * -d
            c.translationX = x.u * Ui.dir
            c.translationY = c.gone.value * -900.u
            c.alpha = (t * (1.15f - 0.24f * back) - c.gone.value).coerceIn(0f, 1f)
            c.head = (1f - abs(d) * 1.6f).coerceIn(0f, 1f)
        }
    }

    private fun go(i: Int) {
        if (i !in cards.indices) {
            if (!Motion.reduced) pos.push(if (i < 0) -2.2f else 2.2f)
            return
        }
        index = i
        Os.sounds.move()
        pos.to(i.toFloat())
        contentDescription = cards[i].app.label
    }

    private fun choose() {
        val a = cards.getOrNull(index)?.app ?: return
        Os.sounds.select()
        close()
        open(a)
    }

    private fun dismissCard() {
        val c = cards.getOrNull(index) ?: return
        Os.apps.forget(c.app.id)
        Os.sounds.back()
        c.gone.to(1f) {
            cards.remove(c)
            removeView(c)
            if (cards.isEmpty()) return@to close()
            index = index.coerceAtMost(cards.size - 1)
            // The older cards close the gap.
            cards.drop(index).forEach {
                it.lag.snap(1f)
                it.lag.to(0f)
            }
            pos.to(index.toFloat())
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val act: () -> Unit = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { { go(index + Ui.dir) } }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { { go(index - Ui.dir) } }
            KeyEvent.KEYCODE_DPAD_UP -> { { if (e.repeatCount == 0) dismissCard() } }
            KeyEvent.KEYCODE_DPAD_DOWN -> { {} }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (e.action == KeyEvent.ACTION_UP) choose()
                return true
            }
            else -> return super.dispatchKeyEvent(e)
        }
        if (e.action == KeyEvent.ACTION_DOWN) act()
        return true
    }

    private val slide = Drag(ctx, false, { by -> pos.snap((pos.value - by / 420.u * Ui.dir).coerceIn(-0.4f, cards.size - 0.6f)) }) { v ->
        index = (pos.value - v / 2600.u * Ui.dir).roundToInt().coerceIn(cards.indices)
        pos.to(index.toFloat())
    }

    override fun onInterceptTouchEvent(e: MotionEvent) = slide.feed(e)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (slide.feed(e)) return true
        return super.onTouchEvent(e)
    }

    override fun enter() {
        requestFocus()
        // The first card is the app that was open last, so start on the one before it, like tvOS.
        index = if (cards.size > 1 && !Touch.active) 1 else 0
        pos.snap(0f)
        pos.to(index.toFloat())
        show.to(1f)
    }

    override fun leave(done: () -> Unit) = show.to(0f, done)

    private inner class Card(ctx: Context, val app: AppEntry) : View(ctx) {
        val gone: Spring = Spring(0f, 0.36f, 1f) { arrange() }
        val lag: Spring = Spring(0f, 0.42f, 0.8f) { arrange() }
        var head = 0f
            set(v) {
                if (field == v) return
                field = v
                invalidate()
            }
        private val body = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = 0xff24272d.toInt() }
        private val art = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xff000000.toInt() }
        private val text = ctx.label("", 32, 650).paint
        private val box = RectF()

        init {
            isFocusable = false
            isClickable = true
            isSoundEffectsEnabled = false
            contentDescription = app.label
            pivotX = W.u / 2
            pivotY = (HEAD + H / 2).u
            Os.async({ Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888).also { Native.mesh(it, if (app.palette.isEmpty()) intArrayOf(0xff30343c.toInt()) else app.palette, app.id.hashCode() or 1) } }) { r ->
                r.getOrNull()?.let { b ->
                    body.shader = shader(b, 0f, HEAD.u, W.u, H.u)
                    invalidate()
                }
            }
        }

        private fun shader(b: Bitmap, x: Float, y: Float, w: Float, h: Float) = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setScale(w / b.width, h / b.height)
                postTranslate(x, y)
            })
        }

        private fun picture(c: Canvas, x: Float, y: Float, w: Float) {
            val h = w * 0.6f
            art.shader = shader(app.card, x, y, w, h)
            c.drawRoundRect(x, y, x + w, y + h, h * 0.17f, h * 0.17f, art)
        }

        override fun onDraw(c: Canvas) {
            val w = W.u
            val top = HEAD.u
            box.set(0f, top, w, top + H.u)
            shadow.setShadowLayer(44.u, 0f, 20.u, 0x99000000.toInt())
            c.drawRoundRect(box, 48.u, 48.u, shadow)
            c.drawRoundRect(box, 48.u, 48.u, body)
            picture(c, w / 2 - 210.u, top + H.u / 2 - 126.u, 420.u)
            edge.strokeWidth = 2.u
            edge.shader = LinearGradient(0f, top, w, top + H.u, white(0.55f), white(0.10f), Shader.TileMode.CLAMP)
            box.inset(1.u, 1.u)
            c.drawRoundRect(box, 47.u, 47.u, edge)
            if (head <= 0f) return
            // Icon and name stand above the card in the middle.
            val tw = text.measureText(app.label).coerceAtMost(700.u)
            val x = (w - tw - 88.u) / 2
            art.alpha = (255 * head).toInt()
            picture(c, if (Ui.rtl) w - x - 70.u else x, 30.u, 70.u)
            art.alpha = 255
            text.color = white(head)
            c.drawText(app.label, if (Ui.rtl) x else x + 88.u, 62.u, text)
        }
    }

    private companion object {
        const val W = 1060
        const val H = 596
        const val HEAD = 100
    }
}
