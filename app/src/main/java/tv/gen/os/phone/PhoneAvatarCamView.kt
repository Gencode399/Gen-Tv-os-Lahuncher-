package tv.gen.os.phone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.view.Gravity
import android.view.TextureView
import android.widget.FrameLayout
import android.widget.TextView
import android.view.View
import java.util.concurrent.Executors
import tv.gen.os.R
import tv.gen.os.core.Motion
import tv.gen.os.core.Os
import tv.gen.os.core.Spring
import tv.gen.os.core.Ui
import tv.gen.os.core.fill
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene

/**
 * Avatar creation with the phone's own camera: a short preview, one shutter press, and the
 * picture quietly becomes the person's identity. The pixels never leave the phone — they are
 * folded into a seed that the Tapback generator turns into the Memoji-style avatar.
 * PhoneActivity grants the camera permission first and calls [start].
 */
class PhoneAvatarCamView(
    ctx: Context,
    scene: GlassScene,
    private val onCaptured: (String) -> Unit,
    private val onCancel: () -> Unit,
) : FrameLayout(ctx), TextureView.SurfaceTextureListener {
    private var camera: Camera? = null
    private var busy = false
    private var released = false
    private val pool = Executors.newSingleThreadExecutor { r -> Thread(r, "gen-avatar").apply { isDaemon = true } }
    private val shutterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xffffffff.toInt() }
    private val shutterRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = 0x88ffffff.toInt()
    }
    private var shutterHolder: FrameLayout? = null
    private var band: View? = null
    private var sweeping = 0f
    private var sweepLoop: ((Float) -> Unit)? = null

    init {
        setBackgroundColor(0xff0b0c0e.toInt())
        val preview = TextureView(ctx)
        preview.surfaceTextureListener = this
        addView(preview, LayoutParams(-1, -1))
        setWillNotDraw(false)

        val hint = TextView(ctx).apply {
            text = ctx.getString(R.string.phone_avatar_hint)
            setTextColor(-1)
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(20.dp(ctx), 0, 20.dp(ctx), 0)
        }
        val glass = GlassPanel(ctx, scene, 22.dp(ctx) / Ui.scale).apply {
            tint = 0x55111114.toInt()
            blur = 10.dp(ctx).toFloat()
            rim = 0.6f
        }
        glass.fill(hint)
        addView(glass, LayoutParams(-2, -2).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = 34.dp(ctx)
            leftMargin = 18.dp(ctx)
            rightMargin = 18.dp(ctx)
        })

        val cancel = TextView(ctx).apply {
            text = "✕"
            setTextColor(-1)
            textSize = 22f
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = ctx.getString(R.string.button_back)
        }
        cancel.setOnClickListener { onCancel() }
        addView(cancel, LayoutParams(52.dp(ctx), 52.dp(ctx)).apply {
            gravity = Gravity.TOP or Gravity.START
            topMargin = 26.dp(ctx)
            leftMargin = 22.dp(ctx)
        })

        val shutter = FrameLayout(ctx).apply {
            isClickable = true
            isFocusable = true
            contentDescription = ctx.getString(R.string.phone_avatar_capture)
            setOnClickListener { capture() }
        }
        addView(shutter, LayoutParams(84.dp(ctx), 84.dp(ctx)).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = 36.dp(ctx)
        })
        shutterHolder = shutter
        shutter.mobileTouchFeedback()

        // The scan line that walks the frame while the face is read, the way enrolment feels.
        val sweep = View(ctx).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0x33ffffff)
                cornerRadius = 8f
            }
            visibility = View.GONE
        }
        addView(sweep, LayoutParams(-1, 90.dp(ctx)).apply { topMargin = 150.dp(ctx) })
        band = sweep
    }

    /** A band of light walks the frame until [stopSweep] is asked for. */
    private fun startSweep() {
        val b = band ?: return
        b.visibility = View.VISIBLE
        b.alpha = 0f
        Spring(0f, 0.3f, 1f) { b.alpha = it.coerceIn(0f, 1f) }.to(1f)
        val loop: (Float) -> Unit = { dt ->
            sweeping += dt
            val t = (sweeping % 0.9f) / 0.9f
            b.translationY = (t * (height - 90.dp(context) - 150.dp(context) + 120.dp(context)))
            b.alpha = (0.4f + 0.6f * kotlin.math.sin(t * kotlin.math.PI.toFloat()).coerceIn(0f, 1f))
        }
        sweepLoop = loop
        Motion.loop(loop)
    }

    private fun stopSweep() {
        sweepLoop?.let { Motion.stop(it) }
        sweepLoop = null
        band?.let { b ->
            Spring(b.alpha, 0.25f, 1f) { b.alpha = it.coerceIn(0f, 1f) }.to(0f) { b.visibility = View.GONE }
        }
    }

    @SuppressLint("MissingPermission") // PhoneActivity granted the camera permission before this.
    fun start() {
        if (released || camera != null) return
        try {
            // The person's face is the point, so the lens you take selfies with is first.
            var front = -1
            for (i in 0 until Camera.getNumberOfCameras()) {
                val info = Camera.CameraInfo()
                Camera.getCameraInfo(i, info)
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) front = i
            }
            val c = Camera.open(if (front >= 0) front else 0)
            c.setDisplayOrientation(if (front >= 0) 270 else 90)
            val p = c.parameters
            val size = p.supportedPreviewSizes.filter { it.width <= 1280 }.maxByOrNull { it.width * it.height }
                ?: p.previewSize
            p.setPreviewSize(size.width, size.height)
            c.setParameters(p)
            camera = c
            val holder = getChildAt(0) as TextureView
            if (holder.isAvailable) {
                c.setPreviewTexture(holder.surfaceTexture)
                c.startPreview()
            }
        } catch (e: Exception) {
            release()
            onCancel()
        }
    }

    private fun capture() {
        val c = camera ?: return
        if (busy || released) return
        busy = true
        startSweep()
        try {
            c.takePicture(null, null) { data, _ ->
                pool.execute {
                    val seed = if (data != null) seedFrom(data) else ""
                    Os.main.postDelayed({
                        stopSweep()
                        busy = false
                        if (released) return@postDelayed
                        release()
                        if (seed.isEmpty()) onCaptured("") else onCaptured(seed)
                    }, 1200)
                }
            }
        } catch (e: Exception) {
            stopSweep()
            busy = false
            release()
            onCaptured("")
        }
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, w: Int, h: Int) {
        val c = camera ?: return
        try {
            c.setPreviewTexture(surface)
            c.startPreview()
        } catch (_: Exception) {
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, w: Int, h: Int) = Unit

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        try {
            camera?.stopPreview()
        } catch (_: Exception) {
        }
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    fun release() {
        released = true
        stopSweep()
        try {
            camera?.setPreviewCallbackWithBuffer(null)
            camera?.stopPreview()
            camera?.release()
        } catch (_: Exception) {
        }
        camera = null
        pool.shutdownNow()
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        // The shutter: a white disc inside a ring, like every camera the finger has met.
        val s = shutterHolder ?: return
        val cx = (s.left + s.right) / 2f
        val cy = (s.top + s.bottom) / 2f
        val r = s.width / 2f - 8f
        c.drawCircle(cx, cy, r - 8f, shutterPaint)
        c.drawCircle(cx, cy, r, shutterRing)
    }

    companion object {
        /**
         * The picture becomes the identity: 24×24 sampled pixels are folded through FNV-1a into
         * a seed. The same face yields the same avatar; a different one, a different person.
         */
        fun seedFrom(jpeg: ByteArray): String {
            val photo = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return ""
            val face = faceRegion(photo)
            val small = Bitmap.createScaledBitmap(face, 24, 24, true)
            val pixels = IntArray(24 * 24)
            small.getPixels(pixels, 0, 24, 0, 0, 24, 24)
            small.recycle()
            photo.recycle()
            var hash = -0x340d631b7bdddcdbL // FNV offset basis
            for (pixel in pixels) {
                for (shift in intArrayOf(16, 8, 0)) {
                    hash = hash xor ((pixel shr shift).toLong() and 0xffL)
                    hash *= 0x100000001b3L
                }
            }
            return java.lang.Long.toHexString(hash)
        }

        /**
         * The face, if the frame holds one: the platform detector finds it on an RGB_565
         * copy, the crop keeps two eye-widths of margin, and the region that becomes the
         * seed is really a face, not the whole room. Without a face the frame itself answers.
         */
        fun faceRegion(photo: Bitmap): Bitmap {
            val w = photo.width
            val h = photo.height
            val even = if (w % 2 == 1) Bitmap.createBitmap(photo, 0, 0, w - 1, h) else photo
            val rgb = runCatching { even.copy(Bitmap.Config.RGB_565, false) }.getOrNull()
            if (rgb == null) {
                if (even !== photo) even.recycle()
                return Bitmap.createScaledBitmap(photo, 96, 96, true)
            }
            // The detector fills this array with its own Face objects; none are constructed by hand.
            val found = arrayOfNulls<android.media.FaceDetector.Face>(3)
            val count = runCatching { android.media.FaceDetector(rgb.width, rgb.height, 3).findFaces(rgb, found) }.getOrDefault(0)
            rgb.recycle()
            if (even !== photo) even.recycle()
            var best: android.media.FaceDetector.Face? = null
            for (i in 0 until count) {
                val f = found[i] ?: continue
                if (f.confidence() < android.media.FaceDetector.Face.CONFIDENCE_THRESHOLD) continue
                if (best == null || f.confidence() > best!!.confidence()) best = f
            }
            val one = best ?: return Bitmap.createScaledBitmap(photo, 96, 96, true)
            val eyes = one.eyesDistance().coerceAtLeast(20f)
            val mid = android.graphics.PointF()
            one.getMidPoint(mid)
            val pad = (eyes * 2.4f).toInt().coerceAtLeast(40)
            val left = (mid.x - pad).toInt().coerceIn(0, w - 2)
            val top = (mid.y - pad).toInt().coerceIn(0, h - 2)
            val side = (pad * 2).coerceAtMost(minOf(w - left, h - top)).coerceAtLeast(1)
            val square = Bitmap.createBitmap(photo, left, top, side, side)
            val out = Bitmap.createScaledBitmap(square, 96, 96, true)
            square.recycle()
            return out
        }
    }
}
