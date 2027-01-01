package tv.gen.os.phone

import android.content.Context
import org.json.JSONObject
import tv.gen.os.R
import tv.gen.os.core.Os

/**
 * Gen Cast: the phone hands the film it is playing to the paired TV, and the TV's own
 * cinema plays it. The pair channel is the QR-paired, token-protected CompanionService
 * link; nothing leaves the local network and nothing is streamed through us.
 */
object GenCast {
    /** Whether a TV is paired right now. */
    val paired get() = PhoneLink.tv != null

    /**
     * Sends [url] to the TV. [done] returns true when the TV accepted the film; it runs
     * on the main thread. The phone is told, not forced — the user stays in charge.
     */
    fun send(ui: Context, url: String, name: String, done: (Boolean) -> Unit) {
        val target = PhoneLink.tv
        if (target == null) {
            android.widget.Toast.makeText(ui, ui.getString(R.string.phone_cast_needed), android.widget.Toast.LENGTH_SHORT).show()
            done(false)
            return
        }
        Os.async({
            PhoneLink.request(target, "POST", "/gen/play",
                JSONObject().put("url", url).put("title", name.take(200)))
        }) { result ->
            done(result.isSuccess)
        }
    }
}
