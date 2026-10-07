package com.example.rehab_monitor

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class RehabStoreTest {
    @Test fun acceptedWriteDrainsBeforeCloseDespiteCancelledCaller() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val order = mutableListOf<String>()
        val worker = StorageWorker { order.add("close"); closed.countDown() }
        try {
            val first = async(start = CoroutineStart.UNDISPATCHED) {
                worker.operation { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val caller = async(start = CoroutineStart.UNDISPATCHED) { worker.operation { order.add("save") } }
            caller.cancel()
            worker.close()
            release.countDown()
            first.await()
            assertTrue(closed.await(5, TimeUnit.SECONDS))
            assertEquals(listOf("save", "close"), order)
            assertTrue(caller.isCancelled)
            try { caller.await(); fail("Cancelled waiter resumed") }
            catch (_: kotlinx.coroutines.CancellationException) { }
            try { worker.operation { order.add("late") }; fail("Closed worker accepted operation") }
            catch (_: IllegalStateException) { }
            assertEquals(listOf("save", "close"), order)
        } finally { release.countDown(); worker.close() }
    }

    @Test fun storageErrorsReachLiveCaller() = runBlocking {
        val worker = StorageWorker {}
        val failure = IllegalStateException("write failed")
        try {
            try { worker.operation<Unit> { throw failure }; fail("Storage failure swallowed") }
            catch (actual: IllegalStateException) { assertEquals("write failed", actual.message) }
        } finally { worker.close() }
    }
}
