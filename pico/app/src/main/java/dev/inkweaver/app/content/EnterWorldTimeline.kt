package dev.inkweaver.app.content

import dev.inkweaver.app.paint.WorldInMaking

/**
 * Deterministic pure-Kotlin state machine for Enter, Return and the change into a second world.
 *
 * Guarantees:
 * - Strictly ordered Enter flow: everything uploaded -> fade -> swell -> hold -> bloom.
 * - During [Phase.ENTERING_BUILD], `worldOpacity` stays strictly `0f` so no half-built world parts
 *   ever pop in; [inkWaitProgress] advances smoothly so the paper shows a gentle waiting wash.
 * - Room-to-world fade (`worldOpacity: 0 -> 1`) runs over [ROOM_FADE_SECONDS] only AFTER
 *   [onWorldUploaded] confirms every mesh and texture is ready on GPU.
 * - Swelling, ink hold, and outward colour bloom clocks start ONLY after the fade completes,
 *   so even a slow build still shows the full [SWELL_SECONDS], [INK_HOLD_SECONDS], and [BLOOM_SECONDS].
 * - A world waiting in ink changes into another one in ink ([Phase.HANDING_OVER], [handover]), then the usual bloom runs.
 *   A world that stands in colour changes in colour ([inColour]): it never goes back to ink.
 * - [onReturn] works cleanly from any active phase (during building, fading, holding, blooming,
 *   or steady), reversing smoothly back to [Phase.PAPER] with a cancel signal for in-flight work.
 */
class EnterWorldTimeline {
    enum class Phase {
        PAPER,
        ENTERING_BUILD,
        FADING_IN,
        SWELL_AND_HOLD,
        WAITING_INK,
        BLOOMING,
        STEADY,
        HANDING_OVER,
        RETURNING,
    }

    companion object {
        /** The cocoon has closed round the person (IW-232): the soonest the writing begins. */
        const val OPEN_SECONDS = CocoonMotion.WIND_SECONDS
        /** The world comes up behind the closed cocoon, unseen. */
        const val PART_SECONDS = 0.6f
        /** The shortest way in. */
        const val WAY_IN_SECONDS = OPEN_SECONDS + PART_SECONDS
        /** The way back by the crushed seal: the world unwinds and lies down on the sheet. */
        const val SILK_RETURN_SECONDS = 2.8f
        const val SWELL_SECONDS = 0.55f
        /** Includes [SWELL_SECONDS]: a world that was ready at once gets its colour after this. */
        const val INK_HOLD_SECONDS = dev.inkweaver.app.paint.Metamorphosis.INK_HOLD_SECONDS
        /** With [HANDOVER_SECONDS], the whole change into colour: six and a half seconds. */
        const val BLOOM_SECONDS = 4.5f
        const val HANDOVER_SECONDS = 2f
        /** The calm sweeping pigment wave of one coloured world turning into another (IW-82). */
        const val COLOUR_HANDOVER_SECONDS = dev.inkweaver.app.paint.Metamorphosis.COLOUR_HANDOVER_SECONDS
        const val RETURN_SECONDS = dev.inkweaver.app.paint.Metamorphosis.RETURN_SECONDS
        const val RETURN_DRAIN_SECONDS = dev.inkweaver.app.paint.Metamorphosis.RETURN_DRAIN_SECONDS
        const val MAX_RETURN_STEP_SECONDS = 1f / 60f
        /** After this many seconds without an AI answer, the own world blooms on its own (IW-49). */
        const val WAIT_TIMEOUT_SECONDS = 60f
    }

    var phase: Phase = Phase.PAPER
        private set

    /** `0f` = full room/paper view, `1f` = full ink/colour world view. */
    var worldOpacity: Float = 0f
        private set

    /** `1f` = full floating paper visible, `0f` = paper hidden. */
    var paperOpacity: Float = 1f
        private set

    /** Gentle ink-spread progress (`0f..1f`) animated on the paper proxy while waiting. */
    var inkWaitProgress: Float = 0f
        private set

    /** Total seconds spent waiting in [Phase.ENTERING_BUILD] so slow builds keep a gentle living wash breath. */
    var waitElapsedSec: Float = 0f
        private set

    /** `0.04f` = flat on paper plane, `1f` = full 3D solid depth. */
    var swellScaleZ: Float = 0.04f
        private set

    /** `0f` = pure ink on paper, `1f` = full mineral colour. */
    var bloomProgress: Float = 0f
        private set

    /** How far the next world has taken over, `0f..1f`. */
    var handover: Float = 0f
        private set

    /** True while [handover] changes one coloured world into another. */
    var inColour: Boolean = false
        private set

    /** Seconds elapsed since [Phase.SWELL_AND_HOLD] began (0 while still building or fading). */
    var mountedElapsedSec: Float = 0f
        private set

    /** How strongly the returning world draws together toward the paper sheet (`0..1`, IW-82). */
    var worldGather: Float = 0f
        private set

    /** Seconds spent in pure ink waiting for the AI answer (drives [WorldInMaking] motion, IW-49). */
    var makingElapsedSec: Float = 0f
        private set

    /** Seconds since Enter struck the paper: the scroll unrolls at once, whatever still has to be loaded. */
    var waySec: Float = 0f
        private set

    /** How far the world behind the closed cocoon has come up, `0f..1f`. */
    var wayOut: Float = 0f
        private set

    /** Seconds of the world being written since the cocoon closed; it runs ahead once the answer is here. */
    var makingSec: Float = 0f
        private set

    /** The pace of [makingSec] once the wait ends; 0 while nothing has come. */
    private var rush = 0f
    private var released = false

    /** True once the whole world is written. */
    private val made: Boolean get() = makingSec >= WorldInMaking.END

    /** Seconds since the seal was crushed, while the way back is the silk one; below zero otherwise. */
    val returnSec: Float get() = if (silk && phase == Phase.RETURNING) returnElapsedSec else -1f
    private var silk = false

    private fun endMaking() {
        if (rush == 0f) rush = maxOf(1f, (WorldInMaking.END - makingSec) / WorldInMaking.RUSH_SECONDS)
    }

    private fun resetMaking() { makingSec = 0f; rush = 0f; released = false }

    /** When true, the timeline holds in [Phase.WAITING_INK] with zero colour until [onChange] or [releaseWait]. */
    var waitForAi: Boolean = false

    /** Incremented on every Enter or Return to invalidate stale async work. */
    var generation: Int = 0
        private set

    val isUploaded: Boolean
        get() = phase == Phase.FADING_IN ||
            phase == Phase.SWELL_AND_HOLD ||
            phase == Phase.WAITING_INK ||
            phase == Phase.BLOOMING ||
            phase == Phase.STEADY ||
            isChanging

    /** True while the own world stands in pure black-and-white waiting for the AI (IW-49). */
    val isWaitingInk: Boolean
        get() = phase == Phase.WAITING_INK || (waitForAi && (phase == Phase.FADING_IN || phase == Phase.SWELL_AND_HOLD))

    /** Between [onChange] and the bloom of the new world. */
    val isChanging: Boolean
        get() = phase == Phase.HANDING_OVER

    val isActiveWorld: Boolean
        get() = phase != Phase.PAPER

    private var changeElapsedSec = 0f
    private var returnElapsedSec = 0f
    private var returnStartWorldOpacity = 0f
    private var returnStartBloom = 0f
    private var returnStartSwell = 0.04f
    private var returnStartPaper = 0f

    fun onEnter(waitForAi: Boolean = false) {
        generation++
        phase = Phase.ENTERING_BUILD
        this.waitForAi = waitForAi
        waitElapsedSec = 0f
        mountedElapsedSec = 0f
        makingElapsedSec = 0f
        resetMaking()
        waySec = 0f
        wayOut = 0f
        bloomProgress = 0f
        handover = 0f
        inColour = false
        worldGather = 0f
        swellScaleZ = 0.04f
        worldOpacity = 0f
        paperOpacity = 1f
        inkWaitProgress = 0f
    }

    /** Called strictly when all world meshes and textures are uploaded on GPU. */
    fun onWorldUploaded(forGeneration: Int): Boolean {
        if (forGeneration != generation || phase != Phase.ENTERING_BUILD) return false
        phase = Phase.FADING_IN
        mountedElapsedSec = 0f
        worldOpacity = 0f
        swellScaleZ = 0.04f
        bloomProgress = 0f
        return true
    }

    /** Starts the change into a second world, which must be on the GPU already: in ink while waiting, else in colour. */
    fun onChange(forGeneration: Int): Boolean {
        if (forGeneration != generation) return false
        if (phase == Phase.WAITING_INK) {
            // The world is finished first; the caller asks again in a later frame.
            if (!made) { endMaking(); return false }
            waitForAi = false
            makingElapsedSec = 0f
            bloomProgress = 0f
            changeElapsedSec = 0f
            phase = Phase.HANDING_OVER
            return true
        }
        if (phase != Phase.STEADY) return false
        phase = Phase.HANDING_OVER
        inColour = true
        changeElapsedSec = 0f
        return true
    }

    /** Ends the pure-ink wait (e.g. AI unavailable or failed) so the own world blooms normally. */
    fun releaseWait(forGeneration: Int): Boolean {
        if (forGeneration != generation) return false
        if (phase == Phase.WAITING_INK) {
            released = true
            endMaking()
            return true
        }
        waitForAi = false
        return false
    }

    /** The second world failed. The first one gets its colours back from where they are now. */
    fun abandonChange() {
        if (!isChanging) return
        handover = 0f
        inColour = false
        mountedElapsedSec = INK_HOLD_SECONDS + bloomProgress * BLOOM_SECONDS
        phase = Phase.BLOOMING
    }

    /** [silk] is the way back by the crushed seal; else the short one of the back key. */
    fun onReturn(silk: Boolean = false) {
        if (phase == Phase.PAPER || phase == Phase.RETURNING) return
        this.silk = silk
        generation++
        phase = Phase.RETURNING
        returnElapsedSec = 0f
        inkWaitProgress = 0f
        returnStartWorldOpacity = worldOpacity
        returnStartBloom = bloomProgress
        returnStartSwell = swellScaleZ
        // Back during the way in starts from the paper as it is, not from a whole sheet.
        returnStartPaper = paperOpacity
    }

    /** Advances the active transition by [dtSec] (clamped safely to avoid frame spikes). */
    fun tick(dtSec: Float) {
        val dt = if (phase == Phase.RETURNING) {
            dtSec.coerceIn(0f, MAX_RETURN_STEP_SECONDS)
        } else {
            dtSec.coerceIn(0f, 0.05f)
        }
        when (phase) {
            Phase.PAPER -> {
                worldOpacity = 0f
                paperOpacity = 1f
                swellScaleZ = 0.04f
                bloomProgress = 0f
                inkWaitProgress = 0f
            }
            Phase.ENTERING_BUILD -> {
                waitElapsedSec += dt
                waySec += dt
                // Keep world strictly hidden until ALL uploads complete.
                worldOpacity = 0f
                paperOpacity = 1f - smoothstep(0.2f, 0.9f, waySec)
                swellScaleZ = 0.04f
                bloomProgress = 0f
                inkWaitProgress = (waitElapsedSec / 2.2f).coerceIn(0f, 1f)
            }
            Phase.FADING_IN -> {
                waySec += dt
                if (waySec >= OPEN_SECONDS) wayOut = (wayOut + dt / PART_SECONDS).coerceAtMost(1f)
                // The world comes up behind the tearing paper; the desk leaves as the rods run.
                worldOpacity = smoothstep(0.15f, 0.75f, wayOut)
                paperOpacity = 1f - smoothstep(0.2f, 0.9f, waySec)
                swellScaleZ = 0.04f
                bloomProgress = 0f
                if (wayOut >= 1f) {
                    worldOpacity = 1f
                    paperOpacity = 0f
                    mountedElapsedSec = 0f
                    phase = Phase.SWELL_AND_HOLD
                }
            }
            Phase.SWELL_AND_HOLD, Phase.WAITING_INK, Phase.BLOOMING, Phase.STEADY -> {
                worldOpacity = 1f
                paperOpacity = 0f

                // The lines and the painted ranges are still on their way.
                waySec += dt
                mountedElapsedSec += dt
                val swellK = smoothstep(0f, SWELL_SECONDS, mountedElapsedSec)
                swellScaleZ = 0.04f + 0.96f * swellK
                if (waitForAi) makingSec += dt * if (rush > 0f) rush else 1f

                if (mountedElapsedSec < INK_HOLD_SECONDS) {
                    bloomProgress = 0f
                    phase = Phase.SWELL_AND_HOLD
                } else if (waitForAi && !(released && made)) {
                    makingElapsedSec += dt
                    bloomProgress = 0f
                    phase = Phase.WAITING_INK
                    if (makingElapsedSec >= WAIT_TIMEOUT_SECONDS) { released = true; endMaking() }
                } else {
                    if (waitForAi) {
                        waitForAi = false
                        makingElapsedSec = 0f
                        mountedElapsedSec = INK_HOLD_SECONDS
                    }
                    val b = ((mountedElapsedSec - INK_HOLD_SECONDS) / BLOOM_SECONDS).coerceIn(0f, 1f)
                    bloomProgress = b
                    phase = if (b >= 1f) Phase.STEADY else Phase.BLOOMING
                }
            }
            Phase.HANDING_OVER -> {
                changeElapsedSec += dt
                val length = if (inColour) COLOUR_HANDOVER_SECONDS else HANDOVER_SECONDS
                handover = (changeElapsedSec / length).coerceIn(0f, 1f)
                if (handover >= 1f) {
                    handover = 0f
                    mountedElapsedSec = if (inColour) INK_HOLD_SECONDS + BLOOM_SECONDS else INK_HOLD_SECONDS
                    phase = if (inColour) Phase.STEADY else Phase.BLOOMING
                    inColour = false
                }
            }
            Phase.RETURNING -> {
                returnElapsedSec += dt
                inkWaitProgress = 0f
                val drainK = smoothstep(0f, RETURN_DRAIN_SECONDS, returnElapsedSec)
                bloomProgress = returnStartBloom * (1f - drainK)

                // By silk nothing gathers or folds towards the person: it would stand before the eyes as a huge shape.
                worldGather = if (silk) 0f else dev.inkweaver.app.paint.Metamorphosis.returnGather(returnElapsedSec)

                // Fade the world out completely before the room & resting miniature card appear (zero lingering sea/streak bands).
                // By silk the world first stands behind the cocoon, and the sheet lies down at the very end.
                val backK = if (silk) smoothstep(0.7f, 1.7f, returnElapsedSec) else smoothstep(0.30f, 1.15f, returnElapsedSec)
                val sheetK = if (silk) smoothstep(2.2f, 2.75f, returnElapsedSec) else backK
                swellScaleZ = if (silk) returnStartSwell else returnStartSwell + (0.04f - returnStartSwell) * backK
                worldOpacity = returnStartWorldOpacity * (1f - backK)
                paperOpacity = returnStartPaper + (1f - returnStartPaper) * sheetK

                if (returnElapsedSec >= if (silk) SILK_RETURN_SECONDS else RETURN_SECONDS) {
                    phase = Phase.PAPER
                    worldOpacity = 0f
                    paperOpacity = 1f
                    swellScaleZ = 0.04f
                    bloomProgress = 0f
                    mountedElapsedSec = 0f
                    makingElapsedSec = 0f
                    resetMaking()
                    waySec = 0f
        wayOut = 0f
                    waitForAi = false
                    inkWaitProgress = 0f
                    handover = 0f
                    inColour = false
                    worldGather = 0f
                }
            }
        }
    }
}
