package tv.gen.os.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenStoreTest {
    @Test
    fun githubParserKeepsOnlyOfficialProjectPages() {
        val apps = GenStore.parseGithub(
            """
            {"items":[
              {"id":1,"full_name":"example/app","name":"app","html_url":"https://github.com/example/app",
               "description":"Example for Android","stargazers_count":42,"updated_at":"2026-01-02T03:04:05Z",
               "language":"Kotlin","license":{"spdx_id":"MIT"},"owner":{"avatar_url":"https://avatars.githubusercontent.com/u/1"}},
              {"id":2,"full_name":"example/evil","name":"evil","html_url":"https://github.com.evil.example/example/evil"},
              {"id":3,"full_name":"example/fork","name":"fork","html_url":"https://github.com/example/fork","fork":true}
            ]}
            """.trimIndent(),
        )
        assertEquals(1, apps.size)
        val app = apps.single()
        assertEquals("https://github.com/example/app", app.url)
        assertEquals("https://github.com/example/app/releases", app.releasesUrl)
        assertEquals(42, app.stars)
        assertEquals("MIT", app.license)
        assertTrue(app.android)
    }

    @Test
    fun fdroidParserKeepsPackageMetadataButNotUnsafeImages() {
        val apps = GenStore.parseFdroid(
            """
            {"apps":[
              {"name":"Example","summary":"A test app","url":"https://f-droid.org/en/packages/org.example.app",
               "icon":"http://insecure.example/icon.png"},
              {"name":"Evil","url":"https://f-droid.org.evil.example/en/packages/org.example.evil"}
            ]}
            """.trimIndent(),
        )
        assertEquals(1, apps.size)
        assertEquals("org.example.app", apps.single().packageName)
        assertEquals("", apps.single().icon)
        assertEquals(null, apps.single().releasesUrl)
    }

    @Test
    fun githubReleaseRequiresOfficialApkSizeAndSha256() {
        val release = """
            {"tag_name":"v1.2.3","draft":false,"prerelease":false,"assets":[
              {"name":"good.apk","browser_download_url":"https://github.com/example/app/releases/download/v1.2.3/good.apk",
               "size":12345,"digest":"sha256:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"},
              {"name":"no-digest.apk","browser_download_url":"https://github.com/example/app/releases/download/v1.2.3/no-digest.apk",
               "size":12345},
              {"name":"evil.apk","browser_download_url":"https://example.com/evil.apk","size":12345,
               "digest":"sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"}
            ]}
        """.trimIndent()
        val apk = GenStore.parseGithubReleaseApk(release, "https://github.com/example/app")!!
        assertEquals("good.apk", apk.fileName)
        assertEquals(12345L, apk.size)
        assertEquals("a".repeat(64), apk.sha256)
        assertEquals("v1.2.3", apk.versionName)
    }

    @Test
    fun githubReleaseRejectsDraftAndMissingDigest() {
        val release = """{"tag_name":"v1","draft":true,"assets":[{"name":"app.apk",
            "browser_download_url":"https://github.com/example/app/releases/download/v1/app.apk","size":1,
            "digest":"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}]}"""
        assertNull(GenStore.parseGithubReleaseApk(release, "https://github.com/example/app"))
        val unsigned = """{"tag_name":"v1","assets":[{"name":"app.apk",
            "browser_download_url":"https://github.com/example/app/releases/download/v1/app.apk","size":1}]}"""
        assertNull(GenStore.parseGithubReleaseApk(unsigned, "https://github.com/example/app"))
    }

    @Test
    fun fdroidPageLinksStayOnTheRequestedPackage() {
        val page = """
            <a href="https://f-droid.org/repo/org.example.app_42.apk">Download</a>
            <a href="/repo/org.example.app_41.apk">Older</a>
            <a href="/repo/org.example.other_42.apk">Other package</a>
            <a href="https://example.com/org.example.app_42.apk">External</a>
        """.trimIndent()
        val links = GenStore.fdroidApkLinks(page, "https://f-droid.org/en/packages/org.example.app", "org.example.app")
        assertEquals(2, links.size)
        assertTrue(links.all { it.url.startsWith("https://f-droid.org/repo/org.example.app_") })
        assertTrue(links.any { it.fileName == "org.example.app_42.apk" })
    }

    @Test
    fun featuredCatalogIsBoundedAndSourceFiltered() {
        assertTrue(GenStore.featured().size <= GenStore.MAX_RESULTS)
        assertTrue(GenStore.featured(StoreSource.GITHUB).isNotEmpty())
        assertTrue(GenStore.featured(StoreSource.GITHUB).all { it.source == StoreSource.GITHUB })
        assertTrue(GenStore.featured(StoreSource.FDROID).all { it.source == StoreSource.FDROID })
    }

    @Test
    fun releaseLinksDoNotDoubleTheSlash() {
        val app = StoreApp("github:example/app", "app", "", StoreSource.GITHUB, "https://github.com/example/app/")
        assertEquals("https://github.com/example/app/releases", app.releasesUrl)
    }

    @Test
    fun libraryRoundTripKeepsInstallIdentityButNotStaleApk() {
        val app = StoreApp("fdroid:org.example.app", "Example", "Summary", StoreSource.FDROID,
            "https://f-droid.org/en/packages/org.example.app", packageName = "org.example.app",
            apk = StoreApk("https://f-droid.org/repo/org.example.app_1.apk", signer = "a".repeat(64)))
        val restored = StoreLibrary.fromJson(StoreLibrary.toJson(app))!!
        assertEquals(app.packageName, restored.packageName)
        assertEquals(app.source, restored.source)
        assertNull(restored.apk)
    }
}
