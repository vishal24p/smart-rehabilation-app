package com.example.rehab_monitor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.example.rehab_monitor.ui.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ReferenceSettingsScreenTest {
    @get:Rule val compose = createComposeRule()
    private fun commandResponse(thigh: ThighAnalytics) = JSONObject(RehabAnalytics(RehabState.setup, null, 0.0, thigh = thigh).toJson()).toString()
    private fun sampleEvent(thigh: ThighAnalytics) = JSONObject(SensorSample(1, false, listOf(0.0, 0.0, 1.0),
        listOf(0.0, 0.0, 0.0), null, null, 12, 11, true).toJson() + mapOf("type" to "sample",
        "analytics" to RehabAnalytics(RehabState.setup, null, 0.0, thigh = thigh).toJson())).toString()

    @Test fun shippedThemeUsesSystemSansWithHeavierRolesAndUnchangedSizes() {
        lateinit var actual: Typography
        compose.setContent { RehabTheme { actual = MaterialTheme.typography } }
        compose.runOnIdle {
            val defaults = Typography()
            val bodies = listOf(actual.bodyLarge to defaults.bodyLarge, actual.bodyMedium to defaults.bodyMedium,
                actual.bodySmall to defaults.bodySmall, actual.labelLarge to defaults.labelLarge,
                actual.labelMedium to defaults.labelMedium, actual.labelSmall to defaults.labelSmall)
            val headings = listOf(actual.displayLarge to defaults.displayLarge, actual.displayMedium to defaults.displayMedium,
                actual.displaySmall to defaults.displaySmall, actual.headlineLarge to defaults.headlineLarge,
                actual.headlineMedium to defaults.headlineMedium, actual.headlineSmall to defaults.headlineSmall,
                actual.titleLarge to defaults.titleLarge, actual.titleMedium to defaults.titleMedium, actual.titleSmall to defaults.titleSmall)
            for ((style, original) in bodies + headings) {
                assertEquals(FontFamily.SansSerif, style.fontFamily)
                assertEquals(original.fontSize, style.fontSize)
                assertEquals(original.lineHeight, style.lineHeight)
            }
            bodies.forEach { assertEquals(FontWeight.Medium, it.first.fontWeight) }
            headings.forEach { assertEquals(FontWeight.SemiBold, it.first.fontWeight) }
        }
    }

    @Test fun settingsChildBackWaitsForCommandsAndFailedCancelThenRetriesWithoutSaving() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val begin = CompletableDeferred<String>()
        val finish = CompletableDeferred<String>()
        val cancel = CompletableDeferred<String>()
        val commands = mutableListOf<String>()
        var failCancel = true
        var stops = 0
        var writes = 0
        var child = false
        var routes = 0
        lateinit var back: OnBackPressedDispatcher
        val settings = SettingsScreenState({ AppSettings() }, { it }); settings.load()
        val saved = ExerciseReference("squat", 45.0, 27.0, 6.75, "2026-10-06T00:00:00Z")
        val reference = ReferenceScreenState("squat", { listOf(saved) }, { writes++; it })
        val connection = WearableController(scope, {}, { stops++; null }, {
            commands.add(it["action"] as String)
            when (it["action"]) {
                "thigh_reference_begin" -> begin.await()
                "thigh_reference_finish" -> finish.await()
                else -> if (failCancel) error("Cancel failed. Retry.") else cancel.await()
            }
        }, {}, { 0 })
        try {
            compose.setContent { RehabTheme {
                back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
                Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
                    SettingsRouteContent(connection, settings, { reference }, { child = it }, { routes++ })
                }
            } }
            compose.onNodeWithTag("squat-rep-target").performScrollTo().performTextReplacement("14")
            compose.onNodeWithText("Register exercise").performScrollTo().performClick()
            compose.waitUntil(5000) { child }
            compose.runOnIdle { connection.connect(); connection.acceptEvent(sampleEvent(ThighAnalytics("idle"))) }
            compose.onNodeWithText("Re-record reference").performScrollTo().performClick()
            compose.onNodeWithText("Back to Settings").performScrollTo().assertIsNotEnabled()
            compose.runOnIdle { back.onBackPressed() }
            assertTrue(child); assertEquals(listOf("thigh_reference_begin"), commands)
            begin.complete(commandResponse(ThighAnalytics("recording", "squat", recordedPeakDeg = 60.0)))
            compose.onNodeWithText("Finish recording").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithText("Back to Settings").performScrollTo().assertIsNotEnabled()
            compose.runOnIdle { back.onBackPressed() }
            assertTrue(child); assertEquals(2, commands.size)
            finish.complete(commandResponse(ThighAnalytics("reference_ready", "squat", recordedPeakDeg = 60.0)))
            compose.onNodeWithText("Back to Settings").assertIsEnabled().performClick()
            compose.onNodeWithText("Cancel failed. Retry.").assertExists()
            assertTrue(child); assertEquals(0, writes)
            failCancel = false
            compose.runOnIdle { back.onBackPressed() }
            compose.onNodeWithText("Back to Settings").assertIsNotEnabled()
            compose.runOnIdle { back.onBackPressed() }
            assertEquals(4, commands.size); assertTrue(child)
            cancel.complete(commandResponse(ThighAnalytics("idle")))
            compose.waitUntil(5000) { !child }
            compose.onNodeWithText("Back to Settings").assertDoesNotExist()
            compose.onNodeWithTag("squat-rep-target").assertTextContains("14")
            assertEquals(2, routes); assertEquals(0, stops); assertEquals(0, writes)
            assertEquals(saved, reference.references["squat"])
        } finally { scope.cancel() }
    }

    @Test fun settingsEntryAndChildBackRespectLoadingCaptureAndSavingBarriers() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val load = CompletableDeferred<AppSettings>()
        val saveSettings = CompletableDeferred<AppSettings>()
        val loadReference = CompletableDeferred<List<ExerciseReference>>()
        val saveReference = CompletableDeferred<ExerciseReference>()
        val command = CompletableDeferred<String>()
        val settings = SettingsScreenState({ load.await() }, { saveSettings.await() })
        val reference = ReferenceScreenState("squat", { loadReference.await() }, { saveReference.await() })
        var child = false
        lateinit var back: OnBackPressedDispatcher
        val connection = WearableController(scope, {}, { null }, { command.await() }, {}, { 0 })
        try {
            compose.setContent { RehabTheme {
                back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
                Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
                    SettingsRouteContent(connection, settings, { reference }, { child = it })
                }
            } }
            val loading = scope.launch { settings.load() }
            compose.onNodeWithText("Register exercise").performScrollTo().assertIsNotEnabled()
            load.complete(AppSettings()); loading.join()
            compose.runOnIdle { settings.beginCapture(null) }
            compose.onNodeWithText("Register exercise").assertIsNotEnabled()
            compose.runOnIdle { settings.captureAcknowledged(connection.state.value) }
            val saving = scope.launch { settings.saveBaseline(mapOf("version" to 1, "adc_max" to 1023,
                "left" to mapOf("baseline" to 12.0, "deadband" to 5.0), "right" to mapOf("baseline" to 11.0, "deadband" to 5.0))) }
            compose.onNodeWithText("Register exercise").assertIsNotEnabled()
            saveSettings.complete(AppSettings()); saving.join()
            compose.runOnIdle { connection.connect(); connection.acceptEvent(sampleEvent(ThighAnalytics("idle"))) }
            val pending = scope.launch { connection.sendSessionCommand("heel_zero") }
            compose.onNodeWithText("Register exercise").assertIsNotEnabled()
            command.complete(commandResponse(ThighAnalytics("idle"))); pending.join()
            compose.onNodeWithText("Register exercise").assertIsEnabled().performClick()
            compose.onNodeWithText("Back to Settings").assertIsNotEnabled()
            compose.runOnIdle { back.onBackPressed() }; assertTrue(child)
            loadReference.complete(emptyList())
            compose.waitUntil(5000) { !reference.loading }
            compose.runOnIdle { connection.connect(); connection.acceptEvent(sampleEvent(ThighAnalytics("reference_ready", "squat", recordedPeakDeg = 60.0))) }
            compose.runOnIdle {
                scope.launch(start = CoroutineStart.UNDISPATCHED) { reference.save(60.0) }
                back.onBackPressed() // Save can become busy before the next Compose frame.
            }
            assertTrue(child)
            compose.onNodeWithText("Back to Settings").performScrollTo().assertIsNotEnabled()
            compose.runOnIdle { back.onBackPressed() }; assertTrue(child)
            saveReference.complete(ExerciseReference("squat", 60.0, 60.0, 10.0, "2026-10-06T00:00:00Z"))
            compose.waitUntil(5000) { !reference.saving && !connection.state.value.commandPending }
            compose.onNodeWithText("Back to Settings").assertIsEnabled().performClick()
            compose.waitUntil(5000) { !child }
        } finally { scope.cancel() }
    }

    @Test fun referenceCommandsPreviewAndFailedSaveRetryPreserveSavedReference() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val commands = mutableListOf<String>()
        var saved = ExerciseReference("squat", 45.0, 27.0, 6.75, "2026-10-06T00:00:00Z")
        var fail = true
        val form = ReferenceScreenState("squat", { listOf(saved) }, { if (fail) error("storage"); saved = it; it })
        form.load()
        val connection = WearableController(scope, {}, { null }, {
            commands.add(it["action"] as String)
            commandResponse(when (it["action"]) {
                "thigh_reference_begin" -> ThighAnalytics("zeroing", "squat", zeroProgress = .4)
                "thigh_reference_finish" -> ThighAnalytics("reference_ready", "squat", recordedPeakDeg = 60.0)
                else -> ThighAnalytics("idle")
            })
        }, {}, { 0 })
        try {
            compose.setContent { RehabTheme { Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) { ReferenceContent(connection, form) } } }
            compose.runOnIdle { connection.connect(); connection.acceptEvent(sampleEvent(ThighAnalytics("idle"))) }
            compose.onNodeWithText("Re-record reference").performScrollTo().performClick()
            compose.onNodeWithText("Stand still").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("2").assertExists()
            compose.runOnIdle { connection.acceptEvent(sampleEvent(ThighAnalytics("recording", "squat", tiltDeg = 35.0))) }
            compose.onNodeWithText("Finish recording").performScrollTo().assertIsNotEnabled()
            compose.runOnIdle { connection.acceptEvent(sampleEvent(ThighAnalytics("recording", "squat", recordedPeakDeg = 60.0))) }
            compose.onNodeWithText("Finish recording").assertIsEnabled().performClick()
            compose.onNodeWithText("Recorded range: 60.0°").performScrollTo().assertIsDisplayed()
            assertEquals(45.0, saved.peakDeg, 0.0)
            compose.onNodeWithText("Save reference").performScrollTo().performClick()
            compose.onNodeWithText("Reference not saved. Previous reference kept. Retry saving.").assertExists()
            assertEquals(45.0, saved.peakDeg, 0.0)
            fail = false
            compose.onNodeWithText("Save reference").performClick()
            compose.onNodeWithText("Reference saved").assertExists()
            assertEquals(60.0, saved.peakDeg, 0.0)
            assertEquals(listOf("thigh_reference_begin", "thigh_reference_finish", "thigh_cancel"), commands)
            compose.runOnIdle { connection.acceptEvent(sampleEvent(ThighAnalytics("reference_ready", "squat", recordedPeakDeg = 70.0))) }
            compose.onNodeWithText("Cancel recording").performScrollTo().performClick()
            assertEquals(60.0, saved.peakDeg, 0.0)
            assertEquals("thigh_cancel", commands.last())
        } finally { scope.cancel() }
    }

    @Test fun targetValidationAndSavedLegRetryControls() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        var saved = AppSettings("left")
        var fail = true
        val form = SettingsScreenState({ saved }, { if (fail) error("storage"); saved = it; it })
        form.load()
        val connection = WearableController(scope, {}, { null }, { error("No sensor connected") }, {}, { 0 })
        try {
            compose.setContent { RehabTheme { Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) { SettingsContent(connection, form) } } }
            compose.onNodeWithText("Right").performClick()
            compose.onNodeWithText("Left").assertIsSelected()
            compose.onNodeWithText("Retry saving").performScrollTo().assertIsEnabled()
            fail = false
            compose.onNodeWithText("Retry saving").performClick()
            compose.onNodeWithText("Right").assertIsSelected()
            compose.onNodeWithTag("squat-rep-target").performScrollTo().performTextReplacement("1.5")
            compose.onNodeWithText("Save targets").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithText("Enter a whole number from 1 to 1000.").assertExists()
            compose.onNodeWithTag("squat-rep-target").performScrollTo().performTextReplacement("14")
            compose.onNodeWithTag("sit_to_stand-rep-target").performScrollTo().performTextReplacement("7")
            compose.onNodeWithText("Save targets").performScrollTo().performClick()
            compose.onNodeWithText("Repetition targets saved").assertExists()
            assertEquals(mapOf("squat" to 14, "sit_to_stand" to 7), saved.repTargets)
        } finally { scope.cancel() }
    }
}
