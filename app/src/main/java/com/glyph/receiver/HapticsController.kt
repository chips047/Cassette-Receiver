package com.glyph.receiver

import android.content.Context
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

class HapticsController(context: Context) {

    // Properties Section
    private val vibrator_manager: VibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
    private val vibrator: Vibrator                = vibrator_manager.defaultVibrator
    private val has_amplitude_control: Boolean    = vibrator.hasAmplitudeControl()

    private val impact_attributes: VibrationAttributes = VibrationAttributes.createForUsage(
        VibrationAttributes.USAGE_HARDWARE_FEEDBACK
    )

    private val supports_click:      Boolean
    private val supports_tick:       Boolean
    private val supports_low_tick:   Boolean
    private val supports_thud:       Boolean
    private val supports_slow_rise:  Boolean
    private val supports_quick_fall: Boolean
    private val supports_spin:       Boolean

    private var last_ratchet_ms: Long = 0L
    private var last_edge_ms: Long    = 0L

    init {
        val primitives: IntArray = intArrayOf(
            VibrationEffect.Composition.PRIMITIVE_CLICK,
            VibrationEffect.Composition.PRIMITIVE_TICK,
            VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
            VibrationEffect.Composition.PRIMITIVE_THUD,
            VibrationEffect.Composition.PRIMITIVE_SLOW_RISE,
            VibrationEffect.Composition.PRIMITIVE_QUICK_FALL,
            VibrationEffect.Composition.PRIMITIVE_SPIN
        )

        val supported: BooleanArray = if (vibrator.hasVibrator()) {
            vibrator.arePrimitivesSupported(*primitives)
        }

        else {
            BooleanArray(primitives.size) { false }
        }

        supports_click      = supported[0]
        supports_tick       = supported[1]
        supports_low_tick   = supported[2]
        supports_thud       = supported[3]
        supports_slow_rise  = supported[4]
        supports_quick_fall = supported[5]
        supports_spin       = supported[6]
    }

    // Selector Feedback Section
    fun play_ratchet_tick(speed_ratio: Float = 0.5f): Unit {
        if (!vibrator.hasVibrator()) {
            return
        }

        val now_ms: Long = SystemClock.elapsedRealtime()

        // Keep ratchet teeth distinct rather than merging into a continuous buzz
        if (now_ms - last_ratchet_ms < 22L) {
            return
        }

        last_ratchet_ms = now_ms

        val scale: Float = (0.28f + speed_ratio.coerceIn(0.0f, 1.0f) * 0.24f).coerceIn(0.2f, 0.7f)

        if (supports_tick) {
            val composition: VibrationEffect.Composition = VibrationEffect.startComposition()
            composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, scale, 0)
            play_effect(composition.compose(), cancel_previous = false)
            return
        }

        if (supports_low_tick) {
            val composition: VibrationEffect.Composition = VibrationEffect.startComposition()
            composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, scale + 0.1f, 0)
            play_effect(composition.compose(), cancel_previous = false)
            return
        }

        val amp: Int = if (has_amplitude_control) {
            (95 + (speed_ratio * 65).toInt()).coerceIn(60, 175)
        }

        else {
            VibrationEffect.DEFAULT_AMPLITUDE
        }

        play_effect(
            VibrationEffect.createOneShot(7L, amp),
            cancel_previous = false
        )
    }

    fun play_edge_impact(): Unit {
        if (!vibrator.hasVibrator()) {
            return
        }

        val now_ms: Long = SystemClock.elapsedRealtime()

        if (now_ms - last_edge_ms < 90L) {
            return
        }

        last_edge_ms = now_ms

        // Single maximum-amplitude punch (short enough to feel like a solid wall hit, never a buzz)
        val effect: VibrationEffect = if (has_amplitude_control) {
            VibrationEffect.createOneShot(26L, 255)
        }

        else {
            VibrationEffect.createOneShot(22L, VibrationEffect.DEFAULT_AMPLITUDE)
        }

        play_effect(
            effect          = effect,
            cancel_previous = true,
            attributes      = impact_attributes
        )
    }

    fun play_selector_switch(
        position_ratio: Float,
        span_ratio:     Float = 1.0f
    ): Unit {
        if (!vibrator.hasVibrator()) {
            return
        }

        val clamped_position: Float = position_ratio.coerceIn(0.0f, 1.0f)
        val clamped_span: Float     = span_ratio.coerceIn(0.25f, 1.0f)

        val main_scale: Float   = (0.62f + clamped_position * 0.24f).coerceIn(0.1f, 1.0f)
        val settle_scale: Float = (0.28f + clamped_span * 0.18f).coerceIn(0.1f, 1.0f)

        if (supports_click) {
            val composition: VibrationEffect.Composition = VibrationEffect.startComposition()

            if (supports_tick) {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.34f, 0)
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, main_scale, 14)
            }

            else {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, main_scale, 0)
            }

            if (supports_thud) {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, settle_scale, 125)
            }

            else if (supports_low_tick) {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, settle_scale, 125)
            }

            play_effect(composition.compose())
            return
        }

        val peak_amp: Int   = (170 + (clamped_position * 65).toInt()).coerceIn(1, 255)
        val settle_amp: Int = (55 + (clamped_span * 45).toInt()).coerceIn(1, 255)

        play_effect(
            VibrationEffect.createWaveform(
                longArrayOf(0L, 12L, 110L, 16L),
                intArrayOf(0, peak_amp, 0, settle_amp),
                -1
            )
        )
    }

    // Connection Waves Feedback Section
    fun play_cable_connect_wave(): Unit {
        if (!vibrator.hasVibrator()) {
            return
        }

        if (supports_low_tick && supports_click) {
            val composition: VibrationEffect.Composition = VibrationEffect.startComposition()

            if (supports_thud) {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.85f, 0)
            }

            else {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.72f, 0)
            }

            if (supports_slow_rise) {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_SLOW_RISE, 0.55f, 45)
            }

            val tick_delays: IntArray   = intArrayOf(40, 55, 50, 48, 45, 50)
            val tick_scales: FloatArray = floatArrayOf(0.28f, 0.42f, 0.58f, 0.74f, 0.86f, 0.62f)

            for (index in tick_delays.indices) {
                val primitive_type: Int = if (index < 2) {
                    VibrationEffect.Composition.PRIMITIVE_LOW_TICK
                }

                else if (supports_tick) {
                    VibrationEffect.Composition.PRIMITIVE_TICK
                }

                else {
                    VibrationEffect.Composition.PRIMITIVE_LOW_TICK
                }

                composition.addPrimitive(primitive_type, tick_scales[index], tick_delays[index])
            }

            composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.92f, 40)

            if (supports_quick_fall) {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_FALL, 0.36f, 35)
            }

            else {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.25f, 70)
            }

            play_effect(composition.compose())
            return
        }

        play_effect(
            VibrationEffect.createWaveform(
                longArrayOf(0L, 28L, 38L, 20L, 35L, 22L, 32L, 24L, 28L, 30L, 24L, 36L, 45L, 24L),
                intArrayOf(0, 190, 0, 75, 0, 105, 0, 140, 0, 185, 0, 235, 0, 60),
                -1
            )
        )
    }

    fun play_wireless_connect_wave(): Unit {
        if (!vibrator.hasVibrator()) {
            return
        }

        if (supports_low_tick && supports_tick) {
            val composition: VibrationEffect.Composition = VibrationEffect.startComposition()

            if (supports_slow_rise) {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_SLOW_RISE, 0.42f, 0)
            }

            composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.34f, 20)

            if (supports_spin) {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_SPIN, 0.38f, 35)
            }

            else {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.38f, 55)
            }

            composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.62f, 55)
            composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.42f, 80)
            composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.22f, 110)

            play_effect(composition.compose())
            return
        }

        play_effect(
            VibrationEffect.createWaveform(
                longArrayOf(0L, 26L, 52L, 34L, 48L, 42L, 70L, 22L),
                intArrayOf(0, 60, 0, 115, 0, 145, 0, 55),
                -1
            )
        )
    }

    fun play_disconnect(): Unit {
        if (!vibrator.hasVibrator()) {
            return
        }

        if (supports_quick_fall || supports_low_tick) {
            val composition: VibrationEffect.Composition = VibrationEffect.startComposition()

            if (supports_quick_fall) {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_FALL, 0.58f, 0)
            }

            else {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.50f, 0)
            }

            if (supports_low_tick) {
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.28f, 55)
            }

            play_effect(composition.compose())
            return
        }

        play_effect(
            VibrationEffect.createWaveform(
                longArrayOf(0L, 24L, 42L, 18L),
                intArrayOf(0, 125, 0, 48),
                -1
            )
        )
    }

    // UI Interactions Feedback Section
    fun play_button_tap(strength: Float = 0.55f): Unit {
        if (!vibrator.hasVibrator()) {
            return
        }

        val scale: Float = strength.coerceIn(0.15f, 1.0f)

        if (supports_tick) {
            val composition: VibrationEffect.Composition = VibrationEffect.startComposition()
            composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, scale, 0)
            play_effect(composition.compose())
            return
        }

        play_effect(VibrationEffect.createOneShot(12L, (scale * 165).toInt().coerceIn(1, 255)))
    }

    fun play_copy_success(): Unit {
        if (!vibrator.hasVibrator()) {
            return
        }

        if (supports_tick && supports_click) {
            val composition: VibrationEffect.Composition = VibrationEffect.startComposition()
            composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.48f, 0)
            composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.72f, 48)
            play_effect(composition.compose())
            return
        }

        play_effect(
            VibrationEffect.createWaveform(
                longArrayOf(0L, 12L, 40L, 18L),
                intArrayOf(0, 120, 0, 190),
                -1
            )
        )
    }

    fun play_secret_tap(
        step:   Int,
        target: Int
    ): Unit {
        if (!vibrator.hasVibrator()) {
            return
        }

        val progress: Float = (step.toFloat() / target.coerceAtLeast(1).toFloat()).coerceIn(0.0f, 1.0f)

        if (step >= target) {
            if (supports_click && supports_tick) {
                val composition: VibrationEffect.Composition = VibrationEffect.startComposition()
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.45f, 0)
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.75f, 42)
                composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.98f, 48)

                if (supports_thud) {
                    composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.40f, 80)
                }

                play_effect(composition.compose())
                return
            }

            play_effect(
                VibrationEffect.createWaveform(
                    longArrayOf(0L, 12L, 35L, 16L, 40L, 24L),
                    intArrayOf(0, 110, 0, 180, 0, 245),
                    -1
                )
            )
            return
        }

        val scale: Float = (0.20f + progress * 0.62f).coerceIn(0.1f, 1.0f)

        if (supports_tick) {
            val composition: VibrationEffect.Composition = VibrationEffect.startComposition()
            composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, scale, 0)
            play_effect(composition.compose())
            return
        }

        play_effect(VibrationEffect.createOneShot(10L, (scale * 185).toInt().coerceIn(1, 255)))
    }

    // Internal Section
    private fun play_effect(
        effect:          VibrationEffect,
        cancel_previous: Boolean              = true,
        attributes:      VibrationAttributes? = null
    ): Unit {
        try {
            if (cancel_previous) {
                vibrator.cancel()
            }

            if (attributes != null) {
                vibrator.vibrate(effect, attributes)
            }

            else {
                vibrator.vibrate(effect)
            }
        }

        catch (exception: Exception) {
            // Device may temporarily deny haptics
        }
    }
}