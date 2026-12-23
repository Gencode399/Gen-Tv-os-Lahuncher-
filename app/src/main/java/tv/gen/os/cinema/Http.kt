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
        if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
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

    fun post(url: String, json: String): String {
        val c = open(url)
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(json.toByteArray()) }
        return String(read(c))
    }

    internal fun bytes(url: String) = read(open(url))
}

/** Posters and backgrounds: memory cache, then disk, then network. */
object Images {
    private val memory = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 6).toInt().coerceAtMost(48 shl 20)) {
        override fun sizeOf(k: String, b: Bitmap) = b.byteCount
    }
    private val dir by lazy { File(Os.app.cacheDir, "images").apply { mkdirs() } }

    fun cached(url: String, width: Int): Bitmap? = memory["$width|$url"]

    fun load(url: String, width: Int): Bitmap {
        cached(url, width)?.let { return it }
        val name = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(dir, name)
        val data = if (file.exists()) file.readBytes().also { file.setLastModified(System.currentTimeMillis()) }
        else Http.bytes(url).also {
            // Write to a temporary name so a cut connection never leaves half a picture behind.
            val tmp = File.createTempFile("img", null, dir)
            tmp.writeBytes(it)
            tmp.renameTo(file)
            trim()
        }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        o.inJustDecodeBounds = false
        o.inSampleSize = Integer.highestOneBit((o.outWidth / width).coerceAtLeast(1))
        val b = BitmapFactory.decodeByteArray(data, 0, data.size, o) ?: run {
            file.delete()
            throw IOException("not an image")
        }
        memory.put("$width|$url", b)
        return b
    }

    fun into(url: String, width: Int, done: (Bitmap) -> Unit) {
        if (url.isEmpty()) return
        cached(url, width)?.let { return done(it) }
        Os.async({ load(url, width) }) { it.onSuccess(done) }
    }

    @Synchronized
    private fun trim() {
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
