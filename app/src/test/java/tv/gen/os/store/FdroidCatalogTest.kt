package tv.gen.os.store

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FdroidCatalogTest {
    @Test
    fun signerMapRejectsMismatchButAllowsAnUnpublishedPackage() {
        val signer = "a".repeat(64)
        assertTrue(FdroidCatalog.signerAgreement(signer, null))
        assertTrue(FdroidCatalog.signerAgreement(signer, signer.uppercase()))
        assertFalse(FdroidCatalog.signerAgreement(signer, "b".repeat(64)))
        assertFalse(FdroidCatalog.signerAgreement(signer, ""))
    }
}
