package tv.gen.os.glass

import android.annotation.TargetApi
import android.graphics.Canvas
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader

/** Optical properties of one glass surface, in real pixels. */
data class LensSpec(
    val w: Int, val h: Int, val radius: Float, val depth: Float, val refraction: Float,
    val blur: Float, val dispersion: Float, val saturation: Float, val brightness: Float,
    val tint: Int = 0, val edge: Float = 1f, val pixel: Float = 1f, val spot: Spot? = null,
)

/** A soft light inside the glass, in panel pixels. */
data class Spot(val x: Float, val y: Float, val r: Float, val power: Float)

/** One piece of a liquid surface. */
class Drop(var cx: Float = 0f, var cy: Float = 0f, var hw: Float = 0f, var hh: Float = 0f, var r: Float = 0f)

/** GPU lens. Blurs the scene behind a panel, then bends and lights it in a shader. */
@TargetApi(33)
internal class ShaderLens(private val liquid: Boolean = false) {
    private val node = RenderNode("gen-lens")
    private val shader by lazy(LazyThreadSafetyMode.NONE) { RuntimeShader(UNIFORMS + GLASS + if (liquid) DROPS else PANEL) }
    private var spec: LensSpec? = null
    private var density = 0
    private val boxes = FloatArray(4 * MAX)
    private val radii = FloatArray(MAX)

    /** [down] renders the lens at reduced resolution, which weak GPUs need and blur hides. */
    fun draw(canvas: Canvas, scene: RenderNode, x: Float, y: Float, s: LensSpec, down: Int, drops: List<Drop> = emptyList(), melt: Float = 0f) {
        val w = (s.w + down - 1) / down
        val h = (s.h + down - 1) / down
        if (w < 1 || h < 1) return
        if (liquid || s != spec || down != density) {
            spec = s
            density = down
            val k = 1f / down
            shader.setFloatUniform("spot", (s.spot?.x ?: 0f) * k, (s.spot?.y ?: 0f) * k, (s.spot?.r ?: 1f) * k, s.spot?.power ?: 0f)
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
            uniform float4 spot;
        """

        /**
         * The rim is modelled as a circular bevel: `bend` follows the slope of a quarter circle, so
         * the middle of the panel stays undistorted and the outer band pulls in light from further
         * inside, which is what makes the edge look like thick glass. Mirrors gen::refract in C++.
         * `d` is the distance to the edge (negative inside) and `n` points out of the glass.
         *
         * On top of the bending the rim mirrors what lies just outside it, more so the flatter one
         * looks at it, as real glass does. That and the light that runs round the edge is what
         * tells glass from a blurred rectangle.
         */
        private const val GLASS = """
            half4 glass(float2 xy, float d, float2 n) {
                float cover = clamp(0.5 - d, 0.0, 1.0);
                if (cover <= 0.0) return half4(0.0);
                float t = clamp(1.0 + d / max(depth, 1.0), 0.0, 1.0);
                float bend = 1.0 - sqrt(max(0.0, 1.0 - t * t));
                float2 shift = -n * bend * refraction;

                half3 c = content.eval(xy + shift).rgb;
                if (bend > 0.02) {
                    if (dispersion > 0.0) {
                        float2 k = shift * dispersion * 0.35;
                        c.r = content.eval(xy + shift + k).r;
                        c.b = content.eval(xy + shift - k).b;
                    }
                    float grazing = t * t * t * t;
                    half3 mirror = content.eval(xy + n * (depth * 0.35 - 2.0 * d)).rgb;
                    c = mix(c, mirror, half(0.34 * grazing * min(edge, 1.0)));
                }
                half luma = dot(c, half3(0.2126, 0.7152, 0.0722));
                c = mix(half3(luma), c, half(saturation)) + half(brightness);
                // Text has to stay readable: the glass takes on more of its tint where the picture is bright.
                c = mix(c, half3(tint.rgb), half(clamp(tint.a * (0.80 + 0.55 * float(luma)), 0.0, 1.0)));

                if (spot.w > 0.0) {
                    float2 m = (xy - spot.xy) / spot.z;
                    float near = exp(-3.0 * dot(m, m)) * spot.w;
                    c += (half3(1.0) - c) * half(near * (0.13 + 0.30 * t * t * t));
                }

                // Light enters from the top left and leaves at the bottom right; the other two corners stay dark.
                float facing = dot(n, float2(-0.6228, -0.7824));
                float lit = facing * facing;
                float glow = pow(t, 6.0) * (max(facing, 0.0) * 0.30 + max(-facing, 0.0) * 0.16) * edge;
                c += (half3(1.0) - c) * half(glow);

                // A hairline of light on the very edge. It takes on the colour of what lies behind the glass.
                float line = smoothstep(-2.3 * pixel, -0.7 * pixel, d);
                half3 rim = clamp(c * 1.45 + 0.22, half3(0.0), half3(1.0));
                c = mix(c, rim, half(clamp(line * edge * (0.26 + 0.74 * lit), 0.0, 1.0)));
                // Just inside it the glass turns away from the viewer and gets a touch darker.
                float turn = smoothstep(-10.0 * pixel, -3.0 * pixel, d) * (1.0 - line);
                c *= half(1.0 - 0.16 * turn * min(edge, 1.0));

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

            half4 main(float2 xy) {
                float d = 1e5;
                float2 n = float2(0.0, 1.0);
                for (int i = 0; i < 12; i++) {
                    float2 halfSize = box[i].zw;
                    if (halfSize.x > 0.5) {
                        float2 p = xy - box[i].xy;
                        float r = min(corner[i], min(halfSize.x, halfSize.y));
                        float2 q = abs(p) - halfSize + r;
                        float e = min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
                        float2 m;
                        if (q.x > 0.0 && q.y > 0.0) m = normalize(q);
                        else if (q.x > q.y) m = float2(1.0, 0.0);
                        else m = float2(0.0, 1.0);
                        m *= float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
                        float h = clamp(0.5 + 0.5 * (d - e) / melt, 0.0, 1.0);
                        n = mix(n, m, h);
                        d = mix(d, e, h) - melt * h * (1.0 - h);
                    }
                }
                float l = length(n);
                return glass(xy, d, l > 0.01 ? n / l : float2(0.0, 1.0));
            }
        """
    }
}
