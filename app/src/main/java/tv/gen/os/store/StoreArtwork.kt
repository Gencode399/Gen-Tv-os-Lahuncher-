package tv.gen.os.store

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.util.LruCache
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import tv.gen.os.core.Os
import tv.gen.os.core.Ui
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL

/** F-Droid-only artwork loader. It never uses account credentials or arbitrary image hosts. */
object StoreArtwork {
    private const val MAX_BYTES = 8L * 1024 * 1024
    private const val MAX_REDIRECTS = 3
    private var serial = 0L
    private val requests = HashMap<Any, Long>()
    private val memory = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 12).toInt().coerceIn(4 shl 20, 16 shl 20)
    ) {
        override fun sizeOf(key: String, bitmap: Bitmap) = bitmap.byteCount
    }

    fun trim() = memory.evictAll()

    fun into(url: String, width: Int, owner: Any, done: (Bitmap?) -> Unit) {
        val safe = GenStore.officialImage(url)
        if (safe.isEmpty() || width <= 0) {
            requests.remove(owner)
            done(null)
            return
        }
        val key = "$width|$safe"
        val request = ++serial
        requests[owner] = request
        memory[key]?.let { bitmap ->
            if (requests[owner] == request) {
                requests.remove(owner)
                done(bitmap)
            }
            return
        }
        Os.async({ load(safe, width) }) { result ->
            if (requests[owner] != request) return@async
            requests.remove(owner)
            val bitmap = result.getOrNull()
            if (bitmap != null) memory.put(key, bitmap)
            done(bitmap)
        }
    }

    fun cancel(owner: Any) {
        requests.remove(owner)
    }

    private fun load(url: String, width: Int): Bitmap {
        val data = read(url)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0 ||
            options.outWidth > 16_384 || options.outHeight > 16_384 ||
            options.outWidth.toLong() * options.outHeight.toLong() > 64_000_000L
        ) throw IOException("invalid or excessively large F-Droid artwork")
        var sample = 1
        while (maxOf(options.outWidth, options.outHeight) / (sample * 2) >= width) sample *= 2
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        return BitmapFactory.decodeByteArray(data, 0, data.size, options)
            ?: throw IOException("invalid F-Droid artwork")
    }

    private fun read(initial: String): ByteArray {
        var current = initial
        var redirects = 0
        while (true) {
            // Revalidate every redirect, not just the URL supplied by the catalogue.
            if (GenStore.officialImage(current) != current) throw IOException("unsafe F-Droid artwork redirect")
            val uri = URI(current)
            if (!StoreNet.hasPublicFdroidAddress(uri)) throw IOException("unsafe F-Droid artwork address")
            val connection = URL(current).openConnection() as? HttpURLConnection
                ?: throw IOException("unsupported F-Droid artwork connection")
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 10_000
                connection.readTimeout = 20_000
                connection.setRequestProperty("User-Agent", "GenTvOs")
                connection.setRequestProperty("Accept", "image/png,image/jpeg")
                val code = connection.responseCode
                if (code in 300..399) {
                    if (redirects >= MAX_REDIRECTS) throw IOException("too many F-Droid artwork redirects")
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("F-Droid artwork redirect is missing")
                    current = uri.resolve(location).normalize().toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) throw IOException("F-Droid artwork returned HTTP $code")
                if (connection.contentLengthLong > MAX_BYTES) throw IOException("F-Droid artwork is too large")
                val output = ByteArrayOutputStream()
                connection.inputStream.buffered().use { input ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        if (output.size() > MAX_BYTES) throw IOException("F-Droid artwork is too large")
                    }
                }
                return output.toByteArray()
            } finally {
                connection.disconnect()
            }
        }
    }
}

/** Image view with a quiet initial fallback and request cancellation when recycled. */
@SuppressLint("ViewConstructor")
class StoreArtworkView(ctx: Context) : ImageView(ctx) {
    private var url = ""
    private var requestedWidth = 1
    private var loading = false
    private val initialPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xffd7dce5.toInt()
        textAlign = Paint.Align.CENTER
        typeface = Ui.face(ctx, 650)
    }
    private val shape = GradientDrawable().apply {
        setColor(0xff22262d.toInt())
        cornerRadius = 20f
    }

    var fallback: String = ""
        set(value) {
            field = value.take(1).uppercase()
            invalidate()
        }

    init {
        background = shape
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
        scaleType = ScaleType.CENTER_CROP
    }

    fun radius(value: Float) {
        shape.cornerRadius = value
        invalidateOutline()
    }

    fun show(value: String, width: Int) {
        if (value == url && (drawable != null || loading)) return
        StoreArtwork.cancel(this)
        url = value
        requestedWidth = width.coerceAtLeast(1)
        loading = false
        setImageDrawable(null)
        if (url.isEmpty()) {
            invalidate()
            return
        }
        loading = true
        StoreArtwork.into(url, requestedWidth, this) { bitmap ->
            if (url == value) {
                loading = false
                if (bitmap != null) setImageBitmap(bitmap)
                invalidate()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (url.isNotEmpty() && drawable == null) show(url, requestedWidth)
    }

    override fun onDetachedFromWindow() {
        StoreArtwork.cancel(this)
        loading = false
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (drawable != null || fallback.isEmpty()) return
        initialPaint.textSize = minOf(width, height) * 0.42f
        canvas.drawText(fallback, width / 2f, height / 2f - (initialPaint.ascent() + initialPaint.descent()) / 2f, initialPaint)
    }
}
