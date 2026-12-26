package tv.gen.os.system

import android.content.Context
import android.graphics.Bitmap
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import tv.gen.os.R
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import tv.gen.os.ui.PillRow

/** A small Glass prompt hosted by GenAccessibilityService above whichever app is in front. */
class CompanionPrompt(
    ctx: Context, behind: Bitmap?, private val accept: Runnable, private val deny: Runnable,
) : FrameLayout(ctx) {
    private val scene = GlassScene(ctx).apply { shown = false }
    private lateinit var acceptRow: PillRow

    init {
        if (behind != null) scene.fill(ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            setImageBitmap(behind)
        })
        fill(scene)
        fill(View(ctx).apply { setBackgroundColor(0x99000000.toInt()) })
        val card = GlassPanel(ctx, scene, 52).apply {
            tint = 0x60101820.toInt()
            blur = 20f
            depth = 34f
            refraction = 52f
        }
        place(card, 460, 250, 1000, 580)
        card.place(ctx.label(ctx.getString(R.string.companion_title), 54, 700), 60, 48, 880, 82)
        card.place(ctx.label(ctx.getString(R.string.companion_note), 28, 450, white(0.82f)).apply {
            setLineSpacing(8.u, 1f)
        }, 60, 154, 880, 170)
        acceptRow = PillRow(ctx, ctx.getString(R.string.companion_accept), centered = true) { accept.run() }
        card.place(acceptRow, 60, 390, 400, 82)
        card.place(PillRow(ctx, ctx.getString(R.string.companion_deny), centered = true) { deny.run() }, 540, 390, 400, 82)
        isFocusableInTouchMode = true
    }

    fun open() {
        alpha = 0f
        animate().alpha(1f).setDuration(220).start()
        acceptRow.requestFocus()
    }

    fun close(done: Runnable) {
        animate().alpha(0f).setDuration(160).withEndAction(done).start()
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) {
            deny.run()
            return true
        }
        return super.dispatchKeyEvent(e)
    }
}
