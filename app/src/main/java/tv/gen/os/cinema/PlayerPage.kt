package tv.gen.os.cinema

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import tv.gen.os.R
import tv.gen.os.core.Spring
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.ui.Dialog
import tv.gen.os.ui.Page
import tv.gen.os.ui.Stage
import tv.gen.os.ui.drawIn
import tv.gen.os.ui.glyph
import tv.gen.os.ui.lines
import java.util.Locale

@OptIn(UnstableApi::class)
fun play(stage: Stage, id: String, title: String, url: String, headers: Map<String, String> = emptyMap()) =
    stage.push(PlayerPage(stage, id, title, url, headers))

/** Full-screen player with a tvOS-like transport bar. */
@UnstableApi
@SuppressLint("ViewConstructor")
private class PlayerPage(stage: Stage, private val id: String, title: String, url: String, headers: Map<String, String>) : Page(stage), Player.Listener {
    private val surface = SurfaceView(context)
    private val player: ExoPlayer
    private val captions = context.label("", 44, 600).apply {
        gravity = Gravity.CENTER
        setShadowLayer(6.u, 0f, 2.u, 0xff000000.toInt())
    }
    private var released = false
    private val bar = Bar()
    private val heading = context.label(title, 38, 700).lines(1)
    private val hud = Spring(0f, 0.35f, 1f) {
        val a = it.coerceIn(0f, 1f)
        bar.alpha = a
        heading.alpha = a
        captions.translationY = -a * 130.u
    }
    private val hide = Runnable { if (player.isPlaying) hud.to(0f) }
    private val tick = object : Runnable {
        override fun run() {
            bar.invalidate()
            postDelayed(this, 500)
        }
    }

    init {
        setBackgroundColor(0xff000000.toInt())
        isFocusableInTouchMode = true
        addView(surface, LayoutParams(-1, -1, Gravity.CENTER))
        place(captions, 200, 820, 1520, 200)
        place(heading, 110, 850, 1500, 60)
        place(bar, 110, 930, 1700, 90)

        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(headers.entries.firstOrNull { it.key.equals("user-agent", true) }?.value ?: "GenTvOs")
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(headers)
        player = ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http)))
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        player.addListener(this)
        player.setVideoSurfaceView(surface)
        val language = resources.configuration.locales[0].language
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setPreferredTextLanguage(language).build()
        player.setMediaItem(MediaItem.fromUri(url), Cinema.position(id))
        player.playWhenReady = true
        player.prepare()
        keepScreenOn = true
        stage.keepAwake = true
        tick.run()
        wake()
    }

    private fun wake() {
        hud.to(1f)
        removeCallbacks(hide)
        postDelayed(hide, 4000)
    }

    override fun onVideoSizeChanged(v: VideoSize) {
        if (v.width == 0 || v.height == 0 || width == 0) return
        val ratio = v.width * v.pixelWidthHeightRatio / v.height
        val screen = width.toFloat() / height
        surface.layoutParams = if (ratio > screen) LayoutParams(-1, (width / ratio).toInt(), Gravity.CENTER)
        else LayoutParams((height * ratio).toInt(), -1, Gravity.CENTER)
    }

    override fun onCues(group: CueGroup) {
        captions.text = group.cues.mapNotNull { it.text }.joinToString("\n")
    }

    override fun onPlaybackStateChanged(state: Int) {
        if (state == Player.STATE_ENDED && stage.isTop(this)) stage.pop()
    }

    override fun onIsPlayingChanged(playing: Boolean) = wake()

    override fun onPlayerError(e: PlaybackException) {
        if (!stage.isTop(this)) return
        stage.pop()
        stage.dialog(context.getString(R.string.play_failed), context.getString(R.string.play_failed_note, e.errorCodeName), context.getString(R.string.done) to {})
    }

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE ->
                if (e.repeatCount == 0) player.playWhenReady = !player.playWhenReady
            KeyEvent.KEYCODE_MEDIA_PLAY -> player.play()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> player.pause()
            // Holding the key speeds the jump up.
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> seek(-10_000L * (1 + e.repeatCount / 8))
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> seek(10_000L * (1 + e.repeatCount / 8))
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP -> if (e.repeatCount == 0) tracks()
            else -> return super.onKeyDown(code, e)
        }
        wake()
        return true
    }

    private fun seek(by: Long) {
        if (!player.isCurrentMediaItemSeekable) return
        player.seekTo((player.currentPosition + by).coerceIn(0, player.duration.coerceAtLeast(0)))
        bar.invalidate()
    }

    private fun tracks() {
        val options = ArrayList<Pair<String, () -> Unit>>()
        fun name(lang: String?, label: String?): String {
            val l = lang?.takeIf { it != "und" }?.let { Locale.forLanguageTag(it).getDisplayLanguage(resources.configuration.locales[0]) }
            return listOfNotNull(l, label).distinct().joinToString("  ").ifEmpty { context.getString(R.string.unknown) }
        }
        for (type in listOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT)) {
            val groups = player.currentTracks.groups.filter { it.type == type && it.isSupported }
            val prefix = context.getString(if (type == C.TRACK_TYPE_AUDIO) R.string.audio else R.string.subtitles)
            if (type == C.TRACK_TYPE_TEXT && groups.isNotEmpty()) options += "$prefix: ${context.getString(R.string.off)}" to {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, true).build()
            }
            if (type == C.TRACK_TYPE_AUDIO && groups.size < 2) continue
            groups.take(6).forEach { g ->
                val f = g.getTrackFormat(0)
                options += "$prefix: ${name(f.language, f.label)}" to {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, false)
                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0)).build()
                }
            }
        }
        if (options.isEmpty()) return stage.toast(context.getString(R.string.no_tracks))
        stage.show(Dialog(context, stage.scene, context.getString(R.string.audio_subtitles), "", options.take(9)))
    }

    override fun focusFirst() {
        requestFocus()
    }

    override fun onWindowVisibilityChanged(v: Int) {
        super.onWindowVisibilityChanged(v)
        if (v != VISIBLE && !released) {
            save()
            player.pause()
        }
    }

    private fun save() = Cinema.remember(id, player.currentPosition, player.duration)

    override fun gone() {
        save()
        released = true
        stage.keepAwake = false
        removeCallbacks(tick)
        removeCallbacks(hide)
        player.release()
    }

    private inner class Bar : View(this@PlayerPage.context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val t = context.label("", 25, 600).paint
        private val play = context.glyph(R.drawable.ic_play_fill)
        private val pause = context.glyph(R.drawable.ic_pause_fill)

        private fun time(ms: Long): String {
            val s = ms.coerceAtLeast(0) / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }

        override fun onDraw(c: Canvas) {
            val total = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
            val now = player.currentPosition
            val w = width.toFloat()
            val y = 14.u
            p.color = white(0.25f)
            c.drawRoundRect(0f, y - 6.u, w, y + 6.u, 6.u, 6.u, p)
            if (total > 0) {
                p.color = white(0.4f)
                c.drawRoundRect(0f, y - 6.u, w * player.bufferedPosition / total, y + 6.u, 6.u, 6.u, p)
                p.color = -1
                c.drawRoundRect(0f, y - 6.u, w * now / total, y + 6.u, 6.u, 6.u, p)
            }
            (if (player.playWhenReady) pause else play).drawIn(c, 0f, 40.u, 36.u)
            c.drawText(time(now), 52.u, 67.u, t)
            val rest = "-" + time(total - now)
            if (total > 0) c.drawText(rest, w - t.measureText(rest), 67.u, t)
        }
    }
}
