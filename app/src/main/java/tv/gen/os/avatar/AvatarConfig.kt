package tv.gen.os.avatar

import org.json.JSONObject
import kotlin.random.Random

/** Only anonymous style indices are persisted. No image, camera or biometric value exists here. */
data class AvatarConfig(
    val skin: Int = 2,
    val hair: Int = 1,
    val hairColor: Int = 1,
    val eyes: Int = 0,
    val outfit: Int = 0,
    val accessory: Int = 0,
    val background: Int = 0,
) {
    fun normalized() = copy(
        skin = skin.coerceIn(0, SKINS - 1),
        hair = hair.coerceIn(0, HAIRS - 1),
        hairColor = hairColor.coerceIn(0, HAIR_COLORS - 1),
        eyes = eyes.coerceIn(0, EYES - 1),
        outfit = outfit.coerceIn(0, OUTFITS - 1),
        accessory = accessory.coerceIn(0, ACCESSORIES - 1),
        background = background.coerceIn(0, BACKGROUNDS - 1),
    )

    fun toJson() = normalized().let { c ->
        JSONObject()
            .put("skin", c.skin)
            .put("hair", c.hair)
            .put("hairColor", c.hairColor)
            .put("eyes", c.eyes)
            .put("outfit", c.outfit)
            .put("accessory", c.accessory)
            .put("background", c.background)
    }

    companion object {
        const val SKINS = 6
        const val HAIRS = 5
        const val HAIR_COLORS = 5
        const val EYES = 4
        const val OUTFITS = 5
        const val ACCESSORIES = 3
        const val BACKGROUNDS = 5

        fun fromJson(objectOrNull: JSONObject?) = objectOrNull?.let { o ->
            AvatarConfig(
                skin = o.optInt("skin", 2),
                hair = o.optInt("hair", 1),
                hairColor = o.optInt("hairColor", 1),
                eyes = o.optInt("eyes", 0),
                outfit = o.optInt("outfit", 0),
                accessory = o.optInt("accessory", 0),
                background = o.optInt("background", 0),
            ).normalized()
        } ?: AvatarConfig()

        fun random(seed: Long) = Random(seed).let { random ->
            AvatarConfig(
                skin = random.nextInt(SKINS),
                hair = random.nextInt(HAIRS),
                hairColor = random.nextInt(HAIR_COLORS),
                eyes = random.nextInt(EYES),
                outfit = random.nextInt(OUTFITS),
                accessory = random.nextInt(ACCESSORIES),
                background = random.nextInt(BACKGROUNDS),
            )
        }
    }
}
