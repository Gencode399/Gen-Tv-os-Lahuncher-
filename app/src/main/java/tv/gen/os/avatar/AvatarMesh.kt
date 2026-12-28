package tv.gen.os.avatar

import kotlin.math.cos
import kotlin.math.sin

internal data class AvatarMeshData(val vertices: FloatArray, val indices: ShortArray)
internal data class AvatarPart(
    val mesh: AvatarMeshData,
    val color: Int,
    val group: Int,
    val offset: FloatArray,
    val scale: FloatArray,
)

/** Procedural triangle geometry for the original Gen avatar. */
internal object AvatarMesh {
    const val BODY = 0
    const val HEAD = 1

    fun build(config: AvatarConfig): List<AvatarPart> {
        val c = config.normalized()
        val sphere = sphere(20, 12)
        val small = sphere(12, 8)
        val ring = torus(24, 8)
        val parts = ArrayList<AvatarPart>()
        fun add(mesh: AvatarMeshData, color: Int, group: Int, x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float) {
            parts += AvatarPart(mesh, color, group, floatArrayOf(x, y, z), floatArrayOf(sx, sy, sz))
        }
        val skin = AvatarPalette.SKIN[c.skin]
        val hair = AvatarPalette.HAIR_COLOR[c.hairColor]
        val outfit = AvatarPalette.OUTFIT[c.outfit]

        // Body, neck and a small original collar.
        add(sphere, outfit, BODY, 0f, -0.38f, 0f, 0.84f, 0.74f, 0.42f)
        add(sphere, skin, BODY, 0f, 0.30f, 0f, 0.20f, 0.30f, 0.20f)
        add(small, -1, BODY, -0.18f, 0.12f, 0.36f, 0.24f, 0.10f, 0.08f)
        add(small, -1, BODY, 0.18f, 0.12f, 0.36f, 0.24f, 0.10f, 0.08f)

        // Head and ears share the animated head group.
        add(sphere, skin, HEAD, 0f, 1.00f, 0f, 0.62f, 0.72f, 0.58f)
        add(small, skin, HEAD, -0.60f, 1.00f, 0f, 0.12f, 0.18f, 0.10f)
        add(small, skin, HEAD, 0.60f, 1.00f, 0f, 0.12f, 0.18f, 0.10f)

        when (c.hair) {
            0 -> {
                add(sphere, hair, HEAD, 0f, 1.40f, -0.03f, 0.66f, 0.40f, 0.61f)
                add(small, hair, HEAD, -0.48f, 1.16f, -0.03f, 0.18f, 0.34f, 0.50f)
                add(small, hair, HEAD, 0.48f, 1.16f, -0.03f, 0.18f, 0.34f, 0.50f)
            }
            1 -> add(sphere, hair, HEAD, 0f, 1.46f, -0.02f, 0.64f, 0.28f, 0.60f)
            2 -> {
                add(sphere, hair, HEAD, 0f, 1.43f, -0.03f, 0.65f, 0.32f, 0.60f)
                for (i in 0 until 10) {
                    val angle = i * Math.PI.toFloat() * 2f / 10f
                    add(small, hair, HEAD, cos(angle) * 0.49f, 1.40f + 0.07f * sin(angle * 2f), sin(angle) * 0.44f,
                        0.18f, 0.18f, 0.18f)
                }
            }
            3 -> {
                add(sphere, hair, HEAD, 0f, 1.40f, -0.04f, 0.66f, 0.40f, 0.61f)
                add(sphere, hair, HEAD, -0.50f, 0.88f, -0.08f, 0.20f, 0.76f, 0.46f)
                add(sphere, hair, HEAD, 0.50f, 0.88f, -0.08f, 0.20f, 0.76f, 0.46f)
                add(sphere, hair, HEAD, 0f, 0.92f, -0.42f, 0.54f, 0.72f, 0.20f)
            }
            else -> add(sphere, hair, HEAD, 0f, 1.50f, -0.01f, 0.635f, 0.17f, 0.585f)
        }

        // Friendly eyes, brows, nose and mouth.
        for (side in listOf(-1f, 1f)) {
            add(small, -1, HEAD, side * 0.22f, 1.08f, 0.535f, 0.13f, 0.09f, 0.055f)
            add(small, AvatarPalette.EYE[c.eyes], HEAD, side * 0.22f, 1.08f, 0.582f, 0.055f, 0.055f, 0.025f)
            add(small, 0xff17151a.toInt(), HEAD, side * 0.22f, 1.08f, 0.604f, 0.025f, 0.035f, 0.012f)
            add(small, hair, HEAD, side * 0.22f, 1.25f, 0.54f, 0.15f, 0.025f, 0.025f)
        }
        add(small, skin, HEAD, 0f, 0.94f, 0.59f, 0.09f, 0.12f, 0.10f)
        add(small, 0xff8f4f55.toInt(), HEAD, 0f, 0.74f, 0.55f, 0.16f, 0.035f, 0.025f)

        if (c.accessory > 0) {
            val frame = if (c.accessory == 2) 0xff11151c.toInt() else 0xff4b3a2c.toInt()
            for (side in listOf(-1f, 1f)) {
                if (c.accessory == 2) add(small, 0xff263243.toInt(), HEAD, side * 0.22f, 1.08f, 0.615f, 0.14f, 0.10f, 0.025f)
                add(ring, frame, HEAD, side * 0.22f, 1.08f, 0.64f, 0.17f, 0.13f, 0.12f)
                add(small, frame, HEAD, side * 0.43f, 1.08f, 0.43f, 0.03f, 0.025f, 0.22f)
            }
            add(small, frame, HEAD, 0f, 1.08f, 0.64f, 0.10f, 0.025f, 0.025f)
        }
        return parts
    }

    /** Interleaved position (3) and normal (3), with triangle indices. */
    fun sphere(segments: Int, rings: Int): AvatarMeshData {
        val vertices = ArrayList<Float>((segments + 1) * (rings + 1) * 6)
        val indices = ArrayList<Short>(segments * rings * 6)
        for (y in 0..rings) {
            val theta = Math.PI.toFloat() * y / rings
            for (x in 0..segments) {
                val phi = Math.PI.toFloat() * 2f * x / segments
                val nx = sin(theta) * cos(phi)
                val ny = cos(theta)
                val nz = sin(theta) * sin(phi)
                vertices.addAll(listOf(nx, ny, nz, nx, ny, nz))
            }
        }
        for (y in 0 until rings) {
            for (x in 0 until segments) {
                val a = (y * (segments + 1) + x).toShort()
                val b = (a + segments + 1).toShort()
                indices.addAll(listOf(a, b, (a + 1).toShort(), b, (b + 1).toShort(), (a + 1).toShort()))
            }
        }
        return AvatarMeshData(vertices.toFloatArray(), indices.toShortArray())
    }

    /** A torus in the XY plane, used for original glasses frames. */
    fun torus(majorSegments: Int, minorSegments: Int): AvatarMeshData {
        val vertices = ArrayList<Float>((majorSegments + 1) * (minorSegments + 1) * 6)
        val indices = ArrayList<Short>(majorSegments * minorSegments * 6)
        for (x in 0..majorSegments) {
            val u = Math.PI.toFloat() * 2f * x / majorSegments
            for (y in 0..minorSegments) {
                val v = Math.PI.toFloat() * 2f * y / minorSegments
                val nx = cos(v) * cos(u)
                val ny = cos(v) * sin(u)
                val nz = sin(v)
                val radius = 1f + 0.16f * cos(v)
                vertices.addAll(listOf(radius * cos(u), radius * sin(u), 0.16f * sin(v), nx, ny, nz))
            }
        }
        for (x in 0 until majorSegments) {
            for (y in 0 until minorSegments) {
                val a = (x * (minorSegments + 1) + y).toShort()
                val b = (a + minorSegments + 1).toShort()
                indices.addAll(listOf(a, b, (a + 1).toShort(), b, (b + 1).toShort(), (a + 1).toShort()))
            }
        }
        return AvatarMeshData(vertices.toFloatArray(), indices.toShortArray())
    }
}
