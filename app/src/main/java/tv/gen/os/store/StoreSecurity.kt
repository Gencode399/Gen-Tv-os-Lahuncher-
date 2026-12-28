package tv.gen.os.store

import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.jar.JarFile

/** The package identity and signing certificate read from a downloaded APK. */
data class StoreArchive(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val signerSha256: String,
)

/** Signed F-Droid metadata and downloaded-APK identity checks. */
object StoreSecurity {
    /** The repository key pinned by F-Droid's official client and release-key documentation. */
    private const val FDROID_REPO_SIGNER_SHA256 = "43238d512c1e5eb2d6569f4a3afbf5523418b82e0a3ed1552770abb9a9c9ccab"
    private const val MAX_SIGNER_INDEX_BYTES = 8 * 1024 * 1024
    private const val MAX_SIGNER_JAR_BYTES = 16L * 1024 * 1024
    private const val SIGNER_CACHE_MAX_AGE_MS = 6L * 60 * 60 * 1000
    private var signerCache: Map<String, String>? = null
    private var signerCacheLoadedAt = 0L

    @Synchronized
    fun fdroidSigner(context: Context, packageName: String): String {
        if (!packageName.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))) {
            throw IOException("invalid F-Droid package name")
        }
        val now = System.currentTimeMillis()
        var root = signerCache
        if (root == null || now - signerCacheLoadedAt !in 0..SIGNER_CACHE_MAX_AGE_MS) {
            val jarFile = File.createTempFile("fdroid-signer-", ".jar", context.cacheDir)
            try {
                try {
                    StoreNet.download(
                        initial = "https://f-droid.org/repo/signer-index.jar",
                        destination = jarFile,
                        maxBytes = MAX_SIGNER_JAR_BYTES,
                        accept = { uri -> isRepoFile(uri, "signer-index.jar") },
                    )
                } catch (e: Exception) {
                    // Only transport failure may use a stale snapshot. A bad signature or malformed
                    // signer index always fails closed instead of silently accepting the old map.
                    val stale = root
                    if (stale != null) return stale[packageName]
                        ?: throw IOException("F-Droid signer is not published")
                    throw e
                }
                val json = JSONObject(readSignedSignerIndex(jarFile))
                val verified = HashMap<String, String>()
                json.keys().forEach { key ->
                    if (!key.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))) {
                        throw IOException("invalid package in F-Droid signer index")
                    }
                    val signer = json.optJSONObject(key)?.optString("signer").orEmpty().lowercase()
                    if (!signer.matches(Regex("[0-9a-f]{64}"))) {
                        throw IOException("invalid signer in F-Droid signer index")
                    }
                    verified[key] = signer
                }
                if (verified.isEmpty()) throw IOException("empty F-Droid signer index")
                root = verified
                signerCache = verified
                signerCacheLoadedAt = now
            } finally {
                jarFile.delete()
            }
        }
        return root?.get(packageName) ?: throw IOException("F-Droid signer is not published")
    }

    /** Verify the signed entry and pin its signer before returning signer-index.json. */
    internal fun readSignedSignerIndex(file: File): String =
        readSignedJarEntry(file, "signer-index.json", MAX_SIGNER_INDEX_BYTES) { name ->
            name == "signer-index.json" || name.endsWith("/signer-index.json")
        }

    /**
     * Read one signed JAR entry with a bounded allocation. A valid signature from an arbitrary
     * key is not enough: the entry certificate must be F-Droid's pinned repository certificate.
     */
    internal fun readSignedJarEntry(
        file: File,
        entryName: String,
        maxBytes: Int,
        matches: (String) -> Boolean = { it == entryName || it.endsWith("/$entryName") },
    ): String {
        var json: String? = null
        var signedEntries = 0
        JarFile(file, true).use { jar ->
            val entries = jar.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory || !matches(entry.name)) continue
                val bytes = jar.getInputStream(entry).use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                        if (out.size() > maxBytes) throw IOException("signed F-Droid metadata is too large")
                    }
                    out.toByteArray()
                }
                val certificates = entry.certificates
                if (certificates.isNullOrEmpty()) throw IOException("unsigned F-Droid metadata")
                if (certificates.size != 1 || sha256(certificates[0].encoded) != FDROID_REPO_SIGNER_SHA256) {
                    throw IOException("untrusted F-Droid metadata certificate")
                }
                if (json != null) throw IOException("duplicate signed F-Droid metadata")
                json = String(bytes, Charsets.UTF_8)
                signedEntries++
            }
        }
        if (signedEntries != 1 || json == null) throw IOException("invalid signed F-Droid metadata")
        return json!!
    }

    /** Read and validate an APK without installing it or asking Android to confirm it. */
    fun inspectApk(
        context: Context,
        file: File,
        expectedPackage: String = "",
        expectedSigner: String = "",
        expectedSha256: String = "",
        expectedSize: Long = 0,
        expectedVersionCode: Long = 0,
    ): StoreArchive {
        if (expectedSize > 0 && file.length() != expectedSize) throw IOException("APK size does not match the release")
        if (expectedSha256.isNotEmpty()) {
            if (!expectedSha256.matches(Regex("[0-9a-fA-F]{64}"))) throw IOException("invalid expected APK SHA-256")
            if (sha256(file) != expectedSha256.lowercase()) throw IOException("APK SHA-256 does not match the release")
        }
        if (expectedSigner.isNotEmpty() && !expectedSigner.matches(Regex("[0-9a-fA-F]{64}"))) {
            throw IOException("invalid expected APK signer")
        }
        val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: throw IOException("Android could not read this APK")
        val packageName = info.packageName.orEmpty()
        if (!packageName.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))) {
            throw IOException("APK has no valid package name")
        }
        if (packageName == context.packageName || packageName == "tv.gen.os.phone") {
            throw IOException("Gen cannot install itself from the Store")
        }
        if (expectedPackage.isNotEmpty() && packageName != expectedPackage) {
            throw IOException("APK package name does not match F-Droid")
        }
        if (expectedVersionCode > 0 && info.longVersionCode != expectedVersionCode) {
            throw IOException("APK version does not match F-Droid")
        }
        val signing = info.signingInfo ?: throw IOException("APK is not signed")
        val currentSigners = signing.apkContentsSigners ?: throw IOException("APK is not signed")
        if (currentSigners.isEmpty()) throw IOException("APK is not signed")
        val current = currentSigners.map { sha256(it.toByteArray()) }.toSet()
        if (expectedSigner.isNotEmpty()) {
            val expected = expectedSigner.lowercase()
            // The signer index publishes one identity; never accept a subset of a multi-signer APK.
            if (signing.hasMultipleSigners() || current != setOf(expected)) {
                throw IOException("APK signing certificate does not match F-Droid")
            }
        }
        val signer = current.sorted().joinToString(",")
        return StoreArchive(packageName, info.versionName.orEmpty(), info.longVersionCode, signer)
    }

    internal fun isRepoFile(uri: java.net.URI, fileName: String): Boolean {
        if (!StoreNet.isFdroidHttps(uri) || uri.fragment != null) return false
        val path = uri.path ?: return false
        return path == "/repo/$fileName" && !path.contains('\\') && !uri.rawPath.contains("%2f", ignoreCase = true)
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
