package tv.gen.os.store

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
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
}
