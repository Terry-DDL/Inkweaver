package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Gait
import dev.inkweaver.app.touch.CreatureBehaviour
import dev.inkweaver.app.touch.CreatureNumbers
import dev.inkweaver.app.touch.CreaturePath
import dev.inkweaver.app.touch.Obstacle
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Drives a living subject across the standing world (IW-30): it owns the pure [CreatureBehaviour] and [CreaturePath], and
 * each frame turns them into where the subject's root should sit (an xz offset, a bob and a walking yaw), how it should
 * face, and whether a call should sound. The scene ([MountedWorld]) applies the offset to the one subject root so the body,
 * eyes, details and collider move as one piece. A flyer rises; a swimmer and a walker keep to the ground plane.
 *
 * It exists only when the design's nature moves. Numbers live in [CreatureNumbers].
 */
internal class CreatureLife(
    design: FormDesign,
    private val radius: Float,
    private val obstacles: List<Obstacle>,
    seed: Long,
    /** +1 or -1: the world-x side the sculpture's nose points at rest, so the body turns nose-first (IW-30 R1). */
    frontX: Float = 1f,
) {
    private val gait = design.nature.gait
    /** Rest front angle so world heading turns into right-handed +Y transform yaw (`frontAngle - worldHeading`). */
    private val frontAngle = atan2(0f, if (frontX >= 0f) 1f else -1f)
    private val behaviour = CreatureBehaviour(design.nature.temper, seed, radius = radius, initialHeading = frontAngle)
    private val clampScratch = FloatArray(2)
    private val nextScratch = FloatArray(2)
    private var lastTouchEvent: Any? = null

    /** The subject's current offset from home, in world-local metres, and its bob height, filled each [advance]. */
    var offsetX = 0f; private set
    var offsetY = 0f; private set
    var offsetZ = 0f; private set
    var yaw = 0f; private set

    private var stepPhase = 0f
    private var crouchCur = 0f
    private var lastSec = Float.NaN

    /** A new touch on the creature, taken only at a settled moment (the behaviour decides). */
    fun touch(nowSec: Float, headX: Float, headZ: Float) = behaviour.touch(nowSec, headX, headZ)

    /**
     * Forwards each distinct touch [event] once so a still-active event held by `TouchState` never re-triggers or warms
     * a calm creature after [CreatureNumbers.CALM_HOLD]. Uses [FAR] when [head] is unknown.
     */
    fun forwardTouch(event: Any?, atSec: Float, head: FloatArray?) {
        if (event == null || event === lastTouchEvent) return
        lastTouchEvent = event
        behaviour.touch(atSec, head?.getOrNull(0) ?: FAR, head?.getOrNull(2) ?: 0f)
    }

    /** Return, Reset and the AI's handover end everything at once and bring the subject home. */
    fun reset() {
        behaviour.reset()
        lastTouchEvent = null
        offsetX = 0f; offsetY = 0f; offsetZ = 0f; yaw = 0f
        stepPhase = 0f; crouchCur = 0f; lastSec = Float.NaN
    }

    /** True while the subject is home and resting, so the scene may rest its shadow and collider at the centre. */
    fun atHome(): Boolean = hypot(behaviour.posX, behaviour.posZ) < CreatureNumbers.REACH_EPS

    /**
     * Advances one frame with the person's head in world-local metres (or null when unknown). Returns true when a call
     * should sound this frame. Updates [offsetX]/[offsetY]/[offsetZ]/[yaw] for the scene to apply.
     */
    fun advance(timeSec: Float, head: FloatArray?): Boolean {
        val dt = if (lastSec.isNaN()) 0f else (timeSec - lastSec).coerceIn(0f, 0.05f)
        lastSec = timeSec
        val headX = head?.getOrNull(0) ?: FAR
        val headZ = head?.getOrNull(2) ?: 0f

        val goal = behaviour.tick(dt, headX, headZ)
        // Keep the aimed goal off the head, then let the way find a free step toward it.
        CreaturePath.clampInto(goal.goalX, goal.goalZ, headX, headZ, radius, clampScratch)
        val px = behaviour.posX
        val pz = behaviour.posZ
        CreaturePath.stepInto(px, pz, clampScratch[0], clampScratch[1], headX, headZ, radius, obstacles, dt, nextScratch, goal.maxSpeed)
        val nx = nextScratch[0]
        val nz = nextScratch[1]
        behaviour.applyStep(nx, nz)

        // Face the way it moves; while still, face where the behaviour looks. Both are world-direction angles.
        val stepDist = hypot(nx - px, nz - pz)
        val faceTarget = if (stepDist > 1e-4f) atan2(nz - pz, nx - px) else goal.faceHeading
        behaviour.applyHeading(faceTarget, dt)
        yaw = wrapAngle(frontAngle - behaviour.headingNow())

        offsetX = nx
        offsetZ = nz
        // A light bob with each step; a flyer rises above the ground, others stay on it.
        val speed = stepDist / dt.coerceAtLeast(1e-3f)
        stepPhase += speed * dt * STEP_PER_METRE
        val bob = if (stepDist > 1e-4f) BOB * sin(stepPhase) else 0f
        val crouchAlpha = if (dt <= 0f) 0f else 1f - kotlin.math.exp(-CROUCH_RATE * dt)
        crouchCur += (goal.crouchY - crouchCur) * crouchAlpha
        offsetY = (if (gait == Gait.FLY) FLY_RISE else 0f) + bob + crouchCur

        return goal.call
    }

    private companion object {
        /** When the head is unknown, treat the person as standing the usual distance away along +x. */
        const val FAR = 7f

        /** Step beats per metre travelled, so the bob keeps pace with the walk. */
        const val STEP_PER_METRE = 3.3f

        /** How high the body bobs, in metres. */
        const val BOB = 0.05f

        /** How far above the ground a flyer rises, in metres. */
        const val FLY_RISE = 1.2f

        /** Exponential smoothing rate (1/s) for crouching into and out of a fierce stalk. */
        const val CROUCH_RATE = 6f

        fun wrapAngle(a: Float): Float {
            val twoPi = (2.0 * PI).toFloat()
            var r = a % twoPi
            if (r > PI) r -= twoPi
            if (r < -PI) r += twoPi
            return r
        }
    }
}
