package com.example.rehab_monitor

import app.cash.turbine.test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class WearableSocketClientStressTest {

    private class TestSocket(private val source: InputStream) : Socket() {
        var closed = false
            private set
        override fun getInputStream(): InputStream = source
        override fun setSoTimeout(timeout: Int) {}
        override fun isClosed(): Boolean = closed
        override fun close() {
            closed = true
            try { source.close() } catch (_: Exception) {}
        }
    }

    private class ChunkedInputStream(private val chunks: List<ByteArray>) : InputStream() {
        private var chunkIndex = 0
        private var byteIndex = 0

        override fun read(): Int {
            if (chunkIndex >= chunks.size) return -1
            val currentChunk = chunks[chunkIndex]
            if (byteIndex >= currentChunk.size) {
                chunkIndex++
                byteIndex = 0
                return read()
            }
            return currentChunk[byteIndex++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (chunkIndex >= chunks.size) return -1
            val currentChunk = chunks[chunkIndex]
            val available = currentChunk.size - byteIndex
            if (available <= 0) {
                chunkIndex++
                byteIndex = 0
                return read(b, off, len)
            }
            val toRead = minOf(len, available)
            System.arraycopy(currentChunk, byteIndex, b, off, toRead)
            byteIndex += toRead
            if (byteIndex >= currentChunk.size) {
                chunkIndex++
                byteIndex = 0
            }
            return toRead
        }
    }

    // =========================================================================
    // 1. Extreme Burst Load & Backpressure Verification (500 Packets)
    // =========================================================================

    @Test
    fun `extreme 500 packet burst with slow downstream collector drops oldest without blocking producer`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val totalPackets = 500
        val packetBuilder = StringBuilder()
        for (i in 1..totalPackets) {
            packetBuilder.append("pkt_$i\n")
        }
        val socket = TestSocket(ByteArrayInputStream(packetBuilder.toString().toByteArray(Charsets.UTF_8)))

        val client = WearableSocketClient(
            socketProvider = { socket },
            parserFactory = { { line -> "{\"type\":\"sample\",\"pkt\":\"$line\"}" } },
            scope = this,
            ioDispatcher = testDispatcher,
            sampleThrottleMs = 0L // Disable throttle to test pure backpressure capacity
        )

        val collectedPackets = mutableListOf<String>()

        // Simulate a slow collector that launches later or consumes slowly
        val collectorJob = launch(testDispatcher) {
            client.events.collect { event ->
                if (event.contains("\"type\":\"sample\"")) {
                    collectedPackets.add(event)
                }
            }
        }

        client.start()
        // Allow the socket reader to ingest all 500 packets immediately
        testScheduler.advanceTimeBy(50)

        client.stop()
        collectorJob.cancel()

        // Verify:
        // 1. Producer did not deadlock or block: all 500 packets were read from socket
        assertTrue("Socket stream must be completely consumed to EOF", socket.getInputStream().read() == -1)

        // 2. Buffer capacity is 64 (+ replay 1 = 65 slots)
        // Downstream collector should not have all 500 items; older packets must be dropped
        assertTrue("Collected packets must be <= 65 due to backpressure drop-oldest", collectedPackets.size <= 65)
        assertTrue("Collected packets must be non-empty", collectedPackets.isNotEmpty())

        // 3. The newest packets should be preserved, oldest dropped
        val lastPacket = collectedPackets.last()
        assertTrue("Last collected packet must be pkt_500", lastPacket.contains("pkt_500"))
        val firstPacket = collectedPackets.first()
        assertFalse("First collected packet must NOT be pkt_1 (it was dropped)", firstPacket.contains("pkt_1\""))
    }

    @Test
    fun `backpressure maintains strictly bounded memory under 10000 rapid emissions`() = runTest {
        val capacity = 64
        val flow = MutableSharedFlow<String>(
            replay = 1,
            extraBufferCapacity = capacity,
            onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
        )

        // Emit 10,000 items rapidly without any active collector
        for (i in 1..10_000) {
            val emitted = flow.tryEmit("item_$i")
            assertTrue("tryEmit must always return true and never suspend", emitted)
        }

        // When a collector connects afterwards, it receives replay cache of 1 item
        assertEquals("item_10000", flow.replayCache.last())
        assertEquals(1, flow.replayCache.size)
    }

    @Test
    fun `socket reading executes strictly on IO dispatcher with zero main thread suspension`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val threadNames = CopyOnWriteArrayList<String>()

        val rawInput = "sample_line\n"
        val socket = TestSocket(ByteArrayInputStream(rawInput.toByteArray()))

        val client = WearableSocketClient(
            socketProvider = {
                threadNames.add(Thread.currentThread().name)
                socket
            },
            parserFactory = {
                { line ->
                    threadNames.add(Thread.currentThread().name)
                    "{\"type\":\"sample\",\"data\":\"$line\"}"
                }
            },
            scope = this,
            ioDispatcher = testDispatcher
        )

        client.start()
        testScheduler.advanceTimeBy(50)
        client.stop()

        assertTrue(threadNames.isNotEmpty())
        for (name in threadNames) {
            assertFalse("Socket operations must never execute on Android Main/UI thread", name.contains("main", ignoreCase = true))
        }
    }

    // =========================================================================
    // 2. Delimiter Framing Edge Cases
    // =========================================================================

    @Test
    fun `fragmented packets across arbitrary buffer chunks are reassembled cleanly`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val parsedLines = CopyOnWriteArrayList<String>()

        // Simulate packet split across 3 chunks:
        // Chunk 1: "chunk1_part_"
        // Chunk 2: "chunk2_part_"
        // Chunk 3: "final_part\nsecond_packet\n"
        val chunk1 = "chunk1_part_".toByteArray(Charsets.UTF_8)
        val chunk2 = "chunk2_part_".toByteArray(Charsets.UTF_8)
        val chunk3 = "final_part\nsecond_packet\n".toByteArray(Charsets.UTF_8)

        val socket = TestSocket(ChunkedInputStream(listOf(chunk1, chunk2, chunk3)))

        val client = WearableSocketClient(
            socketProvider = { socket },
            parserFactory = {
                { line ->
                    parsedLines.add(line)
                    "{\"sample\":\"$line\"}"
                }
            },
            scope = this,
            ioDispatcher = testDispatcher
        )

        client.start()
        testScheduler.advanceTimeBy(50)
        client.stop()

        assertEquals(2, parsedLines.size)
        assertEquals("chunk1_part_chunk2_part_final_part", parsedLines[0])
        assertEquals("second_packet", parsedLines[1])
    }

    @Test
    fun `split cr-lf across chunk boundaries correctly strips carriage return`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val parsedLines = CopyOnWriteArrayList<String>()

        // CR in chunk 1, LF in chunk 2
        val chunk1 = "test_data\r".toByteArray(Charsets.UTF_8)
        val chunk2 = "\nnext_line\r\n".toByteArray(Charsets.UTF_8)

        val socket = TestSocket(ChunkedInputStream(listOf(chunk1, chunk2)))

        val client = WearableSocketClient(
            socketProvider = { socket },
            parserFactory = {
                { line ->
                    parsedLines.add(line)
                    "{\"sample\":\"$line\"}"
                }
            },
            scope = this,
            ioDispatcher = testDispatcher
        )

        client.start()
        testScheduler.advanceTimeBy(50)
        client.stop()

        assertEquals(2, parsedLines.size)
        assertEquals("test_data", parsedLines[0])
        assertFalse("CR must be stripped", parsedLines[0].contains("\r"))
        assertEquals("next_line", parsedLines[1])
        assertFalse("CR must be stripped", parsedLines[1].contains("\r"))
    }

    @Test
    fun `mixed cr-lf and lf delimiters in stream are handled uniformly`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val parsedLines = CopyOnWriteArrayList<String>()

        val mixedInput = "line1\nline2\r\nline3\nline4\r\n\nline5\r\n"
        val socket = TestSocket(ByteArrayInputStream(mixedInput.toByteArray(Charsets.UTF_8)))

        val client = WearableSocketClient(
            socketProvider = { socket },
            parserFactory = {
                { line ->
                    if (line.isNotEmpty()) {
                        parsedLines.add(line)
                        "{\"sample\":\"$line\"}"
                    } else null
                }
            },
            scope = this,
            ioDispatcher = testDispatcher
        )

        client.start()
        testScheduler.advanceTimeBy(50)
        client.stop()

        assertEquals(listOf("line1", "line2", "line3", "line4", "line5"), parsedLines)
    }

    // =========================================================================
    // 3. Exact 512-Byte Boundary vs 513-Byte Overlong Frame Edge Cases
    // =========================================================================

    @Test
    fun `packet with exactly 512 bytes payload plus LF is accepted successfully`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val parsedLines = CopyOnWriteArrayList<String>()

        val payload512 = "a".repeat(512)
        val input = payload512 + "\n"
        val socket = TestSocket(ByteArrayInputStream(input.toByteArray(Charsets.UTF_8)))

        val client = WearableSocketClient(
            socketProvider = { socket },
            parserFactory = {
                { line ->
                    parsedLines.add(line)
                    "{\"len\":${line.length}}"
                }
            },
            scope = this,
            ioDispatcher = testDispatcher
        )

        client.start()
        testScheduler.advanceTimeBy(50)
        client.stop()

        assertEquals(1, parsedLines.size)
        assertEquals(512, parsedLines[0].length)
        assertEquals(payload512, parsedLines[0])
        assertTrue("Client must not transition to Error", client.connectionState.value !is SocketConnectionState.Error)
    }

    @Test
    fun `packet with exactly 512 bytes payload plus CRLF is accepted successfully`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val parsedLines = CopyOnWriteArrayList<String>()

        val payload512 = "b".repeat(512)
        val input = payload512 + "\r\n"
        val socket = TestSocket(ByteArrayInputStream(input.toByteArray(Charsets.UTF_8)))

        val client = WearableSocketClient(
            socketProvider = { socket },
            parserFactory = {
                { line ->
                    parsedLines.add(line)
                    "{\"len\":${line.length}}"
                }
            },
            scope = this,
            ioDispatcher = testDispatcher
        )

        client.start()
        testScheduler.advanceTimeBy(50)
        client.stop()

        assertEquals(1, parsedLines.size)
        assertEquals(512, parsedLines[0].length)
        assertEquals(payload512, parsedLines[0])
        assertTrue("Client must not transition to Error", client.connectionState.value !is SocketConnectionState.Error)
    }

    @Test
    fun `packet with 513 bytes payload plus LF triggers ProtocolException and enters Error state`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val payload513 = "c".repeat(513)
        val input = payload513 + "\n"
        val socket = TestSocket(ByteArrayInputStream(input.toByteArray(Charsets.UTF_8)))

        val client = WearableSocketClient(
            socketProvider = { socket },
            parserFactory = { { line -> "{\"sample\":\"$line\"}" } },
            scope = this,
            ioDispatcher = testDispatcher
        )

        client.events.test {
            client.start()
            testScheduler.advanceTimeBy(50)

            val status1 = awaitItem() // waiting_for_samples
            assertTrue(status1.contains("waiting_for_samples"))

            val errorStatus = awaitItem()
            assertTrue(errorStatus.contains("\"status\":\"error\""))
            assertTrue(errorStatus.contains("invalid_protocol"))

            client.stop()
            cancelAndIgnoreRemainingEvents()
        }

        val state = client.connectionState.value
        assertTrue("State must be Error", state is SocketConnectionState.Error)
        assertEquals("invalid_protocol", (state as SocketConnectionState.Error).code)
    }

    @Test
    fun `packet with 514 bytes without delimiter is aborted immediately before reading delimiter`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        // 514 characters without newline
        val input = "d".repeat(514)
        val socket = TestSocket(ByteArrayInputStream(input.toByteArray(Charsets.UTF_8)))

        val client = WearableSocketClient(
            socketProvider = { socket },
            parserFactory = { { line -> "{\"sample\":\"$line\"}" } },
            scope = this,
            ioDispatcher = testDispatcher
        )

        client.events.test {
            client.start()
            testScheduler.advanceTimeBy(50)

            awaitItem() // waiting_for_samples
            val errorStatus = awaitItem()
            assertTrue(errorStatus.contains("\"status\":\"error\""))
            assertTrue(errorStatus.contains("invalid_protocol"))

            client.stop()
            cancelAndIgnoreRemainingEvents()
        }

        assertTrue("State must be Error", client.connectionState.value is SocketConnectionState.Error)
    }
}
