package tv.gen.os.avatar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarMeshTest {
    @Test
    fun sphereHasInterleavedVerticesAndValidTriangles() {
        val mesh = AvatarMesh.sphere(20, 12)
        assertEquals((20 + 1) * (12 + 1) * 6, mesh.vertices.size)
        assertEquals(20 * 12 * 6, mesh.indices.size)
        assertValid(mesh)
    }

    @Test
    fun everyStyleBuildsValidOriginalGeometry() {
        for (hair in 0 until AvatarConfig.HAIRS) {
            for (accessory in 0 until AvatarConfig.ACCESSORIES) {
                val parts = AvatarMesh.build(AvatarConfig(hair = hair, accessory = accessory))
                assertTrue(parts.isNotEmpty())
                parts.forEach { part ->
                    assertEquals(3, part.offset.size)
                    assertEquals(3, part.scale.size)
                    assertTrue(part.scale.all { it > 0f })
                    assertValid(part.mesh)
                }
            }
        }
    }

    @Test
    fun hairstyleChangesTheMeshInsteadOfOnlyALabel() {
        assertNotEquals(AvatarMesh.build(AvatarConfig(hair = 0)).size, AvatarMesh.build(AvatarConfig(hair = 1)).size)
    }

    private fun assertValid(mesh: AvatarMeshData) {
        assertTrue(mesh.vertices.isNotEmpty())
        assertTrue(mesh.indices.isNotEmpty())
        assertEquals(0, mesh.indices.size % 3)
        assertTrue(mesh.vertices.all { it.isFinite() })
        val vertexCount = mesh.vertices.size / 6
        assertTrue(mesh.indices.all { it.toInt() in 0 until vertexCount })
    }
}
