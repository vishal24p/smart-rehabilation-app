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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.rehab_monitor.RehabStore
import com.example.rehab_monitor.WearableController
import com.example.rehab_monitor.WorkoutController
import kotlinx.coroutines.launch

@Composable fun RehabApp(connection: WearableController, store: RehabStore) {
    var destination by rememberSaveable { mutableIntStateOf(0) }
    var workout by remember { mutableStateOf<WorkoutController?>(null) }
    var gait by rememberSaveable { mutableStateOf(false) }
    var reviewing by remember { mutableStateOf(false) }
    val savedScreens = rememberSaveableStateHolder()
    val labels = listOf("Home", "Register", "Sensors", "Settings")
    val icons = listOf(Icons.Default.Home, Icons.Default.Add, Icons.Default.Info, Icons.Default.Settings)
    val scope = rememberCoroutineScope()
    fun navigate(next: Int) {
        if (destination == next || workout != null || gait || reviewing) return
        scope.launch { if (destination != 0) connection.disconnect(); destination = next }
    }
    BackHandler(destination != 0 || gait) {
        if (gait) scope.launch { connection.disconnect(); gait = false } else navigate(0)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing, bottomBar = {
            if (!wide && workout == null && !gait && !reviewing) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                labels.forEachIndexed { index, label ->
                    NavigationBarItem(selected = destination == index, onClick = { navigate(index) },
                        icon = { Icon(icons[index], contentDescription = null) }, label = { Text(label) })
                }
            }
        }) { padding ->
            Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                if (wide && workout == null && !gait && !reviewing) NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                    labels.forEachIndexed { index, label ->
                        NavigationRailItem(selected = destination == index, onClick = { navigate(index) },
                            icon = { Icon(icons[index], contentDescription = null) }, label = { Text(label) })
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    val route = if (workout != null) "workout" else if (gait) "gait" else "tab-$destination"
                    savedScreens.SaveableStateProvider(route) {
                        val scroll = rememberScrollState()
                        val routeChanged: () -> Unit = { scope.launch { scroll.scrollTo(0) }; Unit }
                        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().fillMaxHeight().verticalScroll(scroll).padding(24.dp).imePadding(),
                            verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            when {
                                workout != null -> WorkoutSessionScreen(workout!!, store, onFinished = { workout = null }, onRouteChanged = routeChanged)
                                gait -> { Text("Gait analysis", style = MaterialTheme.typography.headlineMedium); Text("Connect your wearable to begin.") }
                                destination == 0 -> SessionHomeScreen(connection, store, onWorkout = { workout = it }, onGait = { gait = true },
                                    onReviewingChanged = { reviewing = it }, onRouteChanged = routeChanged)
                                else -> {
                                    Text(labels[destination], style = MaterialTheme.typography.headlineMedium)
                                    when (destination) {
                                        1 -> ExerciseReferenceScreen(connection, store)
                                        2 -> LiveSensorScreen(connection, store)
                                        3 -> SettingsScreen(connection, store)
                                        else -> Text("Connect your wearable to begin.", style = MaterialTheme.typography.bodyLarge)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
