package dev.inkweaver.app.debug

import dev.inkweaver.app.form.Composition
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity

/**
 * Debug-only launch activity (lives ONLY in `src/debug/`, never shipped in release builds).
 *
 * Extras:
 * - `--es design beast|bird|fish|land|carp|whale|wreck`
 * - `--es drawing animal|fish|house|flower|scribble`
 * - `--es mood dawn|noon|dusk|night|storm|snow`
 * - `--es ground water|grass|sand|snow|cloud`
 * - `--es light sun|moon|none`
 * - `--es setting water|land|air|underwater` for a drawing
 * - `--es pitch_deg <float>` looks up, only without an orbit
 * - `--es orbit_deg <float>`
 * - `--es look_away true`
 * - `--es stress_cycles <int>`
 * - `--es touch creature|subject|school|old_tree|guqin|seabed` fires one touch of that kind once the world stands (IW-16A)
 * - `--es life_fx coil|rear|flatten|spread|stretch|fly` with `--es life_fx_at <seconds>`: the subject takes that form (IW-50)
 * - `--es temper shy|friendly|calm` forces the living subject's temper, one switch per temper (IW-30)
 */
class DebugWorldActivity : SpatialLaunchActivity() {
    companion object {
        private const val TAG = "InkweaverDebugWorld"
        @Volatile var designName: String? = null
        @Volatile var designFile: String? = null
        @Volatile var drawingName: String? = null
        @Volatile var moodOverride: String? = null
        @Volatile var groundOverride: String? = null
        @Volatile var lightOverride: String? = null
        @Volatile var settingOverride: String? = null
        @Volatile var pitchDeg: Float = 0f
        @Volatile var orbitDeg: Float = 0f
        @Volatile var sideMetres: Float = 0f
        @Volatile var lookAway: Boolean = false
        @Volatile var inkOnly: Boolean = false
        @Volatile var stressCycles: Int = 0
        @Volatile var touchKind: String? = null
        @Volatile var touchPos: FloatArray? = null
        @Volatile var temperOverride: String? = null
        @Volatile var composeOverride: Composition? = null
        @Volatile var lifeFxName: String? = null
        var walkScript = false
        @Volatile var downDeg = 0f
        @Volatile var upMetres = 0f
        /** `walk_script=judge`: walks up, stands, walks round and leaves. */
        var judgeScript = false
        @Volatile var approachDist: Float = 0f
        @Volatile var lifeFxAt = 0.2f
        @Volatile var walkPhase: Float? = null
        @Volatile var enterBench: Boolean = false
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
        designFile = intent?.getStringExtra("design_file")
        drawingName = intent?.getStringExtra("drawing")?.lowercase()
        moodOverride = intent?.getStringExtra("mood")?.lowercase()
        groundOverride = intent?.getStringExtra("ground")?.lowercase()
        // IW-204: `down` looks down by so many degrees. IW-220: `up` stands so many metres higher, as on a rise.
        upMetres = intent?.getStringExtra("up")?.toFloatOrNull() ?: 0f
        downDeg = intent?.getStringExtra("down")?.toFloatOrNull() ?: 0f
        lightOverride = intent?.getStringExtra("light")?.lowercase()
        settingOverride = intent?.getStringExtra("setting")?.lowercase()
        pitchDeg = intent?.getStringExtra("pitch_deg")?.toFloatOrNull() ?: 0f
        orbitDeg = intent?.getStringExtra("orbit_deg")?.toFloatOrNull() ?: 0f
        // "side": metres the person stands to the right of the start, negative for the left (IW-53).
        sideMetres = intent?.getStringExtra("side")?.toFloatOrNull() ?: 0f
        lookAway = intent?.getStringExtra("look_away")?.toBooleanStrictOrNull() ?: false
        inkOnly = intent?.getStringExtra("ink")?.toBooleanStrictOrNull() ?: false
        stressCycles = intent?.getStringExtra("stress_cycles")?.toIntOrNull() ?: 0
        touchKind = intent?.getStringExtra("touch")?.uppercase()
        touchPos = intent?.getStringExtra("touch_pos")?.split(",")?.mapNotNull { it.trim().toFloatOrNull() }?.takeIf { it.size == 3 }?.toFloatArray()
        temperOverride = intent?.getStringExtra("temper")?.lowercase()
        // "compose": peak/tall_peak, valley/deep_valley or open/open_shore; anything else chooses from the seed (IW-46/IW-54).
        composeOverride = Composition.parse(intent?.getStringExtra("compose"))
        lifeFxName = intent?.getStringExtra("life_fx")?.lowercase()
        lifeFxAt = intent?.getStringExtra("life_fx_at")?.toFloatOrNull() ?: 0.2f
        judgeScript = intent?.getStringExtra("walk_script") == "judge"
        walkScript = judgeScript || intent?.getStringExtra("walk_script")?.toBooleanStrictOrNull() ?: false
        approachDist = intent?.getStringExtra("approach")?.toFloatOrNull() ?: 0f
        walkPhase = intent?.getStringExtra("walk_phase")?.toFloatOrNull()
        enterBench = intent?.getStringExtra("enter_bench")?.toBooleanStrictOrNull() ?: false
        launchRevision++
        Log.i(
            TAG,
            "launch design=$designName drawing=$drawingName mood=$moodOverride ground=$groundOverride " +
                "light=$lightOverride orbit_deg=$orbitDeg look_away=$lookAway stress=$stressCycles rev=$launchRevision",
        )
    }
}
