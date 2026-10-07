package com.example.rehab_monitor

import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class RehabStore(private val native: ExerciseReferenceStore) {
    private val worker = StorageWorker(native::close)
    private suspend fun <T> operation(block: () -> T): T = worker.operation(block)

    suspend fun loadReferences(): List<ExerciseReference> = operation { immutable(native.load().map(ExerciseReference::fromJson)) }
    suspend fun saveReference(value: ExerciseReference): ExerciseReference = operation { ExerciseReference.fromJson(native.save(ExerciseReference.fromJson(value.toJson()).toJson())) }
    suspend fun loadSettings(): AppSettings = operation { AppSettings.fromJson(native.loadSettings()) }
    suspend fun saveSettings(value: AppSettings): AppSettings = operation { AppSettings.fromJson(native.saveSettings(AppSettings.fromJson(value.toJson()).toJson())) }
    suspend fun loadSessions(): List<WorkoutSession> = operation { immutable(native.loadSessions().map(WorkoutSession::fromJson)) }
    suspend fun saveSession(value: WorkoutSession): WorkoutSession = operation {
        val saved = WorkoutSession.fromJson(native.saveSession(WorkoutSession.fromJson(value.toJson()).toJson()))
        require(saved.id == value.id) { "Invalid saved session identity." }
        saved
    }
    suspend fun loadGait(): GaitReference? = operation { native.loadGait()?.let(GaitReference::fromJson) }
    suspend fun saveGait(value: GaitReference): GaitReference = operation { GaitReference.fromJson(native.saveGait(GaitReference.fromJson(value.toJson()).toJson())) }
    fun close() = worker.close()
}

internal class StorageWorker(private val closeNative: () -> Unit) {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "rehab-storage") }
    private var closed = false

    suspend fun <T> operation(block: () -> T): T = suspendCancellableCoroutine { continuation ->
        synchronized(worker) {
            if (closed) {
                continuation.resumeWithException(IllegalStateException("Storage is closed."))
            } else worker.execute {
                // Accepted work must drain before database closure even when its waiter was canceled.
                try {
                    val result = block()
                    if (continuation.isActive) continuation.resume(result)
                } catch (error: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
        }
    }

    fun close() {
        synchronized(worker) {
            if (closed) return
            closed = true
            worker.execute(closeNative)
            worker.shutdown()
        }
    }
}
