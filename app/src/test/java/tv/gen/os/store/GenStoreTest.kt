package tv.gen.os.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.time.YearMonth

class GenStoreTest {
    private fun app(
        packageName: String = "org.example.app",
        name: String = "Example",
        categories: List<String> = listOf("Tools"),
        updated: Long = 1_767_225_600_000L,
    ) = StoreApp(
        id = "fdroid:$packageName",
        name = name,
        summary = "Summary",
        description = "A local description",
        url = "https://f-droid.org/en/packages/$packageName",
        packageName = packageName,
        category = GenStore.categoryFor(categories),
        categories = categories,
        updatedEpochMs = updated,
        icon = "https://f-droid.org/repo/$packageName/icon.png",
    )

    @Test
    fun artworkAlwaysResolvesToPngOrJpegOnFdroidOrigin() {
        assertEquals(
            "https://f-droid.org/repo/org.example.app/en-US/phoneScreenshots/1.jpg",
            GenStore.officialImage("https://ftp.fau.de/fdroid/repo/org.example.app/en-US/phoneScreenshots/1.jpg?mirror=1"),
        )
        assertEquals("", GenStore.officialImage("http://f-droid.org/repo/org.example.app/icon.png"))
        assertEquals("", GenStore.officialImage("https://example.com/icon.png"))
        assertEquals("", GenStore.officialImage("https://f-droid.org/assets/icon.svg"))
        assertEquals("", GenStore.officialImage("https://user@ftp.fau.de/fdroid/repo/org.example.app/icon.png"))
        assertEquals("", GenStore.officialImage("https://f-droid.org/repo/../secret.png"))
    }

    @Test
    fun signedIndexObjectNamesStayCanonicalAndBounded() {
        assertEquals(
            "https://f-droid.org/repo/org.example.app/en-US/icon.png",
            GenStore.officialRepoObject("/org.example.app/en-US/icon.png", setOf("png")),
        )
        assertEquals(
            "https://f-droid.org/repo/org.example.app_42.apk",
            GenStore.officialRepoObject("/org.example.app_42.apk", setOf("apk")),
        )
        assertEquals("", GenStore.officialRepoObject("https://example.com/repo/org.example.app/icon.png", setOf("png")))
        assertEquals("", GenStore.officialRepoObject("/../secret.png", setOf("png")))
        assertEquals("", GenStore.officialRepoObject("/org.example.app/icon.svg", setOf("png")))
    }

    @Test
    fun monthlyRankingIsDeterministicAndUsesMetadata() {
        val december = YearMonth.of(2026, 12)
        val january = YearMonth.of(2027, 1)
        val apps = listOf(
            app("org.example.one", "One", listOf("Tools"), updated = 1_767_225_600_000L),
            app("org.example.two", "Two", listOf("Games"), updated = 1_767_225_600_000L),
            app("org.example.three", "Three", listOf("Tools"), updated = 1_000_000_000_000L),
        )
        val first = GenStore.monthlyOrder(december, apps).map { it.id }
        assertEquals(first, GenStore.monthlyOrder(december, apps.reversed()).map { it.id })
        assertEquals(first, GenStore.monthlyOrder(december, apps).map { it.id })
        assertNotEquals(
            GenStore.monthlyScore(december, apps[0]),
            GenStore.monthlyScore(january, apps[0]),
        )
        assertNotEquals(
            GenStore.monthlyScore(december, apps[0]),
            GenStore.monthlyScore(december, apps[2]),
        )
    }

    @Test
    fun localSearchUsesCategoriesAndTextWithoutAnotherCatalog() {
        val apps = listOf(
            app("org.example.tools", "Packet Tools", listOf("System")),
            app("org.example.game", "Packet Game", listOf("Action Game")),
        )
        val games = GenStore.localSearch(apps, "packet", "games", YearMonth.of(2026, 12))
        assertEquals(listOf("fdroid:org.example.game"), games.map { it.id })
        val tools = GenStore.localSearch(apps, "packet", "apps", YearMonth.of(2026, 12))
        assertEquals(listOf("fdroid:org.example.tools"), tools.map { it.id })
        assertTrue(GenStore.localSearch(apps, "missing", "discover").isEmpty())
    }

    @Test
    fun packagePageLinksAreCanonical() {
        assertEquals("org.example.app", GenStore.fdroidPackageName(URI("https://f-droid.org/packages/org.example.app")))
        assertEquals("org.example.app", GenStore.fdroidPackageName(URI("https://f-droid.org/tr/packages/org.example.app")))
        assertNull(GenStore.fdroidPackageName(URI("https://f-droid.org/evil/packages/org.example.app")))
        assertNull(GenStore.fdroidPackageName(URI("https://f-droid.org/en/packages/org.example.app?utm=tracker")))
        assertNull(GenStore.fdroidPackageName(URI("https://example.com/packages/org.example.app")))
    }

    @Test
    fun libraryRoundTripKeepsArtworkButNotStaleApk() {
        val original = app().copy(
            featureGraphic = "https://f-droid.org/repo/org.example.app/feature.png",
            tvBanner = "https://f-droid.org/repo/org.example.app/banner.png",
            screenshots = listOf("https://f-droid.org/repo/org.example.app/phoneScreenshots/1.png"),
            apk = StoreApk(
                "https://f-droid.org/repo/org.example.app_1.apk",
                sha256 = "a".repeat(64),
                size = 1234,
                versionCode = 1,
                signer = "b".repeat(64),
            ),
        )
        val restored = StoreLibrary.fromJson(StoreLibrary.toJson(original))!!
        assertEquals(original.packageName, restored.packageName)
        assertEquals(original.source, restored.source)
        assertEquals(original.featureGraphic, restored.featureGraphic)
        assertEquals(original.tvBanner, restored.tvBanner)
        assertEquals(original.screenshots, restored.screenshots)
        assertNull(restored.apk)
    }

    @Test
    fun libraryDoesNotMigrateGithubEntries() {
        val old = StoreLibrary.toJson(app()).put("source", "github").put("url", "https://github.com/example/app")
        assertNull(StoreLibrary.fromJson(old))
    }
}
