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
    private data class EntryResult(val entry: JSONObject, val savedAt: Long, val fresh: Boolean)
    private data class IndexSpec(val size: Long, val sha256: String)

    private var memory: Snapshot? = null

    /** Blocking: call through Os.async, never from a view's main-thread callback. */
    @Synchronized
    fun apps(context: Context, force: Boolean = false, allowStale: Boolean = true): List<StoreApp> {
        val now = System.currentTimeMillis()
        memory?.let { if (!force && now - it.loadedAt in 0..MEMORY_MAX_AGE_MS) return it.apps }
        val entryFile = File(context.cacheDir, "fdroid-entry-v2.json")
        val indexFile = File(context.cacheDir, "fdroid-index-v2.json")
        val result = readEntry(context, entryFile, force, allowStale)
        val spec = indexSpec(result.entry)
        try {
            if (indexFile.isFile && indexFile.length() == spec.size && StoreSecurity.sha256(indexFile) == spec.sha256) {
                val apps = parse(indexFile)
                if (result.fresh) writeEntry(entryFile, result.entry, result.savedAt)
                return remember(spec.sha256, apps)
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
                // Parse before replacing the last good snapshot. A malformed new index cannot
                // destroy the verified offline copy or become an installation trust anchor.
                val apps = parse(temporary)
                if (apps.isEmpty()) throw IOException("official F-Droid index contains no packages")
                replace(temporary, indexFile)
                if (result.fresh) writeEntry(entryFile, result.entry, result.savedAt)
                return remember(spec.sha256, apps)
            } finally {
                temporary.delete()
            }
        } catch (e: TransportException) {
            if (!allowStale) throw e
            // A memory snapshot is usable only for the exact index named by the signed entry.
            memory?.takeIf { it.fingerprint == spec.sha256 }?.let { return it.apps }
            // If a fresh entry names a new index, an older display snapshot must also be tied
            // to the previous signed entry and to the actual cached index bytes.
            if (result.fresh) {
                val previous = readCachedEntry(entryFile)
                if (previous != null) {
                    val oldSpec = indexSpec(previous.entry)
                    if (oldSpec.sha256 != spec.sha256 && indexFile.isFile &&
                        indexFile.length() == oldSpec.size && StoreSecurity.sha256(indexFile) == oldSpec.sha256
                    ) {
                        return remember(oldSpec.sha256, parse(indexFile))
                    }
                }
            }
            throw e
        }
    }

    /** Cross-check the signer index when it publishes this package; its legacy map is not exhaustive. */
    fun resolve(
        context: Context,
        app: StoreApp,
        force: Boolean = false,
        allowStale: Boolean = true,
    ): StoreApp {
        if (!app.packageName.matches(GenStore.packageRegex)) throw IOException("invalid F-Droid package name")
        val current = apps(context, force, allowStale).firstOrNull { it.packageName == app.packageName }
            ?: throw IOException("package is not present in the official F-Droid index")
        val selected = current.apk ?: return current
        val publishedSigner = StoreSecurity.fdroidSigner(context, current.packageName, force, allowStale)
        if (!signerAgreement(selected.signer, publishedSigner)) {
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

    private fun parse(file: File): List<StoreApp> = FdroidIndexParser().parse(file)

    /** Fresh entry bytes are not persisted until their index has passed hash and parser checks. */
    private fun readEntry(context: Context, entryFile: File, force: Boolean, allowStale: Boolean): EntryResult {
        val cached = readCachedEntry(entryFile)
        val now = System.currentTimeMillis()
        if (cached != null && !force) {
            val maxAge = cached.entry.optLong("maxAge", 1L).coerceIn(1L, 30L)
            val age = now - cached.savedAt
            if (cached.savedAt > 0 && age in 0..TimeUnit.DAYS.toMillis(maxAge)) {
                return EntryResult(cached.entry, cached.savedAt, false)
            }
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
            indexSpec(fresh)
            return EntryResult(fresh, now, true)
        } catch (e: TransportException) {
            // Only a genuine availability failure may use the last verified entry. TLS,
            // certificate, signature, HTTP-policy and JSON failures always fail closed.
            if (allowStale && cached != null) return EntryResult(cached.entry, cached.savedAt, false)
            throw e
        } finally {
            temporary.delete()
        }
    }

    private fun readCachedEntry(file: File): EntryResult? {
        if (!file.isFile || file.length() > MAX_ENTRY_JSON_BYTES + 1024) return null
        return try {
            val root = JSONObject(file.readText())
            val entry = root.optJSONObject("entry") ?: return null
            val savedAt = root.optLong("savedAt", 0L)
            indexSpec(entry)
            EntryResult(entry, savedAt, false)
        } catch (_: Exception) {
            null
        }
    }

    private fun writeEntry(file: File, entry: JSONObject, savedAt: Long) {
        val root = JSONObject().put("savedAt", savedAt).put("entry", entry)
        writeAtomically(file, root.toString().toByteArray(Charsets.UTF_8))
    }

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

    /** Source and destination are in the same private cache directory, so rename is atomic. */
    private fun replace(source: File, destination: File) {
        if (!source.renameTo(destination)) throw IOException("cannot replace F-Droid cache")
    }

    private fun writeAtomically(destination: File, bytes: ByteArray) {
        val temporary = File.createTempFile(destination.name, ".tmp", destination.parentFile)
        try {
            temporary.writeBytes(bytes)
            if (!temporary.renameTo(destination)) throw IOException("cannot replace F-Droid metadata cache")
        } finally {
            temporary.delete()
        }
    }

    /** A published mismatch is fatal; absence means the authenticated index-v2 signer remains authoritative. */
    internal fun signerAgreement(indexSigner: String, publishedSigner: String?): Boolean =
        publishedSigner == null || indexSigner.equals(publishedSigner, ignoreCase = true)
}
