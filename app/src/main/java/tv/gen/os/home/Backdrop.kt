package tv.gen.os.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import tv.gen.os.core.Native
import tv.gen.os.core.Os
import tv.gen.os.core.Spring
import tv.gen.os.core.black
import tv.gen.os.glass.GlassScene
import kotlin.math.roundToInt

/** A full-screen picture together with its blurred twin, prepared off the main thread. */
class Art(val key: String, val sharp: Bitmap, val soft: Bitmap) {
    companion object {
        val WALLPAPERS = listOf("alpine", "bosphorus", "dunes", "reef")

        fun wallpaper(ctx: Context, name: String): Art {
            val id = if (name in WALLPAPERS) name else WALLPAPERS[0]
            val b = ctx.assets.open("wallpapers/$id.jpg").use { BitmapFactory.decodeStream(it) }
            return of("w:$id", b)
        }

        /** Generated backdrop in the colours of an app's banner. */
        fun mesh(key: String, palette: IntArray): Art {
            val b = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
            Native.mesh(b, if (palette.isEmpty()) intArrayOf(0xff30343c.toInt()) else palette, key.hashCode() or 1)
            return Art("m:$key", b, b)
        }

        fun of(key: String, b: Bitmap): Art {
            val soft = Bitmap.createScaledBitmap(b, 240, 135, true).let { if (it.isMutable) it else it.copy(Bitmap.Config.ARGB_8888, true) }
            Native.blur(soft, 9)
            return Art(key, b, soft)
        }
    }
}

/** Cross-fades between [Art] and melts into its blurred version as the grid scrolls up. */
class Backdrop(ctx: Context) : View(ctx) {
    var scene: GlassScene? = null
    private var now: Art? = null
    private var before: Art? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint()
    private val box = RectF()
    private var wanted = ""

    /** 0 = sharp, 1 = blurred and dimmed. */
    var melt = 0f
        set(v) {
            val c = v.coerceIn(0f, 1f)
            if (c == field) return
            field = c
            changed()
        }
    var dim = 0f
        set(v) {
            field = v
            changed()
        }
    var zoom = 1f
        set(v) {
            field = v
            changed()
        }
    private val fade = Spring(1f, 0.7f, 1f) { changed() }

    private fun changed() {
        scene?.touch()
        invalidate()
    }

    fun show(key: String, make: () -> Art) {
        if (wanted == key) return
        wanted = key
        Os.async(make) { r ->
            val art = r.getOrNull()
            if (art != null && wanted == key) {
                before = now
                now = art
                fade.snap(if (before == null) 1f else 0f)
                fade.to(1f) { before = null }
                changed()
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        shade.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(black(0.28f), 0, 0, black(0.42f)), floatArrayOf(0f, 0.2f, 0.5f, 1f), Shader.TileMode.CLAMP)
    }

    private fun draw(c: Canvas, a: Art, alpha: Float) {
        // Fills the screen without stretching the picture, whatever shape the screen has.
        val k = maxOf(width.toFloat() / a.sharp.width, height.toFloat() / a.sharp.height) * zoom
        val w = a.sharp.width * k
        val h = a.sharp.height * k
        box.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
        if (melt < 1f) {
            paint.alpha = (255 * alpha).roundToInt()
            c.drawBitmap(a.sharp, null, box, paint)
        }
        if (melt > 0f) {
            paint.alpha = (255 * alpha * melt).roundToInt()
            c.drawBitmap(a.soft, null, box, paint)
        }
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(0xff08090b.toInt())
        val t = fade.value.coerceIn(0f, 1f)
        if (t < 1f) before?.let { draw(c, it, 1f) }
        now?.let { draw(c, it, t) }
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shade)
        val d = maxOf(dim, melt * 0.42f)
        if (d > 0f) c.drawColor(black(d))
    }
}
