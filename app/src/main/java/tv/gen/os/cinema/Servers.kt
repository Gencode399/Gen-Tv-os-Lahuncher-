package tv.gen.os.cinema

import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import tv.gen.os.BuildConfig
import tv.gen.os.R
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.system.Secrets
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.time.Instant
import java.util.UUID

/**
 * The user's own media server. It is asked for a film like any add-on: titles are matched by their
 * number at IMDb or TMDB, so one page shows what the server, the add-ons and the plugins have.
 * All calls block unless they say otherwise.
 */
abstract class MediaServer(override val id: String, override val name: String) : Account {
    /** A film or series on the server; [ref] is its number there. */
    protected class Item(val ref: String, val series: Boolean, val imdb: String, val tmdb: String, val title: String, val year: Int)

    private val key get() = "${Os.store.profileId}/cinema.$id"
    override val linked get() = Os.store.raw(key).isNotEmpty()
    override val who get() = runCatching { login().text("person").ifEmpty { login().text("server") } }.getOrDefault("")

    private var opened: Pair<String, JSONObject>? = null

    /** Address and key, unsealed. */
    protected fun login(): JSONObject {
        val raw = Os.store.raw(key)
        opened?.let { if (it.first == raw) return it.second }
        val o = JSONObject(Secrets.open(raw) ?: throw SignedOut(name))
        opened = raw to o
        return o
    }

    protected fun keep(o: JSONObject) {
        Os.store.raw(key, Secrets.seal(o.toString()), Unit)
        forget()
    }

    override fun unlink() {
        val o = runCatching { login() }.getOrNull()
        Os.store.raw(key, "", Unit)
        forget()
        if (o != null) Os.async({ goodbye(o) }) {}
    }

    /** Ends the session on the server as well, where that is possible. */
    protected open fun goodbye(o: JSONObject) {}

    // What is there --------------------------------------------------------------------------------

    protected class Index(val of: String, val at: Long, items: List<Item>) {
        private val ids = HashMap<String, Item>()
        val refs = items.associateBy { it.ref }

        init {
            for (i in items) {
                val kind = if (i.series) "s" else "m"
                if (i.imdb.isNotEmpty()) ids["$kind|${i.imdb}"] = i
                if (i.tmdb.isNotEmpty()) ids["$kind|tmdb:${i.tmdb}"] = i
                // Without a number the name and the year have to do.
                if (i.imdb.isEmpty() && i.tmdb.isEmpty()) ids["$kind|${plain(i.title)}|${i.year}"] = i
            }
        }

        fun find(t: Title): Item? {
            val kind = if (t.type == "movie") "m" else "s"
            val year = YEAR.find(t.facts)?.value ?: "0"
            return ids["$kind|${t.id}"] ?: t.tmdb.takeIf { it.isNotEmpty() }?.let { ids["$kind|tmdb:$it"] } ?: ids["$kind|${plain(t.name)}|$year"]
        }

        fun named(q: String) = plain(q).let { p -> refs.values.filter { p in plain(it.title) } }

        private companion object {
            val YEAR = Regex("\\b(19|20)\\d\\d\\b")
            fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        }
    }

    private var known: Index? = null

    /** A list of everything on the server, kept for twenty minutes. */
    @Synchronized
    internal fun index(): Any = map()

    @Synchronized
    protected fun map(): Index {
        val raw = Os.store.raw(key)
        known?.let { if (it.of == raw && System.currentTimeMillis() - it.at < 1_200_000) return it }
        return Index(raw, System.currentTimeMillis(), items()).also { known = it }
    }

    fun forget() {
        known = null
        opened = null
    }

    protected abstract fun items(): List<Item>

    private fun ref(t: Title) = if (t.id.startsWith("$id:")) t.id.substringAfter(':') else map().find(t)?.ref

    /** The film, or one episode of the series. */
    private fun video(t: Title, season: Int, number: Int): String? {
        val r = ref(t) ?: return null
        return if (season < 0) r else episodes(r).firstOrNull { it.season == season && it.number == number }?.id?.substringAfter(':')
    }

    fun sources(w: Watch): List<Source> = video(w.title, w.episode?.season ?: -1, w.episode?.number ?: -1)?.let { streams(it) }.orEmpty()

    protected abstract fun episodes(series: String): List<Episode>
    protected abstract fun streams(ref: String): List<Source>
    abstract fun catalog(series: Boolean): List<Title>
    abstract fun details(t: Title): Title

    /** What was started and not finished there, in the shape [History] keeps. */
    abstract fun resume(): List<JSONObject>
    protected abstract fun tell(ref: String, ms: Long, duration: Long, done: Boolean)
    abstract fun picture(path: String): ByteArray

    fun report(e: History.Entry) {
        video(e.title, e.season, e.number)?.let { tell(it, e.ms, e.duration, e.done) }
    }

    /** Titles whose name contains [q]. */
    fun search(q: String): List<Title> = map().named(q).take(6).map { i ->
        Title(JSONObject().put("id", i.imdb.ifEmpty { "$id:${i.ref}" }).put("type", if (i.series) "series" else "movie").put("name", i.title).put("poster", poster(i.ref)).apply {
            if (i.year > 0) put("releaseInfo", i.year.toString())
        })
    }

    protected abstract fun poster(ref: String): String

    /** The shelves of the server in the cinema. */
    val shelf = Addon("$SHELF$id", JSONObject().put("id", "gen.$id").put("name", name))
    fun shelves() = listOf("movie", "series").map { CatalogRef(shelf, it, it, name, searchable = false, browsable = true) }

    protected fun entry(series: Item?, own: String, imdb: String, title: JSONObject, season: Int, number: Int, at: Long, ms: Long, duration: Long): JSONObject {
        val content = if (season < 0) imdb.ifEmpty { "$id:$own" } else series?.imdb?.ifEmpty { null } ?: "$id:${series?.ref.orEmpty()}"
        val video = if (season < 0) content else if (content.startsWith("tt")) "$content:$season:$number" else "$id:$own"
        return JSONObject().put("content", content).put("type", if (season < 0) "movie" else "series").put("video", video).put("at", at).put("ms", ms).put("duration", duration)
            .put("title", title.put("id", content).put("type", if (season < 0) "movie" else "series")).apply { if (season >= 0) put("season", season).put("number", number) }
    }

    protected fun size(bytes: Long) = if (bytes > 0) "%.1f GB".format(bytes / 1e9) else ""

    /** A direct link of the server. Its key travels in the headers and only ever to the server itself. */
    protected fun source(url: String, about: List<String>, headers: Map<String, String>, subtitles: List<Pair<String, String>> = emptyList()) = Source(
        JSONObject().put("url", url).put("name", about.filter { it.isNotBlank() }.joinToString("  ")).put("own", true)
            .put("behaviorHints", JSONObject().put("proxyHeaders", JSONObject().put("request", JSONObject(headers))))
            .put("subtitles", JSONArray().apply { subtitles.forEach { (u, l) -> put(JSONObject().put("url", u).put("lang", l)) } }), name,
    )

    companion object {
        const val SHELF = "gen:server/"

        /** Servers recognise this TV by it; it says nothing about the user. */
        val device: String
            get() = Os.store.raw("device.id").ifEmpty { UUID.randomUUID().toString().also { Os.store.raw("device.id", it, Unit) } }

        fun quality(height: Int, width: Int = 0) = when {
            height > 1500 || width > 3000 -> "4K"
            height > 900 || width > 1800 -> "1080p"
            height > 650 || width > 1200 -> "720p"
            height > 0 -> "${height}p"
            else -> ""
        }
    }
}

/** Jellyfin and Emby. They share their ancestry and most of their protocol, but not how they are signed in to. */
class HomeServer(id: String, name: String, private val jellyfin: Boolean) : MediaServer(id, name) {
    class Found(val url: String, val name: String, val id: String)
    class Code(val server: Found, val shown: String, val secret: String)

    private fun mark(token: String): Map<String, String> {
        fun safe(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        val who = "MediaBrowser Client=\"Gen%20TV%20OS\", Device=\"${safe(Os.store[Prefs.deviceName])}\", DeviceId=\"$device-${safe(Os.store.profileId)}\", Version=\"${BuildConfig.VERSION_NAME}\"" +
            if (token.isEmpty()) "" else ", Token=\"$token\""
        // Jellyfin 12 listens to the first one only, Emby knows the other two.
        return if (jellyfin) mapOf("Authorization" to who, "Accept" to "application/json")
        else mapOf("X-Emby-Authorization" to who, "Accept" to "application/json") + if (token.isEmpty()) emptyMap() else mapOf("X-Emby-Token" to token)
    }

    // Sign-in --------------------------------------------------------------------------------------

    /** Servers in the home network answer this call by themselves. */
    fun discover(): List<Found> {
        val out = LinkedHashMap<String, Found>()
        runCatching {
            DatagramSocket().use { s ->
                s.broadcast = true
                s.soTimeout = 700
                val ask = (if (jellyfin) "Who is JellyfinServer?" else "who is EmbyServer?").toByteArray()
                repeat(2) { s.send(DatagramPacket(ask, ask.size, InetAddress.getByName("255.255.255.255"), 7359)) }
                val until = System.currentTimeMillis() + 2200
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < until) {
                    val p = DatagramPacket(buf, buf.size)
                    try {
                        s.receive(p)
                    } catch (e: SocketTimeoutException) {
                        continue
                    }
                    runCatching {
                        val o = JSONObject(String(p.data, 0, p.length))
                        val url = o.getString("Address").trimEnd('/')
                        if (url.startsWith("http")) out[o.text("Id")] = Found(url, o.text("Name"), o.text("Id"))
                    }
                }
            }
        }
        return out.values.toList()
    }

    /** Finds out how [typed] is reached: with or without encryption, on the usual port or not. */
    fun reach(typed: String): Found {
        val t = typed.trim().trimEnd('/').removeSuffix("/web").removeSuffix("/web/index.html")
        val host = t.substringBefore('/')
        val tries = when {
            "://" in t -> listOf(t)
            ':' in host -> listOf("http://$t", "https://$t")
            else -> listOf("http://$host:8096" + t.removePrefix(host), "https://$t", "http://$t")
        }
        var last: Exception = IOException("no address")
        for (u in tries) try {
            val o = JSONObject(Http.get("$u/System/Info/Public"))
            if (o.text("ProductName").contains("Jellyfin", true) != jellyfin) throw IOException("another server")
            return Found(u, o.text("ServerName").ifEmpty { host }, o.text("Id"))
        } catch (e: Exception) {
            last = e
        }
        throw last
    }

    /** Null when the server does not offer signing in by code. */
    fun code(s: Found): Code? {
        if (!jellyfin) return null
        return try {
            if (Http.get("${s.url}/QuickConnect/Enabled").trim() != "true") return null
            val o = JSONObject(try {
                Http.send("POST", "${s.url}/QuickConnect/Initiate", mark(""), "{}")
            } catch (e: HttpError) {
                // Before 10.9 it was a question, not an order.
                if (e.code !in listOf(404, 405)) throw e
                Http.send("GET", "${s.url}/QuickConnect/Initiate", mark(""), null)
            })
            Code(s, o.getString("Code"), o.getString("Secret"))
        } catch (e: HttpError) {
            null
        }
    }

    /** True once the code was approved and this TV is signed in. */
    fun approved(c: Code): Boolean {
        val o = JSONObject(Http.send("GET", "${c.server.url}/QuickConnect/Connect?secret=${Uri.encode(c.secret)}", mark(""), null))
        if (!o.optBoolean("Authenticated")) return false
        enter(c.server, Http.send("POST", "${c.server.url}/Users/AuthenticateWithQuickConnect", mark(""), JSONObject().put("Secret", c.secret).toString()))
        return true
    }

    fun signIn(s: Found, user: String, password: String) =
        enter(s, Http.send("POST", "${s.url}/Users/AuthenticateByName", mark(""), JSONObject().put("Username", user).put("Pw", password).toString()))

    private fun enter(s: Found, answer: String) {
        val o = JSONObject(answer)
        val u = o.getJSONObject("User")
        keep(JSONObject().put("url", s.url).put("server", s.name).put("token", o.getString("AccessToken")).put("user", u.getString("Id")).put("person", u.text("Name")))
    }

    override fun goodbye(o: JSONObject) {
        Http.send("POST", o.getString("url") + "/Sessions/Logout", mark(o.getString("token")), "")
    }

    // Library --------------------------------------------------------------------------------------

    private fun call(method: String, path: String, body: JSONObject? = null): String {
        val l = login()
        return try {
            Http.send(method, l.getString("url") + path, mark(l.getString("token")), body?.toString())
        } catch (e: HttpError) {
            if (e.code == 401) throw SignedOut(name)
            throw e
        }
    }

    /** Both know this list, each at its own address. */
    private fun ask(query: String): JSONObject {
        val user = login().getString("user")
        return JSONObject(call("GET", if (jellyfin) "/Items?userId=$user&Recursive=true&$query" else "/Users/$user/Items?Recursive=true&$query"))
    }

    private fun one(ref: String): JSONObject {
        val user = login().getString("user")
        return JSONObject(call("GET", if (jellyfin) "/Items/$ref?userId=$user" else "/Users/$user/Items/$ref"))
    }

    private fun JSONObject.provider(name: String) = optJSONObject("ProviderIds")?.let { p -> p.keys().asSequence().firstOrNull { it.equals(name, true) }?.let { p.text(it) } }.orEmpty()

    override fun items(): List<Item> {
        val out = ArrayList<Item>()
        while (out.size < 40_000) {
            val o = ask("IncludeItemTypes=Movie,Series&Fields=ProviderIds,ProductionYear&EnableImages=false&EnableUserData=false&StartIndex=${out.size}&Limit=2000")
            val page = o.list("Items")
            page.mapTo(out) { Item(it.text("Id"), it.text("Type") == "Series", it.provider("Imdb"), it.provider("Tmdb"), it.text("Name"), it.optInt("ProductionYear")) }
            if (page.isEmpty() || out.size >= o.optInt("TotalRecordCount")) break
        }
        return out
    }

    override fun poster(ref: String) = "gen-$id:/Items/$ref/Images/Primary?maxWidth=428&quality=90"

    private fun json(o: JSONObject, ref: String = o.text("Id"), name: String = o.text("Name")): JSONObject {
        val minutes = o.optLong("RunTimeTicks") / 600_000_000
        return JSONObject().put("id", o.provider("Imdb").ifEmpty { "$id:$ref" }).put("type", if (o.text("Type") == "Movie") "movie" else "series").put("name", name)
            .put("poster", poster(ref)).put("background", "gen-$id:/Items/$ref/Images/Backdrop/0?maxWidth=1280&quality=85").put("description", o.text("Overview"))
            .put("moviedb_id", o.provider("Tmdb")).apply {
                if (o.optInt("ProductionYear") > 0) put("releaseInfo", o.optInt("ProductionYear").toString())
                if (o.text("Type") == "Movie" && minutes > 0) put("runtime", "$minutes min")
            }
    }

    override fun catalog(series: Boolean): List<Title> =
        ask("IncludeItemTypes=${if (series) "Series" else "Movie"}&SortBy=DateCreated&SortOrder=Descending&Limit=30&Fields=ProviderIds,Overview,ProductionYear").list("Items").map { Title(json(it)) }

    override fun details(t: Title): Title {
        val o = one(t.id.substringAfter(':'))
        val j = json(o)
        if (o.text("Type") == "Series") j.put("videos", JSONArray().apply {
            episodes(o.text("Id")).forEach { put(JSONObject().put("id", it.id).put("season", it.season).put("episode", it.number).put("title", it.name).put("overview", it.overview)) }
        })
        return Title(j.put("id", t.id))
    }

    override fun episodes(series: String): List<Episode> = JSONObject(call("GET", "/Shows/$series/Episodes?userId=${login().getString("user")}&Fields=Overview")).list("Items").map {
        Episode("$id:${it.text("Id")}", it.optInt("ParentIndexNumber", 1), it.optInt("IndexNumber"), it.text("Name"), it.text("Overview"), it.text("PremiereDate"))
    }

    override fun streams(ref: String): List<Source> {
        val l = login()
        val base = l.getString("url")
        val head = mark(l.getString("token")) - "Accept"
        val media = one(ref).list("MediaSources")
        val direct = media.map { m ->
            val parts = m.list("MediaStreams")
            val v = parts.firstOrNull { it.text("Type") == "Video" }
            val range = v?.text("VideoRange").orEmpty().takeIf { it.isNotEmpty() && it != "SDR" && it != "Unknown" }.orEmpty()
            val ms = m.text("Id")
            source(
                "$base/Videos/$ref/stream?static=true&mediaSourceId=$ms", listOf(quality(v?.optInt("Height") ?: 0, v?.optInt("Width") ?: 0), range, v?.text("Codec").orEmpty().uppercase(), size(m.optLong("Size")), m.text("Name")), head,
                parts.filter { it.text("Type") == "Subtitle" && it.optBoolean("IsExternal") && it.optBoolean("IsTextSubtitleStream") }.map { "$base/Videos/$ref/$ms/Subtitles/${it.optInt("Index")}/0/Stream.srt" to it.text("Language") },
            )
        }
        // For what this TV cannot decode, the server turns it into something every TV can.
        val first = media.firstOrNull()?.text("Id") ?: return direct
        val play = UUID.randomUUID().toString().replace("-", "")
        return direct + source(
            "$base/Videos/$ref/master.m3u8?MediaSourceId=$first&PlaySessionId=$play&DeviceId=$device&VideoCodec=h264&AudioCodec=aac&MaxWidth=1920&VideoBitRate=8000000&AudioBitRate=192000&TranscodingMaxAudioChannels=2&SegmentContainer=ts",
            listOf(Os.localized(Os.app).getString(R.string.converted)), head,
        )
    }

    override fun resume(): List<JSONObject> {
        val map = map()
        return ask("IncludeItemTypes=Movie,Episode&Filters=IsResumable&SortBy=DatePlayed&SortOrder=Descending&Limit=20&Fields=ProviderIds,Overview").list("Items").mapNotNull { o ->
            val data = o.optJSONObject("UserData") ?: return@mapNotNull null
            val ms = data.optLong("PlaybackPositionTicks") / 10_000
            val at = runCatching { Instant.parse(data.text("LastPlayedDate")).toEpochMilli() }.getOrDefault(0L)
            if (ms < 30_000 || at == 0L) return@mapNotNull null
            val series = o.text("Type") == "Episode"
            val title = if (series) json(o, o.text("SeriesId"), o.text("SeriesName")) else json(o)
            entry(map.refs[o.text("SeriesId")], o.text("Id"), o.provider("Imdb"), title, if (series) o.optInt("ParentIndexNumber", 1) else -1, o.optInt("IndexNumber"), at, ms, o.optLong("RunTimeTicks") / 10_000)
        }
    }

    override fun tell(ref: String, ms: Long, duration: Long, done: Boolean) {
        // No MediaSourceId: without it both take the film itself, and Emby's are not numbered like its films.
        val what = JSONObject().put("ItemId", ref).put("PositionTicks", ms * 10_000)
        if (!jellyfin) {
            // Emby only keeps the place of something it saw begin, and tells one viewing from the next by this number.
            what.put("PlaySessionId", UUID.randomUUID().toString().replace("-", "")).put("CanSeek", true).put("PlayMethod", "DirectStream")
            call("POST", "/Sessions/Playing", what)
            call("POST", "/Sessions/Playing/Progress", JSONObject(what.toString()).put("EventName", "TimeUpdate"))
        }
        call("POST", "/Sessions/Playing/Stopped", what)
    }

    override fun picture(path: String) = login().let { Http.bytes(it.getString("url") + path, mark(it.getString("token")) - "Accept") }
}

/** Plex: signed in on Plex's own page, then talked to directly, at home if possible. */
class Plex : MediaServer("plex", "Plex") {
    class Pin(val number: Long, val url: String)

    private fun mark(token: String = "") = buildMap {
        put("Accept", "application/json")
        put("X-Plex-Product", "Gen TV OS")
        put("X-Plex-Version", BuildConfig.VERSION_NAME)
        put("X-Plex-Client-Identifier", device)
        put("X-Plex-Platform", "Android")
        put("X-Plex-Platform-Version", Build.VERSION.RELEASE.orEmpty())
        // Headers carry plain letters only.
        put("X-Plex-Device-Name", Os.store[Prefs.deviceName].filter { it in ' '..'~' }.ifBlank { "Gen TV" })
        if (token.isNotEmpty()) put("X-Plex-Token", token)
    }

    // Sign-in --------------------------------------------------------------------------------------

    fun begin(): Pin {
        val o = JSONObject(Http.send("POST", "$HOME/pins?strong=true", mark(), ""))
        val ask = "clientID=${Uri.encode(device)}&code=${Uri.encode(o.getString("code"))}&context%5Bdevice%5D%5Bproduct%5D=Gen%20TV%20OS"
        return Pin(o.getLong("id"), "https://app.plex.tv/auth#?$ask")
    }

    /** True once the user approved and a server was found. */
    fun approved(p: Pin): Boolean {
        val token = JSONObject(Http.send("GET", "$HOME/pins/${p.number}", mark(), null)).text("authToken")
        if (token.isEmpty()) return false
        val who = runCatching { JSONObject(Http.send("GET", "$HOME/user", mark(token), null)).let { it.text("title").ifEmpty { it.text("username") } } }.getOrDefault("")
        keep(route(token).put("person", who))
        return true
    }

    /** The account is fine, but none of its servers can be reached from here. */
    class Alone : IOException("no server")

    /** The first of the account's servers that answers: own before shared, at home before outside. */
    private fun route(token: String): JSONObject {
        val all = JSONArray(Http.send("GET", "$HOME/resources?includeHttps=1&includeRelay=1", mark(token), null)).objects().filter { "server" in it.text("provides") }
        if (all.isEmpty()) throw Alone()
        for (s in all.sortedBy { !it.optBoolean("owned") }) {
            val key = s.text("accessToken").ifEmpty { token }
            val ways = s.list("connections").sortedBy { if (it.optBoolean("relay")) 2 else if (it.optBoolean("local")) 0 else 1 }
            for (w in ways.map { it.text("uri") }.filter { it.startsWith("https://") } + ways.filter { it.optBoolean("local") }.map { "http://${it.text("address")}:${it.optInt("port")}" }) {
                val id = runCatching { JSONObject(Http.send("GET", "$w/identity", mapOf("Accept" to "application/json"), null, 2500)).getJSONObject("MediaContainer").text("machineIdentifier") }.getOrNull()
                if (id == null || id != s.text("clientIdentifier")) continue
                return JSONObject().put("url", w).put("server", s.text("name")).put("token", key).put("account", token)
            }
        }
        throw Alone()
    }

    override fun goodbye(o: JSONObject) {
        Http.send("DELETE", "$HOME/users/signout", mark(o.text("account")), null)
    }

    // Library --------------------------------------------------------------------------------------

    private fun text(path: String, more: Map<String, String> = emptyMap()): String {
        val l = login()
        return try {
            Http.send("GET", l.getString("url") + path, mark(l.getString("token")) + more, null)
        } catch (e: HttpError) {
            if (e.code == 401) throw SignedOut(name)
            throw e
        } catch (e: IOException) {
            // The server moved to another address, or the TV to another network.
            val fresh = route(l.text("account"))
            if (fresh.text("url") == l.text("url")) throw e
            keep(fresh.put("person", l.text("person")))
            Http.send("GET", fresh.getString("url") + path, mark(fresh.getString("token")) + more, null)
        }
    }

    private fun ask(path: String, more: Map<String, String> = emptyMap()) = JSONObject(text(path, more)).optJSONObject("MediaContainer") ?: JSONObject()

    private fun JSONObject.guid(kind: String) = list("Guid").map { it.text("id") }.firstOrNull { it.startsWith("$kind://") }?.substringAfter("://").orEmpty()

    private fun sections() = ask("/library/sections").list("Directory").filter { it.text("type") in listOf("movie", "show") }

    private fun page(section: JSONObject, start: Int, size: Int, sort: String = "") =
        ask("/library/sections/${section.text("key")}/all?type=${if (section.text("type") == "show") 2 else 1}&includeGuids=1$sort", mapOf("X-Plex-Container-Start" to "$start", "X-Plex-Container-Size" to "$size"))

    override fun items(): List<Item> = sections().flatMap { s ->
        val out = ArrayList<Item>()
        while (out.size < 40_000) {
            val o = page(s, out.size, 1000)
            val got = o.list("Metadata")
            got.mapTo(out) { Item(it.text("ratingKey"), s.text("type") == "show", it.guid("imdb"), it.guid("tmdb"), it.text("title"), it.optInt("year")) }
            if (got.isEmpty() || out.size >= o.optInt("totalSize", o.optInt("size"))) break
        }
        out
    }

    override fun poster(ref: String) = "gen-plex:/library/metadata/$ref/thumb"

    private fun json(o: JSONObject, ref: String = o.text("ratingKey"), name: String = o.text("title")): JSONObject {
        val minutes = o.optLong("duration") / 60_000
        return JSONObject().put("id", o.guid("imdb").ifEmpty { "$id:$ref" }).put("type", if (o.text("type") == "movie") "movie" else "series").put("name", name)
            .put("poster", poster(ref)).put("background", "gen-plex:/library/metadata/$ref/art").put("description", o.text("summary")).put("moviedb_id", o.guid("tmdb")).apply {
                if (o.optInt("year") > 0) put("releaseInfo", o.optInt("year").toString())
                if (o.text("type") == "movie" && minutes > 0) put("runtime", "$minutes min")
            }
    }

    override fun catalog(series: Boolean): List<Title> = sections().filter { (it.text("type") == "show") == series }.flatMap { page(it, 0, 30, "&sort=addedAt:desc").list("Metadata") }
        .sortedByDescending { it.optLong("addedAt") }.take(30).map { Title(json(it)) }

    private fun one(ref: String) = ask("/library/metadata/$ref?includeGuids=1").list("Metadata").firstOrNull() ?: throw IOException("gone")

    override fun details(t: Title): Title {
        val o = one(t.id.substringAfter(':'))
        val j = json(o)
        if (o.text("type") == "show") j.put("videos", JSONArray().apply {
            episodes(o.text("ratingKey")).forEach { put(JSONObject().put("id", it.id).put("season", it.season).put("episode", it.number).put("title", it.name).put("overview", it.overview)) }
        })
        return Title(j.put("id", t.id))
    }

    override fun episodes(series: String): List<Episode> = ask("/library/metadata/$series/allLeaves").list("Metadata").map {
        Episode("$id:${it.text("ratingKey")}", it.optInt("parentIndex", 1), it.optInt("index"), it.text("title"), it.text("summary"), it.text("originallyAvailableAt"))
    }

    override fun streams(ref: String): List<Source> {
        val o = one(ref)
        val l = login()
        val base = l.getString("url")
        val head = mapOf("X-Plex-Token" to l.getString("token"), "X-Plex-Client-Identifier" to device)
        return o.list("Media").flatMap { m ->
            // A film cut into several files would stop after the first one.
            m.list("Part").take(1).filter { it.text("key").startsWith("/") }.map { p ->
                source(
                    base + p.text("key"), listOf(quality(m.optInt("height"), m.optInt("width")), m.text("videoCodec").uppercase(), size(p.optLong("size")), m.text("title")), head,
                    p.list("Stream").filter { it.optInt("streamType") == 3 && it.text("key").isNotEmpty() }.map { base + it.text("key") to it.text("languageTag").ifEmpty { it.text("languageCode") } },
                )
            }
        }
    }

    override fun resume(): List<JSONObject> {
        val map = map()
        return ask("/library/onDeck?includeGuids=1").list("Metadata").mapNotNull { o ->
            val ms = o.optLong("viewOffset")
            if (ms < 30_000) return@mapNotNull null
            val series = o.text("type") == "episode"
            val show = o.text("grandparentRatingKey")
            val title = if (series) json(o, show, o.text("grandparentTitle")) else json(o)
            entry(map.refs[show], o.text("ratingKey"), o.guid("imdb"), title, if (series) o.optInt("parentIndex", 1) else -1, o.optInt("index"), o.optLong("lastViewedAt") * 1000, ms, o.optLong("duration"))
        }
    }

    override fun tell(ref: String, ms: Long, duration: Long, done: Boolean) {
        val app = "identifier=com.plexapp.plugins.library"
        text("/:/timeline?ratingKey=$ref&key=%2Flibrary%2Fmetadata%2F$ref&$app&state=stopped&time=$ms&duration=$duration")
        if (done) text("/:/scrobble?key=$ref&$app")
    }

    override fun picture(path: String) = login().let { l ->
        Http.bytes("${l.getString("url")}/photo/:/transcode?width=${if (path.endsWith("/art")) "1280&height=720" else "428&height=642"}&minSize=1&upscale=0&url=${Uri.encode(path)}", mark(l.getString("token")) - "Accept")
    }

    private companion object {
        const val HOME = "https://plex.tv/api/v2"
    }
}
