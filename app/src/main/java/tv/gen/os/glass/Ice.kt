package tv.gen.os.glass

import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Shader
import tv.gen.os.core.Os

/**
 * The crystals that glass freezes with. The texture is grown by tools/frost.py with a physical model
 * of snow crystals and stores when each point froze, so frost can spread and melt like the real thing.
 * All surfaces sample it at their place on the screen: ice runs on from one panel to the next.
 */
internal object Ice {
    /** Crystal pixels per screen design unit. */
    const val SCALE = 1.15f

    @Volatile private var image: Bitmap? = null
    private var tile: Any? = null
    private var failed = false

    fun bitmap(): Bitmap? {
        if (image == null) load()
        return image
    }

    /** Reads the crystals once. Called early from another thread, so the first ice does not cost a frame. */
    @Synchronized
    fun load() {
        if (image == null && !failed) {
            image = runCatching {
                Os.app.assets.open("frost.webp").use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inPremultiplied = true }) }
            }.getOrNull()
            failed = image == null
        }
    }

    @TargetApi(33)
    fun shader(): BitmapShader? {
        val b = bitmap() ?: return null
        return tile as? BitmapShader ?: BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also {
            it.filterMode = BitmapShader.FILTER_MODE_LINEAR
            tile = it
        }
    }
}
