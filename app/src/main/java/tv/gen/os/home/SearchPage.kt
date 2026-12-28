package tv.gen.os.home

import android.annotation.SuppressLint
import android.widget.FrameLayout
import tv.gen.os.core.Ui
import tv.gen.os.R
import tv.gen.os.cinema.Cinema
import tv.gen.os.cinema.DetailPage
import tv.gen.os.cinema.Poster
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

/** Finds apps while typing; the Rust ranker forgives typos and missing accents. Who may use the cinema finds its films as well. */
@SuppressLint("ViewConstructor")
class SearchPage(stage: Stage) : Page(stage) {
    private val ground = GlassScene(context)
    private val field = context.label("", 44, 600)
    private val hint = context.label(context.getString(R.string.search_hint), 44, 500, white(0.4f))
    private val results = FrameLayout(context).apply { clipChildren = false }
    private val none = context.label(context.getString(R.string.no_results), 30, 500, white(0.55f))
    private val keys = Keyboard(context) { update(it) }

    private var turn = 0
    private var below = 0

    /** Titles are looked up once the typing pauses. */
    private val ask = Runnable {
        val mine = turn
        val q = field.text.toString().trim()
        Os.async({ Cinema.search(q) }) { r ->
            if (mine != turn || !isAttachedToWindow) return@async
            val titles = r.getOrNull().orEmpty().take(3)
            none.text = context.getString(R.string.no_results)
            if (titles.isEmpty()) return@async
            none.visibility = INVISIBLE
            results.place(context.label(context.getString(R.string.cinema), 28, 650, white(0.75f)), 0, below + 4)
            titles.forEachIndexed { i, t ->
                val p = Poster(context, t) { stage.push(DetailPage(stage, t)) }
                results.place(p, i * 238, below + 54, Poster.W, Poster.H)
                p.near = true
            }
        }
    }

    init {
        clipChildren = false
        val back = Backdrop(context).apply {
            scene = ground
            melt = 1f
            dim = 0.55f
        }
        back.show("w") { Art.wallpaper(context, Art.current()) }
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
        place(results, 1130, 90, 700, 960)
        place(none, 1130, 110)
        update("")
    }

    private fun update(q: String) {
        field.text = q
        hint.visibility = if (q.isEmpty()) VISIBLE else INVISIBLE
        results.removeAllViews()
        removeCallbacks(ask)
        turn++
        val films = Os.profiles.current.cinema && q.trim().length > 1
        val found = if (q.isBlank()) Os.apps.all().filter { it.id !in Os.apps.hiddenIds() }.take(8) else Os.apps.search(q).take(if (films) 4 else 8)
        // Where the titles start: below the apps, or at the top without any.
        below = (found.size + 1) / 2 * 236
        none.text = context.getString(if (films) R.string.loading else R.string.no_results)
        none.visibility = if (found.isEmpty()) VISIBLE else INVISIBLE
        if (films) postDelayed(ask, 450)
        found.forEachIndexed { i, a ->
            val t = AppTile(context, a, 310.u, 186.u, { stage.pop(); if (a.id != Apps.SEARCH) stage.open(a) }, {})
            // Laid out rather than moved, so the arrow keys find their neighbours.
            results.place(t, i % 2 * 356, i / 2 * 236, 310, 240)
        }
    }

    override fun gone() {
        turn++
        removeCallbacks(ask)
    }

    override fun focusFirst() {
        keys.getChildAt(10).requestFocus()
    }
}
