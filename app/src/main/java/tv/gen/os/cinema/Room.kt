package tv.gen.os.cinema

import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import tv.gen.os.core.Os
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit

/**
 * The host side of the sealed room a plugin runs in (native/cpp/script.cpp). The script itself can
 * reach nothing; it asks here for web pages and for time. Addresses inside the home are refused, so a
 * plugin from the internet can never talk to the router, other devices or this TV's own services.
 */
class Room(private val name: String, private val seconds: Int) {
    private val inbox = LinkedBlockingQueue<ByteArray>()
    private val pending: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    private val lines = ConcurrentHashMap<Long, HttpURLConnection>()
    private var end = 0L

    @Volatile private var closed = false

    fun close() {
        closed = true
        inbox.offer(ByteArray(0))
        lines.values.forEach { runCatching { it.disconnect() } }
    }

    /** Blocking. Runs [code] and returns what its getStreams found. */
    fun run(code: String, args: JSONObject, memory: Int): JSONArray {
        end = System.nanoTime() + seconds * 1_000_000_000L
        try {
            val out = enter(asset("gen"), code.toByteArray(), args.toString().toByteArray(), memory) ?: error("no room")
            val error = out[1]
            if (error.isNotEmpty()) Log.i("Gen", "plugin $name: ${String(error).take(600)}")
            return if (out[0].isEmpty()) JSONArray() else JSONArray(String(out[0]))
        } finally {
            close()
        }
    }

    private external fun enter(prelude: ByteArray, code: ByteArray, args: ByteArray, memory: Int): Array<ByteArray>?

    // Called from C++ -------------------------------------------------------------------------------

    @Suppress("unused")
    private fun stopped() = closed || System.nanoTime() > end

    @Suppress("unused")
    private fun load(module: ByteArray): ByteArray? = when (val m = String(module)) {
        "cheerio", "crypto-js" -> asset(m)
        else -> null
    }

    /** The next answer, or null when the script waits for something that will never come. */
    @Suppress("unused")
    private fun next(): ByteArray? {
        while (!stopped()) {
            if (pending.isEmpty() && inbox.isEmpty()) return null
            inbox.poll(500, TimeUnit.MILLISECONDS)?.let { if (it.isNotEmpty()) return it }
        }
        return null
    }

    @Suppress("unused")
    private fun send(message: ByteArray) {
        val m = JSONObject(String(message))
        val id = m.optLong("id")
        when (m.optString("kind")) {
            "log" -> if (talk) Log.i("Gen", "$name: ${m.optString("text")}")
            "forget" -> {
                pending -= id
                lines.remove(id)?.let { c -> net.execute { runCatching { c.disconnect() } } }
            }
            "timer" -> {
                pending += id
                clock.schedule({ answer(id, JSONObject()) }, m.optLong("ms").coerceAtMost(60_000), TimeUnit.MILLISECONDS)
            }
            "fetch" -> {
                pending += id
                net.execute { answer(id, runCatching { fetch(id, m) }.getOrElse { JSONObject().put("error", it.message ?: it.javaClass.simpleName) }) }
            }
        }
    }

    private fun answer(id: Long, o: JSONObject) {
        // Into the inbox first: next() must never see neither a wait nor an answer.
        if (id in pending && !closed) inbox.offer(o.put("id", id).toString().toByteArray())
        pending -= id
    }

    // Network ----------------------------------------------------------------------------------------

    private fun fetch(id: Long, m: JSONObject): JSONObject {
        var url = URL(m.getString("url"))
        var method = m.optString("method", "GET")
        var body = if (m.has("b64")) Base64.decode(m.getString("b64"), Base64.DEFAULT) else if (m.has("body")) m.getString("body").toByteArray() else null
        val headers = m.optJSONArray("headers") ?: JSONArray()
        var moved = false
        for (hop in 0..10) {
            if (stopped()) error("stopped")
            guard(url)
            val c = url.openConnection() as HttpURLConnection
            lines[id] = c
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 15_000
                c.readTimeout = 25_000
                c.requestMethod = method
                c.setRequestProperty("User-Agent", AGENT)
                for (i in 0 until headers.length()) {
                    val h = headers.getJSONArray(i)
                    // Android unpacks gzip by itself unless somebody asks for a packing of their own.
                    if (!h.getString(0).equals("accept-encoding", true)) c.setRequestProperty(h.getString(0), h.getString(1))
                }
                if (body != null && method != "GET" && method != "HEAD") {
                    c.doOutput = true
                    c.setFixedLengthStreamingMode(body.size)
                    c.outputStream.use { it.write(body) }
                }
                val status = c.responseCode
                val to = c.getHeaderField("Location")
                if (status in intArrayOf(301, 302, 303, 307, 308) && to != null && m.optBoolean("follow", true)) {
                    url = URL(url, to)
                    moved = true
                    if (status == 303 || status < 303 && method == "POST") {
                        method = "GET"
                        body = null
                    }
                    continue
                }
                val out = JSONObject().put("status", status).put("statusText", c.responseMessage ?: "").put("url", url.toString()).put("moved", moved)
                val list = JSONArray()
                c.headerFields.forEach { (k, v) -> if (k != null) v.forEach { list.put(JSONArray().put(k).put(it)) } }
                out.put("headers", list)
                val bytes = (if (status >= 400) c.errorStream else c.inputStream)?.use { read(it) } ?: ByteArray(0)
                return text(bytes, c.contentType)?.let { out.put("text", it) } ?: out.put("b64", Base64.encodeToString(bytes, Base64.NO_WRAP))
            } finally {
                lines.remove(id)
                c.disconnect()
            }
        }
        error("too many redirects")
    }

    private fun read(input: java.io.InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val part = ByteArray(16384)
        while (out.size() < LARGEST) {
            val n = input.read(part)
            if (n < 0) break
            out.write(part, 0, n)
        }
        return out.toByteArray()
    }

    /** Null for anything that is not text, which then travels as base64. */
    private fun text(b: ByteArray, type: String?): String? {
        val named = type?.substringAfter("charset=", "")?.substringBefore(';')?.trim(' ', '"').orEmpty()
        val set = runCatching { charset(named) }.getOrDefault(Charsets.UTF_8)
        return runCatching { set.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString() }.getOrNull()
            ?: if (type != null && Regex("text|json|xml|javascript|html").containsMatchIn(type)) String(b, set) else null
    }

    private fun guard(url: URL) {
        if (url.protocol != "http" && url.protocol != "https") error("unsupported address")
        for (a in InetAddress.getAllByName(url.host.trim('[', ']'))) {
            val b = a.address
            val local = b.size == 16 && b[0].toInt() and 0xfe == 0xfc || b.size == 4 && b[0].toInt() == 100 && b[1].toInt() and 0xc0 == 64
            if (local || a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress || a.isAnyLocalAddress || a.isMulticastAddress) error("address inside the home")
        }
    }

    companion object {
        /** What plugins print, after `adb shell setprop log.tag.GenPlugin DEBUG`. */
        private val talk = Log.isLoggable("GenPlugin", Log.DEBUG)
        private const val LARGEST = 4 * 1024 * 1024
        private const val AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        init {
            System.loadLibrary("gen")
        }

        private fun quiet(name: String) = ThreadFactory { r ->
            Thread({
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                r.run()
            }, name).apply { isDaemon = true }
        }

        private val net = java.util.concurrent.ThreadPoolExecutor(12, 12, 20, TimeUnit.SECONDS, LinkedBlockingQueue(), quiet("plugin-net")).apply { allowCoreThreadTimeOut(true) }
        private val clock: ScheduledExecutorService by lazy { Executors.newSingleThreadScheduledExecutor(quiet("plugin-time")) }

        private fun asset(name: String) = Os.app.assets.open("js/$name.js").use { it.readBytes() }
    }
}
