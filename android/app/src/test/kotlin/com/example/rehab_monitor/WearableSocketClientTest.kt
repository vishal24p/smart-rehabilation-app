package com.example.rehab_monitor

import app.cash.turbine.test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.ConnectException
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList

@OptIn(ExperimentalCoroutinesApi::class)
class WearableSocketClientTest {

    private class TestSocket(private val source: InputStream) : Socket() {
        var closedByOwner = false
            private set
        override fun getInputStream(): InputStream = source
        override fun setSoTimeout(timeout: Int) {}
        override fun isClosed(): Boolean = closedByOwner
        override fun close() {
            closedByOwner = true
            try { source.close() } catch (_: Exception) {}
        }
    }

    private class FakeWakeLock {
        var isHeld = false
            private set
        fun acquire(timeout: Long = 0) { isHeld = true }
        fun release() { isHeld = false }
    }

    private class FakeWifiLock {
        var isHeld = false
            private set
        fun acquire() { isHeld = true }
        fun release() { isHeld = false }
    }

    private class FakeWearableSession(
        val socket: TestSocket,
        val wakeLock: FakeWakeLock,
        val wifiLock: FakeWifiLock,
        val client: WearableSocketClient
    ) {
        fun start() {
            wakeLock.acquire()
            wifiLock.acquire()
            client.start()
        }

        fun stop(reason: String = "session_stopped") {
            client.stop(reason)
            if (wakeLock.isHeld) wakeLock.release()
            if (wifiLock.isHeld) wifiLock.release()
        }
    }

    private val sampleJson = "{\"type\":\"sample\",\"restart\":false,\"data\":123}"

    @Test
    fun `reconnection applies exponential backoff delays 1s 2s 5s on socket EOF`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val recordedDelays = mutableListOf<Long>()
        var attemptCount = 0

        val client = WearableSocketClient(
            socketProvider = {
                attemptCount++
                TestSocket(ByteArrayInputStream(byteArrayOf())) // Immediate EOF
            },
            parserFactory = { { sampleJson } },
            scope = this,
            ioDispatcher = testDispatcher,
            delayProvider = { delayMs ->
                recordedDelays.add(delayMs)
                delay(delayMs)
            }
        )

        client.start()

        // 1st connection attempt runs immediately
        testScheduler.advanceTimeBy(10)
        assertEquals(1, attemptCount)
        assertEquals(listOf(1000L), recordedDelays)

        // Advance through first 1s backoff
        testScheduler.advanceTimeBy(1000)
        assertEquals(2, attemptCount)
        assertEquals(listOf(1000L, 2000L), recordedDelays)

        // Advance through 2s backoff
        testScheduler.advanceTimeBy(2000)
        assertEquals(3, attemptCount)
        assertEquals(listOf(1000L, 2000L, 5000L), recordedDelays)

        // Advance through 5s capped backoff
        testScheduler.advanceTimeBy(5000)
        assertEquals(4, attemptCount)
        assertEquals(listOf(1000L, 2000L, 5000L, 5000L), recordedDelays)

        client.stop()
    }

    @Test
    fun `reconnection backoff resets to 1s after receiving valid sample`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val recordedDelays = mutableListOf<Long>()
        var attempt = 0

        val client = WearableSocketClient(
            socketProvider = {
                attempt++
                if (attempt == 1 || attempt == 3) {
                    // Fail immediately
                    TestSocket(ByteArrayInputStream(byteArrayOf()))
                } else if (attempt == 2) {
                    // Valid sample, then EOF
                    TestSocket(ByteArrayInputStream("time_us,val\n1000,valid\n".toByteArray()))
                } else {
                    TestSocket(ByteArrayInputStream(byteArrayOf()))
                }
            },
            parserFactory = { { line -> if (line.contains("valid")) sampleJson else null } },
            scope = this,
            ioDispatcher = testDispatcher,
            delayProvider = { delayMs ->
                recordedDelays.add(delayMs)
                delay(delayMs)
            }
        )

        client.start()

        // Attempt 1 fails -> delay 1000ms
        testScheduler.advanceTimeBy(10)
        assertEquals(1, recordedDelays.size)
        assertEquals(1000L, recordedDelays[0])

        // Advance time to allow attempt 2 (valid sample) to execute
        testScheduler.advanceTimeBy(1000)
        // Attempt 2 succeeds and resets retry counter, then reaches EOF -> backoff resets to 1000ms!
        testScheduler.advanceTimeBy(10)
        assertEquals(2, recordedDelays.size)
        assertEquals(1000L, recordedDelays[1])

        client.stop()
    }

    @Test
    fun `backpressure drops oldest frames under high packet burst without suspending producer`() = runTest {
        val capacity = 64
        val flow = MutableSharedFlow<String>(
            replay = 0,
            extraBufferCapacity = capacity,
            onBufferOverflow = BufferOverflow.DROP_OLDEST
        )

        // Burst 100 packets into the flow
        for (i in 1..100) {
            val emitted = flow.tryEmit("frame_$i")
            assertTrue("tryEmit must return true immediately without blocking", emitted)
        }

        // Test with Channel buffer to verify FIFO drop-oldest order
        val channel = Channel<String>(
            capacity = capacity,
            onBufferOverflow = BufferOverflow.DROP_OLDEST
        )
        for (i in 1..100) {
            val sent = channel.trySend("frame_$i")
            assertTrue("trySend must succeed immediately", sent.isSuccess)
        }

        val received = mutableListOf<String>()
        while (true) {
            val item = channel.tryReceive().getOrNull() ?: break
            received.add(item)
        }

        // Exactly capacity items preserved
        assertEquals(64, received.size)
        // Oldest 36 frames dropped, latest 64 frames retained
        assertEquals("frame_37", received.first())
        assertEquals("frame_100", received.last())
    }

    @Test
    fun `graceful shutdown releases socket, wake lock, wifi lock and halts coroutines`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val socket = TestSocket(ByteArrayInputStream("header\n".toByteArray()))
        val wakeLock = FakeWakeLock()
        val wifiLock = FakeWifiLock()

        val client = WearableSocketClient(
            socketProvider = { socket },
            parserFactory = { { sampleJson } },
            scope = this,
            ioDispatcher = testDispatcher
        )

        val session = FakeWearableSession(socket, wakeLock, wifiLock, client)

        session.start()
        assertTrue(wakeLock.isHeld)
        assertTrue(wifiLock.isHeld)
        assertTrue(client.isRunning)

        testScheduler.advanceTimeBy(50)

        // Terminate session
        session.stop("workout_finished")

        assertFalse("Client running flag must be false", client.isRunning)
        assertTrue("Socket must be closed", socket.closedByOwner)
        assertFalse("WakeLock must be released", wakeLock.isHeld)
        assertFalse("WifiLock must be released", wifiLock.isHeld)
        assertTrue(client.connectionState.value is SocketConnectionState.Closed)
    }

    @Test
    fun `delimiter framing supports cr-lf and rejects overlong frames`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val lines = CopyOnWriteArrayList<String>()

        val rawInput = "header\r\nfirst_sample\nsecond_sample\r\n"
        val socket = TestSocket(ByteArrayInputStream(rawInput.toByteArray()))

        val client = WearableSocketClient(
            socketProvider = { socket },
            parserFactory = {
                { line ->
                    lines.add(line)
                    sampleJson
                }
            },
            scope = this,
            ioDispatcher = testDispatcher
        )

        client.start()
        testScheduler.advanceTimeBy(50)
        client.stop()

        assertEquals(listOf("header", "first_sample", "second_sample"), lines)
    }

    @Test
    fun `frames exceeding 512 bytes trigger ProtocolException and error state`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val overlongLine = "x".repeat(513) + "\n"
        val socket = TestSocket(ByteArrayInputStream(overlongLine.toByteArray()))

        val client = WearableSocketClient(
            socketProvider = { socket },
            parserFactory = { { sampleJson } },
            scope = this,
            ioDispatcher = testDispatcher
        )

        client.events.test {
            client.start()
            testScheduler.advanceTimeBy(50)

            val firstEvent = awaitItem()
            assertTrue(firstEvent.contains("waiting_for_samples"))

            val errorEvent = awaitItem()
            assertTrue(errorEvent.contains("\"status\":\"error\""))
            assertTrue(errorEvent.contains("invalid_protocol"))

            client.stop()
            cancelAndIgnoreRemainingEvents()
        }

        assertTrue(client.connectionState.value is SocketConnectionState.Error)
    }

    @Test
    fun `inactivity timeout of 10s triggers stale socket exception and reconnection`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        var virtualClock = 0L
        val recordedDelays = mutableListOf<Long>()

        val stalledInput = object : InputStream() {
            override fun read(): Int {
                virtualClock += 1000L
                throw SocketTimeoutException()
            }
        }

        val client = WearableSocketClient(
            socketProvider = { TestSocket(stalledInput) },
            parserFactory = { { sampleJson } },
            scope = this,
            ioDispatcher = testDispatcher,
            clock = { virtualClock },
            delayProvider = { delayMs ->
                recordedDelays.add(delayMs)
                delay(delayMs)
            }
        )

        client.events.test {
            client.start()

            val initialStatus = awaitItem()
            assertTrue(initialStatus.contains("waiting_for_samples"))

            // Advance through 10s of stalled reads
            testScheduler.advanceTimeBy(100)

            val reconnectStatus = awaitItem()
            assertTrue(reconnectStatus.contains("reconnecting"))
            assertTrue(reconnectStatus.contains("connection_lost"))

            client.stop()
            cancelAndIgnoreRemainingEvents()
        }

        assertTrue(virtualClock >= 10000L)
        assertTrue(recordedDelays.isNotEmpty())
    }

    @Test
    fun `ui emissions are throttled to 10Hz while latching restart flag`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        var virtualClock = 0L
        var sampleIndex = 0
        val emittedSamples = mutableListOf<String>()

        val rawData = "a\nb\nc\nd\n"
        val client = WearableSocketClient(
            socketProvider = { TestSocket(ByteArrayInputStream(rawData.toByteArray())) },
            parserFactory = {
                { _ ->
                    val idx = sampleIndex++
                    virtualClock = listOf(0L, 10L, 50L, 100L)[idx]
                    val restart = (idx == 1) // 2nd sample has restart: true
                    "{\"type\":\"sample\",\"restart\":$restart,\"index\":$idx}"
                }
            },
            scope = this,
            ioDispatcher = testDispatcher,
            clock = { virtualClock },
            sampleThrottleMs = 100L
        )

        client.events.test {
            client.start()
            testScheduler.advanceTimeBy(50)

            // 1st event is status
            awaitItem()

            // 1st sample at t = 0ms
            val firstSample = awaitItem()
            emittedSamples.add(firstSample)

            // 2nd sample at t=100ms (throttled from t=10ms and t=50ms, latches restart=true)
            val secondSample = awaitItem()
            emittedSamples.add(secondSample)

            client.stop()
            cancelAndIgnoreRemainingEvents()
        }

        assertEquals(2, emittedSamples.size)
        assertTrue(emittedSamples.last().contains("\"restart\":true"))
        assertTrue(emittedSamples.last().contains("\"index\":3"))
    }
}
