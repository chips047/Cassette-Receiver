package com.glyph.receiver

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.widget.LinearLayout

import kotlin.math.atan2
import kotlin.math.hypot

class TiltCardLayout(context: Context) : LinearLayout(context), SensorEventListener {

    // Sensor Properties Section
    private val sensor_manager: SensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gravity_sensor: Sensor?       = sensor_manager.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: sensor_manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private var has_initial_pitch: Boolean = false
    private var initial_pitch_rad: Float   = 0.0f

    private var current_rot_x: Float = 0.0f
    private var current_rot_y: Float = 0.0f
    private var is_listening: Boolean = false

    private val density: Float = resources.displayMetrics.density

    init {
        orientation    = VERTICAL
        clipChildren   = false
        clipToPadding  = false
        cameraDistance = 16000.0f * density

        background = UiStyles.rounded_outline(
            fill_color      = UiStyles.Colors.black,
            radius_px       = UiStyles.Radii.card_dp * density,
            stroke_color    = UiStyles.Colors.white,
            stroke_width_px = (UiStyles.Metrics.outline_dp * density).toInt().coerceAtLeast(1)
        )
    }

    // Lifecycle Hooks Section
    fun resume_tilt(): Unit {
        if (is_listening || gravity_sensor == null) {
            return
        }

        is_listening = sensor_manager.registerListener(
            this,
            gravity_sensor,
            SensorManager.SENSOR_DELAY_GAME
        )
    }

    fun pause_tilt(): Unit {
        if (!is_listening) {
            return
        }

        sensor_manager.unregisterListener(this)
        is_listening = false
    }

    override fun onSizeChanged(
        new_width:  Int,
        new_height: Int,
        old_width:  Int,
        old_height: Int
    ): Unit {
        super.onSizeChanged(new_width, new_height, old_width, old_height)
        pivotX = new_width * 0.5f
        pivotY = new_height * 0.5f
    }

    // Sensor Listener Section
    override fun onSensorChanged(event: SensorEvent): Unit {
        val ax: Float = event.values[0]
        val ay: Float = event.values[1]
        val az: Float = event.values[2]

        // Absolute roll (0 when level left/right, holds angle permanently when still)
        val roll_rad: Float  = atan2(ax, hypot(ay, az))
        val pitch_rad: Float = atan2(ay, az)

        // Capture starting posture pitch once — never drifts back to flat
        if (!has_initial_pitch) {
            initial_pitch_rad = pitch_rad
            has_initial_pitch = true
        }

        val delta_pitch_rad: Float = pitch_rad - initial_pitch_rad

        val target_rot_y: Float = (-roll_rad * 26.0f).coerceIn(-16.0f, 16.0f)
        val target_rot_x: Float = (delta_pitch_rad * 22.0f).coerceIn(-14.0f, 14.0f)

        // Fast low-pass smoothing only for sensor noise, no return-to-zero decay
        val smoothing: Float = 0.24f
        current_rot_x += (target_rot_x - current_rot_x) * smoothing
        current_rot_y += (target_rot_y - current_rot_y) * smoothing

        rotationX    = current_rot_x
        rotationY    = current_rot_y
        translationX = current_rot_y * 0.22f * density
        translationY = -current_rot_x * 0.18f * density
    }

    override fun onAccuracyChanged(
        sensor:   Sensor?,
        accuracy: Int
    ): Unit {
        // Not required
    }
}