package tv.gen.os.phone

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import tv.gen.os.core.Ramp
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import kotlin.math.roundToInt

/** A quiet, coloured stage behind the phone's glass cards. */
class MobileBackdrop(ctx: Context) : View(ctx) {
    private val base = Paint(Paint.ANTI_ALIAS_FLAG)
    private val light = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        base.shader = Ramp(0xff071a20.toInt(), 0xff102b38.toInt(), 0xff071a20.toInt())
            .between(0f, 0f, w * 0.7f, h.toFloat())
        light.shader = RadialGradient(w * 0.12f, h * 0.08f, w * 0.85f,
            0x3338c8dc.toInt(), 0x00000000, Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), base)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), light)
        light.shader = RadialGradient(width * 0.95f, height * 0.88f, width * 0.7f,
            0x402d7fb8.toInt(), 0x00000000, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), light)
    }
}

fun Int.dp(ctx: Context): Int = (this * ctx.resources.displayMetrics.density).roundToInt()

fun Context.mobileText(text: String, size: Float = 18f, bold: Boolean = false, dim: Boolean = false): TextView =
    TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(if (dim) 0xffb8c8d0.toInt() else -1)
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, if (bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        includeFontPadding = false
    }

/** A real GlassPanel, rather than a look-alike rectangle: it refracts the same GlassScene as the TV. */
fun mobileCard(ctx: Context, scene: GlassScene, title: String, body: String = ""): GlassPanel {
    val panel = GlassPanel(ctx, scene, 30).apply {
        tint = 0x48101820.toInt()
        blur = 12f
        depth = 24f
        refraction = 42f
        floats = true
    }
    val box = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(22.dp(ctx), 18.dp(ctx), 22.dp(ctx), 18.dp(ctx))
    }
    box.addView(ctx.mobileText(title, 20f, true))
    if (body.isNotEmpty()) box.addView(ctx.mobileText(body, 15f, dim = true).apply {
        setPadding(0, 8.dp(ctx), 0, 0)
    })
    panel.addView(box, FrameLayout.LayoutParams(-1, -2))
    return panel
}

fun mobileButton(ctx: Context, scene: GlassScene, text: String, onClick: () -> Unit): GlassPanel {
    val panel = GlassPanel(ctx, scene, 32).apply {
        tint = 0x38202a35.toInt()
        blur = 10f
        depth = 18f
        refraction = 34f
        isClickable = true
        isFocusable = true
        contentDescription = text
        setOnClickListener { onClick() }
    }
    panel.addView(ctx.mobileText(text, 17f, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
    panel.layoutParams = LinearLayout.LayoutParams(-1, 62.dp(ctx)).apply { topMargin = 10.dp(ctx) }
    return panel
}

fun mobileInput(ctx: Context, hint: String, value: String = "", secret: Boolean = false): EditText =
    EditText(ctx).apply {
        this.hint = hint
        setText(value)
        setTextColor(-1)
        setHintTextColor(0xff9fb8c4.toInt())
        textSize = 17f
        setPadding(18.dp(ctx), 14.dp(ctx), 18.dp(ctx), 14.dp(ctx))
        background = GradientDrawable().apply {
            cornerRadius = 18.dp(ctx).toFloat()
            setColor(0x26ffffff)
            setStroke(1.dp(ctx), 0x38ffffff)
        }
        inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
        isSingleLine = true
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 10.dp(ctx) }
    }
