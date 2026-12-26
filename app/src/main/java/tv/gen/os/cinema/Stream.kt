package tv.gen.os.cinema

import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Finds out what stands behind an address before the player gets it. Video hosts name their lists
 * `master.txt`, hide them behind addresses without any ending, turn away players that do not look
 * like a browser and hand out a cookie they want to see again. The player only knows endings, so
 * without this look it would take such a list for a broken film.
 */
object Stream {
    enum class Kind { HLS, DASH, FILE, UNKNOWN }

    /** [agent] and [cookie] are what the host accepted. */
    class Found(val kind: Kind, val agent: String, val cookie: String = "", val host: String = "")

    /** The host answered, but not with a film. */
    class Refused(val why: String) : IOException(why)

    const val BROWSER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val PLAYER = "VLC/3.0.21 LibVLC/3.0.21"
    private const val HEAD = 2048

    /** Never told to a host the first one sends us on to. */
    private val SECRET = setOf("cookie", "authorization")

    /** The connection looks after these itself; a wrong one here spoils every answer. */
    private val OURS = setOf("range", "host", "connection", "content-length", "transfer-encoding", "accept-encoding", "if-range")

    fun headers(o: JSONObject?): Map<String, String> = o?.keys()?.asSequence()?.associate { it.trim() to o.optString(it).trim() }.orEmpty().filter { (k, v) ->
        k.isNotEmpty() && k.lowercase() !in OURS && k.all { it in '!'..'~' && it != ':' } && v.isNotEmpty() && v != "null" && v.all { it in ' '..'~' || it == '\t' }
    }

    /** True only for the same HTTP origin, including its effective default port. */
    fun sameOrigin(home: Uri, other: Uri): Boolean {
        if ((home.scheme != "http" && home.scheme != "https") || !home.scheme.equals(other.scheme, ignoreCase = true)) return false
        if (!home.host.equals(other.host, ignoreCase = true)) return false
        fun port(uri: Uri) = uri.port.takeIf { it >= 0 } ?: if (uri.scheme == "https") 443 else 80
        return port(home) == port(other)
    }

    /** `Referer=…&User-Agent=…` behind an address. */
    fun hung(s: String): Map<String, String> = if (s.isBlank()) emptyMap() else headers(JSONObject().apply {
        s.split('&').forEach { p -> if ('=' in p) put(p.substringBefore('='), runCatching { java.net.URLDecoder.decode(p.substringAfter('='), "UTF-8") }.getOrDefault("")) }
    })

    /** An address as scripts write it, made fit for a connection. */
    fun clean(s: String): String {
        val u = if (s.startsWith("//")) "https:$s" else s
        // Only what may never stand in an address; everything else is the host's business.
        return buildString {
            for (b in u.trim().toByteArray()) {
                val c = b.toInt() and 0xff
                if (c <= 32 || c >= 127 || c.toChar() in "\"<>\\^`{}") append("%%%02X".format(c)) else append(c.toChar())
            }
        }
    }

    /** From what the add-on said or the address shows, for when nobody could look. */
    fun guess(url: String, kind: String): Kind {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            "hls" in kind || "m3u8" in kind || "mpegurl" in kind || path.endsWith(".m3u8") || path.endsWith("/master.txt") || "/hls/" in path && '.' !in path.substringAfterLast('/') -> Kind.HLS
            "dash" in kind || "mpd" in kind || path.endsWith(".mpd") -> Kind.DASH
            Regex("mp4|mkv|webm|avi|mov|m4v").containsMatchIn(kind) || Regex("\\.(mp4|mkv|webm|avi|mov|m4v|ts|flv|mp3|m4a)$").containsMatchIn(path) -> Kind.FILE
            else -> Kind.UNKNOWN
        }
    }

    /** What the first bytes and the host's own word say. Null when it is a web page or a message instead of a film. */
    fun recognize(head: ByteArray, type: String): Kind? {
        val text = String(head, Charsets.ISO_8859_1).removePrefix("\u00ef\u00bb\u00bf").trimStart()
        val low = text.take(600).lowercase()
        return when {
            text.startsWith("#EXT") -> Kind.HLS
            "<mpd" in low -> Kind.DASH
            low.startsWith("<!doctype html") || low.startsWith("<html") || low.startsWith("<head") -> null
            low.startsWith("{") && "json" in type || low.startsWith("{\"error") -> null
            "mpegurl" in type -> Kind.HLS
            "dash+xml" in type -> Kind.DASH
            else -> Kind.FILE
        }
    }

    /** Blocking. Throws [Refused] when there is certainly no film, another exception when nobody answered. */
    fun look(url: String, headers: Map<String, String>): Found {
        val asked = headers.entries.firstOrNull { it.key.equals("user-agent", true) }?.value
        val plain = headers.filterKeys { !it.equals("user-agent", true) }
        var last: Exception = IOException("no answer")
        // The add-on's own name first. A host that turns away browsers often lets a plain player in, and the other way round.
        for (agent in listOfNotNull(asked, BROWSER, PLAYER).distinct()) {
            try {
                return ask(url, plain, agent)
            } catch (e: Refused) {
                last = e
                if (e.why !in listOf("HTTP 401", "HTTP 403", "HTTP 406", "HTTP 428", "HTTP 429", "HTTP 503", PAGE)) throw e
            }
        }
        throw last
    }

    private fun ask(url: String, headers: Map<String, String>, agent: String): Found {
        var u = URL(url)
        val from = u.host
        val cookies = LinkedHashMap<String, String>()
        var part = true
        var hops = 0
        while (hops++ < 12) {
            val c = u.openConnection() as? HttpURLConnection ?: throw Refused("address")
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 8_000
                c.readTimeout = 9_000
                headers.forEach { (k, v) -> if (u.host == from || k.lowercase() !in SECRET) c.setRequestProperty(k, v) }
                c.setRequestProperty("User-Agent", agent)
                c.setRequestProperty("Accept-Encoding", "identity")
                if (part) c.setRequestProperty("Range", "bytes=0-")
                u.userInfo?.let { c.setRequestProperty("Authorization", "Basic " + Base64.encodeToString(java.net.URLDecoder.decode(it, "UTF-8").toByteArray(), Base64.NO_WRAP)) }
                val sent = headers.entries.firstOrNull { it.key.equals("cookie", true) }?.value
                if (cookies.isNotEmpty() && u.host == from) c.setRequestProperty("Cookie", (listOfNotNull(sent) + cookies.map { "${it.key}=${it.value}" }).joinToString("; "))
                val code = c.responseCode
                if (u.host == from) c.headerFields.forEach { (k, v) ->
                    if (k.equals("set-cookie", true)) v.forEach { s -> s.substringBefore(';').let { cookies[it.substringBefore('=').trim()] = it.substringAfter('=', "").trim() } }
                }
                val to = c.getHeaderField("Location")
                if (code in 300..399 && to != null) {
                    u = URL(u, to)
                    if (u.protocol != "http" && u.protocol != "https") throw Refused("address")
                    continue
                }
                // Some hosts answer the wish for a part of a list with an error.
                if (code !in 200..299 && part && code in listOf(400, 405, 416, 501)) {
                    part = false
                    continue
                }
                if (code !in 200..299) throw Refused("HTTP $code")
                val head = ByteArray(HEAD)
                var n = 0
                c.inputStream.let { i ->
                    while (n < HEAD) {
                        val r = i.read(head, n, HEAD - n)
                        if (r < 0) break
                        n += r
                    }
                }
                if (n == 0) throw Refused("empty")
                val kind = recognize(head.copyOf(n), c.contentType.orEmpty().lowercase()) ?: throw Refused(PAGE)
                return Found(kind, agent, cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }, from)
            } finally {
                // Ends the transfer; the player opens its own.
                c.disconnect()
            }
        }
        throw Refused("too many redirects")
    }

    private const val PAGE = "web page"
}
