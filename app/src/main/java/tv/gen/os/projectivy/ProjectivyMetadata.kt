package tv.gen.os.projectivy

/**
 * Values in a service's manifest meta-data can be literals or Android resource references.
 * PackageParser stores both as integers in the Bundle, so keep the small decoding rules here
 * independent of a device and make them testable without inflating an APK.
 */
internal object ProjectivyMetadata {
    fun string(value: Any?, resolve: (Int) -> String? = { null }): String? = when (value) {
        is String -> value
        is Int -> resolve(value)
        null -> null
        else -> value.toString()
    }

    fun long(value: Any?, resolve: (Int) -> Long? = { null }): Long? = when (value) {
        is Int -> if (looksLikeResourceId(value)) resolve(value) ?: value.toLong() else value.toLong()
        is Long -> value
        is Float -> value.toLong()
        is String -> value.trim().toLongOrNull()
        else -> null
    }

    // Application resource IDs have a nonzero high byte; ordinary manifest integers do not.
    private fun looksLikeResourceId(value: Int): Boolean = (value ushr 24) != 0
}
