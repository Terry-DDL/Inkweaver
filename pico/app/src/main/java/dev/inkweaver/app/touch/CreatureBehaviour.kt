package dev.inkweaver.app.touch

import dev.inkweaver.app.form.Temper
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.random.Random

/**
 * What the creature wants this moment (IW-30): where its centre should head, whether it should face the person, and a
 * one-shot flag when it should call. The way ([CreaturePath]) turns [goalX], [goalZ] into a step it can actually take; the
 * scene turns [faceHeading] into a yaw. Pure data.
 */
data class CreatureGoal(
    val goalX: Float,
    val goalZ: Float,
    /** The heading in radians the body should face while moving, or when still the way to look. */
    val faceHeading: Float,
    /** True for exactly one tick when a call should sound. */
    val call: Boolean,
    /** True while the creature is at its home spot and not reacting, so the scene can rest it. */
    val atHome: Boolean,
    /** Vertical crouch offset in metres (negative lowers the body, e.g. fierce stalking). */
    val crouchY: Float = 0f,
    /** Upper speed cap in m/s for this phase (e.g. slow fierce stalking steps). */
    val maxSpeed: Float = Float.MAX_VALUE,
)

/**
 * A small, seeded, pure-Kotlin state machine for how a creature behaves over time (IW-30). No SDK, no frame loop: it is
 * advanced with [tick] in fixed or variable time steps, so tests can drive it. The home is the origin; the person stands
 * at the head position fed in each tick. Numbers live in [CreatureNumbers]; the feeling is tuned there, not here.
 *
 * A touch while a reaction already runs is taken only at a settled moment (resting, or home again), so the creature never
 * jumps. [reset] ends everything at once and puts it home, for Return, Reset and the AI's handover.
 */
class CreatureBehaviour(
    private val temper: Temper,
    seed: Long,
    private val radius: Float = 0f,
    private val initialHeading: Float = 0f,
) {
    private enum class Phase { REST, FLEE, WAIT, APPROACH, PASS, HOME, TURN, STALK_HOLD, STALK_STEP, PATROL }

    private val rng = Random(seed)
    private val sideOut = FloatArray(2)

    private var phase = Phase.REST
    private var x = 0f
    private var z = 0f
    private var heading = initialHeading

    /** Seconds spent in the current phase. */
    private var phaseSec = 0f

    /** When resting, seconds until the next glance, and seconds left of the current glance. */
    private var untilGlance = 0f
    private var glanceLeft = 0f

    /** A flee goal, chosen once when a shy creature is touched. */
    private var fleeX = 0f
    private var fleeZ = 0f

    /** Stalk target and patrol waypoint state for [Temper.FIERCE]. */
    private var stalkX = 0f
    private var stalkZ = 0f
    private var patrolIdx = 0
    private var patrolBaseAng = 0f

    /** The world clock of the last calm touch, to warm a calm creature on a quick second touch. Negative = none. */
    private var lastCalmTouch = -1f

    private var callPending = false

    init {
        untilGlance = rng.nextFloatIn(CreatureNumbers.GLANCE_GAP_MIN, CreatureNumbers.GLANCE_GAP_MAX)
    }

    /** Puts the creature home and still at once. Return, Reset and the AI's handover call this. */
    fun reset() {
        phase = Phase.REST
        x = 0f; z = 0f; heading = initialHeading
        phaseSec = 0f
        glanceLeft = 0f
        untilGlance = rng.nextFloatIn(CreatureNumbers.GLANCE_GAP_MIN, CreatureNumbers.GLANCE_GAP_MAX)
        callPending = false
        lastCalmTouch = -1f
    }

    /** True when a new touch may be taken: only at a settled moment, so a reaction is never cut mid-motion with a jump. */
    fun canAcceptTouch(): Boolean = phase == Phase.REST || phase == Phase.HOME

    /**
     * Reports a touch at world clock [nowSec]. Taken only when [canAcceptTouch]; a calm creature touched again within
     * [CreatureNumbers.WARM_WINDOW] turns friendly. The head position decides the flee direction and the facing.
     */
    fun touch(nowSec: Float, headX: Float, headZ: Float) {
        if (!canAcceptTouch()) return
        phaseSec = 0f
        callPending = true
        val warm = temper == Temper.CALM && lastCalmTouch >= 0f && nowSec - lastCalmTouch <= CreatureNumbers.WARM_WINDOW
        when {
            temper == Temper.SHY -> startFlee(headX, headZ)
            temper == Temper.FIERCE -> startStalk(headX, headZ)
            temper == Temper.FRIENDLY || warm -> phase = Phase.APPROACH
            else -> { phase = Phase.TURN; lastCalmTouch = nowSec }
        }
    }

    /** Advances the behaviour by [dt] seconds with the person at ([headX], [headZ]). Returns what it wants now. */
    fun tick(dt: Float, headX: Float, headZ: Float): CreatureGoal {
        val step = dt.coerceIn(0f, 0.1f)
        phaseSec += step
        var call = callPending
        callPending = false

        when (phase) {
            Phase.REST -> rest(step)
            Phase.HOME -> {
                if (reached(0f, 0f)) { phase = Phase.REST; phaseSec = 0f }
                rest(step)
            }
            Phase.FLEE -> if (reached(fleeX, fleeZ)) { phase = Phase.WAIT; phaseSec = 0f }
            Phase.WAIT -> if (phaseSec >= CreatureNumbers.SHY_WAIT) { phase = Phase.HOME; callAgain().also { call = call || it } }
            Phase.APPROACH -> if (atPersonSide(headX, headZ)) { phase = Phase.PASS; phaseSec = 0f; call = true }
            Phase.PASS -> if (phaseSec >= CreatureNumbers.FRIENDLY_LINGER) { phase = Phase.HOME }
            Phase.TURN -> if (phaseSec >= CreatureNumbers.CALM_HOLD) { phase = Phase.REST }
            Phase.STALK_HOLD -> if (phaseSec >= CreatureNumbers.FIERCE_HOLD) { phase = Phase.STALK_STEP; phaseSec = 0f }
            Phase.STALK_STEP -> if (reached(stalkX, stalkZ)) {
                phase = Phase.PATROL; phaseSec = 0f; patrolIdx = 0
            }
            Phase.PATROL -> {
                writePatrolPoint(patrolIdx, sideOut)
                if (reached(sideOut[0], sideOut[1])) {
                    patrolIdx++
                    if (patrolIdx >= PATROL_COUNT) { phase = Phase.HOME; phaseSec = 0f }
                }
            }
        }

        writeGoal(headX, headZ, sideOut)
        val crouch = if (phase == Phase.STALK_HOLD || phase == Phase.STALK_STEP) CreatureNumbers.FIERCE_CROUCH else 0f
        val maxSpeed = if (phase == Phase.STALK_STEP) CreatureNumbers.FIERCE_SPEED else Float.MAX_VALUE
        return CreatureGoal(goalX = sideOut[0], goalZ = sideOut[1], faceHeading = faceFor(headX, headZ), call = call, atHome = isHome(), crouchY = crouch, maxSpeed = maxSpeed)
    }

    /** Zero-allocation position accessors for the frame loop. */
    val posX: Float get() = x
    val posZ: Float get() = z

    /** Where the creature currently is, so the way and the scene can place it. */
    fun position(): FloatArray = floatArrayOf(x, z)

    /** Moves the creature's recorded centre, after the way has decided how far it may actually step this tick. */
    fun applyStep(newX: Float, newZ: Float) { x = newX; z = newZ }

    /** Smooths the recorded heading toward [target] with a frame-rate-independent rate, so no step jumps in angle. */
    fun applyHeading(target: Float, dt: Float) {
        heading = smoothAngle(heading, target, dt)
    }

    fun headingNow(): Float = heading

    // --- internals ---------------------------------------------------------

    private fun rest(dt: Float) {
        if (glanceLeft > 0f) {
            glanceLeft -= dt
        } else {
            untilGlance -= dt
            if (untilGlance <= 0f) {
                glanceLeft = CreatureNumbers.GLANCE_HOLD
                untilGlance = rng.nextFloatIn(CreatureNumbers.GLANCE_GAP_MIN, CreatureNumbers.GLANCE_GAP_MAX)
            }
        }
    }

    private fun startFlee(headX: Float, headZ: Float) {
        phase = Phase.FLEE
        // Away from the person, with a small random spread, 2 to 3 m from home.
        val away = atan2(-headZ, -headX) + rng.nextFloatIn(-0.4f, 0.4f)
        val dist = rng.nextFloatIn(CreatureNumbers.SHY_FLEE_MIN, CreatureNumbers.SHY_FLEE_MAX)
        fleeX = kotlin.math.cos(away) * dist
        fleeZ = kotlin.math.sin(away) * dist
    }

    private fun startStalk(headX: Float, headZ: Float) {
        phase = Phase.STALK_HOLD
        val d = hypot(headX, headZ)
        if (d < 1e-3f) { stalkX = 0f; stalkZ = 0f; patrolBaseAng = 0f; return }
        val ux = headX / d; val uz = headZ / d
        // Two slow steps toward the person, never nearer than FIERCE_MIN_DIST (plus surface radius).
        val maxStep = (d - maxOf(CreatureNumbers.FIERCE_MIN_DIST, CreatureNumbers.HEAD_CLEARANCE + radius)).coerceAtLeast(0f)
        val step = minOf(CreatureNumbers.FIERCE_STEPS_TOTAL, maxStep)
        stalkX = ux * step
        stalkZ = uz * step
        patrolBaseAng = atan2(uz, ux)
    }

    private fun writePatrolPoint(idx: Int, out: FloatArray) {
        // Walk a gentle triangle round home (+70, +180, -70 deg relative to the person direction).
        val offset = when (idx) {
            0 -> 1.22f
            1 -> Math.PI.toFloat()
            else -> -1.22f
        }
        val a = patrolBaseAng + offset
        out[0] = kotlin.math.cos(a) * CreatureNumbers.FIERCE_PATROL_RADIUS
        out[1] = kotlin.math.sin(a) * CreatureNumbers.FIERCE_PATROL_RADIUS
    }

    private fun callAgain(): Boolean = true

    private fun reached(gx: Float, gz: Float): Boolean = hypot(gx - x, gz - z) <= CreatureNumbers.REACH_EPS

    private fun isHome(): Boolean = (phase == Phase.REST || phase == Phase.HOME) && hypot(x, z) <= CreatureNumbers.REACH_EPS

    /** The clamped point beside the person the friendly creature aims for, always respecting [radius] + head clearance. */
    private fun writePersonSide(headX: Float, headZ: Float, out: FloatArray) {
        val d = hypot(headX, headZ)
        if (d < 1e-3f) { out[0] = 0f; out[1] = 0f; return }
        val ux = headX / d; val uz = headZ / d
        // Stop short of the head by the clearance plus radius, then step to one side so the pass is never head-on.
        val stop = (d - (CreatureNumbers.HEAD_CLEARANCE + radius)).coerceAtLeast(0f)
        val sx = -uz * CreatureNumbers.FRIENDLY_SIDE; val sz = ux * CreatureNumbers.FRIENDLY_SIDE
        CreaturePath.clampInto(ux * stop + sx, uz * stop + sz, headX, headZ, radius, out)
    }

    private fun atPersonSide(headX: Float, headZ: Float): Boolean {
        writePersonSide(headX, headZ, sideOut)
        return hypot(sideOut[0] - x, sideOut[1] - z) <= CreatureNumbers.REACH_EPS
    }

    private fun writeGoal(headX: Float, headZ: Float, out: FloatArray) = when (phase) {
        Phase.FLEE -> { out[0] = fleeX; out[1] = fleeZ }
        Phase.STALK_HOLD -> { out[0] = x; out[1] = z }
        Phase.STALK_STEP -> { out[0] = stalkX; out[1] = stalkZ }
        Phase.PATROL -> writePatrolPoint(patrolIdx, out)
        Phase.APPROACH, Phase.PASS -> writePersonSide(headX, headZ, out)
        else -> { out[0] = 0f; out[1] = 0f }
    }

    /** The heading the body should show: toward where it moves, or toward the person while still and reacting/glancing. */
    private fun faceFor(headX: Float, headZ: Float): Float {
        val towardPerson = atan2(headZ, headX)
        return when (phase) {
            Phase.WAIT, Phase.TURN, Phase.PASS, Phase.STALK_HOLD -> towardPerson
            Phase.REST, Phase.HOME -> if (glanceLeft > 0f) towardPerson else initialHeading
            else -> {
                writeGoal(headX, headZ, sideOut)
                if (hypot(sideOut[0] - x, sideOut[1] - z) < 1e-3f) heading else atan2(sideOut[1] - z, sideOut[0] - x)
            }
        }
    }

    private companion object {
        /** Number of patrol waypoints in a fierce creature's round before returning home. */
        const val PATROL_COUNT = 3

        fun Random.nextFloatIn(lo: Float, hi: Float): Float = lo + nextFloat() * (hi - lo)

        /** Exponential smoothing of an angle the short way, frame-rate independent. */
        fun smoothAngle(from: Float, to: Float, dt: Float): Float {
            val alpha = if (dt <= 0f) 0f else 1f - kotlin.math.exp(-CreatureNumbers.TURN_RATE * dt)
            val twoPi = (2.0 * Math.PI).toFloat()
            var delta = (to - from) % twoPi
            if (delta > Math.PI) delta -= twoPi
            if (delta < -Math.PI) delta += twoPi
            return from + delta * alpha
        }
    }
}
