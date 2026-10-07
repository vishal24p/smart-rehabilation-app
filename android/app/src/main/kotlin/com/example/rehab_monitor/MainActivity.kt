package com.example.rehab_monitor

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.rehab_monitor.ui.RehabApp
import com.example.rehab_monitor.ui.RehabTheme
import kotlinx.coroutines.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class MainActivity : ComponentActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var wearable: WearableConnection
    private lateinit var connection: WearableController
    private lateinit var store: RehabStore
    private var stopOrigin = "manual"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        store = RehabStore(ExerciseReferenceStore(applicationContext))
        wearable = WearableConnection(this) { connection.acceptEvent(it) }
        connection = WearableController(scope, wearable::connect,
            disconnectNative = {
                suspendCancellableCoroutine { continuation ->
                    val origin = stopOrigin
                    stopOrigin = "manual"
                    wearable.disconnect(origin) { snapshot -> if (continuation.isActive) continuation.resume(snapshot) }
                }
            },
            commandNative = { arguments ->
                suspendCancellableCoroutine { continuation ->
                    wearable.sessionCommand(arguments) { result ->
                        if (continuation.isActive) result.fold(
                            onSuccess = { continuation.resume(it) }, onFailure = { continuation.resumeWithException(it) },
                        )
                    }
                }
            },
            openWifiSettingsNative = { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) },
            nowMillis = SystemClock::elapsedRealtime,
        )
        setContent { RehabTheme { RehabApp(connection, store) } }
    }
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == WearableConnection.PERMISSION_REQUEST && ::wearable.isInitialized) wearable.permissionResult()
    }
    override fun onStop() {
        if (::connection.isInitialized) {
            stopOrigin = "onStop"
            scope.launch(start = CoroutineStart.UNDISPATCHED) { connection.disconnect() }
        }
        super.onStop()
    }
    override fun onDestroy() {
        if (::connection.isInitialized) {
            stopOrigin = "onDestroy"
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try { connection.disconnect() }
                finally { store.close(); scope.cancel() }
            }
        } else scope.cancel()
        super.onDestroy()
    }
}
