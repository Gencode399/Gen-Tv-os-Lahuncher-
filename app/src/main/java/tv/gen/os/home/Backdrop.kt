package tv.gen.os.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import tv.gen.os.core.Native
import tv.gen.os.R
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.Ui
import tv.gen.os.core.white
import java.util.Calendar
import tv.gen.os.core.Spring
import tv.gen.os.core.black
import tv.gen.os.core.Ramp
import tv.gen.os.glass.Glass
import tv.gen.os.glass.GlassScene
import tv.gen.os.glass.Tier
import kotlin.math.roundToInt

/** A full-screen picture together with its blurred twin, prepared off the main thread. */
class Art(val key: String, val sharp: Bitmap, val soft: Bitmap, private val rough: Bitmap = sharp) {
    /** Small enough for the snapshots glass looks through. The large one lives in graphics memory only. */
    fun on(c: Canvas) = if (c.isHardwareAccelerated) sharp else rough

    companion object {
        /** Every picture with its name. */
        val NAMES = linkedMapOf(
            "alpine" to R.string.wall_alpine, "bosphorus" to R.string.wall_bosphorus, "cappadocia" to R.string.wall_cappadocia,
            "dunes" to R.string.wall_dunes, "forest" to R.string.wall_forest, "city" to R.string.wall_city,
            "aurora" to R.string.wall_aurora, "earth" to R.string.wall_earth, "reef" to R.string.wall_reef,
            "jelly" to R.string.wall_jelly, "liquid" to R.string.wall_liquid, "silk" to R.string.wall_silk,
        )
        val WALLPAPERS = NAMES.keys.toList()

        fun nameOf(ctx: Context, id: String) = ctx.getString(NAMES[id] ?: R.string.wall_alpine)

        /** Pictures that suit the light outside right now. */
        fun forHour(hour: Int) = when (hour) {
            in 5..10 -> listOf("alpine", "cappadocia", "forest", "bosphorus")
            in 11..16 -> listOf("reef", "alpine", "dunes", "liquid")
            in 17..20 -> listOf("dunes", "bosphorus", "city", "silk")
            else -> listOf("aurora", "earth", "city", "jelly")
        }

        /** The Home Screen picture: the chosen one, or the one whose turn it is. */
        fun current(): String {
            val now = Calendar.getInstance()
            val hour = now.get(Calendar.HOUR_OF_DAY)
            val day = now.get(Calendar.DAY_OF_YEAR)
            return when (Os.store[Prefs.wallShuffle]) {
                "hour" -> WALLPAPERS[(day * 24 + hour) % WALLPAPERS.size]
                "day" -> WALLPAPERS[day % WALLPAPERS.size]
                "light" -> forHour(hour).let { it[day % it.size] }
                else -> Os.store[Prefs.wallpaper].takeIf { it in WALLPAPERS } ?: WALLPAPERS[0]
            }
        }

        /** How wide backgrounds from the internet may be. Four times the pixels only where they are seen and paid for. */
        val wide get() = if (Ui.scale >= 1.9f && Glass.tier == Tier.ULTRA) 3840 else 1280

        /** Decodes the picture at the size of the screen: a 4K original would need 33 MB of memory. */
        fun wallpaper(ctx: Context, name: String): Art {
            val id = if (name in WALLPAPERS) name else WALLPAPERS[0]
            return of("w:$id", picture(ctx, id, (Ui.width * Ui.scale).toInt()), true)
        }

        fun picture(ctx: Context, id: String, width: Int): Bitmap {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.assets.open("wallpapers/$id.webp").use { BitmapFactory.decodeStream(it, null, o) }
            o.inSampleSize = 1
            while (o.outWidth / (o.inSampleSize * 2) >= width) o.inSampleSize *= 2
            o.inJustDecodeBounds = false
            return ctx.assets.open("wallpapers/$id.webp").use { BitmapFactory.decodeStream(it, null, o)!! }
        }

        /**
         * The picture with detail to spare, for the screen saver to fly into: 4K on Full HD screens, a
         * 5760 pixel wide part of the 8K original on 4K ones. All of it would be over Android's limit for one bitmap.
         */
        fun close(ctx: Context, name: String): Art {
            val wide = (Ui.width * Ui.scale).toInt()
            if (Glass.tier == Tier.LOW) return wallpaper(ctx, name)
            if (wide <= 1920) return of("c:$name", picture(ctx, name, 3840), true)
            @Suppress("DEPRECATION")
            val part = ctx.assets.open("wallpapers/8k/$name.webp").use { BitmapRegionDecoder.newInstance(it, false) } ?: return wallpaper(ctx, name)
            return try {
                of("c:$name", part.decodeRegion(Rect(960, 540, 6720, 3780), null), true)
            } finally {
                part.recycle()
            }
        }

        /** Generated backdrop in the colours of an app's banner. */
        fun mesh(key: String, palette: IntArray): Art {
            val b = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
            Native.mesh(b, if (palette.isEmpty()) intArrayOf(0xff30343c.toInt()) else palette, key.hashCode() or 1)
            return Art("m:$key", b, b)
        }

        /** [own]: nobody else uses [b], so its copy in main memory can go. It is by far the largest thing Gen keeps. */
        fun of(key: String, b: Bitmap, own: Boolean = false): Art {
            val rough = Bitmap.createScaledBitmap(b, 480, (480f * b.height / b.width).toInt().coerceAtLeast(1), true)
            // Keep the blurred twin's aspect ratio for Projectivy's portrait and fit-center modes.
            // The usual 16:9 pictures still produce the original 480x270 and 240x135 copies.
            val softScale = 240f / maxOf(rough.width, rough.height)
            val softWidth = (rough.width * softScale).toInt().coerceAtLeast(1)
            val softHeight = (rough.height * softScale).toInt().coerceAtLeast(1)
            val soft = Bitmap.createScaledBitmap(rough, softWidth, softHeight, true).let { if (it.isMutable) it else it.copy(Bitmap.Config.ARGB_8888, true) }
            Native.blur(soft, 9)
            val stored = if (own && rough !== b) b.copy(Bitmap.Config.HARDWARE, false)?.also { b.recycle() } else null
            return Art(key, stored ?: b, soft, rough)
        }
    }
}

/** Projectivy display modes map onto the existing backdrop without another renderer. */
enum class BackdropFit { CROP, STRETCH, FIT_CENTER, BLUR, FIT_CENTER_BLURRED_BG }

/** Cross-fades between [Art] and melts into its blurred version as the grid scrolls up. */
class Backdrop(ctx: Context) : View(ctx) {
    var scene: GlassScene? = null
    private var now: Art? = null
    private var before: Art? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dusk = Ramp(black(0.28f), 0, 0, black(0.42f), stops = floatArrayOf(0f, 0.2f, 0.5f, 1f))
    private val box = RectF()
    private val box2 = RectF()
    private var wanted = ""

    var fit = BackdropFit.CROP
        set(value) {
            if (field == value) return
            field = value
            changed()
        }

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

    /** Moves the picture inside what [zoom] leaves over: -1 to 1 from one edge to the other. */
    val pan = FloatArray(2)

    /** Zoom and position of the picture that is fading out: it keeps its own while the next one starts. */
    val past = floatArrayOf(1f, 0f, 0f)

    /** Runs when a new picture takes over from the last one. */
    var turned: () -> Unit = {}

    /** Fades towards white instead of black, for pages in the light appearance. */
    var bright = false

    /** Starts with the picture another backdrop shows, so a page can be replaced without a flash. */
    fun adopt(b: Backdrop) {
        wanted = b.wanted
        now = b.now
        fit = b.fit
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
                turned()
                fade.snap(if (before == null) 1f else 0f)
                fade.to(1f) { before = null }
                changed()
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        shade.shader = dusk.between(0f, 0f, 0f, h.toFloat())
    }

    private fun cropDestination(bitmap: Bitmap, zoom: Float, x: Float, y: Float, destination: RectF) {
        val k = maxOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height) * zoom
        val w = bitmap.width * k
        val h = bitmap.height * k
        val left = (width - w) / 2 * (1 + x)
        val top = (height - h) / 2 * (1 + y)
        destination.set(left, top, left + w, top + h)
    }

    private fun fitDestination(bitmap: Bitmap, zoom: Float, x: Float, y: Float, destination: RectF) {
        val k = minOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height) * zoom
        val w = bitmap.width * k
        val h = bitmap.height * k
        val left = (width - w) / 2 * (1 + x)
        val top = (height - h) / 2 * (1 + y)
        destination.set(left, top, left + w, top + h)
    }

    private fun drawBitmap(c: Canvas, bitmap: Bitmap, alpha: Float, destination: RectF) {
        paint.alpha = (255 * alpha).roundToInt()
        c.drawBitmap(bitmap, null, destination, paint)
    }

    private fun drawFit(c: Canvas, a: Art, alpha: Float, zoom: Float, x: Float, y: Float) {
        when (fit) {
            BackdropFit.STRETCH -> drawBitmap(c, a.on(c), alpha, box.apply { set(0f, 0f, width.toFloat(), height.toFloat()) })
            BackdropFit.FIT_CENTER -> {
                fitDestination(a.on(c), zoom, x, y, box)
                drawBitmap(c, a.on(c), alpha, box)
            }
            BackdropFit.BLUR -> {
                cropDestination(a.soft, zoom, x, y, box)
                drawBitmap(c, a.soft, alpha, box)
            }
            BackdropFit.FIT_CENTER_BLURRED_BG -> {
                cropDestination(a.soft, zoom, x, y, box)
                drawBitmap(c, a.soft, alpha, box)
                fitDestination(a.on(c), zoom, x, y, box2)
                drawBitmap(c, a.on(c), alpha, box2)
            }
            BackdropFit.CROP -> Unit
        }
    }

    private fun draw(c: Canvas, a: Art, alpha: Float, zoom: Float, x: Float, y: Float) {
        if (fit != BackdropFit.CROP) {
            drawFit(c, a, alpha, zoom, x, y)
            return
        }
        // Fills the screen without stretching the picture, whatever shape the screen has.
        cropDestination(a.sharp, zoom, x, y, box)
        if (melt < 1f) {
            paint.alpha = (255 * alpha).roundToInt()
            c.drawBitmap(a.on(c), null, box, paint)
        }
        if (melt > 0f) {
            paint.alpha = (255 * alpha * melt).roundToInt()
            c.drawBitmap(a.soft, null, box, paint)
        }
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(0xff08090b.toInt())
        val t = fade.value.coerceIn(0f, 1f)
        if (t < 1f) before?.let { draw(c, it, 1f, past[0], past[1], past[2]) }
        now?.let { draw(c, it, t, zoom, pan[0], pan[1]) }
        if (!bright) c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shade)
        val d = maxOf(dim, melt * 0.42f)
        if (d > 0f) c.drawColor(if (bright) (white(d) and 0xffffff.inv()) or 0xeef0f4 else black(d))
    }
}
