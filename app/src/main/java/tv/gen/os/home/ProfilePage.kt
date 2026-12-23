package tv.gen.os.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import tv.gen.os.R
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.Profile
import tv.gen.os.core.Spring
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.glass.GlassScene
import tv.gen.os.ui.Avatar
import tv.gen.os.ui.Page
import tv.gen.os.ui.PinPage
import tv.gen.os.ui.Stage
import tv.gen.os.ui.TextPage
import tv.gen.os.ui.focusable
import tv.gen.os.ui.glyph
import tv.gen.os.ui.lines

/** "Who's watching?" Shown when the TV wakes and from Control Center. */
@SuppressLint("ViewConstructor")
class ProfilePage(stage: Stage) : Page(stage) {
    override val lift get() = 0.5f
    override val backable get() = super.backable && !back()
    private val faces = ArrayList<View>()

    init {
        clipChildren = false
        val ground = GlassScene(context)
        val back = Backdrop(context).apply {
            scene = ground
            melt = 1f
            dim = 0.5f
        }
        back.show("w") { Art.wallpaper(context, Os.store[Prefs.wallpaper]) }
        ground.fill(back)
        fill(ground)
        place(context.label(context.getString(R.string.who), 60, 700).apply { gravity = Gravity.CENTER_HORIZONTAL }, 260, 250, 1400, 90)

        val all = Os.profiles.all
        val canAdd = all.size < 6
        val count = all.size + if (canAdd) 1 else 0
        val start = 960 - (count * 270 - 60) / 2
        all.forEachIndexed { i, p ->
            faces += place(Face(context, p.name, Avatar(context, p.initial, p.color), p.locked) { choose(p) }, start + i * 270, 440, 210, 320)
        }
        if (canAdd) {
            val plus = object : View(context) {
                val g = context.glyph(R.drawable.ic_plus, white(0.85f))
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = white(0.14f) }
                override fun onDraw(c: Canvas) {
                    c.drawCircle(width / 2f, height / 2f, width / 2f, p)
                    g.setBounds((width * 0.32f).toInt(), (height * 0.32f).toInt(), (width * 0.68f).toInt(), (height * 0.68f).toInt())
                    g.draw(c)
                }
            }
            faces += place(Face(context, context.getString(R.string.add_profile), plus, false) { add() }, start + all.size * 270, 440, 210, 320)
        }
    }

    private fun choose(p: Profile) {
        if (p.id == Os.profiles.current.id && !p.locked) return stage.pop()
        if (p.locked) stage.push(PinPage(stage, context.getString(R.string.enter_pin)) { pin ->
            p.unlocks(pin).also { ok -> if (ok) stage.switchProfile(p.id) }
        }) else stage.switchProfile(p.id)
    }

    private fun add() = stage.push(TextPage(stage, context.getString(R.string.profile_name), "") { name ->
        val p = Os.profiles.create(name)
        Os.profiles.put(p)
        stage.switchProfile(p.id)
    })

    override fun focusFirst() {
        val i = Os.profiles.all.indexOfFirst { it.id == Os.profiles.current.id }
        faces.getOrNull(i)?.requestFocus()
    }

    /** A locked profile cannot be skipped with Back after the TV wakes. */
    override fun back() = Os.profiles.current.locked
}

@SuppressLint("ViewConstructor")
private class Face(ctx: Context, name: String, avatar: View, locked: Boolean, onClick: () -> Unit) : FrameLayout(ctx) {
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = -1 }
    private val focus = Spring(0f, 0.32f, 0.72f) {
        scaleX = 1f + 0.12f * it
        scaleY = 1f + 0.12f * it
        invalidate()
    }

    init {
        clipChildren = false
        setWillNotDraw(false)
        focusable(focus, onClick)
        contentDescription = name
        place(avatar, 0, 0, 210, 210)
        val l = context.label(name, 30, 600).lines(1).apply { gravity = Gravity.CENTER_HORIZONTAL }
        addView(l, LayoutParams(-1, -2).apply { topMargin = 236.ui })
        if (locked) place(View(context).apply { background = ctx.glyph(R.drawable.ic_lock_simple_fill, white(0.7f)) }, 91, 284, 28, 28)
        pivotY = 105.u
    }

    override fun dispatchDraw(c: Canvas) {
        super.dispatchDraw(c)
        val f = focus.value.coerceIn(0f, 1f)
        if (f > 0f) {
            ring.strokeWidth = 7.u
            ring.alpha = (255 * f).toInt()
            c.drawCircle(105.u, 105.u, 117.u, ring)
        }
    }
}
