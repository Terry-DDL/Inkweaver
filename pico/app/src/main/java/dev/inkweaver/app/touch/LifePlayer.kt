package dev.inkweaver.app.touch

import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Pure-Kotlin player for any AI-authored [LifePlan] step list (IW-33).
 *
 * Enforces every safety rule regardless of what the AI wrote:
 * - Surface distance to head >= 0.8 m (and centre >= 3.0 m when `size > 0.7f`).
 * - Never frontal and fast (via [CreaturePath.stepInto]).
 * - Every answer finishes within 12.0 s and ends safely at home `(0, 0)`.
 * - Instant, clean [reset] for Return, Reset, and AI handover.
 */
class LifePlayer(
    private val plan: LifePlan,
    private val radius: Float,
    private val obstacles: List<Obstacle>,
    private val initialHeading: Float = 0f,
) {
    /** Current position, heading, body pose offsets, and one-shot cues (updated in-place each [advance]). */
    var posX = 0f; private set
    var posZ = 0f; private set
    var offsetY = 0f; private set
    var heading = initialHeading; private set
    var pitchRad = 0f; private set
    var rollRad = 0f; private set
    var scaleMul = 1f; private set
    var callNow = false; private set
    var worldFx: LifeAction? = null; private set

    private var activeSteps: List<LifeStep> = emptyList()
    private var stepIdx = -1
    private var stepSec = 0f
    private var answerSec = 0f
    private var returningHome = false
    private var touchCursor = 0
    private var lastTouchEvent: Any? = null
    private var idleWait = 4.0f
    private var targetX = 0f
    private var targetZ = 0f
    private var circleStartAng = 0f
    private var targetPitch = 0f
    private var targetRoll = 0f
    private var targetScale = 1f
    private var targetY = 0f
    private var baseCrouchY = 0f
    private var stepPhase = 0f
    private val clampOut = FloatArray(2)
    private val nextOut = FloatArray(2)

    /** Large creatures (`size > 0.7f`) keep at least 3.0 m from the person; others keep 0.8 m + surface radius. */
    val minHeadDist: Float =
        if (plan.size > LARGE_SIZE) maxOf(CreatureNumbers.FIERCE_MIN_DIST, CreatureNumbers.HEAD_CLEARANCE + radius)
        else CreatureNumbers.HEAD_CLEARANCE + radius

    /** Size shapes feel: heavy things move slower, light things quicker. */
    private val sizeSpeedScale: Float = (1.25f - 0.55f * plan.size).coerceIn(0.65f, 1.25f)

    /** True while at home with no active step list. */
    val atHome: Boolean get() = activeSteps.isEmpty() && !returningHome && hypot(posX, posZ) < CreatureNumbers.REACH_EPS

    /** Forwards each distinct touch event once, cycling through `plan.touch` answers in turn. */
    fun forwardTouch(event: Any?, headX: Float, headZ: Float) {
        if (event == null || event === lastTouchEvent) return
        lastTouchEvent = event
        triggerTouch(headX, headZ)
    }

    /** Starts the next `plan.touch` answer list when settled (never interrupts mid-reaction with a jump). */
    fun triggerTouch(headX: Float, headZ: Float) {
        if (activeSteps.isNotEmpty() || returningHome) return
        if (plan.touch.isEmpty()) return
        val list = plan.touch[touchCursor % plan.touch.size]
        touchCursor++
        startList(list, headX, headZ)
    }

    /** Starts `plan.near` when the person comes close and no reaction is running. */
    fun triggerNear(headX: Float, headZ: Float) {
        if (activeSteps.isNotEmpty() || returningHome || plan.near.isEmpty()) return
        startList(plan.near, headX, headZ)
    }

    /** Ends everything at once and puts the subject cleanly at home (Return, Reset, AI handover). */
    fun reset() {
        posX = 0f; posZ = 0f; offsetY = 0f
        heading = initialHeading
        pitchRad = 0f; rollRad = 0f; scaleMul = 1f
        callNow = false; worldFx = null
        activeSteps = emptyList(); stepIdx = -1; stepSec = 0f; answerSec = 0f; returningHome = false
        lastTouchEvent = null
        targetPitch = 0f; targetRoll = 0f; targetScale = 1f; targetY = 0f; baseCrouchY = 0f
        stepPhase = 0f
    }

    /** Advances by [dtRaw] seconds with person's head at ([headX], [headZ]). Zero per-frame allocations. */
    fun advance(dtRaw: Float, headX: Float, headZ: Float) {
        val dt = dtRaw.coerceIn(0f, 0.05f)
        callNow = false
        worldFx = null
        if (dt <= 0f) return

        // Safety cap: every answer ends within MAX_ANSWER_SEC and heads home cleanly.
        if (activeSteps.isNotEmpty()) {
            answerSec += dt
            if (answerSec >= MAX_ANSWER_SEC) {
                activeSteps = emptyList()
                stepIdx = -1
                returningHome = hypot(posX, posZ) >= CreatureNumbers.REACH_EPS
            }
        }

        // Idle trigger when settled at home.
        if (activeSteps.isEmpty() && !returningHome && plan.idle.isNotEmpty()) {
            idleWait -= dt
            if (idleWait <= 0f) {
                startList(plan.idle, headX, headZ)
                idleWait = 5.0f
            }
        }

        var goalX = posX
        var goalZ = posZ
        var speedCap = CreatureNumbers.SPEED * sizeSpeedScale
        var faceTarget = heading
        var movingAllowed = false

        targetPitch = 0f; targetRoll = 0f; targetScale = 1f; targetY = baseCrouchY

        if (returningHome) {
            goalX = 0f; goalZ = 0f; movingAllowed = true
            faceTarget = if (hypot(posX, posZ) > 1e-3f) atan2(-posZ, -posX) else initialHeading
            if (hypot(posX, posZ) <= CreatureNumbers.REACH_EPS) {
                posX = 0f; posZ = 0f; returningHome = false; baseCrouchY = 0f
            }
        } else if (stepIdx in activeSteps.indices) {
            val s = activeSteps[stepIdx]
            stepSec += dt
            val prog = (stepSec / s.secs.coerceAtLeast(0.2f)).coerceIn(0f, 1f)
            val amt = s.strength.coerceIn(0f, 1f)
            val toward = atan2(headZ - posZ, headX - posX)
            val osc = sin(prog * s.times * 2f * PI.toFloat())
            speedCap = CreatureNumbers.SPEED * s.speed.coerceIn(0.2f, 2.5f) * sizeSpeedScale

            when (s.action) {
                LifeAction.LOOK -> faceTarget = toward
                LifeAction.TURN_AWAY -> faceTarget = atan2(-(headZ - posZ), -(headX - posX))
                LifeAction.COME, LifeAction.PASS_BY, LifeAction.LEAVE, LifeAction.HIDE, LifeAction.HOME -> {
                    goalX = targetX; goalZ = targetZ; movingAllowed = true
                    faceTarget = if (hypot(goalX - posX, goalZ - posZ) > 1e-3f) atan2(goalZ - posZ, goalX - posX) else toward
                }
                LifeAction.CIRCLE -> {
                    val r = s.far.coerceIn(1.2f, 3.0f)
                    val a = circleStartAng + prog * (2f * PI.toFloat())
                    goalX = cos(a) * r; goalZ = sin(a) * r; movingAllowed = true
                    faceTarget = atan2(goalZ - posZ, goalX - posX)
                }
                LifeAction.CROUCH -> { targetY = -0.18f * amt; targetPitch = 0.08f * amt; baseCrouchY = targetY; faceTarget = toward }
                LifeAction.STRETCH -> { targetY = 0.10f * amt; targetScale = 1f + 0.08f * amt; faceTarget = toward }
                LifeAction.HOP -> targetY = abs(sin(prog * s.times * PI.toFloat())) * (0.28f + 0.18f * (1f - plan.size)) * amt
                LifeAction.SHAKE -> targetRoll = osc * 0.16f * amt
                LifeAction.NOD -> targetPitch = osc * 0.22f * amt
                LifeAction.SWAY -> targetRoll = osc * 0.12f * amt
                LifeAction.SPIN -> faceTarget = initialHeading + prog * s.times * 2f * PI.toFloat()
                LifeAction.SWELL -> targetScale = 1f + 0.22f * amt * sin(prog * PI.toFloat())
                LifeAction.SHRINK -> targetScale = (1f - 0.18f * amt * sin(prog * PI.toFloat())).coerceAtLeast(0.7f)
                LifeAction.LIE_DOWN -> { targetY = -0.26f * amt; baseCrouchY = targetY; faceTarget = toward }
                LifeAction.RISE -> { targetY = 0f; baseCrouchY = 0f; faceTarget = toward }
                LifeAction.GLOW, LifeAction.PETALS, LifeAction.INK_RIPPLE, LifeAction.WATER_RING,
                LifeAction.MIST, LifeAction.BUBBLES, LifeAction.SPARKS -> Unit
                LifeAction.CALL, LifeAction.WAIT -> faceTarget = toward
            }

            if (stepSec >= s.secs || (movingAllowed && s.action != LifeAction.CIRCLE && hypot(goalX - posX, goalZ - posZ) <= CreatureNumbers.REACH_EPS)) {
                advanceStep(headX, headZ)
            }
        } else {
            // Settled at home: gently return to resting heading and pose.
            faceTarget = initialHeading
            baseCrouchY = 0f
            targetY = 0f
        }

        val prevX = posX; val prevZ = posZ
        if (movingAllowed) {
            clampMinHead(goalX, goalZ, headX, headZ, clampOut)
            CreaturePath.stepInto(posX, posZ, clampOut[0], clampOut[1], headX, headZ, radius, obstacles, dt, nextOut, speedCap)
            // Enforce large-creature 3 m safety ring strictly.
            clampMinHead(nextOut[0], nextOut[1], headX, headZ, clampOut)
            posX = clampOut[0]; posZ = clampOut[1]
            // Reject any step that would jump more than speedCap * dt + tiny epsilon.
            val jump = hypot(posX - prevX, posZ - prevZ)
            val maxMove = speedCap * dt + 0.02f
            if (jump > maxMove && jump > 1e-4f) {
                posX = prevX + (posX - prevX) / jump * maxMove
                posZ = prevZ + (posZ - prevZ) / jump * maxMove
            }
        }

        val distMoved = hypot(posX - prevX, posZ - prevZ)
        val bob = if (distMoved > 1e-4f) {
            stepPhase += distMoved * 3.3f
            0.04f * (0.6f + 0.6f * (1f - plan.size)) * sin(stepPhase)
        } else 0f

        heading = smoothAngle(heading, faceTarget, dt)
        val poseAlpha = 1f - exp(-POSE_RATE * dt)
        pitchRad += (targetPitch - pitchRad) * poseAlpha
        rollRad += (targetRoll - rollRad) * poseAlpha
        scaleMul += (targetScale - scaleMul) * poseAlpha
        offsetY += ((targetY + bob) - offsetY) * poseAlpha
    }

    private fun startList(list: List<LifeStep>, headX: Float, headZ: Float) {
        if (list.isEmpty()) return
        activeSteps = list
        stepIdx = -1
        answerSec = 0f
        returningHome = false
        advanceStep(headX, headZ)
    }

    private fun advanceStep(headX: Float, headZ: Float) {
        stepIdx++
        stepSec = 0f
        if (stepIdx >= activeSteps.size) {
            activeSteps = emptyList()
            stepIdx = -1
            if (hypot(posX, posZ) >= CreatureNumbers.REACH_EPS) returningHome = true
            return
        }
        val s = activeSteps[stepIdx]
        when (s.action) {
            LifeAction.CALL -> callNow = true
            LifeAction.GLOW, LifeAction.PETALS, LifeAction.INK_RIPPLE, LifeAction.WATER_RING,
            LifeAction.MIST, LifeAction.BUBBLES, LifeAction.SPARKS -> worldFx = s.action
            LifeAction.COME -> {
                val d = hypot(headX, headZ).coerceAtLeast(1e-3f)
                val ux = headX / d; val uz = headZ / d
                val want = maxOf(minHeadDist, s.far.coerceAtLeast(minHeadDist))
                val dist = (d - want).coerceAtLeast(0f)
                clampMinHead(ux * dist, uz * dist, headX, headZ, clampOut)
                targetX = clampOut[0]; targetZ = clampOut[1]
            }
            LifeAction.PASS_BY -> {
                val d = hypot(headX, headZ).coerceAtLeast(1e-3f)
                val ux = headX / d; val uz = headZ / d
                val side = s.far.coerceIn(0.6f, 2.0f)
                val stop = (d - minHeadDist).coerceAtLeast(0f)
                clampMinHead(ux * stop - uz * side, uz * stop + ux * side, headX, headZ, clampOut)
                targetX = clampOut[0]; targetZ = clampOut[1]
            }
            LifeAction.LEAVE -> {
                val away = atan2(-headZ, -headX)
                val r = s.far.coerceIn(1.5f, 4.0f)
                targetX = cos(away) * r; targetZ = sin(away) * r
            }
            LifeAction.HIDE -> {
                val big = obstacles.filter { it.radius >= 1.2f }.minByOrNull { hypot(it.x - posX, it.z - posZ) }
                if (big != null) {
                    val ax = big.x - headX; val az = big.z - headZ
                    val al = hypot(ax, az).coerceAtLeast(1e-3f)
                    targetX = big.x + ax / al * (big.radius + radius + 0.3f)
                    targetZ = big.z + az / al * (big.radius + radius + 0.3f)
                } else {
                    val away = atan2(-headZ, -headX)
                    targetX = cos(away) * 2.5f; targetZ = sin(away) * 2.5f
                }
            }
            LifeAction.CIRCLE -> circleStartAng = atan2(posZ, posX)
            LifeAction.HOME -> { targetX = 0f; targetZ = 0f }
            else -> Unit
        }
    }

    private fun clampMinHead(gx: Float, gz: Float, headX: Float, headZ: Float, out: FloatArray) {
        val d = hypot(gx - headX, gz - headZ)
        if (d >= minHeadDist || d < 1e-4f) { out[0] = gx; out[1] = gz; return }
        val ux = (gx - headX) / d; val uz = (gz - headZ) / d
        out[0] = headX + ux * minHeadDist
        out[1] = headZ + uz * minHeadDist
    }

    private companion object {
        const val LARGE_SIZE = 0.7f
        const val MAX_ANSWER_SEC = 12.0f
        const val POSE_RATE = 7.0f

        fun smoothAngle(from: Float, to: Float, dt: Float): Float {
            val alpha = if (dt <= 0f) 0f else 1f - exp(-CreatureNumbers.TURN_RATE * dt)
            val twoPi = (2.0 * PI).toFloat()
            var delta = (to - from) % twoPi
            if (delta > PI) delta -= twoPi
            if (delta < -PI) delta += twoPi
            return from + delta * alpha
        }
    }
}
