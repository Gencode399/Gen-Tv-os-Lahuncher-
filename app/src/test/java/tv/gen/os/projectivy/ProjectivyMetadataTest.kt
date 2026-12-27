package tv.gen.os.projectivy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProjectivyMetadataTest {
    @Test
    fun officialManifestResourceReferencesAreResolved() {
        val strings = mapOf(0x7f120001 to "Provider name", 0x7f120002 to "provider-uuid")
        val integers = mapOf(0x7f130001 to 3_600_000L, 0x7f130002 to 17L)
        assertEquals("Provider name", ProjectivyMetadata.string(0x7f120001, strings::get))
        assertEquals("provider-uuid", ProjectivyMetadata.string(0x7f120002, strings::get))
        assertEquals(3_600_000L, ProjectivyMetadata.long(0x7f130001, integers::get))
        assertEquals(17L, ProjectivyMetadata.long(0x7f130002, integers::get))
    }

    @Test
    fun literalMetadataKeepsItsValue() {
        assertEquals("Provider", ProjectivyMetadata.string("Provider"))
        assertEquals(1L, ProjectivyMetadata.long(1))
        assertEquals(3_600_000L, ProjectivyMetadata.long(" 3600000 "))
        assertEquals(17L, ProjectivyMetadata.long(17f))
    }

    @Test
    fun missingResourcesAndMalformedNumbersDoNotBecomeProviderIdentities() {
        assertNull(ProjectivyMetadata.string(0x7f120001))
        assertNull(ProjectivyMetadata.long("not-a-number"))
        assertNull(ProjectivyMetadata.long(null))
    }
}
