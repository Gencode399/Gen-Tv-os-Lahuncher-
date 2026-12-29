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

    /** Return the published signer, or null when this non-exhaustive legacy map has no entry. */
    @Synchronized
    fun fdroidSigner(
        context: Context,
        packageName: String,
        force: Boolean = false,
        allowStale: Boolean = true,
    ): String? {
        if (!packageName.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))) {
            throw IOException("invalid F-Droid package name")
        }
        val now = System.currentTimeMillis()
        var root = signerCache
        if (force || root == null || now - signerCacheLoadedAt !in 0..SIGNER_CACHE_MAX_AGE_MS) {
            val jarFile = File.createTempFile("fdroid-signer-", ".jar", context.cacheDir)
            try {
                try {
                    StoreNet.download(
                        initial = "https://f-droid.org/repo/signer-index.jar",
                        destination = jarFile,
                        maxBytes = MAX_SIGNER_JAR_BYTES,
                        accept = { uri -> isRepoFile(uri, "signer-index.jar") },
                    )
                } catch (e: TransportException) {
                    // Display may ride out a network outage with its previously verified map.
                    // Installation passes allowStale=false. Policy/signature/JSON errors never fall back.
                    val stale = root
                    // The legacy map covers F-Droid-built packages, not every indexed app.
                    // Installation never takes this stale branch because allowStale is false.
                    if (allowStale && stale != null) return stale[packageName]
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
        return root?.get(packageName)
    }

    /**
     * Verify the legacy signer-index format and pin its signer before returning signer-index.json.
     * fdroidserver deliberately signs this one file with SHA1withRSA for old Android compatibility;
     * modern entry.jar uses the strict policy below instead. MD5 and unknown digests remain forbidden.
     */
    internal fun readSignedSignerIndex(file: File, expectedFingerprint: String = FDROID_REPO_SIGNER_SHA256): String =
        readSignedJarEntry(
            file,
            "signer-index.json",
            MAX_SIGNER_INDEX_BYTES,
            expectedFingerprint,
            legacySignerFormat = true,
        )

    /**
     * F-Droid signs exactly one JSON payload plus JAR signature metadata. Read every payload to
     * EOF so JarFile verifies its digest, then require one signer, one certificate and our pin.
     * The expected fingerprint is injectable only for local signed-fixture tests. Modern entries
     * reject SHA1/MD5; the explicitly legacy signer-index format also permits SHA1, never MD5.
     */
    internal fun readSignedJarEntry(
        file: File,
        entryName: String,
        maxBytes: Int,
        expectedFingerprint: String = FDROID_REPO_SIGNER_SHA256,
        legacySignerFormat: Boolean = false,
    ): String {
        require(entryName.isNotEmpty() && !entryName.contains('/') && maxBytes > 0)
        require(expectedFingerprint.matches(Regex("[0-9a-fA-F]{64}")))
        var json: String? = null
        var payloadEntries = 0
        try {
            JarFile(file, true).use { jar ->
            val entries = jar.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory || isJarSignatureMetadata(entry.name)) continue
                // The official publisher creates one root JSON file. Nested, additional or
                // unsigned payloads are outside that format and must not be ignored.
                if (entry.name != entryName) throw IOException("unexpected F-Droid JAR payload: ${entry.name}")
                payloadEntries++
                if (payloadEntries > 1) throw IOException("duplicate signed F-Droid metadata")
                val attributes = entry.attributes ?: throw IOException("F-Droid metadata has no signature attributes")
                val attributeNames = attributes.keys.map { it.toString() }
                val hasMd5 = attributeNames.any { it.equals("MD5-Digest", ignoreCase = true) }
                val hasSha1 = attributeNames.any { it.equals("SHA1-Digest", ignoreCase = true) }
                if (hasMd5 || !legacySignerFormat && hasSha1) {
                    throw IOException("weak F-Droid metadata digest")
                }
                if (legacySignerFormat) {
                    val digestNames = attributeNames.filter { it.endsWith("-Digest", ignoreCase = true) }
                    if (digestNames.isEmpty() || digestNames.any {
                            !it.equals("SHA1-Digest", ignoreCase = true) &&
                                !it.equals("SHA-256-Digest", ignoreCase = true)
                        }
                    ) throw IOException("unsupported F-Droid signer-index digest")
                }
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
                val signers = entry.codeSigners
                if (signers.isNullOrEmpty()) throw IOException("unsigned F-Droid metadata")
                if (signers.size != 1) throw IOException("F-Droid metadata must have one code signer")
                val certificates = signers[0].signerCertPath.certificates
                val certificate = certificates.singleOrNull() as? java.security.cert.X509Certificate
                    ?: throw IOException("F-Droid metadata must have one X.509 certificate")
                if (!sha256(certificate.encoded).equals(expectedFingerprint, ignoreCase = true)) {
                    throw IOException("untrusted F-Droid metadata certificate")
                }
                json = String(bytes, Charsets.UTF_8)
            }
            }
        } catch (e: SecurityException) {
            throw IOException("invalid F-Droid JAR signature", e)
        }
        if (payloadEntries != 1 || json == null) throw IOException("invalid signed F-Droid metadata")
        return json!!
    }

    private fun isJarSignatureMetadata(name: String): Boolean {
        if (!name.startsWith("META-INF/")) return false
        val relative = name.substring("META-INF/".length)
        if (relative.isEmpty() || '/' in relative) return false
        return relative == "MANIFEST.MF" || relative.endsWith(".SF") || relative.endsWith(".RSA") ||
            relative.endsWith(".DSA") || relative.endsWith(".EC") || relative.startsWith("SIG-")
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
        val info = context.packageManager.getPackageArchiveInfo(
            file.absolutePath,
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES,
        ) ?: throw IOException("Android could not read this APK")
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
        // Android 9 reports no signingInfo for some v1+v2 signed archives. The legacy signature
        // field and then the JAR verifier stand in; the comparison below stays exactly as strict.
        val signing = info.signingInfo
        @Suppress("DEPRECATION")
        val legacy = info.signatures
        val current: Set<String> = when {
            signing?.apkContentsSigners?.isNotEmpty() == true ->
                signing.apkContentsSigners.map { sha256(it.toByteArray()) }.toSet()
            !legacy.isNullOrEmpty() ->
                legacy.map { sha256(it.toByteArray()) }.toSet()
            else -> apkV1Certificates(file).map { sha256(it.encoded) }.toSet()
        }
        if (current.isEmpty()) throw IOException("APK is not signed")
        if (expectedSigner.isNotEmpty()) {
            val expected = expectedSigner.lowercase()
            val multi = signing?.hasMultipleSigners() ?: (current.size > 1)
            // The signer index publishes one identity; never accept a subset of a multi-signer APK.
            if (multi || current != setOf(expected)) {
                throw IOException("APK signing certificate does not match F-Droid")
            }
        }
        val signer = current.sorted().joinToString(",")
        return StoreArchive(packageName, info.versionName.orEmpty(), info.longVersionCode, signer)
    }

    /**
     * The platform reports no signing certificates for some v1-signed archives. Verify the JAR
     * signature itself then: JarFile digests every payload entry, each one must carry exactly one
     * code signer with one certificate, and all entries must agree. The caller compares the single
     * certificate with the published signer exactly as for the platform-reported identities.
     */
    internal fun apkV1Certificates(file: File): List<java.security.cert.Certificate> {
        val found = mutableSetOf<java.security.cert.Certificate>()
        try {
            JarFile(file, true).use { jar ->
                val entries = jar.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory || isJarSignatureMetadata(entry.name)) continue
                    val attributes = entry.attributes
                    if (attributes != null && attributes.keys.any { it.toString().equals("MD5-Digest", ignoreCase = true) }) {
                        throw IOException("weak MD5 digest in the APK signature")
                    }
                    // The full read to EOF is what makes JarFile verify the entry's digest.
                    jar.getInputStream(entry).use { input ->
                        val buffer = ByteArray(16 * 1024)
                        while (input.read(buffer) >= 0) { /* verified while streaming */ }
                    }
                    val signers = entry.codeSigners ?: throw IOException("unsigned APK entry ${entry.name}")
                    if (signers.size != 1) throw IOException("APK entry ${entry.name} has more than one code signer")
                    val certificates = signers[0].signerCertPath.certificates
                    val certificate = certificates.singleOrNull()
                        ?: throw IOException("APK entry ${entry.name} does not have one certificate")
                    found += certificate
                }
            }
        } catch (e: SecurityException) {
            throw IOException("invalid APK JAR signature", e)
        }
        if (found.isEmpty()) throw IOException("APK is not signed")
        return found.toList()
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
