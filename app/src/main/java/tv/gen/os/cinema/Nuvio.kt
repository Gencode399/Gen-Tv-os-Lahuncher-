package tv.gen.os.cinema

import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.system.Secrets
import java.io.IOException
import java.util.UUID

/**
 * A Nuvio account in Gen: sign-in by QR, its profiles, add-ons, plugins, library and progress.
 * Written against the open protocol of Nuvio's own server (github.com/NuvioMedia/self-host,
 * Apache 2.0), so a server at home works as well as the official one.
 */
object Nuvio {
    /** Stands for the account in the list of add-ons that fill the cinema's shelves. */
    const val ADDRESS = "nuvio:account"
    private const val OFFICIAL = "https://api.nuvio.tv"

    class Person(val index: Int, val name: String, val color: Int, val locked: Boolean, val sharesAddons: Boolean, val sharesPlugins: Boolean)

    private val pid get() = Os.store.profileId
    private fun key(p: String = pid) = "$p/cinema.nuvio"
    val linked get() = Os.store.raw(key()).isNotEmpty()

    // Server ---------------------------------------------------------------------------------------

    private class Server(val url: String, val key: String) {
        val headers get() = mapOf("apikey" to key, "Accept" to "application/json")
        val official get() = url == OFFICIAL || url.endsWith(".nuvio.tv")
        val pages get() = if (official) "https://nuvio.tv" else url
    }

    private var found: Pair<String, Server>? = null

    /** The server says where it answers and which public key its apps use. */
    private fun server(): Server {
        val asked = Os.store[Prefs.nuvioServer].trim().trimEnd('/').ifEmpty { OFFICIAL }.let { if ("://" in it) it else "https://$it" }
        found?.let { if (it.first == asked) return it.second }
        val saved = Os.store.raw("nuvio.found")
        val o = runCatching { JSONObject(Http.get("$asked/.well-known/nuvio")).put("asked", asked) }.getOrElse { e ->
            if (saved.isEmpty() || JSONObject(saved).text("asked") != asked) throw e
            JSONObject(saved)
        }
        Os.store.raw("nuvio.found", o.toString(), Unit)
        val s = Server(o.text("backend_url").trimEnd('/').ifEmpty { asked }, o.getString("publishable_key"))
        found = asked to s
        return s
    }

    private fun parse(text: String): Any? = if (text.isBlank()) null else JSONTokener(text).nextValue()

    private fun row(text: String): JSONObject = when (val v = parse(text)) {
        is JSONArray -> v.optJSONObject(0)
        is JSONObject -> v
        else -> null
    } ?: throw IOException("empty answer")

    // Sign-in --------------------------------------------------------------------------------------

    class Login(val code: String, val shown: String, val url: String, val nonce: String, val wait: Long)

    /** Blocking. Asks for a sign-in that the user approves on Nuvio's own page. */
    fun begin(): Login {
        val s = server()
        val nonce = UUID.randomUUID().toString()
        val ask = JSONObject().put("p_device_nonce", nonce).put("p_device_name", "Gen TV OS · ${Build.MODEL}")
        return try {
            val o = row(Http.send("POST", "${s.url}/rest/v1/rpc/start_device_login_session", s.headers, JSONObject(ask.toString()).put("p_redirect_base_url", "${s.pages}/link").put("p_device_type", "tv").toString()))
            Login(o.getString("device_code"), o.text("user_code"), o.getString("verification_uri_complete"), nonce, o.optLong("poll_interval_seconds", 3))
        } catch (e: HttpError) {
            // Servers from before the shared sign-in page know the older question only.
            if (e.code != 404) throw e
            val o = row(Http.send("POST", "${s.url}/rest/v1/rpc/start_tv_login_session", s.headers, ask.put("p_redirect_base_url", "${s.pages}/tv-login").toString()))
            Login(o.getString("code"), o.getString("code"), o.getString("web_url"), nonce, o.optLong("poll_interval_seconds", 3))
        }
    }

    enum class Step { WAIT, IN }

    /** The sign-in ran out or was cancelled on the phone. */
    class Over : IOException("sign-in over")

    /** Blocking. Signs in as soon as the user has approved. */
    fun poll(l: Login): Step {
        val s = server()
        val state = row(Http.send("POST", "${s.url}/rest/v1/rpc/poll_tv_login_session", s.headers, JSONObject().put("p_code", l.code).put("p_device_nonce", l.nonce).toString())).text("status").lowercase()
        if (state == "approved") {
            val o = JSONObject(Http.send("POST", "${s.url}/functions/v1/tv-logins-exchange", s.headers, JSONObject().put("code", l.code).put("device_nonce", l.nonce).toString()))
            keep(pid, o)
            return Step.IN
        }
        if (state != "pending") throw Over()
        return Step.WAIT
    }

    private fun keep(profile: String, o: JSONObject) {
        val t = JSONObject().put("access", o.getString("access_token")).put("refresh", o.getString("refresh_token"))
            .put("until", System.currentTimeMillis() + o.optLong("expires_in", 3600) * 1000)
        Os.store.raw(key(profile), Secrets.seal(t.toString()), Unit)
    }

    /** One at a time: a refresh token works once, two threads must not both spend it. */
    @Synchronized
    private fun token(profile: String, s: Server, spent: String? = null): String {
        val t = JSONObject(Secrets.open(Os.store.raw(key(profile))) ?: throw SignedOut())
        val access = t.getString("access")
        if (access != spent && t.optLong("until") - System.currentTimeMillis() > 60_000) return access
        val o = try {
            JSONObject(Http.send("POST", "${s.url}/auth/v1/token?grant_type=refresh_token", s.headers, JSONObject().put("refresh_token", t.getString("refresh")).toString()))
        } catch (e: HttpError) {
            // Refused for good, as opposed to a server that is down.
            if (e.code in 400..403) throw SignedOut()
            throw e
        }
        keep(profile, o)
        return o.getString("access_token")
    }

    class SignedOut : IOException("signed out")

    private fun call(method: String, path: String, body: JSONObject? = null, profile: String = pid): String {
        val s = server()
        val t = token(profile, s)
        return try {
            Http.send(method, s.url + path, s.headers + ("Authorization" to "Bearer $t"), body?.toString())
        } catch (e: HttpError) {
            if (e.code != 401) throw e
            Http.send(method, s.url + path, s.headers + ("Authorization" to "Bearer ${token(profile, s, t)}"), body?.toString())
        }
    }

    private fun rpc(name: String, body: JSONObject = JSONObject(), profile: String = pid) = call("POST", "/rest/v1/rpc/$name", body, profile)

    fun unlink() {
        val profile = pid
        runCatching { Secrets.open(Os.store.raw(key(profile))) }.getOrNull()?.let { t ->
            val access = JSONObject(t).text("access")
            Os.async({ server().let { s -> Http.send("POST", "${s.url}/auth/v1/logout?scope=local", s.headers + ("Authorization" to "Bearer $access"), "{}") } }) {}
        }
        Os.store.raw(key(profile), "", Unit)
        Os.store[Prefs.nuvioPerson] = 0
        Os.store[Prefs.nuvioLibrary] = ""
        Cinema.replace("nuvio", emptyList())
        Plugins.replace("nuvio", emptyList())
    }

    // Profiles -------------------------------------------------------------------------------------

    /** Blocking. The people of the account. */
    fun people(): List<Person> = (parse(rpc("sync_pull_profiles")) as? JSONArray).objects().map {
        Person(it.optInt("profile_index", 1), it.text("name"), runCatching { android.graphics.Color.parseColor(it.text("avatar_color_hex")) }.getOrDefault(0xff1e88e5.toInt()), it.optBoolean("pin_enabled"), it.optBoolean("uses_primary_addons"), it.optBoolean("uses_primary_plugins"))
    }

    /** Blocking. Nuvio itself checks the PIN; Gen neither knows nor keeps it. */
    fun unlock(p: Person, pin: String) = row(rpc("verify_profile_pin", JSONObject().put("p_profile_id", p.index).put("p_pin", pin))).optBoolean("unlocked")

    fun choose(p: Person) {
        Os.store[Prefs.nuvioPerson] = p.index
        Os.store[Prefs.nuvioName] = p.name
    }

    // Sync -----------------------------------------------------------------------------------------

    class Report(val addons: Int, val plugins: Int, val foreign: Int)

    @Volatile private var busy = false
    private val pullLock = Any()

    /** Blocking counterpart used by the shared TV/phone account coordinator. */
    fun syncNow(): Report? {
        if (!linked || Os.store[Prefs.nuvioPerson] == 0) return null
        val profile = pid
        return try {
            synchronized(pullLock) { pull(profile) }
        } catch (e: SignedOut) {
            Os.store.raw(key(profile), "", Unit)
            throw e
        }
    }

    /** Brings everything of the account over. Runs aside; [done] gets null when there was nothing to do. */
    fun sync(done: (Result<Report>?) -> Unit = {}) {
        if (!linked || Os.store[Prefs.nuvioPerson] == 0 || busy) return done(null)
        busy = true
        val profile = pid
        Os.async({ synchronized(pullLock) { pull(profile) } }) { r ->
            busy = false
            if (r.exceptionOrNull() is SignedOut) Os.store.raw(key(profile), "", Unit)
            Os.store.raw("nuvio.synced", System.currentTimeMillis().toString(), Unit)
            done(r)
        }
    }

    /** Once an hour is plenty, plus whenever the user asks. */
    fun syncIfOld(done: (Result<Report>?) -> Unit = {}) {
        val last = Os.store.raw("nuvio.synced", "0").toLong()
        if (System.currentTimeMillis() - last > 3_600_000) sync(done) else done(null)
    }

    private fun pull(profile: String): Report {
        val index = Os.store[Prefs.nuvioPerson]
        val me = people().firstOrNull { it.index == index }
        val owner = parse(rpc("get_sync_owner")).toString()
        fun list(table: String, columns: String, person: Int) =
            JSONArray(call("GET", "/rest/v1/$table?select=$columns&user_id=eq.$owner&profile_id=eq.$person&order=sort_order")).objects()

        push(profile)
        val addons = list("addons", "url,name,enabled", if (me?.sharesAddons == true) 1 else index)
        val known = Cinema.addons().associateBy { it.url }
        val ready = addons.mapNotNull { a ->
            val url = Cinema.normalize(a.text("url"))
            // An add-on that is down right now keeps what is known about it.
            runCatching { Cinema.fetchAddon(url) }.getOrNull() ?: known[url]
        }
        if (profile != pid) throw IOException("profile changed")
        Cinema.replace("nuvio", ready, addons.filter { !it.optBoolean("enabled", true) }.map { Cinema.normalize(it.text("url")) }.toSet())

        val plugins = list("plugins", "url,name,enabled,repo_type", if (me?.sharesPlugins == true) 1 else index)
        val (foreign, own) = plugins.partition { it.text("repo_type").contains("DEX", true) || it.text("repo_type").contains("cloudstream", true) }
        val repos = own.mapNotNull { runCatching { Plugins.fetch(it.text("url")) }.getOrNull() ?: Plugins.all().firstOrNull { r -> r.url == Plugins.normalize(it.text("url")) } }
        if (profile != pid) throw IOException("profile changed")
        Plugins.replace("nuvio", repos)

        runCatching { library(index) }
        runCatching { progress(index) }
        return Report(ready.size, repos.sumOf { it.scripts.size }, foreign.size)
    }

    private fun library(index: Int) {
        val out = JSONArray()
        (parse(rpc("sync_pull_library", JSONObject().put("p_profile_id", index).put("p_limit", 200).put("p_offset", 0))) as? JSONArray).objects()
            .sortedByDescending { it.optLong("added_at") }.take(100).forEach {
                out.put(JSONObject().put("id", it.text("content_id")).put("type", it.text("content_type")).put("name", it.text("name")).put("poster", it.text("poster"))
                    .put("background", it.text("background")).put("description", it.text("description")).put("releaseInfo", it.text("release_info")).put("imdbRating", it.text("imdb_rating")))
            }
        Os.store[Prefs.nuvioLibrary] = out.toString()
    }

    private fun progress(index: Int) {
        val rows = (parse(rpc("sync_pull_watch_progress", JSONObject().put("p_profile_id", index).put("p_limit", 120))) as? JSONArray).objects()
        History.put(rows.filter { it.optLong("duration") > 1 }.sortedByDescending { it.optLong("last_watched") }.distinctBy { it.text("content_id") }.map {
            JSONObject().put("content", it.text("content_id")).put("type", it.text("content_type").let { t -> if (t == "tv") "series" else t }).put("video", it.text("video_id").ifEmpty { it.text("content_id") })
                .put("at", it.optLong("last_watched")).put("ms", it.optLong("position")).put("duration", it.optLong("duration")).also { o ->
                    if (!it.isNull("season") && !it.isNull("episode")) o.put("season", it.optInt("season")).put("number", it.optInt("episode"))
                }
        })
        // Names and pictures for the first shelf; the rest is looked up when it gets there.
        History.put(History.open().take(14).filter { !it.named }.mapNotNull { e ->
            runCatching { Cinema.details(e.title) }.getOrNull()?.takeIf { it.name.isNotEmpty() }?.let { e.o.put("title", it.json()) }
        })
    }

    /** Tells the account where something was left. What cannot be sent now is sent with the next sync. */
    fun report(e: History.Entry) {
        if (!linked || Os.store[Prefs.nuvioPerson] == 0 || Accounts.homemade(e.content)) return
        val o = JSONObject().put("content_id", e.content).put("content_type", e.o.text("type")).put("video_id", e.video)
            .put("position", e.ms).put("duration", e.duration).put("last_watched", e.at)
        if (e.season >= 0) o.put("season", e.season).put("episode", e.number)
        o.put("progress_key", if (e.season >= 0) "${e.content}_s${e.season}e${e.number}" else e.content)
        synchronized(this) {
            val left = unsent().filter { it.text("progress_key") != o.text("progress_key") } + o
            Os.store[Prefs.nuvioUnsent] = JSONArray(left.takeLast(60)).toString()
        }
        val profile = pid
        Os.async({ push(profile) }) {}
    }

    private fun unsent() = Os.store[Prefs.nuvioUnsent].let { if (it.isEmpty()) emptyList() else JSONArray(it).objects() }

    private fun push(profile: String) {
        val list = unsent()
        if (list.isEmpty()) return
        rpc("sync_push_watch_progress", JSONObject().put("p_profile_id", Os.store[Prefs.nuvioPerson]).put("p_entries", JSONArray(list)), profile)
        if (profile != pid) return
        val sent = list.map { it.toString() }.toSet()
        synchronized(this) { Os.store[Prefs.nuvioUnsent] = JSONArray(unsent().filter { it.toString() !in sent }).toString() }
    }

    fun library(): List<Title> = Os.store[Prefs.nuvioLibrary].let { if (it.isEmpty()) emptyList() else JSONArray(it).objects().map(::Title) }
}
