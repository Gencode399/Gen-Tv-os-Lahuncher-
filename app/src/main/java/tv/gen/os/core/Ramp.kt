package tv.gen.os.core

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader

/**
 * A gradient of four or more colours, painted once into a strip that the graphics chip only stretches.
 *
 * Android's own gradient looks its colours up in an array for every pixel once there are more than
 * three. That costs weak chips time, and SwiftShader, which draws where there is no chip at all, reads
 * outside that array at the edge of a shape and takes the whole system down. Paints that use a ramp
 * need FILTER_BITMAP_FLAG.
 */
class Ramp(vararg colors: Int, stops: FloatArray? = null) {
    private val strip = Bitmap.createBitmap(SIZE, 1, Bitmap.Config.ARGB_8888).also {
        Canvas(it).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, SIZE.toFloat(), 0f, colors, stops, Shader.TileMode.CLAMP) })
    }

    /** The colours from one point to another; beyond them the first and last colour go on. */
    fun between(x0: Float, y0: Float, x1: Float, y1: Float): Shader =
        BitmapShader(strip, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setPolyToPoly(floatArrayOf(0f, 0f, SIZE.toFloat(), 0f), 0, floatArrayOf(x0, y0, x1, y1), 0, 2) })
        }

    private companion object {
        const val SIZE = 256
    }
}
