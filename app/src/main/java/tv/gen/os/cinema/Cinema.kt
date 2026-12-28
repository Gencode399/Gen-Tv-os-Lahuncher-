package tv.gen.os.cinema

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.home.Art
import tv.gen.os.system.Secrets
import java.io.IOException

internal fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)
internal fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }.filter { it.isNotEmpty() }
internal fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

class CatalogRef(val addon: Addon, val type: String, val id: String, val name: String, val searchable: Boolean, val browsable: Boolean)

/** One add-on speaking the open Stremio protocol. Nuvio uses the same format. */
class Addon(val url: String, private val manifest: JSONObject, val from: String = "") {
    val id = manifest.text("id")
    val name = manifest.text("name").ifEmpty { id }
    val version = manifest.text("version")
    val description = manifest.text("description")
    private val base = url.removeSuffix("/manifest.json")

    val catalogs: List<CatalogRef> = manifest.optJSONArray("catalogs").objects().map { c ->
        val extra = c.optJSONArray("extra").objects()
        val old = c.optJSONArray("extraRequired")
        val required = extra.filter { it.optBoolean("isRequired") }.map { it.text("name") } +
            (0 until (old?.length() ?: 0)).map { old!!.optString(it) }
        CatalogRef(this, c.text("type"), c.text("id"), c.text("name"), extra.any { it.text("name") == "search" }, required.isEmpty())
    }

    fun supports(resource: String, type: String, id: String): Boolean {
        val list = manifest.optJSONArray("resources") ?: return false
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i)
            val name = o?.text("name") ?: list.optString(i)
            if (name != resource) continue
            val types = (o?.optJSONArray("types") ?: manifest.optJSONArray("types"))?.toString().orEmpty()
            val prefixes = o?.optJSONArray("idPrefixes") ?: manifest.optJSONArray("idPrefixes")
            val fits = prefixes == null || prefixes.length() == 0 || (0 until prefixes.length()).any { id.startsWith(prefixes.optString(it)) }
            return types.contains("\"$type\"") && fits
        }
        return false
    }

    fun request(resource: String, type: String, id: String, extra: String = ""): JSONObject =
        JSONObject(Http.get("$base/$resource/${Uri.encode(type)}/${Uri.encode(id)}${if (extra.isEmpty()) "" else "/$extra"}.json"))

    val on get() = url !in Os.store[Prefs.addonsOff].split('\n')

    fun toJson(from: String = this.from): JSONObject = JSONObject().put("url", url).put("from", from).put("manifest", manifest)
}

class Title(private val o: JSONObject) {
    val id = o.text("id")
    val type = o.text("type")
    val name = o.text("name")
    val poster = o.text("poster")
    val background = o.text("background")
    val description = o.text("description").trim()
    val tmdb = o.text("moviedb_id").ifEmpty { o.text("tmdb_id") }
    val facts = listOf(o.text("releaseInfo"), o.text("runtime"), o.text("imdbRating").let { if (it.isEmpty()) "" else "IMDb $it" }).filter { it.isNotEmpty() }.joinToString("   ")
    val episodes: List<Episode> = o.optJSONArray("videos").objects().map {
        Episode(it.text("id"), it.optInt("season"), it.optInt("episode", it.optInt("number")), it.text("title").ifEmpty { it.text("name") }, it.text("overview").ifEmpty { it.text("description") }, it.text("released"), it.text("thumbnail"))
    }.sortedWith(compareBy({ if (it.season == 0) Int.MAX_VALUE else it.season }, { it.number }))

    /** Cinemeta keeps the pictures of the actors beside the plain list of names. */
    val cast: List<Actor> = o.optJSONObject("app_extras")?.optJSONArray("cast").objects().map { Actor(it.text("name"), it.text("character"), it.text("photo")) }
        .ifEmpty { o.optJSONArray("cast").let { a -> List(a?.length() ?: 0) { Actor(a!!.optString(it), "", "") } } }.filter { it.name.isNotEmpty() }.take(20)

    /** Enough of it to draw a poster and open its page again. */
    fun json(): JSONObject = JSONObject().apply {
        for (k in listOf("id", "type", "name", "poster", "background", "releaseInfo", "runtime", "imdbRating", "moviedb_id")) if (o.text(k).isNotEmpty()) put(k, o.text(k))
        put("description", description.take(400))
    }
}

class Episode(val id: String, val season: Int, val number: Int, val name: String, val overview: String, val released: String, val picture: String = "")

class Subtitle(val url: String, val language: String)

/** Somebody who plays in it. */
class Actor(val name: String, val role: String, val photo: String)

class Source(o: JSONObject, val addon: String) {
    /** Some add-ons hang the headers on the address, as Kodi does: `address|Referer=…&User-Agent=…`. */
    private val parts = o.text("url").trim().split('|', limit = 2)
    val url = Stream.clean(parts[0])

    /** What the add-on says it is: "hls", "dash", "mp4". Addresses often do not show it. */
    val kind = o.text("type").lowercase()
    val subtitles = o.optJSONArray("subtitles").objects().mapNotNull { s -> s.text("url").takeIf { it.startsWith("http") }?.let { Subtitle(it, s.text("lang").ifEmpty { s.text("language") }) } }
    val name = listOf(o.text("name"), o.text("description").ifEmpty { o.text("title") }).filter { it.isNotEmpty() }.joinToString("  ").replace('\n', ' ')
    val headers: Map<String, String> = Stream.headers(o.optJSONObject("behaviorHints")?.optJSONObject("proxyHeaders")?.optJSONObject("request") ?: o.optJSONObject("headers")) +
        Stream.hung(parts.getOrElse(1) { "" })

    /** Comes from the user's own server: the headers hold its key and must not reach anyone else. */
    val own = o.optBoolean("own")

    /** Gen plays direct links. Torrent-only and website-only entries cannot be opened. */
    val playable get() = url.startsWith("https://") || url.startsWith("http://")

    companion object {
        /** A stream as plugins describe it, or null when it has no address. */
        fun of(o: JSONObject, plugin: String): Source? {
            val inner = o.optJSONObject("url")
            val url = inner?.text("url") ?: o.text("url")
            if (url.isBlank() || "[object" in url) return null
            val name = o.text("name").ifEmpty { plugin }
            val about = listOf(o.text("title").takeIf { it != name }.orEmpty(), o.text("quality").takeIf { q -> q.isNotEmpty() && q !in name && q !in o.text("title") }.orEmpty(), o.text("size")).filter { it.isNotBlank() && "[object" !in it }
            val out = JSONObject().put("url", url).put("name", name).put("description", about.joinToString("  "))
            o.text("type").ifEmpty { o.text("format") }.let { if (it.isNotEmpty()) out.put("type", it) }
            o.optJSONArray("subtitles")?.let { out.put("subtitles", it) }
            (o.optJSONObject("headers") ?: inner?.optJSONObject("headers"))?.let { out.put("headers", it) }
            return Source(out, plugin)
        }
    }
}

/**
 * Gen Cinema's data layer: a player for the user's own add-ons and accounts. It ships with
 * Cinemeta (titles and artwork) only and contains no video sources of its own.
 */
object Cinema {
    private const val CINEMETA = "https://v3-cinemeta.strem.io/manifest.json"
    private const val API = "https://api.strem.io/api"
    private const val LINK = "https://link.stremio.com/api/v2"

    class Hero(val key: String, val title: String, val note: String, private val url: String) {
        fun art() = Art.of("c:$key", Images.load(url, Art.wide))
    }

    /** Artwork for the Top Shelf, filled once the first catalog has loaded. */
    var hero: Hero? = null
        private set

    // Accounts and add-ons -------------------------------------------------------------------------

    private val tokenKey get() = "${Os.store.profileId}/cinema.stremio"
    val linked get() = Os.store.raw(tokenKey).isNotEmpty()

    private var read: Pair<String, List<Addon>>? = null

    /** Every add-on of the profile, also those that are switched off. */
    fun addons(): List<Addon> {
        val raw = Os.store[Prefs.addons]
        if (raw.isEmpty()) return emptyList()
        read?.let { if (it.first == raw) return it.second }
        return JSONArray(raw).objects().map { Addon(it.getString("url"), it.getJSONObject("manifest"), it.text("from")) }.also { read = raw to it }
    }

    private fun active() = addons().filter { it.on }

    /** Changes whenever the shelves have to be loaded again. */
    fun signature() = active().joinToString { it.url } + Accounts.servers().joinToString { it.id } + Os.store[Prefs.nuvioLibrary].hashCode() + History.open().take(14).joinToString { it.content }

    fun turn(a: Addon, on: Boolean) {
        val off = Os.store[Prefs.addonsOff].split('\n').filter { it.isNotEmpty() && it != a.url }
        Os.store[Prefs.addonsOff] = (if (on) off else off + a.url).joinToString("\n")
    }

    /** Puts [list] in place of everything that came from the same account before; [off] starts switched off. */
    fun replace(from: String, list: List<Addon>, off: Set<String> = emptySet()) {
        val before = addons()
        val fresh = list.filter { a -> a.url in off && before.none { it.url == a.url } }
        save(list.map { a -> Addon(a.url, a.toJson().getJSONObject("manifest"), from) } + before.filter { it.from != from })
        fresh.forEach { turn(it, false) }
    }

    private fun save(list: List<Addon>) {
        val a = JSONArray()
        list.distinctBy { it.url }.forEach { a.put(it.toJson()) }
        Os.store[Prefs.addons] = a.toString()
        hero = null
    }

    fun remove(a: Addon) = save(addons().filter { it.url != a.url })

    /** Accepts https links, stremio:// links and addresses without a scheme. */
    fun normalize(input: String): String {
        var u = input.trim()
        if (u.startsWith("stremio://")) u = "https://" + u.removePrefix("stremio://")
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
        if (!u.substringBefore('?').endsWith("/manifest.json")) u = u.trimEnd('/') + "/manifest.json"
        return u
    }

    /** Blocking. Downloads and validates the manifest. */
    fun fetchAddon(input: String): Addon {
        val url = normalize(input)
        val m = JSONObject(Http.get(url))
        if (m.text("id").isEmpty() || !m.has("resources")) throw IOException("not an add-on")
        return Addon(url, m)
    }

    fun install(a: Addon) = save(addons().filter { it.id != a.id } + a)

    fun prepare(done: (Result<List<Addon>>) -> Unit) {
        val have = addons()
        if (Os.store[Prefs.addons].isNotEmpty()) return done(Result.success(have))
        Os.async({ fetchAddon(CINEMETA) }) { r ->
            r.onSuccess { if (Os.store[Prefs.addons].isEmpty()) save(listOf(it)) }
            done(r.map { listOf(it) })
        }
    }

    class Link(val code: String, val url: String)

    /** Blocking. The user signs in on Stremio's own page; Gen only ever receives a token. */
    fun createLink(): Link {
        val r = JSONObject(Http.get("$LINK/create?type=Create")).getJSONObject("result")
        val url = r.getString("link")
        if (!url.startsWith("https://link.stremio.com/")) throw IOException("unexpected link")
        return Link(r.getString("code"), url)
    }

    /** Blocking. Null until the link has been approved on the phone. */
    fun pollLink(l: Link): String? = JSONObject(Http.get("$LINK/read?type=Read&code=${Uri.encode(l.code)}"))
        .optJSONObject("result")?.text("authKey")?.ifEmpty { null }

    /** Blocking. Returns the add-ons of the account. */
    fun accountAddons(token: String): List<Addon> {
        val body = JSONObject().put("type", "AddonCollectionGet").put("authKey", token).put("update", true)
        val list = JSONObject(Http.post("$API/addonCollectionGet", body.toString())).getJSONObject("result").optJSONArray("addons").objects()
        return list.mapNotNull { o ->
            val u = o.text("transportUrl")
            val m = o.optJSONObject("manifest")
            // Legacy transports and Stremio's local server cannot be reached from the TV.
            if (m == null || !u.endsWith("/manifest.json") || u.startsWith("http://127.0.0.1")) null else Addon(u, m)
        }
    }

    fun attach(token: String, fromAccount: List<Addon>) {
        Os.store.raw(tokenKey, Secrets.seal(token), Unit)
        replace("stremio", fromAccount)
    }

    /** Refresh the add-ons belonging to the already linked Stremio account. */
    fun refreshAccount(): List<Addon> {
        val token = Secrets.open(Os.store.raw(tokenKey)) ?: throw SignedOut("Stremio")
        val fresh = accountAddons(token)
        replace("stremio", fresh)
        return fresh
    }

    fun unlink() {
        val token = Secrets.open(Os.store.raw(tokenKey))
        Os.store.raw(tokenKey, "", Unit)
        if (token != null) Os.async({ Http.post("$API/logout", JSONObject().put("type", "Logout").put("authKey", token).toString()) }) {}
    }

    // Catalogs -------------------------------------------------------------------------------------

    /** Two shelves that come from Gen itself and from the Nuvio account. */
    private val own = Addon(Nuvio.ADDRESS, JSONObject().put("id", "gen.own").put("name", "Nuvio"))

    fun shelves(addons: List<Addon>, going: String, library: String): List<CatalogRef> = buildList {
        if (Os.store[Prefs.resume] && History.open().any { it.named }) add(CatalogRef(own, "", "going", going, searchable = false, browsable = true))
        if (Nuvio.library().isNotEmpty()) add(CatalogRef(own, "", "library", library, searchable = false, browsable = true))
        Accounts.servers().forEach { addAll(it.shelves()) }
        addAll(addons.filter { it.on }.flatMap { it.catalogs }.filter { it.browsable }.take(16))
    }

    /** The number of a title at TMDB, which plugins search by. Cinemeta knows it for everything at IMDb. */
    fun tmdb(t: Title): String? {
        if (t.id.startsWith("tmdb:")) return t.id.removePrefix("tmdb:").substringBefore(':')
        if (t.tmdb.isNotEmpty()) return t.tmdb
        if (!t.id.startsWith("tt")) return null
        val type = if (t.type == "movie") "movie" else "series"
        return Title(JSONObject(Http.get("https://v3-cinemeta.strem.io/meta/$type/${Uri.encode(t.id)}.json")).getJSONObject("meta")).tmdb.ifEmpty { null }
    }

    fun catalog(c: CatalogRef, search: String = ""): List<Title> = if (c.addon === own) {
        if (c.id == "going") History.open().filter { it.named }.take(20).map { it.title } else Nuvio.library()
    } else if (c.addon.url.startsWith(MediaServer.SHELF)) Accounts.server(c.addon.url.removePrefix(MediaServer.SHELF))?.catalog(c.type == "series").orEmpty()
    else c.addon.request("catalog", c.type, c.id, if (search.isEmpty()) "" else "search=" + Uri.encode(search))
            .optJSONArray("metas").objects().map { Title(it) }.filter { it.id.isNotEmpty() }

    fun offerHero(list: List<Title>) {
        if (hero != null) return
        val t = list.firstOrNull { it.background.isNotEmpty() } ?: return
        hero = Hero(t.id, t.name, t.description, t.background)
    }

    fun details(t: Title): Title {
        if (Accounts.homemade(t.id)) return Accounts.server(t.id.substringBefore(':'))?.details(t) ?: t
        val a = active().firstOrNull { it.supports("meta", t.type, t.id) } ?: return t
        return Title(a.request("meta", t.type, t.id).getJSONObject("meta"))
    }

    fun sourceAddons(type: String, id: String) = active().filter { it.supports("stream", type, id) }

    fun sources(a: Addon, type: String, id: String): List<Source> =
        a.request("stream", type, id).optJSONArray("streams").objects().map { Source(it, a.name) }

    /** Subtitles from add-ons made for them. Blocking. */
    fun subtitles(type: String, id: String): List<Subtitle> = active().filter { it.supports("subtitles", type, id) }.flatMap { a ->
        runCatching { a.request("subtitles", type, id).optJSONArray("subtitles").objects().map { Subtitle(it.text("url"), it.text("lang")) } }.getOrDefault(emptyList())
    }.filter { it.url.startsWith("http") }

    /** Blocking. Films and series by name, from the user's own servers and everything that can be searched. */
    fun search(q: String): List<Title> {
        val own = Accounts.servers().flatMap { runCatching { it.search(q) }.getOrDefault(emptyList()) }
        val lists = active().flatMap { it.catalogs }.filter { it.searchable }.distinctBy { it.type }.take(2).map { c -> runCatching { catalog(c, q) }.getOrDefault(emptyList()) }
        // Films and series take turns, the best of each first.
        val mixed = (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
        return (own + mixed).distinctBy { it.id }
    }

    // Progress -------------------------------------------------------------------------------------

    fun position(id: String): Long = if (!Os.store[Prefs.resume]) 0 else
        History.all().firstOrNull { it.video == id }?.let { if (it.done) 0 else it.ms } ?: Os.store[Prefs.progress].let { if (it.isEmpty()) 0 else JSONObject(it).optLong(id) }

    fun remember(id: String, ms: Long, duration: Long, what: Watch? = null) {
        if (what != null) {
            History.note(what, ms, duration)
            History.all().firstOrNull { it.video == id }?.let {
                Nuvio.report(it)
                Accounts.report(it)
            }
        }
        val o = Os.store[Prefs.progress].let { if (it.isEmpty()) JSONObject() else JSONObject(it) }
        // Finished or barely started titles begin again from zero.
        if (duration <= 0 || ms < 30_000 || ms > duration * 0.95) o.remove(id) else o.put(id, ms)
        while (o.length() > 200) o.remove(o.keys().next())
        Os.store[Prefs.progress] = o.toString()
    }
}
