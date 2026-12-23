package tv.gen.os.cinema

import android.app.ActivityManager
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** One script of a repository. */
class Script(val repo: Repo, private val o: JSONObject) {
    val id = o.text("id")
    val name = o.text("name").ifEmpty { id }
    val version = o.text("version")
    val description = o.text("description")
    val languages: List<String> = o.optJSONArray("contentLanguage").strings()
    private val types = o.optJSONArray("supportedTypes").strings().ifEmpty { listOf("movie", "tv") }
    private val file = o.text("filename")
    val key = "${repo.url}#$id"
    val url get() = if ("://" in file) file else repo.url.substringBefore('?').substringBeforeLast('/') + "/" + file

    /** Plugins can say where they do not work; everything else is worth a try. */
    val usable = o.optBoolean("enabled", true) && file.isNotEmpty() && "android" !in o.optJSONArray("disabledPlatforms").strings().map { it.lowercase() }
    val on get() = usable && key !in Os.store[Prefs.pluginsOff].split('\n')

    fun suits(type: String) = types.any { it == type || type == "tv" && it in listOf("series", "show", "anime") || type == "movie" && it == "movies" }
}

/** A repository of plugins: an address with a manifest that lists scripts. */
class Repo(val url: String, private val manifest: JSONObject, val from: String = "") {
    val name = manifest.text("name").ifEmpty { android.net.Uri.parse(url).host ?: url }
    val version = manifest.text("version")
    val scripts = manifest.optJSONArray("scrapers").objects().map { Script(this, it) }

    fun json(from: String = this.from): JSONObject = JSONObject().put("url", url).put("from", from).put("manifest", manifest)
}

/**
 * Nuvio's plugins: scripts that look for streams of a film. Gen brings the room they run in and no
 * script of its own; which ones there are is up to the user and their Nuvio account.
 */
object Plugins {
    private val dir by lazy { File(Os.app.filesDir, "plugins").apply { mkdirs() } }

    /** Weak TVs run two scripts at a time, others four. Threads end when nobody needs them. */
    private val small by lazy { (Os.app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).let { it.isLowRamDevice || it.memoryClass < 160 } }
    private val pool by lazy {
        val n = if (small) 2 else 4
        ThreadPoolExecutor(n, n, 10, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
            Thread(null, {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                r.run()
            }, "plugin", 2L shl 20).apply { isDaemon = true }
        }.apply { allowCoreThreadTimeOut(true) }
    }

    private var read: Pair<String, List<Repo>>? = null

    fun all(): List<Repo> {
        val raw = Os.store[Prefs.plugins]
        read?.let { if (it.first == raw) return it.second }
        val list = if (raw.isEmpty()) emptyList() else JSONArray(raw).objects().map { Repo(it.getString("url"), it.getJSONObject("manifest"), it.text("from")) }
        read = raw to list
        return list
    }

    private fun save(list: List<Repo>) {
        val a = JSONArray()
        list.distinctBy { it.url }.forEach { a.put(it.json()) }
        Os.store[Prefs.plugins] = a.toString()
    }

    fun normalize(input: String): String {
        val u = input.trim().let { if ("://" in it) it else "https://$it" }
        return if (u.substringBefore('?').endsWith(".json")) u else u.trimEnd('/') + "/manifest.json"
    }

    /** Blocking. */
    fun fetch(input: String): Repo = normalize(input).let { url ->
        val m = JSONObject(Http.get(url))
        if (m.optJSONArray("scrapers") == null) throw IOException("not a plugin repository")
        Repo(url, m)
    }

    fun install(r: Repo) = save(all().filter { it.url != r.url } + r)
    fun remove(r: Repo) = save(all().filter { it.url != r.url })

    /** Puts [list] in place of everything that came from the same account before. */
    fun replace(from: String, list: List<Repo>) = save(list.map { Repo(it.url, it.json().getJSONObject("manifest"), from) } + all().filter { it.from != from })

    fun turn(s: Script, on: Boolean) {
        val off = Os.store[Prefs.pluginsOff].split('\n').filter { it.isNotEmpty() && it != s.key }
        Os.store[Prefs.pluginsOff] = (if (on) off else off + s.key).joinToString("\n")
    }

    /** The scripts that may know [w], which needs its number at TMDB: "movie" or "tv" in their language. */
    fun forType(type: String) = (if (type == "movie") "movie" else "tv").let { t -> all().flatMap { it.scripts }.filter { it.on && it.suits(t) } }

    private fun code(s: Script): String {
        val name = MessageDigest.getInstance("SHA-256").digest("${s.url}@${s.version}".toByteArray()).joinToString("") { "%02x".format(it) }
        val f = File(dir, name)
        if (f.exists()) return f.readText()
        val text = Http.get(s.url)
        val part = File.createTempFile("new", null, dir)
        part.writeText(text)
        part.renameTo(f)
        // Old versions pile up slowly; the newest hundred are kept.
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(100)?.forEach { it.delete() }
        return text
    }

    /** One search over many plugins, which the page that started it can call off. */
    class Search {
        internal val rooms: MutableSet<Room> = ConcurrentHashMap.newKeySet()

        @Volatile internal var off = false

        fun cancel() {
            off = true
            rooms.forEach { it.close() }
        }
    }

    /** Asks every script in [scripts] and hands over each one's streams as soon as they are there. */
    fun search(scripts: List<Script>, w: Watch, found: (Script, List<Source>) -> Unit): Search {
        val search = Search()
        Os.async({ Cinema.tmdb(w.title) }) { r ->
            val id = r.getOrNull()
            scripts.forEach { s ->
                if (id == null) return@forEach found(s, emptyList())
                pool.execute {
                    val list = if (search.off) emptyList() else runCatching { ask(s, w, id, search) }.getOrElse {
                        android.util.Log.i("Gen", "plugin ${s.name}: $it")
                        emptyList()
                    }
                    Os.main.post { if (!search.off) found(s, list) }
                }
            }
        }
        return search
    }

    private fun ask(s: Script, w: Watch, tmdb: String, search: Search): List<Source> {
        val room = Room(s.name, 45)
        search.rooms += room
        try {
            if (search.off) return emptyList()
            val args = JSONObject().put("scraper", s.id).put("tmdbId", tmdb).put("type", if (w.title.type == "movie") "movie" else "tv")
            w.episode?.let { args.put("season", it.season).put("episode", it.number) }
            val from = System.nanoTime()
            return room.run(code(s), args, (if (small) 32 else 64) shl 20).objects().mapNotNull { Source.of(it, s.name) }.also {
                android.util.Log.i("Gen", "plugin ${s.name}: ${it.size} streams in ${(System.nanoTime() - from) / 1_000_000} ms, first ${it.firstOrNull()?.name}")
            }
        } finally {
            search.rooms -= room
        }
    }
}
