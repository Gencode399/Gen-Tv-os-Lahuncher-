package tv.gen.os.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class FdroidIndexParserTest {
    private val apkSha = "a".repeat(64)
    private val signer = "b".repeat(64)

    private fun apk(
        code: Long,
        minSdk: Int = 28,
        maxSdk: Int = Int.MAX_VALUE,
        abis: List<String> = emptyList(),
        channels: List<String> = emptyList(),
        vulnerable: Boolean = false,
    ) = StoreApk(
        url = "https://f-droid.org/repo/org.example.app_$code.apk",
        sha256 = apkSha,
        size = 100,
        versionCode = code,
        fileName = "org.example.app_$code.apk",
        signer = signer,
        minSdkVersion = minSdk,
        maxSdkVersion = maxSdk,
        abis = abis,
        releaseChannels = channels,
        knownVulnerability = vulnerable,
    )

    private fun version(
        code: Int = 42,
        antiFeatures: String = "{}",
        fileSha: String = apkSha,
        signers: String = "[\"$signer\"]",
        multipleSigners: Boolean = false,
        minSdk: Int = 28,
        maxSdk: String = "null",
        abis: String = "[]",
        channels: String = "[\"stable\"]",
    ) = """
        {
          "added": 1798000000000,
          "file": {"name": "/org.example.app_$code.apk", "sha256": "$fileSha", "size": 12345},
          "manifest": {
            "versionName": "4.2",
            "versionCode": $code,
            "usesSdk": {"minSdkVersion": $minSdk, "targetSdkVersion": 35},
            "maxSdkVersion": $maxSdk,
            "signer": {"sha256": $signers, "hasMultipleSigners": $multipleSigners},
            "nativecode": $abis
          },
          "releaseChannels": $channels,
          "antiFeatures": $antiFeatures
        }
    """.trimIndent()

    private fun index(
        versionJson: String,
        key: String = apkSha,
        preferredSigner: String? = signer,
        additionalVersions: String = "",
    ) = """
        {
          "repo": {"address": "https://f-droid.org/repo", "timestamp": 1798000000000},
          "packages": {
            "org.example.app": {
              "metadata": {
                "name": {"en": "Example", "tr": "Örnek"},
                "summary": {"en": "A useful example"},
                "description": {"en": "A longer description"},
                "added": 1700000000000,
                "lastUpdated": 1798000000000,
                "license": "GPL-3.0-only",
                "preferredSigner": ${if (preferredSigner == null) "null" else "\"$preferredSigner\""},
                "categories": ["Utility"],
                "icon": {"en": {"name": "org.example.app/en/icon.png", "sha256": "${"c".repeat(64)}", "size": 100}},
                "featureGraphic": null,
                "tvBanner": null,
                "screenshots": {"phone": {"en": [{"name": "org.example.app/en/phoneScreenshots/1.jpg"}]}}
              },
              "versions": {"$key": $versionJson$additionalVersions}
            }
          }
        }
    """.trimIndent()

    private fun parser() = FdroidIndexParser(sdkInt = 36, supportedAbis = listOf("arm64-v8a"))

    private fun hex(value: Int): String = value.toString(16).padStart(64, '0')

    private fun parseVersions(versions: List<Pair<String, String>>, preferredSigner: String?): StoreApp {
        val entries = versions.joinToString(",") { (key, value) -> "\"$key\": $value" }
        val preference = if (preferredSigner == null) "null" else "\"$preferredSigner\""
        val json = """
            {"packages":{"org.example.app":{
              "metadata":{"name":"Example","preferredSigner":$preference},
              "versions":{$entries}
            }}}
        """.trimIndent()
        return parser().parse(json.byteInputStream()).single()
    }

    private fun parseApp(
        versionJson: String,
        key: String = apkSha,
        preferredSigner: String? = signer,
        additionalVersions: String = "",
    ): StoreApp = parser().parse(
        index(versionJson, key, preferredSigner, additionalVersions).byteInputStream(),
    ).single()

    @Test
    fun liveIndexV2ShapesParseLocalizedMetadataAndApk() {
        val app = parseApp(version(antiFeatures = """{"Ads":{"en":"Advertising"}}"""))
        assertEquals("Example", app.name)
        assertEquals("A useful example", app.summary)
        assertEquals("GPL-3.0-only", app.license)
        assertEquals("https://f-droid.org/repo/org.example.app/en/icon.png", app.icon)
        assertEquals(
            "https://f-droid.org/repo/org.example.app/en/phoneScreenshots/1.jpg",
            app.screenshots.single(),
        )
        val apk = app.apk ?: throw AssertionError("compatible APK was not parsed")
        assertTrue(app.installable)
        assertEquals(42L, apk.versionCode)
        assertEquals("4.2", apk.versionName)
        assertEquals(12345L, apk.size)
        assertEquals(apkSha, apk.sha256)
        assertEquals(signer, apk.signer)
        assertEquals(28, apk.minSdkVersion)
        assertEquals(Int.MAX_VALUE, apk.maxSdkVersion)
        assertEquals("https://f-droid.org/repo/org.example.app_42.apk", apk.url)
    }

    @Test
    fun knownVulnerabilityUsesTheExactOfficialKey() {
        val app = parseApp(version(antiFeatures = """{"KnownVuln":{"en":"Known vulnerability"}}"""))
        assertNull(app.apk)
        assertTrue(!app.installable)
        assertEquals("KnownVuln", FdroidIndexParser.KNOWN_VULNERABILITY)
    }

    @Test
    fun similarAntiFeatureNamesDoNotImpersonateTheOfficialKey() {
        listOf("KnownVulnerability", "knownvuln", "KnownVulnExtra").forEach { name ->
            val app = parseApp(version(antiFeatures = """{"$name":{"en":"other"}}"""))
            assertNotNull(name, app.apk)
        }
    }

    @Test
    fun nullOrWrongAntiFeaturesFailsClosed() {
        assertThrows(IOException::class.java) { parseApp(version(antiFeatures = "null")) }
        assertThrows(IOException::class.java) { parseApp(version(antiFeatures = "[]")) }
        assertThrows(IOException::class.java) { parseApp(version(antiFeatures = "\"KnownVuln\"")) }
        assertThrows(IOException::class.java) { parseApp(version(channels = "null")) }
        assertThrows(IOException::class.java) { parseApp(version(abis = "null")) }
    }

    @Test
    fun versionKeyHashAndSignerMustMatch() {
        val other = "d".repeat(64)
        assertNull(parseApp(version(), key = other).apk)
        assertNull(parseApp(version(fileSha = other)).apk)
        assertNull(parseApp(version(signers = "[\"$signer\", \"$other\"]")).apk)
        assertNull(parseApp(version(multipleSigners = true)).apk)
        assertNull(parseApp("null").apk)
    }

    @Test
    fun preferredSignerSelectsTheNewestMatchingVersion() {
        val other = "d".repeat(64)
        assertNull(parseApp(version(), preferredSigner = other).apk)
        val older = version(code = 41, fileSha = other, signers = "[\"$other\"]")
        val app = parseApp(
            version(),
            preferredSigner = other,
            additionalVersions = ", \"$other\": $older",
        )
        assertEquals(41L, app.apk?.versionCode)
        assertEquals(other, app.apk?.signer)
        val versionsFirst = """
            {"packages":{"org.example.app":{
              "versions":{"$apkSha":${version()},"$other":$older},
              "metadata":{"name":{"en":"Example"},"added":1,"lastUpdated":1,"preferredSigner":"$other"}
            }}}
        """.trimIndent()
        assertEquals(41L, parser().parse(versionsFirst.byteInputStream()).single().apk?.versionCode)
        assertNull(parseApp(version(), preferredSigner = "not-a-signer").apk)
        assertNull(parseApp(version(), preferredSigner = "").apk)
    }

    @Test
    fun preferredSignerIsOrderIndependentBeyondEightSigners() {
        val entries = (0 until 12).map { index ->
            val hash = hex(0x1000 + index)
            val signer = hex(index + 1)
            hash to version(code = 100 + index, fileSha = hash, signers = "[\"$signer\"]")
        }.toMutableList()
        val preferred = hex(12)
        // A second version for the preferred signer must win over its older version, while
        // an even newer version from another signer must not be selected.
        val preferredNewHash = hex(0x2000)
        entries += (preferredNewHash to version(code = 120, fileSha = preferredNewHash, signers = "[\"$preferred\"]"))
        val otherHash = hex(0x3000)
        entries += (otherHash to version(code = 999, fileSha = otherHash, signers = "[\"${hex(1)}\"]"))

        listOf(entries, entries.reversed()).forEach { ordered ->
            val app = parseVersions(ordered, preferred)
            assertEquals(120L, app.apk?.versionCode)
            assertEquals(preferred, app.apk?.signer)
        }
        // Null is the official client's "no signer restriction" value, not "no candidate".
        assertEquals(999L, parseVersions(entries, null).apk?.versionCode)
    }

    @Test
    fun parsedVersionsHonorDeviceAndChannelEligibility() {
        assertNull(parseApp(version(minSdk = 99)).apk)
        assertNull(parseApp(version(maxSdk = "35")).apk)
        assertNull(parseApp(version(abis = "[\"x86\"]")).apk)
        assertNull(parseApp(version(channels = "[\"beta\"]")).apk)
        assertNotNull(parseApp(version(channels = "[\"STABLE\"]")).apk)
    }

    @Test
    fun nullPackageContainersAreHandledWithoutInventingApps() {
        assertTrue(parser().parse("""{"packages":null}""".byteInputStream()).isEmpty())
        assertTrue(parser().parse(
            """{"packages":{"org.example.app":{"metadata":null,"versions":{}}}}""".byteInputStream(),
        ).isEmpty())
    }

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
        assertNull(FdroidIndexParser.selectApk(listOf(apk(8, maxSdk = 35)), 36, listOf("arm64-v8a")))
        assertNull(FdroidIndexParser.selectApk(listOf(apk(8, channels = listOf("beta"))), 36, listOf("arm64-v8a")))
        assertNull(FdroidIndexParser.selectApk(listOf(apk(8, vulnerable = true)), 36, listOf("arm64-v8a")))
        assertNull(FdroidIndexParser.selectApk(listOf(apk(8, abis = listOf("arm64-v8a"))), 36, emptyList()))
        assertEquals(8L, FdroidIndexParser.selectApk(listOf(apk(8)), 36, emptyList())?.versionCode)
    }
}
