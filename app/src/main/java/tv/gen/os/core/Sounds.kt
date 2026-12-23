package tv.gen.os.core

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import tv.gen.os.R

/** Interface sounds. The samples are synthesised by tools/assets.py. */
class Sounds(ctx: Context) {
    private val pool = SoundPool.Builder().setMaxStreams(3).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    ).build()
    private val move = pool.load(ctx, R.raw.ui_move, 1)
    private val select = pool.load(ctx, R.raw.ui_select, 1)
    private val back = pool.load(ctx, R.raw.ui_back, 1)

    private fun play(id: Int, volume: Float) {
        if (Os.store[Prefs.sounds]) pool.play(id, volume, volume, 1, 0, 1f)
    }

    fun move() = play(move, 0.25f)
    fun select() = play(select, 0.45f)
    fun back() = play(back, 0.4f)
}
