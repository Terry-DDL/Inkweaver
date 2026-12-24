package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Gait
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.touch.CreatureNumbers
import dev.inkweaver.app.touch.LifePlayer
import dev.inkweaver.app.touch.Obstacle
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Drives any living or answering subject across the standing world (IW-30/IW-33): delegates to [LifePlayer], keeping
 * all safety invariants (head distance, 12 s cap, home return, instant reset). Exposes root offsets, rotations, scale,
 * voice calls, and world FX cues for [MountedWorld].
 */
internal class CreatureLife(
    design: FormDesign,
    private val radius: Float,
    private val obstacles: List<Obstacle>,
    @Suppress("UNUSED_PARAMETER") seed: Long,
    /** +1 or -1: the world-x side the sculpture's nose points at rest, so the body turns nose-first (IW-30 R1). */
    frontX: Float = 1f,
) {
    private val gait = design.nature.gait
    private val plan: LifePlan = design.effectiveLife()
    /** Rest front angle so world heading turns into right-handed +Y transform yaw (`frontAngle - worldHeading`). */
    private val frontAngle = atan2(0f, if (frontX >= 0f) 1f else -1f)
    private val player = LifePlayer(plan, radius = radius, obstacles = obstacles, initialHeading = frontAngle)
    private var lastSec = Float.NaN

    /** For logging only (`life.mood`). */
    val mood: String get() = plan.mood

    /** The subject's current offset from home, rotations, scale, and one-shot FX cue, filled each [advance]. */
    var offsetX = 0f; private set
    var offsetY = 0f; private set
    var offsetZ = 0f; private set
    var yaw = 0f; private set
    var pitchDeg = 0f; private set
    var rollDeg = 0f; private set
    var scaleMul = 1f; private set
    var worldFx: LifeAction? = null; private set
    /** True while the subject is translating across the ground/air/water this frame (drives [PartRig], IW-35). */
    var isMoving = false; private set
    /** Continuous walk/motion cycle phase in `[0, 1)`, advancing proportionally to distance moved (IW-35). */
    var stridePhase = 0f; private set
    /** True when the subject is a swimming creature (tail/fins gently scull even while floating at rest, IW-36). */
    val isSwimmer: Boolean get() = gait == Gait.SWIM
    /** True when wing flapping is permitted (airborne flyers only; birds on the ground do not flap, IW-36). */
    val isAirborne: Boolean get() = gait == Gait.FLY && offsetY > 0.12f

    /** Direct trigger (primarily for tests). */
    fun touch(@Suppress("UNUSED_PARAMETER") nowSec: Float, headX: Float, headZ: Float) = player.triggerTouch(headX, headZ)

    /** Forwards each distinct touch [event] once using [FAR] when [head] is unknown. */
    fun forwardTouch(event: Any?, @Suppress("UNUSED_PARAMETER") atSec: Float, head: FloatArray?) {
        player.forwardTouch(event, head?.getOrNull(0) ?: FAR, head?.getOrNull(2) ?: 0f)
    }

    /** Return, Reset and the AI's handover end everything at once and bring the subject home. */
    fun reset() {
        player.reset()
        offsetX = 0f; offsetY = 0f; offsetZ = 0f
        yaw = 0f; pitchDeg = 0f; rollDeg = 0f; scaleMul = 1f
        worldFx = null; lastSec = Float.NaN
        isMoving = false; stridePhase = 0f
    }

    /** True while the subject's position is at home (within [CreatureNumbers.REACH_EPS]). */
    fun atHome(): Boolean = hypot(player.posX, player.posZ) < CreatureNumbers.REACH_EPS

    /**
     * Advances one frame with the person's head in world-local metres (or null when unknown). Returns true when a call
     * should sound this frame.
     */
    fun advance(timeSec: Float, head: FloatArray?): Boolean {
        val dt = if (lastSec.isNaN()) 0f else (timeSec - lastSec).coerceIn(0f, 0.05f)
        lastSec = timeSec
        val headX = head?.getOrNull(0) ?: FAR
        val headZ = head?.getOrNull(2) ?: 0f

        val prevX = player.posX; val prevZ = player.posZ
        player.advance(dt, headX, headZ)
        val moved = hypot(player.posX - prevX, player.posZ - prevZ)
        isMoving = moved > 1e-4f || (gait != Gait.WALK && gait != Gait.NONE && !player.atHome)
        if (moved > 1e-4f) {
            stridePhase = (stridePhase + moved * STRIDE_CYCLES_PER_M) % 1f
        } else if (gait == Gait.SWIM) {
            stridePhase = (stridePhase + dt * SWIM_IDLE_CYCLES_PER_S) % 1f
        } else if (gait == Gait.FLY) {
            stridePhase = (stridePhase + dt * AIR_WATER_CYCLES_PER_S) % 1f
        }
        offsetX = player.posX
        offsetZ = player.posZ
        offsetY = (if (gait == Gait.FLY) FLY_RISE else 0f) + player.offsetY
        yaw = wrapAngle(frontAngle - player.heading)
        pitchDeg = player.pitchRad * RAD_TO_DEG
        rollDeg = player.rollRad * RAD_TO_DEG
        scaleMul = player.scaleMul
        worldFx = player.worldFx
        return player.callNow
    }

    private companion object {
        const val FAR = 7f
        const val FLY_RISE = 1.2f
        const val STRIDE_CYCLES_PER_M = 0.85f
        const val SWIM_IDLE_CYCLES_PER_S = 0.42f
        const val AIR_WATER_CYCLES_PER_S = 0.9f
        const val RAD_TO_DEG = 180f / PI.toFloat()

        fun wrapAngle(a: Float): Float {
            val twoPi = (2.0 * PI).toFloat()
            var r = a % twoPi
            if (r > PI) r -= twoPi
            if (r < -PI) r += twoPi
            return r
        }
    }
}
