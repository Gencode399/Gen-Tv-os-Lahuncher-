package tv.gen.os.store

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException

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
        assertTrue(StoreNet.isPublicAddress(InetAddress.getByName("2001:4860:4860::8888")))
        assertTrue(StoreNet.isPublicAddress(InetAddress.getByName("::ffff:8.8.8.8")))
        listOf(
            "0.0.0.0", "10.0.0.1", "127.0.0.1", "169.254.1.1", "172.16.0.1",
            "192.168.1.1", "100.64.0.1", "198.18.0.1", "224.0.0.1",
            "192.0.0.1", "192.0.2.1", "192.88.99.1", "198.51.100.1", "203.0.113.1",
            "::", "::1", "::127.0.0.1", "fc00::1", "fd00::1", "fe80::1", "fec0::1",
            "ff02::1", "::ffff:127.0.0.1", "64:ff9b::127.0.0.1", "100::1",
            "2001:db8::1", "2001::1", "2002::1", "3fff::1",
        ).forEach { value ->
            assertFalse(value, StoreNet.isPublicAddress(InetAddress.getByName(value)))
        }
    }

    @Test
    fun ipv6ProtocolAssignmentBoundaryUsesTheSecondWord() {
        assertFalse(StoreNet.isPublicAddress(InetAddress.getByName("2001:1ff:ffff::1")))
        assertFalse(StoreNet.isPublicAddress(InetAddress.getByName("2001:1ff::1")))
        assertTrue(StoreNet.isPublicAddress(InetAddress.getByName("2001:200::1")))
        assertTrue(StoreNet.isPublicAddress(InetAddress.getByName("2001:4860:4860::8888")))
    }

    @Test
    fun tlsAndCertificateFailuresNeverBecomeTransportFallbacks() {
        assertTrue(StoreNet.classifyFailure(SSLHandshakeException("bad certificate")) is UnsafeDownloadException)
        assertTrue(StoreNet.classifyFailure(IOException("wrapped", CertificateException("bad chain"))) is UnsafeDownloadException)
        assertTrue(StoreNet.classifyFailure(TransportException(SSLHandshakeException("wrapped TLS"))) is UnsafeDownloadException)
        assertTrue(StoreNet.classifyFailure(IOException("timeout")) is TransportException)
    }

    @Test
    fun wrappedPolicyFailuresNeverBecomeTransportFallbacks() {
        val policy = UnsafeDownloadException("non-public DNS answer")
        assertSame(policy, StoreNet.findPolicyFailure(IOException("wrapped", IOException("again", policy))))
        assertNull(StoreNet.findPolicyFailure(IOException("network failed")))
    }

    @Test
    fun downloadedBytesMustMatchSignedSizeAndHash() {
        val hash = "a".repeat(64)
        StoreNet.verifyDownload(123, hash, 123, hash.uppercase())
        StoreNet.verifyDownload(123, "", 0, "")
        assertThrows(UnsafeDownloadException::class.java) { StoreNet.verifyDownload(122, hash, 123, hash) }
        assertThrows(UnsafeDownloadException::class.java) { StoreNet.verifyDownload(123, "b".repeat(64), 123, hash) }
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
