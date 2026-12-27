package com.glyph.receiver

import android.content.Context
import android.graphics.Path
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Canvas
import android.graphics.PathMeasure
import android.view.View

import kotlin.math.min
import kotlin.math.roundToInt

class GlyphPreviewView(context: Context) : View(context) {

    private data class StripGlyphSpec(
        val path_data: String,
        val offset_x:  Float,
        val offset_y:  Float,
        val channels:  IntArray
    )

    private data class CompiledSegment(
        val path:    Path,
        val channel: Int
    )

    private data class StripLayoutSpec(
        val width:     Float,
        val height:    Float,
        val thickness: Float,
        val glyphs:    List<StripGlyphSpec>
    )

    private data class MatrixDot(
        val normalized_x: Float,
        val normalized_y: Float,
        val channel:      Int
    )

    // Properties Section
    private val led_paint: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val stroke_paint: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style       = Paint.Style.STROKE
        strokeCap   = Paint.Cap.ROUND
        strokeJoin  = Paint.Join.ROUND
    }

    private var current_model_key:       String                = "23112"
    private var current_channels:        Map<Int, Int>         = emptyMap()
    private var current_max_brightness:  Int                   = 2047
    private var is_matrix_mode:          Boolean               = true
    private var matrix_side:             Int                   = 25
    private var matrix_dots:             List<MatrixDot>       = emptyList()
    private var compiled_strip_segments: List<CompiledSegment> = emptyList()
    private var strip_layout_width:      Float                 = 260.0f
    private var strip_layout_height:     Float                 = 260.0f
    private var strip_thickness:         Float                 = 8.0f

    private var last_geometry_width:     Int                   = -1
    private var last_geometry_height:    Int                   = -1
    private var last_geometry_model:     String                = ""

    private val off_color_red:           Int                   = 38
    private val off_color_green:         Int                   = 38
    private val off_color_blue:          Int                   = 38

    // Model Definitions Section
    private val matrix_rows_phone_3: IntArray = intArrayOf(
        7,
        11,
        15,
        17,
        19,
        21, 21,
        23, 23,
        25, 25, 25, 25, 25, 25, 25,
        23, 23,
        21, 21,
        19,
        17,
        15,
        11,
        7
    )

    private val matrix_rows_phone_4a_pro: IntArray = intArrayOf(
        5,
        9,
        11, 11,
        13, 13, 13, 13, 13,
        11, 11,
        9,
        5
    )

    private val strip_specs_by_model: Map<String, StripLayoutSpec> = mapOf(
        "20111" to StripLayoutSpec(
            width     = 180.0f,
            height    = 385.0f,
            thickness = 6.0f,
            glyphs    = listOf(
                StripGlyphSpec("M41.66,47.69 V58.08 C41.66,68.73 33.01,77.38 22.36,77.38 C11.71,77.38 3.06,68.73 3.06,58.08 V22.18 C3.06,11.53 11.71,2.88 22.36,2.88 C33.01,2.88 41.66,11.53 41.66,22.18", 5.0f, 5.0f, intArrayOf(0)),
                StripGlyphSpec("M3.54,43.78 L37.25,3.61", 130.0f, 10.0f, intArrayOf(1)),
                StripGlyphSpec("M158.48,37.83 C138.94,14.3 109.87,0.76 79.29,0.96 C55.43,0.96 34.12,9.45 18.5,23.15", 10.0f, 90.0f, intArrayOf(4)),
                StripGlyphSpec("M18.5,23.15 C9.2,31.32 3.5,41.5 0.57,47.68 L0.57,125.8", 10.0f, 90.0f, intArrayOf(5)),
                StripGlyphSpec("M0.57,125.8 V158.4 C19.95,191.2 49.11,205.12 79.94,205.12 C85.2,205.12 90.3,204.5 95.1,203.4", 10.0f, 90.0f, intArrayOf(2)),
                StripGlyphSpec("M95.1,203.4 C123.5,197.2 146.8,183.5 159.31,167.23 V106.58", 10.0f, 90.0f, intArrayOf(3)),
                StripGlyphSpec("M3.99,3.80 L3.99,45.68", 89.0f, 320.0f, (14 downTo 7).toList().toIntArray()),
                StripGlyphSpec("M3.99,3.11 L3.99,10.95", 89.0f, 373.0f, intArrayOf(6))
            )
        ),

        "22111" to StripLayoutSpec(
            width     = 177.0f,
            height    = 385.0f,
            thickness = 6.0f,
            glyphs    = listOf(
                StripGlyphSpec("M4,47 V22 C4,10 13,4 23.5,4 C34,4 43,10 43,22", 0.0f, 0.0f, intArrayOf(0)),
                StripGlyphSpec("M34.5,1.5 V19.5 C34.5,25.5 31,31 25,34 C19.5,37 13,36.5 8,33", 9.0f, 45.0f, intArrayOf(1)),
                StripGlyphSpec("M37,3 L3,42", 130.0f, 10.0f, intArrayOf(2)),
                StripGlyphSpec("M4,4 C38,1 71,15 94,40", 80.0f, 90.0f, (3 .. 18).toList().toIntArray()),
                StripGlyphSpec("M49,-4.25 C31.5,3.25 16.5,15.75 4,32", 0.0f, 105.0f, intArrayOf(19)),
                StripGlyphSpec("M3,3 V44", 0.0f, 150.0f, intArrayOf(20)),
                StripGlyphSpec("M4,3 C30,30 65,42 95,39", 3.0f, 260.0f, intArrayOf(21)),
                StripGlyphSpec("M3,32 C20.5,23.25 38,10.75 49.25,-4.25", 120.0f, 262.0f, intArrayOf(22)),
                StripGlyphSpec("M3.5,4 V35", 169.0f, 195.0f, intArrayOf(23)),
                StripGlyphSpec("M4,3 V43", 86.0f, 320.0f, (32 downTo 25).toList().toIntArray()),
                StripGlyphSpec("M3.99,3.11 L3.99,10.95", 86.0f, 371.0f, intArrayOf(24))
            )
        ),

        "23111" to StripLayoutSpec(
            width     = 255.0f,
            height    = 250.0f,
            thickness = 10.0f,
            glyphs    = listOf(
                StripGlyphSpec("M-5.69,72.38 C12.45,28.38 40.50,10.20 65.68,5.18", 20.0f, 20.0f, (0 .. 23).toList().toIntArray()),
                StripGlyphSpec("M15.00,5.00 C15.00,40.00 15.00,75.00 15.00,110.00", 225.0f, 80.0f, intArrayOf(24)),
                StripGlyphSpec("M2.91,7.12 C10.00,15.00 20.00,30.00 35.89,40.28", 20.0f, 192.0f, intArrayOf(25))
            )
        ),

        "24111" to StripLayoutSpec(
            width     = 250.0f,
            height    = 240.0f,
            thickness = 10.0f,
            glyphs    = listOf(
                StripGlyphSpec("M-5.69,72.38 C12.45,28.38 40.50,10.20 65.68,5.18", 20.0f, 10.0f, (0 .. 19).toList().toIntArray()),
                StripGlyphSpec("M15.00,5.00 C32.00,40.00 32.00,75.00 15.00,110.00", 210.0f, 70.0f, (20 .. 30).toList().toIntArray()),
                StripGlyphSpec("M35.89,40.28 L2.91,7.12", 20.0f, 178.0f, (31 .. 35).toList().toIntArray())
            )
        ),

        "25111" to StripLayoutSpec(
            width     = 32.0f,
            height    = 150.0f,
            thickness = 14.0f,
            glyphs    = listOf(
                StripGlyphSpec("M4,3 V150", 12.0f, 0.0f, (0 .. 6).toList().toIntArray())
            )
        ),

        "25131" to StripLayoutSpec(
            width     = 32.0f,
            height    = 70.0f,
            thickness = 14.0f,
            glyphs    = listOf(
                StripGlyphSpec("M4,3 V70", 12.0f, 0.0f, (0 .. 4).toList().toIntArray())
            )
        )
    )

    init {
        configure_model("23112")
    }

    // State Update Section
    fun update_preview_state(
        device_identifier: String?,
        channels:          Map<Int, Int>,
        max_brightness:    Int
    ): Unit {
        val resolved_model: String = normalize_model_key(device_identifier)

        if (resolved_model != current_model_key) {
            configure_model(resolved_model)
        }

        current_channels       = channels
        current_max_brightness = max_brightness.coerceAtLeast(1)

        invalidate()
    }

    fun set_model_only(device_identifier: String?): Unit {
        val resolved_model: String = normalize_model_key(device_identifier)

        if (resolved_model == current_model_key) {
            return
        }

        configure_model(resolved_model)
        current_channels = emptyMap()
        invalidate()
    }

    private fun normalize_model_key(device_identifier: String?): String {
        val normalized: String = (device_identifier ?: "23112").uppercase()

        return when {
            normalized == "23112" || normalized == "A024"                           -> "23112"
            normalized == "25111P" || normalized == "A069P" || normalized == "A069B" -> "25111p"
            normalized == "20111" || normalized == "A063"                           -> "20111"
            normalized == "22111" || normalized == "A065" || normalized == "AIN065" -> "22111"
            normalized == "23111" || normalized == "23113" || normalized == "A142" || normalized == "A142P" -> "23111"
            normalized == "24111" || normalized == "A059" || normalized == "A059P"  -> "24111"
            normalized == "25111" || normalized == "A069"                           -> "25111"
            normalized == "25131" || normalized == "A009P"                          -> "25131"
            else                                                                    -> "23112"
        }
    }

    private fun configure_model(model_key: String): Unit {
        current_model_key   = model_key
        last_geometry_model = ""

        if (model_key == "23112") {
            is_matrix_mode         = true
            current_max_brightness = 2047
            matrix_side            = 25
            matrix_dots            = build_matrix_dots(matrix_rows_phone_3)
            return
        }

        if (model_key == "25111p") {
            is_matrix_mode         = true
            current_max_brightness = 2047
            matrix_side            = 13
            matrix_dots            = build_matrix_dots(matrix_rows_phone_4a_pro)
            return
        }

        is_matrix_mode         = false
        current_max_brightness = 4095

        val spec: StripLayoutSpec = strip_specs_by_model[model_key] ?: strip_specs_by_model.getValue("24111")
        strip_layout_width        = spec.width
        strip_layout_height       = spec.height
        strip_thickness           = spec.thickness
        compiled_strip_segments   = emptyList()
    }

    // Geometry Builders Section
    private fun build_matrix_dots(row_counts: IntArray): List<MatrixDot> {
        val row_count: Int         = row_counts.size
        val maximum_columns: Int   = row_counts.maxOrNull() ?: 1
        val radius_x: Float        = if (maximum_columns > 1) (maximum_columns - 1) / 2.0f else 1.0f
        val radius_y: Float        = if (row_count > 1) (row_count - 1) / 2.0f else 1.0f
        val result: MutableList<MatrixDot> = mutableListOf<MatrixDot>()

        for (row_index in row_counts.indices) {
            val row_width: Int    = row_counts[row_index]
            val start_column: Int = (maximum_columns - row_width) / 2
            val normalized_y: Float = (row_index - radius_y) / radius_y

            for (segment_index in 0 until row_width) {
                val column_index: Int   = start_column + segment_index
                val normalized_x: Float = (column_index - radius_x) / radius_x
                val channel_index: Int  = row_index * maximum_columns + column_index

                result.add(MatrixDot(normalized_x, normalized_y, channel_index))
            }
        }

        return result
    }

    private fun ensure_strip_geometry_compiled(): Unit {
        if (is_matrix_mode) {
            return
        }

        if (
            last_geometry_width == width &&
            last_geometry_height == height &&
            last_geometry_model == current_model_key &&
            compiled_strip_segments.isNotEmpty()
        ) {
            return
        }

        val spec: StripLayoutSpec = strip_specs_by_model[current_model_key] ?: return
        val padding_px: Float     = 20.0f * resources.displayMetrics.density
        val available_w: Float    = (width - padding_px * 2.0f).coerceAtLeast(1.0f)
        val available_h: Float    = (height - padding_px * 2.0f).coerceAtLeast(1.0f)
        val scale: Float          = min(available_w / spec.width, available_h / spec.height)
        val draw_offset_x: Float  = (width - spec.width * scale) / 2.0f
        val draw_offset_y: Float  = (height - spec.height * scale) / 2.0f
        val segments: MutableList<CompiledSegment> = mutableListOf<CompiledSegment>()

        stroke_paint.strokeWidth = (spec.thickness * scale).coerceAtLeast(3.0f)

        for (glyph_spec in spec.glyphs) {
            val base_path: Path = parse_svg_path(
                path_data     = glyph_spec.path_data,
                offset_x      = glyph_spec.offset_x,
                offset_y      = glyph_spec.offset_y,
                scale         = scale,
                draw_offset_x = draw_offset_x,
                draw_offset_y = draw_offset_y
            )

            val segment_count: Int = glyph_spec.channels.size

            if (segment_count == 1) {
                segments.add(CompiledSegment(base_path, glyph_spec.channels[0]))
                continue
            }

            val measure: PathMeasure = PathMeasure(base_path, false)
            val total_length: Float  = measure.length
            val step_length: Float   = total_length / segment_count

            for (segment_index in 0 until segment_count) {
                val start_distance: Float = segment_index * step_length
                val end_distance: Float   = if (segment_index == segment_count - 1) total_length else (segment_index + 1) * step_length
                val segment_path: Path    = Path()

                measure.getSegment(start_distance, end_distance, segment_path, true)
                segment_path.rLineTo(0.0f, 0.0f)
                segments.add(CompiledSegment(segment_path, glyph_spec.channels[segment_index]))
            }
        }

        compiled_strip_segments = segments
        last_geometry_width     = width
        last_geometry_height    = height
        last_geometry_model     = current_model_key
    }

    private fun parse_svg_path(
        path_data:     String,
        offset_x:      Float,
        offset_y:      Float,
        scale:         Float,
        draw_offset_x: Float,
        draw_offset_y: Float
    ): Path {
        val path: Path            = Path()
        val token_regex: Regex    = Regex("([a-zA-Z]|-?(?:\\d+\\.?\\d*|\\.\\d+))")
        val tokens: List<String>  = token_regex.findAll(path_data).map { it.value }.toList()

        var current_x: Float = 0.0f
        var current_y: Float = 0.0f
        var index: Int       = 0
        var command: String  = ""

        fun tx(x: Float): Float = draw_offset_x + (x + offset_x) * scale
        fun ty(y: Float): Float = draw_offset_y + (y + offset_y) * scale

        while (index < tokens.size) {
            val token: String = tokens[index]

            if (token.length == 1 && token[0].isLetter()) {
                command = token
                index++
            }

            when (command) {
                "M" -> {
                    current_x = tokens[index].toFloat()
                    current_y = tokens[index + 1].toFloat()
                    path.moveTo(tx(current_x), ty(current_y))
                    index += 2
                    command = "L"
                }

                "L" -> {
                    current_x = tokens[index].toFloat()
                    current_y = tokens[index + 1].toFloat()
                    path.lineTo(tx(current_x), ty(current_y))
                    index += 2
                }

                "H" -> {
                    current_x = tokens[index].toFloat()
                    path.lineTo(tx(current_x), ty(current_y))
                    index += 1
                }

                "V" -> {
                    current_y = tokens[index].toFloat()
                    path.lineTo(tx(current_x), ty(current_y))
                    index += 1
                }

                "C" -> {
                    val control_one_x: Float = tokens[index].toFloat()
                    val control_one_y: Float = tokens[index + 1].toFloat()
                    val control_two_x: Float = tokens[index + 2].toFloat()
                    val control_two_y: Float = tokens[index + 3].toFloat()
                    current_x = tokens[index + 4].toFloat()
                    current_y = tokens[index + 5].toFloat()

                    path.cubicTo(
                        tx(control_one_x), ty(control_one_y),
                        tx(control_two_x), ty(control_two_y),
                        tx(current_x), ty(current_y)
                    )

                    index += 6
                }

                "Z", "z" -> {
                    path.close()
                }

                else -> {
                    index++
                }
            }
        }

        return path
    }

    // Drawing Section
    private fun resolve_brightness_color(raw_value: Int): Int {
        val ratio: Float = (raw_value.toFloat() / current_max_brightness.toFloat()).coerceIn(0.0f, 1.0f)
        val red: Int     = (off_color_red   + (255 - off_color_red)   * ratio).roundToInt()
        val green: Int   = (off_color_green + (255 - off_color_green) * ratio).roundToInt()
        val blue: Int    = (off_color_blue  + (255 - off_color_blue)  * ratio).roundToInt()

        return Color.rgb(red, green, blue)
    }

    override fun onDraw(canvas: Canvas): Unit {
        super.onDraw(canvas)

        if (width <= 0 || height <= 0) {
            return
        }

        if (is_matrix_mode) {
            draw_matrix_preview(canvas)
            return
        }

        draw_strip_preview(canvas)
    }

    private fun draw_matrix_preview(canvas: Canvas): Unit {
        val size_px: Float       = min(width.toFloat(), height.toFloat())
        val padding_px: Float    = 14.0f * resources.displayMetrics.density
        val usable_side: Float   = (size_px - padding_px * 2.0f).coerceAtLeast(10.0f)
        val center_x: Float      = width / 2.0f
        val center_y: Float      = height / 2.0f
        val cell_step: Float     = usable_side / matrix_side.toFloat()
        val dot_radius: Float    = (cell_step * 0.38f).coerceAtLeast(2.0f)
        val radius_extent: Float = (usable_side / 2.0f) - dot_radius

        for (dot in matrix_dots) {
            val pixel_x: Float  = center_x + dot.normalized_x * radius_extent
            val pixel_y: Float  = center_y + dot.normalized_y * radius_extent
            val brightness: Int = current_channels[dot.channel] ?: 0

            led_paint.color = resolve_brightness_color(brightness)
            canvas.drawCircle(pixel_x, pixel_y, dot_radius, led_paint)
        }
    }

    private fun draw_strip_preview(canvas: Canvas): Unit {
        ensure_strip_geometry_compiled()

        for (segment in compiled_strip_segments) {
            val brightness: Int = current_channels[segment.channel] ?: 0
            stroke_paint.color  = resolve_brightness_color(brightness)
            canvas.drawPath(segment.path, stroke_paint)
        }
    }
}