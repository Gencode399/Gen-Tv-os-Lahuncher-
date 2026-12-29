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
import tv.gen.os.BuildConfig
import tv.gen.os.R
import tv.gen.os.core.Os
import java.io.File
import java.io.IOException
import java.net.URI

/** Downloads, verifies and hands an APK to Android after explicit Gen and Android confirmation. */
object StoreInstaller {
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
        if (BuildConfig.FLAVOR != "tv") throw IOException("Gen Store is only available on TV")
        if (!context.packageManager.canRequestPackageInstalls()) {
            throw IOException("Android unknown-app access has not been approved")
        }
        if (app.source != StoreSource.FDROID) throw IOException("only F-Droid packages can be installed")
        // A search/result object is not an installation trust anchor. Re-read the signed entry,
        // verify the current index hash and cross-check signer-index.jar before every install.
        val verified = FdroidCatalog.resolve(context, app, force = true, allowStale = false)
        val apk = verified.apk ?: throw IOException("No verified APK is available")
        requireVerifiedMetadata(verified, apk)
        val initial = checkedApkUrl(verified, apk, apk.url)
        if (isCancelled()) throw IOException("installation cancelled")
        val file = File.createTempFile("gen-store-", ".apk", context.cacheDir)
        var session: PackageInstaller.Session? = null
        var committed = false
        try {
            StoreNet.download(
                initial = initial,
                destination = file,
                maxBytes = GenStore.MAX_APK_BYTES,
                accept = { uri -> expectedApkUri(verified, apk, uri) },
                expectedSize = apk.size,
                expectedSha256 = apk.sha256,
                isCancelled = isCancelled,
                onProgress = onProgress,
            )
            if (isCancelled()) throw IOException("installation cancelled")
            // Package name, version, signer, size and hash are checked again from the actual bytes.
            val archive = StoreSecurity.inspectApk(
                context,
                file,
                expectedPackage = verified.packageName,
                expectedSigner = apk.signer,
                expectedSha256 = apk.sha256,
                expectedSize = apk.size,
                expectedVersionCode = apk.versionCode,
            )
            if (apk.versionName.isNotEmpty() && archive.versionName != apk.versionName) {
                throw IOException("APK version name does not match F-Droid")
            }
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
            val recorded = verified.copy(packageName = archive.packageName)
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

    private fun requireVerifiedMetadata(app: StoreApp, apk: StoreApk) {
        if (apk.knownVulnerability) throw IOException("F-Droid marks this APK as a known vulnerability")
        if (Build.VERSION.SDK_INT !in apk.minSdkVersion..apk.maxSdkVersion) {
            throw IOException("APK SDK range does not match this device")
        }
        if (apk.releaseChannels.isNotEmpty() && apk.releaseChannels.none { it.equals("stable", ignoreCase = true) }) {
            throw IOException("only stable F-Droid release channels can be installed")
        }
        if (apk.abis.isNotEmpty() && Build.SUPPORTED_ABIS.none { supported ->
                apk.abis.any { it.equals(supported, ignoreCase = true) }
            }
        ) {
            throw IOException("APK native code does not match this device")
        }
        if (!app.packageName.matches(GenStore.packageRegex) || apk.versionCode <= 0 ||
            apk.size <= 0 || apk.size > GenStore.MAX_APK_BYTES ||
            !apk.sha256.matches(Regex("[0-9a-fA-F]{64}")) ||
            !apk.signer.matches(Regex("[0-9a-fA-F]{64}"))
        ) {
            throw IOException("APK metadata is not complete signed F-Droid metadata")
        }
        val expectedName = "${app.packageName}_${apk.versionCode}.apk"
        if (apk.fileName != expectedName) throw IOException("APK file name does not match its package and version")
    }

    /** Initial address and every redirect must identify the same official repo object. */
    internal fun checkedApkUrl(app: StoreApp, apk: StoreApk, value: String): String {
        val uri = try {
            URI(value).normalize()
        } catch (e: Exception) {
            throw IOException("invalid APK address", e)
        }
        if (!expectedApkUri(app, apk, uri)) throw IOException("unexpected F-Droid APK address")
        return uri.toString()
    }

    internal fun expectedApkUri(app: StoreApp, apk: StoreApk, uri: URI): Boolean {
        if (!StoreNet.isFdroidHttps(uri) || uri.fragment != null) return false
        val expectedName = "${app.packageName}_${apk.versionCode}.apk"
        if (apk.fileName != expectedName) return false
        if (uri.path != "/repo/$expectedName") return false
        return GenStore.officialFdroidApkVersion(uri, app.packageName) == apk.versionCode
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
                runCatching {
                    context.startActivity(confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure {
                    Toast.makeText(context, R.string.store_install_failed, Toast.LENGTH_LONG).show()
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                val json: String? = intent.getStringExtra(EXTRA_APP)
                val app = if (json == null || json.isEmpty()) null else runCatching {
                    StoreLibrary.fromJson(org.json.JSONObject(json))
                }.getOrNull()
                // Do not turn an arbitrary broadcast extra into a Library entry.
                val installedApp = app?.takeIf {
                    runCatching { context.packageManager.getPackageInfo(it.packageName, 0) }.getOrNull() != null
                }
                if (installedApp != null) {
                    StoreLibrary.record(context, installedApp)
                    Toast.makeText(context, R.string.store_installed, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, R.string.store_install_failed, Toast.LENGTH_LONG).show()
                }
            }
            else -> Toast.makeText(context, R.string.store_install_failed, Toast.LENGTH_LONG).show()
        }
    }
}
