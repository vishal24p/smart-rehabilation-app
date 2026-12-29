package com.example.rehab_monitor.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.rehab_monitor.data.ExerciseType
import com.example.rehab_monitor.ui.components.AxisPainterCanvas
import com.example.rehab_monitor.ui.components.GrainSurface
import com.example.rehab_monitor.ui.theme.RehabColors

@Composable
fun WorkoutSessionScreen(
    exerciseId: String = "squat",
    viewModel: WorkoutSessionViewModel = viewModel(
        factory = WorkoutSessionViewModel.provideFactory(LocalContext.current, exerciseId)
    ),
    onNavigateUp: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // BackHandler: prompt confirmation during active or calibrating phases
    val isExerciseRunning = uiState.stage is WorkoutStage.Active || uiState.stage is WorkoutStage.Calibrating
    BackHandler(enabled = true) {
        if (isExerciseRunning) {
            viewModel.requestExit()
        } else {
            onNavigateUp()
        }
    }

    GrainSurface(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Top Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = {
                    if (isExerciseRunning) viewModel.requestExit() else onNavigateUp()
                }) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = RehabColors.Ink)
                }

                Text(
                    text = ExerciseType.fromId(uiState.exerciseId).displayName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = RehabColors.Ink
                )

                IconButton(onClick = { viewModel.requestExit() }) {
                    Icon(Icons.Default.Close, contentDescription = "Exit workout", tint = RehabColors.Muted)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Main Stage Transition Container
            AnimatedContent(
                targetState = uiState.stage,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "WorkoutStageTransition"
            ) { stage ->
                when (stage) {
                    is WorkoutStage.Selection -> {
                        SelectionStageContent(
                            exerciseId = uiState.exerciseId,
                            repTarget = uiState.repTarget,
                            onStart = { viewModel.startSession() },
                            onFinish = {
                                viewModel.finishWorkoutSession()
                            }
                        )
                    }
                    is WorkoutStage.Calibrating -> {
                        CalibratingStageContent(
                            secondsRemaining = stage.secondsRemaining,
                            progress = stage.progress,
                            prompt = stage.prompt,
                            onCancel = { viewModel.endExerciseEarly() }
                        )
                    }
                    is WorkoutStage.Active -> {
                        ActiveStageContent(
                            repetitions = stage.repetitions,
                            target = stage.target,
                            currentAngleDeg = stage.currentAngleDeg,
                            peakAngleDeg = stage.peakAngleDeg,
                            referencePeakDeg = stage.referencePeakDeg,
                            cue = stage.movementCue,
                            onEndExercise = { viewModel.endExerciseEarly() }
                        )
                    }
                    is WorkoutStage.Completed -> {
                        CompletedStageContent(
                            totalReps = stage.totalReps,
                            targetReps = stage.targetReps,
                            peakAngle = stage.peakAngleDeg,
                            durationSec = stage.durationSeconds,
                            onContinue = { viewModel.startExercise(uiState.exerciseId) },
                            onFinish = { viewModel.finishWorkoutSession() }
                        )
                    }
                    is WorkoutStage.Saving -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(300.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Saving exercise results…", style = MaterialTheme.typography.bodyLarge, color = RehabColors.Muted)
                        }
                    }
                    is WorkoutStage.Summary -> {
                        SummaryStageContent(
                            session = stage.session,
                            onDone = onNavigateUp
                        )
                    }
                }
            }
        }
    }

    // Exit Confirmation Dialog
    if (uiState.showExitConfirmation) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissExitConfirmation() },
            title = {
                Text(
                    text = "End exercise early?",
                    fontWeight = FontWeight.Bold,
                    color = RehabColors.Ink
                )
            },
            text = {
                Text(
                    text = "Completed repetitions will be saved. An unfinished repetition will not count.",
                    color = RehabColors.Muted
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.confirmExit()
                        onNavigateUp()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RehabColors.SaturationAlert,
                        contentColor = Color.White
                    )
                ) {
                    Text("End exercise")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissExitConfirmation() }) {
                    Text("Keep exercising", color = RehabColors.Sage)
                }
            }
        )
    }

    // Post Session Summary Dialog
    if (uiState.showSessionSummary) {
        uiState.session?.let { session ->
            SessionSummaryModal(
                session = session,
                onDismiss = {
                    viewModel.dismissSummary()
                    onNavigateUp()
                }
            )
        }
    }
}

@Composable
private fun SelectionStageContent(
    exerciseId: String,
    repTarget: Int,
    onStart: () -> Unit,
    onFinish: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .background(RehabColors.PrimaryContainer, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.FitnessCenter,
                    contentDescription = null,
                    tint = RehabColors.Sage,
                    modifier = Modifier.size(36.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = ExerciseType.fromId(exerciseId).displayName,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = RehabColors.Ink
            )

            Text(
                text = "Target: $repTarget repetitions",
                style = MaterialTheme.typography.bodyMedium,
                color = RehabColors.Muted
            )

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = onStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = RehabColors.Sage,
                    contentColor = Color.White
                )
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Start Exercise", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = onFinish,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("End Session", color = RehabColors.Ink)
            }
        }
    }
}

@Composable
private fun CalibratingStageContent(
    secondsRemaining: Int,
    progress: Float,
    prompt: String,
    onCancel: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Setting session zero",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = RehabColors.Muted
            )

            Spacer(modifier = Modifier.height(20.dp))

            // Large Animated Countdown (3 -> 2 -> 1)
            Text(
                text = "$secondsRemaining",
                fontSize = 80.sp,
                fontWeight = FontWeight.Bold,
                color = RehabColors.Sage,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = prompt,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = RehabColors.Ink
            )

            Spacer(modifier = Modifier.height(20.dp))

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp),
                color = RehabColors.Sage,
                trackColor = RehabColors.PrimaryContainer
            )

            Spacer(modifier = Modifier.height(28.dp))

            OutlinedButton(
                onClick = onCancel,
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Cancel", color = RehabColors.Muted)
            }
        }
    }
}

@Composable
private fun ActiveStageContent(
    repetitions: Int,
    target: Int,
    currentAngleDeg: Float,
    peakAngleDeg: Float,
    referencePeakDeg: Float,
    cue: String,
    onEndExercise: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Repetition Counter Display Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "REPETITIONS",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = RehabColors.Muted
                )
                Text(
                    text = "$repetitions / $target",
                    fontSize = 48.sp,
                    fontWeight = FontWeight.Bold,
                    color = RehabColors.Sage
                )

                // Cue Banner
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(RehabColors.PrimaryContainer, RoundedCornerShape(10.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = cue,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = RehabColors.Ink
                    )
                }
            }
        }

        // Dynamic ROM Arc Gauge using AxisPainterCanvas
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Kinematics Range of Motion",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = RehabColors.Ink
                )

                Spacer(modifier = Modifier.height(8.dp))

                Box(
                    modifier = Modifier
                        .size(240.dp)
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    AxisPainterCanvas(
                        currentAngle = currentAngleDeg,
                        targetMinRom = 10f,
                        targetMaxRom = referencePeakDeg,
                        referenceLimits = Pair(10f, referencePeakDeg),
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Real-time Metrics Grid
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    MetricBox(label = "Tilt", value = "${currentAngleDeg.toInt()}°")
                    MetricBox(label = "Peak ROM", value = "${peakAngleDeg.toInt()}°")
                    MetricBox(label = "Target Ref", value = "${referencePeakDeg.toInt()}°")
                    MetricBox(label = "Difference", value = "${(peakAngleDeg - referencePeakDeg).toInt()}°")
                }
            }
        }

        // Primary End Exercise Button
        Button(
            onClick = onEndExercise,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = RehabColors.SaturationAlert,
                contentColor = Color.White
            )
        ) {
            Icon(Icons.Default.Stop, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("End Exercise", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun MetricBox(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = RehabColors.Muted)
        Text(text = value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = RehabColors.Ink)
    }
}

@Composable
private fun CompletedStageContent(
    totalReps: Int,
    targetReps: Int,
    peakAngle: Float,
    durationSec: Long,
    onContinue: () -> Unit,
    onFinish: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = null,
                tint = RehabColors.Sage,
                modifier = Modifier.size(56.dp)
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "Exercise Complete!",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = RehabColors.Ink
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "$totalReps of $targetReps repetitions recorded in ${durationSec}s",
                style = MaterialTheme.typography.bodyMedium,
                color = RehabColors.Muted
            )

            Spacer(modifier = Modifier.height(20.dp))

            Button(
                onClick = onContinue,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = RehabColors.Sage)
            ) {
                Text("Repeat / Another Exercise")
            }

            Spacer(modifier = Modifier.height(8.dp))

            FilledTonalButton(
                onClick = onFinish,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Conclude Session")
            }
        }
    }
}

@Composable
private fun SummaryStageContent(
    session: com.example.rehab_monitor.data.WorkoutSessionRecord,
    onDone: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Session Summary",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = RehabColors.Ink
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "${session.totalReps} total repetitions across ${session.exercises.size} exercises",
                style = MaterialTheme.typography.bodyMedium,
                color = RehabColors.Muted
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Thigh movement measurements, not knee angle. Prototype estimates.",
                style = MaterialTheme.typography.labelSmall,
                color = RehabColors.Muted
            )

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = onDone,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = RehabColors.Sage)
            ) {
                Text("Done")
            }
        }
    }
}

@Composable
private fun SessionSummaryModal(
    session: com.example.rehab_monitor.data.WorkoutSessionRecord,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .padding(vertical = 24.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Session Completed",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = RehabColors.Ink
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "Total Repetitions: ${session.totalReps}",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = RehabColors.Sage
                )

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "Exercises completed: ${session.exercises.size}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = RehabColors.Muted
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "Thigh movement measurements, not knee angle. Prototype estimates.",
                    style = MaterialTheme.typography.labelSmall,
                    color = RehabColors.Muted
                )

                Spacer(modifier = Modifier.height(20.dp))

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = RehabColors.Sage)
                ) {
                    Text("Close")
                }
            }
        }
    }
}
