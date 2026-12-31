package tv.gen.os.phone

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONObject
import tv.gen.os.core.Os
import tv.gen.os.cinema.Images

/**
 * The phone's own person: a name and a Memoji-style avatar from the free Tapback generator
 * (https://github.com/Wimell/Tapback-Memojis), deterministic for a seed, so the same person
 * always renders the same face. Everything stays on this phone; nothing is uploaded.
 */
object PhonePerson {
    class Person(val name: String, val seed: String, val color: Int)

    private const val KEY = "phone.person"
    val colors = 1..12

    fun load(): Person? {
        val raw = Os.store.raw(KEY, "")
        if (raw.isEmpty()) return null
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val name = o.optString("name").trim().take(40)
        val seed = o.optString("seed").trim().take(80)
        // The name may still be empty: a person can be born from the camera before it is named.
        if (seed.isEmpty()) return null
        return Person(name, seed, o.optInt("color", 4).coerceIn(colors.first, colors.last))
    }

    fun save(person: Person) {
        val o = JSONObject()
            .put("name", person.name.trim().take(40))
            .put("seed", person.seed.trim().take(80))
            .put("color", person.color)
        Os.store.raw(KEY, o.toString(), Unit)
    }

    fun avatarUrl(seed: String, color: Int): String =
        "https://www.tapback.co/api/avatar/${java.net.URLEncoder.encode(seed, "UTF-8")}.webp?color=$color"

    fun seed(): String = java.util.UUID.randomUUID().toString().substringBefore('-')

    /** Loads the avatar picture once and hands the bitmap back on the main thread. */
    fun avatar(context: Context, person: Person, width: Int, done: (Bitmap) -> Unit) {
        Images.into(avatarUrl(person.seed, person.color), width, "person") { picture -> done(picture) }
    }
}
