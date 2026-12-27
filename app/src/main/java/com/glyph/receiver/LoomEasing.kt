package com.glyph.receiver

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.pow
import kotlin.math.sin

object LoomEasing {

    fun linear(t: Float): Float = t

    fun ease_out_quint(t: Float): Float {
        val clamped: Float = t.coerceIn(0.0f, 1.0f)
        return 1.0f - (1.0f - clamped).pow(5.0f)
    }

    fun ease_out_cubic(t: Float): Float {
        val clamped: Float = t.coerceIn(0.0f, 1.0f)
        return 1.0f - (1.0f - clamped).pow(3.0f)
    }

    fun ease_out_back(t: Float): Float {
        val clamped: Float        = t.coerceIn(0.0f, 1.0f)
        val constant_one: Float   = 2.0f
        val constant_three: Float = constant_one + 1.0f

        return 1.0f + constant_three * (clamped - 1.0f).pow(3.0f) + constant_one * (clamped - 1.0f).pow(2.0f)
    }

    fun ease_out_elastic(t: Float): Float {
        val clamped: Float = t.coerceIn(0.0f, 1.0f)

        if (clamped == 0.0f) {
            return 0.0f
        }

        if (clamped == 1.0f) {
            return 1.0f
        }

        val constant_four: Float = (2.0f * PI.toFloat()) / 3.0f

        return 2.0.pow((-10.0f * clamped).toDouble()).toFloat() *
                sin((clamped * 10.0f - 0.75f) * constant_four) + 1.0f
    }

    fun a_bit_bouncy(t: Float): Float {
        val clamped: Float = t.coerceIn(0.0f, 1.0f)

        if (clamped == 0.0f) {
            return 0.0f
        }

        if (clamped == 1.0f) {
            return 1.0f
        }

        val amplitude: Float = 0.35f
        val period: Float    = 0.27f
        val rise: Float      = 1.0f - 2.0.pow((-80.0f * clamped).toDouble()).toFloat()
        val bounce: Float    = amplitude *
                2.0.pow((-10.0f * clamped).toDouble()).toFloat() *
                sin((clamped / period) * 2.0f * PI.toFloat())

        return rise + bounce
    }

    fun bouncy(t: Float): Float {
        val clamped: Float = t.coerceIn(0.0f, 1.0f)

        if (clamped == 0.0f) {
            return 0.0f
        }

        if (clamped == 1.0f) {
            return 1.0f
        }

        val amplitude: Float = 1.7f
        val period: Float    = 0.27f
        val shift: Float     = period / (2.0f * PI.toFloat()) * asin(1.0f / amplitude)

        return amplitude *
                2.0.pow((-10.0f * clamped).toDouble()).toFloat() *
                sin((clamped - shift) * (2.0f * PI.toFloat()) / period) + 1.0f
    }
}