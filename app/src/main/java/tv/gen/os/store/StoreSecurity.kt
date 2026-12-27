package tv.gen.os.store

import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONObject
import tv.gen.os.cinema.Http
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

/**
 * Checks the bytes before Android sees them. F-Droid's signer index is a signed JAR, not the
 * display-only per-package API; its signature is verified before any fingerprint is trusted.
 */
object StoreSecurity {
    /** The repository key pinned by F-Droid's official client and release-key documentation. */
    private const val FDROID_REPO_SIGNER_SHA256 = "43238d512c1e5eb2d6569f4a3afbf5523418b82e0a3ed1552770abb9a9c9ccab"
    private const val MAX_SIGNER_INDEX_BYTES = 8 * 1024 * 1024
    private val signerCache = HashMap<String, String>()

    @Synchronized
    fun fdroidSigner(context: Context, packageName: String): String {
        signerCache[packageName]?.let { return it }
        if (!packageName.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))) {
            throw IOException("invalid F-Droid package name")
        }
        val jarFile = File(context.cacheDir, "fdroid-signer-index.jar")
        try {
            // Http.bytes has a small response limit, which is intentional for this metadata file.
            jarFile.writeBytes(Http.bytes("https://f-droid.org/repo/signer-index.jar"))
            val json = readSignedSignerIndex(jarFile)
            val root = JSONObject(json)
            val signer = root.optJSONObject(packageName)?.optString("signer").orEmpty().lowercase()
            if (!signer.matches(Regex("[0-9a-f]{64}"))) throw IOException("F-Droid signer is not published")
            signerCache[packageName] = signer
            return signer
        } finally {
            jarFile.delete()
        }
    }

    /** Verify the signed entry and pin its signer before returning signer-index.json. */
    internal fun readSignedSignerIndex(file: File): String {
        var json: String? = null
        var signedEntries = 0
        JarFile(file, true).use { jar ->
            val entries = jar.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val bytes = jar.getInputStream(entry).use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                        if (out.size() > MAX_SIGNER_INDEX_BYTES) throw IOException("F-Droid signer index is too large")
                    }
                    out.toByteArray()
                }
                if (entry.name == "signer-index.json" || entry.name.endsWith("/signer-index.json")) {
                    val certificates = entry.certificates
                    if (certificates.isNullOrEmpty()) throw IOException("unsigned F-Droid signer index")
                    // A JAR can be validly signed by an attacker. Trust only F-Droid's pinned
                    // repository certificate, not merely the fact that some signature exists.
                    if (certificates.size != 1 || sha256(certificates[0].encoded) != FDROID_REPO_SIGNER_SHA256) {
                        throw IOException("untrusted F-Droid signer index certificate")
                    }
                    json = String(bytes, Charsets.UTF_8)
                    signedEntries++
                }
            }
        }
        if (signedEntries != 1 || json == null) throw IOException("invalid F-Droid signer index")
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
    ): StoreArchive {
        if (expectedSize > 0 && file.length() != expectedSize) throw IOException("APK size does not match the release")
        if (expectedSha256.isNotEmpty() && sha256(file) != expectedSha256.lowercase()) {
            throw IOException("APK SHA-256 does not match the release")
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
        val signing = info.signingInfo ?: throw IOException("APK is not signed")
        val currentSigners = signing.apkContentsSigners ?: throw IOException("APK is not signed")
        if (currentSigners.isEmpty()) throw IOException("APK is not signed")
        val current = currentSigners.map { sha256(it.toByteArray()) }.toSet()
        if (expectedSigner.isNotEmpty()) {
            val expected = expectedSigner.lowercase()
            // A multiple-signer package has one identity: the complete set. The F-Droid
            // signer index publishes one fingerprint, so accept only an exact single-signer match.
            if (signing.hasMultipleSigners() || current != setOf(expected)) {
                throw IOException("APK signing certificate does not match F-Droid")
            }
        }
        val signer = current.sorted().joinToString(",")
        return StoreArchive(packageName, info.versionName.orEmpty(), info.versionCode.toLong(), signer)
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
