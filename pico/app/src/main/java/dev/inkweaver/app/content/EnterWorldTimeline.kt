package dev.inkweaver.app.content

/**
 * Deterministic pure-Kotlin state machine for Enter/Return transitions.
 *
 * Guarantees:
 * - Room-to-world fade (`worldOpacity`) runs smoothly over [ROOM_FADE_SECONDS] (no 1-frame cut).
 * - Swelling, ink hold, and outward colour bloom clocks start ONLY when [onSolidMounted] is called,
 *   never when Enter is tapped. Even if mesh building takes 3+ seconds, swelling starts at `0.04`
 *   and pure ink holds for the full [INK_HOLD_SECONDS].
 * - [onReturn] works cleanly from any active phase (during building, holding, blooming, or steady),
 *   reversing smoothly back to [Phase.PAPER] with a cancel signal for in-flight background work.
 */
class EnterWorldTimeline {
    enum class Phase {
        PAPER,
        ENTERING_BUILD,
        SWELL_AND_HOLD,
        BLOOMING,
        STEADY,
        RETURNING,
    }

    companion object {
        const val ROOM_FADE_SECONDS = 0.55f
        const val SWELL_SECONDS = 0.55f
        const val INK_HOLD_SECONDS = 1.00f
        const val BLOOM_SECONDS = 3.00f
        const val RETURN_SECONDS = 0.90f
        const val RETURN_DRAIN_SECONDS = 0.45f
    }

    var phase: Phase = Phase.PAPER
        private set

    /** `0f` = full room/paper view, `1f` = full ink/colour world view. */
    var worldOpacity: Float = 0f
        private set

    /** `1f` = full floating paper visible, `0f` = paper hidden. */
    var paperOpacity: Float = 1f
        private set

    /** `0.04f` = flat on paper plane, `1f` = full 3D solid depth. */
    var swellScaleZ: Float = 0.04f
        private set

    /** `0f` = pure ink on paper, `1f` = full mineral colour. */
    var bloomProgress: Float = 0f
        private set

    /** Seconds elapsed since [onSolidMounted] (0 while still building). */
    var mountedElapsedSec: Float = 0f
        private set

    /** Incremented on every Enter or Return to invalidate stale async work. */
    var generation: Int = 0
        private set

    val isSolidMounted: Boolean
        get() = phase == Phase.SWELL_AND_HOLD || phase == Phase.BLOOMING || phase == Phase.STEADY

    val isActiveWorld: Boolean
        get() = phase != Phase.PAPER

    private var enterElapsedSec = 0f
    private var returnElapsedSec = 0f
    private var returnStartWorldOpacity = 0f
    private var returnStartBloom = 0f
    private var returnStartSwell = 0.04f

    fun onEnter() {
        generation++
        phase = Phase.ENTERING_BUILD
        enterElapsedSec = 0f
        mountedElapsedSec = 0f
        bloomProgress = 0f
        swellScaleZ = 0.04f
        worldOpacity = 0f
        paperOpacity = 1f
    }

    /** Called strictly when the built solid is uploaded and ready to render. */
    fun onSolidMounted(forGeneration: Int): Boolean {
        if (forGeneration != generation || phase != Phase.ENTERING_BUILD) return false
        phase = Phase.SWELL_AND_HOLD
        mountedElapsedSec = 0f
        swellScaleZ = 0.04f
        bloomProgress = 0f
        return true
    }

    fun onReturn() {
        if (phase == Phase.PAPER || phase == Phase.RETURNING) return
        generation++
        phase = Phase.RETURNING
        returnElapsedSec = 0f
        returnStartWorldOpacity = worldOpacity
        returnStartBloom = bloomProgress
        returnStartSwell = swellScaleZ
    }

    /** Advances the active transition by [dtSec] (clamped safely to avoid frame spikes). */
    fun tick(dtSec: Float) {
        val dt = dtSec.coerceIn(0f, 0.05f)
        when (phase) {
            Phase.PAPER -> {
                worldOpacity = 0f
                paperOpacity = 1f
                swellScaleZ = 0.04f
                bloomProgress = 0f
            }
            Phase.ENTERING_BUILD -> {
                enterElapsedSec += dt
                val fadeK = smoothstep(0f, ROOM_FADE_SECONDS, enterElapsedSec)
                worldOpacity = fadeK
                paperOpacity = 1f - fadeK
                // Do NOT advance swell/hold/bloom while waiting for build!
                swellScaleZ = 0.04f
                bloomProgress = 0f
            }
            Phase.SWELL_AND_HOLD, Phase.BLOOMING, Phase.STEADY -> {
                enterElapsedSec += dt
                val fadeK = smoothstep(0f, ROOM_FADE_SECONDS, enterElapsedSec)
                worldOpacity = fadeK
                paperOpacity = 1f - fadeK

                mountedElapsedSec += dt
                val swellK = smoothstep(0f, SWELL_SECONDS, mountedElapsedSec)
                swellScaleZ = 0.04f + 0.96f * swellK

                if (mountedElapsedSec < INK_HOLD_SECONDS) {
                    bloomProgress = 0f
                    phase = Phase.SWELL_AND_HOLD
                } else {
                    val b = ((mountedElapsedSec - INK_HOLD_SECONDS) / BLOOM_SECONDS).coerceIn(0f, 1f)
                    bloomProgress = b
                    phase = if (b >= 1f) Phase.STEADY else Phase.BLOOMING
                }
            }
            Phase.RETURNING -> {
                returnElapsedSec += dt
                val drainK = smoothstep(0f, RETURN_DRAIN_SECONDS, returnElapsedSec)
                bloomProgress = returnStartBloom * (1f - drainK)

                val backK = smoothstep(0.12f, RETURN_SECONDS, returnElapsedSec)
                swellScaleZ = returnStartSwell + (0.04f - returnStartSwell) * backK
                worldOpacity = returnStartWorldOpacity * (1f - backK)
                paperOpacity = 1f - worldOpacity

                if (returnElapsedSec >= RETURN_SECONDS) {
                    phase = Phase.PAPER
                    worldOpacity = 0f
                    paperOpacity = 1f
                    swellScaleZ = 0.04f
                    bloomProgress = 0f
                    mountedElapsedSec = 0f
                }
            }
        }
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
