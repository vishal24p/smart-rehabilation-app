package com.example.rehab_monitor

import com.example.rehab_monitor.ui.ReferenceScreenState
import com.example.rehab_monitor.ui.SettingsScreenState
import com.example.rehab_monitor.ui.sessionZeroNumber
import com.example.rehab_monitor.ui.InlineReferenceReturnState
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test

class ReferenceSettingsTest {
    private val zero = mapOf<String, Any?>("version" to 1, "adc_max" to 1023,
        "left" to mapOf("baseline" to 12.0, "deadband" to 5.0),
        "right" to mapOf("baseline" to 11.0, "deadband" to 5.0))
    private val oldReference = ExerciseReference("squat", 45.0, 27.0, 6.75, "2026-10-06T00:00:00Z")

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun inlineBackDuringPendingBeginOrFinishKeepsRecorderAndNeverSkipsCancel() = runTest {
        for (action in listOf("thigh_reference_begin", "thigh_reference_finish")) {
            val acknowledgement = CompletableDeferred<String>()
            val commands = mutableListOf<String>()
            val connection = WearableController(this, {}, { null }, {
                commands.add(it["action"] as String)
                if (it["action"] == "thigh_cancel") json(analytics().plus("thigh" to ThighAnalytics("idle").toJson()))
                else acknowledgement.await()
            }, {}, { 0 })
            connection.connect(); connection.acceptEvent(json(sample()))
            val returning = InlineReferenceReturnState()
            val command = launch { connection.sendSessionCommand(action) }
            runCurrent()
            assertFalse(returning.leave(connection, busy = false))
            assertEquals(listOf(action), commands)
            acknowledgement.complete(json(analytics().plus("thigh" to ThighAnalytics("recording", "squat").toJson())))
            command.join()
            assertFalse(returning.leave(connection, busy = true)) // Recording save/load owns the same Back barrier.
            assertEquals(listOf(action), commands)
            assertTrue(returning.leave(connection, busy = false))
            assertEquals(listOf(action, "thigh_cancel"), commands)
            assertEquals("idle", connection.state.value.thigh?.state)
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun failedInlineCancelRetainsRecorderAndRetryExcludesDuplicateBack() = runTest {
        var fail = true
        val acknowledgement = CompletableDeferred<String>()
        var commands = 0
        val connection = WearableController(this, {}, { null }, {
            commands++
            if (fail) error("Cancel failed. Retry.") else acknowledgement.await()
        }, {}, { 0 })
        connection.connect(); connection.acceptEvent(json(sample().plus("analytics" to analytics().plus("thigh" to ThighAnalytics("reference_ready", "squat", recordedPeakDeg = 60.0).toJson()))))
        val returning = InlineReferenceReturnState()
        assertFalse(returning.leave(connection, busy = false))
        assertEquals("Cancel failed. Retry.", connection.state.value.commandError)
        assertEquals("reference_ready", connection.state.value.thigh?.state)
        assertFalse(returning.returning)
        fail = false
        var left = false
        val retry = launch { left = returning.leave(connection, busy = false) }
        runCurrent()
        assertTrue(returning.returning)
        assertFalse(returning.leave(connection, busy = false))
        assertEquals(2, commands)
        assertFalse(left)
        acknowledgement.complete(json(analytics().plus("thigh" to ThighAnalytics("idle").toJson())))
        retry.join()
        assertTrue(left)
        assertFalse(returning.returning)
        assertNull(connection.state.value.commandError)
    }

    @Test fun invalidTargetsDisableSaveAndNeverWrite() = runTest {
        var writes = 0
        val form = SettingsScreenState({ AppSettings() }, { writes++; it })
        form.load()
        for (input in listOf("0", "1001", "1.5", "", " ", "-1", "+1", "x", "999999999999999999")) {
            form.editTarget("squat", input)
            assertFalse("input=$input", form.saveEnabled)
            form.saveTargets()
        }
        assertEquals(0, writes)
        for (input in listOf("1", "1000", " 14 ")) {
            form.editTarget("squat", input)
            assertTrue(form.saveEnabled)
        }
        assertEquals("10", form.targets["sit_to_stand"])
    }

    @Test fun targetAndLegSavesPreserveBaselineAndRetryExactCandidate() = runTest {
        var saved = AppSettings("left", validateHeelZero(zero), mapOf("squat" to 10, "sit_to_stand" to 10))
        var fail = true
        val candidates = mutableListOf<AppSettings>()
        val form = SettingsScreenState({ saved }, { candidates.add(it); if (fail) error("storage"); saved = it; it })
        form.load()
        form.saveLeg("right")
        assertEquals("left", form.settings.injuredLeg)
        fail = false
        form.retry()
        assertEquals(candidates[0], candidates[1])
        form.editTarget("squat", "14"); form.editTarget("sit_to_stand", "7")
        form.saveTargets()
        assertEquals(mapOf("squat" to 14, "sit_to_stand" to 7), saved.repTargets)
        assertEquals("right", saved.injuredLeg)
        assertEquals(zero, saved.heelZero)
    }

    @Test fun cancelledRejectedAndFailedRerecordKeepOldReferenceUntilExplicitSave() = runTest {
        var savedReference = oldReference
        var fail = true
        val form = ReferenceScreenState("squat", { listOf(savedReference) }, {
            if (fail) error("storage"); savedReference = it; it
        })
        form.load()
        // Preview and cancellation never call save.
        assertEquals(oldReference, savedReference)
        assertFalse(form.save(9.0))
        assertEquals(oldReference, savedReference)
        assertFalse(form.save(60.0))
        assertEquals(oldReference, savedReference)
        assertEquals(oldReference, form.references["squat"])
        fail = false
        assertTrue(form.save(60.0))
        assertEquals(60.0, savedReference.peakDeg, 0.0)
        assertEquals(60.0, savedReference.bendThresholdDeg, 0.0)
        assertEquals(10.0, savedReference.uprightBandDeg, 0.0)
        assertTrue(savedReference.recordedAt.endsWith("Z"))
    }

    @Test fun captureRequiresFreshTransitionAndSuccessfulTerminalState() = runTest {
        var writes = 0
        val form = SettingsScreenState({ AppSettings() }, { writes++; it })
        form.load()
        val restored = RehabAnalytics(RehabState.setup, null, 1.0, heelZero = validateHeelZero(zero))
        form.beginCapture(restored)
        assertNull(form.observeCapture(WearableState(status = WearableStatus.live, analytics = restored)))
        assertEquals(0, writes)
        assertNull(form.observeCapture(WearableState(status = WearableStatus.live,
            analytics = RehabAnalytics(RehabState.heelZero, null, .3))))
        val candidate = form.observeCapture(WearableState(status = WearableStatus.live, analytics = restored))!!
        form.saveBaseline(candidate)
        assertEquals(1, writes)
        assertEquals(1, form.settings.heelZero!!["version"])
        assertEquals(1023, form.settings.heelZero!!["adc_max"])
        assertNull(form.observeCapture(WearableState(status = WearableStatus.live, analytics = restored)))
        form.beginCapture(restored)
        form.observeCapture(WearableState(status = WearableStatus.live, analytics = RehabAnalytics(RehabState.heelZero, null, .5)))
        assertNull(form.observeCapture(WearableState(status = WearableStatus.disconnected, analytics = restored)))
        assertEquals("Capture stopped. Reconnect and retry.", form.error)
        assertEquals(1, writes)
    }

    @Test fun zeroCountdownDependsOnlyOnProcessorProgress() {
        assertEquals(3, sessionZeroNumber(0.0))
        assertEquals(2, sessionZeroNumber(.4))
        assertEquals(1, sessionZeroNumber(.8))
        assertEquals(1, sessionZeroNumber(1.0))
        assertEquals(3, sessionZeroNumber(0.0))
    }

    @Test fun captureTransitionsInsideCommandAcknowledgementSaveOnce() = runTest {
        var writes = 0
        val form = SettingsScreenState({ AppSettings("right", repTargets = mapOf("squat" to 14, "sit_to_stand" to 7)) }, { writes++; it })
        form.load()
        lateinit var connection: WearableController
        connection = WearableController(this, {}, { null }, {
            connection.acceptEvent(json(mapOf("type" to "analytics", "analytics" to analytics("heel_zero"))))
            json(analytics().plus(mapOf("progress" to 1.0, "heel_zero" to zero)))
        }, {}, { 0 })
        connection.connect(); connection.acceptEvent(json(sample().plus("fsr_left" to 11)))
        val listener: (WearableState) -> Unit = { sensor ->
            form.observeCapture(sensor)?.let { baseline -> launch(start = CoroutineStart.UNDISPATCHED) { form.saveBaseline(baseline) } }
        }
        connection.addListener(listener)
        form.beginCapture(connection.state.value.analytics)
        connection.sendSessionCommand("heel_zero")
        form.captureAcknowledged(connection.state.value)
        assertEquals(1, writes)
        assertFalse(form.capturing)
        assertNull(form.error)
        assertEquals("Baseline saved", form.message)
        assertEquals(mapOf("squat" to 14, "sit_to_stand" to 7), form.settings.repTargets)
        assertEquals("right", form.settings.injuredLeg)
        connection.removeListener(listener)
    }
}
