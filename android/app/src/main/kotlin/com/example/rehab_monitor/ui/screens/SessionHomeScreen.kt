package com.example.rehab_monitor.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.rehab_monitor.data.ExerciseType
import com.example.rehab_monitor.data.WorkoutSessionRecord
import com.example.rehab_monitor.ui.components.GrainSurface
import com.example.rehab_monitor.ui.theme.RehabColors
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale

@Composable
fun SessionHomeScreen(
    viewModel: HomeViewModel = viewModel(factory = HomeViewModel.provideFactory(LocalContext.current)),
    onNavigateToWorkout: (String) -> Unit,
    onNavigateToLiveSensor: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    GrainSurface(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. App Header & Wearable Connection Badge
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "rehab",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = RehabColors.Ink
                        )
                        Text(
                            text = "Smart Rehabilitation Monitor",
                            style = MaterialTheme.typography.bodySmall,
                            color = RehabColors.Muted
                        )
                    }

                    // Connection Badge
                    WearableConnectionBadge(
                        status = uiState.connectionState,
                        message = uiState.connectionMessage,
                        isConnecting = uiState.isConnecting,
                        onToggle = { viewModel.toggleConnection(context) }
                    )
                }
            }

            // 2. Session Start Header Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text(
                            text = "Your session",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = RehabColors.Ink
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Choose your exercises, one at a time. Your results are saved here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RehabColors.Muted
                        )
                        Spacer(modifier = Modifier.height(14.dp))

                        // Exercise Selection Cards (Squat, Sit-to-stand, Knee extension)
                        ExerciseType.entries.forEach { exercise ->
                            val target = uiState.repTargets[exercise] ?: exercise.defaultTarget
                            ExerciseSelectionCard(
                                exercise = exercise,
                                targetReps = target,
                                onClick = {
                                    viewModel.selectExercise(exercise.id)
                                    onNavigateToWorkout(exercise.id)
                                }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // Launch Buttons Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { onNavigateToWorkout(uiState.selectedExerciseId) },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = RehabColors.Sage,
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Start session")
                            }

                            FilledTonalButton(
                                onClick = { onNavigateToLiveSensor("gait") },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = RehabColors.PrimaryContainer,
                                    contentColor = RehabColors.Ink
                                )
                            ) {
                                Icon(Icons.Default.DirectionsWalk, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Gait analysis")
                            }
                        }
                    }
                }
            }

            // 3. Calendar Month Section
            item {
                CalendarMonthSection(
                    selectedYear = uiState.selectedYear,
                    selectedMonth = uiState.selectedMonth,
                    selectedDay = uiState.selectedDay,
                    sessionCounts = uiState.sessionCountsByDate,
                    onSelectDate = { year, month, day -> viewModel.selectDate(year, month, day) },
                    onChangeMonth = { delta -> viewModel.changeMonth(delta) }
                )
            }

            // 4. Session History Header & List
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Session history (${uiState.filteredSessions.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = RehabColors.Ink
                    )
                    if (uiState.isLoadingHistory) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = RehabColors.Sage)
                    } else {
                        IconButton(onClick = { viewModel.loadHistory() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Reload history", tint = RehabColors.Muted)
                        }
                    }
                }
            }

            if (uiState.historyError != null) {
                item {
                    Text(
                        text = uiState.historyError ?: "",
                        color = RehabColors.SaturationAlert,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else if (uiState.filteredSessions.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No sessions found for selected date.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RehabColors.Muted
                        )
                    }
                }
            } else {
                items(uiState.filteredSessions) { session ->
                    SessionHistoryCard(
                        session = session,
                        onClick = { viewModel.selectSessionDetail(session) }
                    )
                }
            }
        }
    }

    // Session Detail Dialog
    uiState.selectedSessionForDetail?.let { session ->
        SessionDetailDialog(
            session = session,
            onDismiss = { viewModel.selectSessionDetail(null) },
            onCloseSession = { viewModel.closeUnfinishedSession(it) }
        )
    }
}

@Composable
private fun WearableConnectionBadge(
    status: WearableStatus,
    message: String,
    isConnecting: Boolean,
    onToggle: () -> Unit
) {
    val (dotColor, badgeBg, label) = when (status) {
        WearableStatus.LIVE -> Triple(Color(0xFF2E7D32), RehabColors.PrimaryContainer, "Live")
        WearableStatus.CONNECTING -> Triple(Color(0xFFE65100), Color(0xFFFFF3E0), "Connecting…")
        WearableStatus.ERROR -> Triple(RehabColors.SaturationAlert, Color(0xFFFFEBEE), "Error")
        WearableStatus.DISCONNECTED, WearableStatus.IDLE -> Triple(RehabColors.Muted, Color(0xFFF0F2F0), "Disconnected")
    }

    Row(
        modifier = Modifier
            .background(badgeBg, RoundedCornerShape(20.dp))
            .clickable { onToggle() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(dotColor, CircleShape)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = RehabColors.Ink
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = if (status == WearableStatus.LIVE || status == WearableStatus.CONNECTING) "Disconnect" else "Connect",
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = RehabColors.Sage
        )
    }
}

@Composable
private fun ExerciseSelectionCard(
    exercise: ExerciseType,
    targetReps: Int,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFF7F9F7))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(RehabColors.PrimaryContainer, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.FitnessCenter,
                        contentDescription = null,
                        tint = RehabColors.Sage,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = exercise.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = RehabColors.Ink
                    )
                    Text(
                        text = "$targetReps repetitions target",
                        style = MaterialTheme.typography.bodySmall,
                        color = RehabColors.Muted
                    )
                }
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = "Select ${exercise.displayName}",
                tint = RehabColors.Muted
            )
        }
    }
}

@Composable
private fun CalendarMonthSection(
    selectedYear: Int,
    selectedMonth: Int,
    selectedDay: Int,
    sessionCounts: Map<String, Int>,
    onSelectDate: (Int, Int, Int) -> Unit,
    onChangeMonth: (Int) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Month Header
            val monthName = DateFormatSymbols.getInstance().months[selectedMonth]
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$monthName $selectedYear",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = RehabColors.Ink
                )
                Row {
                    IconButton(onClick = { onChangeMonth(-1) }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.ChevronLeft, contentDescription = "Previous Month", tint = RehabColors.Ink)
                    }
                    IconButton(onClick = { onChangeMonth(1) }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.ChevronRight, contentDescription = "Next Month", tint = RehabColors.Ink)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Weekdays
            val weekdays = listOf("M", "T", "W", "T", "F", "S", "S")
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                weekdays.forEach { day ->
                    Text(
                        text = day,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = RehabColors.Muted,
                        modifier = Modifier.width(36.dp),
                        textAlign = TextAlign.Center
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Days Grid
            val cal = Calendar.getInstance().apply {
                set(Calendar.YEAR, selectedYear)
                set(Calendar.MONTH, selectedMonth)
                set(Calendar.DAY_OF_MONTH, 1)
            }
            val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
            // Monday is 2 in Calendar, convert to 0-based with Monday = 0
            val firstDayOfWeek = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7

            var currentDay = 1
            for (week in 0..5) {
                if (currentDay > daysInMonth) break
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    for (dayOfWeek in 0..6) {
                        if ((week == 0 && dayOfWeek < firstDayOfWeek) || currentDay > daysInMonth) {
                            Spacer(modifier = Modifier.width(36.dp))
                        } else {
                            val dayNum = currentDay
                            val dateKey = String.format(Locale.ROOT, "%04d-%02d-%02d", selectedYear, selectedMonth + 1, dayNum)
                            val hasSession = (sessionCounts[dateKey] ?: 0) > 0
                            val isSelected = (dayNum == selectedDay)

                            Column(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(if (isSelected) RehabColors.PrimaryContainer else Color.Transparent)
                                    .clickable { onSelectDate(selectedYear, selectedMonth, dayNum) },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = "$dayNum",
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) RehabColors.Sage else RehabColors.Ink
                                )
                                if (hasSession) {
                                    Box(
                                        modifier = Modifier
                                            .size(4.dp)
                                            .background(RehabColors.Sage, CircleShape)
                                    )
                                } else {
                                    Spacer(modifier = Modifier.height(4.dp))
                                }
                            }
                            currentDay++
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionHistoryCard(
    session: WorkoutSessionRecord,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = RehabColors.SurfaceWhite),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = session.startedAt.take(10) + "  " + session.startedAt.substring(11, 16),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = RehabColors.Ink
                    )
                    if (session.isUnfinished) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .background(Color(0xFFFFF3E0), RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text("Unfinished", fontSize = 10.sp, color = Color(0xFFE65100), fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${session.totalReps} total repetitions • ${session.exercises.size} exercises",
                    style = MaterialTheme.typography.bodySmall,
                    color = RehabColors.Muted
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = "View session details",
                tint = RehabColors.Muted
            )
        }
    }
}
