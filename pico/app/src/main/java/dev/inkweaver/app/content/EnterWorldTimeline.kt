package dev.inkweaver.app.content


/**
 * Deterministic pure-Kotlin state machine for Enter, Return and the change into a second world.
 *
 * Guarantees:
 * - Thin paper winds ([windOpacity]) as long as the world is not there; the sheet and the desk stay in view.
 * - While the answer is awaited the person's own world is seen through the paper in faint ink, clearer all the time and
 *   never clear ([inkWaiting]). The true one, the AI's or the own one when no answer comes, goes on from there: in ink
 *   over [INK_HOLD_SECONDS], then in colour over [BLOOM_SECONDS], while the paper goes.
 * - A world that stands in colour changes in colour ([inColour]): it never goes back to ink.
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
        /** The paper has gone round a few times: the soonest the world shows. */
        const val OPEN_SECONDS = 3f
        /** A world is seen only above this opacity: the renderer draws it, and it can no longer be given up. */
        const val SEEN_OPACITY = 0.005f
        /** The soonest way in of a world that is ready. */
        const val WAY_IN_SECONDS = OPEN_SECONDS
        /** The way back by the crushed seal: the world unwinds and lies down on the sheet. */
        const val SILK_RETURN_SECONDS = 2.8f
        const val SWELL_SECONDS = 0.55f
        /** The outlines of the true world come up behind the paper. Includes [SWELL_SECONDS]. */
        const val INK_HOLD_SECONDS = 1.6f
        /** Washes, then colour. */
        const val BLOOM_SECONDS = 4.5f
        /** The own world in ink gives way softly to the answer's. */
        const val HANDOVER_SECONDS = 2.5f
        /** A world that was never seen in ink, for the answer came first, takes longer to come through the paper. */
        const val UNSEEN_INK_SECONDS = 3f
        /** How clear the own world gets while the answer is awaited. */
        const val INK_WAIT_MOST = 0.75f
        /** The longest usual wait for the answer. */
        const val LONGEST_WAIT_SECONDS = 45f
        /** Seconds after the seal when desk, frame and sheet are half gone, also with no world behind them yet. */
        const val DESK_HALF_SECONDS = 20f

        /** How much of desk, frame and sheet the winding alone leaves [s] seconds after the seal. */
        fun deskLeft(s: Float): Float = 1f - ((s - OPEN_SECONDS) / (2f * (DESK_HALF_SECONDS - OPEN_SECONDS))).coerceIn(0f, 1f)

        /** The own world [s] seconds after it stood: a first showing, then evenly clearer to the end of the longest wait. */
        fun inkWaiting(s: Float): Float = INK_WAIT_MOST * smoothstep(0f, 1f, s) *
            (0.5f * (1f - kotlin.math.exp(-s.coerceAtLeast(0f) / 3f)) + 0.5f * (s / LONGEST_WAIT_SECONDS).coerceIn(0f, 1f))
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

    /** Seconds spent waiting for the AI's answer with the own world ready and unseen. */
    var makingElapsedSec: Float = 0f
        private set

    /** Seconds since Enter struck the paper: the winding's clock. */
    var waySec: Float = 0f
        private set

    /** How strong the thin paper is: whole while the wait lasts, gone in the world that stands. */
    var windOpacity: Float = 0f
        private set

    /** Seconds since the true world began to show; zero while nobody knows it. */
    var revealSec: Float = 0f
        private set

    /** `1f`, and going to nothing on the way back: what hangs in the air leaves without a cut. */
    var returnFade: Float = 1f
        private set

    private var released = false
    private var returnStartCover = 0f

    /** Seconds since the seal was crushed, while the way back is the silk one; below zero otherwise. */
    val returnSec: Float get() = if (silk && phase == Phase.RETURNING) returnElapsedSec else -1f
    private var silk = false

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
    /** How long the own world has been in view, and how clear it was when it began to give way to what is true. */
    private var inkSec = 0f
    private var revealFrom = 0f
    private var handoverFrom = 0f
    /** How long the world that comes up now stays in ink. */
    private var inkHold = INK_HOLD_SECONDS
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
        released = false
        inkSec = 0f
        revealFrom = 0f
        inkHold = INK_HOLD_SECONDS
        waySec = 0f
        windOpacity = 1f
        revealSec = 0f
        returnFade = 1f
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
        inkSec = 0f
        revealFrom = 0f
        return true
    }

    /** True while nothing of the first world is seen: it is then given up, and another one goes up in its place. */
    fun takeBack(): Boolean {
        val early = phase == Phase.ENTERING_BUILD || phase == Phase.FADING_IN || phase == Phase.SWELL_AND_HOLD
        if (!early || worldOpacity > SEEN_OPACITY) return false
        phase = Phase.ENTERING_BUILD
        worldOpacity = 0f
        revealSec = 0f
        return true
    }

    /** Starts the change into a second world, which must be on the GPU already: in ink while waiting, else in colour. */
    fun onChange(forGeneration: Int): Boolean {
        if (forGeneration != generation) return false
        if (phase == Phase.WAITING_INK) {
            // The paper has its first turns before any world shows; the caller asks again in a later frame.
            if (waySec < OPEN_SECONDS) return false
            waitForAi = false
            makingElapsedSec = 0f
            bloomProgress = 0f
            inkHold = INK_HOLD_SECONDS
            changeElapsedSec = 0f
            handoverFrom = worldOpacity
            phase = Phase.HANDING_OVER
            return true
        }
        if (phase != Phase.STEADY) return false
        phase = Phase.HANDING_OVER
        inColour = true
        inkHold = INK_HOLD_SECONDS
        changeElapsedSec = 0f
        return true
    }

    /** Ends the pure-ink wait (e.g. AI unavailable or failed) so the own world blooms normally. */
    fun releaseWait(forGeneration: Int): Boolean {
        if (forGeneration != generation) return false
        if (phase == Phase.WAITING_INK) {
            released = true
            return true
        }
        waitForAi = false
        return false
    }

    /** The second world failed. The first one gets its colours back from where they are now. */
    fun abandonChange() {
        if (!isChanging) return
        handover = 0f
        // The unseen change: the wait goes on.
        if (!inColour) {
            waitForAi = true
            phase = Phase.WAITING_INK
            return
        }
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
        returnStartCover = windOpacity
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
                windOpacity = 0f
            }
            Phase.ENTERING_BUILD -> {
                waitElapsedSec += dt
                waySec += dt
                // Keep world strictly hidden until ALL uploads complete.
                worldOpacity = 0f
                paperOpacity = deskLeft(waySec)
                swellScaleZ = 0.04f
                bloomProgress = 0f
                inkWaitProgress = (waitElapsedSec / 2.2f).coerceIn(0f, 1f)
            }
            Phase.FADING_IN -> {
                waySec += dt
                worldOpacity = 0f
                paperOpacity = deskLeft(waySec)
                swellScaleZ = 0.04f
                bloomProgress = 0f
                // Uploaded, and unseen through the first turns: until then an answer can still take its place.
                if (waySec >= OPEN_SECONDS) {
                    mountedElapsedSec = 0f
                    inkHold = if (waitForAi) INK_HOLD_SECONDS else UNSEEN_INK_SECONDS
                    phase = Phase.SWELL_AND_HOLD
                }
            }
            Phase.SWELL_AND_HOLD, Phase.WAITING_INK, Phase.BLOOMING, Phase.STEADY -> {
                waySec += dt
                if (waitForAi && released && waySec >= OPEN_SECONDS && mountedElapsedSec >= inkHold) {
                    // No answer: the own world is the true one and comes up like any other.
                    waitForAi = false
                    makingElapsedSec = 0f
                    mountedElapsedSec = 0f
                    revealFrom = worldOpacity
                }
                mountedElapsedSec += dt
                val swellK = smoothstep(0f, SWELL_SECONDS, mountedElapsedSec)
                // A world that is in view already does not lie down and swell a second time.
                swellScaleZ = if (revealFrom > 0f) 1f else 0.04f + 0.96f * swellK
                revealSec = if (waitForAi) 0f else mountedElapsedSec
                worldOpacity = if (waitForAi) {
                    inkSec += dt
                    maxOf(worldOpacity, inkWaiting(inkSec))
                } else {
                    revealFrom + (1f - revealFrom) * smoothstep(0f, inkHold, mountedElapsedSec)
                }
                paperOpacity = minOf(1f - worldOpacity, deskLeft(waySec))

                if (mountedElapsedSec < inkHold) {
                    bloomProgress = 0f
                    phase = Phase.SWELL_AND_HOLD
                } else if (waitForAi) {
                    makingElapsedSec += dt
                    bloomProgress = 0f
                    phase = Phase.WAITING_INK
                    if (makingElapsedSec >= WAIT_TIMEOUT_SECONDS) released = true
                } else {
                    val b = ((mountedElapsedSec - inkHold) / BLOOM_SECONDS).coerceIn(0f, 1f)
                    bloomProgress = b
                    phase = if (b >= 1f) Phase.STEADY else Phase.BLOOMING
                }
                // The last turns are still there when the colour comes, and melt into the sky.
                windOpacity = if (waitForAi) 1f else 1f - smoothstep(0.3f, 1f, bloomProgress)
            }
            Phase.HANDING_OVER -> {
                changeElapsedSec += dt
                waySec += dt
                val length = if (inColour) COLOUR_HANDOVER_SECONDS else HANDOVER_SECONDS
                handover = (changeElapsedSec / length).coerceIn(0f, 1f)
                // In ink the answer is already clearer than what it replaces.
                if (!inColour) {
                    worldOpacity = handoverFrom + (maxOf(handoverFrom, INK_WAIT_MOST) - handoverFrom) * smoothstep(0f, 1f, handover)
                    paperOpacity = minOf(1f - worldOpacity, deskLeft(waySec))
                }
                if (handover >= 1f) {
                    handover = 0f
                    // The answer's world now comes up as the true one.
                    mountedElapsedSec = if (inColour) INK_HOLD_SECONDS + BLOOM_SECONDS else 0f
                    if (!inColour) revealFrom = worldOpacity
                    phase = if (inColour) Phase.STEADY else Phase.SWELL_AND_HOLD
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
                returnFade = 1f - smoothstep(0f, 0.8f, returnElapsedSec)
                // By silk the paper closes round once more and unwinds to the sheet.
                windOpacity = if (silk) {
                    maxOf(returnStartCover, smoothstep(0f, 0.6f, returnElapsedSec)) * (1f - smoothstep(1.9f, 2.75f, returnElapsedSec))
                } else {
                    waySec += dt
                    returnStartCover * returnFade
                }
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
                    released = false
                    waySec = 0f
                    windOpacity = 0f
                    revealSec = 0f
                    returnFade = 1f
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
