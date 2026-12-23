package tv.gen.os.settings

import tv.gen.os.core.Ui
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import tv.gen.os.R
import tv.gen.os.core.Pref
import tv.gen.os.core.Spring
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import tv.gen.os.home.Art
import tv.gen.os.home.Backdrop
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.ui.Page
import tv.gen.os.ui.PillList
import tv.gen.os.ui.PillRow
import tv.gen.os.ui.Stage
import tv.gen.os.ui.drawIn
import tv.gen.os.ui.glyph

/** A settings screen as data. [rows] is evaluated again every time the screen becomes visible. */
class Screen(val title: String, val icon: Int = 0, val note: String = "", val preview: Boolean = false, val rows: () -> List<Row>)

sealed interface Row {
    val note: String

    class Header(val title: String) : Row {
        override val note = ""
    }

    class Link(val title: String, val value: String = "", override val note: String = "", val open: () -> Screen) : Row
    class Toggle(val title: String, val pref: Pref<Boolean>, override val note: String = "", val on: Int = R.string.on, val off: Int = R.string.off, val then: () -> Unit = {}) : Row
    class Pick(val title: String, val checked: Boolean, override val note: String = "", val act: () -> Unit) : Row
    class Act(val title: String, val value: String = "", override val note: String = "", val destructive: Boolean = false, val chevron: Boolean = false, val act: () -> Unit) : Row
}

/** Two-pane settings: a large glyph and an explanation on the left, capsule rows on the right. */
@SuppressLint("ViewConstructor")
class SettingsPage(stage: Stage, private val screen: Screen) : Page(stage) {
    private val ground = GlassScene(context)
    private val art = ArtCard(this)
    private val note = context.label("", 25, 450, white(0.55f)).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        setLineSpacing(7.u, 1f)
    }
    private val list = PillList(context)
    private val rows = ArrayList<PillRow>()
    private var at = 0

    init {
        clipChildren = false
        val back = Backdrop(context).apply {
            scene = ground
            melt = 1f
            dim = if (screen.preview) 0.25f else 0.72f
        }
        back.show("w") { Art.wallpaper(context, Os.store[Prefs.wallpaper]) }
        ground.fill(back)
        fill(ground)
        place(context.label(screen.title, 54, 700, white(0.5f)).apply { gravity = Gravity.CENTER_HORIZONTAL }, 260, 56, 1400, 76)
        if (screen.preview) place(Preview(context), 170, 190 + Ui.below / 2, 700, 540) else place(art, 255, 235 + Ui.below / 2, 540, 540)
        place(note, 175, 815 + Ui.below / 2, 700, 220)
        place(list, 1034, 168, 820, 912 + Ui.below)
        build()
    }

    private fun build() {
        rows.clear()
        list.body.removeAllViews()
        for (r in screen.rows()) {
            val v = when (r) {
                is Row.Header -> {
                    list.header(r.title)
                    continue
                }
                is Row.Link -> PillRow(context, r.title, r.value, chevron = true) { stage.push(SettingsPage(stage, r.open())) }
                is Row.Toggle -> {
                    lateinit var v: PillRow
                    fun state() = context.getString(if (Os.store[r.pref]) r.on else r.off)
                    v = PillRow(context, r.title, state()) {
                        Os.store[r.pref] = !Os.store[r.pref]
                        r.then()
                        v.value = state()
                    }
                    v
                }
                is Row.Pick -> PillRow(context, r.title) {
                    r.act()
                    refresh()
                }.apply { checked = r.checked }
                is Row.Act -> PillRow(context, r.title, r.value, r.chevron) { r.act() }.apply { destructive = r.destructive }
            }
            val i = rows.size
            v.onFocus = {
                at = i
                note.text = r.note.ifEmpty { screen.note }
            }
            rows += v
            list.row(v)
        }
        if (screen.note.isNotEmpty()) note.text = screen.note
    }

    private fun refresh() {
        val keep = at
        val y = list.scrollY
        build()
        list.scrollTo(0, y)
        rows.getOrNull(keep.coerceAtMost(rows.size - 1))?.requestFocus()
    }

    private var first = true

    override fun shown() {
        if (first) first = false else build()
    }

    override fun focusFirst() {
        rows.getOrNull(at.coerceAtMost(rows.size - 1))?.requestFocus()
    }

    /** Rounded device-like tile, with the screen's glyph or the Gen TV wordmark. */
    private inner class ArtCard(page: SettingsPage) : View(page.context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val g = context.glyph(if (page.screen.icon == 0) R.drawable.ic_wordmark else page.screen.icon, 0xff25272b.toInt())
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            p.shader = LinearGradient(0f, 0f, w * 0.4f, h.toFloat(), 0xff74787f.toInt(), 0xff4b4e54.toInt(), Shader.TileMode.CLAMP)
        }

        override fun onDraw(c: Canvas) {
            c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 118.u, 118.u, p)
            if (screen.icon == 0) {
                val w = width * 0.62f
                val h = w * g.intrinsicHeight / g.intrinsicWidth
                g.setBounds(((width - w) / 2).toInt(), ((height - h) / 2).toInt(), ((width + w) / 2).toInt(), ((height + h) / 2).toInt())
                g.draw(c)
            } else g.drawIn(c, width / 2f - 135.u, height / 2f - 135.u, 270.u)
        }
    }

    /** Live glass sample so quality changes are visible while choosing them. */
    private class Preview(ctx: android.content.Context) : android.widget.FrameLayout(ctx) {
        init {
            clipChildren = false
            val scene = GlassScene(ctx)
            val b = Backdrop(ctx).apply { this.scene = scene }
            b.show("w") { Art.wallpaper(ctx, "bosphorus") }
            scene.fill(b)
            val frame = android.widget.FrameLayout(ctx).apply {
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, 60.u)
                }
                clipToOutline = true
            }
            frame.fill(scene)
            fill(frame)
            val card = GlassPanel(ctx, scene, 70).apply { tint = white(0.10f) }
            place(card, 60, 210, 580, 180)
            val sweep = Spring(0f, 2.6f, 1f) { card.translationX = it * 34.u }
            fun swing(t: Float) {
                if (isAttachedToWindow) sweep.to(t) { swing(-t) }
            }
            post { swing(1f) }
        }
    }
}
