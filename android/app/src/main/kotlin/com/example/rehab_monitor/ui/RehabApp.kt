package com.example.rehab_monitor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.rehab_monitor.RehabStore
import com.example.rehab_monitor.WearableController
import com.example.rehab_monitor.WorkoutSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable fun RehabApp(connection: WearableController, store: RehabStore) {
    var destination by rememberSaveable { mutableIntStateOf(0) }
    val labels = listOf("Home", "Register", "Sensors", "Settings")
    val icons = listOf(Icons.Default.Home, Icons.Default.Add, Icons.Default.Info, Icons.Default.Settings)
    val scope = rememberCoroutineScope()
    fun navigate(next: Int) {
        if (destination == next) return
        scope.launch { if (destination != 0) connection.disconnect(); destination = next }
    }
    BackHandler(destination != 0) { navigate(0) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing, bottomBar = {
            if (!wide) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                labels.forEachIndexed { index, label ->
                    NavigationBarItem(selected = destination == index, onClick = { navigate(index) },
                        icon = { Icon(icons[index], contentDescription = null) }, label = { Text(label) })
                }
            }
        }) { padding ->
            Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                if (wide) NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                    labels.forEachIndexed { index, label ->
                        NavigationRailItem(selected = destination == index, onClick = { navigate(index) },
                            icon = { Icon(icons[index], contentDescription = null) }, label = { Text(label) })
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(24.dp).imePadding(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(labels[destination], style = MaterialTheme.typography.headlineMedium)
                    when (destination) {
                        0 -> NativeHomeSummary(store)
                        1 -> ExerciseReferenceScreen(connection, store)
                        3 -> SettingsScreen(connection, store)
                        else -> Text("Connect your wearable to begin.", style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}

@Composable private fun NativeHomeSummary(store: RehabStore) {
    var sessions by remember { mutableStateOf<List<WorkoutSession>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(store, reload) {
        try { sessions = store.loadSessions(); error = null }
        catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = "Could not load saved sessions. Retry."
        }
    }
    when {
        error != null -> { Text(error!!); Button(onClick = { reload++ }) { Text("Retry") } }
        sessions == null -> CircularProgressIndicator()
        sessions!!.isEmpty() -> Text("No sessions yet")
        else -> sessions!!.forEach { Text("${it.startedAt.atZone(java.time.ZoneId.systemDefault()).toLocalDate()} · ${it.totalReps} repetitions") }
    }
}
