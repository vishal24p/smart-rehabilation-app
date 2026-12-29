package com.example.rehab_monitor.ui

import com.example.rehab_monitor.ui.navigation.RehabDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationTest {

    @Test
    fun `WorkoutSession createRoute formats exerciseId path argument correctly`() {
        assertEquals("workout_session/knee_extension", RehabDestination.WorkoutSession.createRoute("knee_extension"))
        assertEquals("workout_session/squat", RehabDestination.WorkoutSession.createRoute("squat"))
        assertEquals("workout_session/sit_to_stand", RehabDestination.WorkoutSession.createRoute("sit_to_stand"))
    }

    @Test
    fun `LiveSensor createRoute formats mode query parameter correctly`() {
        assertEquals("live_sensor?mode=sensor", RehabDestination.LiveSensor.createRoute("sensor"))
        assertEquals("live_sensor?mode=gait", RehabDestination.LiveSensor.createRoute("gait"))
    }

    @Test
    fun `ExerciseReference createRoute formats exerciseId query parameter correctly`() {
        assertEquals("exercise_reference?exerciseId=knee_extension", RehabDestination.ExerciseReference.createRoute("knee_extension"))
        assertEquals("exercise_reference?exerciseId=squat", RehabDestination.ExerciseReference.createRoute("squat"))
    }

    @Test
    fun `fromRoute resolves matching destinations across all application paths`() {
        assertEquals(RehabDestination.SessionHome, RehabDestination.fromRoute("session_home"))
        assertEquals(RehabDestination.WorkoutSession, RehabDestination.fromRoute("workout_session/knee_extension"))
        assertEquals(RehabDestination.LiveSensor, RehabDestination.fromRoute("live_sensor?mode=sensor"))
        assertEquals(RehabDestination.ExerciseReference, RehabDestination.fromRoute("exercise_reference?exerciseId=squat"))
        assertEquals(RehabDestination.Settings, RehabDestination.fromRoute("settings"))
    }

    @Test
    fun `fromRoute defaults to SessionHome when null or unknown route is supplied`() {
        assertEquals(RehabDestination.SessionHome, RehabDestination.fromRoute(null))
        assertEquals(RehabDestination.SessionHome, RehabDestination.fromRoute("unknown_random_route"))
    }

    @Test
    fun `bottomNavDestinations contains expected items with icons and titles`() {
        val navItems = RehabDestination.bottomNavDestinations
        assertEquals(4, navItems.size)
        assertTrue(navItems.contains(RehabDestination.SessionHome))
        assertTrue(navItems.contains(RehabDestination.ExerciseReference))
        assertTrue(navItems.contains(RehabDestination.LiveSensor))
        assertTrue(navItems.contains(RehabDestination.Settings))

        navItems.forEach { item ->
            assertNotNull(item.icon)
            assertTrue(item.title.isNotBlank())
        }
    }
}
