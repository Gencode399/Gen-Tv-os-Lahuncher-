package tv.gen.os.projectivy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectivyIconPacksTest {
    private fun parse(xml: String) = ProjectivyIconPacks.parseAppFilter(xml.byteInputStream())

    @Test
    fun appFilterMapsComponentAndPackageFallback() {
        val mappings = parse(
            """
            <icon-pack>
              <item component="ComponentInfo{com.example/com.example.MainActivity}" drawable="ic_example" />
              <item component="ComponentInfo{com.example/.OtherActivity}" drawable="ic_other" />
            </icon-pack>
            """.trimIndent(),
        )
        assertEquals("ic_example", mappings.components["com.example/com.example.MainActivity"])
        assertEquals("ic_other", mappings.components["com.example/com.example.OtherActivity"])
        assertEquals("ic_example", mappings.packages["com.example"])
    }

    @Test
    fun appFilterAcceptsRelativeAndPackageOnlyItemsAndSkipsMalformedOnes() {
        val mappings = parse(
            """
            <icon-pack>
              <item component="com.example/MainActivity" drawable="ic_main" />
              <item component="com.example.only" drawable="ic_package" />
              <item component="com.example/MissingDrawable" />
              <item drawable="ic_no_component" />
              <item component="not-a-component" drawable="ic_bad" />
            </icon-pack>
            """.trimIndent(),
        )
        assertEquals("ic_main", mappings.components["com.example/com.example.MainActivity"])
        assertEquals("ic_package", mappings.packages["com.example.only"])
        assertNull(mappings.components["com.example/com.example.MissingDrawable"])
        assertNull(mappings.components["not-a-component"])
    }

    @Test
    fun componentNormalizationHandlesComponentInfoAndRelativeNames() {
        assertEquals(
            "com.example/com.example.MainActivity",
            ProjectivyIconPacks.normalizeComponent("ComponentInfo{ com.example/.MainActivity }"),
        )
        assertEquals(
            "com.example/com.example.MainActivity",
            ProjectivyIconPacks.normalizeComponent("com.example/MainActivity"),
        )
    }

    @Test
    fun externalEntitiesAreNotAcceptedFromAPack() {
        val mappings = parse(
            """
            <!DOCTYPE icon-pack [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <icon-pack><item component="com.example/MainActivity" drawable="&xxe;" /></icon-pack>
            """.trimIndent(),
        )
        assertTrue(mappings.components.isEmpty())
    }

    @Test
    fun labelFallbackDoesNotInventAnIconForAnUnknownApp() {
        val mappings = parse(
            """
            <icon-pack>
              <item component="my_app" drawable="ic_my_app" />
              <item component="not-a-component" drawable="ic_bad" />
            </icon-pack>
            """.trimIndent(),
        )
        assertEquals("ic_my_app", mappings.components["my_app"])
        assertEquals("ic_my_app", ProjectivyIconPacks.mappedName(mappings, null, "other.package", "My App"))
        assertNull(ProjectivyIconPacks.mappedName(mappings, null, "other.package", "Unknown App"))
        assertNull(ProjectivyIconPacks.mappedName(mappings, null, "other.package", "Not A Component"))
    }
}
