package com.example.rehab_monitor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.example.rehab_monitor.*
import kotlinx.coroutines.launch
import java.util.Locale

// The shell owns scrolling and insets. Only this standalone route owns disconnection.
@Composable fun LiveSensorScreen(connection: WearableController, store: RehabStore) {
    val sensor by connection.state.collectAsState()
    val form = remember(connection) { LegacySetupState(connection) }
    var setupExpanded by rememberSaveable(connection) { mutableStateOf(false) }
    DisposableEffect(form) { onDispose { form.dispose() } }
    RouteConnectionEffect(connection)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SensorConnectionControls(connection, scaleConfirmed = form.rangesConfirmed)
        TextButton(onClick = { setupExpanded = !setupExpanded }, modifier = Modifier.fillMaxWidth()
            .semantics { stateDescription = if (setupExpanded) "Expanded" else "Collapsed" }) { Text("Calibration & setup") }
        if (setupExpanded) {
            SetupCheckbox("IMU ranges confirmed", "Enable only if both MPUs use ±2g and ±250°/s. Otherwise readings stay in raw counts.",
                form.rangesConfirmed, !sensor.active) { form.rangesConfirmed = it }
            RehabSessionContent(connection, form)
        }
        SensorDetails(connection)
        HeelPressure(connection, store)
    }
}

@Composable internal fun SensorConnectionControls(connection: WearableController, scaleConfirmed: Boolean,
    busy: Boolean = false, disconnect: suspend () -> Unit = connection::disconnect) {
    val sensor by connection.state.collectAsState()
    val scope = rememberCoroutineScope()
    var help by rememberSaveable(connection) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusText(when (sensor.status) {
            WearableStatus.idle -> "Ready to connect"
            WearableStatus.connecting -> "Connecting"
            WearableStatus.receiving -> "Waiting for readings"
            WearableStatus.live -> "Live"
            WearableStatus.reconnecting -> "Reconnecting"
            WearableStatus.disconnected -> "Disconnected"
            WearableStatus.error -> "Connection needs attention"
            WearableStatus.unsupported -> "Android app required"
        })
        Button(onClick = { scope.launch { if (sensor.active) disconnect() else connection.connect(scaleConfirmed) } },
            enabled = !sensor.commandPending && !busy && sensor.status != WearableStatus.unsupported,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(if (sensor.active) "Disconnect" else if (sensor.status == WearableStatus.idle) "Connect wearable" else "Retry connection")
        }
        if (sensor.status != WearableStatus.live) Text(sensor.message)
        if (!sensor.active) {
            TextButton(onClick = { help = !help }) { Text("Connection help") }
            if (help) TextButton(onClick = connection::openWifiSettings) { Text("Open Wi-Fi settings") }
        }
    }
}

// Shared with managed exercise and gait routes; composing/removing details never stops acquisition.
@Composable fun SensorDetails(connection: WearableController, gaitMode: Boolean = false) {
    val sensor by connection.state.collectAsState()
    var expanded by rememberSaveable(connection) { mutableStateOf(false) }
    val readings = sensor.latest
    val contact = if (gaitMode) "forefoot" else "heel"
    val title = if (gaitMode) "Forefoot" else "Heel"
    val adcMax = if (gaitMode) 4095 else 1023
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()
            .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }) { Text("Sensor details") }
        if (expanded) {
            if (readings == null) Text("No readings yet")
            else {
                MotionReadings("Thigh · MPU 0x69", readings.thighAccel, readings.thighGyro, readings.scaled)
                MotionReadings("Shin · MPU 0x68", readings.shinAccel, readings.shinGyro, readings.scaled)
            }
            Text("$title ADC · last 10 seconds", style = MaterialTheme.typography.titleMedium)
            Text("Right $contact")
            Text("ADC: ${readings?.fsr ?: "—"} / $adcMax")
            HeelGraph(sensor.history, adcMax = adcMax, label = if (sensor.history.isEmpty()) "$title ADC graph has no live readings."
                else "$title ADC graph. ${sensor.history.size} recent readings; latest ${sensor.history.last().adc} out of $adcMax.")
            GraphTimeLabels()
            readings?.fsrLeft?.let { left ->
                Text("Left $contact ADC · last 10 seconds", style = MaterialTheme.typography.titleMedium)
                Text("ADC: $left / $adcMax")
                HeelGraph(sensor.history, left = true, adcMax = adcMax,
                    label = "Left $contact ADC graph. ${sensor.history.size} recent readings; latest $left out of $adcMax.")
                GraphTimeLabels()
            }
            Text("Local Wi-Fi · keep this screen open during your session.")
        }
    }
}

@Composable private fun MotionReadings(title: String, accel: List<Double>?, gyro: List<Double>?, scaled: Boolean) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        if (accel == null || gyro == null) Text("Sensor readings unavailable in this stream")
        else {
            val accelerationUnit = if (scaled) "g" else "raw counts"
            val angularUnit = if (scaled) "°/s" else "raw counts"
            Text("Acceleration · $accelerationUnit")
            MotionVector(title, "Acceleration", accel, scaled, accelerationUnit)
            Text("Angular velocity · $angularUnit")
            MotionVector(title, "Angular velocity", gyro, scaled, angularUnit)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun MotionVector(title: String, measurement: String, values: List<Double>, scaled: Boolean, unit: String) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        motionAxisLabels(values, scaled).forEach { label ->
            Text(label, style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { contentDescription = "$title $measurement ${label.replace("  ", " ")} $unit" })
        }
    }
}

internal fun motionAxisLabels(values: List<Double>, scaled: Boolean) = values.mapIndexed { index, value ->
    "${listOf("X", "Y", "Z")[index]}  ${String.format(Locale.US, if (scaled) "%.2f" else "%.0f", value)}"
}

@Composable private fun GraphTimeLabels() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("10 seconds ago", Modifier.weight(1f)); Text("Now")
    }
}

@Composable private fun HeelGraph(points: List<HeelPoint>, label: String, left: Boolean = false, adcMax: Int) {
    val color = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    Box(Modifier.fillMaxWidth().height(140.dp).semantics { contentDescription = label }) {
        if (points.isEmpty()) Text("Graph starts when readings arrive", Modifier.align(androidx.compose.ui.Alignment.Center))
        Canvas(Modifier.fillMaxSize()) {
            drawLine(grid, Offset.Zero, Offset(size.width, 0f))
            drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height))
            if (points.isNotEmpty()) {
                val end = points.last().receivedAt
                val path = Path()
                var connected = false
                points.forEach { point ->
                    val adc = if (left) point.leftAdc else point.adc
                    if (adc == null) connected = false
                    else {
                        val x = (1f - (end - point.receivedAt) / 10000f).coerceIn(0f, 1f) * size.width
                        val y = (1f - (adc.toFloat() / adcMax).coerceIn(0f, 1f)) * size.height
                        if (connected) path.lineTo(x, y) else path.moveTo(x, y)
                        connected = true
                    }
                }
                drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
                (if (left) points.last().leftAdc else points.last().adc)?.let { adc ->
                    drawCircle(color, radius = 3.dp.toPx(), center = Offset(size.width, (1f - (adc.toFloat() / adcMax).coerceIn(0f, 1f)) * size.height))
                }
            }
        }
    }
}
