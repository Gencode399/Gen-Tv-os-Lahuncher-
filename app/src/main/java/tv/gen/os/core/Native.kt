package tv.gen.os.core

import android.graphics.Bitmap

/** Bridge to libgen.so: C++ renders glass, Rust encodes QR, extracts colour and ranks search. */
object Native {
    init {
        System.loadLibrary("gen")
    }

    @JvmStatic external fun blur(bitmap: Bitmap, radius: Int)

    /** Livelier colours for what is seen through glass. */
    @JvmStatic external fun vivid(bitmap: Bitmap, saturation: Float, brightness: Float)

    @JvmStatic
    external fun refract(
        src: Bitmap, dst: Bitmap, x: Float, y: Float, scale: Float, radius: Float, depth: Float,
        refraction: Float, dispersion: Float,
    )

    /** Lays frost over [dst]; [ice] is the crystal texture. */
    @JvmStatic external fun frost(ice: Bitmap, dst: Bitmap, x: Float, y: Float, scale: Float, unit: Float, radius: Float, amount: Float)

    @JvmStatic external fun mesh(dst: Bitmap, colors: IntArray, seed: Int)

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
