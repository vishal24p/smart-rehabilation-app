package com.example.rehab_monitor.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.rehab_monitor.ui.components.AxisPainterCanvas
import com.example.rehab_monitor.ui.components.GrainSurface
import com.example.rehab_monitor.ui.components.HeelGraphCanvas
import com.example.rehab_monitor.ui.theme.RehabColors

@Composable
fun LiveSensorScreen(
    mode: String = "sensor",
    viewModel: LiveSensorViewModel = viewModel(factory = LiveSensorViewModel.provideFactory(LocalContext.current)),
    onNavigateUp: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    GrainSurface(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onNavigateUp) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = RehabColors.Ink)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (mode == "gait") "Gait Diagnostics" else "Live Sensor Stream",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = RehabColors.Ink
                    )
                }

                // Diagnostics Chips (Battery & Wi-Fi)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .background(RehabColors.PrimaryContainer, RoundedCornerShape(12.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.BatteryFull, contentDescription = null, tint = RehabColors.Sage, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = "${uiState.batteryPercent}%", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = RehabColors.Ink)
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .background(RehabColors.PrimaryContainer, RoundedCornerShape(12.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Wifi, contentDescription = null, tint = RehabColors.Sage, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = uiState.wifiSignalText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = RehabColors.Ink)
                        }
                    }
                }
            }

            // 1. Dual FSR Waveform Card using HeelGraphCanvas
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Dual Heel FSR Waveform",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = RehabColors.Ink
                        )
                        Text(
                            text = uiState.heelShareBalance,
                            style = MaterialTheme.typography.bodySmall,
                            color = RehabColors.Sage,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Waveform Canvas (renders dual timelines with path pooling)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .background(Color(0xFFFAFAFA), RoundedCornerShape(12.dp))
                            .padding(8.dp)
                    ) {
                        HeelGraphCanvas(
                            rightHeelValues = uiState.fsrRightTimeline,
                            leftHeelValues = uiState.fsrLeftTimeline,
                            saturationThreshold = 0.95f,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Raw ADC Readouts
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceAround
                    ) {
                        MetricItem(label = "Right Heel (ADC)", value = "${uiState.fsrRightRaw} / 1023")
                        MetricItem(label = "Left Heel (ADC)", value = "${uiState.fsrLeftRaw} / 1023")
                        MetricItem(label = "Balance Share", value = uiState.heelShareBalance)
                    }
                }
            }

            // 2. Kinematics Orientation & Joint Angle Card using AxisPainterCanvas
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Real-time Joint Angle & IMU Board Orientation",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = RehabColors.Ink
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceAround,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Angle Gauge
                        Box(modifier = Modifier.size(160.dp)) {
                            AxisPainterCanvas(
                                currentAngle = uiState.angleDeg,
                                targetMinRom = 10f,
                                targetMaxRom = 80f,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        // 3D Board Orientation Guide
                        Box(modifier = Modifier.size(140.dp)) {
                            AxisPainterCanvas(modifier = Modifier.fillMaxSize())
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "Current Joint Flexion: ${uiState.angleDeg.toInt()}°",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = RehabColors.Sage
                    )
                }
            }

            // 3. Recalibration Action Buttons
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Sensor Calibration & Zeroing",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = RehabColors.Ink
                    )

                    if (uiState.recalibrateMessage != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = uiState.recalibrateMessage ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = RehabColors.Sage
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { viewModel.triggerRecalibrate() },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = RehabColors.Sage),
                            enabled = !uiState.isRecalibrating
                        ) {
                            if (uiState.isRecalibrating) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                            } else {
                                Text("Zero Heel Baseline")
                            }
                        }

                        FilledTonalButton(
                            onClick = { viewModel.recalibrateIMU() },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            enabled = !uiState.isRecalibrating
                        ) {
                            Text("Zero IMU Standing")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricItem(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = RehabColors.Muted)
        Text(text = value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = RehabColors.Ink)
    }
}
