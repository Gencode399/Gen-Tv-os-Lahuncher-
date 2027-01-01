package tv.gen.os.phone

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.widget.FrameLayout
import android.widget.TextView
import android.view.Gravity
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import tv.gen.os.R
import tv.gen.os.core.Os
import tv.gen.os.core.fill
import tv.gen.os.core.Ui
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene

/**
 * The phone's own camera reading the QR code the TV shows: the pairing page, the install page,
 * or a deep link. Plain platform camera plus a ZXing decoder — no external scanner app.
 * The lens itself is the one [PhoneCameraCore]; the page grants the permission and calls [start].
 */
class PhoneScanView(
    ctx: Context,
    scene: GlassScene,
    private val onCode: (String) -> Unit,
    private val onUnavailable: () -> Unit,
) : FrameLayout(ctx) {
    private var decoding = false
    private var released = false
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
    }
    private val pool = Executors.newSingleThreadExecutor { r -> Thread(r, "gen-scan").apply { isDaemon = true } }
    private val core = PhoneCameraCore(ctx, front = false, frames = { data, w, h -> decode(data, w, h) })
    private val corner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 7f
        strokeCap = Paint.Cap.ROUND
        color = 0xff75c9f2.toInt()
    }
    private val dim = Paint().apply { color = 0x59000000 }

    init {
        setBackgroundColor(0xff0b0c0e.toInt())
        addView(core.view, LayoutParams(-1, -1))
        setWillNotDraw(false)
        val label = TextView(ctx).apply {
            text = ctx.getString(R.string.phone_scan_note)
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
        glass.fill(label)
        addView(glass, LayoutParams(-2, -2).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = 28.dp(ctx)
            leftMargin = 18.dp(ctx)
            rightMargin = 18.dp(ctx)
        })
        // A lens that does not exist answers at once, instead of showing a viewfinder that will never see.
        if (android.hardware.Camera.getNumberOfCameras() == 0) post { onUnavailable() }
    }

    fun start() {
        if (released) return
        core.start()
        if (android.hardware.Camera.getNumberOfCameras() == 0) onUnavailable()
    }

    private fun decode(data: ByteArray, w: Int, h: Int) {
        if (released || decoding) {
            core.feed(data)
            return
        }
        decoding = true
        try {
            pool.execute { read(data, w, h) }
        } catch (_: RejectedExecutionException) {
            decoding = false
            core.feed(data)
        }
    }

    /** ZXing on one worker thread; the sensor rows are rotated into portrait before decoding. */
    private fun read(data: ByteArray, w: Int, h: Int) {
        var code: String? = null
        try {
            val source = PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false)
            code = try {
                reader.decode(BinaryBitmap(HybridBinarizer(source.rotateCounterClockwise())))
            } catch (_: NotFoundException) {
                reader.reset()
                reader.decode(BinaryBitmap(HybridBinarizer(source)))
            }.text
        } catch (_: NotFoundException) {
            reader.reset()
        } catch (_: Exception) {
            reader.reset()
        }
        Os.main.post {
            decoding = false
            when {
                released -> return@post
                code != null -> {
                    core.stopPreview()
                    onCode(code)
                }
                else -> core.feed(data)
            }
        }
    }

    fun release() {
        released = true
        core.release()
        pool.shutdownNow()
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        // A soft dim with a reading window: the frame tells the finger where the code belongs.
        val w = width.toFloat()
        val h = height.toFloat()
        val side = w * 0.72f
        val left = (w - side) / 2f
        val top = h * 0.22f
        val right = left + side
        val bottom = top + side
        c.drawRect(0f, 0f, w, top, dim)
        c.drawRect(0f, bottom, w, h, dim)
        c.drawRect(0f, top, left, bottom, dim)
        c.drawRect(right, top, w, bottom, dim)
        val arm = 46f
        // Four L-shaped corners, round-capped.
        c.drawLine(left, top + arm, left, top, corner); c.drawLine(left, top, left + arm, top, corner)
        c.drawLine(right - arm, top, right, top, corner); c.drawLine(right, top, right, top + arm, corner)
        c.drawLine(left, bottom - arm, left, bottom, corner); c.drawLine(left, bottom, left + arm, bottom, corner)
        c.drawLine(right - arm, bottom, right, bottom, corner); c.drawLine(right, bottom, right, bottom - arm, corner)
    }
}
