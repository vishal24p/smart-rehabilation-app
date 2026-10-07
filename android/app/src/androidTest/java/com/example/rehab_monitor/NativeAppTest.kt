package com.example.rehab_monitor

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.example.rehab_monitor.ui.RehabApp
import com.example.rehab_monitor.ui.RehabTheme
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import java.util.UUID

class NativeAppTest {
    @get:Rule val compose = createComposeRule()
    @Test fun firstLaunchShowsFourDestinationsAndEmptyStorage() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = RehabStore(ExerciseReferenceStore(context, "native_empty_${UUID.randomUUID()}.db"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            assertTrue(store.loadReferences().isEmpty())
            assertTrue(store.loadSessions().isEmpty())
            assertNull(store.loadGait())
            val controller = WearableController(scope, {}, { null }, { error("No sensor connected") }, {}, { 0 })
            compose.setContent { RehabTheme { RehabApp(controller, store) } }
            compose.waitUntil(5000) { compose.onAllNodesWithText("No sessions yet").fetchSemanticsNodes().isNotEmpty() }
            for (label in listOf("Home", "Register", "Sensors", "Settings")) compose.onAllNodesWithText(label)[0].assertIsDisplayed()
            compose.onNodeWithText("No sessions yet").assertIsDisplayed()
        } finally { store.close(); scope.cancel() }
    }
    @Test fun existingVersionFourDatabaseReloadsThroughNativeModels() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "native_reload_${UUID.randomUUID()}.db"
        val reference = ExerciseReference("squat", 70.0, 42.0, 10.0, "2026-10-06T06:00:00Z")
        val session = WorkoutSession("saved", Instant.parse("2026-10-06T12:00:00Z"))
        ExerciseReferenceStore(context, name).use { native ->
            native.save(reference.toJson())
            native.saveSettings(AppSettings("left", repTargets = mapOf("squat" to 20, "sit_to_stand" to 5)).toJson())
            native.saveSession(session.toJson())
            assertEquals(4, native.readableDatabase.version)
        }
        val store = RehabStore(ExerciseReferenceStore(context, name))
        try {
            assertEquals(listOf(reference), store.loadReferences())
            assertEquals("left", store.loadSettings().injuredLeg)
            assertEquals(20, store.loadSettings().repTargets["squat"])
            assertEquals(listOf(session), store.loadSessions())
        } finally { store.close() }
    }
}
