package tv.gen.os

import android.annotation.TargetApi
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Log
import android.view.KeyEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import tv.gen.os.core.Motion
import tv.gen.os.core.Os
import tv.gen.os.home.SearchPage
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors

/**
 * Films the running app for the advertisement, in debug builds only. It holds the animation clock and turns it by
 * 1/60 s per picture, however long drawing one takes, so a slow machine still gives a perfectly smooth film.
 *
 *   am broadcast -n tv.gen.os/.FilmCamera --es name home --ei frames 240 --es keys "30:R;70:D;120:go/control"
 *
 * `--ei play 12000` also plays the film in the player from there on, picture by picture.
 */
@UnstableApi
@TargetApi(29)
class FilmCamera : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val a = HomeActivity.current ?: return log("no activity")
        if (Motion.hand) return log("busy")
        val steps = i.getStringExtra("keys").orEmpty().split(';').filter { ':' in it }.groupBy({ it.substringBefore(':').toInt() }, { it.substringAfter(':') })
        Shot(a, i.getStringExtra("name") ?: "shot", i.getIntExtra("frames", 60), steps, i.getIntExtra("play", -1)).start()
    }

    private class Shot(private val a: HomeActivity, private val name: String, private val frames: Int, private val steps: Map<Int, List<String>>, private val play: Int) {
        private val dir = File(a.getExternalFilesDir(null), "film/$name").apply { deleteRecursively(); mkdirs() }
        private val root: View = a.window.decorView
        private val pool = ArrayBlockingQueue<Bitmap>(3)
        private val disk = Executors.newFixedThreadPool(2)
        private val film: SurfaceView? = if (play >= 0) find(root) else null
        private val picture = film?.let { Bitmap.createBitmap(it.width, it.height, Bitmap.Config.ARGB_8888) }
        private val up = HashMap<Int, Int>()

        private fun find(v: View): SurfaceView? = if (v is SurfaceView) v else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }

        fun start() {
            repeat(3) { pool.put(Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)) }
            log("$name: ${root.width}x${root.height}, $frames pictures")
            Motion.hand = true
            frame(0)
        }

        private fun act(n: Int) {
            up.remove(n)?.let { key(it, KeyEvent.ACTION_UP) }
            for (s in steps[n].orEmpty()) when (s) {
                "go/control" -> a.stage.openControl()
                "go/switcher" -> a.stage.openSwitcher()
                "go/cinema" -> a.stage.openCinema()
                "go/search" -> a.stage.push(SearchPage(a.stage))
                "go/back" -> a.stage.home()
                else -> if (s.startsWith("go/settings")) a.stage.openSettings(s.removePrefix("go/settings").trimStart('/'))
                else KEYS[s]?.let {
                    key(it, KeyEvent.ACTION_DOWN)
                    up[n + 1] = it // Drawing is slow, and a key held for half a second means something else.
                } ?: log("unknown step $s")
            }
        }

        private fun key(code: Int, action: Int) {
            val t = android.os.SystemClock.uptimeMillis()
            val used = a.dispatchKeyEvent(KeyEvent(t, t, action, code, 0))
            // What nobody handles moves the focus. Android does this above the activity, where this key never was.
            val way = WAYS[code] ?: return
            if (!used && action == KeyEvent.ACTION_DOWN) root.findFocus()?.let { it.focusSearch(way)?.requestFocus(way) }
        }

        private fun frame(n: Int) {
            if (n == frames) {
                Motion.hand = false
                disk.shutdown()
                Thread {
                    disk.awaitTermination(5, java.util.concurrent.TimeUnit.MINUTES)
                    log("FILMED $name")
                }.start()
                return
            }
            act(n)
            Motion.turn(1 / 60f)
            val look = {
                root.invalidate()
                root.viewTreeObserver.registerFrameCommitCallback { Os.main.post { shoot(n, 0) } }
            }
            val player = film?.tag as? ExoPlayer ?: return look()
            // The film has 24 pictures a second: only go on when the next one is due, and wait until it is on screen.
            val picture = (play + n * 1000L / 60) * 24 / 1000
            if (picture == shown) return look()
            shown = picture
            var done = false
            var eye: Player.Listener? = null
            val go = { late: Boolean ->
                if (!done) {
                    done = true
                    eye?.let(player::removeListener)
                    if (late) log("$name $n: the film was late, state ${player.playbackState} ${player.playerError?.errorCodeName}")
                    Os.main.postDelayed(look, 50)
                }
            }
            eye = object : Player.Listener {
                override fun onRenderedFirstFrame() = go(false)
            }
            player.addListener(eye)
            player.setSeekParameters(SeekParameters.EXACT)
            player.setPlaybackSpeed(0.02f)
            player.seekTo(picture * 1000 / 24 + 12)
            Os.main.postDelayed({ go(true) }, 12000)
        }

        private var shown = -1L

        private fun shoot(n: Int, tries: Int) {
            if (film == null) return window(n, tries)
            PixelCopy.request(film, picture!!, { r ->
                if (r != PixelCopy.SUCCESS) log("$name $n: film copy $r")
                window(n, tries)
            }, Os.main)
        }

        private fun window(n: Int, tries: Int) {
            val b = pool.poll() ?: return Os.main.postDelayed({ window(n, tries) }, 20).let {}
            PixelCopy.request(a.window, b, { r ->
                if (r != PixelCopy.SUCCESS) {
                    pool.put(b)
                    log("$name $n: window copy $r")
                    if (tries < 5) Os.main.postDelayed({ shoot(n, tries + 1) }, 100) else frame(n + 1)
                    return@request
                }
                val whole = if (film == null) b else Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also {
                    val c = Canvas(it)
                    c.drawColor(0xff000000.toInt())
                    val at = IntArray(2).also(film::getLocationInWindow)
                    c.drawBitmap(picture!!, null, android.graphics.Rect(at[0], at[1], at[0] + film.width, at[1] + film.height), null)
                    c.drawBitmap(b, 0f, 0f, null)
                }
                disk.execute {
                    File(dir, "%05d.jpg".format(n)).outputStream().buffered().use { whole.compress(Bitmap.CompressFormat.JPEG, 97, it) }
                    pool.put(b)
                }
                if (n % 20 == 0) log("$name $n")
                frame(n + 1)
            }, Os.main)
        }
    }

    private companion object {
        val KEYS = mapOf("U" to 19, "D" to 20, "L" to 21, "R" to 22, "O" to 23, "B" to 4, "P" to 85)
        val WAYS = mapOf(19 to View.FOCUS_UP, 20 to View.FOCUS_DOWN, 21 to View.FOCUS_LEFT, 22 to View.FOCUS_RIGHT)
        fun log(s: String) = Log.i("GenFilm", s).let {}
    }
}
