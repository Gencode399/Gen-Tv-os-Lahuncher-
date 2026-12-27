package tv.gen.os.projectivy

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.drawable.Drawable
import org.w3c.dom.Element
import org.xmlpull.v1.XmlPullParser
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.HashMap
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/** An installed standard launcher icon pack. Its artwork stays in that package. */
data class ProjectivyIconPack(val packageName: String, val name: String)

internal data class IconMappings(
    val components: Map<String, String>,
    val packages: Map<String, String>,
) {
    companion object {
        val EMPTY = IconMappings(emptyMap(), emptyMap())
    }
}

/** Read installed icon packs without bundling or executing any third-party code. */
object ProjectivyIconPacks {
    private val actions = listOf(
        "org.adw.launcher.THEMES",
        "com.novalauncher.THEME",
        "com.gau.go.launcherex.theme",
    )
    private val mappings = HashMap<String, IconMappings>()
    private val resourceCache = HashMap<String, Resources>()
    private val names = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Fast discovery for the settings list; XML is parsed later on the app-scan worker. */
    fun installed(context: Context): List<ProjectivyIconPack> {
        val pm = context.packageManager
        val found = LinkedHashMap<String, ProjectivyIconPack>()
        fun add(packageName: String?, label: CharSequence?) {
            if (packageName.isNullOrBlank() || packageName == context.packageName) return
            val name = label?.toString().orEmpty().ifEmpty { packageName }
            names[packageName] = name
            found.putIfAbsent(packageName, ProjectivyIconPack(packageName, name))
        }
        val intents = actions.map { Intent(it) } + Intent(Intent.ACTION_MAIN).addCategory("com.anddoes.launcher.THEME")
        intents.forEach { intent ->
            pm.queryBroadcastReceivers(intent, 0).forEach { resolved ->
                val info = resolved.activityInfo ?: resolved.serviceInfo
                if (info != null) add(info.packageName, runCatching { info.loadLabel(pm) }.getOrNull())
            }
            pm.queryIntentServices(intent, 0).forEach { resolved ->
                val info = resolved.serviceInfo
                if (info != null) add(info.packageName, runCatching { info.loadLabel(pm) }.getOrNull())
            }
            pm.queryIntentActivities(intent, 0).forEach { resolved ->
                val info = resolved.activityInfo
                if (info != null) add(info.packageName, runCatching { info.loadLabel(pm) }.getOrNull())
            }
        }
        return found.values.sortedBy { it.name.lowercase() }
    }

    /** Read the saved package without PackageManager; discovered labels are filled by scans. */
    fun stored(context: Context): ProjectivyIconPack? {
        val packageName = Os.store[Prefs.homeIconPack]
        if (packageName.isBlank()) return null
        return ProjectivyIconPack(packageName, names[packageName] ?: packageName)
    }

    /** Validate a saved package, optionally against a fresh discovery scan. */
    fun selected(context: Context, discover: Boolean = false): ProjectivyIconPack? {
        val packageName = Os.store[Prefs.homeIconPack]
        if (packageName.isBlank()) return null
        val selected = try {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            val name = info.loadLabel(context.packageManager).toString().ifEmpty { packageName }
            names[packageName] = name
            ProjectivyIconPack(packageName, name)
        } catch (_: PackageManager.NameNotFoundException) {
            Os.store[Prefs.homeIconPack] = ""
            return null
        } catch (_: Exception) {
            return null
        }
        if (!discover) return selected
        val packs = try {
            installed(context)
        } catch (_: Exception) {
            // A transient PackageManager failure must not discard a valid choice.
            return selected
        }
        val discovered = packs.firstOrNull { it.packageName == packageName }
        if (discovered == null) {
            Os.store[Prefs.homeIconPack] = ""
            return null
        }
        return discovered
    }

    /** Resolve a pack drawable for an app, falling back to its package and then its label. */
    fun icon(context: Context, component: ComponentName?, packageName: String, label: String): Drawable? {
        val pack = Os.store[Prefs.homeIconPack]
        if (pack.isBlank()) return null
        val mappings = mappings(context, pack)
        val componentKey = component?.let { normalizeComponent("${it.packageName}/${it.className}") }
        val name = mappedName(mappings, componentKey, packageName, label) ?: return null
        return drawable(context, pack, name)
    }

    /** Package updates can change both appfilter.xml and the drawable resources. */
    @Synchronized
    fun clearCache(packageName: String? = null) {
        if (packageName == null) {
            mappings.clear()
            resourceCache.clear()
        } else {
            mappings.remove(packageName)
            resourceCache.remove(packageName)
        }
    }

    @Synchronized
    private fun resources(context: Context, packageName: String): Resources {
        resourceCache[packageName]?.let { return it }
        val value = context.packageManager.getResourcesForApplication(packageName)
        resourceCache[packageName] = value
        return value
    }

    @Synchronized
    private fun mappings(context: Context, packageName: String): IconMappings {
        mappings[packageName]?.let { return it }
        val parsed = runCatching {
            val res = resources(context, packageName)
            val id = res.getIdentifier("appfilter", "xml", packageName)
            if (id != 0) {
                val parser = res.getXml(id)
                try {
                    parseResource(parser)
                } finally {
                    parser.close()
                }
            } else {
                context.createPackageContext(packageName, 0).assets.open("appfilter.xml").use { input ->
                    parseAppFilter(input)
                }
            }
        }.getOrDefault(IconMappings.EMPTY)
        mappings[packageName] = parsed
        return parsed
    }

    private fun drawable(context: Context, packageName: String, name: String): Drawable? {
        val resourceName = name.removePrefix("@").substringAfter('/').ifEmpty { name.removePrefix("@") }
        return runCatching {
            val res = resources(context, packageName)
            for (type in listOf("drawable", "mipmap")) {
                val id = res.getIdentifier(resourceName, type, packageName)
                if (id != 0) return@runCatching res.getDrawable(id, null)
            }
            null
        }.getOrNull()
    }

    private class MappingBuilder {
        val components = HashMap<String, String>()
        val packages = HashMap<String, String>()

        fun item(component: String?, drawable: String?) {
            if (component.isNullOrBlank() || drawable.isNullOrBlank()) return
            val raw = component.trim()
            if (!raw.contains('/')) {
                // Some packs use a package-only item instead of a full component. A simple
                // component-only name is also the label fallback used by mappedName().
                if (raw.contains('.')) packages.putIfAbsent(raw, drawable)
                else {
                    val key = raw.lowercase(Locale.ROOT)
                    if (key.matches(Regex("[a-z0-9_]+"))) components.putIfAbsent(key, drawable)
                }
                return
            }
            val key = normalizeComponent(raw)
            val slash = key.indexOf('/')
            if (slash <= 0 || slash == key.lastIndex) return
            components[key] = drawable
            packages.putIfAbsent(key.substring(0, slash), drawable)
        }

        fun result() = IconMappings(components, packages)
    }

    private fun optional(block: () -> Unit) {
        try {
            block()
        } catch (_: Exception) {
            // Android's XML parser exposes different optional security features.
        }
    }

    private fun readXml(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            out.write(buffer, 0, count)
            if (out.size() > 4 * 1024 * 1024) return null
        }
        return out.toString("UTF-8")
    }

    /** Parse the text form used by assets and by small, local unit tests. */
    internal fun parseAppFilter(input: InputStream): IconMappings {
        val builder = MappingBuilder()
        try {
            val xml = readXml(input) ?: return builder.result()
            // Do not let a packed appfilter declare or fetch external entities.
            if (Regex("<!\\s*(DOCTYPE|ENTITY)\\b", RegexOption.IGNORE_CASE).containsMatchIn(xml)) return builder.result()
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = false
            optional { factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            optional { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            optional { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
            optional { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            optional { factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            optional { factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
            optional { factory.isXIncludeAware = false }
            optional { factory.isExpandEntityReferences = false }
            val document = factory.newDocumentBuilder().parse(xml.byteInputStream())
            val items = document.getElementsByTagName("item")
            for (i in 0 until items.length) {
                val item = items.item(i) as? Element ?: continue
                builder.item(item.getAttribute("component"), item.getAttribute("drawable"))
            }
        } catch (_: Exception) {
            // A malformed pack simply leaves the affected app with its original icon.
        }
        return builder.result()
    }

    /** Resource XML is compiled binary XML on Android, so use Android's pull parser for it. */
    private fun parseResource(parser: XmlPullParser): IconMappings {
        val builder = MappingBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "item") {
                builder.item(parser.getAttributeValue(null, "component"), parser.getAttributeValue(null, "drawable"))
            }
            event = parser.next()
        }
        return builder.result()
    }

    /** Accept ComponentInfo{package/activity}, package/activity and relative activity names. */
    internal fun normalizeComponent(value: String): String {
        val raw = value.trim().removePrefix("ComponentInfo{").removeSuffix("}").replace(" ", "")
        val slash = raw.indexOf('/')
        if (slash <= 0 || slash == raw.lastIndex) return raw
        val pkg = raw.substring(0, slash)
        var activity = raw.substring(slash + 1)
        if (activity.startsWith(".")) activity = pkg + activity
        else if (!activity.contains(".")) activity = "$pkg.$activity"
        return "$pkg/$activity"
    }

    internal fun mappedName(mappings: IconMappings, component: String?, packageName: String, label: String): String? {
        component?.let { mappings.components[it] }?.let { return it }
        mappings.packages[packageName]?.let { return it }
        val fallback = label.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").trim('_')
        if (fallback.isEmpty()) return null
        return mappings.components[fallback] ?: mappings.packages[fallback]
    }
}
