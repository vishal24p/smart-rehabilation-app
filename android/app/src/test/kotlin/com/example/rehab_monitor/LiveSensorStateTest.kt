package com.example.rehab_monitor

import com.example.rehab_monitor.ui.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LiveSensorStateTest {
    private fun select(form: LegacySetupState) {
        form.chooseAxis(true, 1); form.chooseAxis(false, 2)
        form.chooseSign(true, 1); form.chooseSign(false, -1)
        form.confirmMounting(true)
    }

    @Test fun explicitSignedSetupIsRequiredAndConfigurationUsesExactContract() = runTest {
        val sent = mutableListOf<Map<String, Any?>>()
        val connection = WearableController(this, {}, { null }, { sent.add(it); json(analytics()) }, {}, { 0 })
        val form = LegacySetupState(connection)
        try {
            connection.connect(); connection.acceptEvent(json(sample()))
            select(form)
            assertFalse(form.setupValid)
            form.rangesConfirmed = true
            assertTrue(form.setupValid); assertFalse(form.canCalibrateMotion)
            form.configure()
            assertTrue(form.canCalibrateMotion)
            assertEquals(mapOf("action" to "configure", "config" to mapOf("ranges_confirmed" to true,
                "mounting_confirmed" to true, "thigh_axis" to mapOf("index" to 1, "sign" to 1),
                "shin_axis" to mapOf("index" to 2, "sign" to -1))), sent.single())
            form.chooseAxis(true, 0)
            assertFalse(form.mountingConfirmed); assertFalse(form.configured)
            form.confirmMounting(true); form.configure()
            assertTrue(form.configured)
            form.confirmMounting(false)
            assertFalse(form.canCalibrateMotion)
        } finally { form.dispose() }
    }

    @Test fun oneConfigureRestoresMotionCalibrationAfterInterrupted() = assertConfigureRecovery("interrupted")

    @Test fun oneConfigureRestoresMotionCalibrationAfterNeedsCalibration() = assertConfigureRecovery("needs_calibration")

    private fun assertConfigureRecovery(state: String) = runTest {
        val sent = mutableListOf<String>()
        val connection = WearableController(this, {}, { null }, {
            sent.add(it["action"] as String); json(analytics("setup"))
        }, {}, { 0 })
        val form = LegacySetupState(connection)
        try {
            connection.connect(); connection.acceptEvent(json(sample() + ("analytics" to analytics(state))))
            form.rangesConfirmed = true; select(form)
            assertTrue(form.enabled); assertTrue(form.setupValid); assertFalse(form.canCalibrateMotion)
            form.configure()
            assertEquals(listOf("configure"), sent)
            assertEquals(RehabState.setup, connection.state.value.analytics?.state)
            assertTrue("Recovery from $state", form.configured); assertTrue(form.canCalibrateMotion)
        } finally { form.dispose() }
    }

    @Test fun heelCapturesStayEnabledWithoutRangesAxesOrShin() = runTest {
        val connection = WearableController(this, {}, { null }, { json(analytics()) }, {}, { 0 })
        val form = LegacySetupState(connection)
        try {
            connection.connect(); connection.acceptEvent(json(sample() + mapOf("shin_accel" to null, "shin_gyro" to null, "fsr_left" to 800)))
            assertTrue(form.enabled); assertTrue(form.dualHeel); assertFalse(form.motionPresent)
            assertFalse(form.setupValid); assertFalse(form.canCalibrateMotion)
            connection.sendSessionCommand("heel_unloaded")
            assertFalse(form.configured)
        } finally { form.dispose() }
    }

    @Test fun delayedConfigureCannotSurviveLostAndReturnedMotionOrCalibration() = runTest {
        for (initial in listOf("setup", "interrupted", "needs_calibration")) {
            for (loss in listOf("motion", "connection", "interrupted", "needs_calibration", "edit", "ranges")) {
                val gate = CompletableDeferred<String>()
                val connection = WearableController(this, {}, { null }, { gate.await() }, {}, { 0 })
                val form = LegacySetupState(connection)
                try {
                    connection.connect(); connection.acceptEvent(json(sample() + ("analytics" to analytics(initial))))
                    form.rangesConfirmed = true; select(form)
                    val request = launch { form.configure() }; runCurrent()
                    assertFalse(form.enabled)
                    when (loss) {
                        "motion" -> connection.acceptEvent(json(sample(2) + mapOf("shin_accel" to null, "shin_gyro" to null)))
                        "connection" -> connection.acceptEvent("""{"type":"status","status":"reconnecting"}""")
                        "edit" -> form.chooseSign(true, -1)
                        "ranges" -> form.rangesConfirmed = false
                        else -> {
                            if (initial == loss) connection.acceptEvent(json(mapOf("type" to "analytics", "analytics" to analytics())))
                            connection.acceptEvent(json(mapOf("type" to "analytics", "analytics" to analytics(loss))))
                        }
                    }
                    // Both events arrive before Compose could collect a frame. Ordered listeners must see loss.
                    connection.acceptEvent(json(sample(3) + ("analytics" to analytics())))
                    gate.complete(json(analytics())); request.join()
                    assertFalse("Stale acknowledgement from $initial after $loss", form.configured)
                    assertFalse(form.canCalibrateMotion)
                } finally { form.dispose() }
            }
        }
    }

    @Test fun failedConfigurationRemainsRetryableAndPendingExcludesDuplicate() = runTest {
        val gate = CompletableDeferred<String>(); var submissions = 0
        val connection = WearableController(this, {}, { null }, { submissions++; if (submissions == 1) gate.await() else json(analytics()) }, {}, { 0 })
        val form = LegacySetupState(connection)
        try {
            connection.connect(); connection.acceptEvent(json(sample())); form.rangesConfirmed = true; select(form)
            val request = launch { form.configure() }; runCurrent(); form.configure()
            assertEquals(1, submissions)
            gate.completeExceptionally(IllegalStateException("Wait for readings and retry.")); request.join()
            assertFalse(form.configured); assertTrue(form.enabled)
            form.configure(); assertTrue(form.configured)
        } finally { form.dispose() }
    }

    @Test fun replacementConnectionDoesNotInheritConfigurationAndDisposedReplyCannotConfirm() = runTest {
        val gate = CompletableDeferred<String>()
        val connection = WearableController(this, {}, { null }, { gate.await() }, {}, { 0 })
        connection.connect(); connection.acceptEvent(json(sample()))
        val previous = LegacySetupState(connection); previous.rangesConfirmed = true; select(previous)
        val request = launch { previous.configure() }; runCurrent(); previous.dispose()
        val replacement = LegacySetupState(connection)
        gate.complete(json(analytics())); request.join()
        assertFalse(previous.configured); assertFalse(replacement.configured); assertFalse(replacement.mountingConfirmed)
        replacement.dispose()
    }

    @Test fun displayKeepsRawAndScaledValuesAndUnavailableMeaning() {
        assertEquals(listOf("X  1", "Y  -2", "Z  3"), motionAxisLabels(listOf(1.0, -2.0, 3.0), false))
        assertEquals(listOf("X  0.20", "Y  -0.30", "Z  0.40"), motionAxisLabels(listOf(.2, -.3, .4), true))
        assertEquals("—", legacyNumber(null, "°"))
        assertEquals("12.3 s", legacyNumber(12.34, " s"))
    }

    @Test fun lateAnalyticsNeverThawStoppedMetricsOrHideFrozenSummary() {
        val summary = RehabSummary(2, 60.0, 12.0, listOf(2.1, 2.2), true)
        val late = RehabAnalytics(RehabState.active, null, .6, angleDeg = 35.0, romDeg = 60.0,
            cycles = 2, lastCycleS = 2.2, heelContact = true, summary = summary)
        for (status in listOf(WearableStatus.receiving, WearableStatus.reconnecting, WearableStatus.disconnected, WearableStatus.error, WearableStatus.live)) {
            val display = legacyPanelAnalytics(WearableState(status = status, analytics = late))!!
            assertNull(display.angleDeg); assertNull(display.cycles); assertNull(display.heelContact)
            assertEquals(RehabState.interrupted, display.state); assertEquals(summary, display.summary)
        }
        val live = WearableState(latest = SensorSample(1, false, null, null, null, null, 12, null, false),
            status = WearableStatus.live, analytics = late)
        assertEquals(late, legacyPanelAnalytics(live))
    }

    @Test fun pressureUsesUnroundedBoundaryAndNeverClassifiesMissingOrZeroLoad() {
        val readings = SensorSample(1, false, null, null, null, null, 10, 12, false)
        for ((left, label) in listOf(65.0 to "Left leg more", 35.0 to "Right leg more", 50.4 to "Same",
            10000.0 / 190 to "Same", 9000.0 / 190 to "Same", 10000.0 / 189 to "Left leg more", 8900.0 / 189 to "Right leg more")) {
            assertEquals(label, heelPressureComparison(WearableState(latest = readings,
                analytics = RehabAnalytics(RehabState.setup, null, 0.0, heelShareLeft = left, heelShareRight = 100 - left))))
        }
        assertNull(heelPressureComparison(WearableState(latest = readings)))
        assertNull(heelPressureComparison(WearableState(latest = readings, analytics = RehabAnalytics(RehabState.setup, null, 0.0, heelShareLeft = 0.0, heelShareRight = 0.0))))
        assertNull(heelPressureComparison(WearableState(analytics = RehabAnalytics(RehabState.setup, null, 0.0, heelShareLeft = 50.0, heelShareRight = 50.0))))
    }

    @Test fun disconnectKeepsActiveOrEndedSummaryButClearsReadingsAndOnlySuccessfulStartClearsSummary() = runTest {
        for (active in listOf(true, false)) {
            var succeeds = false
            val connection = WearableController(this, {}, { json(analytics("interrupted") + ("summary" to if (active) summary() else null)) },
                { if (!succeeds) error("Cannot start"); json(analytics("active")) }, {}, { 0 })
            connection.connect()
            connection.acceptEvent(json(sample() + ("analytics" to (analytics(if (active) "active" else "ended") + ("summary" to if (active) null else summary())))))
            connection.disconnect()
            assertNull(connection.state.value.latest); assertTrue(connection.state.value.history.isEmpty())
            assertEquals(2, connection.state.value.analytics?.summary?.cycles)
            assertNull(connection.state.value.analytics?.angleDeg); assertNull(connection.state.value.analytics?.cycles)
            connection.connect(); connection.acceptEvent(json(sample(2) + ("analytics" to analytics("ready"))))
            assertEquals(2, connection.state.value.analytics?.summary?.cycles)
            connection.sendSessionCommand("start"); assertEquals(2, connection.state.value.analytics?.summary?.cycles)
            succeeds = true; connection.sendSessionCommand("start"); assertNull(connection.state.value.analytics?.summary)
        }
    }
}
