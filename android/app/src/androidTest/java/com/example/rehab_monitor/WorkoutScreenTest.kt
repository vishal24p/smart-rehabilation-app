package com.example.rehab_monitor

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.OnBackPressedDispatcher
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.platform.app.InstrumentationRegistry
import com.example.rehab_monitor.ui.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.time.*
import java.util.UUID

class WorkoutScreenTest {
    @get:Rule val compose = createComposeRule()
    private val reference = ExerciseReference("squat", 50.0, 30.0, 7.5, "2026-10-06T00:00:00Z")
    private fun response(thigh: ThighAnalytics) = JSONObject(RehabAnalytics(RehabState.setup, null, 0.0, thigh = thigh).toJson()).toString()
    private fun sample(thigh: ThighAnalytics) = JSONObject(SensorSample(1, false, listOf(0.0, 0.0, 1.0),
        listOf(0.0, 0.0, 0.0), null, null, 12, 11, true).toJson() + mapOf("type" to "sample",
        "analytics" to RehabAnalytics(RehabState.setup, null, 0.0, thigh = thigh).toJson())).toString()
    private fun store() = RehabStore(ExerciseReferenceStore(InstrumentationRegistry.getInstrumentation().targetContext, "workout_${UUID.randomUUID()}.db"))
    private fun result(outcome: String = "target_reached") = ThighExerciseResult(if (outcome == "target_reached") 2 else 1, 2, 12.5, 45.0, 50.0, -5.0, outcome)

    @Test fun savedDetailHidesShellNavigationAndReturnRestoresIt() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val store = store(); store.saveSession(WorkoutSession("saved-today", Instant.now()))
        val connection = WearableController(scope, {}, { null }, { error("History must not acquire readings") }, {}, { 0 })
        try {
            compose.setContent { RehabTheme { RehabApp(connection, store) } }
            compose.waitUntil(5000) { compose.onAllNodesWithTag("session-saved-today").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("session-saved-today").performScrollTo().performClick()
            compose.onNodeWithText("Settings").assertDoesNotExist()
            compose.onNodeWithText("Session results").assertIsDisplayed()
            compose.onNodeWithText("Back to history").assertIsDisplayed().performClick()
            compose.onNodeWithText("Settings").assertExists()
            assertEquals(WearableStatus.idle, connection.state.value.status)
        } finally { store.close(); scope.cancel() }
    }

    @Test fun calendarLeapDayExposesSelectedScreenReaderTapAction() = runBlocking {
        val history = SessionHistoryState({ emptyList() }, LocalDate.of(2024, 2, 29), ZoneOffset.UTC); history.load()
        compose.setContent { RehabTheme { Column(Modifier.width(432.dp).verticalScroll(rememberScrollState())) { SessionHistoryContent(history, {}, {}) } } }
        compose.onNodeWithTag("calendar-2024-02-29").performScrollTo().assertHasClickAction().assertIsSelected()
        compose.onNodeWithTag("calendar-2024-02-28").performClick()
        assertEquals(LocalDate.of(2024, 2, 28), history.day)
    }

    @Test fun inlineRecorderPendingBackAndFailedCancelRemainInsideExercise() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val store = store(); val beginGate = CompletableDeferred<String>(); var failCancel = true
        var commands = 0
        val connection = WearableController(scope, {}, { null }, {
            commands++
            if (it["action"] == "thigh_reference_begin") beginGate.await()
            else { if (failCancel) error("Cancel failed. Retry."); response(ThighAnalytics("idle")) }
        }, {}, { 0 })
        val owner = WorkoutController(connection, mapOf("squat" to 2), store::saveSession, scope)
        withContext(Dispatchers.Main) { owner.start(); connection.connect(); connection.acceptEvent(sample(ThighAnalytics("idle"))) }
        try {
            compose.setContent { RehabTheme { Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) { WorkoutSessionScreen(owner, store, onFinished = {}) } } }
            compose.onNodeWithText("Squat").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Set movement reference").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Set movement reference").performScrollTo().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Record reference").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Record reference").performScrollTo().performClick()
            compose.onNodeWithText("Back to session").performScrollTo().performClick()
            compose.onNodeWithText("Return to exercise").assertExists()
            compose.onNodeWithText("Choose an exercise").assertDoesNotExist(); assertEquals(1, commands)
            beginGate.complete(response(ThighAnalytics("zeroing", "squat")))
            compose.waitUntil(5000) { !connection.state.value.commandPending }
            compose.onNodeWithText("Back to session").performClick()
            compose.onNodeWithText("Cancel failed. Retry.").assertExists()
            compose.onNodeWithText("Return to exercise").assertExists()
            failCancel = false; compose.onNodeWithText("Back to session").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Set movement reference").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(3, commands); assertEquals(WearableStatus.live, connection.state.value.status)
            assertTrue(owner.record!!.exercises.isEmpty())
        } finally { store.close(); scope.cancel() }
    }

    @Test fun largeTargetZeroRestartAndBackgroundInterruptionSaveOnceWithoutResume() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val store = store(); store.saveReference(reference)
        var begins = 0; var writes = 0
        val frozen = ThighExerciseResult(1, 1000, 12.5, 45.0, 50.0, -5.0, "interrupted")
        val connection = WearableController(scope, {}, { response(ThighAnalytics("interrupted", "squat", repetitions = 1, result = frozen)) }, {
            begins++; response(ThighAnalytics("zeroing", "squat"))
        }, {}, { 0 })
        val owner = WorkoutController(connection, mapOf("squat" to 1000, "sit_to_stand" to 1000), { writes++; it }, scope)
        lateinit var page: LifecycleOwner
        lateinit var registry: LifecycleRegistry
        withContext(Dispatchers.Main) {
            page = object : LifecycleOwner { override val lifecycle: Lifecycle get() = registry }
            registry = LifecycleRegistry(page)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE); registry.handleLifecycleEvent(Lifecycle.Event.ON_START); registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            owner.start(); connection.connect(); connection.acceptEvent(sample(ThighAnalytics("idle")))
        }
        try {
            compose.setContent { RehabTheme { CompositionLocalProvider(LocalDensity provides Density(1f, 2f), LocalLifecycleOwner provides page) {
                Column(Modifier.width(320.dp).verticalScroll(rememberScrollState()).padding(24.dp)) { WorkoutSessionScreen(owner, store, onFinished = {}) }
            } } }
            compose.onNodeWithText("Squat").performScrollTo().performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Start exercise").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Start exercise").performScrollTo().performClick()
            compose.runOnIdle { connection.acceptEvent(sample(ThighAnalytics("interrupted", "squat", "Thigh readings unavailable for 10 seconds; set session zero again."))) }
            compose.onNodeWithText("Start exercise").performScrollTo().assertIsEnabled().performClick()
            compose.runOnIdle { connection.acceptEvent(sample(ThighAnalytics("active", "squat", repetitions = 1))) }
            compose.onNodeWithContentDescription("Completed repetitions: 1 of 1000").performScrollTo().assertIsDisplayed()
            compose.runOnIdle { registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE); registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP) }
            compose.waitUntil(5000) { owner.record!!.exercises.isNotEmpty() }
            assertEquals(frozen, owner.record!!.exercises.single().result); assertEquals(2, writes)
            compose.runOnIdle { registry.handleLifecycleEvent(Lifecycle.Event.ON_START); registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }
            assertEquals(2, begins); assertEquals(2, writes); assertEquals(WearableStatus.disconnected, connection.state.value.status)
        } finally { store.close(); scope.cancel() }
    }

    @Test fun activeBackConfirmsFailedEndStaysAndSuccessfulEndSavesBeforeReturn() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val store = store(); store.saveReference(reference)
        var failEnd = true
        lateinit var back: OnBackPressedDispatcher
        val connection = WearableController(scope, {}, { null }, {
            if (it["action"] == "thigh_session_begin") response(ThighAnalytics("zeroing", "squat"))
            else { if (failEnd) error("End failed. Retry."); response(ThighAnalytics("ended", "squat", repetitions = 1, result = result("ended_early"))) }
        }, {}, { 0 })
        val owner = WorkoutController(connection, mapOf("squat" to 2, "sit_to_stand" to 3), store::saveSession, scope)
        withContext(Dispatchers.Main) { owner.start(); connection.connect(); connection.acceptEvent(sample(ThighAnalytics("idle"))) }
        try {
            compose.setContent { RehabTheme { back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
                Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) { WorkoutSessionScreen(owner, store, onFinished = {}) } } }
            compose.onNodeWithText("Squat").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Start exercise").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Start exercise").performScrollTo().performClick()
            compose.runOnIdle { connection.acceptEvent(sample(ThighAnalytics("active", "squat", repetitions = 1))); back.onBackPressed() }
            compose.onNodeWithText("End exercise early?").assertIsDisplayed()
            compose.onNodeWithText("Keep exercising").performClick()
            assertTrue(owner.hasAttempt)
            compose.runOnIdle { back.onBackPressed() }
            compose.onNode(hasText("End exercise") and hasAnyAncestor(isDialog())).performClick()
            compose.onNodeWithText("Choose an exercise").assertDoesNotExist()
            assertTrue(owner.hasAttempt); assertTrue(owner.record!!.exercises.isEmpty())
            failEnd = false
            compose.runOnIdle { back.onBackPressed() }
            compose.onNode(hasText("End exercise") and hasAnyAncestor(isDialog())).performClick()
            compose.waitUntil(5000) { owner.record!!.exercises.isNotEmpty() }
            compose.onNodeWithText("Choose an exercise").assertExists()
            assertEquals("ended_early", owner.record!!.exercises.single().result.outcome)
            assertEquals(WearableStatus.live, connection.state.value.status)
        } finally { store.close(); scope.cancel() }
    }

    @Test fun pendingAndSavedChildStayFrozenThroughReconnectUntilReturn() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val store = store(); store.saveReference(reference)
        val gate = CompletableDeferred<Unit>(); var fail = true
        var writes = 0
        lateinit var back: OnBackPressedDispatcher
        val connection = WearableController(scope, {}, { null }, { response(ThighAnalytics("zeroing", "squat")) }, {}, { 0 })
        val owner = WorkoutController(connection, mapOf("squat" to 2), { value ->
            writes++; if (value.exercises.isNotEmpty()) { gate.await(); if (fail) error("storage") }; value
        }, scope)
        withContext(Dispatchers.Main) { owner.start(); connection.connect(); connection.acceptEvent(sample(ThighAnalytics("idle"))) }
        try {
            compose.setContent { RehabTheme { back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
                Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) { WorkoutSessionScreen(owner, store, onFinished = {}) } } }
            compose.onNodeWithText("Squat").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Start exercise").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Start exercise").performScrollTo().performClick()
            compose.runOnIdle {
                connection.acceptEvent(sample(ThighAnalytics("active", "squat")))
                connection.acceptEvent(sample(ThighAnalytics("ended", "squat", repetitions = 2, result = result())))
                back.onBackPressed()
            }
            compose.onNodeWithText("Choose an exercise").assertDoesNotExist(); assertTrue(owner.busy)
            gate.complete(Unit); compose.waitUntil(5000) { owner.needsRetry }
            val attempt = owner.preview!!.exercises.single()
            compose.runOnIdle { back.onBackPressed() }
            compose.onNodeWithText("Choose an exercise").assertDoesNotExist()
            compose.onNodeWithText("Exercise completed").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Start exercise").assertDoesNotExist()
            compose.onNodeWithText("Disconnect").performScrollTo().performClick()
            compose.waitUntil(5000) { !connection.state.value.commandPending }
            compose.onNodeWithText("Retry connection").performScrollTo().performClick()
            compose.runOnIdle { connection.acceptEvent(sample(ThighAnalytics("idle"))) }
            compose.onNodeWithContentDescription("Completed repetitions: 2 of 2").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("45.0°").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("-5.0°").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Exercise completed").assertExists()
            compose.onNodeWithText("Start exercise").assertDoesNotExist()
            fail = false; compose.onNodeWithText("Retry saving").performScrollTo().performClick()
            compose.waitUntil(5000) { !owner.hasAttempt }
            assertEquals(attempt, owner.record!!.exercises.single()); assertEquals(3, writes)
            compose.onNodeWithText("Disconnect").performScrollTo().performClick()
            compose.waitUntil(5000) { !connection.state.value.commandPending }
            compose.onNodeWithText("Retry connection").performScrollTo().performClick()
            compose.runOnIdle { connection.acceptEvent(sample(ThighAnalytics("idle"))) }
            compose.onNodeWithContentDescription("Completed repetitions: 2 of 2").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("45.0°").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("-5.0°").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Start exercise").assertDoesNotExist()
            compose.onNodeWithText("Return to session").performScrollTo().performClick()
            compose.onNodeWithText("Choose an exercise").assertExists()
            assertEquals(WearableStatus.live, connection.state.value.status)
            compose.onNodeWithText("Squat").performClick()
            compose.onNodeWithText("Start exercise").performScrollTo().assertIsEnabled()
            compose.onNodeWithContentDescription("Completed repetitions: 0 of 2").assertExists()
            compose.onNodeWithText("Exercise completed").assertDoesNotExist()
        } finally { store.close(); scope.cancel() }
    }

    @Test fun failedSessionEndBlocksBackUntilRetrySavesEndedRecord() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val store = store(); var fail = true; var finished = 0
        lateinit var back: OnBackPressedDispatcher
        val connection = WearableController(scope, {}, { null }, { error("unused") }, {}, { 0 })
        val owner = WorkoutController(connection, mapOf("squat" to 2), { if (it.status == "ended" && fail) error("storage"); it }, scope)
        withContext(Dispatchers.Main) { owner.start() }
        try {
            compose.setContent { RehabTheme { back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
                Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) { WorkoutSessionScreen(owner, store, onFinished = { finished++ }) } } }
            compose.onNodeWithText("End session").performScrollTo().performClick()
            compose.runOnIdle { back.onBackPressed() }; assertEquals(0, finished)
            assertEquals("active", owner.record!!.status); assertTrue(owner.needsRetry)
            fail = false; compose.onNodeWithText("Retry saving").performScrollTo().performClick()
            compose.runOnIdle { back.onBackPressed() }; assertEquals(1, finished)
            assertEquals("ended", owner.record!!.status)
        } finally { store.close(); scope.cancel() }
    }

    @Test fun calendarFallbackAtLargeTextAndDateActionsRemainReachable() = runBlocking {
        val history = SessionHistoryState({ emptyList() }, LocalDate.of(2024, 2, 29), ZoneOffset.UTC); history.load()
        compose.setContent { RehabTheme { CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
            Column(Modifier.width(320.dp).verticalScroll(rememberScrollState()).padding(24.dp)) { SessionHistoryContent(history, {}, {}) }
        } } }
        compose.onNodeWithText("Choose date").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("OK").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("Previous month").performScrollTo().performClick()
        assertEquals(YearMonth.of(2024, 1), history.month)
    }

    @Test fun savedUnfinishedSessionReloadsClosesWithoutCountingAndNullResultsShowDashes() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "history_${UUID.randomUUID()}.db"
        val start = Instant.parse("2026-10-06T08:00:00Z")
        val attempt = WorkoutAttempt("attempt", "squat", start, start.plusSeconds(30), ThighExerciseResult(0, 10, 20.0, referencePeakDeg = 45.0, outcome = "ended_early"))
        val session = WorkoutSession("unfinished", start, exercises = listOf(attempt))
        ExerciseReferenceStore(context, name).use { it.saveSession(session.toJson()) }
        val store = RehabStore(ExerciseReferenceStore(context, name)); var fail = true; var connects = 0; var returns = 0
        val gate = CompletableDeferred<Unit>()
        lateinit var back: OnBackPressedDispatcher
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val connection = WearableController(scope, { connects++ }, { null }, { error("No live count may resume") }, {}, { 0 })
        try {
            assertEquals(session, store.loadSessions().single())
            compose.setContent { RehabTheme { back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
                Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
                SessionDetail(session, { gate.await(); if (fail) error("storage"); store.saveSession(it) }) { returns++ }
            } } }
            compose.onNodeWithText("Close session").performScrollTo().performClick()
            compose.runOnIdle { back.onBackPressed() }; assertEquals(0, returns)
            compose.onNodeWithText("Back to history").assertIsNotEnabled()
            gate.complete(Unit)
            compose.waitUntil(5000) { compose.onAllNodesWithText("Session not closed. Retry saving.").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Session not closed. Retry saving.").assertExists()
            assertEquals("active", store.loadSessions().single().status)
            fail = false; compose.onNodeWithText("Retry saving").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Close session").fetchSemanticsNodes().isEmpty() && compose.onAllNodesWithText("Retry saving").fetchSemanticsNodes().isEmpty() }
            assertEquals("ended", store.loadSessions().single().status)
            compose.onNodeWithText("0 / 10").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("20.0 s").performScrollTo().assertIsDisplayed()
            compose.onAllNodesWithText("—").assertCountEquals(2)
            assertEquals(0, connects); assertEquals(WearableStatus.idle, connection.state.value.status)
        } finally { store.close(); scope.cancel() }
    }
}
