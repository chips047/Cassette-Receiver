package com.glyph.receiver

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.view.View
import android.view.animation.PathInterpolator

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

class WaveEffectController(private val target_view: View) {

    // AGSL Shaders Section
    private val wave_shader_source: String = """
        uniform shader content;
        uniform float2 u_resolution;
        uniform float2 u_origin;
        uniform float  u_progress;
        uniform float  u_max_radius;
        uniform float  u_band_width;
        uniform float  u_refraction_px;
        uniform float  u_aberration_px;
        uniform float  u_strength;
        uniform float  u_sheen_alpha;
        uniform float  u_mode; // 0.0 = cable (bottom-up arc), 1.0 = wireless (radial dual ring)

        half4 main(float2 fragCoord) {
            float2 safe_res = max(u_resolution, float2(2.0));
            float2 lo = float2(0.0);
            float2 hi = safe_res - float2(1.0);

            float2 raw_delta = fragCoord - u_origin;
            float2 shaped_delta = mix(
                float2(raw_delta.x * 0.78, raw_delta.y),
                raw_delta,
                u_mode
            );

            float dist = length(shaped_delta);
            float2 dir = dist > 0.001 ? (raw_delta / max(length(raw_delta), 0.001)) : float2(0.0, -1.0);

            float radius = u_progress * u_max_radius;
            float d = dist - radius;
            float bw = max(u_band_width, 1.0);
            float bell = exp(-(d * d) / (bw * bw));
            float slope = (-2.0 * d / bw) * bell;

            // Delicate trailing harmonic ring for wireless connection
            float d2 = dist - (radius - bw * 1.9);
            float bell2 = exp(-(d2 * d2) / (bw * bw * 0.90)) * 0.42 * u_mode;
            float slope2 = (-2.0 * d2 / bw) * bell2;

            float combined_slope = slope + slope2;
            float combined_bell = clamp(bell + bell2 * 0.75, 0.0, 1.0);

            // Soft wave displacement & chromatic RGB dispersion along crest normal
            float2 refract_offset = dir * (combined_slope * u_refraction_px * u_strength);
            float2 chroma_offset  = dir * (combined_bell * u_aberration_px * u_strength);

            float2 coord_r = clamp(fragCoord - refract_offset - chroma_offset, lo, hi);
            float2 coord_g = clamp(fragCoord - refract_offset, lo, hi);
            float2 coord_b = clamp(fragCoord - refract_offset + chroma_offset, lo, hi);

            half4 sample_r = content.eval(coord_r);
            half4 sample_g = content.eval(coord_g);
            half4 sample_b = content.eval(coord_b);

            half3 rgb = half3(sample_r.r, sample_g.g, sample_b.b);
            half alpha = max(sample_g.a, max(sample_r.a, sample_b.a));

            // Liquid glass specular rim colored softly emerald-white
            float rim_curve = pow(combined_bell, 2.35);
            half3 cable_tint    = half3(0.74, 1.00, 0.86);
            half3 wireless_tint = half3(0.55, 0.98, 0.88);
            half3 sheen_color   = mix(cable_tint, wireless_tint, u_mode);
            rgb += sheen_color * half(rim_curve * u_sheen_alpha * u_strength);

            // Subtle origin bloom for USB plug-in moment (bottom center)
            float origin_dist = length(raw_delta);
            float port_bloom = exp(-(origin_dist * origin_dist) / (bw * bw * 2.2))
                * max(0.0, 1.0 - u_progress * 2.6)
                * (1.0 - u_mode);
            rgb += half3(0.22, 0.98, 0.62) * half(port_bloom * 0.24 * u_strength);

            return half4(clamp(rgb, half3(0.0), half3(1.0)), alpha);
        }
    """.trimIndent()

    private val disconnect_shader_source: String = """
        uniform shader content;
        uniform float2 u_resolution;
        uniform float  u_amount;

        half4 main(float2 fragCoord) {
            float2 safe_res = max(u_resolution, float2(2.0));
            float2 center = safe_res * 0.5;
            float2 rel = fragCoord - center;

            // Gentle inward settle scale
            float scale = 1.0 + u_amount * 0.016;
            float2 sample_coord = clamp(center + rel * scale, float2(0.0), safe_res - float2(1.0));
            half4 col = content.eval(sample_coord);

            // Soft muted desaturation pulse
            half luma = dot(col.rgb, half3(0.299, 0.587, 0.114));
            col.rgb = mix(col.rgb, half3(luma), half(u_amount * 0.42));

            // Whisper-subtle dark vignette pulse
            float2 norm = rel / center;
            float vignette = smoothstep(0.45, 1.35, length(norm)) * u_amount * 0.22;
            col.rgb *= half(1.0 - vignette);

            return col;
        }
    """.trimIndent()

    // Properties Section
    private val wave_shader: RuntimeShader       = RuntimeShader(wave_shader_source)
    private val disconnect_shader: RuntimeShader = RuntimeShader(disconnect_shader_source)
    private val density: Float                   = target_view.resources.displayMetrics.density
    private val wave_interpolator: PathInterpolator = PathInterpolator(0.18f, 0.88f, 0.30f, 1.0f)

    private var active_animator: ValueAnimator? = null

    // Public Wave Triggers Section
    fun play_cable_connect_wave(): Unit {
        target_view.post {
            val view_w: Float = target_view.width.toFloat()
            val view_h: Float = target_view.height.toFloat()

            if (view_w <= 2.0f || view_h <= 2.0f) {
                return@post
            }

            // Launch from exact bottom-center edge (USB port position)
            val origin_x: Float   = view_w * 0.5f
            val origin_y: Float   = view_h
            val band_width: Float = 86.0f * density
            val max_radius: Float = hypot(view_w * 0.5f * 0.78f, view_h) + band_width * 2.2f

            start_wave_animation(
                origin_x       = origin_x,
                origin_y       = origin_y,
                max_radius     = max_radius,
                band_width     = band_width,
                refraction_px  = 24.0f * density,
                aberration_px  = 11.5f * density,
                sheen_alpha    = 0.26f,
                mode           = 0.0f,
                duration_ms    = 980L
            )
        }
    }

    fun play_wireless_connect_wave(
        origin_x: Float,
        origin_y: Float
    ): Unit {
        target_view.post {
            val view_w: Float = target_view.width.toFloat()
            val view_h: Float = target_view.height.toFloat()

            if (view_w <= 2.0f || view_h <= 2.0f) {
                return@post
            }

            val band_width: Float = 72.0f * density
            val dx: Float         = max(origin_x, view_w - origin_x)
            val dy: Float         = max(origin_y, view_h - origin_y)
            val max_radius: Float = hypot(dx, dy) + band_width * 3.0f

            start_wave_animation(
                origin_x       = origin_x,
                origin_y       = origin_y,
                max_radius     = max_radius,
                band_width     = band_width,
                refraction_px  = 15.0f * density,
                aberration_px  = 7.0f * density,
                sheen_alpha    = 0.19f,
                mode           = 1.0f,
                duration_ms    = 940L
            )
        }
    }

    fun play_disconnect_settle(): Unit {
        cancel()

        val view_w: Float = target_view.width.toFloat()
        val view_h: Float = target_view.height.toFloat()

        if (view_w <= 2.0f || view_h <= 2.0f) {
            return
        }

        active_animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 460L

            addUpdateListener { animator: ValueAnimator ->
                val raw_t: Float  = animator.animatedValue as Float
                val amount: Float = sin(raw_t * Math.PI).toFloat()

                disconnect_shader.setFloatUniform("u_resolution", view_w, view_h)
                disconnect_shader.setFloatUniform("u_amount", amount)

                val shader_effect: RenderEffect = RenderEffect.createRuntimeShaderEffect(disconnect_shader, "content")
                val blur_radius: Float          = amount * 3.2f * density

                val combined: RenderEffect = if (blur_radius > 0.1f) {
                    RenderEffect.createChainEffect(
                        RenderEffect.createBlurEffect(blur_radius, blur_radius, Shader.TileMode.CLAMP),
                        shader_effect
                    )
                }

                else {
                    shader_effect
                }

                target_view.setRenderEffect(combined)
            }

            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator): Unit {
                    target_view.setRenderEffect(null)
                    active_animator = null
                }

                override fun onAnimationCancel(animation: Animator): Unit {
                    target_view.setRenderEffect(null)
                }
            })

            start()
        }
    }

    fun cancel(): Unit {
        active_animator?.cancel()
        active_animator = null
        target_view.setRenderEffect(null)
    }

    // Internal Section
    private fun start_wave_animation(
        origin_x:      Float,
        origin_y:      Float,
        max_radius:    Float,
        band_width:    Float,
        refraction_px: Float,
        aberration_px: Float,
        sheen_alpha:   Float,
        mode:          Float,
        duration_ms:   Long
    ): Unit {
        cancel()

        val view_w: Float = target_view.width.toFloat()
        val view_h: Float = target_view.height.toFloat()

        active_animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration     = duration_ms
            interpolator = wave_interpolator

            addUpdateListener { animator: ValueAnimator ->
                val raw_t: Float    = animator.animatedFraction
                val progress: Float = animator.animatedValue as Float

                // Quick rise in first 8%, graceful fade near the end
                val fade_in: Float  = (raw_t / 0.08f).coerceIn(0.0f, 1.0f)
                val fade_out: Float = ((1.0f - raw_t) / 0.34f).coerceIn(0.0f, 1.0f)
                val strength: Float = fade_in * fade_out * fade_out

                wave_shader.setFloatUniform("u_resolution", view_w, view_h)
                wave_shader.setFloatUniform("u_origin", origin_x, origin_y)
                wave_shader.setFloatUniform("u_progress", progress)
                wave_shader.setFloatUniform("u_max_radius", max_radius)
                wave_shader.setFloatUniform("u_band_width", band_width)
                wave_shader.setFloatUniform("u_refraction_px", refraction_px)
                wave_shader.setFloatUniform("u_aberration_px", aberration_px)
                wave_shader.setFloatUniform("u_strength", strength)
                wave_shader.setFloatUniform("u_sheen_alpha", sheen_alpha)
                wave_shader.setFloatUniform("u_mode", mode)

                val effect: RenderEffect = RenderEffect.createRuntimeShaderEffect(wave_shader, "content")
                target_view.setRenderEffect(effect)
            }

            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator): Unit {
                    target_view.setRenderEffect(null)
                    active_animator = null
                }

                override fun onAnimationCancel(animation: Animator): Unit {
                    target_view.setRenderEffect(null)
                }
            })

            start()
        }
    }
}