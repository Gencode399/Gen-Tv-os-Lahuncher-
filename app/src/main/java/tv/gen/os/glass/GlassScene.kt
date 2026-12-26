package tv.gen.os.glass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RecordingCanvas
import android.graphics.RenderNode
import android.os.Build
import android.os.SystemClock
import android.widget.FrameLayout
import android.annotation.TargetApi
import tv.gen.os.core.Native

/**
 * A container whose content glass panels can look through.
 *
 * On the GPU path its children are recorded once into a RenderNode that both the window and the
 * panels replay. On the CPU path a small bitmap snapshot plays the same role.
 */
class GlassScene(ctx: Context) : FrameLayout(ctx) {
    /** Bumped whenever the content changes; live scenes count every animation frame as a change. */
    var version = 0
        private set
    var live = false

    /** When false the content is recorded for panels but not shown, e.g. a screenshot of another app. */
    var shown = true

    private val gpu: SceneNode? = if (Build.VERSION.SDK_INT >= 33) SceneNode() else null
    private var snapshot: Bitmap? = null
    private var snapshotVersion = -1
    private var snapshotAt = 0L
    private var cost = 8f

    init {
        clipChildren = false
        setWillNotDraw(true)
    }

    fun touch() {
        version++
    }

    /** Release the cached snapshot without recycling a bitmap another panel may still be drawing. */
    internal fun trim() {
        snapshot = null
        snapshotVersion = -1
        snapshotAt = 0L
        cost = 8f
    }

    override fun onDetachedFromWindow() {
        trim()
        // The display list can retain a whole page's recording after its views have gone away.
        if (Build.VERSION.SDK_INT >= 33) gpu?.node?.discardDisplayList()
        super.onDetachedFromWindow()
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (Build.VERSION.SDK_INT >= 33 && gpu != null && canvas.isHardwareAccelerated) {
            gpu.record(width, height) { super.dispatchDraw(it) }
            if (shown) gpu.replay(canvas)
        } else if (shown) super.dispatchDraw(canvas)
    }

    @TargetApi(33)
    internal fun node(): RenderNode? = gpu?.node?.takeIf { it.hasDisplayList() }

    /** Blurred copy at 1/[SHRINK] size for the light engines. How often it is renewed depends on what that costs this TV. */
    internal fun snapshot(): Bitmap? {
        if (width == 0 || height == 0) return null
        val w = (width / SHRINK).coerceAtLeast(1)
        val h = (height / SHRINK).coerceAtLeast(1)
        val reusable = snapshot?.takeIf { it.width == w && it.height == h }
        val now = SystemClock.uptimeMillis()
        if (reusable != null && (snapshotVersion == version || now - snapshotAt < pause)) return reusable
        val b = if (reusable != null) reusable.apply { eraseColor(0xff000000.toInt()) }
        else Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff000000.toInt()) }
        val begun = System.nanoTime()
        val c = Canvas(b)
        c.scale(1f / SHRINK, 1f / SHRINK)
        snapshotting = true
        try {
            super.dispatchDraw(c)
        } finally {
            snapshotting = false
        }
        Native.blur(b, if (Glass.tier == Tier.LOW) 4 else 2)
        Native.vivid(b, 1.45f, 0.02f)
        cost += ((System.nanoTime() - begun) / 1e6f - cost) * 0.3f
        snapshot = b
        snapshotVersion = version
        snapshotAt = now
        return b
    }

    /** Milliseconds between two snapshots: about a sixth of the processor, 30 to 8 times a second. */
    internal val pause get() = if (Glass.tier == Tier.LOW) 250L else (cost * 6).toLong().coerceIn(32, 120)

    internal val snapshotIsStale get() = snapshotVersion != version

    companion object {
        const val SHRINK = 4
        internal var snapshotting = false
    }
}

@TargetApi(29)
private class SceneNode {
    val node = RenderNode("gen-scene")

    inline fun record(w: Int, h: Int, draw: (RecordingCanvas) -> Unit) {
        node.setPosition(0, 0, w, h)
        val c = node.beginRecording(w, h)
        try {
            draw(c)
        } finally {
            node.endRecording()
        }
    }

    fun replay(c: Canvas) = c.drawRenderNode(node)
}
