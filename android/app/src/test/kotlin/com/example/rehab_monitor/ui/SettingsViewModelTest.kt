package com.example.rehab_monitor.ui

import com.example.rehab_monitor.ExerciseReferenceStore
import com.example.rehab_monitor.WearableConnection
import com.example.rehab_monitor.WearableConnectionManager
import com.example.rehab_monitor.ui.screens.SettingsViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private lateinit var mockConnectionManager: WearableConnectionManager
    private lateinit var mockConnection: WearableConnection
    private lateinit var mockStore: ExerciseReferenceStore
    private var simulatedLogs = mutableListOf("Log 1: connected", "Log 2: live stream started")

    @Before
    fun setUp() {
        mockConnectionManager = mockk(relaxed = true)
        mockConnection = mockk(relaxed = true)
        mockStore = mockk(relaxed = true)
        simulatedLogs = mutableListOf("Log 1: connected", "Log 2: live stream started")

        every { mockConnectionManager.activeConnection } returns mockConnection
        every { mockStore.loadSettings() } returns mapOf(
            "injured_leg" to "left",
            "rep_targets" to mapOf("squat" to 12, "sit_to_stand" to 15),
            "heel_zero" to mapOf("left" to 150, "right" to 160)
        )
    }

    private fun createViewModel(): SettingsViewModel {
        return SettingsViewModel(
            connectionManager = mockConnectionManager,
            store = mockStore,
            dispatcher = testDispatcher,
            logFileReader = { simulatedLogs }
        )
    }

    @Test
    fun `initialization loads settings and logs into uiState`() = testScope.runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("left", state.injuredLeg)
        assertEquals(12, state.repTargets["squat"])
        assertEquals(15, state.repTargets["sit_to_stand"])
        assertNotNull(state.heelZeroBaseline)
        assertEquals(2, state.diagnosticLogs.size)
        assertEquals("Log 1: connected", state.diagnosticLogs[0])
        assertNull(state.errorMessage)
    }

    @Test
    fun `loadSettings failure sets readable error message in state`() = testScope.runTest {
        every { mockStore.loadSettings() } throws RuntimeException("Corrupted JSON payload")

        val viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.errorMessage?.contains("Could not load settings") == true)
    }

    @Test
    fun `updateInjuredLeg persists to store and updates state`() = testScope.runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.updateInjuredLeg("right")
        advanceUntilIdle()

        val slot = slot<Any>()
        verify {
            mockStore.saveSettings(capture(slot))
        }
        val settings = slot.captured as Map<*, *>
        assertEquals("right", settings["injured_leg"])
        val state = viewModel.uiState.value
        assertEquals("right", state.injuredLeg)
        assertEquals("Injured leg set to right.", state.feedbackMessage)
        assertNull(state.errorMessage)
    }

    @Test
    fun `updateInjuredLeg handles store save failure`() = testScope.runTest {
        every { mockStore.saveSettings(any()) } throws RuntimeException("Disk full")

        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.updateInjuredLeg("right")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("Settings not saved. Retry saving.", state.errorMessage)
    }

    @Test
    fun `updateRepTarget validates 1 to 1000 boundary and saves valid values`() = testScope.runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        // Valid update
        viewModel.updateRepTarget("squat", 20)
        advanceUntilIdle()

        assertEquals(20, viewModel.uiState.value.repTargets["squat"])
        assertEquals("Updated target for squat to 20.", viewModel.uiState.value.feedbackMessage)
        assertNull(viewModel.uiState.value.errorMessage)

        val slot = slot<Any>()
        verify {
            mockStore.saveSettings(capture(slot))
        }
        val settings = slot.captured as Map<*, *>
        @Suppress("UNCHECKED_CAST")
        val targets = settings["rep_targets"] as? Map<String, Any?>
        assertEquals(20, targets?.get("squat"))
    }

    @Test
    fun `updateRepTarget rejects targets out of range`() = testScope.runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        // 0 is invalid
        viewModel.updateRepTarget("squat", 0)
        advanceUntilIdle()
        assertEquals("Targets must be whole numbers from 1 to 1000.", viewModel.uiState.value.errorMessage)

        // Negative is invalid
        viewModel.updateRepTarget("squat", -5)
        advanceUntilIdle()
        assertEquals("Targets must be whole numbers from 1 to 1000.", viewModel.uiState.value.errorMessage)

        // 1001 is invalid
        viewModel.updateRepTarget("squat", 1001)
        advanceUntilIdle()
        assertEquals("Targets must be whole numbers from 1 to 1000.", viewModel.uiState.value.errorMessage)

        // Rep target in state should remain unchanged (12)
        assertEquals(12, viewModel.uiState.value.repTargets["squat"])
    }

    @Test
    fun `toggles update sound feedback and scale confirmation preferences`() = testScope.runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isSoundFeedbackEnabled)
        assertTrue(viewModel.uiState.value.isScaleConfirmationEnabled)

        viewModel.toggleSoundFeedback(false)
        assertFalse(viewModel.uiState.value.isSoundFeedbackEnabled)

        viewModel.toggleScaleConfirmation(false)
        assertFalse(viewModel.uiState.value.isScaleConfirmationEnabled)
    }

    @Test
    fun `updateWifiCredentials updates connection parameters and sets feedback`() = testScope.runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.updateWifiCredentials("CLINIC_WIFI", "clinicPass", "192.168.1.100", 8080)

        val state = viewModel.uiState.value
        assertEquals("CLINIC_WIFI", state.wifiSsid)
        assertEquals("clinicPass", state.wifiPassphrase)
        assertEquals("192.168.1.100", state.wearableIp)
        assertEquals(8080, state.wearablePort)
        assertEquals("Wi-Fi configuration saved.", state.feedbackMessage)
    }

    @Test
    fun `captureHeelZero dispatches heel_zero and reloads settings upon success`() = testScope.runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        val callbackSlot = slot<(Result<String>) -> Unit>()
        every { mockConnection.sessionCommand("heel_zero", null, capture(callbackSlot)) } answers {
            callbackSlot.captured.invoke(Result.success("ok"))
        }

        viewModel.captureHeelZero()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isCapturingBaseline)
        assertEquals("Heel baseline captured successfully!", viewModel.uiState.value.feedbackMessage)
        assertNull(viewModel.uiState.value.errorMessage)
    }

    @Test
    fun `captureHeelZero reports error when command fails`() = testScope.runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        val callbackSlot = slot<(Result<String>) -> Unit>()
        every { mockConnection.sessionCommand("heel_zero", null, capture(callbackSlot)) } answers {
            callbackSlot.captured.invoke(Result.failure(RuntimeException("Connection lost")))
        }

        viewModel.captureHeelZero()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isCapturingBaseline)
        assertEquals("Capture failed: Connection lost", viewModel.uiState.value.feedbackMessage)
        assertEquals("Connection lost", viewModel.uiState.value.errorMessage)
    }

    @Test
    fun `clearLogs empties diagnostic logs and sets feedback message`() = testScope.runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        assertEquals(2, viewModel.uiState.value.diagnosticLogs.size)

        viewModel.clearLogs()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.diagnosticLogs.isEmpty())
        assertEquals("Diagnostic logs cleared.", viewModel.uiState.value.feedbackMessage)
    }
}
