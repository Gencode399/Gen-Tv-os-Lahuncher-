package tv.gen.os.projectivy

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.IBinder
import org.json.JSONObject
import tv.gen.os.cinema.Http
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.home.Art
import tv.projectivy.plugin.wallpaperprovider.api.Event
import tv.projectivy.plugin.wallpaperprovider.api.IWallpaperProviderService
import tv.projectivy.plugin.wallpaperprovider.api.Wallpaper
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

private const val DEFAULT_CACHE_MILLIS = 3_600_000L

/** A Projectivy wallpaper provider installed on this TV. */
data class ProjectivyProvider(
    val component: ComponentName,
    val name: String,
    val settingsActivity: String?,
    val apiVersion: Int,
    val uuid: String?,
    val cacheDurationMillis: Long = DEFAULT_CACHE_MILLIS,
    val updateMode: Int = Event.TIME_ELAPSED,
) {
    val id: String get() = component.flattenToString()
}

/** One wallpaper returned by a provider, retaining its provider for resource URI loading. */
data class ProjectivyWallpaper(
    val provider: ProjectivyProvider,
    val uri: String,
    val type: Int,
    val displayMode: Int,
    val title: String?,
    val source: String?,
    val author: String?,
    val actionUri: String?,
) {
    val label: String get() = title?.takeIf { it.isNotBlank() } ?: uri.substringAfterLast('/')
    /** Lottie and video need renderers that Gen does not currently ship. */
    val renderable: Boolean get() = type == Wallpaper.IMAGE || type == Wallpaper.DRAWABLE ||
        type == Wallpaper.ANIMATED_DRAWABLE || type == Wallpaper.COLOR
}

data class ProjectivySelection(val provider: ProjectivyProvider?, val wallpaper: ProjectivyWallpaper?)

/**
 * Host side of Projectivy's wallpaper-provider contract. Nothing is executed from a plugin:
 * Gen only binds to its exported service and reads the returned wallpaper descriptions.
 */
object ProjectivyWallpapers {
    private const val ACTION = "tv.projectivy.plugin.WALLPAPER_PROVIDER"
    const val UPDATE_ACTION = "tv.projectivy.plugin.action.WALLPAPER_PROVIDER_UPDATED"
    const val EXTRA_PROVIDER_ID = "tv.projectivy.plugin.extra.PROVIDER_ID"
    const val EXTRA_UPDATE_REASON = "tv.projectivy.plugin.extra.UPDATE_REASON"
    const val UPDATE_PREFS_CHANGED = 1
    const val UPDATE_DATA_CHANGED = 2
    private const val TOTAL_TIMEOUT_MS = 12_000L
    private const val BIND_TIMEOUT_MS = 5_000L
    private const val MAX_IMAGE_BYTES = 16 * 1024 * 1024

    // A misbehaving binder call must not occupy Gen's UI or its small worker pool forever.
    private val remote = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "gen-projectivy").apply { isDaemon = true }
    }

    /** Blocking PackageManager discovery; call from a worker when the list is shown. */
    @Suppress("DEPRECATION")
    fun installed(context: Context): List<ProjectivyProvider> {
        val pm = context.packageManager
        return pm.queryIntentServices(Intent(ACTION), PackageManager.GET_META_DATA).mapNotNull { resolved ->
            runCatching {
                val info = resolved.serviceInfo ?: return@runCatching null
                if (!info.exported) return@runCatching null
                val metadata = info.metaData ?: return@runCatching null
                val resources = runCatching {
                    info.applicationInfo?.let { pm.getResourcesForApplication(it) }
                        ?: pm.getResourcesForApplication(info.packageName)
                }.getOrNull()
                fun string(key: String): String? = ProjectivyMetadata.string(metadata.get(key)) { id ->
                    runCatching { resources?.getString(id) }.getOrNull()
                }
                fun number(key: String): Long? = ProjectivyMetadata.long(metadata.get(key)) { id ->
                    runCatching { resources?.getInteger(id)?.toLong() }.getOrNull()
                }
                if (number("apiVersion") != 1L) return@runCatching null
                val component = ComponentName(info.packageName, info.name)
                val name = string("name")?.takeIf { it.isNotBlank() }
                    ?: info.loadLabel(pm).toString()
                ProjectivyProvider(
                    component = component,
                    name = name,
                    settingsActivity = string("settingsActivity"),
                    apiVersion = 1,
                    uuid = string("uuid"),
                    cacheDurationMillis = number("itemsCacheDurationMillis") ?: DEFAULT_CACHE_MILLIS,
                    updateMode = number("updateMode")?.toInt() ?: Event.TIME_ELAPSED,
                )
            }.getOrNull()
        }.distinctBy { it.id }.sortedBy { it.name.lowercase() }
    }

    /** Bind once, ask for a list, and always release the provider. This blocks; use Os.async. */
    fun wallpapers(
        context: Context,
        provider: ProjectivyProvider,
        event: Event = Event.timeElapsed(),
    ): List<ProjectivyWallpaper> {
        val returned = withService(context, provider) { service -> service.getWallpapers(event).orEmpty() }
            ?: throw IllegalStateException("Projectivy provider did not respond")
        return returned.mapNotNull { wallpaper ->
            try {
                val uri = wallpaper.uri.orEmpty()
                if (uri.isBlank()) return@mapNotNull null
                ProjectivyWallpaper(
                    provider = provider,
                    uri = uri,
                    type = wallpaper.type,
                    displayMode = wallpaper.displayMode,
                    title = wallpaper.title,
                    source = wallpaper.source,
                    author = wallpaper.author,
                    actionUri = wallpaper.actionUri,
                )
            } catch (_: Exception) {
                // Ignore a malformed entry without discarding the provider's other wallpapers.
                null
            }
        }
    }

    fun preferences(context: Context, provider: ProjectivyProvider): String? =
        withService(context, provider) { it.getPreferences() }

    fun setPreferences(context: Context, provider: ProjectivyProvider, value: String): Boolean =
        withService(context, provider) {
            it.setPreferences(value)
            true
        } == true

    private fun <T> withService(context: Context, provider: ProjectivyProvider, block: (IWallpaperProviderService) -> T): T? {
        var connection: ServiceConnection? = null
        var bound = false
        var future: Future<T>? = null
        try {
            val connected = CountDownLatch(1)
            val binder = AtomicReference<IBinder?>()
            val waiting = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, service: IBinder) {
                    binder.set(service)
                    connected.countDown()
                }
                override fun onServiceDisconnected(name: ComponentName) = connected.countDown()
                override fun onNullBinding(name: ComponentName) = connected.countDown()
                override fun onBindingDied(name: ComponentName) = connected.countDown()
            }
            connection = waiting
            bound = runCatching {
                context.bindService(Intent(ACTION).setComponent(provider.component), waiting, Context.BIND_AUTO_CREATE)
            }.getOrDefault(false)
            if (!bound) return null
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TOTAL_TIMEOUT_MS)
            if (!connected.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return null
            val call = remote.submit(Callable<T> {
                val service = IWallpaperProviderService.Stub.asInterface(binder.get())
                    ?: throw IllegalStateException("Projectivy provider returned no binder")
                block(service)
            })
            future = call
            val remaining = (deadline - System.nanoTime()).coerceAtLeast(1L)
            return call.get(remaining, TimeUnit.NANOSECONDS)
        } catch (_: Exception) {
            // A broken or permission-guarded third-party provider must not break Gen Dream.
            return null
        } finally {
            future?.cancel(true)
            if (bound) connection?.let { active ->
                try {
                    context.unbindService(active)
                } catch (_: Exception) {
                    // The provider may already have died during the timed-out call.
                }
            }
        }
    }

    private fun settingsComponent(provider: ProjectivyProvider): ComponentName? {
        val pkg = provider.component.packageName
        val raw = provider.settingsActivity?.takeIf { it.isNotBlank() } ?: return null
        val flattened = if (raw.contains("/")) ComponentName.unflattenFromString(raw) else null
        if (raw.contains("/") && flattened == null) return null
        if (flattened != null && flattened.packageName != pkg) return null
        val rawClass = flattened?.className ?: raw
        if (rawClass.isBlank()) return null
        val className = when {
            rawClass.startsWith(".") -> pkg + rawClass
            rawClass.contains(".") -> rawClass
            else -> "$pkg.$rawClass"
        }
        return ComponentName(pkg, className)
    }

    fun openSettings(context: Context, provider: ProjectivyProvider): Boolean {
        return runCatching {
            val component = settingsComponent(provider) ?: return@runCatching false
            context.startActivity(Intent().setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    fun useProvider(context: Context, provider: ProjectivyProvider) = writeSelection(provider, null)

    fun useWallpaper(context: Context, wallpaper: ProjectivyWallpaper) = writeSelection(wallpaper.provider, wallpaper)

    fun clearSelection(context: Context) {
        Os.store[Prefs.saverProjectivy] = ""
    }

    private fun writeSelection(provider: ProjectivyProvider, wallpaper: ProjectivyWallpaper?) {
        val root = providerJson(provider)
        if (wallpaper != null) root.put("wallpaper", wallpaperJson(wallpaper))
        Os.store[Prefs.saverProjectivy] = root.toString()
    }

    /**
     * Read the saved choice without touching PackageManager. Settings rows and view construction
     * can use this on the UI thread; validation is a separate, asynchronous operation.
     */
    fun stored(context: Context): ProjectivySelection? {
        val raw = Os.store[Prefs.saverProjectivy]
        if (raw.isBlank()) return null
        val result = decode(raw)
        // Keep the old cleanup for a parsed-empty selection. A malformed value is left alone,
        // just as it was when the original selected() parser caught the JSON exception.
        if (result == null && runCatching { JSONObject(raw) }.isSuccess) {
            Os.store[Prefs.saverProjectivy] = ""
        }
        return result
    }

    private fun decode(raw: String): ProjectivySelection? = runCatching {
        val root = JSONObject(raw)
        val provider = providerFromJson(root)
        val description = root.optJSONObject("wallpaper") ?: if (root.has("uri")) root else null
        val wallpaper = description?.let { json -> provider?.let { p -> wallpaperFromJson(json, p) } }
        if (provider == null && wallpaper == null) null else ProjectivySelection(provider, wallpaper)
    }.getOrNull()

    /**
     * Read both the provider and an optional single wallpaper chosen in settings. When a fresh
     * discovery list is supplied, also validate the choice and refresh its manifest metadata.
     * The no-list form is intended for workers because it queries PackageManager.
     */
    fun selected(context: Context, installed: List<ProjectivyProvider>? = null): ProjectivySelection? = runCatching {
        val saved = stored(context) ?: return@runCatching null
        var provider = saved.provider
        if (installed != null && provider != null) {
            val savedProvider = provider
            provider = installed.firstOrNull { it.id == savedProvider.id }
            if (provider == null) {
                Os.store[Prefs.saverProjectivy] = ""
                return@runCatching null
            }
        }
        if (provider != null && installed == null) {
            try {
                context.packageManager.getApplicationInfo(provider.component.packageName, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                Os.store[Prefs.saverProjectivy] = ""
                return@runCatching null
            }
        }
        val wallpaper = saved.wallpaper?.let { item -> provider?.let { item.copy(provider = it) } }
        if (provider != null && provider != saved.provider) writeSelection(provider, wallpaper)
        val result = if (provider == null && wallpaper == null) null else ProjectivySelection(provider, wallpaper)
        if (result == null) Os.store[Prefs.saverProjectivy] = ""
        result
    }.getOrNull()

    /** Validate and refresh a saved choice without doing PackageManager work on the caller's thread. */
    fun refreshSelected(context: Context, done: (ProjectivySelection?) -> Unit) {
        Os.async({ installed(context) }) { result ->
            result.onSuccess { providers ->
                // selected(..., providers) does not query PackageManager, and this callback is
                // on the main thread, so preference invalidation also notifies UI listeners there.
                done(selected(context, providers))
            }
        }
    }

    fun key(wallpaper: ProjectivyWallpaper): String =
        "projectivy:${wallpaper.provider.id}:${wallpaper.type}:${wallpaper.displayMode}:${wallpaper.uri}"

    /** The official extra is a UUID; also accept the component forms used by older providers. */
    fun matchesUpdate(provider: ProjectivyProvider, id: String): Boolean {
        if (id.length !in 1..200) return false
        return id == provider.uuid || id == provider.id || id == provider.component.packageName ||
            id == provider.component.flattenToShortString()
    }

    /** Decode a provider image off the main thread and wrap it in Gen's artwork cache format. */
    fun art(
        context: Context,
        wallpaper: ProjectivyWallpaper,
        fallback: () -> Art = { Art.wallpaper(context, Art.current()) },
    ): Art = runCatching {
        val bitmap = bitmap(context, wallpaper)
        if (bitmap == null) fallback() else Art.of(key(wallpaper), bitmap, false)
    }.getOrElse { fallback() }

    private fun providerJson(provider: ProjectivyProvider) = JSONObject()
        .put("provider", provider.id)
        .put("providerName", provider.name)
        .put("settingsActivity", provider.settingsActivity)
        .put("apiVersion", provider.apiVersion)
        .put("uuid", provider.uuid)
        .put("cacheDurationMillis", provider.cacheDurationMillis)
        .put("updateMode", provider.updateMode)

    private fun wallpaperJson(wallpaper: ProjectivyWallpaper) = JSONObject()
        .put("uri", wallpaper.uri)
        .put("type", wallpaper.type)
        .put("displayMode", wallpaper.displayMode)
        .put("title", wallpaper.title)
        .put("source", wallpaper.source)
        .put("author", wallpaper.author)
        .put("actionUri", wallpaper.actionUri)

    private fun providerFromJson(o: JSONObject): ProjectivyProvider? {
        val component = ComponentName.unflattenFromString(o.optString("provider")) ?: return null
        return ProjectivyProvider(
            component = component,
            name = o.optString("providerName").ifEmpty { component.packageName },
            settingsActivity = o.optString("settingsActivity").takeIf { it.isNotEmpty() },
            apiVersion = o.optInt("apiVersion", 1),
            uuid = o.optString("uuid").takeIf { it.isNotEmpty() },
            cacheDurationMillis = o.optLong("cacheDurationMillis", DEFAULT_CACHE_MILLIS),
            updateMode = o.optInt("updateMode", Event.TIME_ELAPSED),
        )
    }

    private fun wallpaperFromJson(o: JSONObject, provider: ProjectivyProvider): ProjectivyWallpaper? {
        val uri = o.optString("uri")
        if (uri.isBlank()) return null
        return ProjectivyWallpaper(
            provider = provider,
            uri = uri,
            type = o.optInt("type", Wallpaper.IMAGE),
            displayMode = o.optInt("displayMode", Wallpaper.CROP),
            title = o.optString("title").takeIf { it.isNotEmpty() },
            source = o.optString("source").takeIf { it.isNotEmpty() },
            author = o.optString("author").takeIf { it.isNotEmpty() },
            actionUri = o.optString("actionUri").takeIf { it.isNotEmpty() },
        )
    }

    private fun bitmap(context: Context, wallpaper: ProjectivyWallpaper): Bitmap? {
        if (wallpaper.type == Wallpaper.COLOR) return color(wallpaper.uri)
        val uri = runCatching { Uri.parse(wallpaper.uri) }.getOrNull() ?: return null
        return when (uri.scheme) {
            "http", "https" -> runCatching { decode(Http.bytes(uri.toString())) }.getOrNull()
            "content" -> stream(context, uri)
            "file" -> uri.path?.let { path -> runCatching { File(path).inputStream().use { decode(it) } }.getOrNull() }
            "android.resource" -> resource(context, uri)
            else -> null
        }
    }

    private fun stream(context: Context, uri: Uri): Bitmap? {
        return try {
            val input = context.contentResolver.openInputStream(uri) ?: return null
            input.use { decode(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun resource(context: Context, uri: Uri): Bitmap? {
        return try {
            val authority = uri.authority ?: return null
            val parts = uri.pathSegments
            val resources = context.createPackageContext(authority, 0).resources
            if (parts.size in 1..2) {
                val numericId = parts.last().toIntOrNull()
                if (numericId != null) return drawable(resources.getDrawable(numericId, null))
            }
            if (parts.size != 2) return stream(context, uri)
            val id = resources.getIdentifier(parts[1], parts[0], authority)
            if (id == 0) return null
            drawable(resources.getDrawable(id, null))
        } catch (_: Exception) {
            null
        }
    }

    private fun color(value: String): Bitmap? = try {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.parseColor(value))
        bitmap
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun drawable(value: Drawable): Bitmap {
        val width = value.intrinsicWidth.takeIf { it > 0 } ?: 512
        val height = value.intrinsicHeight.takeIf { it > 0 } ?: 512
        val scale = minOf(1f, 1920f / width, 1080f / height)
        val bitmap = Bitmap.createBitmap(
            (width * scale).toInt().coerceAtLeast(1),
            (height * scale).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        value.setBounds(0, 0, bitmap.width, bitmap.height)
        value.draw(Canvas(bitmap))
        return bitmap
    }

    private fun decode(input: InputStream): Bitmap? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            out.write(buffer, 0, count)
            if (out.size() > MAX_IMAGE_BYTES) return null
        }
        return decode(out.toByteArray())
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (bounds.outWidth / (inSampleSize * 2) > 1920 || bounds.outHeight / (inSampleSize * 2) > 1080) {
                inSampleSize *= 2
            }
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}
