package tv.gen.os.store

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Apps confirmed installed by Gen Store, kept locally for the Purchased shelf. */
object StoreLibrary {
    private const val PREFS = "gen_store_library"
    private const val KEY = "apps"

    fun all(context: Context): List<StoreApp> {
        val text = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
        if (text.isBlank()) return emptyList()
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.mapNotNull { fromJson(it) }
            .distinctBy { it.packageName.ifEmpty { it.id } }
    }

    @Synchronized
    fun record(context: Context, app: StoreApp) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val apps = all(context).toMutableList()
        val identity = app.packageName.ifEmpty { app.id }
        val index = apps.indexOfFirst { it.packageName.ifEmpty { it.id } == identity }
        val saved = app.copy(apk = null)
        if (index >= 0) apps[index] = saved else apps += saved
        val savedJson = JSONArray().apply { apps.forEach { put(toJson(it)) } }
        prefs.edit().putString(KEY, savedJson.toString()).apply()
    }

    internal fun toJson(app: StoreApp): JSONObject = JSONObject()
        .put("id", app.id)
        .put("name", app.name)
        .put("summary", app.summary)
        .put("source", app.source.id)
        .put("url", app.url)
        .put("icon", app.icon)
        .put("packageName", app.packageName)
        .put("category", app.category)

    internal fun fromJson(o: JSONObject): StoreApp? {
        val source = when (o.optString("source")) {
            "github", "GITHUB" -> StoreSource.GITHUB
            "f-droid", "FDROID", "F_DROID" -> StoreSource.FDROID
            else -> return null
        }
        val name = o.optString("name")
        val url = o.optString("url")
        if (name.isBlank() || url.isBlank()) return null
        return StoreApp(
            id = o.optString("id").ifEmpty { "$source:$name" },
            name = name,
            summary = o.optString("summary"),
            source = source,
            url = url,
            icon = o.optString("icon"),
            packageName = o.optString("packageName"),
            category = o.optString("category").ifEmpty { "apps" },
        )
    }
}
