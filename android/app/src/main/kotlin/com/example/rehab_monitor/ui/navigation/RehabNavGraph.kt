package com.example.rehab_monitor.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.example.rehab_monitor.ui.screens.ExerciseReferenceScreen
import com.example.rehab_monitor.ui.screens.LiveSensorScreen
import com.example.rehab_monitor.ui.screens.SessionHomeScreen
import com.example.rehab_monitor.ui.screens.SettingsScreen
import com.example.rehab_monitor.ui.screens.WorkoutSessionScreen

@Composable
fun RehabNavGraph(
    navController: NavHostController,
    modifier: Modifier = Modifier
) {
    NavHost(
        navController = navController,
        startDestination = RehabDestination.SessionHome.route,
        modifier = modifier,
        enterTransition = { fadeIn(tween(250)) },
        exitTransition = { fadeOut(tween(250)) },
        popEnterTransition = { fadeIn(tween(250)) },
        popExitTransition = { fadeOut(tween(250)) }
    ) {
        // 1. Session Home
        composable(
            route = RehabDestination.SessionHome.route
        ) {
            SessionHomeScreen(
                onNavigateToWorkout = { exerciseId ->
                    navController.navigate(RehabDestination.WorkoutSession.createRoute(exerciseId))
                },
                onNavigateToLiveSensor = { mode ->
                    navController.navigate(RehabDestination.LiveSensor.createRoute(mode))
                }
            )
        }

        // 2. Workout Session (Slide transitions for clinical workflow)
        composable(
            route = RehabDestination.WorkoutSession.route,
            arguments = RehabDestination.WorkoutSession.arguments,
            enterTransition = {
                slideIntoContainer(
                    AnimatedContentTransitionScope.SlideDirection.Start,
                    animationSpec = tween(300)
                ) + fadeIn(tween(300))
            },
            exitTransition = {
                slideOutOfContainer(
                    AnimatedContentTransitionScope.SlideDirection.Start,
                    animationSpec = tween(300)
                ) + fadeOut(tween(300))
            },
            popEnterTransition = {
                slideIntoContainer(
                    AnimatedContentTransitionScope.SlideDirection.End,
                    animationSpec = tween(300)
                ) + fadeIn(tween(300))
            },
            popExitTransition = {
                slideOutOfContainer(
                    AnimatedContentTransitionScope.SlideDirection.End,
                    animationSpec = tween(300)
                ) + fadeOut(tween(300))
            }
        ) { backStackEntry ->
            val exerciseId = backStackEntry.arguments?.getString(RehabDestination.WorkoutSession.ARG_EXERCISE_ID) ?: "squat"
            WorkoutSessionScreen(
                exerciseId = exerciseId,
                onNavigateUp = { navController.popBackStack() }
            )
        }

        // 3. Live Sensor
        composable(
            route = RehabDestination.LiveSensor.route,
            arguments = RehabDestination.LiveSensor.arguments
        ) { backStackEntry ->
            val mode = backStackEntry.arguments?.getString(RehabDestination.LiveSensor.ARG_MODE) ?: "sensor"
            LiveSensorScreen(
                mode = mode,
                onNavigateUp = { navController.popBackStack() }
            )
        }

        // 4. Exercise Reference
        composable(
            route = RehabDestination.ExerciseReference.route,
            arguments = RehabDestination.ExerciseReference.arguments
        ) { backStackEntry ->
            val exerciseId = backStackEntry.arguments?.getString(RehabDestination.ExerciseReference.ARG_EXERCISE_ID) ?: "squat"
            ExerciseReferenceScreen(
                exerciseId = exerciseId
            )
        }

        // 5. Settings
        composable(
            route = RehabDestination.Settings.route
        ) {
            SettingsScreen()
        }
    }
}
