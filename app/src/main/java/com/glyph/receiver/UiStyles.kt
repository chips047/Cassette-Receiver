package com.glyph.receiver

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable

object UiStyles {

    object Colors {
        // Pure monochrome UI palette
        val black:           Int = Color.BLACK
        val white:           Int = Color.WHITE
        val press_dark:      Int = Color.parseColor("#1A1A1A")
        val divider:         Int = Color.parseColor("#333333")
        val ripple_white:    Int = Color.parseColor("#2EFFFFFF")
        val ripple_black:    Int = Color.parseColor("#26000000")

        // Status indicator only
        val connected_red:   Int = Color.parseColor("#D6141F")
        val searching_gray:  Int = Color.parseColor("#888888")
    }

    object Radii {
        const val selector_dp:      Float = 13.0f
        const val button_dp:        Float = 11.0f
        const val small_button_dp:  Float = 10.0f
        const val card_dp:          Float = 20.0f
        const val large_card_dp:    Float = 24.0f
        const val preview_dp:       Float = 16.0f
    }

    object Metrics {
        const val outline_dp:       Float = 1.25f
        const val selector_height:  Int   = 44
    }

    fun rounded_outline(
        fill_color:      Int,
        radius_px:       Float,
        stroke_color:    Int = Colors.white,
        stroke_width_px: Int = 2
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape        = GradientDrawable.RECTANGLE
            cornerRadius = radius_px
            setColor(fill_color)

            if (stroke_width_px > 0 && Color.alpha(stroke_color) > 0) {
                setStroke(stroke_width_px, stroke_color)
            }
        }
    }

    fun rounded_ripple_button(
        fill_color:      Int,
        radius_px:       Float,
        stroke_color:    Int = Colors.white,
        stroke_width_px: Int = 2,
        ripple_color:    Int = Colors.ripple_white
    ): Drawable {
        val background: GradientDrawable = rounded_outline(
            fill_color      = fill_color,
            radius_px       = radius_px,
            stroke_color    = stroke_color,
            stroke_width_px = stroke_width_px
        )

        val mask: GradientDrawable = rounded_outline(
            fill_color      = Color.WHITE,
            radius_px       = radius_px,
            stroke_color    = Color.TRANSPARENT,
            stroke_width_px = 0
        )

        return RippleDrawable(
            ColorStateList.valueOf(ripple_color),
            background,
            mask
        )
    }
}