package com.example.rehab_monitor

import com.example.rehab_monitor.ui.SessionHistoryState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class SessionHistoryTest {
    @Test fun localMidnightGroupingUsesSessionStartNotUtcOrEnd() = runTest {
        val zone = ZoneId.of("Asia/Kolkata")
        val rows = listOf(WorkoutSession("late", Instant.parse("2024-02-28T18:35:00Z")),
            WorkoutSession("early", Instant.parse("2024-02-28T18:25:00Z")),
            WorkoutSession("later", Instant.parse("2024-02-29T12:00:00Z")))
        val history = SessionHistoryState({ rows }, LocalDate.of(2024, 2, 29), zone)
        history.load()
        assertEquals(listOf("later", "late"), history.selected.map { it.id })
        assertEquals(2, history.count(LocalDate.of(2024, 2, 29)))
        history.choose(LocalDate.of(2024, 2, 28)); assertEquals("early", history.selected.single().id)
        assertEquals(YearMonth.of(2024, 2), history.month)
    }
    @Test fun leapDayAndMonthNavigationCrossYearBoundaries() = runTest {
        val history = SessionHistoryState({ emptyList() }, LocalDate.of(2024, 2, 29), ZoneOffset.UTC)
        history.load(); assertEquals(29, history.month.lengthOfMonth())
        history.changeMonth(1); assertEquals(LocalDate.of(2024, 3, 1), history.day)
        history.choose(LocalDate.of(2027, 1, 3)); history.changeMonth(-1)
        assertEquals(YearMonth.of(2026, 12), history.month); assertEquals(LocalDate.of(2026, 12, 1), history.day)
        history.changeMonth(1); assertEquals(YearMonth.of(2027, 1), history.month)
    }
    @Test fun historyFailureRetriesSavedRecordsWithoutAcquisition() = runTest {
        var fail = true
        val saved = WorkoutSession("unfinished", Instant.parse("2026-10-06T00:00:00Z"))
        val history = SessionHistoryState({ if (fail) error("storage"); listOf(saved) }, LocalDate.of(2026, 10, 6), ZoneOffset.UTC)
        history.load(); assertEquals("History unavailable. Retry loading.", history.error)
        assertTrue(history.sessions.isEmpty()); assertFalse(history.loading)
        fail = false; history.load(); assertNull(history.error); assertEquals(listOf(saved), history.selected)
        assertEquals("active", history.selected.single().status)
    }
}
