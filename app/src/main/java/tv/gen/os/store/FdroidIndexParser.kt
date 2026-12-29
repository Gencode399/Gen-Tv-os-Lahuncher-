package tv.gen.os.store

import android.os.Build
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.util.Locale

/** Streaming index-v2 reader: the full repository JSON is never held in one String/JSONObject. */
internal class FdroidIndexParser(
    private val sdkInt: Int = Build.VERSION.SDK_INT,
    private val supportedAbis: List<String> = Build.SUPPORTED_ABIS.toList(),
    private val packageLimit: Int = 20_000,
) {
    private val imageExtensions = setOf("png", "jpg", "jpeg")
    private val localeTags = listOf(
        Locale.getDefault().toLanguageTag(),
        Locale.getDefault().language,
        "en-US",
        "en",
    ).distinct()

    /**
     * Read the verified index twice: metadata first, then only the selected signer's best version.
     * This is independent of JSON field order and needs one candidate per package, not one per signer.
     */
    fun parse(file: File): List<StoreApp> {
        if (!file.isFile || file.length() > MAX_INDEX_BYTES) throw IOException("invalid F-Droid index size")
        val metadata = file.inputStream().buffered().use { input -> readMetadataIndex(input) }
        return file.inputStream().buffered().use { input -> readAppIndex(input, metadata) }
    }

    /** Convenience for local tests and other bounded streams; production passes its verified file directly. */
    fun parse(input: InputStream): List<StoreApp> {
        val temporary = File.createTempFile("fdroid-index-parser-", ".json")
        try {
            input.buffered().use { source ->
                temporary.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_INDEX_BYTES) throw IOException("F-Droid index is too large")
                        output.write(buffer, 0, count)
                    }
                }
            }
            return parse(temporary)
        } finally {
            temporary.delete()
        }
    }

    private fun readMetadataIndex(input: InputStream): MutableMap<String, Metadata> {
        val result = LinkedHashMap<String, Metadata>()
        JsonReader(input.reader(Charsets.UTF_8)).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "packages" -> readMetadataPackages(reader, result)
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }
        return result
    }

    private fun readMetadataPackages(reader: JsonReader, result: MutableMap<String, Metadata>) {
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
            val metadata = readPackageMetadata(reader)
            if (metadata != null && result.size < packageLimit) result[packageName] = metadata
        }
        reader.endObject()
    }

    private fun readPackageMetadata(reader: JsonReader): Metadata? {
        var metadata: Metadata? = null
        reader.beginObject()
        while (reader.hasNext()) {
            if (reader.nextName() == "metadata") metadata = readMetadata(reader) else reader.skipValue()
        }
        reader.endObject()
        return metadata
    }

    private fun readAppIndex(input: InputStream, metadata: MutableMap<String, Metadata>): List<StoreApp> {
        val result = ArrayList<StoreApp>()
        JsonReader(input.reader(Charsets.UTF_8)).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "packages" -> readPackages(reader, result, metadata)
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }
        return result
    }

    private fun readPackages(
        reader: JsonReader,
        result: MutableList<StoreApp>,
        metadata: MutableMap<String, Metadata>,
    ) {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return
        }
        reader.beginObject()
        while (reader.hasNext()) {
            val packageName = reader.nextName()
            val m = metadata[packageName]
            if (m == null || result.size >= packageLimit || reader.peek() == JsonToken.NULL) {
                reader.skipValue()
                continue
            }
            val app = readPackage(reader, packageName, m)
            metadata.remove(packageName) // Release the first-pass object as the result retains its values.
            result += app
        }
        reader.endObject()
    }

    private fun readPackage(reader: JsonReader, packageName: String, m: Metadata): StoreApp {
        val preferredSigner = m.preferredSigner
        val validPreference = preferredSigner == null || preferredSigner.matches(SIGNER_REGEX)
        val versions = VersionCandidates(
            preferredSigner = if (validPreference) preferredSigner else null,
            acceptVersions = validPreference,
        )
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "versions" -> readVersions(reader, packageName, versions)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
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
            apk = if (validPreference) versions.select() else null,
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
                "preferredSigner" -> result.preferredSigner = readNullableString(reader)?.lowercase(Locale.ROOT)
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

    private fun readVersions(reader: JsonReader, packageName: String, out: VersionCandidates) {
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
            // The versions map is keyed by file.sha256. Metadata is already known in this pass,
            // so only the overall best or the preferred signer's best candidate needs to be retained.
            val version = readVersion(reader, packageName, key)
            if (version != null && isEligible(version, sdkInt, supportedAbis)) out.add(version)
        }
        reader.endObject()
    }

    /** One candidate per package; a null preference means no signer restriction, as in F-Droid. */
    private class VersionCandidates(
        private val preferredSigner: String?,
        private val acceptVersions: Boolean,
    ) {
        private var best: StoreApk? = null

        fun add(version: StoreApk) {
            if (!acceptVersions || preferredSigner != null && version.signer != preferredSigner) return
            val current = best
            if (current == null || apkPreference.compare(version, current) < 0) best = version
        }

        fun select(): StoreApk? = best
    }

    private fun readVersion(reader: JsonReader, packageName: String, key: String): StoreApk? {
        var file: FileValue? = null
        var manifest: Manifest? = null
        var added = 0L
        var channels = emptyList<String>()
        var knownVulnerability = false
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "added" -> added = readLong(reader)
                "file" -> file = readFile(reader, setOf("apk"))
                "manifest" -> manifest = readManifest(reader)
                "releaseChannels" -> channels = readRequiredStringArray(reader)
                "antiFeatures" -> knownVulnerability = readAntiFeatures(reader)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        val f = file ?: return null
        val m = manifest ?: return null
        if (m.versionCode <= 0 || f.url.isEmpty() || f.size <= 0 || f.size > GenStore.MAX_APK_BYTES) return null
        if (!f.sha256.matches(Regex("[0-9a-fA-F]{64}")) || !f.sha256.equals(key, ignoreCase = true)) return null
        if (GenStore.officialFdroidApkVersion(java.net.URI(f.url), packageName) != m.versionCode) return null
        if (m.multipleSigners) return null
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
            maxSdkVersion = m.maxSdk,
            targetSdkVersion = m.targetSdk,
            abis = m.abis,
            releaseChannels = channels,
            knownVulnerability = knownVulnerability,
        )
    }

    private fun readAntiFeatures(reader: JsonReader): Boolean {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            throw IOException("invalid F-Droid antiFeatures; expected an object")
        }
        var known = false
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            // This is the exact, case-sensitive key in F-Droid's PackageV2.kt. Presence matters,
            // even when its localized description is empty; similarly-spelled keys do not count.
            if (name == KNOWN_VULNERABILITY) known = true
            reader.skipValue()
        }
        reader.endObject()
        return known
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
                "maxSdkVersion" -> result.maxSdk = if (reader.peek() == JsonToken.NULL) {
                    reader.nextNull()
                    Int.MAX_VALUE
                } else readLong(reader).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                "signer" -> readSigner(reader, result)
                "nativecode" -> result.abis = readRequiredStringArray(reader)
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

    private fun readSigner(reader: JsonReader, manifest: Manifest) {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return
        }
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "sha256" -> manifest.signers = if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                    readStringArray(reader)
                } else listOf(readString(reader))
                "hasMultipleSigners" -> manifest.multipleSigners = readBoolean(reader)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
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

    private fun readRequiredStringArray(reader: JsonReader): List<String> {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) throw IOException("invalid F-Droid string array")
        return readStringArray(reader)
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

    private fun readNullableString(reader: JsonReader): String? = when (reader.peek()) {
        JsonToken.STRING -> reader.nextString()
        JsonToken.NULL -> {
            reader.nextNull()
            null
        }
        else -> throw IOException("invalid F-Droid nullable string")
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

    private fun readBoolean(reader: JsonReader): Boolean = when (reader.peek()) {
        JsonToken.BOOLEAN -> reader.nextBoolean()
        JsonToken.STRING -> reader.nextString().toBooleanStrictOrNull() ?: false
        JsonToken.NULL -> {
            reader.nextNull()
            false
        }
        else -> {
            reader.skipValue()
            false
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
        var preferredSigner: String? = null,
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
        var multipleSigners: Boolean = false,
        var minSdk: Int = 0,
        var maxSdk: Int = Int.MAX_VALUE,
        var targetSdk: Int = 0,
        var abis: List<String> = emptyList(),
    )

    companion object {
        internal const val KNOWN_VULNERABILITY = "KnownVuln"
        private const val MAX_INDEX_BYTES = 128L * 1024 * 1024
        private val SIGNER_REGEX = Regex("[0-9a-f]{64}")
        private val apkPreference = compareByDescending<StoreApk> { it.versionCode }
            .thenByDescending { it.addedEpochMs }
            .thenByDescending { it.abis.isEmpty() }
            .thenBy { it.fileName }

        private fun isEligible(apk: StoreApk, sdkInt: Int, supportedAbis: List<String>): Boolean {
            if (apk.knownVulnerability || apk.minSdkVersion !in 0..sdkInt || sdkInt > apk.maxSdkVersion) return false
            if (apk.releaseChannels.isNotEmpty() && apk.releaseChannels.none { it.equals("stable", ignoreCase = true) }) {
                return false
            }
            if (apk.abis.isEmpty()) return true
            if (supportedAbis.isEmpty()) return false
            return apk.abis.any { wanted -> supportedAbis.any { it.equals(wanted, ignoreCase = true) } }
        }

        /** Select a compatible stable APK, preferring universal binaries for equal version codes. */
        internal fun selectApk(versions: List<StoreApk>, sdkInt: Int, supportedAbis: List<String>): StoreApk? =
            versions.filter { isEligible(it, sdkInt, supportedAbis) }.sortedWith(apkPreference).firstOrNull()
    }
}
