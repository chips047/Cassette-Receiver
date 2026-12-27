package com.glyph.receiver

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Outline
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : Activity() {

    private data class PreviewModelOption(
        val label:     String,
        val device_id: String?
    )

    // Properties Section
    private val activity_job: Job              = Job()
    private val activity_scope: CoroutineScope = CoroutineScope(Dispatchers.Main + activity_job)
    private val ui_handler: Handler            = Handler(Looper.getMainLooper())

    private var state_collector_job:      Job?    = null
    private var preview_collector_job:    Job?    = null
    private var current_mode:             String  = "wireless"
    private var last_connection_status:   MainService.ConnectionStatus? = null
    private var last_status_text:         String  = ""
    private var last_status_color:        Int     = UiStyles.Colors.searching_gray

    private var preview_panel_visible:    Boolean = false
    private var selected_preview_model:   String? = null
    private var secret_tap_count:         Int     = 0
    private var last_secret_tap_ms:       Long    = 0L

    private val secret_unlock_tap_target: Int     = 7
    private val secret_tap_window_ms:     Long    = 1500L

    private val preview_model_options: List<PreviewModelOption> = listOf(
        PreviewModelOption("AUTO", null),
        PreviewModelOption("1",    "20111"),
        PreviewModelOption("2",    "22111"),
        PreviewModelOption("2a",   "23111"),
        PreviewModelOption("3a",   "24111"),
        PreviewModelOption("3",    "23112"),
        PreviewModelOption("4a",   "25111"),
        PreviewModelOption("4b",   "25131"),
        PreviewModelOption("4ap",  "25111p")
    )

    private val model_buttons: MutableMap<String?, TextView> = mutableMapOf<String?, TextView>()

    private lateinit var haptics:                 HapticsController
    private lateinit var wave_controller:         WaveEffectController
    private lateinit var effect_root_container:   FrameLayout
    private lateinit var badge_layout:            LinearLayout
    private lateinit var indicator_dot:           View
    private lateinit var status_text_view:        TextView
    private lateinit var mode_selector:           SegmentedSelectorView
    private lateinit var page_track:              AnimatedPageTrackView
    private lateinit var ip_tilt_card:            TiltCardLayout

    private lateinit var preview_panel_container: LinearLayout
    private lateinit var preview_info_label:      TextView
    private lateinit var glyph_preview_view:      GlyphPreviewView

    private var status_transition_animator: ValueAnimator? = null
    private var dot_color_animator: ValueAnimator?         = null

    // Lifecycle Section
    override fun onCreate(saved_instance_state: Bundle?): Unit {
        super.onCreate(saved_instance_state)

        start_receiver_service()
        request_battery_optimization_exemption()

        haptics = HapticsController(this)

        val primary_typeface:   Typeface = load_typeface_safely("fonts/ndot.otf", Typeface.MONOSPACE)
        val secondary_typeface: Typeface = load_typeface_safely("fonts/ntype.otf", Typeface.DEFAULT)

        effect_root_container = FrameLayout(this).apply {
            setBackgroundColor(UiStyles.Colors.black)
            clipChildren  = false
            clipToPadding = false
            layoutParams  = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val scroll_view: ScrollView = ScrollView(this).apply {
            isFillViewport             = true
            isVerticalScrollBarEnabled = false
            clipChildren               = false
            clipToPadding              = false
            setBackgroundColor(UiStyles.Colors.black)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val root_layout: LinearLayout = create_root_layout()

        scroll_view.setOnApplyWindowInsetsListener { view: View, insets: WindowInsets ->
            val system_bars = insets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())

            view.setPadding(
                density_pixels(22),
                system_bars.top + density_pixels(22),
                density_pixels(22),
                system_bars.bottom + density_pixels(30)
            )

            insets
        }

        // Plain status row (no pill background or border)
        badge_layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity     = Gravity.CENTER_VERTICAL

            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = density_pixels(22)
            }
        }

        indicator_dot = create_indicator_dot(
            color_value         = UiStyles.Colors.searching_gray,
            size_pixels         = density_pixels(8),
            right_margin_pixels = density_pixels(10)
        )

        status_text_view = create_text_view(
            text_content         = "WAITING FOR CASSETTE",
            color_value          = UiStyles.Colors.searching_gray,
            size_sp              = 12.0f,
            font_typeface        = primary_typeface,
            letter_spacing_value = 0.08f,
            width_specification  = ViewGroup.LayoutParams.WRAP_CONTENT
        )

        last_status_text  = "WAITING FOR CASSETTE"
        last_status_color = UiStyles.Colors.searching_gray

        badge_layout.addView(indicator_dot)
        badge_layout.addView(status_text_view)

        val title_text_view: TextView = create_text_view(
            text_content         = "Cassette\nReceiver",
            color_value          = UiStyles.Colors.white,
            size_sp              = 36.0f,
            font_typeface        = primary_typeface,
            letter_spacing_value = 0.02f,
            bottom_margin_pixels = density_pixels(24)
        ).apply {
            setOnClickListener {
                handle_secret_title_tap()
            }
        }

        mode_selector = SegmentedSelectorView(
            context       = this,
            items         = listOf(
                SegmentedSelectorView.SelectorOption("wireless", "Wireless"),
                SegmentedSelectorView.SelectorOption("cable",    "Cable")
            ),
            font_typeface = primary_typeface,
            haptics       = haptics
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = density_pixels(22)
            }

            on_selection_changed = { _, option ->
                switch_mode(option.id, animated = true)
            }

            on_drag_progress = { progress: Float ->
                page_track.set_drag_progress(progress)

                if (::ip_tilt_card.isInitialized && progress < 0.99f) {
                    ip_tilt_card.resume_tilt()
                }
            }

            on_drag_ended = { index: Int ->
                page_track.slide_to_index(index, animated = true)
            }
        }

        val divider_view: View = create_divider_view(
            color_value          = UiStyles.Colors.divider,
            height_pixels        = density_pixels(1),
            bottom_margin_pixels = density_pixels(22)
        )

        // Horizontal sliding track matching SettingsWindow.py AnimatedPageTrack
        page_track = AnimatedPageTrackView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val wireless_page: LinearLayout = build_wireless_page(primary_typeface, secondary_typeface)
        val cable_page: LinearLayout    = build_cable_page(secondary_typeface)

        page_track.add_page(wireless_page)
        page_track.add_page(cable_page)

        preview_panel_container = build_hidden_preview_panel(primary_typeface)

        root_layout.addView(badge_layout)
        root_layout.addView(title_text_view)
        root_layout.addView(mode_selector)
        root_layout.addView(divider_view)
        root_layout.addView(page_track)
        root_layout.addView(preview_panel_container)

        scroll_view.addView(root_layout)
        effect_root_container.addView(scroll_view)
        setContentView(effect_root_container)

        wave_controller = WaveEffectController(effect_root_container)

        configure_window_appearance()

        val preferences: SharedPreferences = getSharedPreferences("receiver_preferences", Context.MODE_PRIVATE)
        current_mode                       = preferences.getString("mode", "wireless") ?: "wireless"

        mode_selector.set_selected_id(current_mode, animated = false, emit = false)
        switch_mode(current_mode, animated = false)

        observe_service_state()
    }

    override fun onResume(): Unit {
        super.onResume()

        if (current_mode == "wireless" && ::ip_tilt_card.isInitialized) {
            ip_tilt_card.resume_tilt()
        }
    }

    override fun onPause(): Unit {
        if (::ip_tilt_card.isInitialized) {
            ip_tilt_card.pause_tilt()
        }

        super.onPause()
    }

    override fun onDestroy(): Unit {
        state_collector_job?.cancel()
        state_collector_job = null

        preview_collector_job?.cancel()
        preview_collector_job = null

        status_transition_animator?.cancel()
        dot_color_animator?.cancel()
        ui_handler.removeCallbacksAndMessages(null)

        if (::wave_controller.isInitialized) {
            wave_controller.cancel()
        }

        if (preview_panel_visible) {
            MainService.set_preview_enabled(false)
            MainService.set_preview_override_device(null)
        }

        activity_job.cancel()

        super.onDestroy()
    }

    // Hidden Preview Panel Section
    private fun handle_secret_title_tap(): Unit {
        val now_ms: Long = SystemClock.elapsedRealtime()

        if (now_ms - last_secret_tap_ms > secret_tap_window_ms) {
            secret_tap_count = 0
        }

        last_secret_tap_ms  = now_ms
        secret_tap_count   += 1

        haptics.play_secret_tap(secret_tap_count, secret_unlock_tap_target)

        if (secret_tap_count < secret_unlock_tap_target) {
            return
        }

        secret_tap_count = 0
        set_preview_panel_visible(!preview_panel_visible)
    }

    private fun set_preview_panel_visible(visible: Boolean): Unit {
        preview_panel_visible = visible

        if (visible) {
            preview_panel_container.visibility   = View.VISIBLE
            preview_panel_container.alpha        = 0.0f
            preview_panel_container.translationY = density_pixels_float(10.0f)

            ValueAnimator.ofFloat(0.0f, 1.0f).apply {
                duration = 230L
                addUpdateListener { animator: ValueAnimator ->
                    val eased: Float = LoomEasing.ease_out_quint(animator.animatedValue as Float)
                    preview_panel_container.alpha        = eased
                    preview_panel_container.translationY = density_pixels_float(10.0f) * (1.0f - eased)
                }
                start()
            }

            selected_preview_model = null
            update_model_buttons_appearance()
            glyph_preview_view.set_model_only(MainService.get_effective_device_identifier())
            MainService.set_preview_enabled(true)
            observe_preview_frames()
            return
        }

        preview_collector_job?.cancel()
        preview_collector_job = null

        preview_panel_container.animate()
            .alpha(0.0f)
            .translationY(density_pixels_float(8.0f))
            .setDuration(160L)
            .withEndAction {
                preview_panel_container.visibility   = View.GONE
                preview_panel_container.translationY = 0.0f
            }
            .start()

        MainService.set_preview_enabled(false)
        MainService.set_preview_override_device(null)
        selected_preview_model = null
        update_model_buttons_appearance()
    }

    private fun build_hidden_preview_panel(primary_typeface: Typeface): LinearLayout {
        val outline_px: Int = density_pixels_float(UiStyles.Metrics.outline_dp).toInt().coerceAtLeast(1)

        val container: LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility  = View.GONE
            background  = UiStyles.rounded_outline(
                fill_color      = UiStyles.Colors.black,
                radius_px       = density_pixels_float(UiStyles.Radii.large_card_dp),
                stroke_color    = UiStyles.Colors.white,
                stroke_width_px = outline_px
            )

            setPadding(
                density_pixels(16),
                density_pixels(16),
                density_pixels(16),
                density_pixels(16)
            )

            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = density_pixels(22)
            }
        }

        val header_row: LinearLayout = LinearLayout(this).apply {
            orientation  = LinearLayout.HORIZONTAL
            gravity      = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = density_pixels(10)
            }
        }

        val header_title: TextView = create_text_view(
            text_content         = "LIVE PREVIEW",
            color_value          = UiStyles.Colors.white,
            size_sp              = 11.0f,
            font_typeface        = primary_typeface,
            letter_spacing_value = 0.08f,
            width_specification  = 0
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f)
        }

        val hide_button: TextView = create_compact_button("HIDE", primary_typeface) {
            haptics.play_button_tap(0.45f)
            set_preview_panel_visible(false)
        }

        header_row.addView(header_title)
        header_row.addView(hide_button)

        preview_info_label = create_text_view(
            text_content         = "DEV: AUTO  |  ACTIVE: 0  |  STATE: CLOSED",
            color_value          = UiStyles.Colors.white,
            size_sp              = 10.0f,
            font_typeface        = primary_typeface,
            letter_spacing_value = 0.04f,
            bottom_margin_pixels = density_pixels(12)
        )

        val model_scroll: HorizontalScrollView = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = density_pixels(12)
            }
        }

        val model_row: LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        for (option in preview_model_options) {
            val button: TextView = create_compact_button(option.label, primary_typeface) {
                haptics.play_button_tap(0.48f)
                selected_preview_model = option.device_id
                update_model_buttons_appearance()
                MainService.set_preview_override_device(option.device_id)
                glyph_preview_view.set_model_only(option.device_id ?: MainService.get_effective_device_identifier())
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    rightMargin = density_pixels(6)
                }
            }

            model_buttons[option.device_id] = button
            model_row.addView(button)
        }

        model_scroll.addView(model_row)

        val preview_radius_px: Float = density_pixels_float(UiStyles.Radii.preview_dp)
        glyph_preview_view = GlyphPreviewView(this).apply {
            background = UiStyles.rounded_outline(
                fill_color      = UiStyles.Colors.black,
                radius_px       = preview_radius_px,
                stroke_color    = UiStyles.Colors.white,
                stroke_width_px = outline_px
            )
            clipToOutline   = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(
                    view:    View,
                    outline: Outline
                ): Unit {
                    outline.setRoundRect(0, 0, view.width, view.height, preview_radius_px)
                }
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                density_pixels(280)
            ).apply {
                bottomMargin = density_pixels(12)
            }
        }

        val actions_row: LinearLayout = LinearLayout(this).apply {
            orientation  = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val connect_button: TextView = create_compact_button("CONNECT", primary_typeface) {
            trigger_connect_feedback(is_cable = current_mode == "cable")
            MainService.trigger_preview_connect()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f).apply {
                rightMargin = density_pixels(6)
            }
        }

        val disconnect_button: TextView = create_compact_button("DISCONNECT", primary_typeface) {
            trigger_disconnect_feedback()
            MainService.trigger_preview_disconnect()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f).apply {
                rightMargin = density_pixels(6)
            }
        }

        val pulse_button: TextView = create_compact_button("PULSE A", primary_typeface) {
            haptics.play_button_tap(0.65f)
            MainService.trigger_preview_pulse_a()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f)
        }

        actions_row.addView(connect_button)
        actions_row.addView(disconnect_button)
        actions_row.addView(pulse_button)

        container.addView(header_row)
        container.addView(preview_info_label)
        container.addView(model_scroll)
        container.addView(glyph_preview_view)
        container.addView(actions_row)

        update_model_buttons_appearance()

        return container
    }

    private fun create_compact_button(
        label:         String,
        font_typeface: Typeface,
        click_action:  () -> Unit
    ): TextView {
        return TextView(this).apply {
            text        = label
            typeface    = font_typeface
            gravity     = Gravity.CENTER
            isClickable = true
            isFocusable = true

            setTextColor(UiStyles.Colors.white)
            background = UiStyles.rounded_ripple_button(
                fill_color      = UiStyles.Colors.black,
                radius_px       = density_pixels_float(UiStyles.Radii.small_button_dp),
                stroke_color    = UiStyles.Colors.white,
                stroke_width_px = density_pixels(1),
                ripple_color    = UiStyles.Colors.ripple_white
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.0f)
            setPadding(
                density_pixels(12),
                density_pixels(9),
                density_pixels(12),
                density_pixels(9)
            )
            setOnClickListener {
                click_action()
            }
        }
    }

    private fun update_model_buttons_appearance(): Unit {
        val radius_px: Float = density_pixels_float(UiStyles.Radii.small_button_dp)
        val outline_px: Int  = density_pixels(1)

        for ((device_id, button) in model_buttons) {
            val is_selected: Boolean = device_id == selected_preview_model

            if (is_selected) {
                button.background = UiStyles.rounded_ripple_button(
                    fill_color      = UiStyles.Colors.white,
                    radius_px       = radius_px,
                    stroke_color    = UiStyles.Colors.white,
                    stroke_width_px = outline_px,
                    ripple_color    = UiStyles.Colors.ripple_black
                )
                button.setTextColor(UiStyles.Colors.black)
            }

            else {
                button.background = UiStyles.rounded_ripple_button(
                    fill_color      = UiStyles.Colors.black,
                    radius_px       = radius_px,
                    stroke_color    = UiStyles.Colors.white,
                    stroke_width_px = outline_px,
                    ripple_color    = UiStyles.Colors.ripple_white
                )
                button.setTextColor(UiStyles.Colors.white)
            }
        }
    }

    private fun observe_preview_frames(): Unit {
        preview_collector_job?.cancel()

        preview_collector_job = activity_scope.launch {
            MainService.preview_frame.collectLatest { frame: MainService.PreviewFrameState? ->
                if (!preview_panel_visible) {
                    return@collectLatest
                }

                if (frame == null) {
                    glyph_preview_view.set_model_only(selected_preview_model ?: MainService.get_effective_device_identifier())
                    return@collectLatest
                }

                glyph_preview_view.update_preview_state(
                    device_identifier = frame.device_identifier,
                    channels          = frame.channels,
                    max_brightness    = frame.maximum_brightness
                )

                val state_text: String = if (frame.is_matrix) {
                    if (frame.is_matrix_open) "OPEN" else "CLOSED"
                }

                else {
                    if (frame.channels.isNotEmpty()) "ON" else "OFF"
                }

                val mode_suffix: String = if (selected_preview_model != null) " (SIM)" else ""
                preview_info_label.text = "DEV: ${frame.device_identifier}$mode_suffix  |  ACTIVE: ${frame.channels.size}  |  MAX: ${frame.maximum_brightness}  |  $state_text"
            }
        }
    }

    // Battery Optimization Section
    private fun request_battery_optimization_exemption(): Unit {
        val power_manager: PowerManager = getSystemService(Context.POWER_SERVICE) as PowerManager

        if (power_manager.isIgnoringBatteryOptimizations(packageName)) {
            return
        }

        try {
            val intent: Intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }

            startActivity(intent)
        }

        catch (exception: Exception) {
            val fallback_intent: Intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            startActivity(fallback_intent)
        }
    }

    // State Observation Section
    private fun observe_service_state(): Unit {
        state_collector_job = activity_scope.launch {
            MainService.connection_state.collectLatest { status: MainService.ConnectionStatus ->
                val endpoint: String?     = MainService.client_endpoint.value
                val previous_status       = last_connection_status
                last_connection_status    = status

                val is_connected: Boolean = status == MainService.ConnectionStatus.CONNECTED
                val target_color: Int     = if (is_connected) UiStyles.Colors.connected_red else UiStyles.Colors.searching_gray
                val target_text: String   = if (is_connected) {
                    if (endpoint != null) "Connected ($endpoint)" else "Connected to Cassette"
                }

                else {
                    "Waiting"
                }

                animate_indicator_color(target_color)
                animate_status_blur_transition(target_text, target_color)

                if (previous_status != null && previous_status != status) {
                    if (is_connected) {
                        trigger_connect_feedback(is_cable_connection(endpoint))
                    }

                    else {
                        trigger_disconnect_feedback()
                    }
                }
            }
        }
    }

    private fun is_cable_connection(endpoint: String?): Boolean {
        if (endpoint == null) {
            return current_mode == "cable"
        }

        val normalized: String = endpoint.lowercase()

        return normalized.contains("127.0.0.1") ||
                normalized.contains("localhost") ||
                normalized.contains("::1") ||
                normalized.contains("usb") ||
                normalized.contains("adb") ||
                normalized.contains("cable")
    }

    private fun trigger_connect_feedback(is_cable: Boolean): Unit {
        if (is_cable) {
            haptics.play_cable_connect_wave()
            wave_controller.play_cable_connect_wave()
            return
        }

        val (origin_x, origin_y) = resolve_wireless_wave_origin()
        haptics.play_wireless_connect_wave()
        wave_controller.play_wireless_connect_wave(origin_x, origin_y)
    }

    private fun trigger_disconnect_feedback(): Unit {
        haptics.play_disconnect()
        wave_controller.play_disconnect_settle()
    }

    private fun resolve_wireless_wave_origin(): Pair<Float, Float> {
        val anchor: View = if (current_mode == "wireless" && ::ip_tilt_card.isInitialized && ip_tilt_card.isAttachedToWindow && ip_tilt_card.width > 0) {
            ip_tilt_card
        }

        else {
            badge_layout
        }

        val root_loc: IntArray   = IntArray(2)
        val anchor_loc: IntArray = IntArray(2)
        effect_root_container.getLocationInWindow(root_loc)
        anchor.getLocationInWindow(anchor_loc)

        val origin_x: Float = (anchor_loc[0] - root_loc[0]) + anchor.width * 0.5f
        val origin_y: Float = (anchor_loc[1] - root_loc[1]) + anchor.height * 0.5f

        return origin_x to origin_y
    }

    // iOS-Style Status Blur + Fade Section (snappy LoomEasing timing)
    private fun animate_status_blur_transition(
        new_text:  String,
        new_color: Int
    ): Unit {
        if (new_text == last_status_text && new_color == last_status_color) {
            return
        }

        last_status_text  = new_text
        last_status_color = new_color

        status_transition_animator?.cancel()

        val max_blur_px: Float = density_pixels_float(8.5f)
        val shift_px: Float    = density_pixels_float(4.0f)

        val fade_out: ValueAnimator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 110L
            addUpdateListener { animator: ValueAnimator ->
                val t: Float = LoomEasing.ease_out_cubic(animator.animatedValue as Float)
                status_text_view.alpha        = 1.0f - t
                status_text_view.scaleX       = 1.0f - t * 0.04f
                status_text_view.scaleY       = 1.0f - t * 0.04f
                status_text_view.translationY = -shift_px * t
                apply_blur_effect(status_text_view, max_blur_px * t)
            }
        }

        val fade_in: ValueAnimator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 185L
            addUpdateListener { animator: ValueAnimator ->
                val t: Float = LoomEasing.ease_out_quint(animator.animatedValue as Float)
                status_text_view.alpha        = t
                status_text_view.scaleX       = 1.03f - t * 0.03f
                status_text_view.scaleY       = 1.03f - t * 0.03f
                status_text_view.translationY = shift_px * (1.0f - t)
                apply_blur_effect(status_text_view, max_blur_px * (1.0f - t))
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator): Unit {
                    status_text_view.alpha        = 1.0f
                    status_text_view.scaleX       = 1.0f
                    status_text_view.scaleY       = 1.0f
                    status_text_view.translationY = 0.0f
                    status_text_view.setRenderEffect(null)
                }
            })
        }

        fade_out.addListener(object : AnimatorListenerAdapter() {
            private var was_cancelled: Boolean = false

            override fun onAnimationCancel(animation: Animator): Unit {
                was_cancelled = true
            }

            override fun onAnimationEnd(animation: Animator): Unit {
                if (was_cancelled) {
                    return
                }

                status_text_view.text = new_text
                status_text_view.setTextColor(new_color)
                status_transition_animator = fade_in
                fade_in.start()
            }
        })

        status_transition_animator = fade_out
        fade_out.start()
    }

    private fun animate_indicator_color(target_color: Int): Unit {
        dot_color_animator?.cancel()

        val dot_background: GradientDrawable? = indicator_dot.background as? GradientDrawable
        val start_color: Int                  = dot_background?.color?.defaultColor ?: UiStyles.Colors.searching_gray
        val evaluator: ArgbEvaluator          = ArgbEvaluator()

        dot_color_animator = ValueAnimator.ofFloat(0.0f, 1.0f).apply {
            duration = 220L
            addUpdateListener { animator: ValueAnimator ->
                val t: Float = LoomEasing.ease_out_cubic(animator.animatedValue as Float)
                dot_background?.setColor(evaluator.evaluate(t, start_color, target_color) as Int)
            }
            start()
        }
    }

    private fun apply_blur_effect(
        view:      View,
        radius_px: Float
    ): Unit {
        if (radius_px <= 0.12f) {
            view.setRenderEffect(null)
            return
        }

        view.setRenderEffect(RenderEffect.createBlurEffect(radius_px, radius_px, Shader.TileMode.DECAL))
    }

    // Mode Switcher & Pages Section
    private fun switch_mode(
        mode:     String,
        animated: Boolean
    ): Unit {
        current_mode = mode

        val preferences: SharedPreferences = getSharedPreferences("receiver_preferences", Context.MODE_PRIVATE)
        preferences.edit().putString("mode", mode).apply()

        val target_index: Int = if (mode == "wireless") 0 else 1
        page_track.slide_to_index(target_index, animated = animated)

        if (::ip_tilt_card.isInitialized) {
            if (mode == "wireless") {
                ip_tilt_card.resume_tilt()
            }

            else {
                ip_tilt_card.pause_tilt()
            }
        }
    }

    private fun build_wireless_page(
        primary_typeface:   Typeface,
        secondary_typeface: Typeface
    ): LinearLayout {
        val page: LinearLayout = LinearLayout(this).apply {
            orientation   = LinearLayout.VERTICAL
            clipChildren  = false
            clipToPadding = false
            // Small padding gives 3D-tilted card room to rotate without touching page edges
            setPadding(
                density_pixels(2),
                density_pixels(4),
                density_pixels(2),
                density_pixels(4)
            )
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val ip_address_value: String? = resolve_wifi_ip_address()

        ip_tilt_card = TiltCardLayout(this).apply {
            isClickable = ip_address_value != null
            isFocusable = ip_address_value != null

            setPadding(
                density_pixels(20),
                density_pixels(18),
                density_pixels(20),
                density_pixels(18)
            )

            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = density_pixels(18)
            }

            if (ip_address_value != null) {
                setOnClickListener {
                    copy_ip_to_clipboard(ip_address_value)
                }
            }
        }

        val ip_label_row: LinearLayout = LinearLayout(this).apply {
            orientation  = LinearLayout.HORIZONTAL
            gravity      = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = density_pixels(6)
            }
        }

        val ip_label_view: TextView = create_text_view(
            text_content         = "LOCAL IP ADDRESS",
            color_value          = UiStyles.Colors.white,
            size_sp              = 10.5f,
            font_typeface        = primary_typeface,
            letter_spacing_value = 0.08f,
            width_specification  = 0
        ).apply {
            alpha        = 0.72f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f)
        }

        val copy_hint_view: TextView = create_text_view(
            text_content         = if (ip_address_value != null) "TAP TO COPY" else "OFFLINE",
            color_value          = UiStyles.Colors.white,
            size_sp              = 9.5f,
            font_typeface        = primary_typeface,
            letter_spacing_value = 0.06f,
            width_specification  = ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            alpha = 0.45f
        }

        ip_label_row.addView(ip_label_view)
        ip_label_row.addView(copy_hint_view)

        val ip_value_view: TextView = create_text_view(
            text_content         = ip_address_value ?: "Wi-Fi not connected",
            color_value          = UiStyles.Colors.white,
            size_sp              = 22.0f,
            font_typeface        = primary_typeface,
            letter_spacing_value = 0.04f
        )

        ip_tilt_card.addView(ip_label_row)
        ip_tilt_card.addView(ip_value_view)

        val wireless_instructions: String = """
            - Keep phone and PC on the same Wi-Fi network.
            - Cassette on your PC will automatically detect this device.
            - You can lock your phone.
            - If your Wi-Fi is slow, use cable instead.
        """.trimIndent()

        val instructions_card: LinearLayout = create_outlined_info_card(
            content_text       = wireless_instructions,
            secondary_typeface = secondary_typeface
        )

        page.addView(ip_tilt_card)
        page.addView(instructions_card)

        return page
    }

    private fun build_cable_page(secondary_typeface: Typeface): LinearLayout {
        val page: LinearLayout = LinearLayout(this).apply {
            orientation   = LinearLayout.VERTICAL
            clipChildren  = false
            clipToPadding = false
            setPadding(
                density_pixels(2),
                density_pixels(4),
                density_pixels(2),
                density_pixels(4)
            )
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val cable_instructions: String = """
            1. Go to Settings -> About phone.
            2. Tap "Build number" 7 times to enable Developer options.
            3. Open System -> Developer options and enable "USB debugging".
            4. Connect your phone to your PC using a USB cable.
            5. In the pop-up on your phone, enable "Always allow from this computer" and then click "Allow".
            6. Cassette will connect via ADB automatically.
        """.trimIndent()

        val instructions_card: LinearLayout = create_outlined_info_card(
            content_text       = cable_instructions,
            secondary_typeface = secondary_typeface
        )

        page.addView(instructions_card)

        return page
    }

    private fun create_outlined_info_card(
        content_text:       String,
        secondary_typeface: Typeface
    ): LinearLayout {
        val card: LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background  = UiStyles.rounded_outline(
                fill_color      = UiStyles.Colors.black,
                radius_px       = density_pixels_float(UiStyles.Radii.card_dp),
                stroke_color    = UiStyles.Colors.white,
                stroke_width_px = density_pixels_float(UiStyles.Metrics.outline_dp).toInt().coerceAtLeast(1)
            )
            setPadding(
                density_pixels(18),
                density_pixels(16),
                density_pixels(18),
                density_pixels(16)
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val guide_view: TextView = create_text_view(
            text_content        = content_text,
            color_value         = UiStyles.Colors.white,
            size_sp             = 14.0f,
            font_typeface       = secondary_typeface,
            line_spacing_pixels = density_pixels(6).toFloat()
        )

        card.addView(guide_view)
        return card
    }

    private fun copy_ip_to_clipboard(ip_address: String): Unit {
        val clipboard: ClipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Cassette IP", ip_address))
        haptics.play_copy_success()

        val restore_text: String = last_status_text
        val restore_color: Int   = last_status_color

        animate_status_blur_transition("IP COPIED TO CLIPBOARD", UiStyles.Colors.white)

        ui_handler.removeCallbacksAndMessages("copy_restore")
        ui_handler.postDelayed(
            {
                if (!isFinishing && !isDestroyed) {
                    animate_status_blur_transition(restore_text, restore_color)
                }
            },
            "copy_restore",
            1200L
        )
    }

    // Network Information Section
    private fun resolve_wifi_ip_address(): String? {
        val connectivity_manager: ConnectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val active_network                            = connectivity_manager.activeNetwork ?: return null
        val capabilities                              = connectivity_manager.getNetworkCapabilities(active_network) ?: return null

        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return null
        }

        val interfaces = NetworkInterface.getNetworkInterfaces()

        for (network_interface in interfaces) {
            val interface_name: String = network_interface.name

            if (!interface_name.contains("wlan") && !interface_name.contains("ap")) {
                continue
            }

            for (address in network_interface.inetAddresses) {
                if (!address.isLoopbackAddress && address is Inet4Address) {
                    return address.hostAddress
                }
            }
        }

        return null
    }

    // Window Section
    private fun configure_window_appearance(): Unit {
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)

        window.statusBarColor     = UiStyles.Colors.black
        window.navigationBarColor = UiStyles.Colors.black
        window.setBackgroundDrawable(ColorDrawable(UiStyles.Colors.black))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    // Service Section
    private fun start_receiver_service(): Unit {
        val service_intent: Intent = Intent(this, MainService::class.java)
        startForegroundService(service_intent)
    }

    // Dimension Section
    private fun density_pixels(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun density_pixels_float(value: Float): Float {
        return value * resources.displayMetrics.density
    }

    // Font Loader Section
    private fun load_typeface_safely(
        asset_file_path:   String,
        fallback_typeface: Typeface
    ): Typeface {
        return try {
            Typeface.createFromAsset(assets, asset_file_path)
        }

        catch (exception: Exception) {
            fallback_typeface
        }
    }

    // View Factory Section
    private fun create_root_layout(): LinearLayout {
        return LinearLayout(this).apply {
            orientation   = LinearLayout.VERTICAL
            gravity       = Gravity.START
            clipChildren  = false
            clipToPadding = false
            setBackgroundColor(UiStyles.Colors.black)

            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun create_indicator_dot(
        color_value:         Int,
        size_pixels:         Int,
        right_margin_pixels: Int
    ): View {
        return View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color_value)
            }

            layoutParams = LinearLayout.LayoutParams(
                size_pixels,
                size_pixels
            ).apply {
                rightMargin = right_margin_pixels
            }
        }
    }

    private fun create_divider_view(
        color_value:          Int,
        height_pixels:        Int,
        bottom_margin_pixels: Int
    ): View {
        return View(this).apply {
            background = UiStyles.rounded_outline(
                fill_color      = color_value,
                radius_px       = height_pixels * 0.5f,
                stroke_color    = Color.TRANSPARENT,
                stroke_width_px = 0
            )

            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                height_pixels
            ).apply {
                bottomMargin = bottom_margin_pixels
            }
        }
    }

    private fun create_text_view(
        text_content:         CharSequence,
        color_value:          Int,
        size_sp:              Float,
        font_typeface:        Typeface,
        letter_spacing_value: Float = 0.0f,
        bottom_margin_pixels: Int   = 0,
        line_spacing_pixels:  Float = 0.0f,
        width_specification:  Int   = ViewGroup.LayoutParams.MATCH_PARENT
    ): TextView {
        val text_view: TextView = TextView(this).apply {
            text          = text_content
            typeface      = font_typeface
            letterSpacing = letter_spacing_value
            gravity       = Gravity.START
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START

            setTextColor(color_value)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size_sp)

            if (line_spacing_pixels > 0.0f) {
                setLineSpacing(line_spacing_pixels, 1.0f)
            }
        }

        text_view.layoutParams = LinearLayout.LayoutParams(
            width_specification,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = bottom_margin_pixels
        }

        return text_view
    }
}