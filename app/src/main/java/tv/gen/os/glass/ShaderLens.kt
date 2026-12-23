package tv.gen.os.glass

import android.graphics.Canvas
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.annotation.TargetApi

/** Optical properties of one glass surface, in real pixels. */
data class LensSpec(
    val w: Int, val h: Int, val radius: Float, val depth: Float, val refraction: Float,
    val blur: Float, val dispersion: Float, val saturation: Float, val brightness: Float,
)

/** GPU lens. Blurs the scene behind a panel, then bends it with [LENS]. */
@TargetApi(33)
internal class ShaderLens {
    private val node = RenderNode("gen-lens")
    private val shader = RuntimeShader(LENS)
    private var spec: LensSpec? = null
    private var density = 0

    /** [down] renders the lens at reduced resolution, which weak GPUs need and blur hides. */
    fun draw(canvas: Canvas, scene: RenderNode, x: Float, y: Float, s: LensSpec, down: Int) {
        val w = (s.w + down - 1) / down
        val h = (s.h + down - 1) / down
        if (w < 1 || h < 1) return
        if (s != spec || down != density) {
            spec = s
            density = down
            val k = 1f / down
            shader.setFloatUniform("size", s.w * k, s.h * k)
            shader.setFloatUniform("radius", s.radius * k)
            shader.setFloatUniform("depth", s.depth * k)
            shader.setFloatUniform("refraction", s.refraction * k)
            shader.setFloatUniform("dispersion", s.dispersion)
            shader.setFloatUniform("saturation", s.saturation)
            shader.setFloatUniform("brightness", s.brightness)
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
        /**
         * The rim is modelled as a circular bevel: `bend` follows the slope of a quarter circle, so
         * the middle of the panel stays undistorted and the outer band pulls in light from further
         * inside, which is what makes the edge look like thick glass. Mirrors gen::refract in C++.
         */
        private const val LENS = """
            uniform shader content;
            uniform float2 size;
            uniform float radius;
            uniform float depth;
            uniform float refraction;
            uniform float dispersion;
            uniform float saturation;
            uniform float brightness;

            half4 main(float2 xy) {
                float2 halfSize = size * 0.5;
                float2 p = xy - halfSize;
                float r = min(radius, min(halfSize.x, halfSize.y));
                float2 q = abs(p) - halfSize + r;
                float d = min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
                float cover = clamp(0.5 - d, 0.0, 1.0);
                if (cover <= 0.0) return half4(0.0);

                float2 n;
                if (q.x > 0.0 && q.y > 0.0) n = normalize(q);
                else if (q.x > q.y) n = float2(1.0, 0.0);
                else n = float2(0.0, 1.0);
                n *= float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);

                float t = clamp(1.0 + d / max(depth, 1.0), 0.0, 1.0);
                float bend = 1.0 - sqrt(max(0.0, 1.0 - t * t));
                float2 shift = -n * bend * refraction;

                half3 c = content.eval(xy + shift).rgb;
                if (dispersion > 0.0 && bend > 0.02) {
                    float2 k = shift * dispersion * 0.35;
                    c.r = content.eval(xy + shift + k).r;
                    c.b = content.eval(xy + shift - k).b;
                }
                half luma = dot(c, half3(0.2126, 0.7152, 0.0722));
                c = mix(half3(luma), c, half(saturation)) + half(brightness);

                // Light enters from the top left and leaves at the bottom right.
                float facing = dot(n, normalize(float2(-0.55, -0.83)));
                float glow = pow(t, 7.0) * (max(facing, 0.0) * 0.34 + max(-facing, 0.0) * 0.16);
                c = clamp(c + half(glow), half3(0.0), half3(1.0));
                return half4(c * half(cover), half(cover));
            }
        """
    }
}
