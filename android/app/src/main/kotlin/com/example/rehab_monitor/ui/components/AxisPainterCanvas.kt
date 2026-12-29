package com.example.rehab_monitor.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.rehab_monitor.ui.theme.DarkGreen
import com.example.rehab_monitor.ui.theme.Ink
import com.example.rehab_monitor.ui.theme.Line
import com.example.rehab_monitor.ui.theme.PrimaryContainer
import com.example.rehab_monitor.ui.theme.Sage
import com.example.rehab_monitor.ui.theme.SurfaceWhite
import com.example.rehab_monitor.ui.theme.TargetRomArc
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure mathematical geometry calculations for kinematics angle gauges.
 * Fully testable on host JVM without native graphics drivers.
 */
object AxisPainterGeometry {
    const val GAUGE_MIN_ANGLE: Float = 0f
    const val GAUGE_MAX_ANGLE: Float = 140f
    const val ARC_START_ANGLE: Float = 170f
    const val ARC_SWEEP_ANGLE: Float = 200f

    fun angleToFraction(
        angle: Float,
        minAngle: Float = GAUGE_MIN_ANGLE,
        maxAngle: Float = GAUGE_MAX_ANGLE
    ): Float {
        val range = (maxAngle - minAngle).coerceAtLeast(0.001f)
        return ((angle - minAngle) / range).coerceIn(0f, 1f)
    }

    fun fractionToArcAngle(
        fraction: Float,
        startAngle: Float = ARC_START_ANGLE,
        sweepAngle: Float = ARC_SWEEP_ANGLE
    ): Float {
        return startAngle + fraction.coerceIn(0f, 1f) * sweepAngle
    }

    fun polarToCartesian(
        center: Offset,
        radius: Float,
        angleDegrees: Float
    ): Offset {
        val rad = angleDegrees * (PI.toFloat() / 180.0f)
        return Offset(
            x = center.x + radius * cos(rad),
            y = center.y + radius * sin(rad)
        )
    }

    fun computeRomSweep(
        targetMin: Float,
        targetMax: Float,
        minAngle: Float = GAUGE_MIN_ANGLE,
        maxAngle: Float = GAUGE_MAX_ANGLE,
        startAngle: Float = ARC_START_ANGLE,
        sweepAngle: Float = ARC_SWEEP_ANGLE
    ): Pair<Float, Float> {
        val minFrac = angleToFraction(targetMin, minAngle, maxAngle)
        val maxFrac = angleToFraction(targetMax, minAngle, maxAngle)
        val arcStart = startAngle + minFrac * sweepAngle
        val arcSweep = ((maxFrac - minFrac) * sweepAngle).coerceAtLeast(0f)
        return Pair(arcStart, arcSweep)
    }
}

/**
 * Real-time dynamic kinematics angle gauge displaying current angle, target ROM arc,
 * and reference limits with high contrast and smooth 60 FPS rendering.
 */
@Composable
fun AxisPainterCanvas(
    currentAngle: Float,
    targetMinRom: Float,
    targetMaxRom: Float,
    modifier: Modifier = Modifier,
    referenceLimits: Pair<Float, Float>? = null
) {
    val trackStroke = remember { Stroke(width = 24f, cap = StrokeCap.Round) }
    val targetRomStroke = remember { Stroke(width = 28f, cap = StrokeCap.Round) }
    val activeStroke = remember { Stroke(width = 16f, cap = StrokeCap.Round) }
    val tickStroke = remember { Stroke(width = 4f, cap = StrokeCap.Round) }

    val semanticsDescription = "Kinematics angle gauge. Current: ${currentAngle.roundToInt()} degrees. " +
            "Target ROM: ${targetMinRom.roundToInt()} to ${targetMaxRom.roundToInt()} degrees."

    Box(
        modifier = modifier.semantics { contentDescription = semanticsDescription },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val width = size.width
            val height = size.height
            if (width <= 0f || height <= 0f) return@Canvas

            val center = Offset(width / 2f, height * 0.65f)
            val radius = min(width * 0.40f, height * 0.52f)

            if (radius <= 0f) return@Canvas

            val arcRectTopLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2f, radius * 2f)

            // 1. Background Track Arc
            drawArc(
                color = Line,
                startAngle = AxisPainterGeometry.ARC_START_ANGLE,
                sweepAngle = AxisPainterGeometry.ARC_SWEEP_ANGLE,
                useCenter = false,
                topLeft = arcRectTopLeft,
                size = arcSize,
                style = trackStroke
            )

            // 2. Target ROM Arc
            val (romStart, romSweep) = AxisPainterGeometry.computeRomSweep(
                targetMinRom, targetMaxRom
            )
            if (romSweep > 0f) {
                drawArc(
                    color = PrimaryContainer,
                    startAngle = romStart,
                    sweepAngle = romSweep,
                    useCenter = false,
                    topLeft = arcRectTopLeft,
                    size = arcSize,
                    style = targetRomStroke
                )
                // Secondary accent border over target ROM
                drawArc(
                    color = Sage.copy(alpha = 0.35f),
                    startAngle = romStart,
                    sweepAngle = romSweep,
                    useCenter = false,
                    topLeft = arcRectTopLeft,
                    size = arcSize,
                    style = Stroke(width = 10f, cap = StrokeCap.Round)
                )
            }

            // 3. Reference Limits Ticks
            if (referenceLimits != null) {
                val minAngleDeg = AxisPainterGeometry.fractionToArcAngle(
                    AxisPainterGeometry.angleToFraction(referenceLimits.first)
                )
                val maxAngleDeg = AxisPainterGeometry.fractionToArcAngle(
                    AxisPainterGeometry.angleToFraction(referenceLimits.second)
                )

                val tick1Inner = AxisPainterGeometry.polarToCartesian(center, radius - 16f, minAngleDeg)
                val tick1Outer = AxisPainterGeometry.polarToCartesian(center, radius + 16f, minAngleDeg)
                drawLine(
                    color = Ink,
                    start = tick1Inner,
                    end = tick1Outer,
                    strokeWidth = tickStroke.width,
                    cap = StrokeCap.Round
                )

                val tick2Inner = AxisPainterGeometry.polarToCartesian(center, radius - 16f, maxAngleDeg)
                val tick2Outer = AxisPainterGeometry.polarToCartesian(center, radius + 16f, maxAngleDeg)
                drawLine(
                    color = Ink,
                    start = tick2Inner,
                    end = tick2Outer,
                    strokeWidth = tickStroke.width,
                    cap = StrokeCap.Round
                )
            }

            // 4. Active Angle Sweep Arc
            val currentFraction = AxisPainterGeometry.angleToFraction(currentAngle)
            val activeSweep = currentFraction * AxisPainterGeometry.ARC_SWEEP_ANGLE
            if (activeSweep > 0f) {
                drawArc(
                    color = Sage,
                    startAngle = AxisPainterGeometry.ARC_START_ANGLE,
                    sweepAngle = activeSweep,
                    useCenter = false,
                    topLeft = arcRectTopLeft,
                    size = arcSize,
                    style = activeStroke
                )
            }

            // 5. Current Angle Pointer Dot
            val currentPointerAngle = AxisPainterGeometry.fractionToArcAngle(currentFraction)
            val pointerCenter = AxisPainterGeometry.polarToCartesian(center, radius, currentPointerAngle)
            drawCircle(color = Sage, radius = 12f, center = pointerCenter)
            drawCircle(color = SurfaceWhite, radius = 5f, center = pointerCenter)
        }

        // Digital Angle Readout
        Text(
            text = "${currentAngle.roundToInt()}°",
            color = Ink,
            fontSize = 32.sp
        )
    }
}

/**
 * Overloaded 0-argument AxisPainterCanvas providing 1:1 parity with Flutter's
 * `_AxisPainter` in `lib/rehab_session_panel.dart:453–523` (3D IMU Board Coordinate System).
 */
@Composable
fun AxisPainterCanvas(modifier: Modifier = Modifier) {
    BoardAxisGuideCanvas(modifier = modifier)
}

/**
 * Renders the IMU physical board chip orientation (+X, +Y, +Z out coordinate system)
 * identical to Flutter's `_AxisPainter`.
 */
@Composable
fun BoardAxisGuideCanvas(modifier: Modifier = Modifier) {
    val axisStroke = remember { Stroke(width = 4f, cap = StrokeCap.Round) }

    Canvas(
        modifier = modifier
            .size(width = 160.dp, height = 112.dp)
            .semantics { contentDescription = "Sensor board orientation: +X, +Y, and +Z out" }
    ) {
        val origin = Offset(48f, 78f)

        // 1. Board chip body
        drawRoundRect(
            color = TargetRomArc,
            topLeft = Offset(25f, 40f),
            size = Size(48f, 48f),
            cornerRadius = CornerRadius(6f, 6f)
        )

        // 2. +X arrow (East)
        val xEnd = Offset(132f, 78f)
        drawLine(color = DarkGreen, start = origin, end = xEnd, strokeWidth = axisStroke.width)
        drawLine(color = DarkGreen, start = xEnd, end = Offset(124f, 72f), strokeWidth = axisStroke.width)
        drawLine(color = DarkGreen, start = xEnd, end = Offset(124f, 84f), strokeWidth = axisStroke.width)

        // 3. +Y arrow (North)
        val yEnd = Offset(48f, 18f)
        drawLine(color = DarkGreen, start = origin, end = yEnd, strokeWidth = axisStroke.width)
        drawLine(color = DarkGreen, start = yEnd, end = Offset(42f, 26f), strokeWidth = axisStroke.width)
        drawLine(color = DarkGreen, start = yEnd, end = Offset(54f, 26f), strokeWidth = axisStroke.width)

        // 4. +Z out circle (Normal to board)
        drawCircle(
            color = DarkGreen,
            radius = 8f,
            center = origin,
            style = Stroke(width = 3f)
        )
        drawCircle(
            color = DarkGreen,
            radius = 3f,
            center = origin
        )
    }
}
