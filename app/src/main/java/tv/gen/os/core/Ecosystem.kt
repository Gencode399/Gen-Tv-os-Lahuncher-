package tv.gen.os.core

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The Gen ecosystem core: the one place where the TV and the phone meet, whatever the feature.
 *
 * Apple's Continuity is built from three moves and the model here mirrors them on Android:
 *  - proximity announce — Apple advertises over BLE, Gen broadcasts a UDP packet on the LAN;
 *  - a consented pair — Apple shows a prompt, Gen releases a token only after the owner accepts;
 *  - an instant push — Apple's Handoff advertises an activity and the other device continues it,
 *    Gen posts an event that the phone's long poll delivers in the same second.
 *
 * Everything the two devices share lives here as state and events, so a new feature joins the
 * ecosystem by posting one event and reading one state — never by opening a second channel.
 */
object Ecosystem {
    // The event channel -------------------------------------------------------------------------------

    class Event(val seq: Long, val type: String, val body: JSONObject) {
        fun json(): JSONObject = JSONObject(body.toString()).put("seq", seq).put("type", type)
    }

    private val lock = Object()
    private val events = ArrayDeque<Event>()
    private var seq = 0L

    /** One thing happened that the other device should know about, right now. Any thread. */
    fun post(type: String, body: JSONObject = JSONObject()) {
        synchronized(lock) {
            seq++
            events.addLast(Event(seq, type, body))
            while (events.size > 64) events.removeFirst()
            lock.notifyAll()
        }
    }

    /** Everything newer than [since], without waiting. */
    fun since(since: Long): JSONObject = synchronized(lock) {
        JSONObject().put("ok", true).put("seq", seq).put("events", JSONArray().apply {
            events.filter { it.seq > since }.forEach { put(it.json()) }
        })
    }

    /**
     * Blocks until something newer than [since] arrives or [holdMs] pass — the long poll that
     * makes the TV's actions arrive on the phone in the same second, the way Handoff does.
     */
    fun wait(since: Long, holdMs: Long): JSONObject = synchronized(lock) {
        val until = System.currentTimeMillis() + holdMs
        while (events.none { it.seq > since } && System.currentTimeMillis() < until) {
            runCatching { lock.wait((until - System.currentTimeMillis()).coerceAtLeast(1)) }
        }
        since(since)
    }

    // Gen Cast — what the TV is playing for the phone ---------------------------------------------------

    @Volatile private var nowTitle = ""
    @Volatile private var nowUrl = ""

    /** The TV started playing [title] from [url] (Gen Cast, or its own cinema). Any thread. */
    fun nowPlaying(title: String, url: String) {
        synchronized(lock) {
            nowTitle = title.take(200)
            nowUrl = url
        }
    }

    /** What the TV is playing right now; the phone's Gen Cast place reads this on open. */
    fun nowPlayingState(): JSONObject = synchronized(lock) {
        JSONObject().put("ok", true)
            .put("title", nowTitle)
            .put("url", nowUrl)
            .put("playing", nowTitle.isNotEmpty())
    }

    /** Casting stopped: the state clears and the phone hears it in the same second. */
    fun castStop() {
        synchronized(lock) {
            nowTitle = ""
            nowUrl = ""
        }
        post("cast", JSONObject().put("action", "stop"))
    }

    // Color Balance — the tvOS 14.5 feature, ported ---------------------------------------------------

    /**
     * The patches the TV shows and the phone measures, one at a time: white and two grays for the
     * balance, the primaries and secondaries for the channels — the same families Apple shows.
     */
    val patches = arrayOf(
        intArrayOf(255, 255, 255), intArrayOf(178, 178, 178), intArrayOf(88, 88, 88),
        intArrayOf(255, 0, 0), intArrayOf(0, 255, 0), intArrayOf(0, 0, 255),
        intArrayOf(0, 255, 255), intArrayOf(255, 0, 255), intArrayOf(255, 255, 0),
    )

    @Volatile private var calIndex = 0
    @Volatile private var calActive = false
    @Volatile private var calDone = false
    @Volatile private var calBalanced = false
    private val calSamples = ArrayList<IntArray>()

    /** The TV opens its page and tells the paired phone to open its calibrator. */
    fun calibrationStart() {
        synchronized(lock) {
            calIndex = 0
            calActive = true
            calDone = false
            calBalanced = false
            calSamples.clear()
        }
        post("calibration", JSONObject().put("action", "start").put("count", patches.size)
            .put("color", JSONArray(patches[0].toList())))
    }

    /** Where the session stands: the TV page polls this, the phone reads it after a reconnect. */
    fun calibrationState(): JSONObject = synchronized(lock) {
        JSONObject()
            .put("ok", true)
            .put("active", calActive)
            .put("done", calDone)
            .put("balanced", calBalanced)
            .put("index", calIndex)
            .put("count", patches.size)
            .put("color", if (calActive && calIndex < patches.size) JSONArray(patches[calIndex].toList()) else JSONArray())
    }

    /**
     * The phone measured patch [index]; the TV advances and tells the phone the next patch.
     * Returns false when the measurement does not fit the session.
     */
    fun calibrationSample(index: Int, rgb: IntArray): Boolean {
        if (rgb.size != 3) return false
        val finished = synchronized(lock) {
            if (!calActive || index != calIndex) return false
            calSamples.add(intArrayOf(rgb[0].coerceIn(0, 255), rgb[1].coerceIn(0, 255), rgb[2].coerceIn(0, 255)))
            calIndex++
            calIndex >= patches.size
        }
        if (finished) {
            val balanced = synchronized(lock) {
                calActive = false
                calDone = true
                val coefs = solve(calSamples, patches)
                if (coefs != null) {
                    save(coefs)
                    calBalanced = true
                } else {
                    calBalanced = false
                }
                calBalanced
            }
            Core.note(if (balanced) "color balance applied" else "color balance failed")
            post("calibration", JSONObject().put("action", "done").put("balanced", balanced))
            return true
        }
        val next = synchronized(lock) { patches[calIndex].toList() }
        post("calibration", JSONObject().put("action", "patch").put("index", calIndex)
            .put("count", patches.size).put("color", JSONArray(next)))
        return true
    }

    fun calibrationAbort() {
        synchronized(lock) { calActive = false }
        post("calibration", JSONObject().put("action", "abort"))
    }

    /**
     * The correction: twelve numbers — for each output channel a gain on red, green and blue plus
     * an offset. Least squares over the measured patches; a swing that would repaint the screen is
     * treated as a bad measurement, not a calibration.
     */
    fun solve(measured: List<IntArray>, targets: Array<IntArray>): FloatArray? {
        if (measured.size < 4 || measured.size > targets.size) return null
        val out = FloatArray(12)
        for (c in 0..2) {
            val m = Array(4) { DoubleArray(4) }
            val b = DoubleArray(4)
            for (i in measured.indices) {
                val v = doubleArrayOf(measured[i][0] / 255.0, measured[i][1] / 255.0, measured[i][2] / 255.0, 1.0)
                val t = targets[i][c] / 255.0
                for (r in 0..3) {
                    b[r] += v[r] * t
                    for (q in 0..3) m[r][q] += v[r] * v[q]
                }
            }
            val k = gauss(m, b) ?: return null
            if (k.any { it.isNaN() }) return null
            out[c * 4 + 0] = k[0].coerceIn(0.4, 2.5).toFloat()
            out[c * 4 + 1] = k[1].coerceIn(0.4, 2.5).toFloat()
            out[c * 4 + 2] = k[2].coerceIn(0.4, 2.5).toFloat()
            out[c * 4 + 3] = k[3].coerceIn(-0.35, 0.35).toFloat()
        }
        return out
    }

    /** Gaussian elimination with partial pivoting on the 4×4 normal matrix. */
    private fun gauss(m: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val a = Array(4) { m[it].clone() }
        val y = b.clone()
        for (col in 0..3) {
            var piv = col
            for (r in col + 1..3) if (abs(a[r][col]) > abs(a[piv][col])) piv = r
            if (abs(a[piv][col]) < 1e-9) return null
            if (piv != col) {
                val t = a[piv]; a[piv] = a[col]; a[col] = t
                val tb = y[piv]; y[piv] = y[col]; y[col] = tb
            }
            for (r in col + 1..3) {
                val f = a[r][col] / a[col][col]
                for (q in col..3) a[r][q] -= f * a[col][q]
                y[r] -= f * y[col]
            }
        }
        val x = DoubleArray(4)
        for (r in 3 downTo 0) {
            var s = y[r]
            for (q in r + 1..3) s -= a[r][q] * x[q]
            x[r] = s / a[r][r]
        }
        return x
    }

    // The correction, kept on the device --------------------------------------------------------------

    fun load(): FloatArray? = runCatching {
        val raw = Os.store[Prefs.colorCoef]
        if (raw.isEmpty()) return null
        val parts = raw.split(',').map { it.trim().toFloat() }
        if (parts.size != 12) return null
        FloatArray(12) { parts[it] }
    }.getOrNull()

    fun save(coefs: FloatArray?) {
        Os.store[Prefs.colorCoef] = coefs?.joinToString(",") { String.format("%.4f", it) } ?: ""
        Core.note(if (coefs == null) "color balance cleared" else "color balance saved")
    }

    fun clear() = save(null)

    /**
     * Paints [view] through the saved correction. A hardware layer carries the whole interface
     * through the matrix, the way the corrected output covers everything Gen shows. Nothing was
     * saved, nothing happens — the original balance is the default state.
     */
    fun apply(view: View) {
        val coefs = load() ?: run {
            if (view.layerType != View.LAYER_TYPE_NONE) view.setLayerType(View.LAYER_TYPE_NONE, null)
            return
        }
        val cm = ColorMatrix(floatArrayOf(
            coefs[0], coefs[1], coefs[2], 0f, coefs[3] * 255f,
            coefs[4], coefs[5], coefs[6], 0f, coefs[7] * 255f,
            coefs[8], coefs[9], coefs[10], 0f, coefs[11] * 255f,
            0f, 0f, 0f, 1f, 0f,
        ))
        val paint = Paint()
        paint.colorFilter = ColorMatrixColorFilter(cm)
        view.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
    }

    /** The measured patch stability gate: a reading this far from steady is not a measurement. */
    fun steady(dev: Double): Boolean = sqrt(dev) < 15.0
}
