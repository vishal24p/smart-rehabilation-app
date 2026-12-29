package com.example.rehab_monitor.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.rehab_monitor.ui.theme.RehabColors
import com.example.rehab_monitor.ui.theme.RehabTheme

@Composable
fun RehabApp() {
    RehabTheme {
        val navController = rememberNavController()
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = navBackStackEntry?.destination?.route

        // Determine if bottom navigation / rail should be visible
        val isWorkoutActive = currentRoute?.startsWith("workout_session") == true

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isWideScreen = maxWidth >= 600.dp

            if (isWideScreen && !isWorkoutActive) {
                // Wide Screen Adaptive Layout with NavigationRail
                Row(modifier = Modifier.fillMaxSize()) {
                    NavigationRail(
                        containerColor = RehabColors.SurfaceWhite,
                        contentColor = RehabColors.Ink,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        RehabDestination.bottomNavDestinations.forEach { dest ->
                            val selected = currentRoute?.startsWith(dest.route) == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(dest.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    dest.icon?.let { icon ->
                                        Icon(icon, contentDescription = dest.title)
                                    }
                                },
                                label = { Text(dest.title) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = RehabColors.Sage,
                                    selectedTextColor = RehabColors.Sage,
                                    indicatorColor = RehabColors.PrimaryContainer,
                                    unselectedIconColor = RehabColors.Muted,
                                    unselectedTextColor = RehabColors.Muted
                                )
                            )
                        }
                    }

                    VerticalDivider(color = RehabColors.Line, thickness = 1.dp)

                    RehabNavGraph(
                        navController = navController,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else {
                // Mobile-First Scaffold with Bottom NavigationBar
                Scaffold(
                    bottomBar = {
                        if (!isWorkoutActive) {
                            NavigationBar(
                                containerColor = RehabColors.SurfaceWhite,
                                tonalElevation = 3.dp
                            ) {
                                RehabDestination.bottomNavDestinations.forEach { dest ->
                                    val selected = currentRoute?.startsWith(dest.route) == true
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = {
                                            navController.navigate(dest.route) {
                                                popUpTo(navController.graph.findStartDestination().id) {
                                                    saveState = true
                                                }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        },
                                        icon = {
                                            dest.icon?.let { icon ->
                                                Icon(icon, contentDescription = dest.title)
                                            }
                                        },
                                        label = { Text(dest.title) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = RehabColors.Sage,
                                            selectedTextColor = RehabColors.Sage,
                                            indicatorColor = RehabColors.PrimaryContainer,
                                            unselectedIconColor = RehabColors.Muted,
                                            unselectedTextColor = RehabColors.Muted
                                        )
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    RehabNavGraph(
                        navController = navController,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    )
                }
            }
        }
    }
}
