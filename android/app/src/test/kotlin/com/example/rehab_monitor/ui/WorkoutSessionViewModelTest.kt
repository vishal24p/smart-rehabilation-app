package com.example.rehab_monitor.ui

import com.example.rehab_monitor.ExerciseReferenceStore
import com.example.rehab_monitor.WearableConnection
import com.example.rehab_monitor.WearableConnectionManager
import com.example.rehab_monitor.data.ExerciseOutcome
import com.example.rehab_monitor.ui.screens.WorkoutSessionViewModel
import com.example.rehab_monitor.ui.screens.WorkoutStage
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutSessionViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)
    private val fakeEventFlow = MutableSharedFlow<String>(replay = 1)

    private lateinit var mockStore: ExerciseReferenceStore
    private lateinit var mockConnectionManager: WearableConnectionManager
    private lateinit var mockConnection: WearableConnection

    private var serviceStarted = false
    private var serviceStopped = false

    @Before
    fun setUp() {
        serviceStarted = false
        serviceStopped = false

        mockStore = mockk(relaxed = true)
        mockConnectionManager = mockk(relaxed = true)
        mockConnection = mockk(relaxed = true)

        every { mockConnectionManager.eventFlow } returns fakeEventFlow
        every { mockConnectionManager.activeConnection } returns mockConnection
        every { mockStore.loadSettings() } returns mapOf("rep_targets" to mapOf("squat" to 5, "sit_to_stand" to 8))
        every { mockStore.load() } returns listOf(
            mapOf("exercise_id" to "squat", "reference_peak_deg" to 80.0)
        )
    }

    @Test
    fun `startSession transitions to calibration stage and starts foreground service`() = testScope.runTest {
        val viewModel = WorkoutSessionViewModel(
            initialExerciseId = "squat",
            connectionManager = mockConnectionManager,
            store = mockStore,
            startForegroundService = { serviceStarted = true },
            stopForegroundService = { serviceStopped = true },
            dispatcher = testDispatcher
        )
        advanceUntilIdle()

        viewModel.startSession()
        advanceUntilIdle()

        assertTrue(serviceStarted)
        val stage = viewModel.uiState.value.stage
        assertTrue("Stage should be Calibrating", stage is WorkoutStage.Calibrating)
        val calibrating = stage as WorkoutStage.Calibrating
        assertEquals(0f, calibrating.progress, 0.001f)
        assertEquals(3, calibrating.secondsRemaining)
    }

    @Test
    fun `zeroing progress updates countdown seconds and progress value`() = testScope.runTest {
        val viewModel = WorkoutSessionViewModel(
            initialExerciseId = "squat",
            connectionManager = mockConnectionManager,
            store = mockStore,
            startForegroundService = { serviceStarted = true },
            stopForegroundService = { serviceStopped = true },
            dispatcher = testDispatcher
        )
        advanceUntilIdle()
        viewModel.startSession()
        advanceUntilIdle()

        // Emit zero_progress = 0.40 -> seconds remaining should be 2
        fakeEventFlow.emit("""{"type":"analytics","analytics":{"thigh":{"state":"zeroing","zero_progress":0.40}}}""")
        advanceUntilIdle()

        val stage1 = viewModel.uiState.value.stage as WorkoutStage.Calibrating
        assertEquals(0.40f, stage1.progress, 0.005f)
        assertEquals(2, stage1.secondsRemaining)

        // Emit zero_progress = 0.85 -> seconds remaining should be 1
        fakeEventFlow.emit("""{"type":"analytics","analytics":{"thigh":{"state":"zeroing","zero_progress":0.85}}}""")
        advanceUntilIdle()

        val stage2 = viewModel.uiState.value.stage as WorkoutStage.Calibrating
        assertEquals(0.85f, stage2.progress, 0.005f)
        assertEquals(1, stage2.secondsRemaining)
    }

    @Test
    fun `state transitions to active and tracks repetitions, tilt angle, and cues`() = testScope.runTest {
        val viewModel = WorkoutSessionViewModel(
            initialExerciseId = "squat",
            connectionManager = mockConnectionManager,
            store = mockStore,
            startForegroundService = { serviceStarted = true },
            stopForegroundService = { serviceStopped = true },
            dispatcher = testDispatcher
        )
        advanceUntilIdle()
        viewModel.startSession()
        advanceUntilIdle()

        // Emit active flexion
        fakeEventFlow.emit("""
            {"type":"analytics","analytics":{"thigh":{"state":"active","repetitions":1,"tilt_deg":42.0,"cycle_peak_deg":70.0,"rep_phase":"flexion"}}}
        """.trimIndent())
        advanceUntilIdle()

        val activeStage1 = viewModel.uiState.value.stage as WorkoutStage.Active
        assertEquals(1, activeStage1.repetitions)
        assertEquals(42.0f, activeStage1.currentAngleDeg, 0.001f)
        assertEquals(70.0f, activeStage1.peakAngleDeg, 0.001f)
        assertEquals("Bend knee smoothly", activeStage1.movementCue)

        // Emit active extension
        fakeEventFlow.emit("""
            {"type":"analytics","analytics":{"thigh":{"state":"active","repetitions":2,"tilt_deg":15.0,"cycle_peak_deg":74.5,"rep_phase":"extension"}}}
        """.trimIndent())
        advanceUntilIdle()

        val activeStage2 = viewModel.uiState.value.stage as WorkoutStage.Active
        assertEquals(2, activeStage2.repetitions)
        assertEquals(15.0f, activeStage2.currentAngleDeg, 0.001f)
        assertEquals(74.5f, activeStage2.peakAngleDeg, 0.001f)
        assertEquals("Return to upright standing", activeStage2.movementCue)
    }

    @Test
    fun `reaching target completes exercise and persists attempt to store`() = testScope.runTest {
        val viewModel = WorkoutSessionViewModel(
            initialExerciseId = "squat",
            connectionManager = mockConnectionManager,
            store = mockStore,
            startForegroundService = { serviceStarted = true },
            stopForegroundService = { serviceStopped = true },
            dispatcher = testDispatcher
        )
        advanceUntilIdle()
        viewModel.startSession()
        advanceUntilIdle()

        // Emit completed state with 5 reps (target was loaded as 5)
        fakeEventFlow.emit("""
            {"type":"analytics","analytics":{"thigh":{"state":"completed","repetitions":5,"cycle_peak_deg":82.0}}}
        """.trimIndent())
        advanceUntilIdle()

        val stage = viewModel.uiState.value.stage
        assertTrue("Stage should be Completed", stage is WorkoutStage.Completed)
        val completed = stage as WorkoutStage.Completed
        assertEquals(5, completed.totalReps)
        assertEquals(5, completed.targetReps)
        assertEquals(82.0f, completed.peakAngleDeg, 0.001f)

        // Verify session persistence in store
        verify { mockStore.saveSession(any()) }

        val session = viewModel.uiState.value.session
        assertNotNull(session)
        assertEquals(1, session!!.exercises.size)
        assertEquals(ExerciseOutcome.TARGET_REACHED, session.exercises[0].result.outcome)
    }

    @Test
    fun `early exit request prompts confirmation and confirmExit ends attempt cleanly`() = testScope.runTest {
        val viewModel = WorkoutSessionViewModel(
            initialExerciseId = "squat",
            connectionManager = mockConnectionManager,
            store = mockStore,
            startForegroundService = { serviceStarted = true },
            stopForegroundService = { serviceStopped = true },
            dispatcher = testDispatcher
        )
        advanceUntilIdle()
        viewModel.startSession()
        advanceUntilIdle()

        // Move to active with 2 reps
        fakeEventFlow.emit("""
            {"type":"analytics","analytics":{"thigh":{"state":"active","repetitions":2,"tilt_deg":30.0,"cycle_peak_deg":65.0,"rep_phase":"flexion"}}}
        """.trimIndent())
        advanceUntilIdle()

        // Request exit
        viewModel.requestExit()
        assertTrue(viewModel.uiState.value.showExitConfirmation)

        // Dismiss exit
        viewModel.dismissExitConfirmation()
        assertFalse(viewModel.uiState.value.showExitConfirmation)

        // Request and confirm exit
        viewModel.requestExit()
        viewModel.confirmExit()
        advanceUntilIdle()

        assertTrue(serviceStopped)
        verify { mockConnection.sessionCommand("thigh_session_end", any(), any()) }
        verify { mockConnectionManager.disconnect("workout_exit", any()) }

        // Session must be marked ended
        val session = viewModel.uiState.value.session
        assertNotNull(session)
        assertEquals("ended", session!!.status)
        assertEquals(1, session.exercises.size)
        assertEquals(ExerciseOutcome.ENDED_EARLY, session.exercises[0].result.outcome)
        assertEquals(2, session.exercises[0].result.repetitions)
    }

    @Test
    fun `sensor disconnection triggers interruption and saves completed reps with outcome INTERRUPTED`() = testScope.runTest {
        val viewModel = WorkoutSessionViewModel(
            initialExerciseId = "squat",
            connectionManager = mockConnectionManager,
            store = mockStore,
            startForegroundService = { serviceStarted = true },
            stopForegroundService = { serviceStopped = true },
            dispatcher = testDispatcher
        )
        advanceUntilIdle()
        viewModel.startSession()
        advanceUntilIdle()

        // Active with 3 reps
        fakeEventFlow.emit("""
            {"type":"analytics","analytics":{"thigh":{"state":"active","repetitions":3,"tilt_deg":40.0,"cycle_peak_deg":68.0,"rep_phase":"flexion"}}}
        """.trimIndent())
        advanceUntilIdle()

        // Connection drops
        fakeEventFlow.emit("""{"type":"status","status":"error","message":"Wi-Fi socket disconnected"}""")
        advanceUntilIdle()

        val session = viewModel.uiState.value.session
        assertNotNull(session)
        assertEquals(1, session!!.exercises.size)
        assertEquals(ExerciseOutcome.INTERRUPTED, session.exercises[0].result.outcome)
        assertEquals(3, session.exercises[0].result.repetitions)
        assertNotNull(viewModel.uiState.value.errorMessage)
    }
}
