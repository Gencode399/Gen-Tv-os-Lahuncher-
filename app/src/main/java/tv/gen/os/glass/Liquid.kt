package tv.gen.os.glass

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.os.Build
import android.view.View
import tv.gen.os.core.u
import kotlin.math.min

/**
 * One liquid surface made of several panels. Lies behind them and draws their glass in a single
 * pass, so panels that come near each other flow together. Where the GPU path is not available
 * every panel draws its own glass and nothing else changes.
 */
@SuppressLint("ViewConstructor")
class Liquid(ctx: Context, private val source: GlassScene) : View(ctx) {
    private val members = ArrayList<GlassPanel>()
    private val drops = ArrayList<Drop>()
    private var lens: Any? = null
    private val here = IntArray(2)
    private val there = IntArray(2)

    /** How far apart drops still reach for each other, in pixels. */
    var melt = 0f

    fun add(p: GlassPanel) {
        if (members.size >= 12) return
        members += p
        drops += Drop()
        p.pool = this
    }

    fun remove(p: GlassPanel) {
        val i = members.indexOf(p)
        if (i < 0) return
        members.removeAt(i)
        drops.removeAt(i)
        p.pool = null
    }

    fun clear() {
        members.forEach { it.pool = null }
        members.clear()
        drops.clear()
    }

    /** True when this surface draws the glass of its members. */
    val works get() = Build.VERSION.SDK_INT >= 33 && Glass.tier >= Tier.HIGH && source.node() != null

    override fun onDraw(c: Canvas) {
        if (Build.VERSION.SDK_INT < 33 || !works || !c.isHardwareAccelerated) return
        val node = source.node() ?: return
        var any: GlassPanel? = null
        members.forEachIndexed { i, p ->
            val d = drops[i]
            // A panel that is still faded out is a drop that has not grown yet.
            val grown = p.alpha * if (p.visibility == VISIBLE) 1f else 0f
            val w = p.width * p.scaleX * grown
            val h = p.height * p.scaleY * grown
            d.cx = p.x + p.pivotX + (p.width / 2f - p.pivotX) * p.scaleX - x
            d.cy = p.y + p.pivotY + (p.height / 2f - p.pivotY) * p.scaleY - y
            d.hw = w / 2
            d.hh = h / 2
            d.r = min(p.radius * min(p.scaleX, p.scaleY), min(w, h) / 2)
            if (grown > 0f && any == null) any = p
        }
        val like = any ?: return
        getLocationInWindow(here)
        source.getLocationInWindow(there)
        val spec = like.optics(width, height, 0f)
        val l = lens as? ShaderLens ?: ShaderLens(liquid = true).also { lens = it }
        l.draw(c, node, (here[0] - there[0]).toFloat(), (here[1] - there[1]).toFloat(), spec, if (Glass.tier == Tier.ULTRA) 1 else 2, drops, melt + 14.u)
    }
}
