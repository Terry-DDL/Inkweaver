package dev.inkweaver.app.debug

import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity

/**
 * Debug-only launch activity (exists ONLY in `src/debug/`, never shipped in release builds).
 *
 * Extras:
 * - `--es design beast|bird|fish|land` — loads bundled `assets/form/design-*.json` via `FormEngine.build`.
 * - `--es drawing animal|fish|house|flower|scribble` — inflates test strokes via `StrokeToFormAdapter` + `FormEngine.inflate`.
 * - `--es orbit_deg <float>` — orbits world around sculpture for side/back stills.
 * - `--es stress_cycles <int>` — runs repeated Enter/Return cycles and logs heap memory + timings.
 */
class DebugWorldActivity : SpatialLaunchActivity() {
    companion object {
        private const val TAG = "InkweaverDebugWorld"
        @Volatile var designName: String? = null
        @Volatile var drawingName: String? = null
        @Volatile var orbitDeg: Float = 0f
        @Volatile var stressCycles: Int = 0
        @Volatile var launchRevision: Int = 0
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applyIntent(intent)
        super.onCreate(savedInstanceState)
    }

    override fun onNewIntent(intent: Intent) {
        applyIntent(intent)
        super.onNewIntent(intent)
    }

    private fun applyIntent(intent: Intent?) {
        designName = intent?.getStringExtra("design")?.lowercase()
        drawingName = intent?.getStringExtra("drawing")?.lowercase()
        orbitDeg = intent?.getStringExtra("orbit_deg")?.toFloatOrNull() ?: 0f
        stressCycles = intent?.getStringExtra("stress_cycles")?.toIntOrNull() ?: 0
        launchRevision++
        Log.i(TAG, "launch design=$designName drawing=$drawingName orbit_deg=$orbitDeg stress=$stressCycles rev=$launchRevision")
    }
}
