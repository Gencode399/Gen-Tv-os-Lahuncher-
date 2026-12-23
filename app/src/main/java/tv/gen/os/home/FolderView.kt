package tv.gen.os.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import tv.gen.os.R
import tv.gen.os.core.Motion
import tv.gen.os.core.Os
import tv.gen.os.core.Spring
import tv.gen.os.core.Ui
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.lerp
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.ui.ContextMenu
import tv.gen.os.ui.Overlay
import tv.gen.os.ui.Stage
import tv.gen.os.ui.catchTaps

/** An open folder: a sheet of glass that swells out of the folder's tile. */
@SuppressLint("ViewConstructor")
class FolderView(ctx: Context, private val stage: Stage, private val folder: AppEntry, from: RectF, private val tile: View? = null) : Overlay(ctx) {
    private val bug = Os.store[tv.gen.os.core.Prefs.bug]
    private val veil = View(ctx).apply { setBackgroundColor(0x73000000) }
    private val name = ctx.label(folder.label, 46, 700).apply { gravity = Gravity.CENTER_HORIZONTAL }
    private val card = GlassPanel(ctx, stage.scene, 64).apply {
        tint = white(0.12f)
        blur = if (bug and 8 == 0) 24.u else 7.u
        depth = 44.u
        refraction = 70.u
        floats = true
    }
    private val inner = FrameLayout(ctx).apply { clipChildren = false }
    private val apps = folder.members.take(MAX)
    private val columns = minOf(COLUMNS, apps.size.coerceAtLeast(3))
    private val rows = (apps.size + columns - 1) / columns
    private val w = columns * PITCH_X - (PITCH_X - TILE) + 2 * PAD
    private val h = rows * PITCH_Y + 2 * PAD - 40
    private val tiles = ArrayList<AppTile>()

    // The sheet starts with the size and place of the tile.
    private val startX = from.width() / w.u
    private val startY = from.height() / h.u
    private val offX = from.centerX() - Ui.width.u / 2
    private val offY = from.centerY() - (Ui.height.u / 2 + 30.u)
    private val fluid = !Motion.reduced && Motion.stretch > 0f
    private val across = Spring(0f, 0.36f, if (fluid) 0.7f else 1f) {
        card.scaleX = lerp(startX, 1f, it).coerceAtLeast(0.02f)
        card.translationX = offX * (1f - it)
    }
    private val show = Spring(0f, 0.48f, if (fluid) 0.68f else 1f) {
        card.scaleY = lerp(startY, 1f, it).coerceAtLeast(0.02f)
        card.translationY = offY * (1f - it)
        card.alpha = (it * 8f).coerceIn(0f, 1f)
        // The tile itself becomes the sheet, so there is never one beside the other.
        if (bug and 1 == 0) tile?.alpha = 1f - card.alpha
        veil.alpha = it.coerceIn(0f, 1f)
        inner.alpha = (if (bug and 2 == 0) (it - 0.1f) * 2.4f else (it - 0.4f) * 2f).coerceIn(0f, 1f)
        name.alpha = ((it - 0.4f) * 2f).coerceIn(0f, 1f)
    }

    init {
        fill(veil)
        val top = (Ui.height - h) / 2 + 30
        addView(card, LayoutParams(w.ui, h.ui, Gravity.CENTER_HORIZONTAL).apply { topMargin = top.ui })
        addView(name, LayoutParams(1200.ui, -2, Gravity.CENTER_HORIZONTAL).apply { topMargin = (top - 92).ui })
        card.fill(inner)
        card.catchTaps()
        apps.forEachIndexed { i, a ->
            lateinit var t: AppTile
            t = AppTile(ctx, a, TILE.u, (TILE * 0.6f).u, {
                val at = t.frame()
                close()
                stage.open(a, at)
            }, { menu(t) })
            tiles += t
            inner.place(t, PAD + i % columns * PITCH_X, PAD + i / columns * PITCH_Y, TILE, TILE * 0.6f + 60)
        }
        across.snap(0f)
        show.snap(0f)
    }

    private fun menu(t: AppTile) {
        stage.show(ContextMenu(context, stage.scene, t.frame(), listOf(
            Triple(R.drawable.ic_arrow_square_out, context.getString(R.string.open)) {
                close()
                stage.open(t.app)
            },
            Triple(R.drawable.ic_folder_open, context.getString(R.string.from_folder)) {
                close()
                Os.apps.takeOut(t.app.id)
            },
        )))
    }

    override fun enter() {
        across.to(1f)
        show.to(1f)
        if (bug and 4 == 0) card.freeze()
        if (findFocus() == null) tiles.firstOrNull()?.requestFocus()
    }

    override fun leave(done: () -> Unit) {
        across.to(0f)
        show.to(0f, done)
    }

    companion object {
        const val MAX = 15
        private const val COLUMNS = 5
        private const val TILE = 264
        private const val PITCH_X = 310
        private const val PITCH_Y = 228
        private const val PAD = 56
    }
}
