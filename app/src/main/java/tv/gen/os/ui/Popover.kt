package tv.gen.os.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import tv.gen.os.R
import tv.gen.os.core.Jelly
import tv.gen.os.core.Motion
import tv.gen.os.core.Os
import tv.gen.os.core.Spring
import tv.gen.os.core.Ui
import tv.gen.os.core.label
import tv.gen.os.core.lerp
import tv.gen.os.core.mix
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene

/** One line of a [Popover]. */
sealed interface Item {
    class Head(val text: String) : Item
    object Line : Item

    /** Closes the menu when chosen, unless it leads [into] another one. */
    class Choice(val text: String, val value: String = "", val checked: Boolean = false, val into: (() -> List<Item>)? = null, val act: () -> Unit = {}) : Item
}

/**
 * The glass menu above a button of the player: plain lines on one sheet, a tick before what is
 * chosen, thin rules between groups, and only the line in focus is white.
 */
@SuppressLint("ViewConstructor")
class Popover(ctx: Context, scene: GlassScene, private val anchor: RectF, first: () -> List<Item>) : Overlay(ctx) {
    private val card = GlassPanel(ctx, scene, 56).apply {
        tint = 0x5c1b1d22
        blur = 20.u
        depth = 34.u
        refraction = 60.u
        floats = true
    }
    private val body = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
        background = Flow()
        setPadding(PAD.ui, PAD.ui, PAD.ui, PAD.ui)
    }
    private val scroll = object : ScrollView(ctx) {
        override fun computeScrollDeltaToGetChildRectOnScreen(r: android.graphics.Rect): Int {
            r.top -= 90.ui
            r.bottom += 90.ui
            return super.computeScrollDeltaToGetChildRectOnScreen(r)
        }
    }.apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        isFocusable = false
        clipToPadding = false
        addView(body, LayoutParams(-1, -2))
    }

    /** The way back out of nested menus. */
    private val way = ArrayList<() -> List<Item>>()
    private val fluid = !Motion.reduced && Motion.stretch > 0f
    private val show = Spring(0f, 0.4f, if (fluid) 0.7f else 1f) {
        card.emerge(minOf(it * 1.6f, 1f), it)
        if (!Motion.reduced) {
            card.scaleX = lerp(0.3f, 1f, it).coerceAtLeast(0.05f)
            card.scaleY = lerp(0.12f, 1f, it).coerceAtLeast(0.05f)
        }
    }

    init {
        way += first
        isFocusableInTouchMode = true
        card.fillWith(scroll)
        card.catchTaps()
        addView(card, LayoutParams(WIDE.ui, 100.ui))
        build()
        show.snap(0f)
    }

    private fun GlassPanel.fillWith(v: View) = addView(v, LayoutParams(-1, -1))

    private fun build() {
        // Held here for a moment, or the focus would fall through to the page below.
        if (isAttachedToWindow) requestFocus()
        body.removeAllViews()
        var h = PAD * 2
        var chosen: View? = null
        var top: View? = null
        for (i: Item in way[way.size - 1].invoke()) {
            val (v, tall) = when (i) {
                is Item.Head -> context.label(i.text, 25, 550, white(0.72f)).apply { setPadding(26.ui, 12.ui, 26.ui, 0) } to 54
                Item.Line -> Rule(context) to 23
                is Item.Choice -> Line(context, i) {
                    val next = i.into
                    if (next != null) {
                        way += next
                        build()
                    } else {
                        close()
                        i.act()
                    }
                } to if (i.value.isEmpty()) 72 else 92
            }
            if (i is Item.Choice) {
                if (top == null) top = v
                if (i.checked && chosen == null) chosen = v
            }
            h += tall
            body.addView(v, LinearLayout.LayoutParams(-1, tall.ui))
        }
        val s = Ui.scale
        val most = (anchor.top / s - GAP - 40).toInt()
        val high = minOf(h, most, 760)
        card.layoutParams = LayoutParams(WIDE.ui, high.ui).apply {
            // Flush with the outer edge of its button, as on tvOS.
            leftMargin = (if (Ui.rtl) anchor.left else anchor.right - WIDE.u).toInt().coerceIn(20.ui, (Ui.width - WIDE - 20).ui)
            topMargin = (anchor.top - (GAP + high).u).toInt()
            card.pivotX = anchor.centerX() - leftMargin
            card.pivotY = high.u
        }
        scroll.scrollTo(0, 0)
        (chosen ?: top)?.let { v -> if (isAttachedToWindow) v.post { v.requestFocus() } }
    }

    override fun back(): Boolean {
        if (way.size < 2) return false
        way.removeAt(way.size - 1)
        Os.sounds.back()
        build()
        return true
    }

    override fun enter() {
        show.to(1f)
        Motion.towards(0, 0)
        val rows = (0 until body.childCount).map { body.getChildAt(it) }.filterIsInstance<Line>()
        (rows.firstOrNull { it.item.checked } ?: rows.firstOrNull())?.requestFocus()
    }

    override fun leave(done: () -> Unit) = show.to(0f, done)

    private class Rule(ctx: Context) : View(ctx) {
        private val p = Paint().apply { color = white(0.28f) }
        override fun onDraw(c: Canvas) = c.drawRect(26.u, height / 2f, width - 26.u, height / 2f + 1.5f.u.coerceAtLeast(1f), p)
    }

    private class Line(ctx: Context, val item: Item.Choice, press: () -> Unit) : View(ctx), Flowing {
        override val corner get() = minOf(height * scaleY / 2f, 40.u)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val t = ctx.label("", 28, 550).paint
        private val small = ctx.label("", 23, 480).paint
        private val tick = ctx.glyph(R.drawable.ic_check)
        private val more = ctx.glyph(R.drawable.ic_caret_right)
        private val jelly = Jelly(this, 0.4f)
        private val focus = Spring(0f, 0.28f, 0.72f) {
            jelly.lift(1f + 0.02f * it, 1f + 0.03f * it)
            invalidate()
        }

        init {
            focusable(focus, press)
            contentDescription = if (item.value.isEmpty()) item.text else "${item.text}, ${item.value}"
        }

        override fun onDraw(c: Canvas) {
            val f = focus.value.coerceIn(0f, 1f)
            val w = width.toFloat()
            val h = height.toFloat()
            if (flow?.works != true && f > 0.01f) {
                p.color = white(f)
                c.drawRoundRect(0f, 0f, w, h, corner, corner, p)
            }
            val ink = mix(-1, 0xff0b0c0e.toInt(), f)
            fun at(x: Float, size: Float) = if (Ui.rtl) w - x - size else x
            if (item.checked) {
                tick.setTint(ink)
                tick.drawIn(c, at(24.u, 32.u), h / 2 - 16.u, 32.u)
            }
            var room = w - 72.u - 26.u
            if (item.into != null) {
                more.setTint(mix(white(0.85f), ink, f))
                c.save()
                if (Ui.rtl) c.scale(-1f, 1f, w / 2, 0f)
                more.drawIn(c, w - 50.u, h / 2 - 14.u, 28.u)
                c.restore()
                room -= 34.u
            }
            t.color = ink
            val name = TextUtils.ellipsize(item.text, t, room, TextUtils.TruncateAt.END).toString()
            val mid = h / 2 - (t.ascent() + t.descent()) / 2
            c.drawText(name, at(72.u, t.measureText(name)), if (item.value.isEmpty()) mid else mid - 16.u, t)
            if (item.value.isEmpty()) return
            small.color = mix(white(0.72f), 0xb0000000.toInt(), f)
            val v = TextUtils.ellipsize(item.value, small, room, TextUtils.TruncateAt.END).toString()
            c.drawText(v, at(72.u, small.measureText(v)), mid + 17.u, small)
        }
    }

    private companion object {
        const val WIDE = 470
        const val PAD = 16
        const val GAP = 24
    }
}
