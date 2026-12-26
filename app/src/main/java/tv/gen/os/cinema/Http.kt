package tv.gen.os.cinema

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import tv.gen.os.core.Os
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class HttpError(val code: Int, val body: String) : IOException("HTTP $code $body")

/** Small HTTP client. Every call blocks, so use it through [Os.async]. */
object Http {
    private const val LIMIT = 24 * 1024 * 1024

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as? HttpURLConnection ?: throw IOException("unsupported address")
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        c.setRequestProperty("User-Agent", "GenTvOs")
        return c
    }

    private fun read(c: HttpURLConnection): ByteArray = try {
        if (c.responseCode !in 200..299) throw HttpError(c.responseCode, runCatching { c.errorStream?.use { String(it.readBytes()) } }.getOrNull().orEmpty().take(400))
        c.inputStream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16384)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > LIMIT) throw IOException("response too large")
            }
            out.toByteArray()
        }
    } finally {
        c.disconnect()
    }

    fun get(url: String): String = String(read(open(url)))

    fun getOrNull404(url: String): String? {
        val c = open(url)
        if (c.responseCode == 404) {
            c.disconnect()
            return null
        }
        return String(read(c))
    }

    fun post(url: String, json: String) = send("POST", url, emptyMap(), json)

    fun send(method: String, url: String, headers: Map<String, String>, json: String?, patience: Int = 0): String {
        val c = open(url)
        if (patience > 0) {
            c.connectTimeout = patience
            c.readTimeout = patience
        }
        c.requestMethod = method
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        if (json != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(json.toByteArray()) }
        }
        return String(read(c))
    }

    internal fun bytes(url: String, headers: Map<String, String> = emptyMap()) = read(open(url).also { c -> headers.forEach { (k, v) -> c.setRequestProperty(k, v) } })
}

/** Posters and backgrounds: memory cache, then disk, then network. */
object Images {
    private var requestSerial = 0L
    private val requests = HashMap<Any, Long>()
    private val memory = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 10).toInt().coerceAtMost(20 shl 20)) {
        override fun sizeOf(k: String, b: Bitmap) = b.byteCount
    }
    private val dir by lazy { File(Os.app.cacheDir, "images").apply { mkdirs() } }

    /** Gives pictures back: all of them, or what is over half. Whatever is on screen keeps its own. */
    fun trim(all: Boolean) = if (all) memory.evictAll() else memory.trimToSize(memory.maxSize() / 2)

    /** Bytes of pictures in memory. */
    fun held() = memory.size()

    fun cached(url: String, width: Int): Bitmap? = memory["$width|$url"]

    fun load(url: String, width: Int): Bitmap {
        cached(url, width)?.let { return it }
        val name = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(dir, name)
        val data = if (file.exists()) file.readBytes().also { file.setLastModified(System.currentTimeMillis()) }
        else (Accounts.picture(url) ?: Http.bytes(url)).also {
            // Write to a temporary name so a cut connection never leaves half a picture behind.
            val tmp = File.createTempFile("img", null, dir)
            tmp.writeBytes(it)
            tmp.renameTo(file)
            tidy()
        }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        o.inJustDecodeBounds = false
        o.inSampleSize = Integer.highestOneBit((o.outWidth / width).coerceAtLeast(1))
        // Down to exactly the size it is shown at; without this a poster could take four times the memory.
        val wide = o.outWidth / o.inSampleSize
        if (wide > width && width < 1000) {
            o.inScaled = true
            o.inDensity = wide
            o.inTargetDensity = width
        }
        val b = BitmapFactory.decodeByteArray(data, 0, data.size, o) ?: run {
            file.delete()
            throw IOException("not an image")
        }
        b.density = Bitmap.DENSITY_NONE
        // Full-screen pictures live as long as the page that shows them, not in here.
        if (width < 1000) memory.put("$width|$url", b)
        return b
    }

    fun into(url: String, width: Int, done: (Bitmap) -> Unit) = into(url, width, null, done)

    /** Load into an owner and invalidate the old request when its view is recycled or detached. */
    fun into(url: String, width: Int, owner: Any?, done: (Bitmap) -> Unit) {
        if (url.isEmpty()) return
        val serial = ++requestSerial
        if (owner != null) requests[owner] = serial
        fun valid() = owner == null || requests[owner] == serial
        fun finish(picture: Bitmap?) {
            if (!valid()) return
            if (owner != null) requests.remove(owner)
            picture?.let(done)
        }
        cached(url, width)?.let { finish(it); return }
        Os.async({ load(url, width) }) { result -> finish(result.getOrNull()) }
    }

    fun cancel(owner: Any) {
        requests.remove(owner)
    }

    @Synchronized
    private fun tidy() {
        val files = dir.listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total < 80L shl 20) return
        for (f in files.sortedBy { it.lastModified() }) {
            total -= f.length()
            f.delete()
            if (total < 60L shl 20) break
        }
    }
}
