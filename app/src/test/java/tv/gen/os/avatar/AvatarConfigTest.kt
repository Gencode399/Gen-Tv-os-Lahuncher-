package tv.gen.os.avatar

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AvatarConfigTest {
    @Test
    fun jsonRoundTripKeepsOnlyAnonymousStyleIndices() {
        val original = AvatarConfig(5, 4, 3, 2, 1, 2, 4)
        val restored = AvatarConfig.fromJson(JSONObject(original.toJson().toString()))
        assertEquals(original, restored)
        val keys = original.toJson().keys().asSequence().toList()
        assertEquals(7, keys.size)
        assertFalse(keys.any { it.contains("face") || it.contains("image") || it.contains("camera") || it.contains("hand") })
    }

    @Test
    fun invalidSavedValuesAreNormalized() {
        val config = AvatarConfig.fromJson(JSONObject()
            .put("skin", 99).put("hair", -4).put("hairColor", 50)
            .put("eyes", -1).put("outfit", 20).put("accessory", 9).put("background", -8))
        assertEquals(AvatarConfig(
            skin = AvatarConfig.SKINS - 1,
            hair = 0,
            hairColor = AvatarConfig.HAIR_COLORS - 1,
            eyes = 0,
            outfit = AvatarConfig.OUTFITS - 1,
            accessory = AvatarConfig.ACCESSORIES - 1,
            background = 0,
        ), config)
        assertEquals(AvatarConfig(), AvatarConfig.fromJson(null))
    }

    @Test
    fun randomIsRepeatableForTheSameSeed() {
        assertEquals(AvatarConfig.random(42), AvatarConfig.random(42))
    }
}
