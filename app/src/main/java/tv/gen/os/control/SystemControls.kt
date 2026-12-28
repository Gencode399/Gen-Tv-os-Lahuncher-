package tv.gen.os.control

import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import tv.gen.os.HomeActivity
import tv.gen.os.R
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.system.GenAccessibilityService

/** What a launcher may do on Android. Everything else opens the matching system screen. */
object SystemControls {
    fun sleep(): Boolean = GenAccessibilityService.sleep()

    fun network(ctx: Context): Pair<Int, String> {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        return when {
            caps == null -> R.drawable.ic_wifi_slash_bold to ctx.getString(R.string.not_connected)
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> R.drawable.ic_network_bold to ctx.getString(R.string.ethernet)
            else -> R.drawable.ic_wifi_high_bold to ctx.getString(R.string.connected)
        }
    }

    fun openWifi(ctx: Context) = open(ctx, Settings.ACTION_WIFI_SETTINGS)
    fun openBluetooth(ctx: Context) = open(ctx, Settings.ACTION_BLUETOOTH_SETTINGS) || open(ctx, Settings.ACTION_SETTINGS)
    fun openDisplay(ctx: Context) = open(ctx, Settings.ACTION_DISPLAY_SETTINGS) || open(ctx, Settings.ACTION_SETTINGS)
    fun openSound(ctx: Context) = open(ctx, Settings.ACTION_SOUND_SETTINGS) || open(ctx, Settings.ACTION_SETTINGS)
    fun openSystem(ctx: Context) = open(ctx, Settings.ACTION_SETTINGS)
    fun openAccessibility(ctx: Context) = open(ctx, Settings.ACTION_ACCESSIBILITY_SETTINGS) || open(ctx, Settings.ACTION_SETTINGS)
    fun openStorage(ctx: Context) = open(ctx, Settings.ACTION_INTERNAL_STORAGE_SETTINGS) || open(ctx, Settings.ACTION_SETTINGS)

    private fun open(ctx: Context, action: String) = Os.apps.start(ctx, Intent(action))

    /**
     * What the Home button really opens. The home role is not enough: many TVs give their own
     * launcher a higher priority, and it then wins even when Gen TV OS holds the role.
     */
    fun isDefaultHome(ctx: Context): Boolean {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return ctx.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == ctx.packageName
    }

    /** The Home button ends up here one way or the other: as the TV's Home app, or because the service sends it on. */
    fun homeArrives(ctx: Context) = isDefaultHome(ctx) || Os.store[Prefs.homeButton] && serviceEnabled(ctx)

    /** Returns false when the TV offers no way to change the home app. */
    fun requestDefaultHome(activity: HomeActivity): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = activity.getSystemService(RoleManager::class.java)
            if (rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                if (runCatching { activity.startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), 1) }.isSuccess) return true
            }
        }
        return open(activity, Settings.ACTION_HOME_SETTINGS)
    }

    // Keyboard. Android only lets the user turn a keyboard on, never the app itself.

    private fun input(ctx: Context) = ctx.getSystemService(android.view.inputmethod.InputMethodManager::class.java)

    fun keyboardOn(ctx: Context) = input(ctx).enabledInputMethodList.any { it.packageName == ctx.packageName }

    /** The keyboard in use and whether it is ours. */
    fun keyboard(ctx: Context): Pair<String, Boolean> {
        val id = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty()
        val info = input(ctx).enabledInputMethodList.firstOrNull { it.id == id }
        return info?.loadLabel(ctx.packageManager)?.toString().orEmpty() to id.startsWith(ctx.packageName + "/")
    }

    fun openKeyboards(ctx: Context) = open(ctx, Settings.ACTION_INPUT_METHOD_SETTINGS) || openSystem(ctx)

    /** Android's own dialog with all keyboards that are turned on. */
    fun pickKeyboard(ctx: Context) = input(ctx).showInputMethodPicker()

    fun serviceEnabled(ctx: Context): Boolean {
        if (GenAccessibilityService.isRunning()) return true
        val on = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return on.split(':').any { ComponentName.unflattenFromString(it) == ComponentName(ctx, GenAccessibilityService::class.java) }
    }

    /** Toggles Do Not Disturb. False means Android still needs the user's permission. */
    fun toggleDnd(ctx: Context): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) return false
        val on = !Os.store[Prefs.doNotDisturb]
        nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_NONE else NotificationManager.INTERRUPTION_FILTER_ALL)
        Os.store[Prefs.doNotDisturb] = on
        return true
    }

    fun requestDnd(ctx: Context) = open(ctx, Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)

    private fun audio(ctx: Context) = ctx.getSystemService(AudioManager::class.java)

    fun volume(ctx: Context): Float = audio(ctx).run { getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / getStreamMaxVolume(AudioManager.STREAM_MUSIC) }

    /** Many TVs pass audio straight to the panel or a receiver and ignore app volume changes. */
    fun volumeFixed(ctx: Context) = audio(ctx).isVolumeFixed

    fun setVolume(ctx: Context, v: Float) = audio(ctx).run {
        val max = getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        setStreamVolume(AudioManager.STREAM_MUSIC, (v * max + 0.5f).toInt().coerceIn(0, max), 0)
    }

    fun stepVolume(ctx: Context, up: Boolean) =
        audio(ctx).adjustStreamVolume(AudioManager.STREAM_MUSIC, if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)

    fun muted(ctx: Context) = audio(ctx).isStreamMute(AudioManager.STREAM_MUSIC)
    fun mute(ctx: Context) = audio(ctx).adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0)
}

/** Puts the TV to sleep after a while. Shared by both Control Centers. */
object SleepTimer {
    private var endsAt = 0L
    private val fire = Runnable {
        endsAt = 0
        SystemControls.sleep()
    }
    val running get() = endsAt > SystemClock.elapsedRealtime()

    fun start(minutes: Int) {
        cancel()
        endsAt = SystemClock.elapsedRealtime() + minutes * 60_000L
        Os.main.postDelayed(fire, minutes * 60_000L)
    }

    fun cancel() {
        endsAt = 0
        Os.main.removeCallbacks(fire)
    }

    fun remaining(): String {
        val s = ((endsAt - SystemClock.elapsedRealtime()) / 1000).coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
    }
}
