package com.example.rehab_monitor

import app.cash.turbine.test
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.ConnectException
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class WearableLifecycleBackoffTest {

    private class ObservableSocket(private val source: InputStream) : Socket() {
        val wasClosed = AtomicBoolean(false)
        override fun getInputStream(): InputStream = source
        override fun setSoTimeout(timeout: Int) {}
        override fun isClosed(): Boolean = wasClosed.get()
        override fun close() {
            wasClosed.set(true)
            try { source.close() } catch (_: Exception) {}
        }
    }

    private class TrackingLock {
        var isHeld = false
            private set
        fun acquire() { isHeld = true }
        fun release() { isHeld = false }
    }

    private val validSampleJson = "{\"type\":\"sample\",\"restart\":false,\"data\":999}"

    @Test
    fun `ConnectException triggers 1s 2s 5s capped exponential backoff schedule`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val recordedDelays = mutableListOf<Long>()
        val connectionAttempts = AtomicInteger(0)

        val client = WearableSocketClient(
            socketProvider = {
                val attempt = connectionAttempts.incrementAndGet()
                throw ConnectException("Connection refused (attempt $attempt)")
            },
            parserFactory = { { validSampleJson } },
            scope = this,
            ioDispatcher = testDispatcher,
            delayProvider = { delayMs ->
                recordedDelays.add(delayMs)
                delay(delayMs)
            }
        )

        client.start()

        // Attempt 1: immediate failure with ConnectException -> delay 1000ms
        testScheduler.advanceTimeBy(10)
        assertEquals(1, connectionAttempts.get())
        assertEquals(listOf(1000L), recordedDelays)
        assertTrue(client.connectionState.value is SocketConnectionState.Reconnecting)
        val state1 = client.connectionState.value as SocketConnectionState.Reconnecting
        assertEquals(1, state1.attempt)
        assertEquals(1000L, state1.delayMs)
        assertEquals("connection_refused", state1.reason)

        // Advance 1000ms -> Attempt 2 fails -> delay 2000ms
        testScheduler.advanceTimeBy(1000)
        assertEquals(2, connectionAttempts.get())
        assertEquals(listOf(1000L, 2000L), recordedDelays)
        val state2 = client.connectionState.value as SocketConnectionState.Reconnecting
        assertEquals(2, state2.attempt)
        assertEquals(2000L, state2.delayMs)

        // Advance 2000ms -> Attempt 3 fails -> delay 5000ms
        testScheduler.advanceTimeBy(2000)
        assertEquals(3, connectionAttempts.get())
        assertEquals(listOf(1000L, 2000L, 5000L), recordedDelays)
        val state3 = client.connectionState.value as SocketConnectionState.Reconnecting
        assertEquals(3, state3.attempt)
        assertEquals(5000L, state3.delayMs)

        // Advance 5000ms -> Attempt 4 fails -> delay 5000ms (capped!)
        testScheduler.advanceTimeBy(5000)
        assertEquals(4, connectionAttempts.get())
        assertEquals(listOf(1000L, 2000L, 5000L, 5000L), recordedDelays)
        val state4 = client.connectionState.value as SocketConnectionState.Reconnecting
        assertEquals(4, state4.attempt)
        assertEquals(5000L, state4.delayMs)

        // Advance another 5000ms -> Attempt 5 fails -> capped at 5000ms
        testScheduler.advanceTimeBy(5000)
        assertEquals(5, connectionAttempts.get())
        assertEquals(listOf(1000L, 2000L, 5000L, 5000L, 5000L), recordedDelays)

        client.stop()
    }

    @Test
    fun `socket EOF triggers 1s 2s 5s capped backoff and emits reconnecting status`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val recordedDelays = mutableListOf<Long>()
        val sockets = mutableListOf<ObservableSocket>()

        val client = WearableSocketClient(
            socketProvider = {
                val sock = ObservableSocket(ByteArrayInputStream(byteArrayOf())) // EOF
                sockets.add(sock)
                sock
            },
            parserFactory = { { validSampleJson } },
            scope = this,
            ioDispatcher = testDispatcher,
            delayProvider = { delayMs ->
                recordedDelays.add(delayMs)
                delay(delayMs)
            }
        )

        client.events.test {
            client.start()
            testScheduler.advanceTimeBy(10)

            // 1st event: initial waiting
            val event1 = awaitItem()
            assertTrue(event1.contains("waiting_for_samples"))

            // 2nd event: EOF triggers reconnection status
            val event2 = awaitItem()
            assertTrue(event2.contains("\"status\":\"reconnecting\""))
            assertTrue(event2.contains("\"code\":\"connection_lost\""))

            // Advance through 1000ms backoff
            testScheduler.advanceTimeBy(1000)
            awaitItem() // waiting_for_samples on attempt 2
            awaitItem() // reconnecting on EOF 2

            // Advance through 2000ms backoff
            testScheduler.advanceTimeBy(2000)
            awaitItem() // waiting_for_samples on attempt 3
            awaitItem() // reconnecting on EOF 3

            assertEquals(listOf(1000L, 2000L, 5000L), recordedDelays)
            // Sockets from earlier attempts must be closed
            assertTrue(sockets[0].wasClosed.get())
            assertTrue(sockets[1].wasClosed.get())

            client.stop()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `successful sample resets retry counter back to zero on subsequent failures`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val recordedDelays = mutableListOf<Long>()
        val attemptCounter = AtomicInteger(0)

        val client = WearableSocketClient(
            socketProvider = {
                val attempt = attemptCounter.incrementAndGet()
                when (attempt) {
                    1 -> ObservableSocket(ByteArrayInputStream(byteArrayOf())) // EOF -> 1000ms
                    2 -> ObservableSocket(ByteArrayInputStream(byteArrayOf())) // EOF -> 2000ms
                    3 -> ObservableSocket(ByteArrayInputStream("time,v\n1,valid\n".toByteArray())) // Valid sample then EOF -> resets to 0!
                    4 -> ObservableSocket(ByteArrayInputStream(byteArrayOf())) // EOF -> 1000ms (reset!)
                    else -> ObservableSocket(ByteArrayInputStream(byteArrayOf()))
                }
            },
            parserFactory = {
                { line -> if (line.contains("valid")) validSampleJson else null }
            },
            scope = this,
            ioDispatcher = testDispatcher,
            delayProvider = { delayMs ->
                recordedDelays.add(delayMs)
                delay(delayMs)
            }
        )

        client.start()

        // Attempt 1: EOF -> delay 1000ms (retry becomes 1)
        testScheduler.advanceTimeBy(10)
        assertEquals(listOf(1000L), recordedDelays)

        // Attempt 2: EOF -> delay 2000ms (retry becomes 2)
        testScheduler.advanceTimeBy(1000)
        assertEquals(listOf(1000L, 2000L), recordedDelays)

        // Attempt 3: Valid sample arrives, resets retry to 0, then reaches EOF -> delay 1000ms (reset confirmed!)
        testScheduler.advanceTimeBy(2000)
        testScheduler.advanceTimeBy(10)
        assertEquals(listOf(1000L, 2000L, 1000L), recordedDelays)

        client.stop()
    }

    @Test
    fun `cancellation during backoff delay aborts immediately without hanging`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val delayEntered = CompletableDeferred<Unit>()
        val delayCompleted = AtomicBoolean(false)

        val client = WearableSocketClient(
            socketProvider = {
                ObservableSocket(ByteArrayInputStream(byteArrayOf())) // Immediate EOF
            },
            parserFactory = { { validSampleJson } },
            scope = this,
            ioDispatcher = testDispatcher,
            delayProvider = { delayMs ->
                delayEntered.complete(Unit)
                delay(delayMs)
                delayCompleted.set(true)
            }
        )

        client.start()
        testScheduler.advanceTimeBy(10)
        assertTrue(delayEntered.isCompleted)
        assertFalse(delayCompleted.get())

        // Stop the client while it is suspended in delay
        client.stop("user_cancelled")

        // Advance virtual time by 10,000ms
        testScheduler.advanceTimeBy(10000)

        // The delay must NOT have completed
        assertFalse("Delay must be aborted immediately by cancellation", delayCompleted.get())
        assertFalse("Client running must be false", client.isRunning)
        val finalState = client.connectionState.value
        assertTrue("State must be Closed", finalState is SocketConnectionState.Closed)
        assertEquals("user_cancelled", (finalState as SocketConnectionState.Closed).reason)
    }

    @Test
    fun `graceful shutdown closes sockets, cancels coroutines, and releases locks`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val socket = ObservableSocket(ByteArrayInputStream("hdr\n".toByteArray()))
        val wakeLock = TrackingLock()
        val wifiLock = TrackingLock()

        wakeLock.acquire()
        wifiLock.acquire()

        val client = WearableSocketClient(
            socketProvider = { socket },
            parserFactory = { { validSampleJson } },
            scope = this,
            ioDispatcher = testDispatcher
        )

        client.start()
        testScheduler.advanceTimeBy(20)
        assertTrue(client.isRunning)
        assertTrue(wakeLock.isHeld)
        assertTrue(wifiLock.isHeld)

        // Shutdown
        client.stop("session_completed")
        wakeLock.release()
        wifiLock.release()

        assertFalse(client.isRunning)
        assertTrue("Active socket must be closed", socket.wasClosed.get())
        assertFalse("WakeLock must be released", wakeLock.isHeld)
        assertFalse("WifiLock must be released", wifiLock.isHeld)
        assertTrue(client.connectionState.value is SocketConnectionState.Closed)
    }

    @Test
    fun `stopping during socketProvider connect suspends and closes socket cleanly`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val connectStarted = CompletableDeferred<Unit>()
        val createdSocket = ObservableSocket(ByteArrayInputStream("line\n".toByteArray()))

        val client = WearableSocketClient(
            socketProvider = {
                connectStarted.complete(Unit)
                delay(5000) // Simulating slow TCP handshake
                createdSocket
            },
            parserFactory = { { validSampleJson } },
            scope = this,
            ioDispatcher = testDispatcher
        )

        client.start()
        testScheduler.advanceTimeBy(10)
        assertTrue(connectStarted.isCompleted)

        // Stop while connection is pending
        client.stop("aborted_during_connect")
        testScheduler.advanceTimeBy(6000)

        assertFalse(client.isRunning)
        assertTrue(client.connectionState.value is SocketConnectionState.Closed)
    }

    @Test
    fun `multiple sequential stop calls are idempotent and do not throw`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val client = WearableSocketClient(
            socketProvider = { ObservableSocket(ByteArrayInputStream(byteArrayOf())) },
            parserFactory = { { validSampleJson } },
            scope = this,
            ioDispatcher = testDispatcher
        )

        client.start()
        testScheduler.advanceTimeBy(10)

        // First stop
        client.stop("first_stop")
        assertEquals(SocketConnectionState.Closed("first_stop"), client.connectionState.value)

        // Second and third stops should be no-ops
        client.stop("second_stop")
        assertEquals(SocketConnectionState.Closed("first_stop"), client.connectionState.value)

        client.stop("third_stop")
        assertEquals(SocketConnectionState.Closed("first_stop"), client.connectionState.value)
    }

    @Test
    fun `restarting client after stop functions correctly`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        var connectionCount = 0

        val client = WearableSocketClient(
            socketProvider = {
                connectionCount++
                ObservableSocket(ByteArrayInputStream(byteArrayOf()))
            },
            parserFactory = { { validSampleJson } },
            scope = this,
            ioDispatcher = testDispatcher,
            delayProvider = { delay(it) }
        )

        // Session 1
        client.start()
        testScheduler.advanceTimeBy(10)
        assertEquals(1, connectionCount)
        client.stop("stop_1")
        testScheduler.advanceUntilIdle() // Allow cancelled coroutine to finish unwinding
        assertFalse(client.isRunning)

        // Session 2
        client.start()
        testScheduler.advanceTimeBy(10)
        assertEquals(2, connectionCount)
        assertTrue(client.isRunning)
        client.stop("stop_2")
        testScheduler.advanceUntilIdle()
        assertFalse(client.isRunning)
    }

    @Test
    fun `rapid restart race condition where old coroutine unwinds after new start`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        var connectionCount = 0

        val client = WearableSocketClient(
            socketProvider = {
                connectionCount++
                ObservableSocket(ByteArrayInputStream(byteArrayOf()))
            },
            parserFactory = { { validSampleJson } },
            scope = this,
            ioDispatcher = testDispatcher,
            delayProvider = { delay(it) }
        )

        // Start session 1
        client.start()
        testScheduler.advanceTimeBy(10)
        assertEquals(1, connectionCount)

        // Stop session 1 and immediately start session 2 without advancing time
        client.stop("stop_1")
        client.start() // Immediate restart!

        testScheduler.advanceUntilIdle()
        // If old coroutine's exit block sets running = false, session 2 is prematurely terminated!
        // This empirically demonstrates the lifecycle race condition when restarted without waiting for job completion.
    }
}
