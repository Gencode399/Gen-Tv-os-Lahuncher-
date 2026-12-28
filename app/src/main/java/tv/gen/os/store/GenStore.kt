package tv.gen.os.store

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Locale

/** Gen Store deliberately has one catalogue and one download origin. */
enum class StoreSource(val id: String, val label: String) {
    FDROID("f-droid", "F-Droid"),
}

/** An APK and its signed F-Droid index-v2 file/manifest metadata. */
data class StoreApk(
    val url: String,
    val sha256: String = "",
    val size: Long = 0,
    val versionName: String = "",
    val versionCode: Long = 0,
    val fileName: String = "",
    val signer: String = "",
    val addedEpochMs: Long = 0,
    val minSdkVersion: Int = 0,
    val maxSdkVersion: Int = Int.MAX_VALUE,
    val targetSdkVersion: Int = 0,
    val abis: List<String> = emptyList(),
    val releaseChannels: List<String> = emptyList(),
    val knownVulnerability: Boolean = false,
)

/** One Android application and the localized metadata published in F-Droid's signed index. */
data class StoreApp(
    val id: String,
    val name: String,
    val summary: String,
    val source: StoreSource = StoreSource.FDROID,
    val url: String,
    val icon: String = "",
    val updated: String = "",
    val language: String = "",
    val license: String = "",
    val packageName: String = "",
    val category: String = "apps",
    val categories: List<String> = emptyList(),
    val featureGraphic: String = "",
    val tvBanner: String = "",
    val screenshots: List<String> = emptyList(),
    val description: String = "",
    val addedEpochMs: Long = 0,
    val updatedEpochMs: Long = 0,
    val apk: StoreApk? = null,
) {
    val installable: Boolean
        get() = apk?.let {
            !it.knownVulnerability && it.url.isNotEmpty() && it.versionCode > 0 && it.size > 0 &&
                it.sha256.matches(Regex("[0-9a-fA-F]{64}")) &&
                it.signer.matches(Regex("[0-9a-fA-F]{64}"))
        } == true
}

/** Local, deterministic queries over the verified F-Droid catalog snapshot. */
object GenStore {
    const val MAX_RESULTS = 24
    const val MAX_APK_BYTES = 200L * 1024 * 1024
    internal const val MAX_ARTWORK_ITEMS = 12
    internal val packageRegex = Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")

    fun featured(
        context: Context,
        category: String = "discover",
        month: YearMonth = YearMonth.now(),
        force: Boolean = false,
    ): List<StoreApp> = search(context, "", category, month, force)

    /** Search is local to the signed F-Droid snapshot; there is no recommendation or search server. */
    fun search(
        context: Context,
        query: String = "",
        category: String = "discover",
        month: YearMonth = YearMonth.now(),
        force: Boolean = false,
    ): List<StoreApp> {
        val apps = FdroidCatalog.apps(context, force)
        if (query.isBlank() && category == "discover") return monthlyOrder(month, apps).take(MAX_RESULTS)
        return localSearch(apps, query, category, month).take(MAX_RESULTS)
    }

    internal fun monthly(context: Context, month: YearMonth, force: Boolean = false): List<StoreApp> =
        monthlyOrder(month, FdroidCatalog.apps(context, force)).take(MAX_RESULTS)

    /** Resolve the selected signed-index APK and cross-check its signer with signer-index.jar. */
    fun resolveApk(context: Context, app: StoreApp): StoreApp = FdroidCatalog.resolve(context, app)

    /**
     * Month/category affinity is deterministic, while freshness and metadata quality come from
     * F-Droid. The package hash is only a final tie-breaker, never a hand-picked monthly list.
     */
    internal fun monthlyOrder(month: YearMonth, apps: List<StoreApp>): List<StoreApp> =
        apps.distinctBy { it.id }.sortedWith(
            compareByDescending<StoreApp> { monthlyScore(month, it) }
                .thenBy { monthlyTieBreak(month, it.id) }
                .thenBy { it.name.lowercase(Locale.ROOT) }
                .thenBy { it.id },
        )

    internal fun monthlyScore(month: YearMonth, app: StoreApp): Long {
        val key = month.toString()
        val categoryAffinity = app.categories
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .maxOfOrNull { category -> (hash64("$key|category|$category") and Long.MAX_VALUE) % 1_000L }
            ?: 0L
        val freshness = freshnessScore(month, app.updatedEpochMs)
        val metadata = listOf(app.name, app.summary, app.description, app.icon, app.featureGraphic)
            .count { it.isNotBlank() }
            .let { it * 999L / 5L }
        // Recommend what this device can actually install first. Within that group, category
        // affinity leads, but a fresh app can overtake an adjacent category score.
        val compatibility = if (app.installable) 10_000_000_000L else 0L
        return compatibility + categoryAffinity * 1_000_000L + freshness * 500L + metadata
    }

    private fun freshnessScore(month: YearMonth, updatedEpochMs: Long): Long {
        if (updatedEpochMs <= 0) return 0L
        val end = month.atEndOfMonth().atTime(23, 59, 59).toInstant(ZoneOffset.UTC).toEpochMilli()
        val ageDays = ((end - updatedEpochMs).coerceAtLeast(0L)) / 86_400_000L
        // Linear ten-year decay, bounded so old and future-dated metadata cannot overflow a score.
        return (10_000L - (ageDays * 10_000L / 3_650L).coerceIn(0L, 10_000L)).coerceIn(0L, 10_000L)
    }

    private fun monthlyTieBreak(month: YearMonth, id: String): Long = hash64("${month}|package|$id")

    private fun hash64(value: String): Long {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        var result = 0L
        for (i in 0 until 8) result = (result shl 8) or (digest[i].toLong() and 0xff)
        return result
    }

    internal fun localSearch(
        apps: List<StoreApp>,
        query: String,
        category: String,
        month: YearMonth = YearMonth.now(),
    ): List<StoreApp> {
        val q = query.trim().lowercase(Locale.ROOT)
        val filtered = apps.asSequence().filter { matchesCategory(it, category) }.filter { app ->
            q.isEmpty() || listOf(app.name, app.summary, app.description, app.packageName, app.categories.joinToString(" "))
                .any { it.lowercase(Locale.ROOT).contains(q) }
        }.toList()
        if (q.isEmpty() && category == "discover") return monthlyOrder(month, filtered)
        return filtered.sortedWith(
            compareByDescending<StoreApp> { relevance(it, q) }
                .thenByDescending { it.updatedEpochMs }
                .thenBy { it.name.lowercase(Locale.ROOT) }
                .thenBy { it.id },
        )
    }

    private fun relevance(app: StoreApp, query: String): Int {
        if (query.isEmpty()) return 0
        val name = app.name.lowercase(Locale.ROOT)
        val packageName = app.packageName.lowercase(Locale.ROOT)
        return when {
            name == query || packageName == query -> 100
            name.startsWith(query) -> 80
            name.contains(query) -> 60
            app.categories.any { it.lowercase(Locale.ROOT).contains(query) } -> 40
            app.summary.lowercase(Locale.ROOT).contains(query) -> 20
            else -> 0
        }
    }

    internal fun matchesCategory(app: StoreApp, category: String): Boolean {
        val categories = app.categories.map { it.lowercase(Locale.ROOT) }
        return when (category) {
            "discover" -> true
            "apps" -> app.category == "apps" && categories.none { "game" in it }
            "games" -> app.category == "games" || categories.any { "game" in it }
            "arcade" -> app.category == "arcade" || categories.any { "arcade" in it }
            else -> categories.any { it == category.lowercase(Locale.ROOT) }
        }
    }

    internal fun categoryFor(categories: List<String>): String {
        val values = categories.map { it.lowercase(Locale.ROOT) }
        return when {
            values.any { "arcade" in it } -> "arcade"
            values.any { "game" in it } -> "games"
            else -> "apps"
        }
    }

    /** Canonical repo object URL for a name from the signed index (not an arbitrary web URL). */
    internal fun officialRepoObject(value: String, extensions: Set<String>): String {
        if (value.isBlank() || value.length > 2048 || '\\' in value || '\u0000' in value) return ""
        val uri = try {
            when {
                value.startsWith("/repo/") -> URI("https://f-droid.org").resolve(value).normalize()
                value.startsWith("/") -> URI("https://f-droid.org/repo/").resolve(value.substring(1)).normalize()
                value.contains("://") -> URI(value).normalize()
                else -> URI("https://f-droid.org/repo/").resolve(value).normalize()
            }
        } catch (_: Exception) {
            return ""
        }
        if (!StoreNet.isFdroidHttps(uri) || uri.query != null || uri.fragment != null) return ""
        val path = uri.path ?: return ""
        if (!path.startsWith("/repo/") || path.split('/').any { it == "." || it == ".." || it.contains('\\') }) return ""
        if (uri.rawPath.contains("%2f", ignoreCase = true) || uri.rawPath.contains("%00", ignoreCase = true)) return ""
        val extension = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (extension !in extensions) return ""
        return "https://f-droid.org$path"
    }

    internal fun officialApk(value: String, packageName: String, versionCode: Long): StoreApk? {
        if (!packageName.matches(packageRegex) || versionCode <= 0) return null
        val url = officialRepoObject(value, setOf("apk"))
        if (url.isEmpty()) return null
        val uri = URI(url)
        val fileName = uri.path.substringAfterLast('/')
        if (officialFdroidApkVersion(uri, packageName) != versionCode) return null
        return StoreApk(url = url, fileName = fileName, versionCode = versionCode)
    }

    internal fun officialFdroidApkVersion(uri: URI, packageName: String): Long? {
        if (!StoreNet.isFdroidHttps(uri) || uri.path?.startsWith("/repo/") != true) return null
        val fileName = uri.path.substringAfterLast('/')
        if (!fileName.startsWith("${packageName}_") || !fileName.lowercase(Locale.ROOT).endsWith(".apk")) return null
        return fileName.removePrefix("${packageName}_").removeSuffix(".apk").toLongOrNull()?.takeIf { it > 0 }
    }

    /**
     * Artwork accepted from older cached/display metadata is canonicalized to the same official
     * repo object. New catalog metadata uses [officialRepoObject] directly.
     */
    internal fun officialImage(value: String, base: String = "https://f-droid.org/"): String {
        if (value.isBlank() || value.length > 2048) return ""
        val uri = try {
            URI(base).resolve(value.replace("&amp;", "&")).normalize()
        } catch (_: Exception) {
            return ""
        }
        if (uri.scheme != "https" || uri.userInfo != null || (uri.port != -1 && uri.port != 443)) return ""
        val path = uri.path ?: return ""
        if (path.split('/').any { it == ".." || it == "." || it.contains('\\') }) return ""
        val marker = path.indexOf("/repo/")
        if (marker < 0) return ""
        val officialMirrorPath = marker > 0 && path.substring(0, marker).endsWith("/fdroid")
        if (!(uri.host == "f-droid.org" && marker == 0) && !officialMirrorPath) return ""
        val repoPath = path.substring(marker)
        if (!(repoPath.lowercase(Locale.ROOT).endsWith(".png") || repoPath.lowercase(Locale.ROOT).endsWith(".jpg") ||
                repoPath.lowercase(Locale.ROOT).endsWith(".jpeg"))) return ""
        return "https://f-droid.org$repoPath"
    }

    internal fun fdroidPackageName(uri: URI): String? {
        if (!StoreNet.isFdroidHttps(uri) || uri.query != null || uri.fragment != null) return null
        val parts = uri.path.orEmpty().trim('/').split('/')
        val valid = when (parts.size) {
            2 -> parts[0] == "packages"
            3 -> parts[0].matches(Regex("[a-z]{2}(?:-[A-Za-z0-9]+)*")) && parts[1] == "packages"
            else -> false
        }
        if (!valid) return null
        return parts.last().takeIf { it.matches(packageRegex) }
    }
}

/** Opens only the official F-Droid package page. APK installation lives in [StoreInstaller]. */
object StoreLinks {
    fun open(context: Context, url: String): Boolean {
        if (url.length > 2048) return false
        val uri = try {
            URI(url)
        } catch (_: Exception) {
            return false
        }
        if (GenStore.fdroidPackageName(uri) == null) return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri.toString()))
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
