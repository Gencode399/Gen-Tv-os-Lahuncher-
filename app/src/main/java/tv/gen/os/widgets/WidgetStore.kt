package tv.gen.os.widgets

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import java.io.File
import java.util.UUID

/**
 * One Home Screen widget, as data. Everything a widget is comes from this list of harmless
 * fields — a kind, some texts, an image, optionally a JSON address whose values it shows —
 * so a widget made by the AI renders through the exact same code as a built-in one, and a
 * widget the phone makes can travel to the TV as plain JSON.
 */
data class WidgetSpec(
    val id: String,
    val kind: String,
    val title: String = "",
    val subtitle: String = "",
    val accent: String = "",
    val imageUrl: String = "",
    val imageFile: String = "",
    val images: List<String> = emptyList(),
    val dataUrl: String = "",
    val dataHeader: String = "",
    val valuePath: String = "",
    val labelPath: String = "",
    val city: String = "",
    val lat: Double = 0.0,
    val lon: Double = 0.0,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("kind", kind)
        .put("title", title.take(200)).put("subtitle", subtitle.take(600))
        .put("accent", accent.take(16))
        .put("imageUrl", imageUrl.take(4096)).put("imageFile", imageFile.take(128))
        .put("images", JSONArray(images.take(12).map { it.take(4096) }))
        .put("dataUrl", dataUrl.take(4096)).put("dataHeader", dataHeader.take(300))
        .put("valuePath", valuePath.take(200)).put("labelPath", labelPath.take(200))
        .put("city", city.take(80)).put("lat", lat).put("lon", lon)

    fun kindLabel(): String = when (kind) {
        "weather" -> "Weather"
        "continue" -> "Continue"
        "photos" -> "Photos"
        "rss" -> "News"
        "stat" -> "System"
        "clock" -> "Clock"
        else -> "AI"
    }

    companion object {
        val KINDS = setOf("clock", "weather", "continue", "photos", "rss", "stat", "ai")

        fun freshId(): String = UUID.randomUUID().toString().take(16)

        fun fromJson(o: JSONObject): WidgetSpec? {
            val kind = o.optString("kind")
            if (kind !in KINDS) return null
            val id = o.optString("id").ifEmpty { freshId() }
            val imgs = o.optJSONArray("images")
            return WidgetSpec(
                id = id.take(64), kind = kind,
                title = o.optString("title").take(200),
                subtitle = o.optString("subtitle").take(600),
                accent = o.optString("accent").take(16),
                imageUrl = o.optString("imageUrl").take(4096),
                imageFile = o.optString("imageFile").take(128),
                images = if (imgs == null) emptyList() else (0 until minOf(imgs.length(), 12)).map { imgs.optString(it).take(4096) },
                dataUrl = o.optString("dataUrl").take(4096),
                dataHeader = o.optString("dataHeader").take(300),
                valuePath = o.optString("valuePath").take(200),
                labelPath = o.optString("labelPath").take(200),
                city = o.optString("city").take(80),
                lat = o.optDouble("lat"), lon = o.optDouble("lon"),
            )
        }

        /** One value out of parsed JSON by a dotted path; array steps may be indices ("items.0.price"). */
        fun bindPath(root: Any?, path: String): String {
            if (path.isBlank()) return ""
            var cur: Any? = root
            for (step in path.split('.')) {
                if (step.isEmpty()) continue
                cur = when (cur) {
                    is JSONObject -> cur.opt(step)
                    is JSONArray -> step.toIntOrNull()?.let { cur.opt(it) }
                    else -> null
                } ?: return ""
            }
            return when (cur) {
                is String -> cur
                is Number, is Boolean -> cur.toString()
                else -> ""
            }
        }
    }
}

/** The device's widgets: one JSON array in the shared preferences, capped and sanitised at the door. */
object WidgetStore {
    const val MAX = 12

    fun all(): List<WidgetSpec> = runCatching {
        val a = JSONArray(Os.store[Prefs.widgets])
        (0 until a.length()).mapNotNull { WidgetSpec.fromJson(a.optJSONObject(it) ?: JSONObject()) }.take(MAX)
    }.getOrDefault(emptyList())

    fun save(list: List<WidgetSpec>) {
        val a = JSONArray()
        list.take(MAX).forEach { a.put(it.toJson()) }
        Os.store[Prefs.widgets] = a.toString()
    }

    fun add(spec: WidgetSpec) = save(all().filter { it.id != spec.id } + spec)

    fun remove(id: String) = save(all().filter { it.id != id })

    /** Where widget images live (AI-made widgets carry the picture they were made from). */
    fun dir(ctx: Context): File = File(ctx.applicationContext.filesDir, "widgets").apply { mkdirs() }

    fun imageFile(ctx: Context, id: String): File = File(dir(ctx), "$id.img")
}
