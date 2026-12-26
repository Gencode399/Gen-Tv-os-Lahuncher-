package tv.gen.os.phone

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.media3.common.util.UnstableApi
import tv.gen.os.cinema.Cinema
import tv.gen.os.cinema.Film
import tv.gen.os.cinema.Stream
import tv.gen.os.cinema.Subtitle
import tv.gen.os.core.Os
import java.util.Locale

/** The phone's full-screen player, using the same source resolver and Media3 engine as Gen TV OS. */
@OptIn(UnstableApi::class)
class PhonePlayer(ctx: Context) {
    private val context = ctx.applicationContext
    val view = PlayerView(ctx).apply {
        useController = true
        controllerShowTimeoutMs = 5000
        setBackgroundColor(0xff000000.toInt())
    }

    private var player: ExoPlayer? = null
    private var film: Film? = null
    private var released = false

    fun start(what: Film) {
        film = what
        released = false
        val p = ExoPlayer.Builder(context).build()
        player = p
        view.player = p
        p.playWhenReady = true
        open(what)
    }

    private fun open(what: Film) {
        val source = what.source
        Os.async({
            val found = if (source.own) null else runCatching { Stream.look(source.url, source.headers) }.getOrNull()
            found ?: Stream.Found(Stream.guess(source.url, source.kind), Stream.BROWSER)
        }) { result ->
            if (released) return@async
            val found = result.getOrNull() ?: Stream.Found(Stream.guess(source.url, source.kind), Stream.BROWSER)
            load(what, found)
        }
    }

    private fun load(what: Film, found: Stream.Found) {
        val p = player ?: return
        val source = what.source
        val asked = source.headers.entries.firstOrNull { it.key.equals("user-agent", true) }?.value
        val plain = source.headers.filterKeys { !it.equals("user-agent", true) }
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(found.agent.takeIf { it.isNotEmpty() } ?: asked ?: Stream.BROWSER)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000).setReadTimeoutMs(20_000)
            .apply { if (!source.own) setDefaultRequestProperties(plain) }
        val home = Uri.parse(source.url)
        val secret = HashMap<String, String>()
        if (source.own) secret += plain
        found.cookie.takeIf { it.isNotEmpty() }?.let { cookie ->
            secret["Cookie"] = listOfNotNull(plain.entries.firstOrNull { it.key.equals("cookie", true) }?.value, cookie).joinToString("; ")
        }
        home.userInfo?.let { secret["Authorization"] = "Basic " + Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP) }
        val data = ResolvingDataSource.Factory(http) { d ->
            if (secret.isNotEmpty() && d.uri.scheme == home.scheme && d.uri.host == home.host && d.uri.port == home.port) d.withAdditionalHeaders(secret) else d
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
        view.player = null
        player?.release()
        player = null
        film = null
    }
}
