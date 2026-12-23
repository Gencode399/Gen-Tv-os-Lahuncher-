package tv.gen.os.setup

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import tv.gen.os.R
import tv.gen.os.control.SystemControls
import tv.gen.os.core.Os
import tv.gen.os.core.Touch
import tv.gen.os.system.GenAccessibilityService
import tv.gen.os.system.GenDream
import tv.gen.os.system.Secrets

/** What Gen needs from Android, and the way to get all of it at once through the TV's own debugging. */
object Access {
    class Item(val name: Int, val held: (Context) -> Boolean, val commands: (Context) -> List<String>)

    private fun service(c: Context) = ComponentName(c, GenAccessibilityService::class.java).flattenToString()

    private fun services(c: Context): String {
        val now = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return (now.split(':').filter { it.isNotEmpty() && it != "null" && Regex("[\\w.$/]+").matches(it) } + service(c)).distinct().joinToString(":")
    }

    fun secure(c: Context) = c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private val all = listOf(
        Item(R.string.access_settings, ::secure) { listOf("pm grant ${it.packageName} ${Manifest.permission.WRITE_SECURE_SETTINGS}") },
        Item(R.string.default_home, SystemControls::isDefaultHome) {
            val role = if (Build.VERSION.SDK_INT >= 29) listOf("cmd role add-role-holder android.app.role.HOME ${it.packageName}") else emptyList()
            role + "cmd package set-home-activity ${it.packageName}/.HomeActivity"
        },
        Item(R.string.control_center, SystemControls::serviceEnabled) {
            listOf("settings put secure enabled_accessibility_services '${services(it)}'", "settings put secure accessibility_enabled 1")
        },
        Item(R.string.keyboard_name, { SystemControls.keyboard(it).second }) {
            val id = "${it.packageName}/.keyboard.GenKeyboard"
            listOf("ime enable $id", "ime set $id")
        },
        Item(R.string.dnd, { it.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted }) { listOf("cmd notification allow_dnd ${it.packageName}") },
        Item(R.string.screen_saver, { Settings.Secure.getString(it.contentResolver, "screensaver_components").orEmpty().startsWith(it.packageName + "/") }) {
            listOf("settings put secure screensaver_components ${ComponentName(it, GenDream::class.java).flattenToString()}", "settings put secure screensaver_enabled 1")
        },
        Item(R.string.access_updates, { it.packageManager.canRequestPackageInstalls() }) { listOf("appops set ${it.packageName} REQUEST_INSTALL_PACKAGES allow") },
    )

    /** Without a remote there is no Home button to hold, and a phone keeps its own keyboard and saver. */
    val items get() = if (Touch.only) all.filter { it.name !in listOf(R.string.control_center, R.string.keyboard_name, R.string.screen_saver) } else all

    fun complete(c: Context) = items.all { it.held(c) }

    // The way there ------------------------------------------------------------------------------

    enum class Stand { DEVELOPER, DEBUGGING, READY }

    fun stand(c: Context): Stand {
        fun on(key: String) = Settings.Global.getInt(c.contentResolver, key, 0) != 0
        return when {
            on(Settings.Global.ADB_ENABLED) -> Stand.READY
            on(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED) -> Stand.DEBUGGING
            else -> Stand.DEVELOPER
        }
    }

    fun openAbout(c: Context) = Os.apps.start(c, Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) || SystemControls.openSystem(c)
    fun openDeveloper(c: Context) = Os.apps.start(c, Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) || SystemControls.openSystem(c)

    private fun key(): ByteArray {
        Secrets.open(Os.store.raw("access.key"))?.let { return java.util.Base64.getDecoder().decode(it) }
        return Adb.newKey().also { Os.store.raw("access.key", Secrets.seal(java.util.Base64.getEncoder().encodeToString(it)), Unit) }
    }

    enum class Phase { IDLE, CONNECTING, ASKING, WORKING, DONE, NO_PORT, REFUSED }

    /** Kept here and not in a page: the TV's own question covers the page and may rebuild it. */
    var phase = Phase.IDLE
        private set
    var watch: (() -> Unit)? = null

    private fun turn(p: Phase) {
        Os.main.post {
            phase = p
            watch?.invoke()
        }
    }

    @Volatile private var line: java.io.Closeable? = null

    /** Android does not tell when the user says no. If its question is gone and nothing came, that was the answer. */
    fun giveUp() {
        val l = line ?: return
        line = null
        if (phase == Phase.ASKING) Os.async({ l.close() }) {}
    }

    fun reset() {
        if (phase !in listOf(Phase.CONNECTING, Phase.ASKING, Phase.WORKING)) phase = Phase.IDLE
    }

    fun start() {
        if (phase in listOf(Phase.CONNECTING, Phase.ASKING, Phase.WORKING)) return
        phase = Phase.CONNECTING
        watch?.invoke()
        val c = Os.app
        Os.async({
            Adb.connect(key(), "Gen TV OS") {
                line = it
                turn(Phase.ASKING)
            }.use { adb ->
                line = null
                turn(Phase.WORKING)
                for (i in items) {
                    if (!i.held(c)) for (command in i.commands(c)) {
                        val r = adb.shell(command)
                        if (r.code != 0) Log.w("Gen", "access: $command -> ${r.code} ${r.text.take(200)}")
                    }
                    Os.main.post { watch?.invoke() }
                }
            }
        }) { r ->
            // Android needs a moment until a new Home app or service answers.
            Os.main.postDelayed({
                remember(c)
                turn(when (r.exceptionOrNull()) {
                    null -> Phase.DONE
                    is Adb.Closed -> Phase.NO_PORT
                    else -> Phase.REFUSED.also { Log.w("Gen", "access: ${r.exceptionOrNull()}") }
                })
            }, 900)
        }
    }

    /** Open debugging is a door for others on the network, so Gen closes it again. */
    fun closeDebugging(c: Context) = secure(c) && runCatching { Settings.Global.putInt(c.contentResolver, Settings.Global.ADB_ENABLED, 0) }.getOrDefault(false)

    // Afterwards -----------------------------------------------------------------------------------

    private fun installed(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0).lastUpdateTime.toString()

    private fun remember(c: Context) {
        if (SystemControls.serviceEnabled(c)) Os.store.raw("access.service", installed(c), Unit)
    }

    /** Some TVs drop the accessibility service when the app is updated. If it was on before, it comes back by itself. */
    fun heal(c: Context) {
        val before = Os.store.raw("access.service")
        val now = installed(c)
        if (before.isEmpty() || before == now || !secure(c)) return
        if (!SystemControls.serviceEnabled(c)) runCatching {
            Settings.Secure.putString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, services(c))
            Settings.Secure.putInt(c.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        }
        Os.store.raw("access.service", now, Unit)
    }
}
