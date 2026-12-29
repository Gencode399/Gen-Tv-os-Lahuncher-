package tv.gen.os.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class StoreInstallerTest {
    private val app = StoreApp(
        id = "fdroid:org.example.app",
        name = "Example",
        summary = "Summary",
        url = "https://f-droid.org/en/packages/org.example.app",
        packageName = "org.example.app",
    )
    private val apk = StoreApk(
        url = "https://f-droid.org/repo/org.example.app_42.apk",
        sha256 = "a".repeat(64),
        size = 1024,
        versionName = "4.2",
        versionCode = 42,
        fileName = "org.example.app_42.apk",
        signer = "b".repeat(64),
    )

    @Test
    fun initialApkAddressMustBeTheExactOfficialObject() {
        assertEquals(apk.url, StoreInstaller.checkedApkUrl(app, apk, apk.url))
        assertFalse(StoreInstaller.expectedApkUri(app, apk, URI("https://example.com/repo/org.example.app_42.apk")))
        assertFalse(StoreInstaller.expectedApkUri(app, apk, URI("http://f-droid.org/repo/org.example.app_42.apk")))
        assertFalse(StoreInstaller.expectedApkUri(app, apk, URI("https://f-droid.org.evil.example/repo/org.example.app_42.apk")))
        assertFalse(StoreInstaller.expectedApkUri(app, apk, URI("https://user@f-droid.org/repo/org.example.app_42.apk")))
        assertFalse(StoreInstaller.expectedApkUri(app, apk, URI("https://f-droid.org:444/repo/org.example.app_42.apk")))
    }

    @Test
    fun redirectCannotChangePackageVersionOrPath() {
        assertFalse(StoreInstaller.expectedApkUri(app, apk, URI("https://f-droid.org/repo/org.example.other_42.apk")))
        assertFalse(StoreInstaller.expectedApkUri(app, apk, URI("https://f-droid.org/repo/org.example.app_43.apk")))
        assertFalse(StoreInstaller.expectedApkUri(app, apk, URI("https://f-droid.org/other/org.example.app_42.apk")))
        assertFalse(StoreInstaller.expectedApkUri(app, apk, URI("https://f-droid.org/repo/../org.example.app_42.apk")))
        assertTrue(StoreInstaller.expectedApkUri(app, apk, URI("https://f-droid.org/repo/org.example.app_42.apk?download=1")))
    }
}
