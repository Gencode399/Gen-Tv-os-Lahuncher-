package tv.gen.os.settings

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONObject
import tv.gen.os.BuildConfig
import tv.gen.os.cinema.Http
import tv.gen.os.core.Os
import java.net.HttpURLConnection
import java.net.URL

/** Over-the-air updates from GitHub Releases. Android only accepts an APK signed with the same key. */
object Updater {
    private const val FEED = "https://api.github.com/repos/Gencode399/Gen-Tv-os-Lahuncher-/releases/latest"

    class Release(val version: String, val notes: String, val url: String)

    fun version(ctx: Context): String = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()

    private fun newer(a: String, b: String): Boolean {
        fun parts(v: String) = v.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val x = parts(a)
        val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    /** Delivers null when the installed version is current or nothing has been released yet. */
    fun check(ctx: Context, done: (Result<Release?>) -> Unit) = Os.async({
        val body = Http.getOrNull404(FEED) ?: return@async null
        val o = JSONObject(body)
        val assets = o.getJSONArray("assets")
        val apks = (0 until assets.length()).map { assets.getJSONObject(it) }.filter { it.getString("name").endsWith(".apk") }
        // One release carries both packages; this device must never be offered the other's APK
        // (the installer would reject it anyway, after the download).
        val mine = if (BuildConfig.FLAVOR == "phone") apks.firstOrNull { "phone" in it.getString("name") }
            else apks.firstOrNull { "phone" !in it.getString("name") }
        val apk = mine ?: apks.firstOrNull()
        val tag = o.getString("tag_name")
        if (apk == null || !newer(tag, version(ctx))) null
        else Release(tag.removePrefix("v"), o.optString("body"), apk.getString("browser_download_url"))
    }, done)

    fun install(ctx: Context, r: Release, done: (Boolean) -> Unit) = Os.async({
        require(r.url.startsWith("https://github.com/")) { "unexpected download host" }
        val installer = ctx.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
        })
        installer.openSession(id).use { session ->
            val c = URL(r.url).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            c.inputStream.use { input ->
                session.openWrite("gen.apk", 0, -1).use { out ->
                    input.copyTo(out, 65536)
                    session.fsync(out)
                }
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val back = PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallReceiver::class.java), flags)
            session.commit(back.intentSender)
        }
    }) { done(it.isSuccess) }
}

/** Shows Android's own confirmation when an update is ready to be installed. */
class InstallReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.getIntExtra(PackageInstaller.EXTRA_STATUS, 0) != PackageInstaller.STATUS_PENDING_USER_ACTION) return
        val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
        ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
