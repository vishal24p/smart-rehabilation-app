package com.example.rehab_monitor.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.rehab_monitor.ui.theme.Line
import com.example.rehab_monitor.ui.theme.Muted
import com.example.rehab_monitor.ui.theme.Sage
import com.example.rehab_monitor.ui.theme.SaturationAlert
import kotlin.math.roundToInt

/**
 * Pure mathematical geometry and coordinate mapping helper for HeelGraphCanvas.
 * Fully testable on standard JVM without requiring native graphics libraries.
 */
object HeelGraphGeometry {
    const val DEFAULT_CAPACITY: Int = 100

    /**
     * Sanitizes floating-point sensor inputs against IEEE 754 anomalies:
     * - [Float.NaN] defaults safely to 0f (baseline/bottom of canvas)
     * - [Float.POSITIVE_INFINITY] clamps to 1f (saturation/top of canvas)
     * - [Float.NEGATIVE_INFINITY] clamps to 0f (baseline/bottom of canvas)
     * - Finite values are clamped to [0f, 1f]
     */
    fun sanitizeValue(value: Float): Float {
        return when {
            value.isNaN() -> 0f
            value == Float.POSITIVE_INFINITY -> 1f
            value == Float.NEGATIVE_INFINITY -> 0f
            else -> value.coerceIn(0f, 1f)
        }
    }

    fun mapPoint(
        index: Int,
        totalPoints: Int,
        value: Float,
        width: Float,
        height: Float,
        capacity: Int = DEFAULT_CAPACITY
    ): Offset {
        val cleanValue = sanitizeValue(value)
        if (totalPoints <= 1) {
            val y = (1.0f - cleanValue) * height
            return Offset(width, y)
        }
        val span = (capacity - 1).coerceAtLeast(1).toFloat()
        val offsetFromEnd = (totalPoints - 1 - index).toFloat()
        val fractionX = (1.0f - (offsetFromEnd / span)).coerceIn(0f, 1f)
        val x = fractionX * width
        val y = (1.0f - cleanValue) * height
        return Offset(x, y)
    }

    fun isSaturated(value: Float, threshold: Float = 0.95f): Boolean {
        val cleanValue = when {
            value.isNaN() -> 0f
            value == Float.POSITIVE_INFINITY -> 1f
            value == Float.NEGATIVE_INFINITY -> 0f
            else -> value
        }
        val cleanThreshold = when {
            threshold.isNaN() -> 0.95f
            threshold == Float.POSITIVE_INFINITY -> 1f
            threshold == Float.NEGATIVE_INFINITY -> 0f
            else -> threshold.coerceIn(0f, 1f)
        }
        return cleanValue >= cleanThreshold
    }

    fun saturationY(threshold: Float, height: Float): Float {
        val cleanThreshold = when {
            threshold.isNaN() -> 0.95f
            threshold == Float.POSITIVE_INFINITY -> 1f
            threshold == Float.NEGATIVE_INFINITY -> 0f
            else -> threshold.coerceIn(0f, 1f)
        }
        return (1.0f - cleanThreshold) * height
    }
}

/**
 * High-performance real-time Compose Canvas painter rendering dual FSR pressure waveforms
 * (Right and Left heel channels), saturation threshold alert lines, and terminal points.
 *
 * Implements strict zero-allocation path pooling via remembered Path instances and `Path.reset()`.
 */
@Composable
fun HeelGraphCanvas(
    rightHeelValues: List<Float>,
    leftHeelValues: List<Float>,
    modifier: Modifier = Modifier,
    saturationThreshold: Float = 0.95f
) {
    // Zero-allocation path pooling: pre-allocated Path objects reused across all frame redraws
    val rightPath = remember { Path() }
    val leftPath = remember { Path() }

    // Pre-allocated stroke styles
    val rightStroke = remember {
        Stroke(
            width = 4f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    }
    val leftStroke = remember {
        Stroke(
            width = 4f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
        )
    }
    val gridStroke = remember { Stroke(width = 2f) }
    val saturationLineStroke = remember {
        Stroke(
            width = 2f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
        )
    }

    val latestRight = rightHeelValues.lastOrNull()
    val latestLeft = leftHeelValues.lastOrNull()
    val isAnySaturated = (latestRight != null && HeelGraphGeometry.isSaturated(latestRight, saturationThreshold)) ||
            (latestLeft != null && HeelGraphGeometry.isSaturated(latestLeft, saturationThreshold))

    val semanticsDescription = buildString {
        append("Heel pressure waveform. ")
        if (latestRight != null) {
            append("Right heel: ${(HeelGraphGeometry.sanitizeValue(latestRight) * 100).roundToInt()}%. ")
        }
        if (latestLeft != null) {
            append("Left heel: ${(HeelGraphGeometry.sanitizeValue(latestLeft) * 100).roundToInt()}%. ")
        }
        if (isAnySaturated) {
            append("Warning: Sensor saturation detected.")
        }
    }

    Canvas(
        modifier = modifier
            .semantics { contentDescription = semanticsDescription }
    ) {
        val width = size.width
        val height = size.height

        if (width <= 0f || height <= 0f) return@Canvas

        // 1. Grid boundary lines (top and bottom)
        drawLine(
            color = Line,
            start = Offset(0f, 0f),
            end = Offset(width, 0f),
            strokeWidth = gridStroke.width
        )
        drawLine(
            color = Line,
            start = Offset(0f, height),
            end = Offset(width, height),
            strokeWidth = gridStroke.width
        )

        // 2. Saturation threshold line (if within valid 0..1 range)
        if (saturationThreshold in 0.01f..0.99f) {
            val satY = HeelGraphGeometry.saturationY(saturationThreshold, height)
            drawLine(
                color = SaturationAlert.copy(alpha = 0.5f),
                start = Offset(0f, satY),
                end = Offset(width, satY),
                strokeWidth = saturationLineStroke.width,
                pathEffect = saturationLineStroke.pathEffect
            )
        }

        // 3. Render Left Heel Waveform (Secondary channel, dashed)
        if (leftHeelValues.isNotEmpty()) {
            leftPath.reset()
            val totalLeft = leftHeelValues.size
            for (i in 0 until totalLeft) {
                val pt = HeelGraphGeometry.mapPoint(i, totalLeft, leftHeelValues[i], width, height)
                if (i == 0) {
                    leftPath.moveTo(pt.x, pt.y)
                } else {
                    leftPath.lineTo(pt.x, pt.y)
                }
            }
            drawPath(leftPath, color = Muted, style = leftStroke)

            // Render saturation highlights on left channel
            for (i in 0 until totalLeft) {
                val value = leftHeelValues[i]
                if (HeelGraphGeometry.isSaturated(value, saturationThreshold)) {
                    val pt = HeelGraphGeometry.mapPoint(i, totalLeft, value, width, height)
                    drawCircle(
                        color = SaturationAlert,
                        radius = 6f,
                        center = pt
                    )
                }
            }

            // Left terminal point circle
            val lastLeftPt = HeelGraphGeometry.mapPoint(
                totalLeft - 1, totalLeft, leftHeelValues.last(), width, height
            )
            val leftTerminalColor = if (HeelGraphGeometry.isSaturated(leftHeelValues.last(), saturationThreshold)) {
                SaturationAlert
            } else {
                Muted
            }
            drawCircle(
                color = leftTerminalColor,
                radius = 6f,
                center = Offset(width, lastLeftPt.y)
            )
        }

        // 4. Render Right Heel Waveform (Primary channel, solid Sage)
        if (rightHeelValues.isNotEmpty()) {
            rightPath.reset()
            val totalRight = rightHeelValues.size
            for (i in 0 until totalRight) {
                val pt = HeelGraphGeometry.mapPoint(i, totalRight, rightHeelValues[i], width, height)
                if (i == 0) {
                    rightPath.moveTo(pt.x, pt.y)
                } else {
                    rightPath.lineTo(pt.x, pt.y)
                }
            }
            drawPath(rightPath, color = Sage, style = rightStroke)

            // Render saturation highlights on right channel
            for (i in 0 until totalRight) {
                val value = rightHeelValues[i]
                if (HeelGraphGeometry.isSaturated(value, saturationThreshold)) {
                    val pt = HeelGraphGeometry.mapPoint(i, totalRight, value, width, height)
                    drawCircle(
                        color = SaturationAlert,
                        radius = 8f,
                        center = pt
                    )
                }
            }

            // Right terminal point circle
            val lastRightPt = HeelGraphGeometry.mapPoint(
                totalRight - 1, totalRight, rightHeelValues.last(), width, height
            )
            val rightTerminalColor = if (HeelGraphGeometry.isSaturated(rightHeelValues.last(), saturationThreshold)) {
                SaturationAlert
            } else {
                Sage
            }
            drawCircle(
                color = rightTerminalColor,
                radius = 7f,
                center = Offset(width, lastRightPt.y)
            )
        }
    }
}
