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
import java.util.concurrent.Executors
import tv.gen.os.R
import tv.gen.os.core.Os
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
    }

    @SuppressLint("MissingPermission") // PhoneActivity granted the camera permission before this.
    fun start() {
        if (released || camera != null) return
        try {
            val c = Camera.open()
            c.setDisplayOrientation(90)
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
        try {
            c.takePicture(null, null) { data, _ ->
                pool.execute {
                    val seed = if (data != null) seedFrom(data) else ""
                    Os.main.post {
                        busy = false
                        if (released) return@post
                        release()
                        if (seed.isEmpty()) onCaptured("") else onCaptured(seed)
                    }
                }
            }
        } catch (e: Exception) {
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
            val small = Bitmap.createScaledBitmap(photo, 24, 24, true)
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
    }
}
