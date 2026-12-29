package tv.gen.os.store

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/** Apps confirmed installed by Gen Store, kept locally for the Library shelf. */
object StoreLibrary {
    private const val PREFS = "gen_store_library"
    private const val KEY = "apps"

    fun all(context: Context): List<StoreApp> {
        val text = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
        if (text.isBlank()) return emptyList()
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.mapNotNull { fromJson(it) }
            .distinctBy { it.packageName }
    }

    @Synchronized
    fun record(context: Context, app: StoreApp) {
        if (app.source != StoreSource.FDROID || !app.packageName.matches(GenStore.packageRegex)) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val apps = all(context).toMutableList()
        val index = apps.indexOfFirst { it.packageName == app.packageName }
        // APK URLs, hashes and signers are deliberately not persisted as install authority.
        val saved = app.copy(apk = null)
        if (index >= 0) apps[index] = saved else apps += saved
        val savedJson = JSONArray().apply { apps.forEach { put(toJson(it)) } }
        prefs.edit().putString(KEY, savedJson.toString()).apply()
    }

    internal fun toJson(app: StoreApp): JSONObject = JSONObject()
        .put("id", "fdroid:${app.packageName}")
        .put("name", app.name)
        .put("summary", app.summary)
        .put("source", StoreSource.FDROID.id)
        .put("url", "https://f-droid.org/en/packages/${app.packageName}")
        .put("icon", app.icon)
        .put("featureGraphic", app.featureGraphic)
        .put("tvBanner", app.tvBanner)
        .put("screenshots", JSONArray(app.screenshots))
        .put("license", app.license)
        .put("packageName", app.packageName)
        .put("category", app.category)
        .put("categories", JSONArray(app.categories))
        .put("description", app.description)
        .put("updated", app.updated)
        .put("addedEpochMs", app.addedEpochMs)
        .put("updatedEpochMs", app.updatedEpochMs)

    internal fun fromJson(o: JSONObject): StoreApp? {
        // Old GitHub entries are intentionally not migrated into the F-Droid-only catalogue.
        if (o.optString("source") !in setOf("f-droid", "FDROID", "F_DROID")) return null
        val name = o.optString("name")
        val packageName = o.optString("packageName")
        if (name.isBlank() || !packageName.matches(GenStore.packageRegex)) return null
        val url = "https://f-droid.org/en/packages/$packageName"
        val savedUrl = runCatching { URI(o.optString("url")) }.getOrNull()
        if (savedUrl == null || GenStore.fdroidPackageName(savedUrl) != packageName) return null
        val screenshots = o.optJSONArray("screenshots")?.let { array ->
            (0 until array.length()).mapNotNull { index ->
                array.optString(index).takeIf { it.isNotEmpty() }?.let { GenStore.officialImage(it) }
            }.filter { it.isNotEmpty() }.distinct().take(GenStore.MAX_ARTWORK_ITEMS)
        }.orEmpty()
        val categories = o.optJSONArray("categories")?.let { array ->
            (0 until array.length()).map { array.optString(it).trim() }.filter { it.isNotEmpty() }.distinct().take(32)
        }.orEmpty()
        val category = o.optString("category").ifEmpty { GenStore.categoryFor(categories) }
        return StoreApp(
            id = "fdroid:$packageName",
            name = name,
            summary = o.optString("summary"),
            url = url,
            icon = GenStore.officialImage(o.optString("icon")),
            updated = o.optString("updated"),
            license = o.optString("license"),
            packageName = packageName,
            category = category,
            categories = categories,
            featureGraphic = GenStore.officialImage(o.optString("featureGraphic")),
            tvBanner = GenStore.officialImage(o.optString("tvBanner")),
            screenshots = screenshots,
            description = o.optString("description"),
            addedEpochMs = o.optLong("addedEpochMs"),
            updatedEpochMs = o.optLong("updatedEpochMs"),
        )
    }
}
