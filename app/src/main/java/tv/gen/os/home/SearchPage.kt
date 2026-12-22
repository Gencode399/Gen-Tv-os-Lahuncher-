package tv.gen.os.home

import android.annotation.SuppressLint
import android.widget.FrameLayout
import tv.gen.os.core.Ui
import tv.gen.os.R
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import tv.gen.os.ui.Keyboard
import tv.gen.os.ui.Page
import tv.gen.os.ui.Stage

/** Finds apps while typing; the Rust ranker forgives typos and missing accents. */
@SuppressLint("ViewConstructor")
class SearchPage(stage: Stage) : Page(stage) {
    private val ground = GlassScene(context)
    private val field = context.label("", 44, 600)
    private val hint = context.label(context.getString(R.string.search_hint), 44, 500, white(0.4f))
    private val results = FrameLayout(context).apply { clipChildren = false }
    private val none = context.label(context.getString(R.string.no_results), 30, 500, white(0.55f))
    private val keys = Keyboard(context) { update(it) }

    init {
        clipChildren = false
        val back = Backdrop(context).apply {
            scene = ground
            melt = 1f
            dim = 0.55f
        }
        back.show("w") { Art.wallpaper(context, Os.store[Prefs.wallpaper]) }
        ground.fill(back)
        fill(ground)
        val bar = GlassPanel(context, ground, 44).apply {
            tint = white(0.08f)
            blur = 14.u
        }
        place(bar, 96, 90, 900, 88)
        bar.place(hint, 40, 18)
        bar.place(field, 40, 18)
        place(keys, 100, 240, 984, 420)
        place(results, 1130, 90, 700, 900)
        place(none, 1130, 110)
        update("")
    }

    private fun update(q: String) {
        field.text = q
        hint.visibility = if (q.isEmpty()) VISIBLE else INVISIBLE
        results.removeAllViews()
        val found = if (q.isBlank()) Os.apps.visible().take(8) else Os.apps.search(q).take(8)
        none.visibility = if (found.isEmpty()) VISIBLE else INVISIBLE
        found.forEachIndexed { i, a ->
            val t = AppTile(context, a, 310.u, 186.u, { stage.pop(); openLater(a) }, {})
            results.addView(t, FrameLayout.LayoutParams(310.ui, 240.ui))
            t.moveTo((((if (Ui.rtl) 1 - i % 2 else i % 2)) * 356).u, ((i / 2) * 236).u)
        }
    }

    private fun openLater(a: AppEntry) {
        when (a.id) {
            Apps.CINEMA -> stage.openCinema()
            Apps.SETTINGS -> stage.openSettings()
            Apps.SEARCH -> Unit
            else -> Os.apps.launch(context, a)
        }
    }

    override fun focusFirst() {
        keys.getChildAt(10).requestFocus()
    }
}
