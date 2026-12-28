package tv.gen.os.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FdroidIndexParserTest {
    private fun apk(code: Long, minSdk: Int = 28, abis: List<String> = emptyList(), channels: List<String> = emptyList()) =
        StoreApk(
            url = "https://f-droid.org/repo/org.example.app_$code.apk",
            sha256 = "a".repeat(64),
            size = 100,
            versionCode = code,
            fileName = "org.example.app_$code.apk",
            signer = "b".repeat(64),
            minSdkVersion = minSdk,
            abis = abis,
            releaseChannels = channels,
        )

    @Test
    fun selectionHonorsSdkAbiAndStableChannels() {
        val selected = FdroidIndexParser.selectApk(
            listOf(
                apk(1),
                apk(2, minSdk = 99),
                apk(3, channels = listOf("beta")),
                apk(4, abis = listOf("arm64-v8a")),
                apk(4),
            ),
            sdkInt = 36,
            supportedAbis = listOf("arm64-v8a"),
        )
        // Version 4 is stable and compatible; the universal binary wins the equal-version tie.
        assertEquals(4L, selected?.versionCode)
        assertEquals(emptyList<String>(), selected?.abis)
    }

    @Test
    fun noCompatibleVersionMeansNoInstallAuthority() {
        assertNull(FdroidIndexParser.selectApk(listOf(apk(8, minSdk = 99)), 36, listOf("arm64-v8a")))
    }
}
