package tv.gen.os.core

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityManager
import tv.gen.os.R
import tv.gen.os.setup.Access
import kotlin.math.roundToInt

/**
 * Gen Boost, the part of Gen OS Core that looks after memory and speed of the whole TV.
 *
 * What it may do depends on Android. By itself an app can end others in the background up to
 * Android 13 and only itself from 14 on. Through the TV's own debugging, which the user allows once
 * (setup/Access.kt), it may stop them everywhere and have Android compile them for this processor.
 * It says which of the two it had and shows measured numbers only.
 */
object Boost {
    /** What this TV is made of, and how careful its apps have to be. */
    enum class Grade { LIGHT, MIDDLE, STRONG }

    class Device(val memory: Long, val cores: Int, val abi: String, val grade: Grade)

    /** [freed] is measured before and after. [full] is false when Android kept other apps out of reach. */
    class Result(val freed: Long, val free: Long, val closed: Int, val full: Boolean)

    class Step(val done: Int, val of: Int, val name: String)

    private val am get() = Os.app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

    /** Free and total bytes. */
    fun memory(): Pair<Long, Long> = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.let { it.availMem to it.totalMem }

    val device by lazy {
        val total = memory().second
        val cores = Runtime.getRuntime().availableProcessors()
        Device(total, cores, Build.SUPPORTED_ABIS.firstOrNull().orEmpty(), when {
            am.isLowRamDevice || total < 1_700L shl 20 || cores < 4 -> Grade.LIGHT
            total < 3_300L shl 20 -> Grade.MIDDLE
            else -> Grade.STRONG
        })
    }

    /** Can other apps be reached? */
    val reach get() = Access.trusted || Build.VERSION.SDK_INT < 34

    @Volatile var working = false
        private set
    @Volatile var step: Step? = null
        private set
    @Volatile private var stop = false
    @Volatile var last: Result? = null
        private set

    /** Told on the main thread whenever something here changed. */
    var watch: (() -> Unit)? = null
    private fun changed() = Os.main.post { watch?.invoke() }

    fun start() {
        device
        Core.note("this device: ${device.memory shr 20} MB, ${device.cores} cores, ${device.grade}")
    }

    /**
     * The old Gen Boost screen is gone. Once the user has allowed the TV's debugging, weak and
     * middle devices are tuned here, without another menu or a second clock. Strong devices need
     * no invasive pass; their normal Android scheduling is left alone.
     */
    @Volatile private var tuned = false

    fun autoTune() {
        if (tuned || working || !Os.booted || !Os.store[Prefs.boostAuto]) return
        if (device.grade == Grade.STRONG) {
            tuned = true
            return
        }
        if (!Access.trusted) return
        tuned = true
        optimise {}
    }

    // Who has to stay -----------------------------------------------------------------------------

    fun kept() = Os.store[Prefs.boostKeep].split('\n').filter { it.isNotEmpty() }.toSet()

    fun keep(p: String, on: Boolean) {
        Os.store[Prefs.boostKeep] = (if (on) kept() + p else kept() - p).joinToString("\n")
    }

    /** Apps the user can open, without Gen itself. */
    fun apps() = Os.apps.all().mapNotNull { a -> a.packageName?.let { it to a.label } }.filter { it.first != Os.app.packageName }.distinctBy { it.first }

    /** Whatever the TV leans on: keyboards, services for accessibility, VPNs, other Home apps, readers of notifications, and what the user keeps. */
    private fun needed(): Set<String> {
        val c = Os.app
        val pm = c.packageManager
        val out = HashSet<String>(kept())
        out += c.packageName
        runCatching { (c.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager).getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).forEach { s -> out += s.resolveInfo.serviceInfo.packageName } }
        for (key in listOf("enabled_notification_listeners", Settings.Secure.DEFAULT_INPUT_METHOD, "screensaver_components"))
            Settings.Secure.getString(c.contentResolver, key).orEmpty().split(':', ',').forEach { out += it.substringBefore('/') }
        for (service in listOf("android.net.VpnService", "android.view.InputMethod", "android.media.tv.TvInputService", "android.service.wallpaper.WallpaperService"))
            pm.queryIntentServices(Intent(service), 0).forEach { out += it.serviceInfo.packageName }
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).forEach { out += it.activityInfo.packageName }
        return out
    }

    private fun mine(p: String) = runCatching { Os.app.packageManager.getApplicationInfo(p, 0).flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0 }.getOrDefault(false)

    /** Goes into a command line: letters, digits, dots and underscores only. */
    private fun plain(p: String) = Regex("[A-Za-z0-9_.]+").matches(p)

    // Cleaning --------------------------------------------------------------------------------------

    /** Frees memory now. [ultra] also stops apps that hold on to it; they start fresh when opened again. */
    fun clean(ultra: Boolean, done: (Result) -> Unit = {}) {
        if (working) return
        working = true
        changed()
        Core.trim(true)
        Os.async({ sweep(ultra) }) { r ->
            working = false
            r.onFailure { Log.w("GenCore", "boost: $it") }
            val res = r.getOrElse { Result(0, memory().first, 0, false) }
            last = res
            Core.note("boost: ${res.freed shr 20} MB back, ${res.closed} apps")
            changed()
            done(res)
        }
    }

    private fun sweep(ultra: Boolean): Result {
        val before = memory().first
        Runtime.getRuntime().gc()
        val stay = needed()
        val open = apps().map { it.first }.filter { it !in stay && plain(it) }
        var closed = 0
        var full = false
        if (Access.trusted) runCatching {
            Access.run { sh ->
                // Control Center also opens above other apps: what is on the screen stays.
                val front = sh("dumpsys activity activities | grep -E 'ResumedActivity|mFocusedApp'").text
                val seen = front.lines().any { '/' in it }
                val running = sh("ps -A -o NAME").text.lines().map { it.trim().substringBefore(':') }.toSet()
                val shown = open.filter { "$it/" in front }
                val targets = open.filter { it in running && it !in shown }
                val music = sh("dumpsys media_session | grep -B12 -E 'state=PlaybackState .state=(3|PLAYING)'").text
                for (p in targets) if (p !in music) {
                    // Stopping needs certainty about what is in front; the gentle way never ends anything in use.
                    val r = sh(if (ultra && seen && mine(p)) "am force-stop $p" else "am kill $p")
                    if (r.code == 0) closed++
                }
                sh("am kill-all")
                full = true
            }
        }.onFailure { Log.w("GenCore", "boost: $it") }
        if (!full && Build.VERSION.SDK_INT < 34) {
            open.forEach { p -> runCatching { am.killBackgroundProcesses(p) } }
            closed = open.size
            full = true
        }
        // Android hands the pages back a moment later.
        var free = memory().first
        for (i in 0 until 6) {
            Thread.sleep(200)
            free = maxOf(free, memory().first)
        }
        lastSweep = SystemClock.elapsedRealtime()
        return Result((free - before).coerceAtLeast(0), free, closed, full)
    }

    private var lastSweep = -MINUTES * 60_000

    /** Called when the Home Screen comes back and before a film: cleans gently, only when memory is short and not all the time. */
    fun ifShort() {
        if (!Os.booted || !Os.store[Prefs.boostAuto] || working || SystemClock.elapsedRealtime() - lastSweep < MINUTES * 60_000) return
        val (free, all) = memory()
        if (free > all * SHORT) return
        clean(false)
    }

    fun forFilm() {
        // The player needs the room more than posters and wallpapers do.
        tv.gen.os.cinema.Images.trim(false)
        ifShort()
    }

    // Optimising ------------------------------------------------------------------------------------

    /**
     * Has Android compile every app for this processor and tells it how much each may do in the
     * background, by what this TV can carry. Takes minutes; [step] says how far it is.
     */
    fun optimise(done: (Int) -> Unit) {
        if (working || !Access.trusted) return
        working = true
        stop = false
        val names = apps()
        step = Step(0, names.size, "")
        changed()
        Os.async({
            val stay = needed()
            // Compiled code is faster but larger. With little room only the parts really used are compiled.
            val roomy = Os.app.filesDir.usableSpace > (if (device.grade == Grade.LIGHT) 2_000L else 1_200L) shl 20
            val filter = if (roomy) "speed" else "speed-profile"
            // Apps nobody opened from Gen lately wake up less often on a TV with little memory.
            val recent = Os.store[Prefs.recent].split('\n').map { it.substringBefore('/') }.toSet()
            val bucket = when (device.grade) {
                Grade.LIGHT -> "rare"
                Grade.MIDDLE -> "frequent"
                Grade.STRONG -> ""
            }
            var n = 0
            Access.run { sh ->
                names.forEachIndexed { i, (p, label) ->
                    if (stop || !plain(p)) return@forEachIndexed
                    step = Step(i, names.size, label)
                    changed()
                    val r = sh("cmd package compile -m $filter $p")
                    if (r.code == 0 && "ailure" !in r.text) n++ else Log.i("GenCore", "boost: $p ${r.text.take(120)}")
                    if (Build.VERSION.SDK_INT >= 28 && bucket.isNotEmpty() && p !in stay && p !in recent && mine(p)) sh("am set-standby-bucket $p $bucket")
                }
            }
            n
        }) { r ->
            working = false
            step = null
            r.onFailure { Log.w("GenCore", "boost: $it") }
            val n = r.getOrDefault(0)
            if (n > 0) Os.store[Prefs.boostDone] = "$n"
            Core.note("boost: $n apps optimised")
            changed()
            done(n)
        }
    }

    fun halt() {
        stop = true
    }

    /** Everything [optimise] did, taken back. */
    fun undo(done: (Boolean) -> Unit) {
        if (working || !Access.trusted) return
        working = true
        changed()
        val names = apps().map { it.first }.filter { plain(it) }
        Os.async({
            Access.run { sh ->
                names.forEach { p ->
                    sh("cmd package compile --reset $p")
                    if (mine(p)) sh("am set-standby-bucket $p active")
                }
            }
        }) { r ->
            working = false
            if (r.isSuccess) Os.store[Prefs.boostDone] = ""
            changed()
            done(r.isSuccess)
        }
    }

    /** What cleaning achieved, in words. */
    fun told(c: Context, r: Result): String = when {
        !r.full -> c.getString(R.string.boost_told_own, size(r.free))
        r.freed >= 8L shl 20 -> c.getString(R.string.boost_told, size(r.freed), size(r.free))
        else -> c.getString(R.string.boost_told_none, size(r.free))
    }

    fun size(bytes: Long): String = if (bytes >= 1L shl 30) "%.1f GB".format(bytes / (1L shl 30).toFloat()) else "${(bytes / (1L shl 20).toFloat()).roundToInt()} MB"

    private const val MINUTES = 3L

    /** Below this share of free memory Android itself starts ending apps. */
    private const val SHORT = 0.22f
}
