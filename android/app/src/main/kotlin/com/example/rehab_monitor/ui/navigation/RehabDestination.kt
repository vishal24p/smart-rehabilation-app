package com.example.rehab_monitor.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavType
import androidx.navigation.navArgument

sealed class RehabDestination(
    val route: String,
    val title: String,
    val icon: ImageVector? = null,
    val arguments: List<NamedNavArgument> = emptyList()
) {
    data object SessionHome : RehabDestination(
        route = "session_home",
        title = "Home",
        icon = Icons.Default.Home
    )

    data object WorkoutSession : RehabDestination(
        route = "workout_session/{exerciseId}",
        title = "Workout",
        arguments = listOf(
            navArgument("exerciseId") {
                type = NavType.StringType
                defaultValue = "squat"
            }
        )
    ) {
        const val ARG_EXERCISE_ID = "exerciseId"
        fun createRoute(exerciseId: String = "squat"): String = "workout_session/$exerciseId"
    }

    data object LiveSensor : RehabDestination(
        route = "live_sensor?mode={mode}",
        title = "Sensors",
        icon = Icons.Default.Sensors,
        arguments = listOf(
            navArgument("mode") {
                type = NavType.StringType
                defaultValue = "sensor"
            }
        )
    ) {
        const val ARG_MODE = "mode"
        fun createRoute(mode: String = "sensor"): String = "live_sensor?mode=$mode"
    }

    data object ExerciseReference : RehabDestination(
        route = "exercise_reference?exerciseId={exerciseId}",
        title = "Reference",
        icon = Icons.Default.FitnessCenter,
        arguments = listOf(
            navArgument("exerciseId") {
                type = NavType.StringType
                defaultValue = "squat"
            }
        )
    ) {
        const val ARG_EXERCISE_ID = "exerciseId"
        fun createRoute(exerciseId: String = "squat"): String = "exercise_reference?exerciseId=$exerciseId"
    }

    data object Settings : RehabDestination(
        route = "settings",
        title = "Settings",
        icon = Icons.Default.Settings
    )

    companion object {
        val bottomNavDestinations = listOf(
            SessionHome,
            ExerciseReference,
            LiveSensor,
            Settings
        )

        fun fromRoute(route: String?): RehabDestination {
            if (route == null) return SessionHome
            return when {
                route.startsWith("session_home") -> SessionHome
                route.startsWith("workout_session") -> WorkoutSession
                route.startsWith("live_sensor") -> LiveSensor
                route.startsWith("exercise_reference") -> ExerciseReference
                route.startsWith("settings") -> Settings
                else -> SessionHome
            }
        }
    }
}
