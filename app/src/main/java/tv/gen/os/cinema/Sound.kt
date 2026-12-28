package tv.gen.os.cinema

import android.media.audiofx.DynamicsProcessing
import android.util.Log

/** Clearer speech and quieter explosions, done by Android's own sound processor on the film alone. */
class Sound {
    private var fx: DynamicsProcessing? = null
    private var session = 0

    /** [speech] is 0, 1 or 2; [soft] brings loud and quiet closer together. False when this TV cannot do it. */
    fun set(session: Int, speech: Int, soft: Boolean): Boolean {
        if (session != this.session) free()
        if (session == 0) return false
        this.session = session
        if (speech == 0 && !soft) {
            free()
            return true
        }
        return runCatching {
            val f = fx ?: make(session).also { fx = it }
            // Voices live between 1 and 4 kHz; rumble below them is what covers them.
            val gains = when (speech) {
                0 -> floatArrayOf(0f, 0f, 0f, 0f)
                1 -> floatArrayOf(-2f, 0.5f, 3f, 0f)
                else -> floatArrayOf(-5f, 1f, 6f, -1f)
            }
            CUTS.forEachIndexed { i, cut -> f.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, cut, gains[i])) }
            f.setMbcBandAllChannelsTo(0, if (soft) DynamicsProcessing.MbcBand(true, 20_000f, 4f, 180f, 4f, -30f, 8f, -90f, 1f, 0f, 7f)
            else DynamicsProcessing.MbcBand(true, 20_000f, 4f, 180f, 1f, 0f, 0f, -90f, 1f, 0f, 0f))
            f.enabled = true
        }.onFailure {
            Log.w("Gen", "sound: $it")
            free()
        }.isSuccess
    }

    private fun make(session: Int): DynamicsProcessing {
        val c = DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, true, CUTS.size, true, 1, false, 0, true).build()
        // Whatever the bands add must not clip.
        c.setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1.5f, 0f))
        return DynamicsProcessing(0, session, c)
    }

    fun free() {
        runCatching { fx?.release() }
        fx = null
        session = 0
    }

    private companion object {
        val CUTS = floatArrayOf(250f, 1_000f, 4_500f, 20_000f)
    }
}
