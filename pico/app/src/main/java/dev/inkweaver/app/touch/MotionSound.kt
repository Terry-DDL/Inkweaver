package dev.inkweaver.app.touch

import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import dev.inkweaver.app.form.Setting
import kotlin.math.PI
import kotlin.math.abs

/**
 * Sound-producing events emitted strictly by the locomotion motor — never by subject kind or name (IW-40).
 */
enum class MotionSoundKind {
    /** A foot is set down onto the ground. */
    STEP,

    /** The body pushes off and leaves the ground. */
    PUSH,

    /** The body returns to the ground after being airborne. */
    LAND,

    /** A floating or undulating wing/fin/body stroke. */
    STROKE,

    /** A rolling body turns through a segment. */
    ROLL,

    /** A legless body slides along the ground. */
    SLIDE,

    /** Enters, crosses, or exits water. */
    SPLASH,

    /** Stops abruptly against an obstacle or tight turn limit. */
    BUMP,
}

/** One emitted motor sound event with normalized [strength] (`0..1`), [size] (`0..1`), and [speed] (`m/s`). */
data class MotionSoundEvent(
    val kind: MotionSoundKind,
    val strength: Float,
    val size: Float,
    val speed: Float,
)

/**
 * Tracks one subject's motor state and emits rate-limited [MotionSoundEvent]s without allocating in steady state.
 * Many legs (`> 4`) collapse to one soft rhythmic patter instead of firing dozens of simultaneous steps.
 */
class MotionSoundEmitter(
    private val size: Float,
    private val legCount: Int,
    private val motion: MotionParams,
    private val ground: Ground,
    private val setting: Setting?,
) {
    private var prevPhase = 0f
    private var prevAirborne = false
    private var prevRollQuarter = 0
    private var prevSpeed = 0f
    private var stepCooldown = 0f
    private var slideCooldown = 0f
    private var strokeCooldown = 0f
    private var bumpCooldown = 0f
    private var splashCooldown = 0f
    private var hasSteppedOnce = false

    private val isWaterSurface = ground == Ground.WATER && setting != Setting.UNDERWATER
    private val isUnderwater = setting == Setting.UNDERWATER
    private val clampedSize = size.coerceIn(0f, 1f)

    fun reset() {
        prevPhase = 0f
        prevAirborne = false
        prevRollQuarter = 0
        prevSpeed = 0f
        stepCooldown = 0f
        slideCooldown = 0f
        strokeCooldown = 0f
        bumpCooldown = 0f
        splashCooldown = 0f
        hasSteppedOnce = false
    }

    /**
     * Advances timers and emits events through [onEvent] from the latest motor state.
     */
    fun update(
        dt: Float,
        cyclePhase: Float,
        offsetY: Float,
        rollSpinRad: Float,
        speed: Float,
        effSpring: Float,
        onEvent: (MotionSoundEvent) -> Unit,
    ) {
        if (dt <= 0f) return
        stepCooldown = (stepCooldown - dt).coerceAtLeast(0f)
        slideCooldown = (slideCooldown - dt).coerceAtLeast(0f)
        strokeCooldown = (strokeCooldown - dt).coerceAtLeast(0f)
        bumpCooldown = (bumpCooldown - dt).coerceAtLeast(0f)
        splashCooldown = (splashCooldown - dt).coerceAtLeast(0f)

        val moving = speed > MOVE_EPS
        val airborneNow = motion.carry == MotionCarry.GROUND && offsetY > AIR_THRESHOLD
        val speedStrength = (speed / 1.4f).coerceIn(0.25f, 1f)

        // 1. Abrupt stop -> BUMP.
        if (prevSpeed > BUMP_FROM_SPEED && speed < BUMP_TO_SPEED && bumpCooldown <= 0f) {
            onEvent(MotionSoundEvent(MotionSoundKind.BUMP, (prevSpeed / 1.8f).coerceIn(0.3f, 1f), clampedSize, prevSpeed))
            bumpCooldown = BUMP_MIN_GAP_SEC
        }

        // 2. Airborne transitions -> PUSH / LAND (plus SPLASH on surface water).
        if (!prevAirborne && airborneNow) {
            if (isWaterSurface && splashCooldown <= 0f) {
                onEvent(MotionSoundEvent(MotionSoundKind.SPLASH, (0.5f + 0.5f * effSpring).coerceIn(0f, 1f), clampedSize, speed))
                splashCooldown = SPLASH_MIN_GAP_SEC
            } else {
                onEvent(MotionSoundEvent(MotionSoundKind.PUSH, (0.4f + 0.5f * effSpring).coerceIn(0f, 1f), clampedSize, speed))
            }
        } else if (prevAirborne && !airborneNow) {
            if (isWaterSurface && splashCooldown <= 0f) {
                onEvent(MotionSoundEvent(MotionSoundKind.SPLASH, (0.6f + 0.4f * effSpring).coerceIn(0f, 1f), clampedSize, speed))
                splashCooldown = SPLASH_MIN_GAP_SEC
            } else {
                onEvent(MotionSoundEvent(MotionSoundKind.LAND, (0.5f + 0.5f * effSpring).coerceIn(0f, 1f), clampedSize, speed))
            }
        }

        // 3. Carrier-specific periodic contact or stroke events.
        when (motion.carry) {
            MotionCarry.ROLL -> {
                if (moving) {
                    val quarter = (rollSpinRad / (PI.toFloat() * 0.5f)).toInt()
                    if (quarter != prevRollQuarter) {
                        prevRollQuarter = quarter
                        onEvent(MotionSoundEvent(MotionSoundKind.ROLL, speedStrength, clampedSize, speed))
                    }
                }
            }
            MotionCarry.FLOAT -> {
                val crossedHalf = (prevPhase < 0.5f && cyclePhase >= 0.5f) || cyclePhase < prevPhase
                if ((crossedHalf || !hasSteppedOnce) && strokeCooldown <= 0f && (moving || motion.wave > 0.15f)) {
                    hasSteppedOnce = true
                    val str = (0.35f + 0.45f * motion.wave + 0.2f * speedStrength).coerceIn(0.2f, 1f)
                    val kind = if (isUnderwater) MotionSoundKind.STROKE else MotionSoundKind.STROKE
                    onEvent(MotionSoundEvent(kind, str, clampedSize, speed))
                    strokeCooldown = if (moving) STROKE_MOVE_GAP_SEC else STROKE_IDLE_GAP_SEC
                }
            }
            MotionCarry.GROUND -> {
                if (moving && !airborneNow) {
                    if (legCount > 0) {
                        // Many legs collapse into one soft rhythmic patter, never N simultaneous players.
                        val contactsPerCycle = legCount.coerceIn(1, 4)
                        val prevBucket = (prevPhase * contactsPerCycle).toInt()
                        val curBucket = (cyclePhase * contactsPerCycle).toInt()
                        val minGap = if (legCount > 4) MANY_LEGS_STEP_GAP_SEC else STEP_MIN_GAP_SEC
                        if ((curBucket != prevBucket || !hasSteppedOnce) && stepCooldown <= 0f) {
                            hasSteppedOnce = true
                            val kind = if (isWaterSurface) MotionSoundKind.SPLASH else MotionSoundKind.STEP
                            onEvent(MotionSoundEvent(kind, speedStrength, clampedSize, speed))
                            stepCooldown = minGap
                        }
                    } else if (motion.spring < 0.45f && slideCooldown <= 0f) {
                        val kind = if (isWaterSurface) MotionSoundKind.SPLASH else MotionSoundKind.SLIDE
                        onEvent(MotionSoundEvent(kind, (0.35f + 0.45f * motion.wave).coerceIn(0.2f, 0.9f), clampedSize, speed))
                        slideCooldown = SLIDE_MIN_GAP_SEC
                    } else if (motion.spring >= 0.45f && abs(cyclePhase - prevPhase) > 0f && stepCooldown <= 0f && cyclePhase < 0.18f && prevPhase >= 0.8f) {
                        val kind = if (isWaterSurface) MotionSoundKind.SPLASH else MotionSoundKind.PUSH
                        onEvent(MotionSoundEvent(kind, (0.5f + 0.4f * motion.spring).coerceIn(0.3f, 1f), clampedSize, speed))
                        stepCooldown = STEP_MIN_GAP_SEC
                    }
                }
            }
        }

        prevPhase = cyclePhase
        prevAirborne = airborneNow
        prevSpeed = speed
    }

    companion object {
        private const val MOVE_EPS = 0.08f
        private const val AIR_THRESHOLD = 0.10f
        private const val BUMP_FROM_SPEED = 0.55f
        private const val BUMP_TO_SPEED = 0.12f
        const val STEP_MIN_GAP_SEC = 0.16f
        const val MANY_LEGS_STEP_GAP_SEC = 0.14f
        const val SLIDE_MIN_GAP_SEC = 0.34f
        const val STROKE_MOVE_GAP_SEC = 0.36f
        const val STROKE_IDLE_GAP_SEC = 0.90f
        const val BUMP_MIN_GAP_SEC = 0.40f
        const val SPLASH_MIN_GAP_SEC = 0.25f
    }
}
