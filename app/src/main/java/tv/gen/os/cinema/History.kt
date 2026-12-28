package tv.gen.os.cinema

import org.json.JSONArray
import org.json.JSONObject
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs

/** What is being watched: a film, or one episode of a series. */
class Watch(val title: Title, val episode: Episode?) {
    val id get() = episode?.id ?: title.id
}

/**
 * Where every film and series was left, one entry per title. Belongs to the profile, works without
 * any account and is what a connected Nuvio account is kept in step with.
 */
object History {
    class Entry(val o: JSONObject) {
        val content = o.text("content")
        val video = o.text("video")
        val at = o.optLong("at")
        val ms = o.optLong("ms")
        val duration = o.optLong("duration")
        val season = o.optInt("season", -1)
        val number = o.optInt("number", -1)
        val done get() = duration > 0 && ms > duration * 0.95
        val title get() = Title(o.optJSONObject("title") ?: JSONObject().put("id", content).put("type", o.text("type")))
        val named get() = title.name.isNotEmpty()
        val watch get() = Watch(title, if (season < 0) null else Episode(video, season, number, "", "", ""))
        val part get() = if (duration > 0) (ms.toFloat() / duration).coerceIn(0f, 1f) else 0f
    }

    private const val MOST = 150

    fun all(): List<Entry> = Os.store[Prefs.history].let { if (it.isEmpty()) emptyList() else JSONArray(it).objects().map(::Entry) }

    /** Started but not finished, latest first. */
    fun open(): List<Entry> = all().filter { !it.done && it.ms >= 30_000 }

    @Synchronized
    fun put(entries: List<JSONObject>) {
        val latest = LinkedHashMap<String, JSONObject>()
        for (e in all()) latest[e.content] = e.o
        for (n in entries) {
            val old = latest[n.text("content")]
            if (old != null && old.optLong("at") > n.optLong("at")) continue
            // The account knows ids and times only; names and pictures found earlier stay.
            if (!n.has("title") && old?.has("title") == true) n.put("title", old.getJSONObject("title"))
            latest[n.text("content")] = n
        }
        val out = JSONArray()
        latest.values.sortedByDescending { it.optLong("at") }.take(MOST).forEach { out.put(it) }
        Os.store[Prefs.history] = out.toString()
    }

    fun note(w: Watch, ms: Long, duration: Long) {
        if (duration <= 0 || ms < 30_000) return
        val o = JSONObject().put("content", w.title.id).put("type", w.title.type).put("video", w.id).put("at", System.currentTimeMillis())
            .put("ms", ms).put("duration", duration).put("title", w.title.json())
        w.episode?.let { o.put("season", it.season).put("number", it.number) }
        put(listOf(o))
    }

    fun forget(content: String) {
        val out = JSONArray()
        all().filter { it.content != content }.forEach { out.put(it.o) }
        Os.store[Prefs.history] = out.toString()
    }
}
