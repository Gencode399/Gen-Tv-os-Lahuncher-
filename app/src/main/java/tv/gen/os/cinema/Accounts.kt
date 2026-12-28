package tv.gen.os.cinema

import org.json.JSONObject
import tv.gen.os.core.Core
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import java.io.IOException

/**
 * A service the user has an account with. Whatever it can do is offered through the same few
 * questions, so the cinema, the search and the core treat all of them alike.
 */
interface Account {
    val id: String
    val name: String
    val linked: Boolean

    /** Who is signed in, or where. */
    val who: String get() = ""
    fun unlink()
}

/** Every account Gen can connect. Another one only has to be added to [all]. */
object Accounts {
    private val stremio = object : Account {
        override val id = "stremio"
        override val name = "Stremio"
        override val linked get() = Cinema.linked
        override fun unlink() = Cinema.unlink()
    }
    private val nuvio = object : Account {
        override val id = "nuvio"
        override val name = "Nuvio"
        override val linked get() = Nuvio.linked
        override val who get() = Os.store[Prefs.nuvioName]
        override fun unlink() = Nuvio.unlink()
    }

    val plex = Plex()
    val jellyfin = HomeServer("jellyfin", "Jellyfin", true)
    val emby = HomeServer("emby", "Emby", false)
    private val every: List<MediaServer> = listOf(plex, jellyfin, emby)
    val all: List<Account> = listOf(nuvio, stremio) + every

    /** The user's own media servers that this profile is signed in to. */
    fun servers() = every.filter { it.linked }
    fun server(id: String) = every.firstOrNull { it.id == id }

    /** True for titles that only a media server knows. Other services cannot do anything with them. */
    fun homemade(title: String) = every.any { title.startsWith(it.id + ":") }

    /** Background work of the core. Looks again when somebody else is watching or the network is back. */
    fun start() {
        look()
        sync {}
        Os.main.post {
            Core.hear(this, Core.Signal.PROFILE, Core.Signal.NETWORK) {
                if (Os.online) {
                    Os.async({ look() }) {}
                    sync {}
                }
            }
        }
    }

    /** Blocking. Whether the servers answer, and what they have, so that sources are found at once later. */
    fun look() {
        val here = servers()
        val up = here.count { runCatching { it.index() }.isSuccess }
        if (here.isNotEmpty()) Core.note("media servers: $up of ${here.size} answer")
    }

    fun trim() = every.forEach { it.forget() }

    private var syncRunning = false
    private val syncWaiters = ArrayList<(Boolean) -> Unit>()

    /**
     * One profile-scoped synchronization for every account Gen knows. A slow or unavailable account
     * does not prevent the others from arriving; concurrent callers share the same pass.
     */
    fun sync(done: (Boolean) -> Unit) {
        synchronized(this) {
            if (syncRunning) {
                syncWaiters += done
                return
            }
            syncRunning = true
        }
        val profile = Os.store.profileId
        Os.async({
            var changed = false
            fun attempt(block: () -> Unit) {
                try {
                    block()
                    changed = true
                } catch (e: Exception) {
                    Core.note("account sync: ${e.message?.take(120) ?: e.javaClass.simpleName}")
                }
            }
            if (Nuvio.linked && Os.store[Prefs.nuvioPerson] != 0) attempt {
                Nuvio.syncNow()
                Os.store.raw("nuvio.synced", System.currentTimeMillis().toString(), Unit)
            }
            if (Cinema.linked) attempt { Cinema.refreshAccount() }
            val got = ArrayList<JSONObject>()
            servers().forEach { server ->
                attempt {
                    server.index()
                    got += server.resume()
                }
            }
            if (profile == Os.store.profileId && got.isNotEmpty()) History.put(got)
            if (profile != Os.store.profileId) throw IOException("profile changed during account sync")
            changed
        }) { result ->
            val changed = result.getOrDefault(false)
            val waiting = synchronized(this) {
                syncRunning = false
                syncWaiters.toList().also { syncWaiters.clear() }
            }
            done(changed)
            waiting.forEach { it(changed) }
        }
    }

    /** Tells every server that has it where something was left. */
    fun report(e: History.Entry) = servers().forEach { s -> Os.async({ s.report(e) }) {} }

    /** Pictures of a server need its address and sometimes a key, neither of which belongs into a list of titles. */
    fun picture(url: String): ByteArray? {
        val s = every.firstOrNull { url.startsWith("gen-${it.id}:") } ?: return null
        return s.picture(url.substringAfter(':'))
    }
}

/** Signed out by the server: the password changed or the device was removed there. */
class SignedOut(val server: String) : IOException("signed out of $server")

internal fun JSONObject.list(key: String) = optJSONArray(key).objects()
