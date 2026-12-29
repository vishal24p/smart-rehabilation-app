package com.example.rehab_monitor.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import com.example.rehab_monitor.data.ExerciseType
import com.example.rehab_monitor.ui.components.AxisPainterCanvas
import com.example.rehab_monitor.ui.components.GrainSurface
import com.example.rehab_monitor.ui.theme.RehabColors

@Composable
fun ExerciseReferenceScreen(
    exerciseId: String = "squat",
    viewModel: ExerciseReferenceViewModel = viewModel(
        factory = ExerciseReferenceViewModel.provideFactory(LocalContext.current, exerciseId)
    ),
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
            // Screen Header
            Column {
                Text(
                    text = "Exercise Reference",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = RehabColors.Ink
                )
                Text(
                    text = "Calibrate target movement baseline using healthy leg",
                    style = MaterialTheme.typography.bodySmall,
                    color = RehabColors.Muted
                )
            }

            // Exercise Tabs (Squat vs Sit-to-stand)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(RehabColors.SurfaceWhite, RoundedCornerShape(14.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(ExerciseType.SQUAT, ExerciseType.SIT_TO_STAND).forEach { ex ->
                    val isSelected = uiState.exerciseId == ex.id
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(
                                if (isSelected) RehabColors.PrimaryContainer else Color.Transparent,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable { viewModel.selectExercise(ex.id) }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = ex.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSelected) RehabColors.Sage else RehabColors.Ink
                        )
                    }
                }
            }

            // Saved Reference Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "Saved Reference Status",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = RehabColors.Ink
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (uiState.savedPeakDeg != null) {
                            "Healthy baseline saved: ${uiState.savedPeakDeg?.toInt()}° peak flexion"
                        } else {
                            "No reference recorded for this exercise yet."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (uiState.savedPeakDeg != null) RehabColors.Sage else RehabColors.Muted,
                        fontWeight = if (uiState.savedPeakDeg != null) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }

            // Clinical Targets Configuration Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "Target Configuration",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = RehabColors.Ink
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    // Target ROM Slider
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Target ROM Angle", style = MaterialTheme.typography.bodyMedium, color = RehabColors.Ink)
                        Text("${uiState.targetRomAngle.toInt()}°", fontWeight = FontWeight.Bold, color = RehabColors.Sage)
                    }
                    Slider(
                        value = uiState.targetRomAngle,
                        onValueChange = { viewModel.updateTargetRomAngle(it) },
                        valueRange = 30f..120f,
                        colors = SliderDefaults.colors(
                            thumbColor = RehabColors.Sage,
                            activeTrackColor = RehabColors.Sage
                        )
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Target Repetitions Slider
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Target Repetitions", style = MaterialTheme.typography.bodyMedium, color = RehabColors.Ink)
                        Text("${uiState.targetRepetitions} reps", fontWeight = FontWeight.Bold, color = RehabColors.Sage)
                    }
                    Slider(
                        value = uiState.targetRepetitions.toFloat(),
                        onValueChange = { viewModel.updateTargetRepetitions(it.toInt()) },
                        valueRange = 1f..50f,
                        colors = SliderDefaults.colors(
                            thumbColor = RehabColors.Sage,
                            activeTrackColor = RehabColors.Sage
                        )
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Hold Duration Slider
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Hold Duration", style = MaterialTheme.typography.bodyMedium, color = RehabColors.Ink)
                        Text(String.format("%.1fs", uiState.holdDurationSec), fontWeight = FontWeight.Bold, color = RehabColors.Sage)
                    }
                    Slider(
                        value = uiState.holdDurationSec,
                        onValueChange = { viewModel.updateHoldDuration(it) },
                        valueRange = 0.25f..3.0f,
                        colors = SliderDefaults.colors(
                            thumbColor = RehabColors.Sage,
                            activeTrackColor = RehabColors.Sage
                        )
                    )
                }
            }

            // Reference Baseline Management FSM Section
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Healthy Leg Calibration FSM",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = RehabColors.Ink
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    AnimatedContent(
                        targetState = uiState.recordingState,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "ReferenceFSMTransition"
                    ) { state ->
                        when (state) {
                            is ReferenceRecordingState.Idle -> {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = "Mount wearable sensor on your healthy thigh. Stand upright and tap below to start.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = RehabColors.Muted,
                                        modifier = Modifier.padding(horizontal = 8.dp)
                                    )
                                    Spacer(modifier = Modifier.height(16.dp))
                                    Button(
                                        onClick = { viewModel.startRecording() },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = RehabColors.Sage)
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Record Reference")
                                    }
                                }
                            }
                            is ReferenceRecordingState.Zeroing -> {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Zeroing reference baseline… Stand still.", style = MaterialTheme.typography.bodyMedium, color = RehabColors.Ink)
                                    Spacer(modifier = Modifier.height(12.dp))
                                    LinearProgressIndicator(
                                        progress = { state.progress },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(8.dp),
                                        color = RehabColors.Sage,
                                        trackColor = RehabColors.PrimaryContainer
                                    )
                                    Spacer(modifier = Modifier.height(16.dp))
                                    OutlinedButton(onClick = { viewModel.cancelRecording() }) {
                                        Text("Cancel")
                                    }
                                }
                            }
                            is ReferenceRecordingState.Recording -> {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Perform one complete repetition on healthy leg", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = RehabColors.Ink)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text("Current Tilt: ${state.currentTiltDeg.toInt()}° | Peak: ${state.recordedPeakDeg.toInt()}°", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = RehabColors.Sage)
                                    Spacer(modifier = Modifier.height(16.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Button(
                                            onClick = { viewModel.finishRecording() },
                                            colors = ButtonDefaults.buttonColors(containerColor = RehabColors.Sage),
                                            shape = RoundedCornerShape(12.dp)
                                        ) {
                                            Text("Finish Recording")
                                        }
                                        OutlinedButton(onClick = { viewModel.cancelRecording() }) {
                                            Text("Cancel")
                                        }
                                    }
                                }
                            }
                            is ReferenceRecordingState.ReferenceReady -> {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Reference Captured!", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = RehabColors.Sage)
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text("Recorded Peak: ${state.recordedPeakDeg.toInt()}°", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = RehabColors.Ink)
                                    Spacer(modifier = Modifier.height(16.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Button(
                                            onClick = { viewModel.saveReference() },
                                            colors = ButtonDefaults.buttonColors(containerColor = RehabColors.Sage),
                                            shape = RoundedCornerShape(12.dp),
                                            enabled = !uiState.isSaving
                                        ) {
                                            if (uiState.isSaving) {
                                                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                                            } else {
                                                Icon(Icons.Default.Save, contentDescription = null)
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Save Reference")
                                            }
                                        }
                                        OutlinedButton(onClick = { viewModel.cancelRecording() }) {
                                            Text("Discard")
                                        }
                                    }
                                }
                            }
                            is ReferenceRecordingState.Saved -> {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = RehabColors.Sage, modifier = Modifier.size(48.dp))
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text("Reference Saved!", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = RehabColors.Ink)
                                    Spacer(modifier = Modifier.height(12.dp))
                                    FilledTonalButton(onClick = { viewModel.startRecording() }) {
                                        Text("Record Again")
                                    }
                                }
                            }
                        }
                    }

                    if (uiState.errorMessage != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(uiState.errorMessage ?: "", color = RehabColors.SaturationAlert, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
