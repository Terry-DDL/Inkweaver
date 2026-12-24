package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Gait
import dev.inkweaver.app.touch.CreatureBehaviour
import dev.inkweaver.app.touch.CreatureNumbers
import dev.inkweaver.app.touch.CreaturePath
import dev.inkweaver.app.touch.Obstacle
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
) {
    private val gait = design.nature.gait
    private val behaviour = CreatureBehaviour(design.nature.temper, seed)

    /** The subject's current offset from home, in world-local metres, and its bob height, filled each [advance]. */
    var offsetX = 0f; private set
    var offsetY = 0f; private set
    var offsetZ = 0f; private set
    var yaw = 0f; private set

    private var stepPhase = 0f
    private var lastSec = Float.NaN

    /** A new touch on the creature, taken only at a settled moment (the behaviour decides). */
    fun touch(nowSec: Float, headX: Float, headZ: Float) = behaviour.touch(nowSec, headX, headZ)

    /** Return, Reset and the AI's handover end everything at once and bring the subject home. */
    fun reset() {
        behaviour.reset()
        offsetX = 0f; offsetY = 0f; offsetZ = 0f; yaw = 0f
        stepPhase = 0f; lastSec = Float.NaN
    }

    /** True while the subject is home and resting, so the scene may rest its shadow and collider at the centre. */
    fun atHome(): Boolean = hypot(behaviour.position()[0], behaviour.position()[1]) < CreatureNumbers.REACH_EPS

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
        val clamped = CreaturePath.clampToHeadClearance(goal.goalX, goal.goalZ, headX, headZ, radius)
        val p = behaviour.position()
        val next = CreaturePath.step(p[0], p[1], clamped[0], clamped[1], headX, headZ, radius, obstacles, dt)
        behaviour.applyStep(next[0], next[1])

        // Face the way it moves; while still, face where the behaviour looks.
        val moving = hypot(next[0] - p[0], next[1] - p[1]) > 1e-4f
        val faceTarget = if (moving) kotlin.math.atan2(next[1] - p[1], next[0] - p[0]) else goal.faceHeading
        behaviour.applyHeading(faceTarget, dt)
        yaw = behaviour.headingNow()

        offsetX = next[0]
        offsetZ = next[1]
        // A light bob with each step; a flyer rises above the ground, others stay on it.
        val speed = hypot(next[0] - p[0], next[1] - p[1]) / dt.coerceAtLeast(1e-3f)
        stepPhase += speed * dt * STEP_PER_METRE
        val bob = if (moving) BOB * sin(stepPhase) else 0f
        offsetY = (if (gait == Gait.FLY) FLY_RISE else 0f) + bob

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
    }
}
