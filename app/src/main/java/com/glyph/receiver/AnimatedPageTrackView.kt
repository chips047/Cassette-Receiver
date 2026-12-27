package com.glyph.receiver

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.view.View
import android.widget.FrameLayout

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class AnimatedPageTrackView(context: Context) : FrameLayout(context) {

    // Properties Section
    private val density: Float           = resources.displayMetrics.density
    private val pages: MutableList<View> = mutableListOf<View>()
    private val track_clip_rect: Rect    = Rect()
    private val edge_fade_px: Float      = 32.0f * density
    private val vertical_pad_px: Float   = 56.0f * density

    private val edge_fade_paint: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }

    private var last_fade_width: Int     = -1
    private var last_edge_alpha: Int     = -1

    private var current_page_index: Int  = 0
    private var current_scroll_x: Float  = 0.0f
    private var page_width_px: Int       = 0
    private var track_height_px: Int     = 0
    private var is_sliding: Boolean      = false
    private var is_dragging: Boolean     = false
    private var slide_animator: ValueAnimator? = null

    init {
        clipChildren  = false
        clipToPadding = false
    }

    // Public API Section
    fun add_page(page_view: View): Unit {
        pages.add(page_view)
        addView(page_view)
        sync_page_visibility()
        requestLayout()
    }

    fun set_drag_progress(progress: Float): Unit {
        if (pages.isEmpty() || page_width_px <= 0) {
            return
        }

        slide_animator?.cancel()
        is_sliding  = false
        is_dragging = true

        val clamped: Float = progress.coerceIn(0.0f, pages.lastIndex.toFloat())
        current_scroll_x   = clamped * page_width_px.toFloat()

        for (page in pages) {
            page.visibility = View.VISIBLE
        }

        update_horizontal_clip()
        position_pages()
        invalidate()
    }

    fun slide_to_index(
        target_index: Int,
        animated:     Boolean = true
    ): Unit {
        if (target_index !in pages.indices) {
            return
        }

        val target_x: Float = (target_index * page_width_px).toFloat()

        if (target_index == current_page_index && !is_dragging && abs(current_scroll_x - target_x) < 0.5f) {
            return
        }

        current_page_index = target_index
        is_dragging        = false

        slide_animator?.cancel()

        if (!animated || page_width_px <= 0 || !isLaidOut || abs(current_scroll_x - target_x) < 0.5f) {
            current_scroll_x = target_x
            is_sliding       = false
            clipBounds       = null
            position_pages()
            sync_page_visibility()
            invalidate()
            return
        }

        is_sliding = true

        for (page in pages) {
            page.visibility = View.VISIBLE
        }

        update_horizontal_clip()

        val start_x: Float = current_scroll_x

        slide_animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 250L
            addUpdateListener { animator: ValueAnimator ->
                val eased: Float = LoomEasing.ease_out_quint(animator.animatedValue as Float)
                current_scroll_x = start_x + (target_x - start_x) * eased
                position_pages()
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator): Unit {
                    current_scroll_x = target_x
                    is_sliding       = false
                    clipBounds       = null
                    position_pages()
                    sync_page_visibility()
                    invalidate()
                }
            })
            start()
        }
    }

    override fun dispatchDraw(canvas: Canvas): Unit {
        val fade_strength: Float = resolve_edge_fade_strength()

        if (fade_strength <= 0.01f || width <= 0 || height <= 0) {
            super.dispatchDraw(canvas)
            return
        }

        val layer_id: Int = canvas.saveLayer(
            0.0f,
            -vertical_pad_px,
            width.toFloat(),
            height + vertical_pad_px,
            null
        )

        super.dispatchDraw(canvas)

        val edge_alpha: Int = ((1.0f - fade_strength) * 255.0f).toInt().coerceIn(0, 255)
        ensure_fade_shader(width, edge_alpha)

        canvas.drawRect(
            0.0f,
            -vertical_pad_px,
            width.toFloat(),
            height + vertical_pad_px,
            edge_fade_paint
        )

        canvas.restoreToCount(layer_id)
    }

    override fun onMeasure(
        width_measure_spec:  Int,
        height_measure_spec: Int
    ): Unit {
        val available_width: Int = MeasureSpec.getSize(width_measure_spec)
        page_width_px            = available_width

        val child_width_spec: Int  = MeasureSpec.makeMeasureSpec(available_width, MeasureSpec.EXACTLY)
        val child_height_spec: Int = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        var max_height: Int        = 0

        for (page in pages) {
            page.measure(child_width_spec, child_height_spec)
            max_height = max(max_height, page.measuredHeight)
        }

        track_height_px = max_height
        setMeasuredDimension(available_width, max_height)
    }

    override fun onLayout(
        changed: Boolean,
        left:    Int,
        top:     Int,
        right:   Int,
        bottom:  Int
    ): Unit {
        page_width_px = right - left

        if (!is_sliding && !is_dragging) {
            current_scroll_x = (current_page_index * page_width_px).toFloat()
        }

        for (page in pages) {
            page.layout(0, 0, page_width_px, page.measuredHeight.coerceAtLeast(track_height_px))
        }

        position_pages()

        if (is_sliding || is_dragging) {
            update_horizontal_clip()
        }

        else {
            clipBounds = null
        }
    }

    override fun onDetachedFromWindow(): Unit {
        slide_animator?.cancel()
        super.onDetachedFromWindow()
    }

    // Internal Section
    private fun resolve_edge_fade_strength(): Float {
        if ((!is_sliding && !is_dragging) || page_width_px <= 0) {
            return 0.0f
        }

        val page_position: Float = current_scroll_x / page_width_px.toFloat()
        val nearest_dist: Float  = abs(page_position - page_position.roundToInt().toFloat())

        // Fade activates immediately as content starts crossing the viewport boundary
        return (nearest_dist / 0.07f).coerceIn(0.0f, 1.0f)
    }

    private fun ensure_fade_shader(
        view_width: Int,
        edge_alpha: Int
    ): Unit {
        if (view_width == last_fade_width && edge_alpha == last_edge_alpha) {
            return
        }

        last_fade_width = view_width
        last_edge_alpha = edge_alpha

        val stop_ratio: Float = (edge_fade_px / max(1.0f, view_width.toFloat())).coerceIn(0.02f, 0.25f)
        val edge_color: Int   = Color.argb(edge_alpha, 255, 255, 255)
        val solid_color: Int  = Color.WHITE

        edge_fade_paint.shader = LinearGradient(
            0.0f, 0.0f,
            view_width.toFloat(), 0.0f,
            intArrayOf(edge_color, solid_color, solid_color, edge_color),
            floatArrayOf(0.0f, stop_ratio, 1.0f - stop_ratio, 1.0f),
            Shader.TileMode.CLAMP
        )
    }

    private fun position_pages(): Unit {
        val scroll_px: Int = current_scroll_x.roundToInt()

        for (index in pages.indices) {
            pages[index].translationX = (index * page_width_px - scroll_px).toFloat()
        }
    }

    private fun sync_page_visibility(): Unit {
        for (index in pages.indices) {
            pages[index].visibility = if (index == current_page_index) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun update_horizontal_clip(): Unit {
        val pad: Int = vertical_pad_px.toInt()
        track_clip_rect.set(0, -pad, width, height + pad)
        clipBounds = track_clip_rect
    }
}