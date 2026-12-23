package tv.gen.os.core

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors

/**
 * Gen OS Core. Everything Gen TV OS consists of is registered here as a [Service] and only knows
 * the others through it:
 *  - it starts services in the order they need each other (worked out by native/rust/src/kernel.rs),
 *    what the first picture needs at once and the rest when the screen is quiet,
 *  - it starts what failed again, and one broken part never takes another one down,
 *  - it carries [Signal]s between parts that must not know each other,
 *  - it takes memory back from all of them when the TV runs short,
 *  - it keeps a short diary that Settings › General › Gen OS Core shows. The diary stays on the TV.
 */
object Core {
    enum class Phase { WAITING, STARTING, RUNNING, FAILED }

    /** Something happened that other parts may care about. */
    enum class Signal { PROFILE, NETWORK }

    /**
     * One part of the system. [early] ones start before the first picture and on the main thread,
     * the others follow one by one in the background. [trim] gives memory back (true: all of it),
     * [state] says in a few words how it is doing.
     */
    class Service(
        val id: String,
        val title: Int,
        val needs: List<String> = emptyList(),
        val early: Boolean = true,
        val trim: (Boolean) -> Unit = {},
        val state: () -> String = { "" },
        val start: () -> Unit,
    ) {
        @Volatile var phase = Phase.WAITING
            internal set

        /** How long it took to start, in milliseconds. */
        @Volatile var took = 0L
            internal set
        internal var tries = 0
    }

    class Note(val at: Long, val text: String)

    private const val TAG = "GenCore"
    private const val TRIES = 4
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "gen-core").apply { priority = Thread.MIN_PRIORITY } }
    private val born = SystemClock.uptimeMillis()
    private val diary = ArrayDeque<Note>()
    private val ears = LinkedHashMap<Any, Pair<Set<Signal>, (Signal) -> Unit>>()

    var services: List<Service> = emptyList()
        private set

    /** From the first line of code until everything the first picture needs was ready. */
    var bootTook = 0L
        private set

    /** Starts the system. Call once, on the main thread. */
    fun boot(all: List<Service>) {
        check(services.isEmpty()) { "Gen OS Core is already running" }
        val order = order(all)
        services = order
        // An early service that fails is a bug the first picture cannot live with, so it is not hidden.
        order.filter { it.early }.forEach { s ->
            s.phase = Phase.STARTING
            val t = SystemClock.uptimeMillis()
            s.start()
            s.took = SystemClock.uptimeMillis() - t
            s.phase = Phase.RUNNING
        }
        bootTook = SystemClock.uptimeMillis() - born
        note("${order.count { it.early }} services in $bootTook ms")
        // The first pictures belong to the user; everything else waits until they are drawn.
        main.postDelayed({ order.filter { !it.early }.forEach(::launch) }, 900)
    }

    private fun order(all: List<Service>): List<Service> {
        val place = all.withIndex().associate { (i, s) -> s.id to i }
        require(place.size == all.size) { "two services share a name" }
        val needs = LongArray(all.size) { i -> all[i].needs.fold(0L) { m, n -> m or (1L shl (place[n] ?: error("${all[i].id} needs unknown $n"))) } }
        return (Native.plan(needs) ?: error("services need each other in a circle")).map { all[it] }
    }

    private fun launch(s: Service) {
        worker.execute {
            if (s.phase == Phase.RUNNING) return@execute
            // A need that is down starts this one again when it comes back.
            if (s.needs.any { n -> services.first { it.id == n }.phase != Phase.RUNNING }) {
                s.tries = 1
                return@execute
            }
            s.phase = Phase.STARTING
            val t = SystemClock.uptimeMillis()
            val r = runCatching { s.start() }
            s.took = SystemClock.uptimeMillis() - t
            r.onSuccess {
                s.phase = Phase.RUNNING
                if (s.tries > 0) note("${s.id} is back")
                services.filter { !it.early && s.id in it.needs && it.phase == Phase.WAITING && it.tries > 0 }.forEach(::launch)
            }
            r.onFailure { e -> fail(s, e) }
        }
    }

    private fun fail(s: Service, e: Throwable) {
        s.phase = Phase.FAILED
        s.tries++
        note("${s.id}: ${e.javaClass.simpleName}")
        Log.w(TAG, "service ${s.id} failed", e)
        // Later each time: 5 s, 20 s, 80 s. After that only a change of the network or a restart helps.
        if (s.tries < TRIES) main.postDelayed({ launch(s) }, 5_000L shl (2 * (s.tries - 1)))
    }

    /** Tries everything again that is not running. */
    fun heal() = services.filter { !it.early && it.phase == Phase.FAILED }.forEach {
        it.tries = 1
        launch(it)
    }

    fun service(id: String) = services.firstOrNull { it.id == id }

    // Signals ------------------------------------------------------------------------------------

    /** [act] runs on the main thread until [deaf] is called with the same [owner]. */
    fun hear(owner: Any, vararg which: Signal, act: (Signal) -> Unit) {
        ears[owner] = which.toSet() to act
    }

    fun deaf(owner: Any) {
        ears.remove(owner)
    }

    /** May be called from any thread. */
    fun tell(s: Signal) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { tell(s) }
            return
        }
        for ((which, act) in ears.values.toList()) if (s in which) {
            runCatching { act(s) }.onFailure {
                note("$s: ${it.javaClass.simpleName}")
                Log.w(TAG, "signal $s", it)
            }
        }
    }

    // Memory and diary ---------------------------------------------------------------------------

    fun trim(all: Boolean) {
        services.forEach { s -> if (s.phase == Phase.RUNNING) runCatching { s.trim(all) } }
    }

    /** Never put names, addresses or tokens in here: the user may photograph this page for a bug report. */
    fun note(text: String) = synchronized(diary) {
        diary.addLast(Note(SystemClock.uptimeMillis() - born, text))
        while (diary.size > 40) diary.removeFirst()
    }

    fun notes(): List<Note> = synchronized(diary) { diary.toList().asReversed() }

    val upFor get() = SystemClock.uptimeMillis() - born
}
