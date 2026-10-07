package com.example.rehab_monitor

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import com.example.rehab_monitor.ui.workoutThighSnapshot

@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutControllerTest {
    private class Rig(scope: CoroutineScope) {
        var time = Instant.parse("2026-10-06T08:00:00Z")
        var id = 0
        var failSave = false
        var failCommand = false
        var changedIdentity = false
        var saveGate: CompletableDeferred<Unit>? = null
        var beginGate: CompletableDeferred<Unit>? = null
        var stopSnapshot: String? = null
        var stops = 0
        val writes = mutableListOf<WorkoutSession>()
        val saved = mutableMapOf<String, WorkoutSession>()
        val commands = mutableListOf<Map<String, Any?>>()
        val reference = ExerciseReference("squat", 50.0, 30.0, 7.5, "2026-10-06T00:00:00Z")
        val connection = WearableController(scope, {}, { stops++; stopSnapshot }, {
            commands.add(it)
            if (failCommand) error("Command failed. Retry.")
            when (it["action"]) {
                "thigh_session_begin" -> {
                    val exercise = (it["config"] as Map<*, *>)["exercise_id"] as String
                    emit("zeroing", exercise)
                    beginGate?.await()
                    response(ThighAnalytics("zeroing", exercise))
                }
                "thigh_cancel" -> response(ThighAnalytics("idle"))
                else -> response(ThighAnalytics("ended", "squat", repetitions = 1, result = result(1, 2, "ended_early")))
            }
        }, {}, { 0 })
        val owner = WorkoutController(connection, mapOf("squat" to 2, "sit_to_stand" to 3), {
            writes.add(it)
            saveGate?.await()
            if (failSave) error("storage")
            val validated = WorkoutSession.fromJson(it.toJson())
            saved[it.id] = validated
            if (changedIdentity) validated.copy(id = "different") else validated
        }, scope, { time.also { time = time.plusSeconds(1) } }, { "id-${++id}" })
        init { connection.connect(); connection.acceptEvent(json(sample())) }
        fun response(thigh: ThighAnalytics) = json(analytics() + ("thigh" to thigh.toJson()))
        fun emit(state: String, exercise: String? = "squat", frozen: ThighExerciseResult? = null, reason: String? = null) {
            connection.acceptEvent(json(mapOf("type" to "analytics", "analytics" to
                (analytics() + ("thigh" to ThighAnalytics(state, exercise, reason, repetitions = frozen?.repetitions ?: 0, result = frozen).toJson())))))
        }
        suspend fun begin() { assertTrue(owner.start()); assertTrue(owner.beginExercise("squat", reference)) }
    }
    companion object {
        fun result(reps: Int = 2, target: Int = 2, outcome: String = "target_reached") =
            ThighExerciseResult(reps, target, 12.5, if (reps == 0) null else 45.0, 50.0, if (reps == 0) null else -5.0, outcome)
    }

    @Test fun completedChildKeepsSavedOrPendingResultAcrossActualReconnectIdleSample() = runTest {
        for (saveFails in listOf(false, true)) {
            val rig = Rig(this); rig.begin(); rig.emit("active"); rig.failSave = saveFails
            rig.emit("ended", frozen = result()); runCurrent()
            val attempt = rig.owner.preview!!.exercises.single()
            rig.owner.interrupt()
            rig.connection.connect()
            rig.connection.acceptEvent(json(sample().plus("analytics" to (analytics() +
                ("thigh" to ThighAnalytics("idle").toJson())))))
            val live = rig.connection.state.value.thigh
            assertEquals("idle", live!!.state); assertNull(live.result)
            val display = workoutThighSnapshot(live, attempt)!!
            assertEquals(attempt.result, display.result)
            assertEquals(2, display.repetitions)
            assertEquals(45.0, display.latestPeakDeg!!, 0.0)
            assertEquals(-5.0, display.differenceDeg!!, 0.0)
            assertEquals("ended", display.state)
            assertEquals(saveFails, rig.owner.needsRetry)
            assertEquals(2, rig.writes.size)
            // A new child/never-active cancelled zero has no terminal attempt to freeze.
            assertEquals(live, workoutThighSnapshot(live, null))
            rig.owner.dispose()
        }
    }

    @Test fun failedCreationRetriesExactIdentityAndBlocksSelection() = runTest {
        val rig = Rig(this); rig.failSave = true
        assertFalse(rig.owner.start())
        val pending = rig.owner.preview!!
        assertNull(rig.owner.record); assertTrue(rig.owner.needsRetry); assertFalse(rig.owner.canChoose)
        assertFalse(rig.owner.beginExercise("squat", rig.reference))
        assertFalse(rig.owner.start())
        assertEquals(1, rig.writes.size)
        rig.failSave = false
        assertTrue(rig.owner.retry())
        assertEquals(listOf(pending, pending), rig.writes)
        assertTrue(rig.owner.canChoose); assertNull(rig.owner.error)
    }

    @Test fun rapidTransitionsAndSequentialTargetsSaveExactlyOnce() = runTest {
        val rig = Rig(this); rig.begin()
        rig.emit("active"); rig.emit("ended", frozen = result()); rig.emit("ended", frozen = result())
        runCurrent()
        val first = rig.owner.record!!.exercises.single()
        assertTrue(rig.owner.canChoose)
        assertTrue(rig.owner.beginExercise("sit_to_stand", rig.reference.copy(exerciseId = "sit_to_stand")))
        rig.emit("active", "sit_to_stand"); rig.emit("ended", "sit_to_stand", result(3, 3)); runCurrent()
        assertTrue(rig.owner.finish())
        assertEquals(5, rig.owner.record!!.totalReps)
        assertEquals("ended", rig.owner.record!!.status)
        assertNotEquals(first.id, rig.owner.record!!.exercises.last().id)
        assertEquals(listOf(2, 3), rig.commands.map { (it["config"] as Map<*, *>)["rep_target"] })
        assertEquals(4, rig.writes.size)
        assertEquals(1, rig.saved.size)
    }

    @Test fun resultFailureAndRetryFailureKeepFrozenAttemptAndPayload() = runTest {
        val rig = Rig(this); rig.begin(); rig.emit("active"); rig.failSave = true
        rig.emit("ended", frozen = result()); runCurrent()
        val pending = rig.owner.preview!!; val attemptId = pending.exercises.single().id
        rig.emit("ended", frozen = result()); runCurrent()
        assertEquals(1, rig.owner.preview!!.exercises.count { it.id == attemptId })
        assertTrue(rig.owner.record!!.exercises.isEmpty()); assertTrue(rig.owner.hasAttempt)
        assertFalse(rig.owner.canChoose); assertTrue(rig.owner.needsRetry); assertFalse(rig.owner.finish())
        assertFalse(rig.owner.retry()); assertEquals(pending, rig.writes.last())
        rig.failSave = false; assertTrue(rig.owner.retry())
        assertEquals(attemptId, rig.owner.record!!.exercises.single().id)
        assertEquals(pending, rig.writes.last()); assertFalse(rig.owner.hasAttempt)
        rig.emit("ended", frozen = result()); runCurrent(); assertEquals(4, rig.writes.size)
    }

    @Test fun zeroCancelAndNaturalZeroLossNeverInventResults() = runTest {
        val rig = Rig(this); rig.begin()
        assertTrue(rig.owner.endExercise())
        assertNull(rig.connection.state.value.thigh?.exerciseId)
        assertFalse(rig.owner.hasAttempt); assertTrue(rig.owner.record!!.exercises.isEmpty())
        assertTrue(rig.owner.beginExercise("squat", rig.reference))
        rig.connection.acceptEvent("""{"type":"status","status":"disconnected","message":"Connection lost during zero"}""")
        assertFalse(rig.owner.hasAttempt); assertTrue(rig.owner.canChoose); assertEquals(1, rig.writes.size)
    }

    @Test fun pendingBeginAckBlocksEndAndFailedCancelRetainsAttempt() = runTest {
        val rig = Rig(this); assertTrue(rig.owner.start()); rig.beginGate = CompletableDeferred()
        val begin = async { rig.owner.beginExercise("squat", rig.reference) }; runCurrent()
        assertTrue(rig.connection.state.value.commandPending); assertFalse(rig.owner.endExercise())
        assertEquals(1, rig.commands.size)
        rig.beginGate!!.complete(Unit); assertTrue(begin.await())
        rig.failCommand = true; assertFalse(rig.owner.endExercise()); assertTrue(rig.owner.hasAttempt)
        rig.failCommand = false; assertTrue(rig.owner.endExercise()); assertFalse(rig.owner.hasAttempt)
        assertTrue(rig.owner.record!!.exercises.isEmpty())
    }

    @Test fun earlyEndAndInterruptSaveActualCompletedRepsOnce() = runTest {
        val rig = Rig(this); rig.begin(); rig.emit("active")
        assertTrue(rig.owner.endExercise())
        assertEquals("ended_early", rig.owner.record!!.exercises.single().result.outcome)
        assertEquals(WearableStatus.live, rig.connection.state.value.status)
        assertTrue(rig.owner.beginExercise("squat", rig.reference)); rig.emit("active")
        rig.stopSnapshot = rig.response(ThighAnalytics("interrupted", "squat", repetitions = 1, result = result(1, 2, "interrupted")))
        rig.owner.interrupt(); rig.owner.interrupt()
        assertEquals(listOf("ended_early", "interrupted"), rig.owner.record!!.exercises.map { it.result.outcome })
        assertEquals(2, rig.owner.record!!.totalReps); assertEquals(3, rig.writes.size)
        assertEquals(WearableStatus.disconnected, rig.connection.state.value.status)
    }

    @Test fun terminalSaveEnqueuesBeforeDisconnectCompletesAndWaitsForWrite() = runTest {
        val rig = Rig(this); rig.begin(); rig.emit("active"); rig.saveGate = CompletableDeferred()
        rig.stopSnapshot = rig.response(ThighAnalytics("interrupted", "squat", result = result(1, 2, "interrupted")))
        val interruption = async { rig.owner.interrupt() }; runCurrent()
        assertEquals(2, rig.writes.size); assertTrue(rig.owner.busy); assertFalse(interruption.isCompleted)
        assertFalse(rig.owner.canChoose); assertFalse(rig.owner.finish())
        rig.saveGate!!.complete(Unit); interruption.await()
        assertFalse(rig.owner.hasAttempt); assertEquals(1, rig.owner.record!!.exercises.size)
    }

    @Test fun failedEndSessionRetriesExactEndedSnapshotThenCanLeave() = runTest {
        val rig = Rig(this); assertTrue(rig.owner.start()); rig.failSave = true
        assertFalse(rig.owner.finish())
        val pending = rig.owner.preview!!
        assertEquals("active", rig.owner.record!!.status); assertEquals("ended", pending.status)
        assertFalse(rig.owner.canChoose); assertFalse(rig.owner.finish())
        rig.failSave = false; assertTrue(rig.owner.retry())
        assertEquals(pending, rig.owner.record); assertFalse(rig.owner.needsRetry)
        assertTrue(rig.owner.finish()); assertEquals(3, rig.writes.size)
    }

    @Test fun shortGapAndInterruptedZeroAllowSamePageRestartWithoutFakeHistory() = runTest {
        val rig = Rig(this); rig.begin()
        rig.emit("interrupted", reason = "Thigh readings unavailable for 10 seconds; set session zero again.")
        assertFalse(rig.owner.hasAttempt); assertTrue(rig.owner.canChoose)
        assertTrue(rig.owner.beginExercise("squat", rig.reference)); rig.emit("active")
        rig.emit("active", reason = "Readings paused; return upright and hold still to continue.")
        assertTrue(rig.owner.hasAttempt); assertEquals(1, rig.writes.size); assertEquals(0, rig.stops)
        rig.emit("active"); rig.emit("interrupted", frozen = result(1, 2, "interrupted")); runCurrent()
        assertEquals(1, rig.owner.record!!.exercises.size); assertEquals(WearableStatus.live, rig.connection.state.value.status)
    }

    @Test fun invalidTargetAndChangedSavedIdentityRemainBlocked() = runTest {
        val rig = Rig(this); rig.changedIdentity = true
        assertFalse(rig.owner.start()); assertNull(rig.owner.record); assertTrue(rig.owner.needsRetry)
        rig.changedIdentity = false; assertTrue(rig.owner.retry())
        val invalid = WorkoutController(rig.connection, mapOf("squat" to 1001), { it }, this, { rig.time }, { "bad-target" })
        assertTrue(invalid.start()); assertFalse(invalid.beginExercise("squat", rig.reference))
        assertEquals("Set the exercise target in Settings.", invalid.error)
        assertEquals(0, rig.commands.size); invalid.dispose()
    }
}
