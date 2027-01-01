package tv.gen.os.phone

import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import tv.gen.os.R
import tv.gen.os.cinema.Cinema
import tv.gen.os.cinema.Film
import tv.gen.os.cinema.Stream
import tv.gen.os.cinema.Subtitle
import tv.gen.os.core.Os
import tv.gen.os.core.Ui
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import java.util.Locale

/** The phone's full-screen Media3 player with touch controls rather than the TV remote layout. */
@OptIn(UnstableApi::class)
class PhonePlayer(ctx: Context, private val glass: GlassScene) {
    private val ui = ctx
    private val context = ctx.applicationContext
    private val main = Handler(Looper.getMainLooper())

    val view = FrameLayout(ctx)
    private val playerView = PlayerView(ctx).apply {
        useController = false
        setBackgroundColor(0xff000000.toInt())
    }
    private val controls = FrameLayout(ctx)
    private val title = ctx.mobileText("", 22f, true).apply {
        maxLines = 2
        setShadowLayer(8f, 1f, 2f, 0xaa000000.toInt())
    }
    private val subtitle = ctx.mobileText("", 13f, dim = true).apply { maxLines = 1 }
    private val message = ctx.mobileText("", 15f).apply {
        visibility = View.GONE
        gravity = Gravity.CENTER
        setBackgroundColor(0x88000000.toInt())
        setPadding(20.dp(ctx), 12.dp(ctx), 20.dp(ctx), 12.dp(ctx))
    }
    private val playButton = control("▶", ctx.getString(R.string.phone_play)) {
        player?.let { it.playWhenReady = !it.playWhenReady }
        updatePlay()
    }
    private val rewind = control("10", ctx.getString(R.string.phone_rewind)) {
        player?.let { p -> p.seekTo((p.currentPosition - 10_000).coerceAtLeast(0)) }
    }
    private val forward = control("10", ctx.getString(R.string.phone_forward)) {
        player?.let { p ->
            val duration = p.duration.takeIf { it >= 0 && it != Long.MAX_VALUE } ?: Long.MAX_VALUE
            p.seekTo((p.currentPosition + 10_000).coerceAtMost(duration))
        }
    }
    private val close = control("×", ctx.getString(R.string.button_back)) { closeAction() }
    private val cast = control("TV", ctx.getString(R.string.phone_cast)) { castToTv() }
    private val seek = SeekBar(ctx).apply {
        max = 1000
        isEnabled = false
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) = Unit
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) {
                val p = player ?: return
                val duration = p.duration.takeIf { it >= 0 && it != Long.MAX_VALUE } ?: return
                p.seekTo(duration * bar.progress / 1000)
            }
        })
    }
    private val time = ctx.mobileText("0:00 / 0:00", 12f, dim = true)
    private var player: ExoPlayer? = null
    private var film: Film? = null
    private var released = false
    private var lifecyclePaused = false
    private var closeAction: () -> Unit = {}

    private val ticker = object : Runnable {
        override fun run() {
            if (released) return
            updateProgress()
            main.postDelayed(this, 250)
        }
    }

    init {
        view.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        view.addView(controls, FrameLayout.LayoutParams(-1, -1))

        val topShade = View(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x99000000.toInt(), 0x00000000)).apply { cornerRadius = 0f }
        }
        controls.addView(topShade, FrameLayout.LayoutParams(-1, 150.dp(ctx)).apply { gravity = Gravity.TOP })
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(14.dp(ctx), 12.dp(ctx), 14.dp(ctx), 12.dp(ctx))
        }
        top.addView(close)
        val names = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp(ctx), 0, 0, 0)
        }
        names.addView(title)
        names.addView(subtitle)
        top.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        // Gen Cast sits where an AirPlay control would: top right, one tap from the film.
        top.addView(cast)
        controls.addView(top, FrameLayout.LayoutParams(-1, -2).apply { gravity = Gravity.TOP })

        val bottomShade = View(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xbb000000.toInt(), 0x00000000))
        }
        controls.addView(bottomShade, FrameLayout.LayoutParams(-1, 190.dp(ctx)).apply { gravity = Gravity.BOTTOM })
        val bottom = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(22.dp(ctx), 18.dp(ctx), 22.dp(ctx), 24.dp(ctx))
        }
        val buttons = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        buttons.addView(rewind)
        buttons.addView(playButton, LinearLayout.LayoutParams(74.dp(ctx), 54.dp(ctx)).apply {
            leftMargin = 18.dp(ctx)
            rightMargin = 18.dp(ctx)
        })
        buttons.addView(forward)
        bottom.addView(buttons)
        bottom.addView(seek, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = 18.dp(ctx)
        })
        bottom.addView(time, LinearLayout.LayoutParams(-1, -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = 4.dp(ctx)
        })
        controls.addView(bottom, FrameLayout.LayoutParams(-1, -2).apply { gravity = Gravity.BOTTOM })
        controls.addView(message, FrameLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER })
    }

    private class Control(
        ctx: Context,
        scene: GlassScene,
        initial: String,
        description: String,
        action: () -> Unit,
    ) : GlassPanel(ctx, scene, 27.dp(ctx) / Ui.scale) {
        private val label = ctx.mobileText(initial, 17f, true).apply { gravity = Gravity.CENTER }
        var text: String
            get() = label.text.toString()
            set(value) { label.text = value }

        init {
            tint = 0x55111114.toInt()
            blur = 8.dp(ctx).toFloat()
            depth = 18.dp(ctx).toFloat()
            refraction = 28.dp(ctx).toFloat()
            rim = 0.8f
            contentDescription = description
            isClickable = true
            isFocusable = true
            addView(label, FrameLayout.LayoutParams(-1, -1))
            setOnClickListener { action() }
        }
    }

    private fun control(text: String, description: String, action: () -> Unit): Control =
        Control(ui, glass, text, description, action)

    fun start(what: Film, onClose: () -> Unit = {}) {
        film = what
        released = false
        lifecyclePaused = false
        closeAction = onClose
        title.text = what.name
        subtitle.text = what.line
        val p = ExoPlayer.Builder(context).build()
        player = p
        playerView.player = p
        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = updatePlay()
            override fun onPlaybackStateChanged(playbackState: Int) = updatePlay()
            override fun onPlayerError(error: PlaybackException) {
                message.setText(R.string.phone_film_failed)
                message.visibility = View.VISIBLE
                updatePlay()
            }
        })
        p.playWhenReady = true
        updatePlay()
        open(what)
        main.removeCallbacks(ticker)
        main.post(ticker)
    }

    /** Hands the film to the paired TV; the phone pauses and lets the big screen take over. */
    private fun castToTv() {
        val what = film ?: return
        message.setText(R.string.phone_cast_sending)
        message.visibility = View.VISIBLE
        GenCast.send(ui, what.source.url, what.name) { sent ->
            if (released) return@send
            if (sent) {
                player?.pause()
                message.setText(R.string.phone_cast_sent)
                main.postDelayed({ if (!released) closeAction() }, 1400)
            } else {
                message.setText(R.string.phone_cast_failed)
                main.postDelayed({ if (!released) message.visibility = View.GONE }, 2200)
            }
        }
    }

    /** Whether the film is actually playing right now. */
    val playing get() = player?.isPlaying == true

    /** The picture in a corner while the phone does something else. */
    fun pip() {
        val a = ui as? Activity ?: return
        if (android.os.Build.VERSION.SDK_INT < 26) return
        runCatching {
            a.enterPictureInPictureMode(
                android.app.PictureInPictureParams.Builder()
                    .setAspectRatio(android.util.Rational(16, 9))
                    .build()
            )
        }
    }

    /** Shows or hides the touch chrome; the system corners take over in Picture in Picture. */
    fun chrome(on: Boolean) {
        controls.visibility = if (on) View.VISIBLE else View.GONE
    }

    private fun open(what: Film) {
        val source = what.source
        val asked = source.headers.entries.firstOrNull { it.key.equals("user-agent", true) }?.value
        val fallbackAgent = asked ?: if (source.own) "GenTvOs" else Stream.BROWSER
        Os.async({
            val found = if (source.own) null else runCatching { Stream.look(source.url, source.headers) }.getOrNull()
            found ?: Stream.Found(Stream.guess(source.url, source.kind), fallbackAgent)
        }) { result ->
            if (released) return@async
            val found = result.getOrNull() ?: Stream.Found(Stream.guess(source.url, source.kind), fallbackAgent)
            load(what, found)
        }
    }

    private fun load(what: Film, found: Stream.Found) {
        val p = player ?: return
        val source = what.source
        val asked = source.headers.entries.firstOrNull { it.key.equals("user-agent", true) }?.value
        val plain = source.headers.filterKeys { !it.equals("user-agent", true) }
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(found.agent.takeIf { it.isNotEmpty() } ?: asked ?: if (source.own) "GenTvOs" else Stream.BROWSER)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000).setReadTimeoutMs(20_000)
            .apply { if (!source.own) setDefaultRequestProperties(plain) }
        val home = Uri.parse(source.url)
        val secret = HashMap<String, String>()
        if (source.own) secret += plain
        found.cookie.takeIf { it.isNotEmpty() }?.let { cookie ->
            secret["Cookie"] = listOfNotNull(plain.entries.firstOrNull { it.key.equals("cookie", true) }?.value, cookie).joinToString("; ")
        }
        home.userInfo?.let {
            val user = runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
            secret["Authorization"] = "Basic " + Base64.encodeToString(user.toByteArray(), Base64.NO_WRAP)
        }
        val data = ResolvingDataSource.Factory(http) { d ->
            if (secret.isNotEmpty() && Stream.sameOrigin(home, d.uri)) d.withAdditionalHeaders(secret) else d
        }
        val item = MediaItem.Builder().setUri(source.url).setMimeType(when (found.kind) {
            Stream.Kind.HLS -> MimeTypes.APPLICATION_M3U8
            Stream.Kind.DASH -> MimeTypes.APPLICATION_MPD
            else -> null
        }).setSubtitleConfigurations(what.source.subtitles.map(::subtitle)).build()
        p.setMediaSource(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, data)).createMediaSource(item), Cinema.position(what.id))
        p.prepare()
        p.playWhenReady = true
    }

    private fun subtitle(t: Subtitle): MediaItem.SubtitleConfiguration {
        val path = t.url.substringBefore('?').lowercase()
        return MediaItem.SubtitleConfiguration.Builder(Uri.parse(t.url))
            .setLanguage(t.language)
            .setMimeType(when {
                path.endsWith(".vtt") -> MimeTypes.TEXT_VTT
                path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA
                else -> MimeTypes.APPLICATION_SUBRIP
            }).build()
    }

    /** Pause because Android put the companion in the background, without changing a manual pause. */
    fun pause() {
        val p = player ?: return
        lifecyclePaused = p.playWhenReady && p.playbackState != Player.STATE_IDLE && p.playbackState != Player.STATE_ENDED
        if (lifecyclePaused) p.playWhenReady = false
        updatePlay()
    }

    fun resume() {
        val p = player ?: return
        if (lifecyclePaused) {
            lifecyclePaused = false
            p.playWhenReady = true
        }
        updatePlay()
    }

    private fun updatePlay() {
        val playing = player?.isPlaying == true
        playButton.text = if (playing) "❚❚" else "▶"
        playButton.contentDescription = ui.getString(if (playing) R.string.phone_pause else R.string.phone_play)
    }

    private fun updateProgress() {
        val p = player ?: return
        val duration = p.duration.takeIf { it >= 0 && it != Long.MAX_VALUE } ?: 0L
        seek.isEnabled = duration > 0
        if (!seek.isPressed) seek.progress = if (duration > 0) (p.currentPosition * 1000 / duration).toInt().coerceIn(0, 1000) else 0
        time.text = "${clock(p.currentPosition)} / ${clock(duration)}"
    }

    private fun clock(ms: Long): String {
        val seconds = (ms / 1000).coerceAtLeast(0)
        return if (seconds >= 3600) {
            "%d:%02d:%02d".format(Locale.getDefault(), seconds / 3600, seconds / 60 % 60, seconds % 60)
        } else "%d:%02d".format(Locale.getDefault(), seconds / 60, seconds % 60)
    }

    private fun save() {
        val what = film ?: return
        val p = player ?: return
        val duration = p.duration.takeIf { it >= 0 && it != Long.MAX_VALUE } ?: 0L
        Cinema.remember(what.id, p.currentPosition, duration, what.what)
    }

    fun release() {
        if (released) return
        save()
        released = true
        lifecyclePaused = false
        main.removeCallbacks(ticker)
        playerView.player = null
        player?.release()
        player = null
        film = null
    }
}
