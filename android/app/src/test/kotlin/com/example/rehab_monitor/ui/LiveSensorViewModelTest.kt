package com.example.rehab_monitor.ui

import com.example.rehab_monitor.WearableConnection
import com.example.rehab_monitor.WearableConnectionManager
import com.example.rehab_monitor.ui.screens.LiveSensorViewModel
import com.example.rehab_monitor.ui.screens.WearableStatus
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveSensorViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)
    private val fakeEventFlow = MutableSharedFlow<String>(replay = 1)

    private lateinit var mockConnectionManager: WearableConnectionManager
    private lateinit var mockConnection: WearableConnection
    private lateinit var viewModel: LiveSensorViewModel

    @Before
    fun setUp() {
        mockConnectionManager = mockk(relaxed = true)
        mockConnection = mockk(relaxed = true)

        every { mockConnectionManager.eventFlow } returns fakeEventFlow
        every { mockConnectionManager.activeConnection } returns mockConnection

        viewModel = LiveSensorViewModel(
            connectionManager = mockConnectionManager,
            dispatcher = testDispatcher
        )
    }

    @Test
    fun `initial state has zero values and default balance`() = testScope.runTest {
        advanceUntilIdle()
        val state = viewModel.uiState.value

        assertEquals(0, state.fsrLeftRaw)
        assertEquals(0, state.fsrRightRaw)
        assertEquals(0f, state.fsrLeftNorm, 0.001f)
        assertEquals(0f, state.fsrRightNorm, 0.001f)
        assertTrue(state.fsrLeftTimeline.isEmpty())
        assertTrue(state.fsrRightTimeline.isEmpty())
        assertEquals(0f, state.angleDeg, 0.001f)
        assertEquals(0, state.batteryPercent)
        assertEquals("--", state.wifiSignalText)
        assertEquals(WearableStatus.IDLE, state.connectionStatus)
        assertFalse(state.isRecalibrating)
        assertNull(state.recalibrateMessage)
    }

    @Test
    fun `sample packet normalizes ADC values, maps battery percentage, and updates wifi signal`() = testScope.runTest {
        advanceUntilIdle()

        // battery_mv 3850 -> (3850 - 3100) * 100 / 1000 = 75%
        // fsr_left: 511 -> 511 / 1023f ≈ 0.4995f
        // fsr_right: 1023 -> 1.0f
        // rssi: -60 -> "Good (-60 dBm)"
        // angle_deg: 45.5
        val packet = """
            {
                "type": "sample",
                "fsr_left": 511,
                "fsr_right": 1023,
                "angle_deg": 45.5,
                "battery_mv": 3850,
                "rssi": -60
            }
        """.trimIndent()

        fakeEventFlow.emit(packet)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(511, state.fsrLeftRaw)
        assertEquals(1023, state.fsrRightRaw)
        assertEquals(511f / 1023f, state.fsrLeftNorm, 0.005f)
        assertEquals(1.0f, state.fsrRightNorm, 0.001f)
        assertEquals(45.5f, state.angleDeg, 0.01f)
        assertEquals(3850, state.batteryMv)
        assertEquals(75, state.batteryPercent)
        assertEquals(-60, state.wifiRssi)
        assertEquals("Good (-60 dBm)", state.wifiSignalText)
        assertEquals(WearableStatus.LIVE, state.connectionStatus)
    }

    @Test
    fun `wifi rssi classification distinguishes Good, Fair, Weak, and disconnected`() = testScope.runTest {
        advanceUntilIdle()

        // 1. Fair (-70 dBm)
        fakeEventFlow.emit("""{"type":"sample","fsr_left":100,"fsr_right":100,"rssi":-70}""")
        advanceUntilIdle()
        assertEquals("Fair (-70 dBm)", viewModel.uiState.value.wifiSignalText)

        // 2. Weak (-82 dBm)
        fakeEventFlow.emit("""{"type":"sample","fsr_left":100,"fsr_right":100,"rssi":-82}""")
        advanceUntilIdle()
        assertEquals("Weak (-82 dBm)", viewModel.uiState.value.wifiSignalText)

        // 3. Disconnected / 0 rssi
        fakeEventFlow.emit("""{"type":"sample","fsr_left":100,"fsr_right":100,"rssi":0}""")
        advanceUntilIdle()
        assertEquals("--", viewModel.uiState.value.wifiSignalText)
    }

    @Test
    fun `weight balance detects unweighted, equal balance, and asymmetric loading`() = testScope.runTest {
        advanceUntilIdle()

        // 1. Unweighted (sum <= 50)
        fakeEventFlow.emit("""{"type":"sample","fsr_left":15,"fsr_right":20}""")
        advanceUntilIdle()
        assertEquals("Unweighted", viewModel.uiState.value.heelShareBalance)

        // 2. Same (within 10% diff) e.g., 500 and 520
        fakeEventFlow.emit("""{"type":"sample","fsr_left":500,"fsr_right":520}""")
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.heelShareBalance.startsWith("Same"))

        // 3. Left leg more (e.g. 700 vs 300)
        fakeEventFlow.emit("""{"type":"sample","fsr_left":700,"fsr_right":300}""")
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.heelShareBalance.startsWith("Left leg more (70% / 30%)"))

        // 4. Right leg more (e.g. 200 vs 800)
        fakeEventFlow.emit("""{"type":"sample","fsr_left":200,"fsr_right":800}""")
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.heelShareBalance.startsWith("Right leg more (80% / 20%)"))
    }

    @Test
    fun `sliding window ring buffer caps timeline at capacity 64 and drops oldest samples`() = testScope.runTest {
        advanceUntilIdle()

        // Push 70 distinct samples with increasing left value
        for (i in 1..70) {
            val leftVal = (i * 10).coerceAtMost(1023)
            fakeEventFlow.emit("""{"type":"sample","fsr_left":$leftVal,"fsr_right":500}""")
            advanceUntilIdle()
        }

        val state = viewModel.uiState.value
        assertEquals(64, state.fsrLeftTimeline.size)
        assertEquals(64, state.fsrRightTimeline.size)

        // Oldest 6 samples (values 10, 20, 30, 40, 50, 60) should have been dropped.
        // The first sample in timeline should be from i = 7 (70 / 1023f)
        val expectedFirstNorm = 70f / 1023f
        assertEquals(expectedFirstNorm, state.fsrLeftTimeline.first(), 0.005f)

        // The last sample in timeline should be from i = 70 (700 / 1023f)
        val expectedLastNorm = 700f / 1023f
        assertEquals(expectedLastNorm, state.fsrLeftTimeline.last(), 0.005f)
    }

    @Test
    fun `analytics packet updates thigh tilt angle`() = testScope.runTest {
        advanceUntilIdle()

        fakeEventFlow.emit("""
            {
                "type": "analytics",
                "analytics": {
                    "thigh": {
                        "tilt_deg": 68.4
                    }
                }
            }
        """.trimIndent())
        advanceUntilIdle()

        assertEquals(68.4f, viewModel.uiState.value.angleDeg, 0.01f)
    }

    @Test
    fun `status events transition connectionStatus appropriately`() = testScope.runTest {
        advanceUntilIdle()

        fakeEventFlow.emit("""{"type":"status","status":"connecting"}""")
        advanceUntilIdle()
        assertEquals(WearableStatus.CONNECTING, viewModel.uiState.value.connectionStatus)

        fakeEventFlow.emit("""{"type":"status","status":"live"}""")
        advanceUntilIdle()
        assertEquals(WearableStatus.LIVE, viewModel.uiState.value.connectionStatus)

        fakeEventFlow.emit("""{"type":"status","status":"error"}""")
        advanceUntilIdle()
        assertEquals(WearableStatus.ERROR, viewModel.uiState.value.connectionStatus)

        fakeEventFlow.emit("""{"type":"status","status":"disconnected"}""")
        advanceUntilIdle()
        assertEquals(WearableStatus.IDLE, viewModel.uiState.value.connectionStatus)
    }

    @Test
    fun `triggerRecalibrate dispatches heel_zero sessionCommand and updates state on success`() = testScope.runTest {
        advanceUntilIdle()

        val callbackSlot = slot<(Result<String>) -> Unit>()
        every { mockConnection.sessionCommand("heel_zero", null, capture(callbackSlot)) } answers {
            callbackSlot.captured.invoke(Result.success("ok"))
        }

        viewModel.triggerRecalibrate()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isRecalibrating)
        assertEquals("Recalibration complete.", viewModel.uiState.value.recalibrateMessage)
    }

    @Test
    fun `triggerRecalibrate reports failure message when command fails`() = testScope.runTest {
        advanceUntilIdle()

        val callbackSlot = slot<(Result<String>) -> Unit>()
        every { mockConnection.sessionCommand("heel_zero", null, capture(callbackSlot)) } answers {
            callbackSlot.captured.invoke(Result.failure(RuntimeException("I2C Timeout")))
        }

        viewModel.triggerRecalibrate()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isRecalibrating)
        assertEquals("Failed: I2C Timeout", viewModel.uiState.value.recalibrateMessage)
    }

    @Test
    fun `triggerRecalibrate reports disconnected when activeConnection is null`() = testScope.runTest {
        every { mockConnectionManager.activeConnection } returns null
        advanceUntilIdle()

        viewModel.triggerRecalibrate()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isRecalibrating)
        assertEquals("Wearable disconnected.", viewModel.uiState.value.recalibrateMessage)
    }

    @Test
    fun `recalibrateIMU dispatches standing sessionCommand and updates state`() = testScope.runTest {
        advanceUntilIdle()

        val callbackSlot = slot<(Result<String>) -> Unit>()
        every { mockConnection.sessionCommand("standing", null, capture(callbackSlot)) } answers {
            callbackSlot.captured.invoke(Result.success("ok"))
        }

        viewModel.recalibrateIMU()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isRecalibrating)
        assertEquals("IMU orientation zeroed.", viewModel.uiState.value.recalibrateMessage)
    }
}
