package tv.gen.os.store

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.zip.ZipFile

class StoreSecurityTest {
    companion object {
        private const val TEST_FINGERPRINT = "0693f51aecd0af085778e36b96408ac9e358e1f8fb81ff416e0ffb914898b8ba"
        private const val LEGACY_TEST_FINGERPRINT = "878b2fbe8c4c6105e39658242371831836ec40ea1ebbea92c9088bb64bfe1490"
    }

    private fun fixture(name: String): File {
        val resource = javaClass.getResource("/fdroid/$name") ?: throw AssertionError("missing fixture $name")
        return File(resource.toURI())
    }

    private fun rewrite(
        source: File,
        extra: Pair<String, ByteArray>? = null,
        transform: (String, ByteArray) -> ByteArray,
    ): File {
        val target = File.createTempFile("gen-jar-test", ".jar")
        target.deleteOnExit()
        ZipFile(source).use { input ->
            JarOutputStream(target.outputStream()).use { output ->
                val entries = input.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    output.putNextEntry(JarEntry(entry.name))
                    output.write(transform(entry.name, input.getInputStream(entry).use { it.readBytes() }))
                    output.closeEntry()
                }
                extra?.let { (name, bytes) ->
                    output.putNextEntry(JarEntry(name))
                    output.write(bytes)
                    output.closeEntry()
                }
            }
        }
        return target
    }

    @Test
    fun validModernSignaturesAndPinnedTestCertificateAreAccepted() {
        listOf("valid-signer-index.jar", "valid-attributes-signer-index.jar").forEach { name ->
            val text = StoreSecurity.readSignedSignerIndex(fixture(name), TEST_FINGERPRINT)
            val signer = JSONObject(text).getJSONObject("org.example.app").getString("signer")
            assertEquals("a".repeat(64), signer)
        }
    }

    @Test
    fun wrongFingerprintIsRejected() {
        assertThrows(IOException::class.java) {
            StoreSecurity.readSignedSignerIndex(fixture("valid-signer-index.jar"), "0".repeat(64))
        }
    }

    @Test
    fun tamperedPayloadIsRejectedAfterReadingToEof() {
        assertThrows(IOException::class.java) {
            StoreSecurity.readSignedSignerIndex(fixture("tampered-signer-index.jar"), TEST_FINGERPRINT)
        }
    }

    @Test
    fun additionalUnsignedPayloadCannotHideBesideSignedEntry() {
        val error = assertThrows(IOException::class.java) {
            StoreSecurity.readSignedSignerIndex(fixture("extra-payload-signer-index.jar"), TEST_FINGERPRINT)
        }
        assertTrue(error.message.orEmpty().contains("unexpected", ignoreCase = true))
    }

    @Test
    fun lowercaseMetaInfCannotDisguiseAnUnsignedPayload() {
        val hidden = rewrite(
            fixture("valid-signer-index.jar"),
            "meta-inf/unsigned.txt" to "not signature metadata".toByteArray(),
        ) { _, bytes -> bytes }
        assertThrows(IOException::class.java) {
            StoreSecurity.readSignedSignerIndex(hidden, TEST_FINGERPRINT)
        }
    }

    @Test
    fun entryNameMustBeExactAndBounded() {
        val valid = fixture("valid-signer-index.jar")
        assertThrows(IOException::class.java) {
            StoreSecurity.readSignedJarEntry(valid, "entry.json", 1024, TEST_FINGERPRINT)
        }
        assertThrows(IOException::class.java) {
            StoreSecurity.readSignedJarEntry(valid, "signer-index.json", 16, TEST_FINGERPRINT)
        }
    }

    @Test
    fun weakDigestIsRejectedBeforeTrustingModernEntry() {
        val weak = rewrite(fixture("valid-signer-index.jar")) { name, bytes ->
            if (name == "META-INF/MANIFEST.MF") {
                String(bytes, Charsets.ISO_8859_1).replace("SHA-256-Digest:", "SHA1-Digest:")
                    .toByteArray(Charsets.ISO_8859_1)
            } else bytes
        }
        val error = assertThrows(IOException::class.java) {
            StoreSecurity.readSignedJarEntry(weak, "signer-index.json", 1024, TEST_FINGERPRINT)
        }
        assertTrue(error.message.orEmpty().contains("weak", ignoreCase = true))
    }

    @Test
    fun legacySignerIndexVerifiesSha1OnlyWithItsPinnedCertificate() {
        val text = StoreSecurity.readSignedSignerIndex(
            fixture("legacy-signer-index.jar"),
            LEGACY_TEST_FINGERPRINT,
        )
        val signer = JSONObject(text).getJSONObject("org.example.app").getString("signer")
        assertEquals("a".repeat(64), signer)
        assertThrows(IOException::class.java) {
            StoreSecurity.readSignedSignerIndex(fixture("legacy-signer-index.jar"), TEST_FINGERPRINT)
        }
        // The same SHA1 bytes must not become acceptable for a modern entry.jar.
        assertThrows(IOException::class.java) {
            StoreSecurity.readSignedJarEntry(
                fixture("legacy-signer-index.jar"),
                "signer-index.json",
                1024,
                LEGACY_TEST_FINGERPRINT,
            )
        }
    }

    @Test
    fun legacySignerIndexStillRejectsMd5AndTampering() {
        val md5 = rewrite(fixture("legacy-signer-index.jar")) { name, bytes ->
            if (name == "META-INF/MANIFEST.MF") {
                String(bytes, Charsets.ISO_8859_1).replace("SHA1-Digest:", "MD5-Digest:")
                    .toByteArray(Charsets.ISO_8859_1)
            } else bytes
        }
        assertThrows(IOException::class.java) {
            StoreSecurity.readSignedSignerIndex(md5, LEGACY_TEST_FINGERPRINT)
        }
        val tampered = rewrite(fixture("legacy-signer-index.jar")) { name, bytes ->
            if (name == "signer-index.json") {
                String(bytes, Charsets.UTF_8).replace("\"signer\":\"a", "\"signer\":\"b")
                    .toByteArray(Charsets.UTF_8)
            } else bytes
        }
        assertThrows(IOException::class.java) {
            StoreSecurity.readSignedSignerIndex(tampered, LEGACY_TEST_FINGERPRINT)
        }
    }

    @Test
    fun unsignedSignerIndexIsRejected() {
        val file = File.createTempFile("gen-signer-index", ".jar")
        file.deleteOnExit()
        JarOutputStream(file.outputStream()).use { jar ->
            jar.putNextEntry(JarEntry("signer-index.json"))
            jar.write("""{"org.example.app":{"signer":"${"a".repeat(64)}"}}""".toByteArray())
            jar.closeEntry()
        }
        assertThrows(IOException::class.java) { StoreSecurity.readSignedSignerIndex(file) }
    }

    @Test
    fun signerFingerprintUsesTheCertificateBytes() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            StoreSecurity.sha256("abc".toByteArray()),
        )
    }
}
