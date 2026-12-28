package tv.gen.os.store

import android.os.Build
import android.util.JsonReader
import android.util.JsonToken
import java.io.InputStream
import java.time.Instant
import java.util.Locale

/** Streaming index-v2 reader: the full repository JSON is never held in one String/JSONObject. */
internal class FdroidIndexParser(
    private val sdkInt: Int = Build.VERSION.SDK_INT,
    private val supportedAbis: List<String> = Build.SUPPORTED_ABIS.toList(),
    private val packageLimit: Int = 6_000,
) {
    private val imageExtensions = setOf("png", "jpg", "jpeg")
    private val localeTags = listOf(
        Locale.getDefault().toLanguageTag(),
        Locale.getDefault().language,
        "en-US",
        "en",
    ).distinct()

    fun parse(input: InputStream): List<StoreApp> {
        val result = ArrayList<StoreApp>()
        JsonReader(input.buffered().reader(Charsets.UTF_8)).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "packages" -> readPackages(reader, result)
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }
        return result
    }

    private fun readPackages(reader: JsonReader, result: MutableList<StoreApp>) {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return
        }
        reader.beginObject()
        while (reader.hasNext()) {
            val packageName = reader.nextName()
            if (reader.peek() == JsonToken.NULL) {
                reader.nextNull()
                continue
            }
            if (!packageName.matches(GenStore.packageRegex)) {
                reader.skipValue()
                continue
            }
            val app = readPackage(reader, packageName)
            if (app != null && result.size < packageLimit) result += app
        }
        reader.endObject()
    }

    private fun readPackage(reader: JsonReader, packageName: String): StoreApp? {
        var metadata: Metadata? = null
        val versions = ArrayList<StoreApk>()
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "metadata" -> metadata = readMetadata(reader)
                "versions" -> readVersions(reader, packageName, versions)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        val m = metadata ?: return null
        val name = m.name.ifBlank { packageName }
        val categories = m.categories.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return StoreApp(
            id = "fdroid:$packageName",
            name = name,
            summary = m.summary.ifBlank { name },
            url = "https://f-droid.org/en/packages/$packageName",
            icon = m.icon,
            updated = if (m.lastUpdated > 0) Instant.ofEpochMilli(m.lastUpdated).toString() else "",
            language = Locale.getDefault().toLanguageTag(),
            license = m.license,
            packageName = packageName,
            category = GenStore.categoryFor(categories),
            categories = categories,
            featureGraphic = m.featureGraphic,
            tvBanner = m.tvBanner,
            screenshots = m.screenshots.distinct().take(GenStore.MAX_ARTWORK_ITEMS),
            description = m.description,
            addedEpochMs = m.added,
            updatedEpochMs = m.lastUpdated,
            apk = selectApk(versions, sdkInt, supportedAbis),
        )
    }

    private fun readMetadata(reader: JsonReader): Metadata? {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return null
        }
        val result = Metadata()
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "name" -> result.name = readLocalizedText(reader)
                "summary" -> result.summary = readLocalizedText(reader)
                "description" -> result.description = readLocalizedText(reader)
                "added" -> result.added = readLong(reader)
                "lastUpdated" -> result.lastUpdated = readLong(reader)
                "license" -> result.license = readString(reader)
                "categories" -> result.categories = readStringArray(reader)
                "icon" -> result.icon = readLocalizedFiles(reader).firstOrNull().orEmpty()
                "featureGraphic" -> result.featureGraphic = readLocalizedFiles(reader).firstOrNull().orEmpty()
                "tvBanner" -> result.tvBanner = readLocalizedFiles(reader).firstOrNull().orEmpty()
                "screenshots" -> result.screenshots = readScreenshots(reader)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return result
    }

    private fun readVersions(reader: JsonReader, packageName: String, out: MutableList<StoreApk>) {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return
        }
        reader.beginObject()
        while (reader.hasNext()) {
            val key = reader.nextName()
            if (reader.peek() == JsonToken.NULL) {
                reader.nextNull()
                continue
            }
            // Keep a bounded number of versions per app; the newest compatible ones are sufficient
            // for a TV detail page and a pathological index cannot grow memory without limit.
            val version = readVersion(reader, packageName, key)
            if (version != null) {
                out += version
                out.sortWith(compareByDescending<StoreApk> { it.versionCode }.thenByDescending { it.addedEpochMs })
                while (out.size > 24) out.removeAt(out.lastIndex)
            }
        }
        reader.endObject()
    }

    private fun readVersion(reader: JsonReader, packageName: String, key: String): StoreApk? {
        var file: FileValue? = null
        var manifest: Manifest? = null
        var added = 0L
        var channels = emptyList<String>()
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "added" -> added = readLong(reader)
                "file" -> file = readFile(reader, setOf("apk"))
                "manifest" -> manifest = readManifest(reader)
                "releaseChannels" -> channels = readStringArray(reader)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        val f = file ?: return null
        val m = manifest ?: return null
        if (m.versionCode <= 0 || f.url.isEmpty() || f.size <= 0 || f.size > GenStore.MAX_APK_BYTES) return null
        if (!f.sha256.matches(Regex("[0-9a-fA-F]{64}")) || !f.sha256.equals(key, ignoreCase = true)) return null
        if (GenStore.officialFdroidApkVersion(java.net.URI(f.url), packageName) != m.versionCode) return null
        val signer = m.signers.singleOrNull()?.lowercase(Locale.ROOT) ?: return null
        if (!signer.matches(Regex("[0-9a-f]{64}"))) return null
        return StoreApk(
            url = f.url,
            sha256 = f.sha256.lowercase(Locale.ROOT),
            size = f.size,
            versionName = m.versionName,
            versionCode = m.versionCode,
            fileName = f.url.substringAfterLast('/'),
            signer = signer,
            addedEpochMs = added,
            minSdkVersion = m.minSdk,
            targetSdkVersion = m.targetSdk,
            abis = m.abis,
            releaseChannels = channels,
        )
    }

    private fun readManifest(reader: JsonReader): Manifest? {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return null
        }
        val result = Manifest()
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "versionName" -> result.versionName = readString(reader)
                "versionCode" -> result.versionCode = readLong(reader)
                "signer" -> result.signers = readSigner(reader)
                "nativecode" -> result.abis = readStringArray(reader)
                "usesSdk" -> readUsesSdk(reader, result)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return result
    }

    private fun readUsesSdk(reader: JsonReader, manifest: Manifest) {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return
        }
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "minSdkVersion" -> manifest.minSdk = readLong(reader).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                "targetSdkVersion" -> manifest.targetSdk = readLong(reader).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                else -> reader.skipValue()
            }
        }
        reader.endObject()
    }

    private fun readSigner(reader: JsonReader): List<String> {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return emptyList()
        }
        var result = emptyList<String>()
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "sha256" -> result = if (reader.peek() == JsonToken.BEGIN_ARRAY) readStringArray(reader) else listOf(readString(reader))
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return result
    }

    private fun readScreenshots(reader: JsonReader): List<String> {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return emptyList()
        }
        val groups = LinkedHashMap<String, List<String>>()
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            if (name in setOf("tv", "phone", "sevenInch", "tenInch", "wear")) {
                groups[name] = readLocalizedFiles(reader)
            } else reader.skipValue()
        }
        reader.endObject()
        return listOf("tv", "phone", "sevenInch", "tenInch", "wear")
            .flatMap { groups[it].orEmpty() }.distinct().take(GenStore.MAX_ARTWORK_ITEMS)
    }

    /** Read a localized file or localized file-list, choosing one locale rather than duplicating all translations. */
    private fun readLocalizedFiles(reader: JsonReader): List<String> {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return emptyList()
        }
        if (reader.peek() == JsonToken.BEGIN_ARRAY) return readFileArray(reader)
        val values = LinkedHashMap<String, List<String>>()
        reader.beginObject()
        while (reader.hasNext()) {
            val locale = reader.nextName()
            values[locale] = when (reader.peek()) {
                JsonToken.BEGIN_ARRAY -> readFileArray(reader)
                JsonToken.BEGIN_OBJECT -> listOfNotNull(readFile(reader, imageExtensions)?.url?.takeIf { it.isNotEmpty() })
                JsonToken.STRING -> listOfNotNull(GenStore.officialRepoObject(reader.nextString(), imageExtensions))
                JsonToken.NULL -> {
                    reader.nextNull()
                    emptyList()
                }
                else -> {
                    reader.skipValue()
                    emptyList()
                }
            }
        }
        reader.endObject()
        return localized(values).orEmpty()
    }

    private fun readFileArray(reader: JsonReader): List<String> {
        val result = ArrayList<String>()
        reader.beginArray()
        while (reader.hasNext()) {
            when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> readFile(reader, imageExtensions)?.url?.takeIf { it.isNotEmpty() }?.let { result += it }
                JsonToken.STRING -> GenStore.officialRepoObject(reader.nextString(), imageExtensions).takeIf { it.isNotEmpty() }?.let { result += it }
                JsonToken.NULL -> reader.nextNull()
                else -> reader.skipValue()
            }
        }
        reader.endArray()
        return result
    }

    private fun readFile(reader: JsonReader, extensions: Set<String>): FileValue? {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return null
        }
        if (reader.peek() == JsonToken.STRING) {
            val name = reader.nextString()
            return FileValue(GenStore.officialRepoObject(name, extensions), "", 0L)
        }
        var name = ""
        var sha256 = ""
        var size = 0L
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "name" -> name = readString(reader)
                "sha256" -> sha256 = readString(reader)
                "size" -> size = readLong(reader)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return FileValue(GenStore.officialRepoObject(name, extensions), sha256, size)
    }

    private fun readLocalizedText(reader: JsonReader): String {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return ""
        }
        if (reader.peek() == JsonToken.STRING) return reader.nextString()
        val values = LinkedHashMap<String, String>()
        reader.beginObject()
        while (reader.hasNext()) {
            val locale = reader.nextName()
            values[locale] = if (reader.peek() == JsonToken.STRING) reader.nextString() else {
                reader.skipValue()
                ""
            }
        }
        reader.endObject()
        return localized(values.mapValues { listOf(it.value) })?.firstOrNull().orEmpty()
    }

    private fun <T> localized(values: Map<String, T>): T? {
        for (tag in localeTags) {
            values[tag]?.let { return it }
            values.entries.firstOrNull { it.key.equals(tag, ignoreCase = true) }?.let { return it.value }
        }
        return values.values.firstOrNull()
    }

    private fun readStringArray(reader: JsonReader): List<String> {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return emptyList()
        }
        val result = ArrayList<String>()
        reader.beginArray()
        while (reader.hasNext()) {
            if (reader.peek() == JsonToken.STRING) result += reader.nextString() else reader.skipValue()
        }
        reader.endArray()
        return result
    }

    private fun readString(reader: JsonReader): String = when (reader.peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> reader.nextString()
        JsonToken.NULL -> {
            reader.nextNull()
            ""
        }
        else -> {
            reader.skipValue()
            ""
        }
    }

    private fun readLong(reader: JsonReader): Long = when (reader.peek()) {
        JsonToken.NUMBER -> reader.nextLong()
        JsonToken.STRING -> reader.nextString().toLongOrNull() ?: 0L
        JsonToken.NULL -> {
            reader.nextNull()
            0L
        }
        else -> {
            reader.skipValue()
            0L
        }
    }

    private data class Metadata(
        var name: String = "",
        var summary: String = "",
        var description: String = "",
        var added: Long = 0,
        var lastUpdated: Long = 0,
        var license: String = "",
        var categories: List<String> = emptyList(),
        var icon: String = "",
        var featureGraphic: String = "",
        var tvBanner: String = "",
        var screenshots: List<String> = emptyList(),
    )

    private data class FileValue(val url: String, val sha256: String, val size: Long)
    private data class Manifest(
        var versionName: String = "",
        var versionCode: Long = 0,
        var signers: List<String> = emptyList(),
        var minSdk: Int = 0,
        var targetSdk: Int = 0,
        var abis: List<String> = emptyList(),
    )

    companion object {
        /** Select a compatible stable APK, preferring universal binaries for equal version codes. */
        internal fun selectApk(versions: List<StoreApk>, sdkInt: Int, supportedAbis: List<String>): StoreApk? {
            val compatible = versions.filter { apk ->
                apk.minSdkVersion in 0..sdkInt &&
                    (apk.abis.isEmpty() || supportedAbis.isEmpty() || apk.abis.any { wanted ->
                        supportedAbis.any { it.equals(wanted, ignoreCase = true) }
                    })
            }
            val stable = compatible.filter { apk ->
                apk.releaseChannels.none { channel ->
                    val value = channel.lowercase(Locale.ROOT)
                    "beta" in value || "alpha" in value || "nightly" in value || "snapshot" in value
                }
            }
            return stable.ifEmpty { compatible }.sortedWith(
                compareByDescending<StoreApk> { it.versionCode }
                    .thenByDescending { it.addedEpochMs }
                    .thenByDescending { it.abis.isEmpty() }
                    .thenBy { it.fileName },
            ).firstOrNull()
        }
    }
}
