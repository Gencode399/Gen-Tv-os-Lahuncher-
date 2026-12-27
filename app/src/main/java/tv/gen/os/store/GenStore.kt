package tv.gen.os.store

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import tv.gen.os.cinema.Http
import java.io.IOException
import java.net.URI
import java.net.URLEncoder

/** The two public catalogues Gen Store can read. */
enum class StoreSource(val id: String, val label: String) {
    GITHUB("github", "GitHub"),
    FDROID("f-droid", "F-Droid"),
}

/** An APK advertised by an official project, never an arbitrary download link. */
data class StoreApk(
    val url: String,
    val sha256: String = "",
    val size: Long = 0,
    val versionName: String = "",
    val fileName: String = "",
    val signer: String = "",
)

/** One Android application in Gen's catalogue. */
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
    val category: String = "apps",
    val android: Boolean = true,
    val apk: StoreApk? = null,
) {
    val releasesUrl: String? get() = if (source == StoreSource.GITHUB) "${url.trimEnd('/')}/releases" else null
    val installable: Boolean get() = apk != null
}

/**
 * Gen's bounded Android application catalogue. Network calls are blocking and must be made through
 * [tv.gen.os.core.Os.async]. APK metadata is resolved only when a detail page asks for it.
 */
object GenStore {
    const val MAX_RESULTS = 24
    const val MAX_APK_BYTES = 200L * 1024 * 1024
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
        StoreApp("github:termux/termux-app", "Termux", "A terminal emulator and Linux environment for Android", StoreSource.GITHUB,
            "https://github.com/termux/termux-app", language = "Kotlin"),
        StoreApp("github:obsidianmd/obsidian-releases", "Obsidian", "A private, local-first knowledge base", StoreSource.GITHUB,
            "https://github.com/obsidianmd/obsidian-releases", language = "TypeScript"),
        StoreApp("github:bitwarden/clients", "Bitwarden", "Open-source password management clients", StoreSource.GITHUB,
            "https://github.com/bitwarden/clients", language = "TypeScript"),
    )

    fun featured(source: StoreSource? = null, category: String = "discover"): List<StoreApp> = curated
        .filter { source == null || it.source == source }
        .filter { category == "discover" || category == "apps" || it.category == category }
        .distinctBy { it.name.lowercase() }
        .take(MAX_RESULTS)

    /** Search both public catalogues, keeping a partial result when only one service is available. */
    fun search(query: String = "", source: StoreSource? = null, category: String = "discover"): List<StoreApp> {
        val sources: List<StoreSource> = if (source == null) StoreSource.values().toList() else listOf(source)
        val found = ArrayList<StoreApp>()
        val errors = ArrayList<Exception>()
        val categoryQuery = when (category) {
            "games" -> "game"
            "arcade" -> "arcade game"
            "apps" -> "android"
            else -> ""
        }
        val effectiveQuery = listOf(query.trim(), categoryQuery).filter { it.isNotEmpty() }.joinToString(" ")
        sources.forEach { kind ->
            try {
                found += when (kind) {
                    StoreSource.GITHUB -> github(effectiveQuery)
                    StoreSource.FDROID -> fDroid(effectiveQuery)
                }
            } catch (e: Exception) {
                errors += e
            }
        }
        if (found.isEmpty() && errors.size == sources.size) throw IOException(errors.firstOrNull()?.message ?: "catalogue unavailable")
        return found.distinctBy { it.id }.take(MAX_RESULTS)
    }

    /** Resolve an installable package only for the detail screen, keeping catalogue searches bounded. */
    fun resolveApk(context: Context, app: StoreApp): StoreApp {
        if (app.apk != null) return app
        return when (app.source) {
            StoreSource.GITHUB -> app.copy(apk = githubApk(app))
            StoreSource.FDROID -> app.copy(apk = fDroidApk(context, app))
        }
    }

    private fun github(query: String): List<StoreApp> {
        val q = when {
            query.isBlank() -> "android"
            "android" in query.lowercase() -> query
            else -> "$query android"
        }
        val qualifiers = "$q in:name,description,readme stars:>50 fork:false archived:false"
        val ask = "q=${encode(qualifiers)}&sort=stars&order=desc&per_page=$PAGE"
        val text = Http.send("GET", "https://api.github.com/search/repositories?$ask",
            mapOf("Accept" to "application/vnd.github+json", "X-GitHub-Api-Version" to "2022-11-28"), null)
        return parseGithub(text).filter { it.android }
    }

    private fun fDroid(query: String): List<StoreApp> {
        val q = if (query.isBlank()) "android" else query
        return parseFdroid(Http.get("https://search.f-droid.org/api/search_apps?q=${encode(q)}"))
    }

    private fun githubApk(app: StoreApp): StoreApk? {
        val fullName = githubFullName(app.url) ?: return null
        val text = Http.send("GET", "https://api.github.com/repos/$fullName/releases/latest",
            mapOf("Accept" to "application/vnd.github+json", "X-GitHub-Api-Version" to "2022-11-28"), null)
        return parseGithubReleaseApk(text, app.url)
    }

    /** Select only an official GitHub APK asset with a usable size and SHA-256 digest. */
    internal fun parseGithubReleaseApk(text: String, repoUrl: String): StoreApk? {
        val root = JSONObject(text)
        if (root.optBoolean("draft") || root.optBoolean("prerelease")) return null
        val fullName = githubFullName(repoUrl) ?: return null
        val assets = root.optJSONArray("assets") ?: return null
        val out = ArrayList<StoreApk>()
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val fileName = asset.text("name")
            if (!fileName.lowercase().endsWith(".apk")) continue
            val url = asset.text("browser_download_url")
            if (!officialGithubApk(fullName, url)) continue
            val size = asset.optLong("size")
            if (size <= 0 || size > MAX_APK_BYTES) continue
            val digest = asset.text("digest")
            val sha256 = if (digest.startsWith("sha256:")) digest.removePrefix("sha256:").lowercase() else ""
            if (!sha256.matches(Regex("[0-9a-f]{64}"))) continue
            out += StoreApk(url, sha256, size, root.text("tag_name"), fileName)
        }
        return out.distinctBy { it.sha256 }.firstOrNull()
    }

    /** Read the official F-Droid package page; the downloaded APK is checked again by StoreInstaller. */
    private fun fDroidApk(context: Context, app: StoreApp): StoreApk? {
        val packageName = app.packageName
        if (!packageName.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))) return null
        val metadata = runCatching {
            JSONObject(Http.get("https://f-droid.org/api/v1/packages/${encode(packageName)}"))
        }.getOrNull()
        val suggested = metadata?.optLong("suggestedVersionCode") ?: 0L
        val versionName = metadata?.optJSONArray("packages")?.let { versions ->
            (0 until versions.length()).mapNotNull { versions.optJSONObject(it) }
                .firstOrNull { it.optLong("versionCode") == suggested }?.optString("versionName").orEmpty()
        }.orEmpty()
        val pageUri = runCatching { URI(app.url) }.getOrNull() ?: return null
        if (fdroidPackageName(pageUri) != packageName) return null
        val page = Http.get(pageUri.toString())
        val candidates = fdroidApkLinks(page, pageUri.toString(), packageName)
        val selected = candidates.firstOrNull {
            suggested > 0 && it.fileName.contains("_${suggested}.apk", ignoreCase = true)
        } ?: candidates.firstOrNull {
            suggested > 0 && it.fileName.contains("_${suggested}_", ignoreCase = true)
        } ?: candidates.firstOrNull { it.fileName.contains(packageName, ignoreCase = true) } ?: return null
        val signer = StoreSecurity.fdroidSigner(context, packageName)
        return selected.copy(sha256 = "", versionName = versionName, signer = signer)
    }

    internal fun fdroidApkLinks(page: String, base: String, packageName: String): List<StoreApk> {
        val link = Regex("""(?i)(?:https://f-droid\.org)?/repo/[^<>"\s]+?\.apk""")
        val out = ArrayList<StoreApk>()
        link.findAll(page).forEach { match ->
            val raw = match.value.replace("&amp;", "&")
            val uri = runCatching { URI(base).resolve(raw) }.getOrNull() ?: return@forEach
            if (!officialFdroidApk(uri)) return@forEach
            val fileName = uri.path.substringAfterLast('/')
            // Repo files are named <application id>_<version code>.apk. Do not follow a
            // similarly named asset belonging to another package.
            if (!fileName.startsWith("${packageName}_", ignoreCase = true)) return@forEach
            out += StoreApk(uri.toString(), fileName = fileName)
        }
        return out.distinctBy { it.url }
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
            val topics = o.optJSONArray("topics")?.let { array ->
                (0 until array.length()).map { array.optString(it).lowercase() }
            }.orEmpty()
            val description = o.text("description")
            out += StoreApp(
                id = "github:${o.optLong("id")}",
                name = name,
                summary = description.ifEmpty { fullName },
                source = StoreSource.GITHUB,
                url = url,
                icon = officialImage(o.optJSONObject("owner")?.text("avatar_url").orEmpty()),
                stars = o.optInt("stargazers_count"),
                updated = o.text("updated_at").take(10),
                language = o.text("language"),
                license = o.optJSONObject("license")?.text("spdx_id").orEmpty(),
                category = categoryFor(listOf(name, description, topics.joinToString(" ")).joinToString(" ")),
                android = androidRepository(o, topics, description),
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
            val uri = runCatching { URI(url) }.getOrNull() ?: continue
            val packageName = fdroidPackageName(uri) ?: continue
            val name = o.text("name").ifEmpty { packageName }
            val summary = o.text("summary")
            val categories = o.optJSONArray("categories")?.let { array ->
                (0 until array.length()).map { array.optString(it).lowercase() }
            }.orEmpty()
            val category = when {
                categories.any { "arcade" in it } -> "arcade"
                categories.any { "game" in it } || "game" in "$name $summary".lowercase() -> "games"
                else -> "apps"
            }
            out += StoreApp(
                id = "fdroid:$packageName",
                name = name,
                summary = summary.ifEmpty { packageName },
                source = StoreSource.FDROID,
                url = url,
                icon = officialImage(o.text("icon")),
                packageName = packageName,
                category = category,
            )
        }
        return out
    }

    private fun androidRepository(o: JSONObject, topics: List<String>, description: String): Boolean {
        if (topics.any { "android" in it }) return true
        val text = listOf(o.text("name"), description, o.text("homepage"), o.text("language"), topics.joinToString(" "))
            .joinToString(" ").lowercase()
        return "android" in text || "apk" in text
    }

    private fun categoryFor(text: String): String {
        val value = text.lowercase()
        return when {
            "arcade" in value -> "arcade"
            "game" in value || "games" in value -> "games"
            else -> "apps"
        }
    }

    private fun officialGithub(fullName: String, url: String): Boolean {
        if (!fullName.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) return false
        return url == "https://github.com/$fullName" || url == "https://github.com/$fullName/"
    }

    private fun githubFullName(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.host != "github.com" || uri.userInfo != null ||
            (uri.port != -1 && uri.port != 443)) return null
        val parts = uri.path.trim('/').split('/')
        if (parts.size != 2 || !parts[0].matches(Regex("[A-Za-z0-9_.-]+")) ||
            !parts[1].matches(Regex("[A-Za-z0-9_.-]+"))) return null
        return parts.joinToString("/")
    }

    private fun officialGithubApk(fullName: String, url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        return uri.scheme == "https" && uri.host == "github.com" && uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443) && uri.path.startsWith("/$fullName/releases/download/") &&
            uri.path.lowercase().endsWith(".apk")
    }

    private fun fdroidPackageName(uri: URI): String? {
        if (uri.scheme != "https" || uri.host != "f-droid.org" || uri.userInfo != null ||
            (uri.port != -1 && uri.port != 443)) return null
        val parts = uri.path.trim('/').split('/')
        val marker = parts.indexOf("packages")
        if (marker !in 0..1 || marker != parts.lastIndex - 1) return null
        val packageName = parts.last()
        return packageName.takeIf { it.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")) }
    }

    private fun officialFdroidApk(uri: URI): Boolean =
        uri.scheme == "https" && uri.host == "f-droid.org" && uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443) && uri.path.startsWith("/repo/") && uri.path.lowercase().endsWith(".apk")

    /** Search responses can contain artwork mirrors; only HTTPS images are ever requested. */
    private fun officialImage(value: String): String {
        if (value.length > 2048 || !value.startsWith("https://")) return ""
        val uri = runCatching { URI(value) }.getOrNull() ?: return ""
        return if (uri.host.isNullOrEmpty() || uri.userInfo != null) "" else value
    }

    private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}

/** Opens only an official HTTP(S) project page. APK installation lives in [StoreInstaller]. */
object StoreLinks {
    fun open(context: Context, url: String): Boolean {
        if (url.length > 2048) return false
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val host = uri.host
        if (uri.scheme != "https" || uri.userInfo != null || (uri.port != -1 && uri.port != 443) ||
            (host != "github.com" && host != "f-droid.org")) return false
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, uri)
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
