package com.example.rehab_monitor.ui

import com.example.rehab_monitor.ExerciseReferenceStore
import com.example.rehab_monitor.WearableConnection
import com.example.rehab_monitor.WearableConnectionManager
import com.example.rehab_monitor.ui.screens.ExerciseReferenceViewModel
import com.example.rehab_monitor.ui.screens.ReferenceRecordingState
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExerciseReferenceViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)
    private val fakeEventFlow = MutableSharedFlow<String>(replay = 1)

    private lateinit var mockConnectionManager: WearableConnectionManager
    private lateinit var mockConnection: WearableConnection
    private lateinit var mockStore: ExerciseReferenceStore

    @Before
    fun setUp() {
        mockConnectionManager = mockk(relaxed = true)
        mockConnection = mockk(relaxed = true)
        mockStore = mockk(relaxed = true)

        every { mockConnectionManager.eventFlow } returns fakeEventFlow
        every { mockConnectionManager.activeConnection } returns mockConnection
        every { mockStore.load() } returns listOf(
            mapOf("exercise_id" to "squat", "reference_peak_deg" to 75.0),
            mapOf("exercise_id" to "sit_to_stand", "reference_peak_deg" to 85.0)
        )
    }

    private fun createViewModel(exerciseId: String = "squat"): ExerciseReferenceViewModel {
        return ExerciseReferenceViewModel(
            initialExerciseId = exerciseId,
            connectionManager = mockConnectionManager,
            store = mockStore,
            dispatcher = testDispatcher
        )
    }

    @Test
    fun `initialization loads saved reference from store and sets target angle`() = testScope.runTest {
        val viewModel = createViewModel("squat")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("squat", state.exerciseId)
        assertEquals(75.0f, state.savedPeakDeg)
        assertEquals(75.0f, state.targetRomAngle)
        assertTrue(state.recordingState is ReferenceRecordingState.Idle)
    }

    @Test
    fun `selectExercise changes exercise and loads corresponding reference`() = testScope.runTest {
        val viewModel = createViewModel("squat")
        advanceUntilIdle()

        viewModel.selectExercise("sit_to_stand")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("sit_to_stand", state.exerciseId)
        assertEquals(85.0f, state.savedPeakDeg)
        assertEquals(85.0f, state.targetRomAngle)
    }

    @Test
    fun `slider updates constrain values within clinical ranges`() = testScope.runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        // ROM angle 20..160
        viewModel.updateTargetRomAngle(10f)
        assertEquals(20f, viewModel.uiState.value.targetRomAngle)

        viewModel.updateTargetRomAngle(180f)
        assertEquals(160f, viewModel.uiState.value.targetRomAngle)

        viewModel.updateTargetRomAngle(95f)
        assertEquals(95f, viewModel.uiState.value.targetRomAngle)

        // Target reps 1..1000
        viewModel.updateTargetRepetitions(0)
        assertEquals(1, viewModel.uiState.value.targetRepetitions)

        viewModel.updateTargetRepetitions(1500)
        assertEquals(1000, viewModel.uiState.value.targetRepetitions)

        // Hold duration 0.1..5.0
        viewModel.updateHoldDuration(0.01f)
        assertEquals(0.1f, viewModel.uiState.value.holdDurationSec)

        viewModel.updateHoldDuration(10.0f)
        assertEquals(5.0f, viewModel.uiState.value.holdDurationSec)
    }

    @Test
    fun `recording FSM transitions through Zeroing, Recording, ReferenceReady, and Saved`() = testScope.runTest {
        val viewModel = createViewModel("squat")
        advanceUntilIdle()

        // 1. Start recording dispatches sessionCommand thigh_reference_begin
        val cmdSlot = slot<Map<*, *>>()
        every { mockConnection.sessionCommand("thigh_reference_begin", capture(cmdSlot), any()) } answers {}

        viewModel.startRecording()
        advanceUntilIdle()

        assertEquals("squat", cmdSlot.captured["exercise_id"])
        assertTrue(viewModel.uiState.value.recordingState is ReferenceRecordingState.Zeroing)

        // 2. Sensor reports zeroing progress
        fakeEventFlow.emit("""
            {
                "type": "analytics",
                "analytics": {
                    "thigh": {
                        "state": "zeroing",
                        "zero_progress": 0.55
                    }
                }
            }
        """.trimIndent())
        advanceUntilIdle()

        val zeroingState = viewModel.uiState.value.recordingState as ReferenceRecordingState.Zeroing
        assertEquals(0.55f, zeroingState.progress, 0.001f)

        // 3. Sensor transitions to active recording movement
        fakeEventFlow.emit("""
            {
                "type": "analytics",
                "analytics": {
                    "thigh": {
                        "state": "recording",
                        "tilt_deg": 45.0,
                        "cycle_peak_deg": 78.5
                    }
                }
            }
        """.trimIndent())
        advanceUntilIdle()

        val recState = viewModel.uiState.value.recordingState as ReferenceRecordingState.Recording
        assertEquals(45.0f, recState.currentTiltDeg, 0.001f)
        assertEquals(78.5f, recState.recordedPeakDeg, 0.001f)

        // 4. Finish recording transitions to ReferenceReady
        viewModel.finishRecording()
        val readyState = viewModel.uiState.value.recordingState as ReferenceRecordingState.ReferenceReady
        assertEquals(78.5f, readyState.recordedPeakDeg, 0.001f)

        // 5. Save reference persists validated payload and cancels active wearable session
        viewModel.saveReference()
        advanceUntilIdle()

        val slot = slot<Any>()
        verify {
            mockStore.save(capture(slot))
        }
        val payload = slot.captured as Map<*, *>
        assertEquals("squat", payload["exercise_id"])
        assertEquals(78.5, (payload["reference_peak_deg"] as Number).toDouble(), 0.001)
        assertEquals("thigh_tilt_v1", payload["measurement_version"])
        assertEquals("front_thigh", payload["placement"])
        verify {
            mockConnection.sessionCommand("thigh_cancel", null, any())
        }

        val savedState = viewModel.uiState.value.recordingState as ReferenceRecordingState.Saved
        assertNotNull(savedState.reference)
        assertEquals(78.5f, viewModel.uiState.value.savedPeakDeg)
        assertEquals("Reference saved successfully!", viewModel.uiState.value.statusMessage)
    }

    @Test
    fun `cancelRecording dispatches thigh_cancel and resets state to Idle`() = testScope.runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.startRecording()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.recordingState is ReferenceRecordingState.Zeroing)

        viewModel.cancelRecording()
        advanceUntilIdle()

        verify {
            mockConnection.sessionCommand("thigh_cancel", null, any())
        }
        assertTrue(viewModel.uiState.value.recordingState is ReferenceRecordingState.Idle)
        assertEquals("Recording cancelled.", viewModel.uiState.value.statusMessage)
    }
}
