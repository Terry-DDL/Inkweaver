package dev.inkweaver.app.platform

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import com.pico.spatial.ui.platform.stub.SpatialStubActivity

/**
 * Process-local launch configuration for the IW-10A debug look-gate entry point.
 * Kept separate from the normal Inkweaver [LaunchActivity] / [dev.inkweaver.app.content.HomeStage].
 */
object BlueGreenLookLaunchConfig {
    private const val TAG = "BlueGreenLookGate"

    @Volatile
    var mode: String = "full"

    @Volatile
    var orbitDeg: Float = 0f

    @Volatile
    var closeUp: Boolean = false

    @Volatile
    var launchRequestedUptimeMs: Long = 0L

    @Volatile
    var launchRevision: Int = 0

    fun applyIntent(intent: Intent?) {
        val requested = intent?.getStringExtra("mode")?.trim()?.lowercase().orEmpty()
        mode = when (requested) {
            "probe", "full", "bloom", "ink" -> requested
            else -> "full"
        }
        orbitDeg = intent?.getStringExtra("orbit_deg")?.toFloatOrNull() ?: 0f
        closeUp = intent?.getStringExtra("close_up")?.trim()?.lowercase() == "true"
        launchRequestedUptimeMs = SystemClock.elapsedRealtime()
        launchRevision += 1
        Log.i(TAG, "launch_intent mode=$mode orbit_deg=$orbitDeg close_up=$closeUp rev=$launchRevision uptimeMs=$launchRequestedUptimeMs")
    }
}

/**
 * Debug-only full-immersion activity hosting the IW-10A blue-green landscape look gate.
 */
class BlueGreenLookActivity : SpatialStubActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        BlueGreenLookLaunchConfig.applyIntent(intent)
        super.onCreate(savedInstanceState)
    }

    override fun onNewIntent(intent: Intent) {
        BlueGreenLookLaunchConfig.applyIntent(intent)
        super.onNewIntent(intent)
        setIntent(intent)
    }
}
