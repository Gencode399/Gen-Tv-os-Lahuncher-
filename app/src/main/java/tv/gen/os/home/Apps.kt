package tv.gen.os.home

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.UserHandle
import android.provider.Settings
import tv.gen.os.R
import tv.gen.os.core.Native
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.mix
import tv.gen.os.ui.drawIn
import tv.gen.os.ui.glyph

class AppEntry(val id: String, val label: String, val component: ComponentName?, val card: Bitmap, val palette: IntArray) {
    val builtin get() = component == null
    val packageName get() = component?.packageName
}

/** Installed apps plus the built-in ones, in the order chosen by the active profile. */
class Apps(private val ctx: Context) {
    private var installed: List<AppEntry> = emptyList()
    private var builtins: List<AppEntry> = emptyList()
    private val listeners = LinkedHashMap<Any, () -> Unit>()
    var loaded = false
        private set

    init {
        val la = ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
        la.registerCallback(object : LauncherApps.Callback() {
            override fun onPackageRemoved(p: String, u: UserHandle) = reload()
            override fun onPackageAdded(p: String, u: UserHandle) = reload()
            override fun onPackageChanged(p: String, u: UserHandle) = reload()
            override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) = reload()
            override fun onPackagesUnavailable(p: Array<out String>, u: UserHandle, r: Boolean) = reload()
        }, Os.main)
        reload()
    }

    fun watch(owner: Any, l: () -> Unit) {
        listeners[owner] = l
    }

    fun unwatch(owner: Any) {
        listeners.remove(owner)
    }

    fun changed() = listeners.values.toList().forEach { it() }

    fun reload() {
        Os.async({ scan() to makeBuiltins() }) { r ->
            r.onSuccess { (apps, own) ->
                installed = apps
                builtins = own
                loaded = true
                changed()
            }
        }
    }

    /** Everything this profile may see. Gen Cinema is dropped here, so no other screen can leak it. */
    fun all(): List<AppEntry> {
        val list = builtins.filter { it.id != CINEMA || Os.profiles.current.cinema } + installed
        val order = Os.store[Prefs.order].split('\n').withIndex().associate { (i, id) -> id to i }
        return list.sortedBy { order[it.id] ?: Int.MAX_VALUE }
    }

    fun hiddenIds() = Os.store[Prefs.hidden].split('\n').filter { it.isNotEmpty() }.toSet()

    fun visible(): List<AppEntry> {
        val hidden = hiddenIds()
        return all().filter { it.id !in hidden }
    }

    fun setHidden(id: String, hide: Boolean) {
        Os.store[Prefs.hidden] = (if (hide) hiddenIds() + id else hiddenIds() - id).joinToString("\n")
        changed()
    }

    fun saveOrder(visible: List<String>) {
        // Hidden apps keep a place at the end so unhiding them does not reshuffle the grid.
        val rest = all().map { it.id }.filter { it !in visible }
        Os.store[Prefs.order] = (visible + rest).joinToString("\n")
    }

    fun search(query: String): List<AppEntry> = all()
        .map { it to Native.matchScore(query, it.label) }
        .filter { it.second > 0 }
        .sortedByDescending { it.second }
        .map { it.first }

    fun launch(from: Context, app: AppEntry): Boolean = try {
        from.startActivity(
            Intent(Intent.ACTION_MAIN).setComponent(app.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        )
        true
    } catch (e: RuntimeException) {
        false
    }

    fun openInfo(from: Context, pkg: String) = start(from, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
    fun uninstall(from: Context, pkg: String) = start(from, Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))

    fun start(from: Context, i: Intent): Boolean = try {
        from.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: RuntimeException) {
        false
    }

    private fun scan(): List<AppEntry> {
        val pm = ctx.packageManager
        val seen = HashSet<String>()
        val out = ArrayList<AppEntry>()
        for (category in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            for (r in pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)) {
                val a = r.activityInfo
                if (a.packageName == ctx.packageName || !seen.add(a.packageName)) continue
                val banner = runCatching { a.loadBanner(pm) ?: a.applicationInfo.loadBanner(pm) }.getOrNull()
                val icon = if (banner == null) runCatching { a.loadIcon(pm) }.getOrNull() else null
                val card = card(banner, icon)
                out += AppEntry(a.packageName, r.loadLabel(pm).toString(), ComponentName(a.packageName, a.name), card, Native.paletteOf(card, 4))
            }
        }
        return out.sortedBy { it.label.lowercase() }
    }

    private fun card(banner: Drawable?, icon: Drawable?): Bitmap {
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        if (banner != null) {
            // 16:9 banner into a 5:3 card: fill the height, trim a sliver on both sides.
            val w = H * 16 / 9
            banner.setBounds((W - w) / 2, 0, (W + w) / 2, H)
            c.drawColor(0xff1c1e22.toInt())
            banner.draw(c)
            return b
        }
        val sample = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        icon?.apply {
            setBounds(0, 0, 64, 64)
            draw(Canvas(sample))
        }
        val base = Native.paletteOf(sample, 1).firstOrNull() ?: 0xff3a3f47.toInt()
        val p = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, H.toFloat(), mix(base, -1, 0.12f), mix(base, 0xff000000.toInt(), 0.35f), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p)
        icon?.drawIn(c, W / 2f - 66, H / 2f - 66, 132f)
        return b
    }

    private fun makeBuiltins(): List<AppEntry> {
        val loc = Os.localized(ctx)
        fun make(id: String, label: Int, top: Int, bottom: Int, icon: Int, decorate: (Canvas) -> Unit = {}): AppEntry {
            val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, H.toFloat(), top, bottom, Shader.TileMode.CLAMP) })
            decorate(c)
            ctx.glyph(icon).drawIn(c, W / 2f - 58, H / 2f - 58, 116f)
            return AppEntry(id, loc.getString(label), null, b, intArrayOf(top, bottom))
        }
        return listOf(
            make(CINEMA, R.string.cinema, 0xff2a1512.toInt(), 0xff0d0a0c.toInt(), R.drawable.ic_film_slate_fill) { c ->
                // A projector beam from the top right.
                c.drawPaint(Paint().apply {
                    shader = RadialGradient(W * 0.95f, 0f, W * 0.95f, intArrayOf(0xffff8a3d.toInt(), 0x55d93a2b, 0), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
                })
            },
            make(SEARCH, R.string.search, 0xff38b6d8.toInt(), 0xff0f6e96.toInt(), R.drawable.ic_magnifying_glass_bold),
            make(SETTINGS, R.string.settings, 0xffa4abb6.toInt(), 0xff5b616c.toInt(), R.drawable.ic_gear_six_fill),
        )
    }

    companion object {
        const val W = 400
        const val H = 240
        const val CINEMA = "gen:cinema"
        const val SEARCH = "gen:search"
        const val SETTINGS = "gen:settings"
    }
}
