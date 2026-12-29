package com.example.rehab_monitor.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.rehab_monitor.ui.components.GrainSurface
import com.example.rehab_monitor.ui.theme.RehabColors

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.provideFactory(LocalContext.current)),
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var squatTargetText by remember(uiState.repTargets) {
        mutableStateOf(uiState.repTargets["squat"]?.toString() ?: "10")
    }
    var sitToStandTargetText by remember(uiState.repTargets) {
        mutableStateOf(uiState.repTargets["sit_to_stand"]?.toString() ?: "10")
    }

    var wifiSsid by remember(uiState.wifiSsid) { mutableStateOf(uiState.wifiSsid) }
    var wifiPass by remember(uiState.wifiPassphrase) { mutableStateOf(uiState.wifiPassphrase) }

    GrainSurface(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Column {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = RehabColors.Ink
                )
                Text(
                    text = "Clinical configurations and device preferences",
                    style = MaterialTheme.typography.bodySmall,
                    color = RehabColors.Muted
                )
            }

            // Status / Feedback message
            if (uiState.feedbackMessage != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(RehabColors.PrimaryContainer, RoundedCornerShape(10.dp))
                        .padding(12.dp)
                ) {
                    Text(
                        text = uiState.feedbackMessage ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = RehabColors.Sage,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (uiState.errorMessage != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFFFFEBEE), RoundedCornerShape(10.dp))
                        .padding(12.dp)
                ) {
                    Text(
                        text = uiState.errorMessage ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = RehabColors.SaturationAlert,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // 1. Injured Leg Selection
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "Injured Leg",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = RehabColors.Ink
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Determines sensor placement and reference comparison side.",
                        style = MaterialTheme.typography.bodySmall,
                        color = RehabColors.Muted
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFFF2F4F2), RoundedCornerShape(12.dp))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("left" to "Left Leg", "right" to "Right Leg").forEach { (legKey, label) ->
                            val isSelected = uiState.injuredLeg == legKey
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .background(
                                        if (isSelected) RehabColors.PrimaryContainer else Color.Transparent,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable { viewModel.updateInjuredLeg(legKey) }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) RehabColors.Sage else RehabColors.Ink
                                )
                            }
                        }
                    }
                }
            }

            // 2. Repetition Targets Configuration
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "Exercise Repetition Targets",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = RehabColors.Ink
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Target repetitions between 1 and 1000 per exercise.",
                        style = MaterialTheme.typography.bodySmall,
                        color = RehabColors.Muted
                    )
                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = squatTargetText,
                            onValueChange = {
                                squatTargetText = it
                                it.toIntOrNull()?.let { target -> viewModel.updateRepTarget("squat", target) }
                            },
                            label = { Text("Squat") },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        )

                        OutlinedTextField(
                            value = sitToStandTargetText,
                            onValueChange = {
                                sitToStandTargetText = it
                                it.toIntOrNull()?.let { target -> viewModel.updateRepTarget("sit_to_stand", target) }
                            },
                            label = { Text("Sit-to-stand") },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                }
            }

            // 3. Audio & Sensor Feedback Toggles
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "Feedback & IMU Policy",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = RehabColors.Ink
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Sound Feedback", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = RehabColors.Ink)
                            Text("Chimes upon repetition completion", style = MaterialTheme.typography.bodySmall, color = RehabColors.Muted)
                        }
                        Switch(
                            checked = uiState.isSoundFeedbackEnabled,
                            onCheckedChange = { viewModel.toggleSoundFeedback(it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = RehabColors.Sage, checkedTrackColor = RehabColors.PrimaryContainer)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Scale Confirmation", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = RehabColors.Ink)
                            Text("Enforce ±2g and ±250°/s IMU scaling", style = MaterialTheme.typography.bodySmall, color = RehabColors.Muted)
                        }
                        Switch(
                            checked = uiState.isScaleConfirmationEnabled,
                            onCheckedChange = { viewModel.toggleScaleConfirmation(it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = RehabColors.Sage, checkedTrackColor = RehabColors.PrimaryContainer)
                        )
                    }
                }
            }

            // 4. Wearable Wi-Fi SoftAP Configuration
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "Wearable Wi-Fi SoftAP",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = RehabColors.Ink
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = wifiSsid,
                        onValueChange = { wifiSsid = it },
                        label = { Text("Network SSID") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = wifiPass,
                        onValueChange = { wifiPass = it },
                        label = { Text("Passphrase") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            viewModel.updateWifiCredentials(wifiSsid, wifiPass, uiState.wearableIp, uiState.wearablePort)
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = RehabColors.Sage)
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save Network Config")
                    }
                }
            }

            // 5. Unloaded Heel Sensor Baseline Calibration
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "Unloaded Heel Sensor Baseline",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = RehabColors.Ink
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Remove pressure from both foot sensors, lift feet and hold still for 2s.",
                        style = MaterialTheme.typography.bodySmall,
                        color = RehabColors.Muted
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Button(
                        onClick = { viewModel.captureHeelZero() },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = RehabColors.Sage),
                        enabled = !uiState.isCapturingBaseline
                    ) {
                        if (uiState.isCapturingBaseline) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Capturing Baseline…")
                        } else {
                            Text("Capture Unloaded Sensors")
                        }
                    }
                }
            }

            // 6. Diagnostic Log Viewer
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Diagnostic Logs",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = RehabColors.Ink
                        )
                        Row {
                            IconButton(onClick = { viewModel.loadLogs(context) }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh Logs", tint = RehabColors.Sage)
                            }
                            IconButton(onClick = { viewModel.clearLogs(context) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Clear Logs", tint = RehabColors.Muted)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp)
                            .background(Color(0xFF212523), RoundedCornerShape(12.dp))
                            .padding(12.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        if (uiState.diagnosticLogs.isEmpty()) {
                            Text(
                                text = "No diagnostic logs captured yet.",
                                color = Color(0xFFA0A5A2),
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        } else {
                            Text(
                                text = uiState.diagnosticLogs.joinToString("\n"),
                                color = Color(0xFFC8E6C9),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
