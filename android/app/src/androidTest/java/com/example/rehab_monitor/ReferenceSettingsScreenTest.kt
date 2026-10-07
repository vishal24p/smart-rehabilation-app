package com.example.rehab_monitor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
