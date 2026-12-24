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
)

/**
 * A small, seeded, pure-Kotlin state machine for how a creature behaves over time (IW-30). No SDK, no frame loop: it is
 * advanced with [tick] in fixed or variable time steps, so tests can drive it. The home is the origin; the person stands
 * at the head position fed in each tick. Numbers live in [CreatureNumbers]; the feeling is tuned there, not here.
 *
 * A touch while a reaction already runs is taken only at a settled moment (resting, or home again), so the creature never
 * jumps. [reset] ends everything at once and puts it home, for Return, Reset and the AI's handover.
 */
class CreatureBehaviour(private val temper: Temper, seed: Long) {
    private enum class Phase { REST, FLEE, WAIT, APPROACH, PASS, HOME, TURN }

    private val rng = Random(seed)

    private var phase = Phase.REST
    private var x = 0f
    private var z = 0f
    private var heading = 0f

    /** Seconds spent in the current phase. */
    private var phaseSec = 0f

    /** When resting, seconds until the next glance, and seconds left of the current glance. */
    private var untilGlance = 0f
    private var glanceLeft = 0f

    /** A flee goal, chosen once when a shy creature is touched. */
    private var fleeX = 0f
    private var fleeZ = 0f

    /** The world clock of the last calm touch, to warm a calm creature on a quick second touch. Negative = none. */
    private var lastCalmTouch = -1f

    private var callPending = false

    init {
        untilGlance = rng.nextFloatIn(CreatureNumbers.GLANCE_GAP_MIN, CreatureNumbers.GLANCE_GAP_MAX)
    }

    /** Puts the creature home and still at once. Return, Reset and the AI's handover call this. */
    fun reset() {
        phase = Phase.REST
        x = 0f; z = 0f; heading = 0f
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
            Phase.REST, Phase.HOME -> rest(step)
            Phase.FLEE -> if (reached(fleeX, fleeZ)) { phase = Phase.WAIT; phaseSec = 0f }
            Phase.WAIT -> if (phaseSec >= CreatureNumbers.SHY_WAIT) { phase = Phase.HOME; callAgain().also { call = call || it } }
            Phase.APPROACH -> if (atPersonSide(headX, headZ)) { phase = Phase.PASS; phaseSec = 0f; call = true }
            Phase.PASS -> if (phaseSec >= CreatureNumbers.FRIENDLY_LINGER) { phase = Phase.HOME }
            Phase.TURN -> if (phaseSec >= CreatureNumbers.CALM_HOLD) { phase = Phase.REST }
        }

        val goal = goalFor(headX, headZ)
        return CreatureGoal(goalX = goal.first, goalZ = goal.second, faceHeading = faceFor(headX, headZ), call = call, atHome = isHome())
    }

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

    private fun callAgain(): Boolean = true

    private fun reached(gx: Float, gz: Float): Boolean = hypot(gx - x, gz - z) <= CreatureNumbers.REACH_EPS

    private fun isHome(): Boolean = (phase == Phase.REST || phase == Phase.HOME) && hypot(x, z) <= CreatureNumbers.REACH_EPS

    /** The clamped point beside the person the friendly creature aims for, never closer than the head clearance. */
    private fun personSide(headX: Float, headZ: Float): Pair<Float, Float> {
        val d = hypot(headX, headZ)
        if (d < 1e-3f) return 0f to 0f
        val ux = headX / d; val uz = headZ / d
        // Stop short of the head by the clearance, then step to one side so the pass is never head-on.
        val stop = (d - CreatureNumbers.HEAD_CLEARANCE).coerceAtLeast(0f)
        val sx = -uz * CreatureNumbers.FRIENDLY_SIDE; val sz = ux * CreatureNumbers.FRIENDLY_SIDE
        return ux * stop + sx to uz * stop + sz
    }

    private fun atPersonSide(headX: Float, headZ: Float): Boolean {
        val (px, pz) = personSide(headX, headZ)
        return hypot(px - x, pz - z) <= CreatureNumbers.REACH_EPS
    }

    private fun goalFor(headX: Float, headZ: Float): Pair<Float, Float> = when (phase) {
        Phase.FLEE -> fleeX to fleeZ
        Phase.APPROACH, Phase.PASS -> personSide(headX, headZ)
        else -> 0f to 0f
    }

    /** The heading the body should show: toward where it moves, or toward the person while still and reacting/glancing. */
    private fun faceFor(headX: Float, headZ: Float): Float {
        val towardPerson = atan2(headZ, headX)
        return when (phase) {
            Phase.WAIT, Phase.TURN, Phase.PASS -> towardPerson
            Phase.REST, Phase.HOME -> if (glanceLeft > 0f) towardPerson else heading
            else -> {
                val (gx, gz) = goalFor(headX, headZ)
                if (hypot(gx - x, gz - z) < 1e-3f) heading else atan2(gz - z, gx - x)
            }
        }
    }

    private companion object {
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
