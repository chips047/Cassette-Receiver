package com.glyph.receiver

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

class SegmentedSelectorView(
    context:             Context,
    private val items:   List<SelectorOption>,
    font_typeface:       Typeface,
    private val haptics: HapticsController? = null
) : View(context) {

    data class SelectorOption(
        val id:    String,
        val label: String
    )

    // Callbacks Section
    var on_selection_changed: ((index: Int, option: SelectorOption) -> Unit)? = null
    var on_drag_progress:     ((progress: Float) -> Unit)?                    = null
    var on_drag_ended:        ((index: Int) -> Unit)?                         = null

    // Geometry & Flat Paint Section
    private val density: Float          = resources.displayMetrics.density
    private val outer_radius_px: Float  = dp(UiStyles.Radii.selector_dp)
    private val border_width_px: Float  = dp(UiStyles.Metrics.outline_dp)
    private val inner_inset_px: Float   = dp(4.0f)
    private val item_spacing_px: Float  = dp(4.0f)
    private val pill_radius_px: Float   = max(0.0f, outer_radius_px - inner_inset_px)
    private val ratchet_step_px: Float  = dp(11.0f)
    private val edge_rearm_px: Float    = dp(5.0f)

    private val background_paint: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = UiStyles.Colors.black
    }

    private val border_paint: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style       = Paint.Style.STROKE
        color       = UiStyles.Colors.white
        strokeWidth = border_width_px
    }

    private val pill_paint: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = UiStyles.Colors.white
    }

    private val press_paint: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = UiStyles.Colors.press_dark
    }

    private val text_paint: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign     = Paint.Align.CENTER
        typeface      = font_typeface
        letterSpacing = 0.04f
        textSize      = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            12.0f,
            resources.displayMetrics
        )
    }

    private val outer_rect: RectF  = RectF()
    private val border_rect: RectF = RectF()
    private val clip_rect: RectF   = RectF()
    private val clip_path: Path    = Path()
    private val press_rect: RectF  = RectF()
    private val draw_rect: RectF   = RectF()

    // State Section
    private var selected_index: Int     = 0
    private var pressed_index: Int      = -1
    private var has_entrance_run: Boolean = false

    private var is_dragging: Boolean    = false
    private var drag_start_x: Float     = 0.0f
    private var drag_base_left: Float   = 0.0f
    private var last_ratchet_x: Float   = 0.0f
    private var last_drag_x: Float      = 0.0f
    private var edge_contact_side: Int  = 0 // -1 = left wall, 0 = free, 1 = right wall
    private var last_physics_ms: Long   = 0L

    // Current animated properties
    private var indicator_left: Float   = 0.0f
    private var indicator_right: Float  = 0.0f
    private var pill_scale_x: Float     = 1.0f
    private var pill_scale_y: Float     = 1.0f
    private var pill_rotation: Float    = 0.0f
    private var pill_pivot_norm_x: Float = 0.5f

    // Continuous drag targets (interpolated smoothly every frame so wall hit never snaps)
    private var target_scale_x: Float      = 1.0f
    private var target_scale_y: Float      = 1.0f
    private var target_rotation: Float     = 0.0f
    private var target_pivot_norm_x: Float = 0.5f

    private var press_left: Float       = 0.0f
    private var press_right: Float      = 0.0f
    private var press_opacity: Float    = 0.0f

    // Animators Section
    private var slide_animator: ValueAnimator?       = null
    private var scale_x_animator: ValueAnimator?     = null
    private var scale_y_animator: ValueAnimator?     = null
    private var rotation_animator: ValueAnimator?    = null
    private var pivot_animator: ValueAnimator?       = null
    private var press_rect_animator: ValueAnimator?  = null
    private var press_alpha_animator: ValueAnimator? = null

    private val drag_physics_loop: Runnable = object : Runnable {
        override fun run(): Unit {
            if (!is_dragging) {
                return
            }

            val now_ms: Long   = SystemClock.elapsedRealtime()
            val dt_sec: Float  = ((now_ms - last_physics_ms) / 1000.0f).coerceIn(0.001f, 0.05f)
            last_physics_ms    = now_ms

            // Frame-rate independent exponential smoothing (~90ms to settle smoothly)
            val smooth_t: Float = 1.0f - exp(-22.0f * dt_sec)

            pill_scale_x      += (target_scale_x - pill_scale_x) * smooth_t
            pill_scale_y      += (target_scale_y - pill_scale_y) * smooth_t
            pill_rotation     += (target_rotation - pill_rotation) * smooth_t
            pill_pivot_norm_x += (target_pivot_norm_x - pill_pivot_norm_x) * smooth_t

            invalidate()
            postOnAnimation(this)
        }
    }

    init {
        isClickable = true
        isFocusable = true
    }

    // Public API Section
    fun set_selected_id(
        id:       String,
        animated: Boolean = false,
        emit:     Boolean = false
    ): Unit {
        val found_index: Int = items.indexOfFirst { it.id == id }

        if (found_index >= 0) {
            set_selected_index(found_index, animated = animated, emit = emit)
        }
    }

    fun set_selected_index(
        index:    Int,
        animated: Boolean = true,
        emit:     Boolean = false
    ): Unit {
        if (items.isEmpty()) {
            return
        }

        val clamped: Int  = index.coerceIn(0, items.lastIndex)
        val previous: Int = selected_index
        selected_index    = clamped

        if (width > 0 && height > 0) {
            move_indicator(clamped, animated = animated)
        }

        if (emit && clamped != previous) {
            on_selection_changed?.invoke(clamped, items[clamped])
        }
    }

    // Measurement & Sizing Section
    override fun onMeasure(
        width_measure_spec:  Int,
        height_measure_spec: Int
    ): Unit {
        val desired_height: Int  = dp(UiStyles.Metrics.selector_height.toFloat()).toInt()
        val resolved_width: Int  = resolveSize(suggestedMinimumWidth, width_measure_spec)
        val resolved_height: Int = resolveSize(desired_height, height_measure_spec)

        setMeasuredDimension(resolved_width, resolved_height)
    }

    override fun onSizeChanged(
        new_width:  Int,
        new_height: Int,
        old_width:  Int,
        old_height: Int
    ): Unit {
        super.onSizeChanged(new_width, new_height, old_width, old_height)

        val half_border: Float = border_width_px * 0.5f
        outer_rect.set(0.0f, 0.0f, new_width.toFloat(), new_height.toFloat())
        border_rect.set(half_border, half_border, new_width - half_border, new_height - half_border)
        clip_rect.set(
            border_width_px,
            border_width_px,
            new_width - border_width_px,
            new_height - border_width_px
        )

        val clip_radius: Float = max(0.0f, outer_radius_px - border_width_px)
        clip_path.reset()
        clip_path.addRoundRect(clip_rect, clip_radius, clip_radius, Path.Direction.CW)

        val target: RectF = resolve_item_rect(selected_index)

        if (!has_entrance_run && new_width > 0) {
            has_entrance_run = true
            play_entrance_animation(target)
            return
        }

        indicator_left  = target.left
        indicator_right = target.right
    }

    override fun onDetachedFromWindow(): Unit {
        stop_drag_physics()
        cancel_all_animators()
        super.onDetachedFromWindow()
    }

    // Touch Interaction Section
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (items.isEmpty() || !isEnabled) {
            return false
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val touched_index: Int = resolve_index_at(event.x)
                pressed_index          = touched_index
                drag_start_x           = event.x
                last_drag_x            = event.x
                drag_base_left         = indicator_left
                last_ratchet_x         = indicator_left
                is_dragging            = false
                edge_contact_side      = 0

                parent?.requestDisallowInterceptTouchEvent(true)
                animate_press_pill(touched_index, visible = true)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val delta_x: Float = event.x - drag_start_x

                if (!is_dragging && abs(delta_x) > dp(6.0f)) {
                    is_dragging    = true
                    drag_base_left = indicator_left
                    last_ratchet_x = indicator_left
                    drag_start_x   = event.x
                    last_drag_x    = event.x
                    cancel_slide_animators()
                    start_drag_physics()
                    haptics?.play_ratchet_tick(0.35f)
                }

                if (is_dragging) {
                    val move_delta_x: Float = event.x - drag_start_x
                    val frame_speed: Float  = abs(event.x - last_drag_x) / dp(18.0f)
                    last_drag_x             = event.x

                    val pill_width: Float   = resolve_item_rect(selected_index).width()
                    val min_left: Float     = inner_inset_px + border_width_px
                    val max_left: Float     = width - inner_inset_px - border_width_px - pill_width
                    val desired_left: Float = drag_base_left + move_delta_x
                    val clamped_left: Float = desired_left.coerceIn(min_left, max_left)

                    val over_left: Float  = (min_left - desired_left).coerceAtLeast(0.0f)
                    val over_right: Float = (desired_left - max_left).coerceAtLeast(0.0f)

                    when {
                        over_left > 0.0f -> {
                            if (edge_contact_side != -1) {
                                edge_contact_side = -1
                                haptics?.play_edge_impact()
                            }

                            val squash: Float   = (over_left / dp(56.0f)).coerceIn(0.0f, 0.14f)
                            target_scale_x      = 1.0f - squash
                            target_scale_y      = 1.0f + squash * 0.55f
                            target_rotation     = 0.0f
                            target_pivot_norm_x = 0.0f
                        }

                        over_right > 0.0f -> {
                            if (edge_contact_side != 1) {
                                edge_contact_side = 1
                                haptics?.play_edge_impact()
                            }

                            val squash: Float   = (over_right / dp(56.0f)).coerceIn(0.0f, 0.14f)
                            target_scale_x      = 1.0f - squash
                            target_scale_y      = 1.0f + squash * 0.55f
                            target_rotation     = 0.0f
                            target_pivot_norm_x = 1.0f
                        }

                        else -> {
                            if (
                                (edge_contact_side == -1 && clamped_left > min_left + edge_rearm_px) ||
                                (edge_contact_side == 1 && clamped_left < max_left - edge_rearm_px)
                            ) {
                                edge_contact_side = 0
                            }

                            target_scale_x      = 1.04f
                            target_scale_y      = 0.96f
                            target_rotation     = (move_delta_x / max(1.0f, width.toFloat()) * 9.0f).coerceIn(-5.5f, 5.5f)
                            target_pivot_norm_x = 0.5f

                            if (abs(clamped_left - last_ratchet_x) >= ratchet_step_px) {
                                last_ratchet_x = clamped_left
                                haptics?.play_ratchet_tick(frame_speed.coerceIn(0.0f, 1.0f))
                            }
                        }
                    }

                    indicator_left  = clamped_left
                    indicator_right = clamped_left + pill_width

                    val span: Float = max(1.0f, max_left - min_left)
                    val drag_progress: Float = ((clamped_left - min_left) / span) * max(1, items.size - 1).toFloat()
                    on_drag_progress?.invoke(drag_progress.coerceIn(0.0f, items.lastIndex.toFloat()))

                    invalidate()
                    return true
                }

                val hovered_index: Int = resolve_index_at(event.x)

                if (hovered_index != pressed_index) {
                    pressed_index = hovered_index
                    animate_press_pill(hovered_index, visible = true)
                }

                return true
            }

            MotionEvent.ACTION_UP -> {
                val target_index: Int = if (is_dragging) {
                    val center_x: Float = (indicator_left + indicator_right) * 0.5f
                    resolve_index_at(center_x)
                }

                else {
                    resolve_index_at(event.x)
                }

                val was_dragging: Boolean = is_dragging
                is_dragging               = false
                pressed_index             = -1
                edge_contact_side         = 0
                stop_drag_physics()

                animate_press_pill(target_index, visible = false)

                val changed: Boolean = target_index != selected_index

                if (changed) {
                    val span_ratio: Float = if (items.size > 1) {
                        abs(target_index - selected_index).toFloat() / (items.size - 1).toFloat()
                    }

                    else {
                        1.0f
                    }

                    val position_ratio: Float = if (items.size > 1) {
                        target_index.toFloat() / (items.size - 1).toFloat()
                    }

                    else {
                        0.5f
                    }

                    if (!was_dragging) {
                        haptics?.play_selector_switch(position_ratio, span_ratio)
                    }

                    else {
                        haptics?.play_button_tap(0.65f)
                    }

                    selected_index = target_index
                    move_indicator(target_index, animated = true)
                    on_selection_changed?.invoke(target_index, items[target_index])
                }

                else {
                    move_indicator(selected_index, animated = true)

                    if (was_dragging) {
                        on_drag_ended?.invoke(selected_index)
                    }
                }

                performClick()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                val was_dragging: Boolean = is_dragging
                is_dragging               = false
                pressed_index             = -1
                edge_contact_side         = 0
                stop_drag_physics()

                animate_press_pill(selected_index, visible = false)
                move_indicator(selected_index, animated = true)

                if (was_dragging) {
                    on_drag_ended?.invoke(selected_index)
                }

                return true
            }
        }

        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    private fun start_drag_physics(): Unit {
        removeCallbacks(drag_physics_loop)
        last_physics_ms = SystemClock.elapsedRealtime()
        postOnAnimation(drag_physics_loop)
    }

    private fun stop_drag_physics(): Unit {
        removeCallbacks(drag_physics_loop)
    }

    // Animations using exact LoomEasing curves from LoomEngine.py
    private fun play_entrance_animation(target: RectF): Unit {
        cancel_all_animators()

        val start_left: Float  = target.left - width.toFloat()
        val start_right: Float = target.right - width.toFloat()
        indicator_left         = start_left
        indicator_right        = start_right
        pill_pivot_norm_x      = 0.5f

        slide_animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 380L
            addUpdateListener { animator: ValueAnimator ->
                val eased: Float = LoomEasing.a_bit_bouncy(animator.animatedValue as Float)
                indicator_left   = lerp(start_left, target.left, eased)
                indicator_right  = lerp(start_right, target.right, eased)
                invalidate()
            }
            start()
        }

        scale_x_animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 360L
            addUpdateListener { animator: ValueAnimator ->
                val eased: Float = LoomEasing.ease_out_elastic(animator.animatedValue as Float)
                pill_scale_x     = lerp(1.22f, 1.0f, eased)
                invalidate()
            }
            start()
        }

        scale_y_animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 360L
            addUpdateListener { animator: ValueAnimator ->
                val eased: Float = LoomEasing.ease_out_elastic(animator.animatedValue as Float)
                pill_scale_y     = lerp(0.82f, 1.0f, eased)
                invalidate()
            }
            start()
        }

        rotation_animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 400L
            addUpdateListener { animator: ValueAnimator ->
                val eased: Float = LoomEasing.ease_out_elastic(animator.animatedValue as Float)
                pill_rotation    = lerp(-5.0f, 0.0f, eased)
                invalidate()
            }
            start()
        }
    }

    private fun move_indicator(
        index:    Int,
        animated: Boolean
    ): Unit {
        val target: RectF = resolve_item_rect(index)
        cancel_slide_animators()

        if (!animated) {
            indicator_left    = target.left
            indicator_right   = target.right
            pill_scale_x      = 1.0f
            pill_scale_y      = 1.0f
            pill_rotation     = 0.0f
            pill_pivot_norm_x = 0.5f
            invalidate()
            return
        }

        val start_left: Float     = indicator_left
        val start_right: Float    = indicator_right
        val start_scale_x: Float  = pill_scale_x
        val start_scale_y: Float  = pill_scale_y
        val start_rotation: Float = pill_rotation
        val start_pivot_x: Float  = pill_pivot_norm_x

        val current_center: Float = (start_left + start_right) * 0.5f
        val delta_x: Float        = target.centerX() - current_center
        val direction: Float      = if (delta_x >= 0.0f) 1.0f else -1.0f
        val span_ratio: Float     = min(1.0f, abs(delta_x) / max(1.0f, width.toFloat()))
        val tilt_peak: Float      = (2.8f + span_ratio * 6.5f) * direction

        slide_animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 260L
            addUpdateListener { animator: ValueAnimator ->
                val eased: Float = LoomEasing.ease_out_quint(animator.animatedValue as Float)
                indicator_left   = lerp(start_left, target.left, eased)
                indicator_right  = lerp(start_right, target.right, eased)
                invalidate()
            }
            start()
        }

        pivot_animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 200L
            addUpdateListener { animator: ValueAnimator ->
                pill_pivot_norm_x = lerp(start_pivot_x, 0.5f, LoomEasing.ease_out_quint(animator.animatedValue as Float))
            }
            start()
        }

        scale_x_animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 280L
            addUpdateListener { animator: ValueAnimator ->
                val t: Float = LoomEasing.ease_out_cubic(animator.animatedValue as Float)
                pill_scale_x = eval_keyframes(
                    t     = t,
                    stops = floatArrayOf(0.0f, 0.28f, 0.72f, 1.0f),
                    vals  = floatArrayOf(start_scale_x, 1.14f, 0.96f, 1.0f)
                )
                invalidate()
            }
            start()
        }

        scale_y_animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 280L
            addUpdateListener { animator: ValueAnimator ->
                val t: Float = LoomEasing.ease_out_cubic(animator.animatedValue as Float)
                pill_scale_y = eval_keyframes(
                    t     = t,
                    stops = floatArrayOf(0.0f, 0.28f, 0.72f, 1.0f),
                    vals  = floatArrayOf(start_scale_y, 0.88f, 1.04f, 1.0f)
                )
                invalidate()
            }
            start()
        }

        rotation_animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 320L
            addUpdateListener { animator: ValueAnimator ->
                val raw_t: Float = animator.animatedValue as Float
                pill_rotation    = if (raw_t <= 0.25f) {
                    lerp(start_rotation, tilt_peak, LoomEasing.ease_out_quint(raw_t / 0.25f))
                }

                else {
                    lerp(tilt_peak, 0.0f, LoomEasing.ease_out_elastic((raw_t - 0.25f) / 0.75f))
                }
                invalidate()
            }
            start()
        }
    }

    private fun animate_press_pill(
        index:   Int,
        visible: Boolean
    ): Unit {
        val target: RectF = resolve_item_rect(index)

        press_rect_animator?.cancel()
        press_alpha_animator?.cancel()

        if (visible) {
            val start_left: Float  = if (press_opacity <= 0.02f) target.left else press_left
            val start_right: Float = if (press_opacity <= 0.02f) target.right else press_right

            press_rect_animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
                duration = 160L
                addUpdateListener { animator: ValueAnimator ->
                    val t: Float = LoomEasing.ease_out_quint(animator.animatedValue as Float)
                    press_left   = lerp(start_left, target.left, t)
                    press_right  = lerp(start_right, target.right, t)
                    invalidate()
                }
                start()
            }
        }

        val start_alpha: Float  = press_opacity
        val target_alpha: Float = if (visible) 1.0f else 0.0f

        press_alpha_animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 120L
            addUpdateListener { animator: ValueAnimator ->
                press_opacity = lerp(start_alpha, target_alpha, LoomEasing.ease_out_cubic(animator.animatedValue as Float))
                invalidate()
            }
            start()
        }
    }

    private fun cancel_slide_animators(): Unit {
        slide_animator?.cancel()
        scale_x_animator?.cancel()
        scale_y_animator?.cancel()
        rotation_animator?.cancel()
        pivot_animator?.cancel()
    }

    private fun cancel_all_animators(): Unit {
        cancel_slide_animators()
        press_rect_animator?.cancel()
        press_alpha_animator?.cancel()
    }

    // Flat Monochrome Drawing Section
    override fun onDraw(canvas: Canvas): Unit {
        super.onDraw(canvas)

        if (width <= 0 || height <= 0 || items.isEmpty()) {
            return
        }

        canvas.drawRoundRect(outer_rect, outer_radius_px, outer_radius_px, background_paint)

        canvas.save()
        canvas.clipPath(clip_path)

        val top_inset: Float    = inner_inset_px + border_width_px
        val bottom_inset: Float = height - inner_inset_px - border_width_px

        if (press_opacity > 0.01f && press_right > press_left) {
            press_rect.set(press_left, top_inset, press_right, bottom_inset)
            press_paint.alpha = (press_opacity * 255.0f).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(press_rect, pill_radius_px, pill_radius_px, press_paint)
        }

        if (indicator_right > indicator_left) {
            draw_rect.set(indicator_left, top_inset, indicator_right, bottom_inset)

            canvas.save()
            val pivot_x: Float = draw_rect.left + draw_rect.width() * pill_pivot_norm_x
            val pivot_y: Float = draw_rect.centerY()

            if (pill_scale_x != 1.0f || pill_scale_y != 1.0f || abs(pill_rotation) > 0.01f) {
                canvas.translate(pivot_x, pivot_y)
                canvas.rotate(pill_rotation)
                canvas.scale(pill_scale_x, pill_scale_y)
                canvas.translate(-pivot_x, -pivot_y)
            }

            canvas.drawRoundRect(draw_rect, pill_radius_px, pill_radius_px, pill_paint)
            canvas.restore()
        }

        val font_metrics: Paint.FontMetrics = text_paint.fontMetrics
        val baseline_offset: Float          = -(font_metrics.ascent + font_metrics.descent) * 0.5f
        val pill_center_x: Float            = (indicator_left + indicator_right) * 0.5f

        for (index in items.indices) {
            val item_rect: RectF = resolve_item_rect(index)
            val distance: Float  = abs(item_rect.centerX() - pill_center_x)
            val blend: Float     = (1.0f - distance / max(1.0f, item_rect.width() * 0.72f)).coerceIn(0.0f, 1.0f)

            text_paint.color = blend_color(UiStyles.Colors.white, UiStyles.Colors.black, blend)
            canvas.drawText(
                items[index].label,
                item_rect.centerX(),
                item_rect.centerY() + baseline_offset,
                text_paint
            )
        }

        canvas.restore()

        canvas.drawRoundRect(border_rect, outer_radius_px, outer_radius_px, border_paint)
    }

    // Geometry & Math Helpers Section
    private fun resolve_item_rect(index: Int): RectF {
        val count: Int           = max(1, items.size)
        val clamped: Int         = index.coerceIn(0, count - 1)
        val usable_left: Float   = inner_inset_px + border_width_px
        val usable_right: Float  = width - inner_inset_px - border_width_px
        val total_spacing: Float = (count - 1) * item_spacing_px
        val item_width: Float    = max(1.0f, (usable_right - usable_left - total_spacing) / count.toFloat())
        val left: Float          = usable_left + clamped * (item_width + item_spacing_px)
        val top: Float           = inner_inset_px + border_width_px
        val bottom: Float        = height - inner_inset_px - border_width_px

        return RectF(left, top, left + item_width, bottom)
    }

    private fun resolve_index_at(touch_x: Float): Int {
        if (items.isEmpty()) {
            return 0
        }

        var best_index: Int  = 0
        var best_dist: Float = Float.MAX_VALUE

        for (index in items.indices) {
            val dist: Float = abs(touch_x - resolve_item_rect(index).centerX())

            if (dist < best_dist) {
                best_dist  = dist
                best_index = index
            }
        }

        return best_index
    }

    private fun dp(value: Float): Float = value * density

    private fun lerp(
        start: Float,
        end:   Float,
        t:     Float
    ): Float = start + (end - start) * t

    private fun eval_keyframes(
        t:     Float,
        stops: FloatArray,
        vals:  FloatArray
    ): Float {
        if (t <= stops.first()) {
            return vals.first()
        }

        if (t >= stops.last()) {
            return vals.last()
        }

        for (index in 0 until stops.lastIndex) {
            val s0: Float = stops[index]
            val s1: Float = stops[index + 1]

            if (t in s0..s1) {
                val local_t: Float = (t - s0) / max(0.0001f, s1 - s0)
                return lerp(vals[index], vals[index + 1], local_t)
            }
        }

        return vals.last()
    }

    private fun blend_color(
        start_color: Int,
        end_color:   Int,
        ratio:       Float
    ): Int {
        val t: Float = ratio.coerceIn(0.0f, 1.0f)
        val r: Int   = lerp(Color.red(start_color).toFloat(), Color.red(end_color).toFloat(), t).toInt()
        val g: Int   = lerp(Color.green(start_color).toFloat(), Color.green(end_color).toFloat(), t).toInt()
        val b: Int   = lerp(Color.blue(start_color).toFloat(), Color.blue(end_color).toFloat(), t).toInt()
        return Color.rgb(r, g, b)
    }
}