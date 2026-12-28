package tv.gen.os.store

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.URI

class StoreNetTest {
    @Test
    fun onlyCanonicalFdroidHttpsAuthoritiesPass() {
        assertTrue(StoreNet.isFdroidHttps(URI("https://f-droid.org/repo/index-v2.json")))
        assertTrue(StoreNet.isFdroidHttps(URI("https://f-droid.org:443/repo/index-v2.json")))
        assertFalse(StoreNet.isFdroidHttps(URI("https://f-droid.org:444/repo/index-v2.json")))
        assertFalse(StoreNet.isFdroidHttps(URI("https://f-droid.org@evil.example/repo/index-v2.json")))
        assertFalse(StoreNet.isFdroidHttps(URI("https://evil.example/repo/index-v2.json")))
        assertFalse(StoreNet.isFdroidHttps(URI("http://f-droid.org/repo/index-v2.json")))
    }

    @Test
    fun dnsAnswersMustAllBePublic() {
        assertTrue(StoreNet.isPublicAddress(InetAddress.getByName("1.1.1.1")))
        assertTrue(StoreNet.isPublicAddress(InetAddress.getByName("2606:4700:4700::1111")))
        listOf(
            "0.0.0.0", "10.0.0.1", "127.0.0.1", "169.254.1.1", "172.16.0.1",
            "192.168.1.1", "100.64.0.1", "198.18.0.1", "224.0.0.1",
            "::", "::1", "fc00::1", "fd00::1", "fe80::1", "ff02::1", "::ffff:127.0.0.1",
        ).forEach { value ->
            assertFalse(value, StoreNet.isPublicAddress(InetAddress.getByName(value)))
        }
    }

    @Test
    fun downloadedBytesMustMatchSignedSizeAndHash() {
        val hash = "a".repeat(64)
        StoreNet.verifyDownload(123, hash, 123, hash.uppercase())
        StoreNet.verifyDownload(123, "", 0, "")
        assertThrows(IOException::class.java) { StoreNet.verifyDownload(122, hash, 123, hash) }
        assertThrows(IOException::class.java) { StoreNet.verifyDownload(123, "b".repeat(64), 123, hash) }
    }

    @Test
    fun repositoryMetadataRedirectsStayOnTheExactObject() {
        assertTrue(StoreSecurity.isRepoFile(URI("https://f-droid.org/repo/entry.jar"), "entry.jar"))
        assertTrue(StoreSecurity.isRepoFile(URI("https://f-droid.org/repo/entry.jar?download=1"), "entry.jar"))
        assertFalse(StoreSecurity.isRepoFile(URI("https://f-droid.org/repo/other.jar"), "entry.jar"))
        assertFalse(StoreSecurity.isRepoFile(URI("https://f-droid.org/repo/../entry.jar"), "entry.jar"))
        assertFalse(StoreSecurity.isRepoFile(URI("https://example.com/repo/entry.jar"), "entry.jar"))
        assertFalse(StoreSecurity.isRepoFile(URI("https://f-droid.org/repo/entry.jar#fragment"), "entry.jar"))
    }
}
