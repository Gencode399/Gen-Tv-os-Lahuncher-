package tv.gen.os.glass

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.view.View
import tv.gen.os.core.u
import tv.gen.os.core.white

/**
 * The thick glass rim of a page that is pouring open. The page itself is only cut to shape; this view
 * lies on top and bends its edges, so the page looks like the same glass it came out of.
 */
@SuppressLint("ViewConstructor")
class Lip(ctx: Context, private val source: GlassScene) : View(ctx) {
    private val at = Rect()
    private var radius = 0f
    private var power = 0f
    private var lens: Any? = null
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    init {
        visibility = INVISIBLE
    }

    /** [strength] 1 = thick glass, 0 = gone. */
    fun around(r: Rect, corner: Float, strength: Float) {
        at.set(r)
        radius = corner
        power = strength.coerceIn(0f, 1f)
        visibility = if (power > 0.01f && !Glass.solid) VISIBLE else INVISIBLE
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        if (at.width() < 8 || at.height() < 8) return
        if (Build.VERSION.SDK_INT >= 33 && Glass.shaded && c.isHardwareAccelerated) {
            val node = source.node() ?: return
            val l = lens as? ShaderLens ?: ShaderLens().also { lens = it }
            val spec = LensSpec(
                at.width(), at.height(), radius, minOf(at.width(), at.height(), 150.u.toInt()) / 2f, 120.u * power * Glass.strength, 0f,
                // Much bending and no blur: more than a hint of colour would tear pictures and text at the rim apart.
                if (Glass.tier == Tier.ULTRA) 0.12f else 0f, 1f, 0f, 0, Glass.edge * power, 1.4f.u.coerceAtLeast(0.7f),
            )
            c.save()
            c.translate(at.left.toFloat(), at.top.toFloat())
            l.draw(c, node, at.left.toFloat(), at.top.toFloat(), spec, 1)
            c.restore()
            return
        }
        line.strokeWidth = 2.5f.u
        line.color = white(0.5f * power)
        c.drawRoundRect(at.left + 1f, at.top + 1f, at.right - 1f, at.bottom - 1f, radius, radius, line)
    }
}
