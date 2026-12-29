package com.example.rehab_monitor.ui

import androidx.lifecycle.ViewModel
import com.example.rehab_monitor.ExerciseReferenceStore
import com.example.rehab_monitor.WearableConnection
import com.example.rehab_monitor.WearableConnectionManager
import com.example.rehab_monitor.data.ExerciseOutcome
import com.example.rehab_monitor.data.WorkoutSessionRepository
import com.example.rehab_monitor.ui.screens.ExerciseReferenceUiState
import com.example.rehab_monitor.ui.screens.ExerciseReferenceViewModel
import com.example.rehab_monitor.ui.screens.HomeViewModel
import com.example.rehab_monitor.ui.screens.LiveSensorViewModel
import com.example.rehab_monitor.ui.screens.ReferenceRecordingState
import com.example.rehab_monitor.ui.screens.SettingsViewModel
import com.example.rehab_monitor.ui.screens.WearableStatus
import com.example.rehab_monitor.ui.screens.WorkoutSessionViewModel
import com.example.rehab_monitor.ui.screens.WorkoutStage
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Empirical Adversarial Stress Test Suite for Phase 4 Native Android Migration.
 *
 * Subject under test:
 * - WorkoutSessionViewModel: FSM progression, race conditions, trailing telemetry, duplicate completions.
 * - ExerciseReferenceViewModel: FSM progression, boundary clamping, trailing telemetry.
 * - LiveSensorViewModel: Ring buffer invariants, high packet load concurrency, extreme ADC/battery inputs.
 * - HomeViewModel: Socket drop & reconnection resilience, status flapping.
 * - Lifecycle: Scope cancellation and cleanup upon ViewModel destruction.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Phase4AdversarialStressTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)
    private val fakeEventFlow = MutableSharedFlow<String>(replay = 1)

    private lateinit var mockStore: ExerciseReferenceStore
    private lateinit var mockConnectionManager: WearableConnectionManager
    private lateinit var mockConnection: WearableConnection
    private lateinit var mockRepository: WorkoutSessionRepository

    private var serviceStarted = false
    private var serviceStopped = false

    @Before
    fun setUp() {
        serviceStarted = false
        serviceStopped = false

        mockStore = mockk(relaxed = true)
        mockConnectionManager = mockk(relaxed = true)
        mockConnection = mockk(relaxed = true)
        mockRepository = mockk(relaxed = true)

        every { mockConnectionManager.eventFlow } returns fakeEventFlow
        every { mockConnectionManager.activeConnection } returns mockConnection
        every { mockStore.loadSettings() } returns mapOf("rep_targets" to mapOf("squat" to 5))
        every { mockStore.load() } returns listOf(
            mapOf("exercise_id" to "squat", "reference_peak_deg" to 75.0)
        )
        coEvery { mockRepository.getSessions() } returns Result.success(emptyList())
        coEvery { mockRepository.getRepTargets() } returns emptyMap()
    }

    // =========================================================================
    // 1. Malformed & Adversarial Telemetry Ingestion Tests
    // =========================================================================

    @Test
    fun `malformed and corrupt payloads do not crash WorkoutSessionViewModel`() = testScope.runTest {
        val viewModel = WorkoutSessionViewModel(
            initialExerciseId = "squat",
            connectionManager = mockConnectionManager,
            store = mockStore,
            startForegroundService = { serviceStarted = true },
            stopForegroundService = { serviceStopped = true },
            dispatcher = testDispatcher
        )
        advanceUntilIdle()

        val malformedPayloads = listOf(
            "",
            "   ",
            "not a json",
            "{",
            "{\"type\":",
            "{\"type\": 12345}",
            "{\"type\": null}",
            "{\"type\": \"analytics\"}", // missing analytics field
            "{\"type\": \"analytics\", \"analytics\": null}",
            "{\"type\": \"analytics\", \"analytics\": {}}", // missing thigh field
            "{\"type\": \"analytics\", \"analytics\": {\"thigh\": null}}",
            "{\"type\": \"analytics\", \"analytics\": {\"thigh\": {\"state\": \"unknown_state_xyz\"}}}",
            "{\"type\": \"status\"}", // missing status field
            "{\"type\": \"status\", \"status\": null}",
            "{\"type\": \"status\", \"status\": \"error\"}", // missing message field
            "{\"type\": \"sample\", \"fsr_left\": -500, \"battery_mv\": -100}",
            "{\"type\": \"analytics\", \"analytics\": {\"thigh\": {\"state\": \"zeroing\", \"zero_progress\": \"invalid_double\"}}}",
            "{\"type\": \"analytics\", \"analytics\": {\"thigh\": {\"state\": \"active\", \"repetitions\": -1, \"tilt_deg\": 999999.0}}}"
        )

        for (payload in malformedPayloads) {
            fakeEventFlow.emit(payload)
            advanceUntilIdle()
        }

        // ViewModel must remain alive and responsive
        assertNotNull(viewModel.uiState.value)
    }

    @Test
    fun `malformed and extreme payloads do not crash LiveSensorViewModel and clamp properly`() = testScope.runTest {
        val viewModel = LiveSensorViewModel(
            connectionManager = mockConnectionManager,
            dispatcher = testDispatcher,
            throttleIntervalMs = 0L
        )
        advanceUntilIdle()

        // 1. Negative ADC and extreme high ADC
        fakeEventFlow.emit("""{"type":"sample","fsr_left":-100,"fsr_right":4000,"angle_deg":-180.0,"battery_mv":5000,"rssi":-40}""")
        advanceUntilIdle()

        var state = viewModel.uiState.value
        assertEquals("Negative ADC should clamp to 0.0f", 0f, state.fsrLeftNorm, 0.001f)
        assertEquals("ADC > 1023 should clamp to 1.0f", 1f, state.fsrRightNorm, 0.001f)
        assertEquals("Battery mV 5000 should clamp to 100%", 100, state.batteryPercent)
        assertEquals("Good (-40 dBm)", state.wifiSignalText)

        // 2. Depleted battery (e.g. 2800 mV < 3100 mV)
        fakeEventFlow.emit("""{"type":"sample","fsr_left":200,"fsr_right":200,"battery_mv":2800,"rssi":-95}""")
        advanceUntilIdle()

        state = viewModel.uiState.value
        assertEquals("Battery below 3100 mV should clamp to 0%", 0, state.batteryPercent)
        assertEquals("Weak (-95 dBm)", state.wifiSignalText)

        // 3. Zero RSSI displays "--"
        fakeEventFlow.emit("""{"type":"sample","rssi":0}""")
        advanceUntilIdle()
        assertEquals("--", viewModel.uiState.value.wifiSignalText)
    }

    // =========================================================================
    // 2. Concurrency & Ring Buffer Invariants
    // =========================================================================

    @Test
    fun `LiveSensorViewModel ring buffer strictly caps at 64 samples under 500 packet burst`() = testScope.runTest {
        val viewModel = LiveSensorViewModel(
            connectionManager = mockConnectionManager,
            dispatcher = testDispatcher,
            throttleIntervalMs = 0L
        )
        advanceUntilIdle()

        for (i in 1..500) {
            val sampleJson = """{"type":"sample","fsr_left":${i % 1024},"fsr_right":${(i * 2) % 1024},"angle_deg":${i % 90}}"""
            fakeEventFlow.emit(sampleJson)
        }
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("Left timeline must cap at 64", 64, state.fsrLeftTimeline.size)
        assertEquals("Right timeline must cap at 64", 64, state.fsrRightTimeline.size)
    }

    // =========================================================================
    // 3. State Machine & Race Condition Stress Tests
    // =========================================================================

    @Test
    fun `WorkoutSessionViewModel ignores active packets before session is started`() = testScope.runTest {
        val viewModel = WorkoutSessionViewModel(
            initialExerciseId = "squat",
            connectionManager = mockConnectionManager,
            store = mockStore,
            startForegroundService = { serviceStarted = true },
            stopForegroundService = { serviceStopped = true },
            dispatcher = testDispatcher
        )
        advanceUntilIdle()

        // Still in Selection stage (user has not called startSession or startExercise)
        assertEquals(WorkoutStage.Selection, viewModel.uiState.value.stage)

        // Adversarial event: unexpected active packet arriving while user is still in Selection
        fakeEventFlow.emit("""
            {"type":"analytics","analytics":{"thigh":{"state":"active","repetitions":1,"tilt_deg":30.0,"cycle_peak_deg":60.0,"rep_phase":"flexion"}}}
        """.trimIndent())
        advanceUntilIdle()

        // Challenge assertion: Should a ViewModel in Selection stage be forced into Active by stray packet?
        val stage = viewModel.uiState.value.stage
        println("Stage after active packet in Selection: $stage")
        assertEquals(
            "CRITICAL FSM DEFECT: Stray active packet in Selection stage forces unstarted session into Active",
            WorkoutStage.Selection,
            stage
        )
    }

    @Test
    fun `WorkoutSessionViewModel behavior when trailing active packet arrives after Completed stage`() = testScope.runTest {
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

        // Complete the exercise
        fakeEventFlow.emit("""
            {"type":"analytics","analytics":{"thigh":{"state":"completed","repetitions":5,"cycle_peak_deg":80.0}}}
        """.trimIndent())
        advanceUntilIdle()

        assertTrue("Stage should be Completed", viewModel.uiState.value.stage is WorkoutStage.Completed)

        // Adversarial event: trailing active packet arrives from wearable after completed
        fakeEventFlow.emit("""
            {"type":"analytics","analytics":{"thigh":{"state":"active","repetitions":5,"tilt_deg":10.0,"cycle_peak_deg":80.0,"rep_phase":"upright"}}}
        """.trimIndent())
        advanceUntilIdle()

        val stageAfterTrailing = viewModel.uiState.value.stage
        println("Stage after trailing packet when Completed: $stageAfterTrailing")
        assertTrue(
            "CRITICAL FSM DEFECT: Trailing active packet causes regression from Completed back to Active",
            stageAfterTrailing is WorkoutStage.Completed
        )
    }

    @Test
    fun `WorkoutSessionViewModel behavior when duplicate completed packets arrive`() = testScope.runTest {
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

        // First completed packet
        fakeEventFlow.emit("""
            {"type":"analytics","analytics":{"thigh":{"state":"completed","repetitions":5,"cycle_peak_deg":80.0}}}
        """.trimIndent())
        advanceUntilIdle()

        val attemptsAfterFirst = viewModel.uiState.value.session?.exercises?.size ?: 0

        // Duplicate completed packet
        fakeEventFlow.emit("""
            {"type":"analytics","analytics":{"thigh":{"state":"completed","repetitions":5,"cycle_peak_deg":80.0}}}
        """.trimIndent())
        advanceUntilIdle()

        val attemptsAfterSecond = viewModel.uiState.value.session?.exercises?.size ?: 0
        println("Attempts count after 1st: $attemptsAfterFirst, after 2nd: $attemptsAfterSecond")
        assertEquals(
            "CRITICAL DATA INTEGRITY DEFECT: Duplicate completed packet appends redundant attempt to session",
            1,
            attemptsAfterSecond
        )
    }

    @Test
    fun `WorkoutSessionViewModel rapid exit confirmation toggles do not crash or corrupt state`() = testScope.runTest {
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

        // Rapidly toggle exit confirmation 100 times
        for (i in 1..100) {
            viewModel.requestExit()
            assertTrue(viewModel.uiState.value.showExitConfirmation)
            viewModel.dismissExitConfirmation()
            assertFalse(viewModel.uiState.value.showExitConfirmation)
        }

        // Finally confirm exit
        viewModel.requestExit()
        viewModel.confirmExit()
        advanceUntilIdle()

        assertTrue(serviceStopped)
        assertEquals("ended", viewModel.uiState.value.session?.status)
    }

    // =========================================================================
    // 4. ExerciseReferenceViewModel FSM & Clamping Tests
    // =========================================================================

    @Test
    fun `ExerciseReferenceViewModel target parameter clamping tests`() = testScope.runTest {
        val viewModel = ExerciseReferenceViewModel(
            initialExerciseId = "squat",
            connectionManager = mockConnectionManager,
            store = mockStore,
            dispatcher = testDispatcher
        )
        advanceUntilIdle()

        // 1. ROM angle clamped in [20, 160]
        viewModel.updateTargetRomAngle(5f)
        assertEquals(20f, viewModel.uiState.value.targetRomAngle)
        viewModel.updateTargetRomAngle(200f)
        assertEquals(160f, viewModel.uiState.value.targetRomAngle)

        // 2. Repetitions clamped in [1, 1000]
        viewModel.updateTargetRepetitions(-10)
        assertEquals(1, viewModel.uiState.value.targetRepetitions)
        viewModel.updateTargetRepetitions(5000)
        assertEquals(1000, viewModel.uiState.value.targetRepetitions)

        // 3. Hold duration clamped in [0.1, 5.0]
        viewModel.updateHoldDuration(0.01f)
        assertEquals(0.1f, viewModel.uiState.value.holdDurationSec)
        viewModel.updateHoldDuration(25f)
        assertEquals(5.0f, viewModel.uiState.value.holdDurationSec)
    }

    @Test
    fun `ExerciseReferenceViewModel FSM transitions correctly on zeroing and recording`() = testScope.runTest {
        val viewModel = ExerciseReferenceViewModel(
            initialExerciseId = "squat",
            connectionManager = mockConnectionManager,
            store = mockStore,
            dispatcher = testDispatcher
        )
        advanceUntilIdle()

        viewModel.startRecording()
        assertTrue(viewModel.uiState.value.recordingState is ReferenceRecordingState.Zeroing)

        fakeEventFlow.emit("""{"type":"analytics","analytics":{"thigh":{"state":"zeroing","zero_progress":0.5}}}""")
        advanceUntilIdle()
        val zeroingState = viewModel.uiState.value.recordingState as ReferenceRecordingState.Zeroing
        assertEquals(0.5f, zeroingState.progress, 0.01f)

        fakeEventFlow.emit("""{"type":"analytics","analytics":{"thigh":{"state":"recording","tilt_deg":45.0,"cycle_peak_deg":70.0}}}""")
        advanceUntilIdle()
        val recordingState = viewModel.uiState.value.recordingState as ReferenceRecordingState.Recording
        assertEquals(45f, recordingState.currentTiltDeg, 0.01f)
        assertEquals(70f, recordingState.recordedPeakDeg, 0.01f)

        viewModel.finishRecording()
        val readyState = viewModel.uiState.value.recordingState as ReferenceRecordingState.ReferenceReady
        assertEquals(70f, readyState.recordedPeakDeg, 0.01f)

        viewModel.saveReference()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.recordingState is ReferenceRecordingState.Saved)
        verify { mockStore.save(any()) }
    }

    @Test
    fun `ExerciseReferenceViewModel ignores stray recording packets while in Idle`() = testScope.runTest {
        val viewModel = ExerciseReferenceViewModel(
            initialExerciseId = "squat",
            connectionManager = mockConnectionManager,
            store = mockStore,
            dispatcher = testDispatcher
        )
        advanceUntilIdle()
        assertEquals(ReferenceRecordingState.Idle, viewModel.uiState.value.recordingState)

        fakeEventFlow.emit("""{"type":"analytics","analytics":{"thigh":{"state":"recording","tilt_deg":45.0,"cycle_peak_deg":70.0}}}""")
        advanceUntilIdle()

        assertEquals(
            "CRITICAL FSM DEFECT: Stray recording packet forces Idle state into Recording",
            ReferenceRecordingState.Idle,
            viewModel.uiState.value.recordingState
        )
    }

    @Test
    fun `ExerciseReferenceViewModel does not overwrite Saved reference on trailing packets`() = testScope.runTest {
        val viewModel = ExerciseReferenceViewModel(
            initialExerciseId = "squat",
            connectionManager = mockConnectionManager,
            store = mockStore,
            dispatcher = testDispatcher
        )
        advanceUntilIdle()
        viewModel.startRecording()
        advanceUntilIdle()
        fakeEventFlow.emit("""{"type":"analytics","analytics":{"thigh":{"state":"recording","tilt_deg":45.0,"cycle_peak_deg":70.0}}}""")
        advanceUntilIdle()
        viewModel.finishRecording()
        viewModel.saveReference()
        advanceUntilIdle()

        assertTrue("Should be Saved", viewModel.uiState.value.recordingState is ReferenceRecordingState.Saved)

        // Trailing packet
        fakeEventFlow.emit("""{"type":"analytics","analytics":{"thigh":{"state":"recording","tilt_deg":10.0,"cycle_peak_deg":15.0}}}""")
        advanceUntilIdle()

        assertTrue(
            "CRITICAL FSM DEFECT: Trailing telemetry overwrites Saved reference state",
            viewModel.uiState.value.recordingState is ReferenceRecordingState.Saved
        )
    }

    // =========================================================================
    // 5. Coroutine Scope Cancellation & Memory Leak Safety
    // =========================================================================

    @Test
    fun `ViewModel onCleared stops event collection and cancels coroutine scope`() = testScope.runTest {
        val viewModel = WorkoutSessionViewModel(
            initialExerciseId = "squat",
            connectionManager = mockConnectionManager,
            store = mockStore,
            startForegroundService = { serviceStarted = true },
            stopForegroundService = { serviceStopped = true },
            dispatcher = testDispatcher
        )
        advanceUntilIdle()

        // Call protected onCleared via reflection
        val store = androidx.lifecycle.ViewModelStore()
        store.put("vm", viewModel)
        store.clear()

        // After clearing, further event emissions should not affect state or throw
        val stateBefore = viewModel.uiState.value
        fakeEventFlow.emit("""
            {"type":"analytics","analytics":{"thigh":{"state":"active","repetitions":10,"tilt_deg":50.0,"cycle_peak_deg":80.0,"rep_phase":"flexion"}}}
        """.trimIndent())
        advanceUntilIdle()

        assertEquals("State must not change after ViewModel is cleared", stateBefore, viewModel.uiState.value)
    }

    @Test
    fun `LiveSensorViewModel onCleared cancels coroutine scope`() = testScope.runTest {
        val viewModel = LiveSensorViewModel(
            connectionManager = mockConnectionManager,
            dispatcher = testDispatcher,
            throttleIntervalMs = 0L
        )
        advanceUntilIdle()

        val store = androidx.lifecycle.ViewModelStore()
        store.put("vm", viewModel)
        store.clear()

        val stateBefore = viewModel.uiState.value
        fakeEventFlow.emit("""{"type":"sample","fsr_left":800,"fsr_right":800}""")
        advanceUntilIdle()

        assertEquals("LiveSensorUiState must not update after ViewModel is cleared", stateBefore, viewModel.uiState.value)
    }

    @Test
    fun `HomeViewModel rapid connection status flapping settles deterministically`() = testScope.runTest {
        val viewModel = HomeViewModel(
            connectionManager = mockConnectionManager,
            repository = mockRepository,
            dispatcher = testDispatcher
        )
        advanceUntilIdle()

        val statuses = listOf("connecting", "live", "error", "disconnected", "live")
        for (st in statuses) {
            fakeEventFlow.emit("""{"type":"status","status":"$st","message":"Status is $st"}""")
        }
        advanceUntilIdle()

        assertEquals(WearableStatus.LIVE, viewModel.uiState.value.connectionState)
        assertEquals("Status is live", viewModel.uiState.value.connectionMessage)
    }
}
