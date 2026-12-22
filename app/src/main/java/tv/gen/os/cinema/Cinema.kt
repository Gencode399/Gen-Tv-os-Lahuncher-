package tv.gen.os.cinema

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.home.Art
import tv.gen.os.system.Secrets
import java.io.IOException

private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)
private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

class CatalogRef(val addon: Addon, val type: String, val id: String, val name: String, val searchable: Boolean, val browsable: Boolean)

/** One add-on speaking the open Stremio protocol. Nuvio uses the same format. */
class Addon(val url: String, private val manifest: JSONObject) {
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

    fun toJson(): JSONObject = JSONObject().put("url", url).put("manifest", manifest)
}

class Title(o: JSONObject) {
    val id = o.text("id")
    val type = o.text("type")
    val name = o.text("name")
    val poster = o.text("poster")
    val background = o.text("background")
    val description = o.text("description").trim()
    val facts = listOf(o.text("releaseInfo"), o.text("runtime"), o.text("imdbRating").let { if (it.isEmpty()) "" else "IMDb $it" }).filter { it.isNotEmpty() }.joinToString("   ")
    val episodes: List<Episode> = o.optJSONArray("videos").objects().map {
        Episode(it.text("id"), it.optInt("season"), it.optInt("episode", it.optInt("number")), it.text("title").ifEmpty { it.text("name") }, it.text("overview").ifEmpty { it.text("description") }, it.text("released"))
    }.sortedWith(compareBy({ if (it.season == 0) Int.MAX_VALUE else it.season }, { it.number }))
}

class Episode(val id: String, val season: Int, val number: Int, val name: String, val overview: String, val released: String)

class Source(o: JSONObject, val addon: String) {
    val url = o.text("url")
    val name = listOf(o.text("name"), o.text("description").ifEmpty { o.text("title") }).filter { it.isNotEmpty() }.joinToString("  ").replace('\n', ' ')
    val headers: Map<String, String> = o.optJSONObject("behaviorHints")?.optJSONObject("proxyHeaders")?.optJSONObject("request")?.let { h ->
        h.keys().asSequence().associateWith { h.optString(it) }
    }.orEmpty()

    /** Gen plays direct links. Torrent-only and website-only entries are listed but cannot be opened. */
    val playable get() = url.startsWith("https://") || url.startsWith("http://")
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
        fun art() = Art.of("c:$key", Images.load(url, 1280))
    }

    /** Artwork for the Top Shelf, filled once the first catalog has loaded. */
    var hero: Hero? = null
        private set

    // Accounts and add-ons -------------------------------------------------------------------------

    private val tokenKey get() = "${Os.store.profileId}/cinema.stremio"
    val linked get() = Os.store.raw(tokenKey).isNotEmpty()

    fun addons(): List<Addon> {
        val raw = Os.store[Prefs.addons]
        if (raw.isEmpty()) return emptyList()
        return JSONArray(raw).objects().map { Addon(it.getString("url"), it.getJSONObject("manifest")) }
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
        save(fromAccount + addons())
    }

    fun unlink() {
        val token = Secrets.open(Os.store.raw(tokenKey))
        Os.store.raw(tokenKey, "", Unit)
        if (token != null) Os.async({ Http.post("$API/logout", JSONObject().put("type", "Logout").put("authKey", token).toString()) }) {}
    }

    // Catalogs -------------------------------------------------------------------------------------

    fun catalog(c: CatalogRef, search: String = ""): List<Title> =
        c.addon.request("catalog", c.type, c.id, if (search.isEmpty()) "" else "search=" + Uri.encode(search))
            .optJSONArray("metas").objects().map { Title(it) }.filter { it.id.isNotEmpty() }

    fun offerHero(list: List<Title>) {
        if (hero != null) return
        val t = list.firstOrNull { it.background.isNotEmpty() } ?: return
        hero = Hero(t.id, t.name, t.description, t.background)
    }

    fun details(t: Title): Title {
        val a = addons().firstOrNull { it.supports("meta", t.type, t.id) } ?: return t
        return Title(a.request("meta", t.type, t.id).getJSONObject("meta"))
    }

    fun sourceAddons(type: String, id: String) = addons().filter { it.supports("stream", type, id) }

    fun sources(a: Addon, type: String, id: String): List<Source> =
        a.request("stream", type, id).optJSONArray("streams").objects().map { Source(it, a.name) }

    // Progress -------------------------------------------------------------------------------------

    fun position(id: String): Long = if (!Os.store[Prefs.resume]) 0 else
        Os.store[Prefs.progress].let { if (it.isEmpty()) 0 else JSONObject(it).optLong(id) }

    fun remember(id: String, ms: Long, duration: Long) {
        val o = Os.store[Prefs.progress].let { if (it.isEmpty()) JSONObject() else JSONObject(it) }
        // Finished or barely started titles begin again from zero.
        if (duration <= 0 || ms < 30_000 || ms > duration * 0.95) o.remove(id) else o.put(id, ms)
        while (o.length() > 200) o.remove(o.keys().next())
        Os.store[Prefs.progress] = o.toString()
    }
}
