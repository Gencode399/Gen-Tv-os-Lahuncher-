package tv.gen.os.store

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Verified, bounded, offline-capable snapshot of the official F-Droid index-v2. */
internal object FdroidCatalog {
    private const val ENTRY_URL = "https://f-droid.org/repo/entry.jar"
    private const val INDEX_URL = "https://f-droid.org/repo/index-v2.json"
    private const val MAX_ENTRY_JAR_BYTES = 2L * 1024 * 1024
    private const val MAX_ENTRY_JSON_BYTES = 1024 * 1024
    private const val MAX_INDEX_BYTES = 128L * 1024 * 1024
    private const val MEMORY_MAX_AGE_MS = 6L * 60 * 60 * 1000

    private data class Snapshot(val fingerprint: String, val apps: List<StoreApp>, val loadedAt: Long)

    private var memory: Snapshot? = null

    /** Blocking: call through Os.async, never from a view's main-thread callback. */
    @Synchronized
    fun apps(context: Context, force: Boolean = false): List<StoreApp> {
        val now = System.currentTimeMillis()
        memory?.let { if (!force && now - it.loadedAt in 0..MEMORY_MAX_AGE_MS) return it.apps }
        val entry = readEntry(context, force)
        val spec = indexSpec(entry)
        val indexFile = File(context.cacheDir, "fdroid-index-v2.json")
        try {
            if (indexFile.isFile && indexFile.length() == spec.size && StoreSecurity.sha256(indexFile) == spec.sha256) {
                return remember(spec.sha256, parse(indexFile))
            }
            val temporary = File.createTempFile("fdroid-index-", ".json", context.cacheDir)
            try {
                StoreNet.download(
                    initial = INDEX_URL,
                    destination = temporary,
                    maxBytes = MAX_INDEX_BYTES,
                    accept = { uri -> StoreSecurity.isRepoFile(uri, "index-v2.json") },
                    expectedSize = spec.size,
                    expectedSha256 = spec.sha256,
                )
                replace(temporary, indexFile)
            } finally {
                temporary.delete()
            }
            return remember(spec.sha256, parse(indexFile))
        } catch (e: Exception) {
            // A previously verified snapshot remains useful offline. Never substitute curated apps.
            memory?.let { return it.apps }
            throw e
        }
    }

    /** Return current signed-index metadata and require the independent signer index to agree. */
    fun resolve(context: Context, app: StoreApp): StoreApp {
        if (!app.packageName.matches(GenStore.packageRegex)) throw IOException("invalid F-Droid package name")
        val current = apps(context).firstOrNull { it.packageName == app.packageName }
            ?: throw IOException("package is not present in the official F-Droid index")
        val selected = current.apk ?: return current
        val publishedSigner = StoreSecurity.fdroidSigner(context, current.packageName)
        if (!selected.signer.equals(publishedSigner, ignoreCase = true)) {
            throw IOException("F-Droid signer indexes disagree")
        }
        val checked = GenStore.officialApk(selected.url, current.packageName, selected.versionCode)
            ?: throw IOException("invalid signed-index APK address")
        return current.copy(apk = selected.copy(url = checked.url, fileName = checked.fileName))
    }

    @Synchronized
    internal fun clearMemory() {
        memory = null
    }

    private fun remember(fingerprint: String, apps: List<StoreApp>): List<StoreApp> {
        if (apps.isEmpty()) throw IOException("official F-Droid index contains no packages")
        val snapshot = Snapshot(fingerprint, apps.toList(), System.currentTimeMillis())
        memory = snapshot
        return snapshot.apps
    }

    private fun parse(file: File): List<StoreApp> = file.inputStream().buffered().use { input ->
        FdroidIndexParser().parse(input)
    }

    private fun readEntry(context: Context, force: Boolean): JSONObject {
        val entryFile = File(context.cacheDir, "fdroid-entry-v2.json")
        val stampFile = File(context.cacheDir, "fdroid-entry-v2.timestamp")
        val cached = readCachedEntry(entryFile)
        val now = System.currentTimeMillis()
        if (cached != null && !force) {
            val stamp = stampFile.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: 0L
            val maxAge = cached.optLong("maxAge", 1L).coerceIn(1L, 30L)
            val age = now - stamp
            if (stamp > 0 && age in 0..TimeUnit.DAYS.toMillis(maxAge)) return cached
        }
        val temporary = File.createTempFile("fdroid-entry-", ".jar", context.cacheDir)
        try {
            StoreNet.download(
                initial = ENTRY_URL,
                destination = temporary,
                maxBytes = MAX_ENTRY_JAR_BYTES,
                accept = { uri -> StoreSecurity.isRepoFile(uri, "entry.jar") },
            )
            val text = StoreSecurity.readSignedJarEntry(temporary, "entry.json", MAX_ENTRY_JSON_BYTES)
            val fresh = JSONObject(text)
            indexSpec(fresh) // Validate before making this entry available to the offline cache.
            writeAtomically(entryFile, text.toByteArray(Charsets.UTF_8))
            writeAtomically(stampFile, now.toString().toByteArray())
            return fresh
        } catch (e: Exception) {
            // The cached entry was signature-checked when it was downloaded. Its index is still
            // hash-checked below, so a stale offline snapshot does not bypass verification.
            if (cached != null) return cached
            throw e
        } finally {
            temporary.delete()
        }
    }

    private fun readCachedEntry(file: File): JSONObject? {
        if (!file.isFile || file.length() > MAX_ENTRY_JSON_BYTES) return null
        return try {
            JSONObject(file.readText()).also { indexSpec(it) }
        } catch (_: Exception) {
            null
        }
    }

    private data class IndexSpec(val size: Long, val sha256: String)

    private fun indexSpec(entry: JSONObject): IndexSpec {
        val index = entry.optJSONObject("index") ?: throw IOException("F-Droid entry has no index")
        // Do not follow an entry-provided arbitrary URL or a diff as a full catalog.
        if (index.optString("name") != "/index-v2.json") throw IOException("unexpected F-Droid index name")
        val size = index.optLong("size", 0L)
        val sha256 = index.optString("sha256").lowercase()
        if (size <= 0 || size > MAX_INDEX_BYTES || !sha256.matches(Regex("[0-9a-f]{64}"))) {
            throw IOException("invalid F-Droid index verifier")
        }
        return IndexSpec(size, sha256)
    }

    private fun replace(source: File, destination: File) {
        if (destination.exists() && !destination.delete()) throw IOException("cannot replace F-Droid cache")
        if (source.renameTo(destination)) return
        source.inputStream().use { input -> destination.outputStream().use { output -> input.copyTo(output) } }
        if (destination.length() != source.length()) throw IOException("cannot write F-Droid cache")
        source.delete()
    }

    private fun writeAtomically(destination: File, bytes: ByteArray) {
        val temporary = File.createTempFile(destination.name, ".tmp", destination.parentFile)
        try {
            temporary.writeBytes(bytes)
            if (destination.exists() && !destination.delete()) throw IOException("cannot replace F-Droid metadata cache")
            if (!temporary.renameTo(destination)) {
                destination.writeBytes(bytes)
                temporary.delete()
            }
        } finally {
            temporary.delete()
        }
    }
}
