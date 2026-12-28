package tv.gen.os.home

import android.app.ActivityOptions
import android.content.ComponentName
import android.graphics.RectF
import tv.gen.os.core.Motion
import tv.gen.os.settings.activity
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
import tv.gen.os.projectivy.ProjectivyIconPacks
import tv.gen.os.core.mix
import tv.gen.os.ui.drawIn
import tv.gen.os.ui.glyph

class AppEntry(val id: String, val label: String, val component: ComponentName?, val card: Bitmap, val palette: IntArray, val members: List<AppEntry> = emptyList()) {
    val folder get() = id.startsWith("folder:")
    val builtin get() = component == null
    val packageName get() = component?.packageName
}

/** A named group of apps on the Home Screen. */
data class Folder(val id: String, val name: String, val apps: List<String>)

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
            override fun onPackageRemoved(p: String, u: UserHandle) = packageChanged(p)
            override fun onPackageAdded(p: String, u: UserHandle) = packageChanged(p)
            override fun onPackageChanged(p: String, u: UserHandle) = packageChanged(p)
            override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) = packageChanged()
            override fun onPackagesUnavailable(p: Array<out String>, u: UserHandle, r: Boolean) = packageChanged()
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

    private fun packageChanged(packageName: String? = null) {
        ProjectivyIconPacks.clearCache(packageName)
        reload()
    }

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

    /** What the Home Screen shows: apps and folders, in order. */
    fun visible(): List<AppEntry> {
        val hidden = hiddenIds()
        val apps = all().filter { it.id !in hidden }
        val folders = folders().map { f -> entry(f, f.apps.mapNotNull { id -> apps.firstOrNull { it.id == id } }) }.filter { it.members.isNotEmpty() }
        if (folders.isEmpty()) return apps
        val inside = folders.flatMap { f -> f.members.map { it.id } }.toSet()
        val order = Os.store[Prefs.order].split('\n').withIndex().associate { (i, id) -> id to i }
        return (apps.filter { it.id !in inside } + folders).sortedBy { order[it.id] ?: Int.MAX_VALUE }
    }

    // Folders ------------------------------------------------------------------------------------

    fun folders(): List<Folder> = Os.store[Prefs.folders].split('\n').mapNotNull { line ->
        val p = line.split('\t')
        if (p.size == 3) Folder(p[0], p[1], p[2].split(',').filter { it.isNotEmpty() }) else null
    }

    private fun save(list: List<Folder>) {
        Os.store[Prefs.folders] = list.filter { it.apps.isNotEmpty() }.joinToString("\n") { "${it.id}\t${it.name}\t${it.apps.joinToString(",")}" }
        changed()
    }

    fun newFolder(name: String, app: String) {
        val f = Folder("folder:" + System.currentTimeMillis().toString(36), name, listOf(app))
        // The folder takes the place of its first app.
        saveOrder(visible().map { if (it.id == app) f.id else it.id })
        save(folders() + f)
    }

    fun addToFolder(id: String, app: String) = save(folders().map { if (it.id == id) it.copy(apps = it.apps + app) else it })
    fun takeOut(app: String) = save(folders().map { it.copy(apps = it.apps - app) })
    fun rename(id: String, name: String) = save(folders().map { if (it.id == id) it.copy(name = name.replace('\t', ' ').replace('\n', ' ')) else it })
    fun dissolve(id: String) = save(folders().filter { it.id != id })

    private val folderEntries = HashMap<String, AppEntry>()

    /** Drawn once and kept until its name or content changes. */
    private fun entry(f: Folder, members: List<AppEntry>): AppEntry {
        folderEntries[f.id]?.let { if (it.label == f.name && it.members == members) return it }
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(0x66a4abb6)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        members.take(6).forEachIndexed { i, a ->
            val x = 38f + (i % 3) * 114
            val y = 44f + (i / 3) * 80
            p.shader = android.graphics.BitmapShader(a.card, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(android.graphics.Matrix().apply {
                    setScale(96f / a.card.width, 58f / a.card.height)
                    postTranslate(x, y)
                })
            }
            c.drawRoundRect(x, y, x + 96, y + 58, 12f, 12f, p)
        }
        return AppEntry(f.id, f.name, null, b, members.flatMap { it.palette.take(1) }.take(4).toIntArray(), members).also { folderEntries[f.id] = it }
    }

    // Recently used ------------------------------------------------------------------------------

    fun opened(id: String) {
        Os.store[Prefs.recent] = (listOf(id) + Os.store[Prefs.recent].split('\n').filter { it.isNotEmpty() && it != id }).take(10).joinToString("\n")
    }

    fun recent(): List<AppEntry> {
        val apps = all().associateBy { it.id }
        return Os.store[Prefs.recent].split('\n').mapNotNull { apps[it] }
    }

    fun forget(id: String) {
        Os.store[Prefs.recent] = Os.store[Prefs.recent].split('\n').filter { it != id }.joinToString("\n")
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

    /** The app grows out of [at], the place of its icon on the screen. */
    fun launch(from: Context, app: AppEntry, at: RectF? = null): Boolean = try {
        val root = from.activity()?.window?.decorView
        val zoom = if (at == null || root == null || Motion.reduced) null
        else ActivityOptions.makeClipRevealAnimation(root, at.left.toInt(), at.top.toInt(), at.width().toInt(), at.height().toInt()).toBundle()
        from.startActivity(
            Intent(Intent.ACTION_MAIN).setComponent(app.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
            zoom,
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
        // A rescan is the invalidation boundary for both appfilter.xml and pack drawables.
        ProjectivyIconPacks.clearCache()
        val selectedPack = ProjectivyIconPacks.selected(ctx, discover = true)
        val pm = ctx.packageManager
        val seen = HashSet<String>()
        val out = ArrayList<AppEntry>()
        for (category in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            for (r in pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)) {
                val a = r.activityInfo
                if (a.packageName == ctx.packageName || !seen.add(a.packageName)) continue
                val label = r.loadLabel(pm).toString()
                val component = ComponentName(a.packageName, a.name)
                val packed = selectedPack?.let { ProjectivyIconPacks.icon(ctx, component, a.packageName, label) }
                val banner = if (packed != null) null else runCatching { a.loadBanner(pm) ?: a.applicationInfo.loadBanner(pm) }.getOrNull()
                val icon = packed ?: if (banner == null) runCatching { a.loadIcon(pm) }.getOrNull() else null
                val card = card(banner, icon)
                out += AppEntry(a.packageName, label, component, card, Native.paletteOf(card, 4))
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
            make(STORE, R.string.store_title, 0xff5b51a8.toInt(), 0xff17152e.toInt(), R.drawable.ic_store_fill),
            make(SEARCH, R.string.search, 0xff38b6d8.toInt(), 0xff0f6e96.toInt(), R.drawable.ic_magnifying_glass_bold),
            make(SETTINGS, R.string.settings, 0xffa4abb6.toInt(), 0xff5b616c.toInt(), R.drawable.ic_gear_six_fill),
        )
    }

    companion object {
        const val W = 400
        const val H = 240
        const val CINEMA = "gen:cinema"
        const val STORE = "gen:store"
        const val SEARCH = "gen:search"
        const val SETTINGS = "gen:settings"
    }
}
