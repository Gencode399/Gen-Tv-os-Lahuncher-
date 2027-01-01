package tv.gen.os.phone

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import tv.gen.os.R
import tv.gen.os.core.Os
import tv.gen.os.core.Ui
import tv.gen.os.core.fill
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene

/**
 * The phone end of Color Balance: the TV opens its calibrator, this screen opens by itself,
 * the front lens is held close to the screen and measures the patches the TV shows, one at
 * a time. Each steady reading goes to the TV over the paired link; the TV advances and the
 * next patch arrives as an event. This is the tvOS 14.5 flow, on Android.
 */
class PhoneColorView(
    ctx: Context,
    scene: GlassScene,
    private val count: Int,
    private val onSample: (index: Int, rgb: IntArray) -> Unit,
    private val onAbort: () -> Unit,
) : FrameLayout(ctx) {
    private val core = PhoneCameraCore(ctx, front = true)
    private var index = 0
    private var closed = false
    private var busy = false
    private val status = TextView(ctx).apply {
        setTextColor(-1)
        textSize = 16f
        gravity = Gravity.CENTER
        setPadding(20.dp(context), 0, 20.dp(context), 0)
        text = ctx.getString(R.string.phone_color_hint)
    }
    private val progress = TextView(ctx).apply {
        setTextColor(0xffc7c7cd.toInt())
        textSize = 13f
        gravity = Gravity.CENTER
    }
    private val chip = View(ctx)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        color = 0xff75c9f2.toInt()
    }

    init {
        setBackgroundColor(0xff0b0c0e.toInt())
        addView(core.view, LayoutParams(-1, -1))
        setWillNotDraw(false)
        // The patch the screen should show, mirrored beside the viewfinder for the glance.
        addView(chip, LayoutParams(64.dp(ctx), 64.dp(ctx)).apply {
            gravity = Gravity.CENTER or Gravity.END
            rightMargin = 26.dp(ctx)
        })
        val glass = GlassPanel(ctx, scene, 22.dp(ctx) / Ui.scale).apply {
            tint = 0x55111114.toInt()
            blur = 10.dp(ctx).toFloat()
            rim = 0.6f
        }
        val card = FrameLayout(ctx)
        card.addView(status, FrameLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = 16.dp(ctx)
            leftMargin = 16.dp(ctx)
            rightMargin = 16.dp(ctx)
        })
        card.addView(progress, FrameLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            bottomMargin = 14.dp(ctx)
            leftMargin = 16.dp(ctx)
            rightMargin = 16.dp(ctx)
        })
        glass.fill(card)
        addView(glass, LayoutParams(-2, -2).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = 30.dp(ctx)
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
        cancel.setOnClickListener { onAbort() }
        addView(cancel, LayoutParams(52.dp(ctx), 52.dp(ctx)).apply {
            gravity = Gravity.TOP or Gravity.START
            topMargin = 26.dp(ctx)
            leftMargin = 22.dp(ctx)
        })
        core.start()
        setPatch(0, IntArray(0))
    }

    /** The TV moved on: the chip shows the colour the screen is showing now. */
    fun setPatch(i: Int, color: IntArray) {
        if (closed) return
        index = i.coerceIn(0, count - 1)
        progress.text = context.getString(R.string.phone_color_patch, index + 1, count)
        val c = if (color.size == 3) 0xff000000.toInt() or
            (color[0].coerceIn(0, 255) shl 16) or (color[1].coerceIn(0, 255) shl 8) or color[2].coerceIn(0, 255)
        else 0xff2a2d33.toInt()
        chip.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = 14.dp(context).toFloat()
            setColor(c)
            setStroke(2.dp(context), 0x55ffffff)
        }
        measure()
    }

    /** One steady reading per patch; an unsteady one simply tries again, a dark screen waits. */
    private fun measure() {
        if (closed || busy) return
        busy = true
        core.sample(750) { rgb, luma ->
            Os.main.post {
                busy = false
                if (closed) return@post
                when {
                    rgb == null && luma in 1..24 -> {
                        status.text = context.getString(R.string.phone_color_dark)
                        measure()
                    }
                    // No frames flowed yet — the lens is still coming up; give it a moment.
                    rgb == null && luma == 0 -> Os.main.postDelayed({ measure() }, 1200)
                    rgb == null -> measure()
                    else -> {
                        status.text = context.getString(R.string.phone_color_hint)
                        onSample(index, rgb)
                    }
                }
            }
        }
    }

    fun start() {
        core.start()
    }

    fun release() {
        closed = true
        core.release()
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        // A ring around the patch chip breathes while the lens measures — the page is alive.
        val w = chip.width.toFloat()
        if (w > 0f) {
            val cx = chip.left + chip.translationX + w / 2f
            val cy = chip.top + chip.translationY + w / 2f
            c.drawCircle(cx, cy, w / 2f + 8.dp(context), ring)
        }
    }
}
