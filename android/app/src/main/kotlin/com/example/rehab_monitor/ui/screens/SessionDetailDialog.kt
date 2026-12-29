package com.example.rehab_monitor.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.rehab_monitor.data.ExerciseOutcome
import com.example.rehab_monitor.data.WorkoutAttemptRecord
import com.example.rehab_monitor.data.WorkoutSessionRecord
import com.example.rehab_monitor.ui.theme.RehabColors

@Composable
fun SessionDetailDialog(
    session: WorkoutSessionRecord,
    onDismiss: () -> Unit,
    onCloseSession: (WorkoutSessionRecord) -> Unit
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
                    .padding(20.dp)
            ) {
                // Header Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Session Details",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = RehabColors.Ink
                        )
                        Text(
                            text = session.startedAt.take(10) + " • " + session.startedAt.substring(11, 16),
                            style = MaterialTheme.typography.bodyMedium,
                            color = RehabColors.Muted
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close dialog",
                            tint = RehabColors.Ink
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Total Reps Badge
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(RehabColors.PrimaryContainer, RoundedCornerShape(12.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Total Repetitions",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = RehabColors.Ink
                    )
                    Text(
                        text = "${session.totalReps} reps",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = RehabColors.Sage
                    )
                }

                // Unfinished Banner
                if (session.isUnfinished) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF4E5)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = Color(0xFFE65100),
                                modifier = Modifier.padding(end = 8.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Session left unfinished",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    color = Color(0xFFE65100)
                                )
                                Text(
                                    text = "Completed reps are saved.",
                                    fontSize = 12.sp,
                                    color = Color(0xFF8D3B00)
                                )
                            }
                            FilledTonalButton(
                                onClick = { onCloseSession(session) },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = Color(0xFFE65100),
                                    contentColor = Color.White
                                )
                            ) {
                                Text("Close", fontSize = 12.sp)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Exercise Breakdown List
                Text(
                    text = "Exercise Breakdown (${session.exercises.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = RehabColors.Ink
                )

                Spacer(modifier = Modifier.height(8.dp))

                if (session.exercises.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No exercise attempts recorded in this session.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RehabColors.Muted
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(session.exercises) { attempt ->
                            ExerciseAttemptItem(attempt)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Clinical Disclaimer
                Text(
                    text = "Thigh movement measurements, not knee angle. Prototype estimates.",
                    style = MaterialTheme.typography.labelSmall,
                    color = RehabColors.Muted
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Done", color = RehabColors.Sage, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExerciseAttemptItem(attempt: WorkoutAttemptRecord) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFF9FAF9))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = attempt.exerciseName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = RehabColors.Ink
                )
                val (outcomeColor, outcomeBg) = when (attempt.result.outcome) {
                    ExerciseOutcome.TARGET_REACHED -> Pair(RehabColors.Sage, RehabColors.PrimaryContainer)
                    ExerciseOutcome.ENDED_EARLY -> Pair(Color(0xFFE65100), Color(0xFFFFF3E0))
                    ExerciseOutcome.INTERRUPTED -> Pair(RehabColors.SaturationAlert, Color(0xFFFFEBEE))
                }
                Box(
                    modifier = Modifier
                        .background(outcomeBg, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = attempt.result.outcome.label,
                        color = outcomeColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricText(label = "Reps", value = "${attempt.result.repetitions} / ${attempt.result.repTarget}")
                MetricText(label = "Duration", value = "${attempt.result.activeSeconds.toInt()}s")
                MetricText(label = "Peak ROM", value = attempt.result.latestPeakDeg?.let { "${it.toInt()}°" } ?: "--")
                MetricText(label = "Ref Diff", value = attempt.result.differenceDeg?.let { "${it.toInt()}°" } ?: "--")
            }
        }
    }
}

@Composable
private fun MetricText(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = RehabColors.Muted)
        Text(text = value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = RehabColors.Ink)
    }
}
