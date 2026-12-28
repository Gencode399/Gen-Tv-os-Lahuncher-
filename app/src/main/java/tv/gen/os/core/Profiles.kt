package tv.gen.os.core

import org.json.JSONArray
import org.json.JSONObject
import tv.gen.os.avatar.AvatarConfig
import tv.gen.os.system.PinVault

data class Profile(
    val id: String,
    val name: String,
    val color: Int,
    val pin: String = "",
    /** Gen Cinema is only visible, searchable and openable for profiles that carry this permission. */
    val cinema: Boolean = false,
    /** Never has the cinema, and needs the PIN of the first profile for Settings. */
    val child: Boolean = false,
    /** Apps that only open with the PIN of the first profile. */
    val blocked: Set<String> = emptySet(),
    /** Anonymous, procedural 3D avatar choices; never a photo or biometric template. */
    val avatar: AvatarConfig = AvatarConfig(),
) {
    val restricted get() = child || blocked.isNotEmpty()
    val initial get() = name.trim().firstOrNull()?.uppercase() ?: "G"
    val locked get() = pin.isNotEmpty()
    fun unlocks(attempt: String) = PinVault.verify(attempt, pin)
}

class Profiles(private val store: Store) {
    var all: List<Profile> = emptyList()
        private set
    /** The first profile owns the device. */
    val owner: Profile get() = all.first()
    val current: Profile get() = all.firstOrNull { it.id == store.profileId } ?: all.first()

    init {
        val raw = store.raw("profiles")
        if (raw.isNotEmpty()) {
            val a = JSONArray(raw)
            all = List(a.length()) { i ->
                a.getJSONObject(i).run {
                    Profile(getString("id"), getString("name"), getInt("color"), optString("pin"), optBoolean("cinema"),
                        optBoolean("child"), optJSONArray("blocked").let { b -> if (b == null) emptySet() else (0 until b.length()).map { b.getString(it) }.toSet() },
                        AvatarConfig.fromJson(optJSONObject("avatar")))
                }
            }
        }
        if (all.isEmpty()) all = listOf(Profile("main", "Gen", COLORS[0], cinema = true))
        store.profileId = store.raw("profile.active", all.first().id).takeIf { id -> all.any { it.id == id } } ?: all.first().id
    }

    fun put(p: Profile) {
        all = if (all.any { it.id == p.id }) all.map { if (it.id == p.id) p else it } else all + p
        save()
        Core.tell(Core.Signal.PROFILE)
    }

    fun remove(id: String) {
        if (all.size < 2) return
        all = all.filter { it.id != id }
        store.forgetProfile(id)
        if (store.profileId == id) activate(all.first().id)
        save()
    }

    fun activate(id: String) {
        store.profileId = id
        store.raw("profile.active", id, Unit)
        Core.tell(Core.Signal.PROFILE)
    }

    fun create(name: String): Profile {
        val id = "p" + System.currentTimeMillis().toString(36)
        return Profile(id, name, COLORS[all.size % COLORS.size], avatar = AvatarConfig.random(id.hashCode().toLong()))
    }

    private fun save() {
        val a = JSONArray()
        all.forEach {
            a.put(JSONObject().put("id", it.id).put("name", it.name).put("color", it.color).put("pin", it.pin).put("cinema", it.cinema)
                .put("child", it.child).put("blocked", JSONArray(it.blocked)).put("avatar", it.avatar.toJson()))
        }
        store.raw("profiles", a.toString(), Unit)
    }

    companion object {
        val COLORS = intArrayOf(
            0xff1fb6c9.toInt(), 0xffff7a59.toInt(), 0xff5b8cff.toInt(), 0xffe6b325.toInt(),
            0xff3fbf7f.toInt(), 0xffe85d9a.toInt(), 0xff8f7bff.toInt(), 0xff8a94a6.toInt(),
        )
    }
}
