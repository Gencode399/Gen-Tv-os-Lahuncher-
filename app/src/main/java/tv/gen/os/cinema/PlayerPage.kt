package tv.gen.os.cinema

import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import tv.gen.os.core.Ui
import tv.gen.os.core.Touch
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
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import tv.gen.os.R
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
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
fun play(stage: Stage, id: String, title: String, url: String, headers: Map<String, String> = emptyMap(), what: Watch? = null, subtitles: List<Subtitle> = emptyList(), own: Boolean = false) =
    stage.push(PlayerPage(stage, id, title, url, headers, what, subtitles, own))

/** Full-screen player with a tvOS-like transport bar. */
@UnstableApi
@SuppressLint("ViewConstructor")
private class PlayerPage(
    stage: Stage, private val id: String, title: String, private val url: String, headers: Map<String, String>,
    private val what: Watch?, subtitles: List<Subtitle>, own: Boolean,
) : Page(stage), Player.Listener {
    private val surface = SurfaceView(context)
    private val player: ExoPlayer
    private val captionLook = Captions.current()
    private val captions = context.label("", 44, 600).apply {
        gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
        captionLook.dress(this)
    }
    private var released = false
    private var side: List<Subtitle> = emptyList()
    private val bar = Bar()
    private val heading = context.label(title, 38, 700).lines(1)
    private val buttons = ArrayList<RoundButton>()
    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (hud.target == 1f) conceal() else wake()
            return true
        }

        /** Twice on the left or right third jumps ten seconds, in the middle it pauses. */
        override fun onDoubleTap(e: MotionEvent): Boolean {
            when {
                e.x < width / 3f -> seek(-10_000)
                e.x > width * 2 / 3f -> seek(10_000)
                else -> player.playWhenReady = !player.playWhenReady
            }
            wake()
            return true
        }
    })
    private val hud = Spring(0f, 0.35f, 1f) {
        val a = it.coerceIn(0f, 1f)
        bar.alpha = a
        heading.alpha = a
        captions.translationY = -a * 130.u
        // Buttons only while a finger is in use; the remote has its own keys for all of this.
        buttons.forEach { b ->
            b.alpha = a
            b.visibility = if (a > 0.02f && Touch.active) VISIBLE else INVISIBLE
        }
    }
    private val hide = Runnable { if (player.isPlaying) conceal() }
    override val lift get() = 1f
    override val backable get() = hud.target == 1f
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
        place(captions, 160, 620, 1600, 400)
        place(heading, 110, 850, 1500, 60)
        place(bar, 110, 930, 1700, 90)
        fun button(icon: Int, name: Int, x: Int, y: Float, size: Int, mirror: Boolean = false, act: () -> Unit) {
            val b = RoundButton(context, icon) {
                act()
                wake()
            }
            b.contentDescription = context.getString(name)
            b.visibility = INVISIBLE
            buttons += b
            place(b, x, y, size, size, mirror)
        }
        val middle = 540 - Ui.below / 2
        button(R.drawable.ic_arrow_counter_clockwise, R.string.back_10, 640, middle - 60, 120) { seek(-10_000) }
        button(R.drawable.ic_pause_fill, R.string.play_pause, 885, middle - 75, 150) { player.playWhenReady = !player.playWhenReady }
        button(R.drawable.ic_arrow_clockwise, R.string.forward_10, 1160, middle - 60, 120) { seek(10_000) }
        button(R.drawable.ic_subtitles, R.string.audio_subtitles, 1730, 838f, 80, mirror = true) { tracks() }

        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(headers.entries.firstOrNull { it.key.equals("user-agent", true) }?.value ?: "GenTvOs")
            .setAllowCrossProtocolRedirects(true)
            .apply { if (!own) setDefaultRequestProperties(headers) }
        // The key to somebody's own server goes to that server and never along with subtitles from elsewhere.
        val home = android.net.Uri.parse(url)
        val source: DataSource.Factory = if (!own) http else ResolvingDataSource.Factory(http) { s ->
            if (s.uri.scheme == home.scheme && s.uri.authority == home.authority) s.withAdditionalHeaders(headers) else s
        }
        // Media3 would buffer up to 140 MB. A share of what this TV gives an app is enough for smooth 4K.
        val room = (Runtime.getRuntime().maxMemory() / 4).coerceIn(16L shl 20, 64L shl 20).toInt()
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(20_000, 50_000, 1_500, 3_000)
            .setTargetBufferBytes(room)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        Images.trim(true)
        player = ExoPlayer.Builder(context)
            .setLoadControl(load)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, source)))
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        player.addListener(this)
        player.setVideoSurfaceView(surface)
        val language = resources.configuration.locales[0].language
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setPreferredTextLanguage(language).build()
        side = choose(subtitles, language)
        player.setMediaItem(item(side), Cinema.position(id))
        player.playWhenReady = true
        player.prepare()
        keepScreenOn = true
        stage.keepAwake = true
        tick.run()
        wake()
    }

    /** Subtitles that came with the source or from subtitle add-ons: the user's language first, then English. */
    private fun choose(all: List<Subtitle>, language: String): List<Subtitle> {
        val own = Locale.forLanguageTag(language)
        fun fits(s: Subtitle, l: Locale) = s.language.equals(l.language, true) || s.language.equals(l.isO3Language, true) || s.language.equals(l.getDisplayLanguage(Locale.ENGLISH), true)
        return (all.filter { fits(it, own) }.take(4) + all.filter { fits(it, Locale.ENGLISH) }.take(3)).distinctBy { it.url }
    }

    private fun item(subtitles: List<Subtitle>) = MediaItem.Builder().setUri(url).setSubtitleConfigurations(subtitles.map { s ->
        val path = s.url.substringBefore('?').lowercase()
        MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(s.url)).setLanguage(s.language).setMimeType(when {
            path.endsWith(".vtt") -> MimeTypes.TEXT_VTT
            path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA
            else -> MimeTypes.APPLICATION_SUBRIP
        }).build()
    }).build()

    private fun wake() {
        hud.to(1f)
        removeCallbacks(hide)
        postDelayed(hide, 4000)
        stage.refreshBack()
    }

    private fun conceal() {
        removeCallbacks(hide)
        hud.to(0f)
        stage.refreshBack()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        taps.onTouchEvent(e)
        return true
    }

    override fun onVideoSizeChanged(v: VideoSize) {
        if (v.width == 0 || v.height == 0 || width == 0) return
        val ratio = v.width * v.pixelWidthHeightRatio / v.height
        val screen = width.toFloat() / height
        val fit = if (ratio > screen) LayoutParams(-1, (width / ratio).toInt(), Gravity.CENTER)
        else LayoutParams((height * ratio).toInt(), -1, Gravity.CENTER)
        // Streams change resolution while they play; the surface only moves when the shape changes.
        if (fit.width != surface.layoutParams.width || fit.height != surface.layoutParams.height) surface.layoutParams = fit
    }

    override fun onCues(group: CueGroup) {
        val text = group.cues.mapNotNull { it.text }.joinToString("\n")
        captions.text = captionLook.boxed(text)
    }

    override fun onPlaybackStateChanged(state: Int) {
        if (state == Player.STATE_ENDED && stage.isTop(this)) stage.pop()
    }

    override fun onIsPlayingChanged(playing: Boolean) = wake()

    override fun onPlayWhenReadyChanged(play: Boolean, reason: Int) {
        buttons.getOrNull(1)?.show(if (play) R.drawable.ic_pause_fill else R.drawable.ic_play_fill)
    }

    override fun onPlayerError(e: PlaybackException) {
        if (!stage.isTop(this)) return
        // A dead subtitle address must not cost the film: once more without them.
        if (side.isNotEmpty()) {
            side = emptyList()
            player.setMediaItem(item(side), maxOf(player.currentPosition, Cinema.position(id)))
            player.prepare()
            return
        }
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

    private fun save() = Cinema.remember(id, player.currentPosition, player.duration, what)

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
        private val t = context.label("", 25, 600).paint.apply { color = -1 }
        private val play = context.glyph(R.drawable.ic_play_fill)
        private val pause = context.glyph(R.drawable.ic_pause_fill)

        private fun time(ms: Long): String {
            val s = ms.coerceAtLeast(0) / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }

        /** Where the finger holds the position, -1 while it does not. */
        private var scrub = -1L

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val total = player.duration
            if (hud.target != 1f || total == C.TIME_UNSET || !player.isCurrentMediaItemSeekable) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> scrub = (total * (e.x / width).coerceIn(0f, 1f)).toLong()
                MotionEvent.ACTION_UP -> {
                    if (scrub >= 0) player.seekTo(scrub)
                    scrub = -1
                }
                MotionEvent.ACTION_CANCEL -> scrub = -1
            }
            wake()
            invalidate()
            return true
        }

        override fun onDraw(c: Canvas) {
            val total = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
            val now = if (scrub >= 0) scrub else player.currentPosition
            val w = width.toFloat()
            val y = 14.u
            p.color = white(0.25f)
            c.drawRoundRect(0f, y - 6.u, w, y + 6.u, 6.u, 6.u, p)
            if (total > 0) {
                p.color = white(0.4f)
                c.drawRoundRect(0f, y - 6.u, w * player.bufferedPosition / total, y + 6.u, 6.u, 6.u, p)
                p.color = -1
                c.drawRoundRect(0f, y - 6.u, w * now / total, y + 6.u, 6.u, 6.u, p)
                if (Touch.active) c.drawCircle((w * now / total).coerceIn(14.u, w - 14.u), y, if (scrub >= 0) 14.u else 11.u, p)
            }
            (if (player.playWhenReady) pause else play).drawIn(c, 0f, 40.u, 36.u)
            c.drawText(time(now), 52.u, 67.u, t)
            val rest = "-" + time(total - now)
            if (total > 0) c.drawText(rest, w - t.measureText(rest), 67.u, t)
        }
    }
}

/** On-screen player button. Never focusable, so the remote keeps talking to the player itself. */
@SuppressLint("ViewConstructor")
private class RoundButton(ctx: Context, icon: Int, act: () -> Unit) : View(ctx) {
    private var glyph = ctx.glyph(icon)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        isSoundEffectsEnabled = false
        setOnClickListener { act() }
        isFocusable = false // Clickable views otherwise become focusable by themselves.
    }

    fun show(icon: Int) {
        glyph = context.glyph(icon)
        invalidate()
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        p.color = if (isPressed) white(0.35f) else 0x73101216
        c.drawCircle(width / 2f, height / 2f, width / 2f, p)
        val s = width * 0.46f
        glyph.drawIn(c, (width - s) / 2, (height - s) / 2, s)
    }
}
