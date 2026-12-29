package com.example.rehab_monitor

import android.content.Context
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

class WearableConnectionManager private constructor(private val appContext: Context) {

    private val _eventFlow = MutableSharedFlow<String>(
        replay = 1,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val eventFlow: SharedFlow<String> = _eventFlow.asSharedFlow()

    @Volatile
    var activeConnection: WearableConnection? = null

    fun emitEvent(payload: String) {
        _eventFlow.tryEmit(payload)
    }

    fun disconnect(reason: String = "manual", completion: (String?) -> Unit = {}) {
        val conn = activeConnection
        if (conn != null) {
            conn.disconnect(reason, completion)
            activeConnection = null
        } else {
            completion(null)
        }
    }

    companion object {
        @Volatile
        private var instance: WearableConnectionManager? = null

        fun getInstance(context: Context): WearableConnectionManager =
            instance ?: synchronized(this) {
                instance ?: WearableConnectionManager(context.applicationContext).also { instance = it }
            }
    }
}
