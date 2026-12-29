package tv.gen.os.home

import tv.gen.os.core.Wide
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import tv.gen.os.core.Motion
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.Spring
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.white
import tv.gen.os.projectivy.ProjectivyWallpaper
import tv.gen.os.projectivy.ProjectivyWallpapers
import tv.gen.os.ui.Clock
import tv.gen.os.ui.Overlay
import tv.projectivy.plugin.wallpaperprovider.api.Event
import tv.projectivy.plugin.wallpaperprovider.api.Wallpaper
import kotlin.random.Random

/** Slow drifting landscapes with a clock. Shared by the idle overlay and the system screen saver. */
class SaverView(ctx: Context) : FrameLayout(ctx), Wide {
    override val lift get() = 1f
    private val picture = Backdrop(ctx)
    // The dog is an original, asset-free drawing. Keep the existing landscape/provider path
    // untouched when the other style is selected.
    private val dogMode = Os.store[Prefs.saverStyle] == "dog"
    private val dog = if (dogMode) DogSaverView(ctx) else null
    private val time = ctx.label("", 120, 650)
    private val date = ctx.label("", 34, 550, white(0.85f))
    private var index = 0
    private var clock = 0f

    /** A slow flight into a point of the picture, or back out of it. */
    private class Flight(val start: Float, val inward: Boolean) {
        val x = Random.nextFloat() * 1.4f - 0.7f
        val y = Random.nextFloat() * 1f - 0.5f
        fun zoom(clock: Float): Float {
            val p = ((clock - start) / SECONDS).coerceIn(0f, 1.2f)
            return 1.04f + 0.34f * (if (inward) p else 1.2f - p)
        }
    }

    private var flight = Flight(0f, true)
    private var last = flight
    private val drift: (Float) -> Unit = { dt ->
        clock += dt
        picture.past[0] = last.zoom(clock)
        picture.past[1] = last.x
        picture.past[2] = last.y
        picture.pan[0] = flight.x
        picture.pan[1] = flight.y
        picture.zoom = flight.zoom(clock)
    }
    private val spot = ctx.label("", 28, 600, white(0.8f))
    private val chosen = Os.store[Prefs.saverScenes].split(',').filter { it in Art.WALLPAPERS }.ifEmpty { Art.WALLPAPERS }
    private val shuffle = Os.store[Prefs.saverShuffle]
    private var queue = ArrayList<String>()

    // A saved Projectivy selection belongs to Gen Dream, not to the Home Screen wallpaper.
    // Parse only here: PackageManager validation happens asynchronously in reloadSelection().
    private var selection = if (dogMode) null else ProjectivyWallpapers.stored(ctx)
    // Keep an unsupported saved wallpaper as a fixed choice so it falls back to Gen scenes,
    // rather than silently replacing the user's choice with a different provider item.
    private var fixed = selection?.wallpaper
    private var provider = selection?.provider
    private var externalItems = emptyList<ProjectivyWallpaper>()
    private var externalIndex = 0
    private var externalFetchedAt = 0L
    private var externalGeneration = 0
    // 0 = not loaded, 1 = binding, 2 = ready, 3 = unavailable; unavailable falls back to Gen scenes.
    private var externalState = 0
    private var showFallbackOnLoad = true
    private var active = false
    private var updateReceiverRegistered = false
    private var packageReceiverRegistered = false
    private val lastUpdates = HashMap<String, Long>()

    private val updateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ProjectivyWallpapers.UPDATE_ACTION) return
            val current = provider ?: return
            val id = intent.getStringExtra(ProjectivyWallpapers.EXTRA_PROVIDER_ID).orEmpty()
            if (!ProjectivyWallpapers.matchesUpdate(current, id)) return
            // A provider can emit this repeatedly while its settings screen is open.
            val now = SystemClock.elapsedRealtime()
            val last = lastUpdates[current.id]
            if (last != null && now - last < 10_000L) return
            lastUpdates[current.id] = now
            reloadSelection()
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val packageName = intent.data?.schemeSpecificPart ?: return
            val current = provider ?: return
            if (packageName != current.component.packageName) return
            if (intent.action == Intent.ACTION_PACKAGE_REMOVED &&
                !intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
            ) {
                ProjectivyWallpapers.clearSelection(context)
            }
            reloadSelection()
        }
    }

    /** Shuffle prefers scenes that match the light outside and shows every one before any repeats. */
    private fun upNext(): String {
        if (!shuffle) return chosen[index % chosen.size]
        if (queue.isEmpty()) {
            val fits = Art.forHour(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
            queue.addAll(chosen.shuffled().sortedBy { it !in fits })
        }
        return queue.removeAt(0)
    }

    private fun clockText() {
        time.text = Clock.now(context)
        date.text = Clock.date(context)
    }

    private fun showExternal(wallpaper: ProjectivyWallpaper) {
        spot.text = wallpaper.label
        picture.fit = when (wallpaper.displayMode) {
            Wallpaper.DEFAULT, Wallpaper.CROP -> BackdropFit.CROP
            Wallpaper.STRETCH -> BackdropFit.STRETCH
            Wallpaper.BLUR -> BackdropFit.BLUR
            Wallpaper.FIT_CENTER -> BackdropFit.FIT_CENTER
            Wallpaper.FIT_CENTER_BLURRED_BG -> BackdropFit.FIT_CENTER_BLURRED_BG
            else -> BackdropFit.CROP
        }
        picture.show("${ProjectivyWallpapers.key(wallpaper)}:$externalGeneration") {
            ProjectivyWallpapers.art(context, wallpaper) {
                val name = chosen[index % chosen.size]
                if (Motion.reduced) Art.wallpaper(context, name) else Art.close(context, name)
            }
        }
        time.translationX = 0f
        date.translationX = 0f
        spot.translationX = 0f
        showFallbackOnLoad = false
        clockText()
    }

    private fun showScene() {
        val name = upNext()
        index++
        spot.text = Art.nameOf(context, name)
        picture.fit = BackdropFit.CROP
        picture.show("s:$name") { if (Motion.reduced) Art.wallpaper(context, name) else Art.close(context, name) }
        // The clock wanders a little to spare OLED panels.
        time.translationX = (index % 5) * 6f
        date.translationX = time.translationX
        spot.translationX = -time.translationX
        showFallbackOnLoad = false
        clockText()
    }

    private fun loadExternal() {
        val p = provider ?: return
        if (externalState == 1 || externalState == 2) return
        externalState = 1
        val generation = ++externalGeneration
        Os.async({
            // Gen Dream has no media/card event source. Ask for the ordinary list rather than
            // inventing a dynamic event a provider did not subscribe to.
            ProjectivyWallpapers.wallpapers(context, p, Event.timeElapsed())
        }) { result ->
            if (generation != externalGeneration) return@async
            externalItems = result.getOrNull().orEmpty().filter { it.renderable }
            externalState = if (externalItems.isEmpty()) 3 else 2
            externalIndex = 0
            externalFetchedAt = SystemClock.elapsedRealtime()
            if (active) {
                removeCallbacks(next)
                next.run()
            }
        }
    }

    private fun resetExternal() {
        externalGeneration++
        externalState = 0
        externalItems = emptyList()
        externalIndex = 0
        externalFetchedAt = 0L
    }

    /** Re-read the saved choice and invalidate every request started for the old choice. */
    private fun reloadSelection() {
        // The fast read keeps the current picture immediately. The validated read below runs
        // off the UI thread and can replace or clear this choice when packages have changed.
        selection = ProjectivyWallpapers.stored(context)
        fixed = selection?.wallpaper
        provider = selection?.provider
        resetExternal()
        showFallbackOnLoad = true
        removeCallbacks(next)
        // The selected provider can change while this view is attached (for example after
        // returning from its settings activity). Keep receiver registration in sync.
        if (provider == null) unregisterUpdates() else registerUpdates()
        if (active) next.run()
        if (provider == null) return

        // PackageManager discovery stays off the UI thread. If this scan changes the choice or
        // its metadata, invalidate the request that may already have started above.
        val request = externalGeneration
        ProjectivyWallpapers.refreshSelected(context) { refreshed ->
            if (!active || request != externalGeneration) return@refreshSelected
            val previous = selection
            selection = refreshed
            fixed = refreshed?.wallpaper
            provider = refreshed?.provider
            if (provider == null) unregisterUpdates() else registerUpdates()
            if (refreshed != previous) {
                resetExternal()
                showFallbackOnLoad = true
                removeCallbacks(next)
                if (active) next.run()
            }
        }
    }

    private fun refreshExternal() {
        resetExternal()
        // Keep the current picture while a cache refresh is in flight.
        showFallbackOnLoad = false
        removeCallbacks(next)
        if (active) next.run()
    }

    private val next = object : Runnable {
        override fun run() {
            val fixedWallpaper = fixed
            if (fixedWallpaper != null) {
                if (fixedWallpaper.renderable) showExternal(fixedWallpaper) else showScene()
            } else if (provider != null && externalState != 2 && externalState != 3) {
                if (showFallbackOnLoad) showScene()
                if (externalState == 0) loadExternal()
                clockText()
                return
            } else if (provider != null && externalState == 2 && externalItems.isNotEmpty()) {
                val currentProvider = provider ?: return
                val cacheDuration = currentProvider.cacheDurationMillis.coerceAtLeast(FAILURE_RETRY_MS)
                if (SystemClock.elapsedRealtime() - externalFetchedAt >= cacheDuration) {
                    refreshExternal()
                    clockText()
                    return
                }
                val wallpaper = externalItems[externalIndex % externalItems.size]
                externalIndex++
                showExternal(wallpaper)
            } else if (provider != null && externalState == 3 &&
                SystemClock.elapsedRealtime() - externalFetchedAt >= FAILURE_RETRY_MS
            ) {
                // Do not hammer a broken provider; retry while keeping the Gen scene visible.
                refreshExternal()
                clockText()
                return
            } else {
                showScene()
            }
            val delay = if (provider != null && fixed == null && externalState == 3) {
                (FAILURE_RETRY_MS - (SystemClock.elapsedRealtime() - externalFetchedAt)).coerceAtLeast(1_000L)
            } else {
                (SECONDS * 1000).toLong()
            }
            postDelayed(this, delay)
        }
    }
    private val minute = object : Runnable {
        override fun run() {
            clockText()
            postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 50)
        }
    }

    @Suppress("DEPRECATION", "UnspecifiedRegisterReceiverFlag")
    private fun registerReceiver(receiver: BroadcastReceiver, filter: IntentFilter, exported: Boolean = true) {
        if (Build.VERSION.SDK_INT >= 33) {
            // Only the provider update contract is addressed by other apps. Package change
            // broadcasts are system-owned and must not be exposed to arbitrary applications.
            context.registerReceiver(
                receiver,
                filter,
                if (exported) Context.RECEIVER_EXPORTED else Context.RECEIVER_NOT_EXPORTED,
            )
        } else {
            context.registerReceiver(receiver, filter)
        }
    }

    private fun registerUpdates() {
        if (provider == null) return
        if (!updateReceiverRegistered) {
            updateReceiverRegistered = runCatching {
                registerReceiver(updateReceiver, IntentFilter(ProjectivyWallpapers.UPDATE_ACTION))
            }.isSuccess
        }
        if (!packageReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addDataScheme("package")
            }
            packageReceiverRegistered = runCatching {
                registerReceiver(packageReceiver, filter, exported = false)
            }.isSuccess
        }
    }

    private fun unregisterReceiver(receiver: BroadcastReceiver) {
        try {
            context.unregisterReceiver(receiver)
        } catch (_: Exception) {
            // The view may already have been detached by the system.
        }
    }

    private fun unregisterUpdates() {
        if (updateReceiverRegistered) {
            unregisterReceiver(updateReceiver)
            updateReceiverRegistered = false
        }
        if (packageReceiverRegistered) {
            unregisterReceiver(packageReceiver)
            packageReceiverRegistered = false
        }
    }

    init {
        setBackgroundColor(0xff000000.toInt())
        if (dogMode) {
            dog?.let { fill(it) }
        } else {
            fill(picture)
            picture.turned = {
                last = flight
                flight = Flight(clock, !last.inward)
                drift(0f)
            }
        }
        if (Os.store[Prefs.saverClock]) {
            place(time, 110, 790)
            place(date, 118, 930)
        }
        if (Os.store[Prefs.saverPlace]) {
            spot.gravity = android.view.Gravity.END
            place(spot, 1110, 936, 700, 40)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        active = true
        // Dog mode is fully local and does not need provider discovery or a wallpaper request.
        if (!dogMode) {
            // Re-read the choice on every attachment; requests from a previous attachment are invalid.
            reloadSelection()
        }
        minute.run()
        if (!dogMode && !Motion.reduced) Motion.loop(drift)
    }

    override fun onDetachedFromWindow() {
        active = false
        if (!dogMode) {
            externalGeneration++
            unregisterUpdates()
            Motion.stop(drift)
        }
        removeCallbacks(next)
        removeCallbacks(minute)
        super.onDetachedFromWindow()
    }

    companion object {
        const val SECONDS = 40f
        private const val FAILURE_RETRY_MS = 60_000L
    }
}

class Saver(ctx: Context) : Overlay(ctx) {
    private val show = Spring(0f, 1.1f, 1f) { alpha = it.coerceIn(0f, 1f) }

    init {
        alpha = 0f
        fill(SaverView(ctx) as View)
        keepScreenOn = false
    }

    override fun enter() = show.to(1f)
    override fun leave(done: () -> Unit) = show.to(0f, done)
}
