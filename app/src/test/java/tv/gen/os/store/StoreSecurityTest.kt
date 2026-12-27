package tv.gen.os.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class StoreSecurityTest {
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
