package tv.gen.os.store

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import tv.gen.os.R
import tv.gen.os.core.Os
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL

/** Downloads, verifies and hands an APK to Android. The detail page asks for Gen confirmation;
 * API 31+ also sets USER_ACTION_REQUIRED, and the receiver opens Android's pending-user action. */
object StoreInstaller {
    private const val MAX_REDIRECTS = 5

    /** Returns true when Android's unknown-apps settings had to be opened. */
    fun requestInstallPermission(context: Context): Boolean {
        if (context.packageManager.canRequestPackageInstalls()) return false
        val uri = Uri.parse("package:${context.packageName}")
        val intents = listOf(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, uri),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri),
        )
        for (intent in intents) {
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val opened = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (opened) return true
        }
        return false
    }

    /** The callback is made on the main thread by [Os.async]. */
    fun install(
        context: Context,
        app: StoreApp,
        onProgress: (Long) -> Unit = {},
        isCancelled: () -> Boolean = { false },
        done: (Result<StoreArchive>) -> Unit,
    ) = Os.async({
        if (!context.packageManager.canRequestPackageInstalls()) {
            throw IOException("Android unknown-app access has not been approved")
        }
        val apk = app.apk ?: throw IOException("No verified APK is available")
        val initial = checkedInitialUrl(app, apk.url)
        if (isCancelled()) throw IOException("installation cancelled")
        val file = File.createTempFile("gen-store-", ".apk", context.cacheDir)
        var session: PackageInstaller.Session? = null
        var committed = false
        try {
            onProgress(0)
            download(initial, file, apk.size, onProgress, isCancelled)
            if (isCancelled()) throw IOException("installation cancelled")
            val archive = StoreSecurity.inspectApk(
                context,
                file,
                expectedPackage = if (app.source == StoreSource.FDROID) app.packageName else "",
                expectedSigner = apk.signer,
                expectedSha256 = apk.sha256,
                expectedSize = apk.size,
            )
            if (!context.packageManager.canRequestPackageInstalls()) {
                throw IOException("Android unknown-app access was revoked")
            }
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(archive.packageName)
                setSize(file.length())
                if (Build.VERSION.SDK_INT >= 31) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                }
            }
            val id = installer.createSession(params)
            val active = installer.openSession(id)
            session = active
            file.inputStream().buffered().use { input ->
                active.openWrite("application.apk", 0, file.length()).use { output ->
                    input.copyTo(output, 64 * 1024)
                    active.fsync(output)
                }
            }
            if (isCancelled()) throw IOException("installation cancelled")
            val recorded = app.copy(packageName = archive.packageName)
            val status = Intent(context, StoreInstallReceiver::class.java).apply {
                putExtra(StoreInstallReceiver.EXTRA_APP, StoreLibrary.toJson(recorded).toString())
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val confirmation = PendingIntent.getBroadcast(context, id, status, flags)
            if (isCancelled()) throw IOException("installation cancelled")
            active.commit(confirmation.intentSender)
            committed = true
            archive
        } catch (e: Exception) {
            if (!committed) runCatching { session?.abandon() }
            throw e
        } finally {
            session?.close()
            file.delete()
        }
    }) { result -> done(result) }

    private fun checkedInitialUrl(app: StoreApp, value: String): String {
        val uri = runCatching { URI(value) }.getOrNull() ?: throw IOException("invalid APK address")
        if (uri.scheme != "https" || uri.userInfo != null || (uri.port != -1 && uri.port != 443)) {
            throw IOException("APK must use HTTPS")
        }
        val valid = when (app.source) {
            StoreSource.GITHUB -> uri.host == "github.com" && uri.path.startsWith("/${githubOwnerRepo(app.url)}/releases/download/")
            StoreSource.FDROID -> uri.host == "f-droid.org" && uri.path.startsWith("/repo/") &&
                uri.path.substringAfterLast('/').startsWith("${app.packageName}_")
        }
        if (!valid || !uri.path.lowercase().endsWith(".apk")) throw IOException("unexpected APK address")
        return value
    }

    private fun githubOwnerRepo(url: String): String {
        val uri = URI(url)
        val parts = uri.path.trim('/').split('/')
        if (uri.scheme != "https" || uri.host != "github.com" || uri.userInfo != null ||
            (uri.port != -1 && uri.port != 443) || parts.size != 2) throw IOException("unexpected GitHub project")
        return parts.joinToString("/")
    }

    /** Redirects may use a public HTTPS asset host, never a local or private network address. */
    private fun safeDownloadAddress(uri: URI): Boolean {
        if (uri.scheme != "https" || uri.host.isNullOrEmpty() || uri.userInfo != null ||
            (uri.port != -1 && uri.port != 443)) return false
        return try {
            val address = InetAddress.getByName(uri.host)
            !address.isAnyLocalAddress && !address.isLoopbackAddress &&
                !address.isLinkLocalAddress && !address.isSiteLocalAddress
        } catch (_: Exception) {
            false
        }
    }

    /** Follow only HTTPS redirects; the final bytes are still authenticated before installation. */
    private fun download(
        initial: String,
        destination: File,
        expectedSize: Long,
        onProgress: (Long) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        var current = initial
        var redirects = 0
        var connection: HttpURLConnection? = null
        try {
            while (true) {
                if (isCancelled()) throw IOException("download cancelled")
                val uri = URI(current)
                if (!safeDownloadAddress(uri)) throw IOException("unsafe APK redirect")
                val c = URL(current).openConnection() as? HttpURLConnection ?: throw IOException("unsupported download")
                connection?.disconnect()
                connection = c
                c.instanceFollowRedirects = false
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                c.setRequestProperty("User-Agent", "GenTvOs")
                val code = c.responseCode
                if (code in 300..399) {
                    if (redirects >= MAX_REDIRECTS) throw IOException("too many APK redirects")
                    val location = c.getHeaderField("Location") ?: throw IOException("APK redirect is missing")
                    current = uri.resolve(location).toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) throw IOException("APK download returned HTTP $code")
                val length = c.contentLengthLong
                if ((expectedSize > 0 && length > expectedSize) || length > GenStore.MAX_APK_BYTES) {
                    throw IOException("APK is too large")
                }
                c.inputStream().buffered().use { input ->
                    destination.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        var nextReport = 1024L * 1024
                        while (true) {
                            if (isCancelled()) throw IOException("download cancelled")
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            total += count
                            if (total > GenStore.MAX_APK_BYTES || expectedSize > 0 && total > expectedSize) {
                                throw IOException("APK size does not match the release")
                            }
                            if (total >= nextReport) {
                                onProgress(total)
                                nextReport = total + 1024L * 1024
                            }
                        }
                        onProgress(total)
                    }
                }
                return
            }
        } finally {
            connection?.disconnect()
        }
    }
}

/** Android's own package installer confirmation is launched here when the system requests it. */
class StoreInstallReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_APP = "gen.store.app"
    }

    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmation = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> {
                val json = intent.getStringExtra(EXTRA_APP)
                val app = json?.let { runCatching { StoreLibrary.fromJson(org.json.JSONObject(it)) }.getOrNull() }
                if (app != null) StoreLibrary.record(context, app)
                Toast.makeText(context, R.string.store_installed, Toast.LENGTH_SHORT).show()
            }
            else -> Toast.makeText(context, R.string.store_install_failed, Toast.LENGTH_LONG).show()
        }
    }
}
