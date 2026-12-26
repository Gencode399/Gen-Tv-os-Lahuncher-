package tv.gen.os.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GenStoreTest {
    @Test
    fun githubParserKeepsOnlyOfficialProjectPages() {
        val apps = GenStore.parseGithub(
            """
            {"items":[
              {"id":1,"full_name":"example/app","name":"app","html_url":"https://github.com/example/app",
               "description":"Example","stargazers_count":42,"updated_at":"2026-01-02T03:04:05Z",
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
}
