package tv.gen.os.store

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import tv.gen.os.cinema.Http
import java.io.IOException
import java.net.URLEncoder

/** The two catalogues Gen Store can read. Installing an app is deliberately not part of this model. */
enum class StoreSource(val id: String, val label: String) {
    GITHUB("github", "GitHub"),
    FDROID("f-droid", "F-Droid"),
}

/** One catalog entry. [url] is always the project's official public page, never a package download. */
data class StoreApp(
    val id: String,
    val name: String,
    val summary: String,
    val source: StoreSource,
    val url: String,
    val icon: String = "",
    val stars: Int = 0,
    val updated: String = "",
    val language: String = "",
    val license: String = "",
    val packageName: String = "",
) {
    /** GitHub releases are useful without ever handing Gen an APK URL. */
    val releasesUrl: String? get() = if (source == StoreSource.GITHUB) "${url.trimEnd('/')}/releases" else null
}

/**
 * Gen's small, original app catalogue. The network API is blocking and must be called through
 * [tv.gen.os.core.Os.async]. Results are capped before they reach a screen; no APK is fetched.
 */
object GenStore {
    const val MAX_RESULTS = 24
    private const val PAGE = 12

    /** A useful offline starting point; live results replace it when a catalogue answers. */
    private val curated = listOf(
        StoreApp("fdroid:org.fdroid.fdroid", "F-Droid", "The app store that respects freedom and privacy", StoreSource.FDROID,
            "https://f-droid.org/en/packages/org.fdroid.fdroid", packageName = "org.fdroid.fdroid"),
        StoreApp("github:organicmaps/organicmaps", "Organic Maps", "Offline maps based on OpenStreetMap data", StoreSource.GITHUB,
            "https://github.com/organicmaps/organicmaps", language = "Kotlin"),
        StoreApp("fdroid:app.fossify.gallery", "Simple Gallery", "A private, open-source photo gallery", StoreSource.FDROID,
            "https://f-droid.org/en/packages/app.fossify.gallery", packageName = "app.fossify.gallery"),
        StoreApp("github:TeamNewPipe/NewPipe", "NewPipe", "A lightweight media player for the open web", StoreSource.GITHUB,
            "https://github.com/TeamNewPipe/NewPipe", language = "Java"),
        StoreApp("fdroid:net.osmand.plus", "OsmAnd", "Offline maps and navigation from OpenStreetMap", StoreSource.FDROID,
            "https://f-droid.org/en/packages/net.osmand.plus", packageName = "net.osmand.plus"),
        StoreApp("github:osmandapp/Osmand", "OsmAnd", "Offline maps and navigation from OpenStreetMap", StoreSource.GITHUB,
            "https://github.com/osmandapp/Osmand", language = "Java"),
        StoreApp("fdroid:com.termux", "Termux", "A terminal emulator and Linux environment for Android", StoreSource.FDROID,
            "https://f-droid.org/en/packages/com.termux", packageName = "com.termux"),
        StoreApp("github:termux/termux-app", "Termux", "A terminal emulator and Linux environment for Android", StoreSource.GITHUB,
            "https://github.com/termux/termux-app", language = "Kotlin"),
        StoreApp("github:obsidianmd/obsidian-releases", "Obsidian", "A private, local-first knowledge base", StoreSource.GITHUB,
            "https://github.com/obsidianmd/obsidian-releases", language = "TypeScript"),
        StoreApp("github:bitwarden/clients", "Bitwarden", "Open-source password management clients", StoreSource.GITHUB,
            "https://github.com/bitwarden/clients", language = "TypeScript"),
    )

    fun featured(source: StoreSource? = null): List<StoreApp> = curated
        .filter { source == null || it.source == source }
        .distinctBy { it.id }
        .take(MAX_RESULTS)

    /** Search both public catalogues, keeping a partial result when only one service is available. */
    fun search(query: String = "", source: StoreSource? = null): List<StoreApp> {
        val sources: List<StoreSource> = if (source == null) StoreSource.values().toList() else listOf(source)
        val found = ArrayList<StoreApp>()
        val errors = ArrayList<Exception>()
        sources.forEach { kind ->
            try {
                found += when (kind) {
                    StoreSource.GITHUB -> github(query)
                    StoreSource.FDROID -> fDroid(query)
                }
            } catch (e: Exception) {
                errors += e
            }
        }
        if (found.isEmpty() && errors.size == sources.size) throw IOException(errors.firstOrNull()?.message ?: "catalogue unavailable")
        return found.distinctBy { it.id }.take(MAX_RESULTS)
    }

    private fun github(query: String): List<StoreApp> {
        val q = if (query.isBlank()) "android" else "$query android"
        val ask = "q=${encode("$q in:name,description,readme stars:>50 fork:false archived:false")}&sort=stars&order=desc&per_page=$PAGE"
        val text = Http.send("GET", "https://api.github.com/search/repositories?$ask",
            mapOf("Accept" to "application/vnd.github+json", "X-GitHub-Api-Version" to "2022-11-28"), null)
        return parseGithub(text)
    }

    private fun fDroid(query: String): List<StoreApp> {
        val q = if (query.isBlank()) "android" else query
        return parseFdroid(Http.get("https://search.f-droid.org/api/search_apps?q=${encode(q)}"))
    }

    internal fun parseGithub(text: String): List<StoreApp> {
        val root = JSONObject(text)
        val items = root.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<StoreApp>()
        for (i in 0 until items.length().coerceAtMost(PAGE)) {
            val o = items.optJSONObject(i) ?: continue
            if (o.optBoolean("private") || o.optBoolean("fork") || o.optBoolean("archived")) continue
            val fullName = o.text("full_name")
            val url = o.text("html_url")
            if (!officialGithub(fullName, url)) continue
            val name = o.text("name").ifEmpty { fullName.substringAfterLast('/') }
            if (name.isEmpty()) continue
            out += StoreApp(
                id = "github:${o.optLong("id")}",
                name = name,
                summary = o.text("description").ifEmpty { fullName },
                source = StoreSource.GITHUB,
                url = url,
                icon = officialImage(o.optJSONObject("owner")?.text("avatar_url").orEmpty()),
                stars = o.optInt("stargazers_count"),
                updated = o.text("updated_at").take(10),
                language = o.text("language"),
                license = o.optJSONObject("license")?.text("spdx_id").orEmpty(),
            )
        }
        return out
    }

    internal fun parseFdroid(text: String): List<StoreApp> {
        val root = JSONObject(text)
        val apps = root.optJSONArray("apps") ?: return emptyList()
        val out = ArrayList<StoreApp>()
        for (i in 0 until apps.length().coerceAtMost(PAGE)) {
            val o = apps.optJSONObject(i) ?: continue
            val url = o.text("url")
            if (!url.startsWith("https://f-droid.org/") || !url.contains("/packages/")) continue
            val packageName = url.substringAfter("/packages/").substringBefore('/').substringBefore('?')
            if (!packageName.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))) continue
            val name = o.text("name").ifEmpty { packageName }
            out += StoreApp(
                id = "fdroid:$packageName",
                name = name,
                summary = o.text("summary").ifEmpty { packageName },
                source = StoreSource.FDROID,
                url = url,
                icon = officialImage(o.text("icon")),
                packageName = packageName,
            )
        }
        return out
    }

    private fun officialGithub(fullName: String, url: String): Boolean {
        if (!fullName.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) return false
        return url == "https://github.com/$fullName" || url == "https://github.com/$fullName/"
    }

    /** Search responses can contain artwork mirrors; only HTTPS images are ever requested. */
    private fun officialImage(value: String): String = value.take(2048).takeIf { it.startsWith("https://") }.orEmpty()

    private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key).orEmpty()

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}

/** Opens only an official HTTP(S) project page. There is intentionally no install intent here. */
object StoreLinks {
    fun open(context: Context, url: String): Boolean {
        if (url.length > 2048) return false
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val host = uri.host
        if (uri.scheme != "https" || (host != "github.com" && host != "f-droid.org")) return false
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, uri)
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
