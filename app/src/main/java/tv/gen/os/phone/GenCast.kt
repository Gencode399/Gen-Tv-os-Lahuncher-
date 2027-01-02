package tv.gen.os.phone

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import tv.gen.os.R
import tv.gen.os.core.Os

/**
 * Gen Cast: the phone hands the film it is playing to the paired TV, and the TV's own
 * cinema plays it. The pair channel is the QR-paired, token-protected CompanionService
 * link; nothing leaves the local network and nothing is streamed through us.
 */
object GenCast {
    /** Whether a TV is paired right now. */
    val paired get() = PhoneLink.tv != null

    /**
     * Sends [url] to the TV. [done] returns true when the TV accepted the film; it runs
     * on the main thread. The phone is told, not forced — the user stays in charge.
     */
    fun send(ui: Context, url: String, name: String, done: (Boolean) -> Unit) {
        val target = PhoneLink.tv
        if (target == null) {
            android.widget.Toast.makeText(ui, ui.getString(R.string.phone_cast_needed), android.widget.Toast.LENGTH_SHORT).show()
            done(false)
            return
        }
        Os.async({
            PhoneLink.request(target, "POST", "/gen/play",
                JSONObject().put("url", url).put("title", name.take(200)))
        }) { result ->
            if (result.isSuccess) remember(ui, name.take(200), url)
            done(result.isSuccess)
        }
    }

    // The recent casts, newest first — exactly what the Gen Cast place offers to send again.

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("gen-cast", Context.MODE_PRIVATE)

    fun remember(ctx: Context, title: String, url: String) {
        if (url.isEmpty()) return
        runCatching {
            val kept = recent(ctx).filter { it.second != url }.take(7)
            val a = JSONArray()
            a.put(JSONObject().put("t", title).put("u", url))
            kept.forEach { (t, u) -> a.put(JSONObject().put("t", t).put("u", u)) }
            prefs(ctx).edit().putString("recent", a.toString()).apply()
        }
    }

    /** The films sent to a TV lately, newest first, as title to URL pairs. */
    fun recent(ctx: Context): List<Pair<String, String>> = runCatching {
        val a = JSONArray(prefs(ctx).getString("recent", "[]") ?: "[]")
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            o.optString("t") to o.optString("u")
        }.filter { it.second.isNotEmpty() }
    }.getOrDefault(emptyList())

    fun forget(ctx: Context) {
        prefs(ctx).edit().remove("recent").apply()
    }
}
