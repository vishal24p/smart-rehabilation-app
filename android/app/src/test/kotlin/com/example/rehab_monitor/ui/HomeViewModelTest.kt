package com.example.rehab_monitor.ui

import app.cash.turbine.test
import com.example.rehab_monitor.WearableConnectionManager
import com.example.rehab_monitor.data.ExerciseOutcome
import com.example.rehab_monitor.data.ExerciseResultRecord
import com.example.rehab_monitor.data.WorkoutAttemptRecord
import com.example.rehab_monitor.data.WorkoutSessionRecord
import com.example.rehab_monitor.data.WorkoutSessionRepository
import com.example.rehab_monitor.ui.screens.HomeViewModel
import com.example.rehab_monitor.ui.screens.WearableStatus
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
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
class HomeViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)
    private val fakeEventFlow = MutableSharedFlow<String>(replay = 1)

    private lateinit var mockConnectionManager: WearableConnectionManager
    private lateinit var mockRepository: WorkoutSessionRepository
    private lateinit var viewModel: HomeViewModel

    private fun createAttempt(id: String, exId: String, reps: Int): WorkoutAttemptRecord {
        return WorkoutAttemptRecord(
            id = id,
            exerciseId = exId,
            exerciseName = exId,
            startedAt = "2026-10-02T10:00:01Z",
            endedAt = "2026-10-02T10:00:20Z",
            result = ExerciseResultRecord(
                repetitions = reps,
                repTarget = 10,
                activeSeconds = 19.0,
                latestPeakDeg = 65.0,
                referencePeakDeg = 70.0,
                differenceDeg = -5.0,
                outcome = ExerciseOutcome.TARGET_REACHED
            )
        )
    }

    private fun createSession(id: String, startedAt: String, status: String = "ended"): WorkoutSessionRecord {
        return WorkoutSessionRecord(
            id = id,
            startedAt = startedAt,
            endedAt = if (status == "ended") "${startedAt.take(19)}Z" else null,
            status = status,
            exercises = listOf(createAttempt("att-$id", "squat", 10))
        )
    }

    @Before
    fun setUp() {
        mockConnectionManager = mockk(relaxed = true)
        mockRepository = mockk(relaxed = true)
        every { mockConnectionManager.eventFlow } returns fakeEventFlow
        coEvery { mockRepository.getRepTargets() } returns mapOf("squat" to 12, "sit_to_stand" to 15, "knee_extension" to 8)
        coEvery { mockRepository.getSessions() } returns Result.success(emptyList())
    }

    @Test
    fun `initial state defaults to squat, idle connection, and loaded rep targets`() = testScope.runTest {
        viewModel = HomeViewModel(mockConnectionManager, mockRepository, testDispatcher)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("squat", state.selectedExerciseId)
        assertEquals(WearableStatus.IDLE, state.connectionState)
        assertFalse(state.isConnecting)
        assertNull(state.historyError)
        assertEquals(12, state.repTargets[com.example.rehab_monitor.data.ExerciseType.SQUAT])
        assertEquals(15, state.repTargets[com.example.rehab_monitor.data.ExerciseType.SIT_TO_STAND])
        assertEquals(8, state.repTargets[com.example.rehab_monitor.data.ExerciseType.KNEE_EXTENSION])
    }

    @Test
    fun `loadHistory sorts sessions descending by startedAt timestamp and computes counts`() = testScope.runTest {
        val s1 = createSession("1", "2026-10-01T10:00:00Z")
        val s2 = createSession("2", "2026-10-03T10:00:00Z")
        val s3 = createSession("3", "2026-10-02T10:00:00Z")
        val s4 = createSession("4", "2026-10-02T14:00:00Z")

        coEvery { mockRepository.getSessions() } returns Result.success(listOf(s1, s2, s3, s4))

        viewModel = HomeViewModel(mockConnectionManager, mockRepository, testDispatcher)
        viewModel.loadHistory()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(4, state.sessions.size)
        // Check strict descending order
        assertEquals("2", state.sessions[0].id) // 2026-10-03
        assertEquals("4", state.sessions[1].id) // 2026-10-02 14:00
        assertEquals("3", state.sessions[2].id) // 2026-10-02 10:00
        assertEquals("1", state.sessions[3].id) // 2026-10-01

        // Check date counts
        assertEquals(1, state.sessionCountsByDate["2026-10-01"])
        assertEquals(2, state.sessionCountsByDate["2026-10-02"])
        assertEquals(1, state.sessionCountsByDate["2026-10-03"])
        assertFalse(state.isLoadingHistory)
        assertNull(state.historyError)
    }

    @Test
    fun `selectDate filters session list by exact calendar date`() = testScope.runTest {
        val s1 = createSession("1", "2026-10-01T10:00:00Z")
        val s2 = createSession("2", "2026-10-02T10:00:00Z")
        val s3 = createSession("3", "2026-10-02T15:00:00Z")
        coEvery { mockRepository.getSessions() } returns Result.success(listOf(s1, s2, s3))

        viewModel = HomeViewModel(mockConnectionManager, mockRepository, testDispatcher)
        advanceUntilIdle()

        // Select October 2nd, 2026 (month is 0-indexed: 9 = October)
        viewModel.selectDate(2026, 9, 2)

        val state = viewModel.uiState.value
        assertEquals(2, state.filteredSessions.size)
        assertTrue(state.filteredSessions.all { it.startedAt.startsWith("2026-10-02") })

        // Select October 1st, 2026
        viewModel.selectDate(2026, 9, 1)
        val filtered1 = viewModel.uiState.value.filteredSessions
        assertEquals(1, filtered1.size)
        assertEquals("1", filtered1[0].id)
    }

    @Test
    fun `changeMonth transitions month and year correctly across boundaries`() = testScope.runTest {
        viewModel = HomeViewModel(mockConnectionManager, mockRepository, testDispatcher)
        advanceUntilIdle()

        // Set to December 2026
        viewModel.selectDate(2026, 11, 15) // Month 11 is December
        assertEquals(11, viewModel.uiState.value.selectedMonth)
        assertEquals(2026, viewModel.uiState.value.selectedYear)

        // Advance 1 month -> January 2027
        viewModel.changeMonth(1)
        val janState = viewModel.uiState.value
        assertEquals(0, janState.selectedMonth) // Month 0 is January
        assertEquals(2027, janState.selectedYear)

        // Go back 1 month -> December 2026
        viewModel.changeMonth(-1)
        val decState = viewModel.uiState.value
        assertEquals(11, decState.selectedMonth)
        assertEquals(2026, decState.selectedYear)
    }

    @Test
    fun `loadHistory sets historyError when repository returns failure`() = testScope.runTest {
        coEvery { mockRepository.getSessions() } returns Result.failure(RuntimeException("Database disk I/O error"))

        viewModel = HomeViewModel(mockConnectionManager, mockRepository, testDispatcher)
        viewModel.loadHistory()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("History unavailable. Retry loading.", state.historyError)
        assertFalse(state.isLoadingHistory)
    }

    @Test
    fun `connection state transitions reactively on status and sample events`() = testScope.runTest {
        viewModel = HomeViewModel(mockConnectionManager, mockRepository, testDispatcher)
        advanceUntilIdle()

        viewModel.uiState.test {
            assertEquals(WearableStatus.IDLE, awaitItem().connectionState)

            // 1. Status event: connecting
            fakeEventFlow.emit("""{"type":"status","status":"connecting","message":"Connecting to REHAB…"}""")
            val connectingState = awaitItem()
            assertEquals(WearableStatus.CONNECTING, connectingState.connectionState)
            assertEquals("Connecting to REHAB…", connectingState.connectionMessage)
            assertTrue(connectingState.isConnecting)

            // 2. Status event: live
            fakeEventFlow.emit("""{"type":"status","status":"live","message":"Wearable live"}""")
            val liveState = awaitItem()
            assertEquals(WearableStatus.LIVE, liveState.connectionState)
            assertFalse(liveState.isConnecting)

            // 3. Status event: error
            fakeEventFlow.emit("""{"type":"status","status":"error","message":"Wi-Fi failed"}""")
            val errorState = awaitItem()
            assertEquals(WearableStatus.ERROR, errorState.connectionState)
            assertEquals("Wi-Fi failed", errorState.connectionMessage)

            // 4. Sample packet triggers LIVE transition
            fakeEventFlow.emit("""{"type":"sample","fsr_left":400,"fsr_right":600}""")
            val sampleState = awaitItem()
            assertEquals(WearableStatus.LIVE, sampleState.connectionState)
        }
    }

    @Test
    fun `selectExercise updates selectedExerciseId in state`() = testScope.runTest {
        viewModel = HomeViewModel(mockConnectionManager, mockRepository, testDispatcher)
        advanceUntilIdle()

        viewModel.selectExercise("knee_extension")
        assertEquals("knee_extension", viewModel.uiState.value.selectedExerciseId)

        viewModel.selectExercise("sit_to_stand")
        assertEquals("sit_to_stand", viewModel.uiState.value.selectedExerciseId)
    }

    @Test
    fun `closeUnfinishedSession calls repository closeSession and reloads history`() = testScope.runTest {
        val activeSession = createSession("active-123", "2026-10-02T10:00:00Z", status = "active")
        val closedSession = activeSession.copy(status = "ended", endedAt = "2026-10-02T10:30:00Z")

        coEvery { mockRepository.closeSession("active-123") } returns Result.success(closedSession)
        coEvery { mockRepository.getSessions() } returns Result.success(listOf(closedSession))

        viewModel = HomeViewModel(mockConnectionManager, mockRepository, testDispatcher)
        advanceUntilIdle()

        viewModel.selectSessionDetail(activeSession)
        assertEquals(activeSession, viewModel.uiState.value.selectedSessionForDetail)

        viewModel.closeUnfinishedSession(activeSession)
        advanceUntilIdle()

        coVerify { mockRepository.closeSession("active-123") }
        assertNull(viewModel.uiState.value.selectedSessionForDetail)
    }
}
