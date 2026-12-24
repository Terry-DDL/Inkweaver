package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import dev.inkweaver.app.touch.CreatureNumbers
import dev.inkweaver.app.touch.LifePlayer
import dev.inkweaver.app.touch.Obstacle
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Drives any living or answering subject across the standing world (IW-30/IW-33/IW-39): delegates to the single
 * parametric [LifePlayer] motor, keeping all safety invariants (head distance, 12 s cap, home return, instant reset).
 */
internal class CreatureLife(
    private val plan: LifePlan,
    val motion: MotionParams,
    private val radius: Float,
    private val obstacles: List<Obstacle>,
    @Suppress("UNUSED_PARAMETER") seed: Long,
    /** +1 or -1: the world-x side the sculpture's nose points at rest, so the body turns nose-first. */
    frontX: Float = 1f,
) {
    constructor(
        design: FormDesign,
        radius: Float,
        obstacles: List<Obstacle>,
        seed: Long,
        frontX: Float = 1f,
    ) : this(
        plan = design.effectiveLife(),
        motion = design.effectiveLife().effectiveMotion(design),
        radius = radius,
        obstacles = obstacles,
        seed = seed,
        frontX = frontX,
    )

    private val frontAngle = atan2(0f, if (frontX >= 0f) 1f else -1f)
    private val player = LifePlayer(plan, radius = radius, obstacles = obstacles, initialHeading = frontAngle, motion = motion)
    private var lastSec = Float.NaN

    /** For logging only (`life.mood`). */
    val mood: String get() = plan.mood

    /** True when this life can translate across the world (IW-39: decided by `life` / `motion`, never by kind). */
    val canMove: Boolean get() = plan.moves || plan.motion != null

    /** The subject's current offset from home, rotations, scale, and one-shot FX cue, filled each [advance]. */
    var offsetX = 0f; private set
    var offsetY = 0f; private set
    var offsetZ = 0f; private set
    var yaw = 0f; private set
    var pitchDeg = 0f; private set
    var rollDeg = 0f; private set
    var rollSpinDeg = 0f; private set
    var scaleMul = 1f; private set
    var squashY = 1f; private set
    var speedNow = 0f; private set
    var worldFx: LifeAction? = null; private set
    /** True while the rig should actively deform (translating, floating, or waving). */
    var isActive = false; private set
    /** Continuous cycle phase in `[0, 1)`, synced to ground distance for zero foot sliding. */
    val cyclePhase: Float get() = player.cyclePhase
    val effSpring: Float get() = player.effSpring
    val effTempo: Float get() = player.effTempo
    val duty: Float get() = player.duty
    val effStride: Float get() = player.effStride
    /** True when body wave/float keeps the rig gently alive even while stationary. */
    val keepsAliveAtRest: Boolean get() = motion.carry == MotionCarry.FLOAT || motion.wave > 0.15f
    /** True when floating or airborne (permits wing/fin flapping). */
    val isAirborne: Boolean get() = player.isAirborne

    fun touch(@Suppress("UNUSED_PARAMETER") nowSec: Float, headX: Float, headZ: Float) = player.triggerTouch(headX, headZ)

    fun forwardTouch(event: Any?, @Suppress("UNUSED_PARAMETER") atSec: Float, head: FloatArray?) {
        player.forwardTouch(event, head?.getOrNull(0) ?: FAR, head?.getOrNull(2) ?: 0f)
    }

    fun reset() {
        player.reset()
        offsetX = 0f; offsetY = 0f; offsetZ = 0f
        yaw = 0f; pitchDeg = 0f; rollDeg = 0f; rollSpinDeg = 0f; scaleMul = 1f; squashY = 1f; speedNow = 0f
        worldFx = null; lastSec = Float.NaN
        isActive = false
    }

    fun atHome(): Boolean = hypot(player.posX, player.posZ) < CreatureNumbers.REACH_EPS

    fun advance(timeSec: Float, head: FloatArray?): Boolean {
        val dt = if (lastSec.isNaN()) 0f else (timeSec - lastSec).coerceIn(0f, 0.05f)
        lastSec = timeSec
        val headX = head?.getOrNull(0) ?: FAR
        val headZ = head?.getOrNull(2) ?: 0f

        val prevX = player.posX; val prevZ = player.posZ
        player.advance(dt, headX, headZ)
        val moved = hypot(player.posX - prevX, player.posZ - prevZ)
        speedNow = player.speedNow
        isActive = moved > 1e-4f || (keepsAliveAtRest && canMove)
        offsetX = player.posX
        offsetZ = player.posZ
        offsetY = player.offsetY
        yaw = wrapAngle(frontAngle - player.heading)
        pitchDeg = player.pitchRad * RAD_TO_DEG
        rollDeg = player.rollRad * RAD_TO_DEG
        rollSpinDeg = player.rollSpinRad * RAD_TO_DEG
        scaleMul = player.scaleMul
        squashY = player.squashY
        worldFx = player.worldFx
        return player.callNow
    }

    companion object {
        const val FAR = 7f
        const val RAD_TO_DEG = 180f / PI.toFloat()

        /** Living behaviour for the person's own drawing before the AI answers (sways, breathes, ink ripple; never delays handover, IW-39). */
        fun forRawDrawing(radius: Float): CreatureLife = CreatureLife(
            plan = LifePlan(
                mood = "raw drawing", size = 0.4f,
                idle = listOf(LifeStep(LifeAction.SWELL, strength = 0.25f, secs = 1.8f)),
                touch = listOf(listOf(
                    LifeStep(LifeAction.CALL),
                    LifeStep(LifeAction.INK_RIPPLE),
                    LifeStep(LifeAction.SWAY, strength = 0.55f, secs = 1.2f),
                    LifeStep(LifeAction.SWELL, strength = 0.45f, secs = 0.9f),
                )),
            ),
            motion = MotionParams(carry = MotionCarry.GROUND, wave = 0.1f, spring = 0.0f),
            radius = radius,
            obstacles = emptyList(),
            seed = 0L,
        )

        fun wrapAngle(a: Float): Float {
            val twoPi = (2.0 * PI).toFloat()
            var r = a % twoPi
            if (r > PI) r -= twoPi
            if (r < -PI) r += twoPi
            return r
        }
    }
}
