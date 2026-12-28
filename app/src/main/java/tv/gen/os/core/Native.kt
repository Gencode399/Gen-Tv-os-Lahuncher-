package tv.gen.os.core

import android.graphics.Bitmap
import java.nio.ByteBuffer

/** Bridge to libgen.so: C++ renders glass, Rust moves everything, watches the frames, encodes QR, extracts colour and ranks search. */
object Native {
    init {
        System.loadLibrary("gen")
    }

    /** Loads the library, which would otherwise happen in the middle of the first movement. */
    fun load() = Unit

    @JvmStatic external fun blur(bitmap: Bitmap, radius: Int)

    /** Livelier colours for what is seen through glass. */
    @JvmStatic external fun vivid(bitmap: Bitmap, saturation: Float, brightness: Float)

    @JvmStatic
    external fun refract(
        src: Bitmap, dst: Bitmap, x: Float, y: Float, scale: Float, radius: Float, depth: Float,
        refraction: Float, dispersion: Float,
    )

    @JvmStatic external fun mesh(dst: Bitmap, colors: IntArray, seed: Int)

    /** Moves [n] springs and [m] bodies by [dt] seconds, in place. Layout: native/rust/src/motion.rs. */
    @JvmStatic external fun frame(springs: ByteBuffer, n: Int, bodies: ByteBuffer, m: Int, dt: Float, calm: Boolean)

    /** Notes a frame. True when [out] received a new verdict: share of late frames, median, nine of ten. */
    @JvmStatic external fun pace(seconds: Float, period: Float, out: FloatArray): Boolean

    /** The order in which services start; bits name what each one needs. Null when they need each other. */
    @JvmStatic external fun plan(needs: LongArray): IntArray?

    /** The glass net of `glass/MeshLens.kt`. */
    @JvmStatic
    external fun net(
        w: Float, h: Float, radius: Float, depth: Float, refraction: Float, dispersion: Float, edge: Float,
        at: FloatArray, plain: FloatArray, red: FloatArray, blue: FloatArray, light: IntArray,
    )

    @JvmStatic private external fun qr(text: ByteArray): ByteArray?

    @JvmStatic private external fun palette(pixels: IntArray, count: Int): IntArray

    @JvmStatic private external fun score(query: ByteArray, candidate: ByteArray): Int

    /** Square QR matrix, row by row; null when the text is too long. */
    fun qrMatrix(text: String): ByteArray? = qr(text.toByteArray())

    fun paletteOf(bitmap: Bitmap, count: Int): IntArray {
        val small = Bitmap.createScaledBitmap(bitmap, 64, 36, true)
        val px = IntArray(64 * 36)
        small.getPixels(px, 0, 64, 0, 0, 64, 36)
        return palette(px, count)
    }

    fun matchScore(query: String, candidate: String) = score(query.toByteArray(), candidate.toByteArray())
}
