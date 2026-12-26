package tv.gen.os.cinema

import android.annotation.SuppressLint
import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import tv.gen.os.R
import tv.gen.os.core.Boost
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.Spring
import tv.gen.os.core.Touch
import tv.gen.os.core.Ui
import tv.gen.os.core.fill
import tv.gen.os.core.jelly
import tv.gen.os.core.label
import tv.gen.os.core.lerp
import tv.gen.os.core.Motion
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import tv.gen.os.ui.Item
import tv.gen.os.ui.Page
import tv.gen.os.ui.PillRow
import tv.gen.os.ui.Popover
import tv.gen.os.ui.Stage
import tv.gen.os.ui.glyph
import tv.gen.os.ui.lines
import tv.gen.os.ui.screenRect
import java.util.Locale

/** What to play, and everything the player can offer beside it. */
class Film(
    val id: String, val name: String, val line: String, val source: Source, val what: Watch? = null,
    /** Everything found so far; more may still arrive while the film runs. */
    val sources: () -> List<Source> = { listOf(source) },
    val subtitles: () -> List<Subtitle> = { emptyList() },
    /** Leaves for another title or episode. The third says whose source to start with, null to let the user choose. */
    val onward: ((Title, Episode?, String?) -> Unit)? = null,
)

@OptIn(UnstableApi::class)
fun play(stage: Stage, film: Film) = stage.push(PlayerPage(stage, film))

/** Full-screen player with the controls of tvOS: a line of time with round glass buttons above and tabs below it. */
@UnstableApi
@SuppressLint("ViewConstructor")
private class PlayerPage(stage: Stage, private val film: Film) : Page(stage), Player.Listener, TimeLine.Host {
    private enum class Zone { FILM, BUTTONS, TABS, PANEL }

    // What is seen --------------------------------------------------------------------------------

    private val surface = SurfaceView(context)

    /** Only the glass looks at this. */
    private val ground = GlassScene(context).apply { shown = false }
    private val mirror = Mirror(context, surface, ground)
    private var captionLook = Captions.current()
    private val captions = context.label("", 44, 600).apply {
        gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
        captionLook.dress(this)
    }
    private val shade = object : View(context) {
        private val p = android.graphics.Paint()
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            p.shader = android.graphics.LinearGradient(0f, h * Mirror.SHADE, 0f, h.toFloat(), 0, tv.gen.os.core.black(Mirror.DARK), android.graphics.Shader.TileMode.CLAMP)
        }

        override fun onDraw(c: android.graphics.Canvas) = c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
    }
    private val line = context.label(film.line, 25, 600, white(0.92f)).lines(1)
    private val name = context.label(film.name, 54, 750).lines(1)
    private val bar = TimeLine(context, this)
    private val wheel = Wheel(context)
    private val status = context.label("", 27, 550, white(0.85f)).apply { gravity = Gravity.CENTER_HORIZONTAL }
    private val buttons = ArrayList<GlassButton>()
    private val tabs = ArrayList<GlassButton>()
    private val panels = ArrayList<() -> View>()

    /** In the middle of the picture, for fingers only. */
    private val touch = ArrayList<GlassButton>()
    private val panel = GlassPanel(context, ground, 48).apply {
        tint = 0x4d1b1d22
        blur = 20.u
        depth = 34.u
        refraction = 60.u
        floats = true
    }
    private var next: GlassButton? = null

    // State ---------------------------------------------------------------------------------------

    private val player: ExoPlayer
    private val sound = Sound()
    private var released = false
    private var zone = Zone.FILM
    private var tab = -1
    private var source = film.source
    private var side: List<Subtitle> = emptyList()
    private val failed = LinkedHashMap<String, String>()

    /** How often the source in use was tried; the address it was looked up under. */
    private var tries = 0
    private var looked: Stream.Found? = null
    private var turn = 0
    private var started = false
    private var since = 0L
    private var loadedThen = 0L
    private var deaf = false
    private var fit = Fit.FIT
    private var shape: VideoSize? = null
    private val language = resources.configuration.locales[0].language

    /** Subtitles shown for the seconds somebody wanted to hear again, until this place in the film. */
    private var replay = -1L
    override var scrub = -1L
        private set
    override var winding = 0
        private set

    private enum class Fit(val title: Int) { FIT(R.string.fit_whole), FILL(R.string.fit_fill), STRETCH(R.string.fit_stretch) }

    override val total get() = if (released) 0L else player.duration.takeIf { it != C.TIME_UNSET && !player.isCurrentMediaItemLive } ?: 0L
    override val now get() = if (released) 0L else player.currentPosition
    override val loaded get() = if (released) 0L else player.bufferedPosition
    override val paused get() = !released && !player.playWhenReady
    override val lift get() = 1f
    override val backable get() = hud.target == 1f

    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (tab >= 0) closePanel() else if (hud.target == 1f) conceal() else wake()
            return true
        }

        /** Twice on the left or right third jumps ten seconds, in the middle it pauses. */
        override fun onDoubleTap(e: MotionEvent): Boolean {
            when {
                e.x < width / 3f -> skip(-10_000)
                e.x > width * 2 / 3f -> skip(10_000)
                else -> toggle()
            }
            wake()
            return true
        }
    })

    private val hud = Spring(0f, 0.36f, 0.95f) { arrange() }

    /** 1 while a tab's panel is open: the line of time leaves and the tabs move up. */
    private val lifted = Spring(0f, 0.42f, if (Motion.reduced) 1f else 0.8f) { arrange() }

    private fun arrange() {
        val a = hud.value.coerceIn(0f, 1f)
        val l = lifted.value
        val rest = (a * (1f - l * 1.6f)).coerceIn(0f, 1f)
        shade.alpha = a
        captions.translationY = -a * lerp(262f, 440f, l).u
        for (v in listOf(line, name, bar)) {
            v.alpha = rest
            v.translationY = ((1f - a) * 26f - 90f * l).u
        }
        buttons.forEach {
            it.emerge(rest)
            it.translationY = ((1f - a) * 26f - 90f * l).u
            it.visibility = if (rest > 0.02f) VISIBLE else INVISIBLE
        }
        tabs.forEach {
            it.emerge(hud.value)
            it.translationY = ((1f - a) * 40f - LIFT * l).u
        }
        touch.forEach {
            it.emerge(rest)
            it.visibility = if (rest > 0.02f && Touch.active) VISIBLE else INVISIBLE
        }
        panel.visibility = if (l > 0.01f) VISIBLE else INVISIBLE
        panel.emerge(l * a, l * a)
        panel.translationY = ((1f - l) * 150f).u
        mirror.run((a > 0.02f || next != null) && !released)
    }

    private val hide = object : Runnable {
        override fun run() {
            if (released) return
            if (player.isPlaying && zone == Zone.FILM && scrub < 0 && winding == 0 && !stage.hasOverlay) conceal()
            else if (zone != Zone.FILM || stage.hasOverlay) postDelayed(this, 4000)
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            beat()
            postDelayed(this, if (winding != 0) 120 else 500)
        }
    }

    init {
        setBackgroundColor(0xff000000.toInt())
        isFocusableInTouchMode = true
        clipChildren = false
        ground.fill(mirror)
        fill(ground)
        addView(surface, LayoutParams(-1, -1, Gravity.CENTER))
        fill(shade)
        place(captions, 160, 620, 1600, 400)
        place(line, 84, 772, 1400, 34)
        place(name, 82, 806, 1400, 70)
        place(bar, 80, 880, 1760, 90, mirror = false)
        place(wheel, 924, 484, 72, 72)
        place(status, 460, 580, 1000, 80)
        fun round(icon: Int, name: Int, x: Int, press: (GlassButton) -> Unit) = GlassButton(context, ground, icon, context.getString(name)) {
            press(it)
            wake()
        }.also {
            buttons += it
            place(it, x, 800, 70, 70)
        }
        round(R.drawable.ic_subtitles_bold, R.string.subtitles, 1582) { menu(it) { subtitleMenu() } }
        round(R.drawable.ic_waveform_bold, R.string.audio, 1676) { menu(it) { audioMenu() } }
        round(R.drawable.ic_gauge_bold, R.string.playback, 1770) { menu(it) { playMenu() } }
        buildTabs()
        place(panel, 80, 742, 1760, 290)
        fun middle(icon: Int, name: Int, x: Int, size: Int, press: () -> Unit) {
            val b = GlassButton(context, ground, icon, context.getString(name), size * 46 / 100) {
                press()
                wake()
            }
            b.isFocusable = false // The remote has its own keys for these.
            touch += b
            place(b, x, 540 - Ui.below / 2 - size / 2, size, size)
        }
        middle(R.drawable.ic_arrow_counter_clockwise, R.string.back_10, 640, 120) { skip(-10_000) }
        middle(R.drawable.ic_pause_fill, R.string.play_pause, 885, 150) { toggle() }
        middle(R.drawable.ic_arrow_clockwise, R.string.forward_10, 1160, 120) { skip(10_000) }

        // Media3 would buffer up to 140 MB. A share of what this TV gives an app is enough for smooth 4K.
        val room = (Runtime.getRuntime().maxMemory() / 4).coerceIn(16L shl 20, 64L shl 20).toInt()
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(20_000, 50_000, 1_500, 3_000)
            .setTargetBufferBytes(room)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        Boost.forFilm()
        player = ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
            .setLoadControl(load)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        player.addListener(this)
        player.setVideoSurfaceView(surface)
        if (tv.gen.os.BuildConfig.DEBUG) surface.tag = player // For the film camera.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setPreferredTextLanguage(language).build()
        player.playWhenReady = true
        keepScreenOn = true
        stage.keepAwake = true
        hud.snap(0f)
        lifted.snap(0f)
        open(film.source, Cinema.position(film.id))
        tick.run()
        wake()
    }

    // Opening a source ------------------------------------------------------------------------------

    private fun open(s: Source, at: Long) {
        source = s
        tries = 0
        looked = null
        deaf = false
        side = choose(s.subtitles + film.subtitles())
        busy(if (failed.isEmpty()) "" else context.getString(R.string.trying_next, failed.size + 1))
        // One short look saves the player its long tries at a host that is dead or wants a cookie.
        if (s.own || !s.url.startsWith("http")) load(Stream.guess(s.url, s.kind), at) else look(at)
    }

    private fun look(at: Long) {
        val s = source
        val mine = ++turn
        Os.async({ Stream.look(s.url, s.headers) }) { r ->
            if (released || mine != turn) return@async
            r.onSuccess {
                looked = it
                Log.i("Gen", "stream: ${it.kind}")
                load(it.kind, at)
            }
            r.onFailure { e ->
                if (e is Stream.Refused) giveUp(e.why, at)
                else {
                    // Nobody answered this look; the player is more patient.
                    looked = Stream.Found(Stream.guess(s.url, s.kind), Stream.BROWSER)
                    load(looked!!.kind, at)
                }
            }
        }
    }

    private fun load(kind: Stream.Kind, at: Long) {
        turn++
        tries++
        started = false
        since = SystemClock.uptimeMillis()
        loadedThen = 0
        val s = source
        val asked = s.headers.entries.firstOrNull { it.key.equals("user-agent", true) }?.value
        val plain = s.headers.filterKeys { !it.equals("user-agent", true) }
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(looked?.agent?.takeIf { it.isNotEmpty() } ?: asked ?: if (s.own) "GenTvOs" else Stream.BROWSER)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000).setReadTimeoutMs(20_000)
            .apply { if (!s.own) setDefaultRequestProperties(plain) }
        // Keys to somebody's own server, cookies and passwords go to the host they belong to and nobody else.
        val home = Uri.parse(s.url)
        val secret = HashMap<String, String>()
        if (s.own) secret += plain
        looked?.cookie?.takeIf { it.isNotEmpty() }?.let { c -> secret["Cookie"] = listOfNotNull(plain.entries.firstOrNull { it.key.equals("cookie", true) }?.value, c).joinToString("; ") }
        home.userInfo?.let {
            val user = runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
            secret["Authorization"] = "Basic " + Base64.encodeToString(user.toByteArray(), Base64.NO_WRAP)
        }
        val data = ResolvingDataSource.Factory(http) { d ->
            if (secret.isNotEmpty() && Stream.sameOrigin(home, d.uri)) d.withAdditionalHeaders(secret) else d
        }
        val item = MediaItem.Builder().setUri(s.url).setMimeType(when (kind) {
            Stream.Kind.HLS -> MimeTypes.APPLICATION_M3U8
            Stream.Kind.DASH -> MimeTypes.APPLICATION_MPD
            else -> null
        }).setSubtitleConfigurations(side.map { t ->
            val path = t.url.substringBefore('?').lowercase()
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(t.url)).setLanguage(t.language).setMimeType(when {
                path.endsWith(".vtt") -> MimeTypes.TEXT_VTT
                path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA
                else -> MimeTypes.APPLICATION_SUBRIP
            }).build()
        }).build()
        player.setMediaSource(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, data)).createMediaSource(item), at)
        player.prepare()
    }

    /** Subtitles that came with the source or from subtitle add-ons: the user's language first, then English. */
    private fun choose(all: List<Subtitle>): List<Subtitle> {
        val own = Locale.forLanguageTag(language)
        fun fits(s: Subtitle, l: Locale) = s.language.equals(l.language, true) || s.language.startsWith(l.language + "-", true) || s.language.equals(l.isO3Language, true) || s.language.equals(l.getDisplayLanguage(Locale.ENGLISH), true)
        return (all.filter { fits(it, own) }.take(4) + all.filter { fits(it, Locale.ENGLISH) }.take(3)).distinctBy { it.url }
    }

    private fun busy(text: String) {
        status.text = text
        status.alpha = 1f
    }

    override fun onPlayerError(e: PlaybackException) {
        if (released) return
        val at = maxOf(player.currentPosition, if (started) 0L else Cinema.position(film.id))
        val code = generateSequence(e.cause) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
        val why = if (code != null) "HTTP $code" else e.errorCodeName.removePrefix("ERROR_CODE_")
        Log.i("Gen", "player: $why, try $tries, looked ${looked?.kind}")
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            player.seekToDefaultPosition()
            player.prepare()
            return
        }
        // It ran and stopped: most likely the network. The same source gets two more chances.
        if (started && tries < 4) {
            tries++
            since = SystemClock.uptimeMillis()
            postDelayed({ if (!released && player.playerError != null) player.prepare() }, 1500)
            return
        }
        val broken = e.errorCode in 4000..4999 // The TV itself cannot decode it; no other way of asking helps.
        when {
            // A dead subtitle address must not cost the film: once more without them.
            !broken && side.isNotEmpty() -> {
                side = emptyList()
                load(looked?.kind ?: Stream.guess(source.url, source.kind), at)
            }
            else -> giveUp(why, at)
        }
    }

    /** This source is out. The next one starts where this one ended; only when none is left the user hears of it. */
    private fun giveUp(why: String, at: Long) {
        turn++
        failed[source.url] = why
        Log.i("Gen", "source ${failed.size} failed: $why")
        val all = film.sources().distinctBy { it.url }
        val i = all.indexOfFirst { it.url == source.url }
        val other = (all.drop(i + 1) + all.take(maxOf(i, 0))).firstOrNull { it.url !in failed }
        if (other != null && failed.size < MOST) return open(other, at)
        if (!stage.isTop(this)) return
        stage.pop()
        stage.dialog(context.getString(R.string.play_failed), context.getString(R.string.play_failed_all, failed.size, why), context.getString(R.string.done) to {})
    }

    override fun onTracksChanged(t: Tracks) {
        if (t.isEmpty) return
        if (t.containsType(C.TRACK_TYPE_VIDEO) && !t.isTypeSupported(C.TRACK_TYPE_VIDEO, true)) {
            Os.main.post { if (!released) giveUp(context.getString(R.string.no_decoder), maxOf(now, Cinema.position(film.id))) }
            return
        }
        if (!deaf && t.containsType(C.TRACK_TYPE_AUDIO) && !t.isTypeSupported(C.TRACK_TYPE_AUDIO, true)) {
            deaf = true
            stage.toast(context.getString(R.string.no_sound_format))
        }
    }

    override fun onPlaybackStateChanged(state: Int) {
        if (state == Player.STATE_READY) {
            if (!started) {
                started = true
                tries = 1
                failed.clear()
                status.text = ""
                tune()
                wake()
            }
        }
        if (state == Player.STATE_ENDED && stage.isTop(this)) follow()?.let { goOn(it) } ?: stage.pop()
        since = SystemClock.uptimeMillis()
        spin()
    }

    private fun spin() {
        val on = !Motion.hand && !released && scrub < 0 && (player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE)
        wheel.alpha = if (on) 1f else 0f
        if (on) wheel.invalidate()
        // The finger's pause button lies in the same place.
        touch.getOrNull(1)?.alpha = if (on) 0f else 1f
    }

    override fun onAudioSessionIdChanged(id: Int) {
        tune()
    }

    private fun tune(): Boolean = sound.set(player.audioSessionId, Os.store[Prefs.speech], Os.store[Prefs.softSound])

    // Time --------------------------------------------------------------------------------------------

    private fun beat() {
        if (released) return
        if (winding != 0) {
            // 2×, 3× and 4× as on Apple's remote: steps through the film, not its real speed.
            scrub = ((if (scrub >= 0) scrub else now) + winding * 2_400L).coerceIn(0, total)
            if (scrub == 0L || scrub == total) stopWinding()
            preview()
        }
        // A host that takes the call and then says nothing would keep the wheel turning for ever.
        if (!started && player.playbackState == Player.STATE_BUFFERING) {
            if (player.totalBufferedDuration != loadedThen) {
                loadedThen = player.totalBufferedDuration
                since = SystemClock.uptimeMillis()
            } else if (SystemClock.uptimeMillis() - since > 30_000) {
                player.stop()
                giveUp("TIMEOUT", Cinema.position(film.id))
            }
        }
        if (replay in 0..now) {
            replay = -1
            text(false)
        }
        val left = total - now
        val near = total > 600_000 && left in 1..45_000 && player.isPlaying && hud.target == 0f && follow() != null && film.onward != null
        if (near != (next != null)) offer(near)
        bar.invalidate()
    }

    /** The next episode, offered in the corner while the credits roll. */
    private fun offer(on: Boolean) {
        next?.let { removeView(it) }
        next = null
        if (!on) return mirror.run(hud.target > 0f)
        mirror.run(true)
        val b = GlassButton(context, ground, 0, context.getString(R.string.next_episode)) { follow()?.let { goOn(it) } }
        b.isFocusable = false
        b.open = true
        place(b, 1840 - b.wide, 964, b.wide, 66)
        next = b
    }

    private fun follow(): Episode? {
        val all = film.what?.title?.episodes ?: return null
        val e = film.what.episode ?: return null
        val i = all.indexOfFirst { it.id == e.id || it.season == e.season && it.number == e.number }
        return if (i < 0) null else all.getOrNull(i + 1)?.takeIf { it.season != 0 || e.season == 0 }
    }

    private fun goOn(e: Episode) {
        val t = film.what?.title ?: return
        film.onward?.invoke(t, e, source.addon) ?: stage.pop()
    }

    private fun toggle() {
        if (scrub >= 0) return commit(true)
        player.playWhenReady = !player.playWhenReady
    }

    private fun skip(by: Long) {
        if (!player.isCurrentMediaItemSeekable) return
        val from = now
        player.setSeekParameters(SeekParameters.EXACT)
        player.seekTo((from + by).coerceIn(0, maxOf(total, 0L)))
        // What was missed is shown as text the second time.
        if (by < 0 && !texting() && textGroups().isNotEmpty() && zone == Zone.FILM) {
            if (replay < 0) text(true)
            replay = maxOf(replay, from)
        }
        bar.invalidate()
    }

    private val settle = Runnable {
        if (!released && scrub >= 0) {
            player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
            player.seekTo(scrub)
        }
    }
    private var home = -1L

    /** Whether it played when the search began. */
    private var ran = false
    private var shownAt = 0L

    /** The picture itself follows the search, a moment behind the hand so weak TVs keep up. */
    private fun preview() {
        if (home < 0) {
            home = now
            ran = player.playWhenReady
            player.pause()
            bar.searching(true)
        }
        // While winding there is no moment of rest to wait for.
        val t = SystemClock.uptimeMillis()
        if (winding == 0 || t - shownAt > 600) {
            shownAt = t
            removeCallbacks(settle)
            postDelayed(settle, if (winding == 0) 260 else 0)
        }
        bar.invalidate()
    }

    override fun drag(to: Long, done: Boolean): Boolean {
        if (hud.target != 1f || tab >= 0 || !player.isCurrentMediaItemSeekable) return false
        if (to < 0) cancel() else {
            scrub = to
            preview()
            if (done) commit(ran)
        }
        wake()
        return true
    }

    private fun search(by: Long) {
        if (!player.isCurrentMediaItemSeekable || total <= 0) return
        scrub = ((if (scrub >= 0) scrub else now) + by).coerceIn(0, total)
        preview()
    }

    private fun wind(dir: Int) {
        if (!player.isCurrentMediaItemSeekable || total <= 0) return
        winding = if (winding * dir > 0) dir * (kotlin.math.abs(winding) % 4 + 1).coerceAtLeast(2) else dir * 2
        removeCallbacks(tick)
        tick.run()
    }

    private fun stopWinding() {
        winding = 0
    }

    private fun commit(play: Boolean) {
        val to = scrub
        endSearch()
        if (to >= 0) {
            player.setSeekParameters(SeekParameters.EXACT)
            player.seekTo(to)
        }
        player.playWhenReady = play
    }

    private fun cancel() {
        val to = home
        endSearch()
        if (to >= 0) {
            player.setSeekParameters(SeekParameters.EXACT)
            player.seekTo(to)
            player.playWhenReady = ran
        }
    }

    private fun endSearch() {
        removeCallbacks(settle)
        winding = 0
        scrub = -1
        home = -1
        bar.searching(false)
        bar.invalidate()
    }

    // Controls --------------------------------------------------------------------------------------

    private fun wake() {
        if (next != null) offer(false)
        hud.to(1f)
        removeCallbacks(hide)
        postDelayed(hide, Motion.stay(5000))
        stage.refreshBack()
    }

    private fun conceal() {
        removeCallbacks(hide)
        if (tab >= 0) closePanel()
        enter(Zone.FILM)
        hud.to(0f)
        stage.refreshBack()
    }

    private fun enter(z: Zone, at: Int = 0) {
        zone = z
        when (z) {
            Zone.FILM -> requestFocus()
            Zone.BUTTONS -> buttons.getOrNull(at)?.requestFocus()
            Zone.TABS -> tabs.getOrNull(at)?.requestFocus()
            Zone.PANEL -> stops().getOrNull(at)?.requestFocus()
        }
    }

    /** What the remote can reach in the open panel. */
    private var stops: () -> List<View> = { emptyList() }

    /** What left and right walk along. */
    private fun row(): List<View> = when (zone) {
        Zone.FILM -> emptyList()
        Zone.BUTTONS -> buttons
        Zone.TABS -> tabs
        Zone.PANEL -> stops()
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val first = down && e.repeatCount == 0
        when (e.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> if (first) toggle()
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (first) if (scrub >= 0) commit(true) else player.play()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (first) player.pause()
            KeyEvent.KEYCODE_MEDIA_REWIND -> if (first) wind(-1)
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (first) wind(1)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (zone != Zone.FILM) {
                    removeCallbacks(hide)
                    postDelayed(hide, Motion.stay(5000))
                    return super.dispatchKeyEvent(e)
                }
                if (first) next.let { n -> if (n != null) follow()?.let { goOn(it) } else toggle() }
                if (next != null || released) return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) across(if (e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1, e.repeatCount)
            KeyEvent.KEYCODE_DPAD_UP -> if (first) up()
            KeyEvent.KEYCODE_DPAD_DOWN -> if (first) down()
            else -> return super.dispatchKeyEvent(e)
        }
        if (down && !released) wake()
        return true
    }

    private fun across(dir: Int, held: Int) {
        val row = row()
        if (row.isEmpty()) {
            when {
                winding != 0 -> if (held == 0) wind(dir)
                !player.playWhenReady || scrub >= 0 -> search(dir * 10_000L * (1 + held / 6))
                held == 0 -> skip(dir * 10_000L)
                held == 3 -> wind(dir)
            }
            return
        }
        val i = row.indexOfFirst { it.isFocused }
        val to = i + dir * Ui.dir
        if (i < 0) row.first().requestFocus()
        else if (to !in row.indices) {
            if (held == 0) row[i].jelly?.bump(Motion.towardsX, Motion.towardsY)
        } else {
            row[to].requestFocus()
            if (zone == Zone.TABS && tab >= 0) openPanel(to)
        }
    }

    private fun up() {
        when (zone) {
            Zone.FILM -> if (hud.target == 1f) enter(Zone.BUTTONS)
            Zone.BUTTONS -> buttons.firstOrNull { it.isFocused }?.jelly?.bump(0, -1)
            Zone.TABS -> {
                closePanel()
                enter(Zone.FILM)
            }
            Zone.PANEL -> enter(Zone.TABS, tab)
        }
    }

    private fun down() {
        when (zone) {
            Zone.FILM -> enter(Zone.TABS)
            Zone.BUTTONS -> enter(Zone.FILM)
            Zone.TABS -> {
                val i = tabs.indexOfFirst { it.isFocused }.coerceAtLeast(0)
                if (tab < 0) openPanel(i)
                if (stops().isNotEmpty()) enter(Zone.PANEL)
            }
            Zone.PANEL -> {}
        }
    }

    override fun back(): Boolean {
        when {
            scrub >= 0 -> cancel()
            tab >= 0 -> {
                closePanel()
                enter(Zone.FILM)
                wake()
            }
            hud.target == 1f && !Touch.active -> conceal()
            else -> return false
        }
        return true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        taps.onTouchEvent(e)
        return true
    }

    // Menus ------------------------------------------------------------------------------------------

    private fun menu(b: GlassButton, items: () -> List<Item>) {
        b.open = true
        stage.show(Held(b, items))
    }

    /** The button stays lit as long as its menu is there. */
    private inner class Held(private val b: GlassButton, items: () -> List<Item>) : tv.gen.os.ui.Overlay(context) {
        private val menu = Popover(context, ground, b.screenRect(), items).also {
            it.close = { close() }
            addView(it, LayoutParams(-1, -1))
        }

        override fun enter() = menu.enter()
        override fun back() = menu.back()
        override fun leave(done: () -> Unit) {
            b.open = false
            wake()
            menu.leave(done)
        }
    }

    private fun tongue(lang: String?, label: String?): String {
        val l = lang?.takeIf { it != "und" }?.let { Locale.forLanguageTag(it).getDisplayLanguage(resources.configuration.locales[0]) }
        val own = lang?.let { Locale.forLanguageTag(it) }?.let { it.getDisplayLanguage(it) }.orEmpty()
        val more = label?.takeIf { it != lang }.orEmpty()
        return when {
            l == null -> more
            more.startsWith(l, true) -> more
            // "Türkçe (Zorunlu)" behind "Turkish" says the same thing twice.
            own.isNotEmpty() && more.startsWith(own, true) -> l + more.drop(own.length)
            else -> "$l  $more"
        }.trim().ifEmpty { context.getString(R.string.unknown) }
    }

    private fun groups(type: Int) = player.currentTracks.groups.filter { it.type == type && it.isSupported }
    private fun textGroups() = groups(C.TRACK_TYPE_TEXT)
    private fun texting() = C.TRACK_TYPE_TEXT !in player.trackSelectionParameters.disabledTrackTypes && textGroups().any { it.isSelected }

    private fun text(on: Boolean) {
        val b = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !on)
        if (on && textGroups().none { it.isSelected }) textGroups().let { all -> all.firstOrNull { it.getTrackFormat(0).language?.startsWith(language) == true } ?: all.firstOrNull() }
            ?.let { b.setOverrideForType(TrackSelectionOverride(it.mediaTrackGroup, 0)) }
        player.trackSelectionParameters = b.build()
    }

    private fun pick(type: Int, g: Tracks.Group) {
        replay = -1
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0)).build()
    }

    private fun name(g: Tracks.Group) = g.getTrackFormat(0).let { tongue(it.language, it.label) }

    private fun subtitleMenu(): List<Item> = buildList {
        val all = textGroups()
        val on = texting()
        add(Item.Head(context.getString(R.string.subtitles)))
        if (all.isEmpty()) add(Item.Choice(context.getString(R.string.no_subtitles), checked = true))
        else {
            add(Item.Choice(context.getString(R.string.on), checked = on) {
                replay = -1
                text(true)
            })
            add(Item.Choice(context.getString(R.string.off), checked = !on) {
                replay = -1
                text(false)
            })
            add(Item.Line)
            add(Item.Choice(context.getString(R.string.language), all.firstOrNull { it.isSelected }?.let { name(it) } ?: context.getString(R.string.off), into = {
                listOf(Item.Head(context.getString(R.string.language))) + all.map { g -> Item.Choice(name(g), checked = on && g.isSelected) { pick(C.TRACK_TYPE_TEXT, g) } }
            }))
        }
        if (all.isEmpty()) add(Item.Line)
        val now = Os.store[Prefs.captions]
        add(Item.Choice(context.getString(R.string.caption_style), STYLES[now]?.let { context.getString(it) }.orEmpty(), into = {
            listOf(Item.Head(context.getString(R.string.caption_style))) + STYLES.map { (id, n) ->
                Item.Choice(context.getString(n), checked = id == now) {
                    Os.store[Prefs.captions] = id
                    redress()
                }
            } + listOf(Item.Line, Item.Choice(context.getString(R.string.manage_styles)) { stage.openSettings("captions") })
        }))
    }

    private fun redress() {
        captionLook = Captions.current()
        captionLook.dress(captions)
        captions.text = captionLook.boxed(captions.text.toString())
    }

    override fun shown() = redress()

    private fun audioMenu(): List<Item> = buildList {
        val names = listOf(R.string.off, R.string.speech_more, R.string.speech_most)
        val speech = Os.store[Prefs.speech].coerceIn(0, 2)
        val soft = Os.store[Prefs.softSound]
        fun tell() {
            if (!tune()) stage.toast(context.getString(R.string.not_supported))
        }
        add(Item.Head(context.getString(R.string.audio)))
        add(Item.Choice(context.getString(R.string.speech), context.getString(names[speech]), into = {
            listOf(Item.Head(context.getString(R.string.speech))) + names.mapIndexed { i, n ->
                Item.Choice(context.getString(n), checked = i == speech) {
                    Os.store[Prefs.speech] = i
                    tell()
                }
            }
        }))
        add(Item.Choice(context.getString(R.string.soft_sound), checked = soft) {
            Os.store[Prefs.softSound] = !soft
            tell()
        })
        val all = groups(C.TRACK_TYPE_AUDIO)
        if (all.isEmpty()) return@buildList
        add(Item.Line)
        add(Item.Head(context.getString(R.string.audio_track)))
        all.forEach { g -> add(Item.Choice(name(g), checked = g.isSelected) { pick(C.TRACK_TYPE_AUDIO, g) }) }
    }

    private fun playMenu(): List<Item> = buildList {
        add(Item.Head(context.getString(R.string.playback)))
        val speed = player.playbackParameters.speed
        fun name(s: Float) = if (s == 1f) context.getString(R.string.speed_normal) else "%s×".format(s.toString().removeSuffix(".0"))
        add(Item.Choice(context.getString(R.string.speed), name(speed), into = {
            listOf(Item.Head(context.getString(R.string.speed))) + listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).map { s -> Item.Choice(name(s), checked = s == speed) { player.setPlaybackSpeed(s) } }
        }))
        add(Item.Choice(context.getString(R.string.picture), context.getString(fit.title), into = {
            listOf(Item.Head(context.getString(R.string.picture))) + Fit.values().map { f ->
                Item.Choice(context.getString(f.title), checked = f == fit) {
                    fit = f
                    shape?.let { size(it) }
                }
            }
        }))
    }

    // Tabs ---------------------------------------------------------------------------------------------

    private fun buildTabs() {
        fun tab(name: Int, make: () -> View) {
            val i = tabs.size
            val b = GlassButton(context, ground, 0, context.getString(name)) {
                // Moving to a tab has opened it already; pressing leads into it.
                if (this.tab == i && !Touch.active && stops().isNotEmpty()) enter(Zone.PANEL)
                else if (this.tab == i) closePanel() else {
                    openPanel(i)
                    zone = Zone.TABS
                }
                wake()
            }
            val x = 80 + tabs.sumOf { it.wide + 24 }
            tabs += b
            panels += make
            place(b, x, 964, b.wide, 66)
        }
        val t = film.what?.title
        tab(R.string.info) { info() }
        if (!t?.cast.isNullOrEmpty()) tab(R.string.cast) { cast(t!!) }
        val e = film.what?.episode
        if (t != null && e != null && t.episodes.size > 1 && film.onward != null) tab(R.string.episodes) { episodes(t, e) }
        if (film.what != null) tab(R.string.sources) { sources() }
        if (film.onward != null && History.open().any { it.content != t?.id && it.named }) tab(R.string.continue_watching) { others(t?.id.orEmpty()) }
    }

    private fun openPanel(i: Int) {
        if (tab == i) return
        tabs.getOrNull(tab)?.open = false
        tab = i
        tabs[i].open = true
        panel.removeAllViews()
        val v = panels[i]()
        panel.addView(v, LayoutParams(-1, -1))
        Spring(0f, 0.3f, 1f) { v.alpha = it.coerceIn(0f, 1f) }.to(1f)
        lifted.to(1f)
    }

    private fun closePanel() {
        if (tab < 0) return
        tabs[tab].open = false
        tab = -1
        stops = { emptyList() }
        lifted.to(0f)
    }

    private fun info(): View {
        val t = film.what?.title
        val f = FrameLayout(context)
        f.clipChildren = false
        val picture = t?.background.orEmpty().ifEmpty { t?.poster.orEmpty() }
        var x = 40
        if (picture.isNotEmpty()) {
            f.place(Card(context, Card.Shape.PICTURE, "", "", film.what?.episode?.picture.orEmpty().ifEmpty { picture }) {}.apply { isFocusable = false }, 36, 60, 300, 238)
            x = 372
        }
        f.place(context.label(film.name, 34, 700).lines(1), x, 40, 1290 - x, 46)
        f.place(context.label(listOf(film.line, t?.facts.orEmpty()).filter { it.isNotEmpty() }.joinToString("   "), 23, 600, white(0.65f)).lines(1), x, 90, 1290 - x, 32)
        f.place(context.label(film.what?.episode?.overview.orEmpty().ifEmpty { t?.description.orEmpty() }, 25, 450, white(0.88f)).lines(4).apply { setLineSpacing(6.u, 1f) }, x, 132, 1290 - x, 136)
        val rows = ArrayList<View>()
        rows += PillRow(context, context.getString(R.string.from_start), icon = context.glyph(R.drawable.ic_arrow_counter_clockwise)) {
            player.seekTo(0)
            player.play()
            conceal()
        }
        val e = follow()
        if (e != null && film.onward != null) rows += PillRow(context, context.getString(R.string.next_episode), icon = context.glyph(R.drawable.ic_play_fill)) { goOn(e) }
        rows.forEachIndexed { i, v -> f.place(v, 1330, (if (rows.size == 1) 112 else 70) + i * 84, 390, 68) }
        stops = { rows }
        return f
    }

    private fun strip(shape: Card.Shape, cards: List<Card>): View {
        val s = Strip(context)
        cards.forEach { s.add(it, shape) }
        stops = { cards }
        return s
    }

    private fun cast(t: Title) = strip(Card.Shape.PERSON, t.cast.map { a -> Card(context, Card.Shape.PERSON, a.name, a.role, a.photo) {} })

    private fun episodes(t: Title, now: Episode): View {
        val all = t.episodes.filter { it.season == now.season }
        val at = all.indexOfFirst { it.id == now.id }.coerceAtLeast(0)
        // From one before this episode on: what comes next is what people look for.
        return strip(Card.Shape.PICTURE, all.drop((at - 1).coerceAtLeast(0)).take(40).map { e ->
            Card(context, Card.Shape.PICTURE, "${e.number}. ${e.name}", if (e.id == now.id) context.getString(R.string.playing_now) else "", e.picture.ifEmpty { t.background }) {
                if (e.id != now.id) film.onward?.invoke(t, e, source.addon)
            }
        })
    }

    private fun sources() = strip(Card.Shape.TEXT, film.sources().distinctBy { it.url }.take(40).map { s ->
        Card(context, Card.Shape.TEXT, s.name, s.addon + (failed[s.url]?.let { "  ·  $it" }.orEmpty()), chosen = s.url == source.url) {
            if (s.url != source.url) {
                val at = now
                player.stop()
                failed.clear()
                closePanel()
                enter(Zone.FILM)
                open(s, at)
            }
        }
    })

    private fun others(id: String) = strip(Card.Shape.PICTURE, History.open().filter { it.content != id && it.named }.take(20).map { h ->
        val w = h.watch
        Card(context, Card.Shape.PICTURE, w.title.name, w.episode?.let { context.getString(R.string.episode_short, it.season, it.number) }.orEmpty(), w.title.background.ifEmpty { w.title.poster }, h.part) {
            film.onward?.invoke(w.title, null, null)
        }
    })

    // Picture ------------------------------------------------------------------------------------------

    override fun onVideoSizeChanged(v: VideoSize) = size(v)

    private fun size(v: VideoSize) {
        if (v.width == 0 || v.height == 0 || width == 0) return
        shape = v
        val ratio = v.width * v.pixelWidthHeightRatio / v.height
        val screen = width.toFloat() / height
        val wide = ratio > screen
        val to = when {
            fit == Fit.STRETCH -> LayoutParams(-1, -1, Gravity.CENTER)
            wide == (fit == Fit.FIT) -> LayoutParams(width, (width / ratio).toInt(), Gravity.CENTER)
            else -> LayoutParams((height * ratio).toInt(), height, Gravity.CENTER)
        }
        // Streams change resolution while they play; the surface only moves when the shape changes.
        if (to.width != surface.layoutParams.width || to.height != surface.layoutParams.height) surface.layoutParams = to
    }

    override fun onCues(group: CueGroup) {
        captions.text = captionLook.boxed(group.cues.mapNotNull { it.text?.toString() }.distinct().joinToString("\n"))
    }

    override fun onIsPlayingChanged(playing: Boolean) {
        if (started && !Motion.hand) wake()
    }

    override fun onPlayWhenReadyChanged(play: Boolean, reason: Int) {
        touch.getOrNull(1)?.show(if (play) R.drawable.ic_pause_fill else R.drawable.ic_play_fill)
        bar.invalidate()
    }

    // Coming and going ---------------------------------------------------------------------------------

    override fun focusFirst() {
        zone = Zone.FILM
        requestFocus()
    }

    override fun onWindowVisibilityChanged(v: Int) {
        super.onWindowVisibilityChanged(v)
        if (v != VISIBLE && !released) {
            save()
            player.pause()
        }
    }

    /** A source that never opened must not wipe out where the film was left. */
    private fun save() {
        if (started) Cinema.remember(film.id, if (home >= 0) home else player.currentPosition, player.duration, film.what)
    }

    override fun gone() {
        save()
        released = true
        turn++
        stage.keepAwake = false
        for (r in listOf(tick, hide, settle)) removeCallbacks(r)
        mirror.free()
        sound.free()
        player.release()
    }

    private companion object {
        /** So many sources are tried before the user is asked to choose. */
        const val MOST = 8
        const val LIFT = 306f
        val STYLES = linkedMapOf(
            "classic" to R.string.caption_classic, "large" to R.string.caption_large, "outline" to R.string.caption_outline,
            "clear" to R.string.caption_clear, "own" to R.string.caption_own,
        )
    }
}
