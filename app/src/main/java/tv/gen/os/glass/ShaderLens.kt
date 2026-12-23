package tv.gen.os.glass

import android.annotation.TargetApi
import android.graphics.Canvas
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import tv.gen.os.core.Ui

/** Optical properties of one glass surface, in real pixels. */
data class LensSpec(
    val w: Int, val h: Int, val radius: Float, val depth: Float, val refraction: Float,
    val blur: Float, val dispersion: Float, val saturation: Float, val brightness: Float,
    val tint: Int = 0, val edge: Float = 1f, val pixel: Float = 1f, val frost: Float = 0f, val warm: Warm? = null,
)

/** A warm spot in panel pixels: ice melts around it. */
data class Warm(val x: Float, val y: Float, val r: Float)

/** One piece of a liquid surface. */
class Drop(var cx: Float = 0f, var cy: Float = 0f, var hw: Float = 0f, var hh: Float = 0f, var r: Float = 0f)

/** GPU lens. Blurs the scene behind a panel, then bends and lights it in a shader. */
@TargetApi(33)
internal class ShaderLens(private val liquid: Boolean = false) {
    private val node = RenderNode("gen-lens")
    private var clear: RuntimeShader? = null
    private var icy: RuntimeShader? = null
    private var atX = 0f
    private var atY = 0f
    private var spec: LensSpec? = null
    private var density = 0
    private val boxes = FloatArray(4 * MAX)
    private val radii = FloatArray(MAX)

    /** Frost needs several more texture reads per pixel, so clear glass keeps a program without them. */
    private fun program(frozen: Boolean): RuntimeShader {
        val tail = if (liquid) DROPS else PANEL
        return if (frozen) icy ?: RuntimeShader(UNIFORMS + FROST + GLASS + tail).also { icy = it }
        else clear ?: RuntimeShader(UNIFORMS + CLEAR + GLASS + tail).also { clear = it }
    }

    /** [down] renders the lens at reduced resolution, which weak GPUs need and blur hides. */
    fun draw(canvas: Canvas, scene: RenderNode, x: Float, y: Float, s: LensSpec, down: Int, drops: List<Drop> = emptyList(), melt: Float = 0f) {
        val w = (s.w + down - 1) / down
        val h = (s.h + down - 1) / down
        if (w < 1 || h < 1) return
        val ice = if (s.frost > 0.004f) Ice.shader() else null
        val moved = ice != null && (x != atX || y != atY)
        if (liquid || s != spec || down != density || moved) {
            spec = s
            atX = x
            atY = y
            density = down
            val k = 1f / down
            val shader = program(ice != null)
            if (ice != null) {
                shader.setInputBuffer("ice", ice)
                shader.setFloatUniform("frost", s.frost)
                shader.setFloatUniform("iceAt", x * k, y * k)
                // At reduced resolution the finest crystals would only flicker.
                shader.setFloatUniform("iceScale", Ice.SCALE / Ui.scale * down * if (down > 1) 0.8f else 1f)
                shader.setFloatUniform("unit", Ui.scale * k)
                shader.setFloatUniform("warm", (s.warm?.x ?: 0f) * k, (s.warm?.y ?: 0f) * k, (s.warm?.r ?: 0f) * k)
            }
            if (liquid) {
                for (i in 0 until MAX) {
                    val d = drops.getOrNull(i)
                    boxes[4 * i] = (d?.cx ?: 0f) * k
                    boxes[4 * i + 1] = (d?.cy ?: 0f) * k
                    boxes[4 * i + 2] = (d?.hw ?: 0f) * k
                    boxes[4 * i + 3] = (d?.hh ?: 0f) * k
                    radii[i] = (d?.r ?: 0f) * k
                }
                shader.setFloatUniform("box", boxes)
                shader.setFloatUniform("corner", radii)
                shader.setFloatUniform("melt", (melt * k).coerceAtLeast(0.01f))
            } else {
                shader.setFloatUniform("size", s.w * k, s.h * k)
                shader.setFloatUniform("radius", s.radius * k)
            }
            shader.setFloatUniform("depth", s.depth * k)
            shader.setFloatUniform("refraction", s.refraction * k)
            shader.setFloatUniform("dispersion", s.dispersion)
            shader.setFloatUniform("saturation", s.saturation)
            shader.setFloatUniform("brightness", s.brightness)
            shader.setFloatUniform("edge", s.edge)
            shader.setFloatUniform("pixel", (s.pixel * k).coerceAtLeast(0.6f))
            shader.setFloatUniform("tint", (s.tint shr 16 and 255) / 255f, (s.tint shr 8 and 255) / 255f, (s.tint and 255) / 255f, (s.tint ushr 24) / 255f)
            val lens = RenderEffect.createRuntimeShaderEffect(shader, "content")
            val radius = s.blur * k
            node.setRenderEffect(
                if (radius < 0.5f) lens
                else RenderEffect.createChainEffect(lens, RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
            )
        }
        node.setPosition(0, 0, w, h)
        val c = node.beginRecording(w, h)
        try {
            c.scale(1f / down, 1f / down)
            c.translate(-x, -y)
            c.drawRenderNode(scene)
        } finally {
            node.endRecording()
        }
        val save = canvas.save()
        canvas.scale(down.toFloat(), down.toFloat())
        canvas.drawRenderNode(node)
        canvas.restoreToCount(save)
    }

    companion object {
        /** The most drops one liquid surface can hold. */
        const val MAX = 12

        private const val UNIFORMS = """
            uniform shader content;
            uniform float depth;
            uniform float refraction;
            uniform float dispersion;
            uniform float saturation;
            uniform float brightness;
            uniform float edge;
            uniform float pixel;
            uniform float4 tint;
        """

        /** Clear glass: the hooks of [FROST] without any work in them. */
        private const val CLEAR = """
            const float REFRACT = 0.0;
            float4 freeze(float2 xy, float d) { return float4(0.0); }
            half3 scatter(half3 c, float2 at, float grown) { return c; }
            half3 whiten(half3 c, float4 rime) { return c; }
        """

        /**
         * Frost. `ice` holds real crystal shapes: red = when a point froze, green = how thick it
         * became, blue = slow clouds. Cold comes in from the rim, so `want`, the share of ice a
         * place should have, falls off with the distance to it; ice stands where it froze earlier
         * than that. Its slope bends the light, its roughness scatters it and its white covers it.
         * Returns the slope, how frozen the point is and how white. Mirrors gen::frost in C++.
         */
        private const val FROST = """
            uniform shader ice;
            uniform float frost;
            uniform float2 iceAt;
            uniform float iceScale;
            uniform float unit;
            uniform float3 warm;
            const float REFRACT = 1.0;

            float4 freeze(float2 xy, float d) {
                float2 a = (xy + iceAt) * iceScale;
                float2 p = float2(a.x * 0.927 + a.y * 0.375, a.y * 0.927 - a.x * 0.375);
                float clouds = ice.eval(p * 0.37).b;
                float reach = max((14.0 + 110.0 * frost) * unit, 1.0);
                float want = exp(min(d, 0.0) / reach) * (0.45 + 0.75 * clouds) * min(1.0, frost * 3.0)
                    + frost * frost * (0.55 + 0.6 * clouds) - 0.03;
                if (warm.z > 0.0) {
                    float2 m = (xy - warm.xy) / warm.z;
                    want -= 0.9 * exp(-dot(m, m));
                }
                want = clamp(want, 0.0, 1.0);
                float4 here = float4(ice.eval(p));
                float grown = smoothstep(0.0, 1.0, (want - here.r) / 0.1 + 0.5) * min(1.0, want * 20.0);
                float2 slope = float2(0.0);
                if (grown > 0.01) {
                    float2 e = float2(ice.eval(p + float2(1.3, 0.0)).g, ice.eval(p + float2(0.0, 1.3)).g) - here.g;
                    float2 f = float2(ice.eval(p + float2(1.3, 0.0)).r, ice.eval(p + float2(0.0, 1.3)).r) - here.r;
                    float2 g = e * 3.7 - f * 2.2;
                    slope = float2(0.927 * g.x - 0.375 * g.y, 0.375 * g.x + 0.927 * g.y) * grown;
                }
                float milk = grown * (0.10 + 0.16 * here.g + 0.12 * clouds) + want * (1.0 - grown) * 0.10;
                return float4(slope * 26.0 * unit, grown, milk);
            }

            half3 scatter(half3 c, float2 at, float grown) {
                if (grown < 0.03) return c;
                float a = fract(sin(dot(at, float2(12.9898, 78.233))) * 43758.5453) * 6.2832;
                float2 r = float2(cos(a), sin(a)) * 13.0 * unit;
                half3 s = content.eval(at + r).rgb + content.eval(at - r).rgb
                    + content.eval(at + float2(-r.y, r.x)).rgb + content.eval(at + float2(r.y, -r.x)).rgb;
                return mix(c, s * 0.25, half(0.8 * grown));
            }

            half3 whiten(half3 c, float4 rime) {
                half3 cold = half3(0.86, 0.94, 1.0);
                c = mix(c, cold, half(rime.w));
                float light = dot(rime.xy, float2(-0.62, -0.78)) / (26.0 * unit);
                return c + cold * half(clamp(light, 0.0, 1.0) * 0.72) - half(clamp(-light, 0.0, 1.0) * 0.25);
            }
        """

        /**
         * The rim is modelled as a circular bevel: `bend` follows the slope of a quarter circle, so
         * the middle of the panel stays undistorted and the outer band pulls in light from further
         * inside, which is what makes the edge look like thick glass. Mirrors gen::refract in C++.
         * `d` is the distance to the edge (negative inside) and `n` points out of the glass.
         */
        private const val GLASS = """
            half4 glass(float2 xy, float d, float2 n) {
                float cover = clamp(0.5 - d, 0.0, 1.0);
                if (cover <= 0.0) return half4(0.0);
                float t = clamp(1.0 + d / max(depth, 1.0), 0.0, 1.0);
                float bend = 1.0 - sqrt(max(0.0, 1.0 - t * t));
                float2 shift = -n * bend * refraction;

                float4 rime = freeze(xy, d);
                shift += rime.xy * REFRACT;

                half3 c = content.eval(xy + shift).rgb;
                c = scatter(c, xy + shift, rime.z);
                if (dispersion > 0.0 && bend > 0.02) {
                    float2 k = shift * dispersion * 0.35;
                    c.r = content.eval(xy + shift + k).r;
                    c.b = content.eval(xy + shift - k).b;
                }
                half luma = dot(c, half3(0.2126, 0.7152, 0.0722));
                c = mix(half3(luma), c, half(saturation)) + half(brightness);
                c = mix(c, half3(tint.rgb), half(tint.a));

                c = whiten(c, rime);

                // Light enters from the top left and leaves at the bottom right; the other two corners stay dark.
                float facing = dot(n, normalize(float2(-0.62, -0.78)));
                float lit = facing * facing;
                float glow = pow(t, 7.0) * (max(facing, 0.0) * 0.26 + max(-facing, 0.0) * 0.14) * edge;
                c += half(glow);

                // A hairline of light on the very edge. It takes on the colour of what lies behind the glass.
                float line = smoothstep(-2.3 * pixel, -0.7 * pixel, d);
                half3 rim = clamp(c * 1.45 + 0.20, half3(0.0), half3(1.0));
                c = mix(c, rim, half(clamp(line * edge * (0.30 + 0.70 * lit), 0.0, 1.0)));
                // Just inside it the glass turns away from the viewer and gets a touch darker.
                float turn = smoothstep(-9.0 * pixel, -3.0 * pixel, d) * (1.0 - line);
                c *= half(1.0 - 0.13 * turn * min(edge, 1.0));

                c = clamp(c, half3(0.0), half3(1.0));
                return half4(c * half(cover), half(cover));
            }
        """

        private const val PANEL = """
            uniform float2 size;
            uniform float radius;

            half4 main(float2 xy) {
                float2 halfSize = size * 0.5;
                float2 p = xy - halfSize;
                float r = min(radius, min(halfSize.x, halfSize.y));
                float2 q = abs(p) - halfSize + r;
                float d = min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
                float2 n;
                if (q.x > 0.0 && q.y > 0.0) n = normalize(q);
                else if (q.x > q.y) n = float2(1.0, 0.0);
                else n = float2(0.0, 1.0);
                n *= float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
                return glass(xy, d, n);
            }
        """

        /**
         * Several shapes as one liquid: a smooth minimum joins their distances, so drops that come
         * close grow a neck and flow together, and tear apart when they move away from each other.
         */
        private const val DROPS = """
            uniform float4 box[12];
            uniform float corner[12];
            uniform float melt;

            // `s` is the surface so far: its normal and its distance.
            float3 join(float2 xy, float4 b, float c, float3 s) {
                if (b.z <= 0.5) return s;
                float2 p = xy - b.xy;
                float r = min(c, min(b.z, b.w));
                float2 q = abs(p) - b.zw + r;
                float e = min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
                float2 m;
                if (q.x > 0.0 && q.y > 0.0) m = normalize(q);
                else if (q.x > q.y) m = float2(1.0, 0.0);
                else m = float2(0.0, 1.0);
                m *= float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
                float h = clamp(0.5 + 0.5 * (s.z - e) / melt, 0.0, 1.0);
                return float3(mix(s.xy, m, h), mix(s.z, e, h) - melt * h * (1.0 - h));
            }

            // Written out instead of a loop: weak GPUs read an array fastest at places known in advance.
            half4 main(float2 xy) {
                float3 s = float3(0.0, 1.0, 1e5);
                s = join(xy, box[0], corner[0], s);
                s = join(xy, box[1], corner[1], s);
                s = join(xy, box[2], corner[2], s);
                s = join(xy, box[3], corner[3], s);
                s = join(xy, box[4], corner[4], s);
                s = join(xy, box[5], corner[5], s);
                s = join(xy, box[6], corner[6], s);
                s = join(xy, box[7], corner[7], s);
                s = join(xy, box[8], corner[8], s);
                s = join(xy, box[9], corner[9], s);
                s = join(xy, box[10], corner[10], s);
                s = join(xy, box[11], corner[11], s);
                float l = length(s.xy);
                return glass(xy, s.z, l > 0.01 ? s.xy / l : float2(0.0, 1.0));
            }
        """
    }
}
