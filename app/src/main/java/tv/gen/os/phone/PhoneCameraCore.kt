package tv.gen.os.phone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.view.TextureView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.roundToInt
import tv.gen.os.core.Ecosystem
import tv.gen.os.core.Os

/**
 * The one camera core every lens screen on the phone stands on — the QR reader, the avatar
 * camera and the color calibrator. Opening, orientation, preview size, frame delivery, metering
 * locks and still capture live here once, so no screen can grow its own half of a camera again.
 *
 * The two starts — [start] and the moment the preview surface appears — may happen in either
 * order; the core waits for whichever is late. A viewfinder can therefore no longer end up
 * black because a page forgot a call or a texture was not ready yet: one of the two always
 * brings the other up.
 */
class PhoneCameraCore(
    ctx: Context,
    private val front: Boolean,
    private val frames: ((data: ByteArray, width: Int, height: Int) -> Unit)? = null,
    private val still: ((jpeg: ByteArray) -> Unit)? = null,
) {
    val view: TextureView = TextureView(ctx)
    private var camera: Camera? = null
    private var sizeW = 0
    private var sizeH = 0
    private var asked = false
    @Volatile private var released = false
    @Volatile private var sampling = false
    private val boxLock = Any()
    private var boxSum = DoubleArray(3)
    private var boxSum2 = DoubleArray(3)
    private var boxLuma = 0.0
    private var boxN = 0
    private val pool: ExecutorService? = if (frames != null || still != null) {
        Executors.newSingleThreadExecutor { r -> Thread(r, "gen-camera").apply { isDaemon = true } }
    } else null

    init {
        view.surfaceTextureListener = listener
    }

    /** Idempotent; safe to call from the page and again from the surface callback. */
    fun start() {
        if (released || asked) return
        asked = true
        open()
        hook()
    }

    @SuppressLint("MissingPermission") // The activity granted the camera permission before this screen exists.
    private fun open() {
        if (released || camera != null) return
        if (Camera.getNumberOfCameras() == 0) return
        try {
            val wanted = if (front) Camera.CameraInfo.CAMERA_FACING_FRONT else Camera.CameraInfo.CAMERA_FACING_BACK
            var id = -1
            for (i in 0 until Camera.getNumberOfCameras()) {
                val info = Camera.CameraInfo()
                Camera.getCameraInfo(i, info)
                if (info.facing == wanted) id = i
            }
            if (id < 0) id = 0
            val info = Camera.CameraInfo()
            Camera.getCameraInfo(id, info)
            val c = Camera.open(id)
            // The sensor lies sideways and the display stands upright; the front lens is mirrored the other way.
            c.setDisplayOrientation(if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) 270 else 90)
            val p = c.parameters
            val size = p.supportedPreviewSizes.filter { it.width <= 1280 }.maxByOrNull { it.width * it.height }
                ?: p.previewSize
            sizeW = size.width
            sizeH = size.height
            p.setPreviewSize(sizeW, sizeH)
            // Focus hunting and a rocking exposure both ruin a measurement; the core asks for calm.
            runCatching { p.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO }
            runCatching { if (p.isVideoStabilizationSupported) p.videoStabilization = true }
            c.setParameters(p)
            camera = c
        } catch (e: Exception) {
            close()
        }
    }

    /** The second start: the preview goes up as soon as the texture is there. */
    private fun hook() {
        val c = camera ?: return
        if (!view.isAvailable) return
        try {
            c.setPreviewTexture(view.surfaceTexture)
            // The frame pipeline always runs: sampling measures on it, and with a frame
            // consumer the screen owns the buffer and hands it back through feed.
            val bytes = sizeW * sizeH * 3 / 2
            c.setPreviewCallbackWithBuffer(null)
            repeat(3) { c.addCallbackBuffer(ByteArray(bytes)) }
            c.setPreviewCallbackWithBuffer { data, cam ->
                if (sampling) measure(data)
                if (frames == null) cam.addCallbackBuffer(data) else frames.invoke(data, sizeW, sizeH)
            }
            c.startPreview()
        } catch (e: Exception) {
            close()
        }
    }

    /**
     * Frames arrive on the camera thread; the screen keeps what it needs and hands the buffer
     * back through [feed]. The core reuses it only after the screen is done with it.
     */
    fun feed(data: ByteArray) {
        runCatching { camera?.addCallbackBuffer(data) }
    }

    /** Exposure and white balance freeze where the session started: the measurement measures the screen, not the meter. */
    fun lockMeters() {
        val c = camera ?: return
        runCatching {
            val p = c.parameters
            if (p.isAutoExposureLockSupported) p.autoExposureLock = true
            if (p.isAutoWhiteBalanceLockSupported) p.autoWhiteBalanceLock = true
            c.setParameters(p)
        }
    }

    /** One still frame; [still] runs on the camera thread, the screen does the rest off it. */
    fun capture() {
        val c = camera ?: return
        if (still == null) return
        runCatching { c.takePicture(null, null) { data, _ -> still.invoke(data ?: ByteArray(0)) } }
    }

    /**
     * Samples the middle of the frame for [ms] and answers with the mean colour, or null when
     * the reading never steadied. [done] runs on the main thread with the mean luma for hints.
     */
    fun sample(ms: Long, done: (IntArray?, Int) -> Unit) {
        if (camera == null || sampling) {
            done(null, 0)
            return
        }
        synchronized(boxLock) {
            boxN = 0
            java.util.Arrays.fill(boxSum, 0.0)
            java.util.Arrays.fill(boxSum2, 0.0)
            boxLuma = 0.0
        }
        sampling = true
        Os.main.postDelayed({
            sampling = false
            var n = 0
            val mean = DoubleArray(3)
            var luma = 0
            synchronized(boxLock) {
                n = boxN
                if (n > 0) for (c in 0..2) mean[c] = boxSum[c] / n
                luma = (boxLuma / maxOf(n, 1)).roundToInt()
            }
            if (n < 8) {
                done(null, luma)
                return@postDelayed
            }
            var dev = 0.0
            synchronized(boxLock) {
                for (c in 0..2) {
                    val v = boxSum2[c] / n - mean[c] * mean[c]
                    dev += maxOf(0.0, v)
                }
            }
            val rgb = IntArray(3) { mean[it].roundToInt().coerceIn(0, 255) }
            done(if (Ecosystem.steady(dev / 3.0)) rgb else null, luma)
        }, ms)
    }

    /** NV21 back to RGB for a small box in the middle of the sensor frame; the camera thread calls this. */
    private fun measure(data: ByteArray) {
        val w = sizeW
        val h = sizeH
        if (data.size < w * h * 3 / 2 || w == 0 || h == 0) return
        val side = (min(w, h) / 5).coerceAtLeast(16)
        val x0 = (w - side) / 2
        val y0 = (h - side) / 2
        val s = DoubleArray(3)
        val s2 = DoubleArray(3)
        var sl = 0.0
        var n = 0
        var y = y0
        while (y < y0 + side) {
            var x = x0
            while (x < x0 + side) {
                val l = data[y * w + x].toInt() and 0xff
                val uv = w * h + (y / 2) * w + (x / 2) * 2
                if (uv + 1 < data.size) {
                    val v = (data[uv].toInt() and 0xff) - 128
                    val u = (data[uv + 1].toInt() and 0xff) - 128
                    val yy = l - 16
                    val r = (1.164 * yy + 1.596 * v).coerceIn(0.0, 255.0)
                    val g = (1.164 * yy - 0.392 * u - 0.813 * v).coerceIn(0.0, 255.0)
                    val b = (1.164 * yy + 2.017 * u).coerceIn(0.0, 255.0)
                    s[0] += r; s2[0] += r * r
                    s[1] += g; s2[1] += g * g
                    s[2] += b; s2[2] += b * b
                    sl += l.toDouble()
                    n++
                }
                x += 2
            }
            y += 2
        }
        if (n == 0) return
        synchronized(boxLock) {
            for (c in 0..2) {
                boxSum[c] += s[c]
                boxSum2[c] += s2[c]
            }
            boxLuma += sl
            boxN += n
        }
    }

    fun stopPreview() {
        runCatching { camera?.stopPreview() }
    }

    fun release() {
        released = true
        asked = false
        sampling = false
        close()
        pool?.shutdownNow()
    }

    private fun close() {
        runCatching {
            camera?.setPreviewCallbackWithBuffer(null)
            camera?.stopPreview()
            camera?.release()
        }
        camera = null
    }

    private val listener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
            start()
            hook()
        }

        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit

        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
            stopPreview()
            return true
        }

        override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
    }
}
