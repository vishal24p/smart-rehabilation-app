package com.example.rehab_monitor

import com.example.rehab_monitor.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

internal fun gaitReference(date: String = "2026-10-06T12:00:00Z") = GaitReference.fromJson(mapOf(
    "measurement_version" to "gait_forefoot_timing_v1", "placement" to "right_thigh_shin_bilateral_forefeet",
    "recorded_at" to date, "right_strides" to 10, "left_strides" to 11,
    "metrics" to gaitTimingKeys.associateWith { if (it == "cadence_spm") 120.0 else if (it.contains("stride")) 1.0 else .5 }))
internal fun gaitMetrics() = GaitMetrics.fromJson(GaitMetrics.empty().toJson() + mapOf(
    "duration_s" to 20.0, "distance_m" to 12.0, "right_steps" to 12, "left_steps" to 12,
    "right_strides" to 10, "left_strides" to 11) + gaitReference().metrics)
internal fun gaitAnalytics(state: String = "ready", preview: GaitReference? = null, summary: GaitSummary? = null,
    reason: String? = null) = analytics() + ("gait" to GaitAnalytics(state, reason, .4, gaitMetrics(), referencePreview = preview, summary = summary).toJson())
internal fun gaitSample(state: String = "setup", time: Long = 1) = sample(time) +
    mapOf("fsr_left" to 800, "analytics" to gaitAnalytics(state))

@OptIn(ExperimentalCoroutinesApi::class)
class GaitStateTest {
    private fun select(form: GaitSessionState) {
        form.chooseAxis(true, 1); form.chooseAxis(false, 2)
        form.chooseSign(true, 1); form.chooseSign(false, -1)
        form.confirmRanges(true); form.confirmMapping(true); form.confirmMounting(true)
    }
    private fun emit(connection: WearableController, state: String, preview: GaitReference? = null,
        summary: GaitSummary? = null, reason: String? = null) {
        connection.acceptEvent(json(mapOf("type" to "analytics", "analytics" to gaitAnalytics(state, preview, summary, reason))))
    }

    @Test fun offlineEditsNeedAllChannelsAndSignedConfirmationsBeforeExactConfigure() = runTest {
        val sent = mutableListOf<Map<String, Any?>>()
        val connection = WearableController(this, {}, { null }, { sent.add(it); json(gaitAnalytics("setup")) }, {}, { 0 })
        val form = GaitSessionState(connection, { null }, { it })
        try {
            assertTrue(form.editable); select(form); assertFalse(form.setupValid)
            connection.connect(); connection.acceptEvent(json(gaitSample() + mapOf("fsr_left" to null)))
            assertFalse(form.setupValid); form.configure(); assertTrue(sent.isEmpty())
            connection.acceptEvent(json(gaitSample())); assertTrue(form.setupValid)
            form.confirmMapping(false); assertFalse(form.setupValid); form.confirmMapping(true)
            form.configure(); assertTrue(form.configured)
            assertEquals(mapOf("action" to "gait_configure", "config" to mapOf(
                "ranges_confirmed" to true, "mounting_confirmed" to true, "forefoot_mapping_confirmed" to true,
                "thigh_axis" to mapOf("index" to 1, "sign" to 1), "shin_axis" to mapOf("index" to 2, "sign" to -1))), sent.single())
            assertFalse(form.walking); assertFalse(form.startEnabled)
            form.chooseSign(true, -1); assertFalse(form.mountingConfirmed); assertFalse(form.configured)
        } finally { form.dispose() }
    }

    @Test fun oneConfigureRestoresCalibrationAfterInterruptedWithUsableLiveChannels() = runTest {
        val sent = mutableListOf<String>()
        val connection = WearableController(this, {}, { null }, {
            sent.add(it["action"] as String); json(gaitAnalytics("setup"))
        }, {}, { 0 })
        val form = GaitSessionState(connection, { null }, { it })
        try {
            connection.connect(); connection.acceptEvent(json(gaitSample("interrupted"))); select(form)
            assertTrue(form.enabled); assertTrue(form.setupValid); assertFalse(form.canCalibrate)
            form.configure()
            assertEquals(listOf("gait_configure"), sent)
            assertEquals("setup", form.state)
            assertTrue(form.configured); assertTrue(form.canCalibrate)
        } finally { form.dispose() }
    }

    @Test fun invalidDistanceToleranceAndAbsentBaselineBlockManualStarts() = runTest {
        val sent = mutableListOf<Map<String, Any?>>()
        val connection = WearableController(this, {}, { null }, { sent.add(it); json(gaitAnalytics()) }, {}, { 0 })
        val form = GaitSessionState(connection, { null }, { it })
        try {
            form.load(); connection.connect(); connection.acceptEvent(json(gaitSample())); select(form); form.configure()
            for (bad in listOf("", "0", "-1", "NaN", "Infinity", "abc")) {
                form.distance = bad; assertFalse(form.startEnabled); form.start(true)
            }
            form.distance = " 12.25 "
            for (bad in listOf("", "0", "-1", "NaN", "Infinity", "101", "abc")) {
                form.tolerance = bad; assertFalse(form.startEnabled)
            }
            form.tolerance = "100"; assertTrue(form.startEnabled); assertFalse(form.comparisonEnabled)
            form.start(false); assertEquals(1, sent.size)
            form.start(true)
            assertEquals(mapOf("action" to "gait_reference_begin", "config" to mapOf("distance_m" to 12.25, "tolerance_pct" to 100.0)), sent.last())
        } finally { form.dispose() }
    }

    @Test fun calibrationCapturesAreIndependentAndCancelRequiresReconfiguration() = runTest {
        val sent = mutableListOf<String>()
        val connection = WearableController(this, {}, { null }, {
            val action = it["action"] as String; sent.add(action)
            json(gaitAnalytics(if (action == "gait_standing") "standing" else "setup"))
        }, {}, { 0 })
        val old = gaitReference(); val form = GaitSessionState(connection, { old }, { it })
        try {
            form.load(); connection.connect(); connection.acceptEvent(json(gaitSample())); select(form)
            form.calibrate("gait_forefoot_unloaded"); assertTrue(sent.isEmpty())
            form.configure(); form.calibrate("gait_forefoot_unloaded"); form.calibrate("gait_forefoot_loaded")
            assertEquals(listOf("gait_configure", "gait_forefoot_unloaded", "gait_forefoot_loaded"), sent)
            form.calibrate("gait_standing"); assertTrue(form.calibrating); assertFalse(form.editable)
            form.calibrate("gait_forefoot_loaded"); assertEquals(4, sent.size)
            form.cancelCalibration(); assertEquals("gait_cancel", sent.last()); assertFalse(form.configured)
            assertEquals(old, form.baseline)
        } finally { form.dispose() }
    }

    @Test fun failedLoadBlocksStartsAndReplacementUntilExplicitRetry() = runTest {
        var fail = true; val gate = CompletableDeferred<GaitReference?>(); var saves = 0
        val connection = WearableController(this, {}, { null }, { json(gaitAnalytics()) }, {}, { 0 })
        val form = GaitSessionState(connection, { if (fail) error("load failed") else gate.await() }, { saves++; it })
        try {
            form.load(); assertTrue(form.loadFailed)
            connection.connect(); connection.acceptEvent(json(gaitSample())); select(form); form.configure(); form.distance = "12"
            assertFalse(form.startEnabled); assertFalse(form.comparisonEnabled)
            val preview = gaitReference("2026-10-06T13:00:00Z"); emit(connection, "reference_ready", preview)
            assertFalse(form.saveEnabled); form.savePreview(); assertEquals(0, saves)
            fail = false; val retry = launch { form.load() }; runCurrent()
            assertTrue(form.loading); assertFalse(form.saveEnabled); assertFalse(form.startEnabled)
            gate.complete(gaitReference()); retry.join()
            assertTrue(form.saveEnabled); assertTrue(form.startEnabled); assertTrue(form.comparisonEnabled)
        } finally { form.dispose() }
    }

    @Test fun failedOrCancelledReplacementRetainsExactBaselineThenExplicitRetrySavesPreview() = runTest {
        val old = gaitReference(); val preview = gaitReference("2026-10-06T13:00:00Z")
        var savedBaseline = old; var fail = true; var saves = 0
        val sent = mutableListOf<Map<String, Any?>>()
        val connection = WearableController(this, {}, { null }, { sent.add(it); json(gaitAnalytics()) }, {}, { 0 })
        val form = GaitSessionState(connection, { savedBaseline }, { saves++; if (fail) error("save failed"); savedBaseline = it; it })
        try {
            form.load(); connection.connect(); connection.acceptEvent(json(gaitSample())); select(form); form.configure(); form.distance = "12"
            emit(connection, "reference_ready", preview)
            assertEquals(0, saves); assertEquals(old, savedBaseline)
            form.savePreview(); assertEquals(old, savedBaseline); assertEquals(old, form.baseline); assertTrue(form.saveEnabled)
            assertTrue(form.error!!.contains("previous baseline is retained"))
            form.start(false); assertEquals(old.toJson(), (sent.last()["config"] as Map<*, *>)["reference"])
            emit(connection, "interrupted", summary = GaitSummary(gaitMetrics(), "insufficient_data", emptyList(), true))
            assertEquals(old, savedBaseline); assertFalse(form.saveEnabled)
            emit(connection, "reference_ready", preview); fail = false; form.savePreview()
            assertEquals(preview, savedBaseline); assertEquals(preview, form.baseline); assertFalse(form.saveEnabled)
            assertEquals(preview, form.analytics?.referencePreview)
        } finally { form.dispose() }
    }

    @Test fun pendingStartStopAndSaveExcludeDuplicatesAndLockEdits() = runTest {
        var response = CompletableDeferred<String>(); val sent = mutableListOf<String>()
        val saving = CompletableDeferred<GaitReference>(); var saves = 0
        val connection = WearableController(this, {}, { null }, { sent.add(it["action"] as String); response.await() }, {}, { 0 })
        val form = GaitSessionState(connection, { null }, { saves++; saving.await() })
        try {
            form.load(); connection.connect(); connection.acceptEvent(json(gaitSample())); select(form)
            response.complete(json(gaitAnalytics())); form.configure(); form.distance = "12"
            response = CompletableDeferred(); val start = launch { form.start(true) }; runCurrent()
            assertFalse(form.startEnabled); assertFalse(form.editable); form.start(true); assertEquals(2, sent.size)
            response.complete(json(gaitAnalytics("recording"))); start.join(); assertTrue(form.walking)
            response = CompletableDeferred(); val stop = launch { form.stop() }; runCurrent(); form.stop(); assertEquals(3, sent.size)
            assertEquals("gait_reference_finish", sent.last())
            val preview = gaitReference(); response.complete(json(gaitAnalytics("reference_ready", preview))); stop.join()
            val save = launch { form.savePreview() }; runCurrent(); form.savePreview()
            assertEquals(1, saves); assertFalse(form.editable); assertFalse(form.startEnabled)
            saving.complete(preview); save.join(); assertFalse(form.saveEnabled)
            response = CompletableDeferred(); emit(connection, "active"); val comparisonStop = launch { form.stop() }; runCurrent()
            assertEquals("gait_session_end", sent.last()); response.complete(json(gaitAnalytics("ended"))); comparisonStop.join()
        } finally { form.dispose() }
    }

    @Test fun rapidLossEditCancelAndDisposalInvalidateDelayedConfigureAcknowledgement() = runTest {
        for (initial in listOf("setup", "interrupted")) {
            for (loss in listOf("connection", "interrupted", "channels", "axis", "ranges", "mounting", "mapping", "dispose")) {
                val gate = CompletableDeferred<String>()
                val connection = WearableController(this, {}, { null }, { gate.await() }, {}, { 0 })
                val form = GaitSessionState(connection, { null }, { it })
                try {
                    connection.connect(); connection.acceptEvent(json(gaitSample(initial))); select(form)
                    val request = launch { form.configure() }; runCurrent()
                    when (loss) {
                        "connection" -> connection.acceptEvent("""{"type":"status","status":"reconnecting"}""")
                        "interrupted" -> { if (initial == "interrupted") emit(connection, "setup"); emit(connection, "interrupted") }
                        "channels" -> connection.acceptEvent(json(gaitSample(time = 2) + mapOf("fsr_left" to null)))
                        "axis" -> form.chooseAxis(true, 0)
                        "ranges" -> form.confirmRanges(false)
                        "mounting" -> form.confirmMounting(false)
                        "mapping" -> form.confirmMapping(false)
                        else -> form.dispose()
                    }
                    connection.acceptEvent(json(gaitSample(time = 3)))
                    gate.complete(json(gaitAnalytics())); request.join(); assertFalse("Stale ack from $initial after $loss", form.configured)
                    val replacement = GaitSessionState(connection, { null }, { it }); assertFalse(replacement.configured); replacement.dispose()
                } finally { form.dispose() }
            }
        }
    }

    @Test fun failedConfigureOrProcessorReasonRemainsUnconfirmedAndRetryWorks() = runTest {
        var failure = "command"
        val connection = WearableController(this, {}, { null }, {
            if (failure == "command") error("Retry setup")
            json(gaitAnalytics(reason = if (failure == "reason") "Check labels" else null))
        }, {}, { 0 })
        val form = GaitSessionState(connection, { null }, { it })
        try {
            connection.connect(); connection.acceptEvent(json(gaitSample())); select(form); form.configure(); assertFalse(form.configured)
            failure = "reason"; form.configure(); assertFalse(form.configured)
            failure = ""; form.configure(); assertTrue(form.configured)
        } finally { form.dispose() }
    }

    @Test fun summaryLabelsNullsAndDistanceAveragesStayDistinctFromLiveReadings() {
        assertEquals("Within reference", gaitComparisonText("within_reference"))
        assertEquals("Outside reference", gaitComparisonText("outside_reference"))
        assertTrue(gaitComparisonText("insufficient_data").startsWith("Insufficient data"))
        assertEquals("Reference walk captured; no comparison made.", gaitComparisonText(null))
        assertEquals("Cadence (steps/min) differs by 25.0%.", gaitDeviationText(GaitDeviation("cadence_spm", 25.0)))
        assertEquals("—", gaitMetricValue("right_forefoot_loaded_s", null, false))
        assertEquals("12", gaitMetricValue("right_steps", 12, false))
        assertEquals("12.25", gaitMetricValue("distance_m", 12.25, false))
        for (key in listOf("speed_mps", "average_step_length_m", "average_stride_length_m")) {
            assertEquals("After Stop", gaitMetricValue(key, 1.5, true)); assertEquals("1.50", gaitMetricValue(key, 1.5, false))
        }
        val summary = GaitSummary(gaitMetrics(), "insufficient_data", emptyList(), true)
        val late = RehabAnalytics(RehabState.setup, null, 0.0, gait = GaitAnalytics("active", metrics = gaitMetrics(), summary = summary))
        for (status in listOf(WearableStatus.live, WearableStatus.reconnecting, WearableStatus.disconnected)) {
            val display = gaitPanelAnalytics(WearableState(status = status, analytics = late))!!
            assertEquals("interrupted", display.state); assertNull(display.metrics.values["cadence_spm"]); assertEquals(summary, display.summary)
        }
    }

    @Test fun disconnectFreezesSummaryAndOnlySuccessfulManualStartClearsIt() = runTest {
        for (active in listOf(true, false)) {
            val summary = GaitSummary(gaitMetrics(), "insufficient_data", emptyList(), active)
            var starts = false
            val connection = WearableController(this, {}, { json(gaitAnalytics("interrupted", summary = if (active) summary else null)) }, {
                if (it["action"] == "gait_reference_begin") {
                    if (!starts) error("Cannot start")
                    json(gaitAnalytics("recording"))
                } else json(gaitAnalytics())
            }, {}, { 0 })
            val old = gaitReference(); val form = GaitSessionState(connection, { old }, { it })
            try {
                form.load(); connection.connect()
                connection.acceptEvent(json(gaitSample(if (active) "active" else "ended") +
                    ("analytics" to gaitAnalytics(if (active) "active" else "ended", summary = if (active) null else summary))))
                connection.disconnect()
                assertEquals(summary, form.analytics?.summary); assertFalse(form.walking); assertFalse(form.configured)
                assertEquals(old, form.baseline); assertNull(connection.state.value.latest)
                connection.connect(); connection.acceptEvent(json(gaitSample())); select(form); form.configure(); form.distance = "12"
                assertEquals(summary, form.analytics?.summary)
                form.start(true); assertEquals(summary, form.analytics?.summary)
                starts = true; form.start(true); assertNull(form.analytics?.summary); assertTrue(form.walking)
            } finally { form.dispose() }
        }
    }

    @Test fun forefootReferencesRequireUTCExactlyFivePositiveTimingsAndTenStridesPerFoot() {
        val reference = gaitReference(); assertEquals(reference, GaitReference.fromJson(reference.toJson()))
        for (bad in listOf(reference.copy(rightStrides = 9), reference.copy(leftStrides = 9),
            reference.copy(recordedAt = "2026-10-06"), reference.copy(recordedAt = "2026-10-06T12:00:00+00:00"),
            reference.copy(recordedAt = "2026-02-30T12:00:00Z"), reference.copy(metrics = reference.metrics + ("other" to 1.0)))) {
            assertThrows(IllegalArgumentException::class.java) { GaitReference.fromJson(bad.toJson()) }
        }
        for (value in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) { GaitReference.fromJson(reference.copy(metrics = reference.metrics + ("cadence_spm" to value)).toJson()) }
        }
        assertThrows(IllegalArgumentException::class.java) { GaitReference.fromJson(reference.toJson() + ("measurement_version" to "gait_heel_timing_v1")) }
        assertThrows(IllegalArgumentException::class.java) { GaitReference.fromJson(reference.toJson() + ("left_strides" to 10.0)) }
        val short = gaitMetrics().copy(values = gaitMetrics().values + ("right_strides" to 9))
        assertEquals("insufficient_data", GaitSummary.fromJson(GaitSummary(short, "insufficient_data", emptyList(), false).toJson()).comparison)
        assertThrows(IllegalArgumentException::class.java) { GaitSummary.fromJson(GaitSummary(short, "within_reference", emptyList(), false).toJson()) }
        assertThrows(IllegalArgumentException::class.java) { GaitSummary.fromJson(GaitSummary(gaitMetrics(), "within_reference", emptyList(), true).toJson()) }
    }
}
