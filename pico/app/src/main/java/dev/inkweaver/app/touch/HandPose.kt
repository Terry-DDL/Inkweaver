package dev.inkweaver.app.touch

import dev.inkweaver.app.form.P3
import kotlin.math.exp
import kotlin.math.sqrt

/** Stage-space metres, +Y up. Joint order follows PICO's 26 named joints. */
internal enum class HandJoint {
    PALM, WRIST,
    THUMB_METACARPAL, THUMB_PROXIMAL, THUMB_DISTAL, THUMB_TIP,
    INDEX_METACARPAL, INDEX_PROXIMAL, INDEX_INTERMEDIATE, INDEX_DISTAL, INDEX_TIP,
    MIDDLE_METACARPAL, MIDDLE_PROXIMAL, MIDDLE_INTERMEDIATE, MIDDLE_DISTAL, MIDDLE_TIP,
    RING_METACARPAL, RING_PROXIMAL, RING_INTERMEDIATE, RING_DISTAL, RING_TIP,
    LITTLE_METACARPAL, LITTLE_PROXIMAL, LITTLE_INTERMEDIATE, LITTLE_DISTAL, LITTLE_TIP,
}

internal enum class HandSide { LEFT, RIGHT }

internal data class HandRay(val origin: P3, val direction: P3)

internal data class Hands(val left: HandPose? = null, val right: HandPose? = null) {
    operator fun get(side: HandSide) = if (side == HandSide.LEFT) left else right
}

internal data class HandPose(
    val side: HandSide,
    val joints: List<P3>,
    val palmNormal: P3,
    val pinch: Boolean = false,
    val palmUp: Boolean = false,
    val fist: Boolean = false,
    val aim: HandRay? = null,
    val tracked: Boolean = true,
) {
    operator fun get(joint: HandJoint) = joints[joint.ordinal]
    val palm get() = this[HandJoint.PALM]
    val pinchPoint get() = mix(this[HandJoint.THUMB_TIP], this[HandJoint.INDEX_TIP], 0.5f)

    companion object {
        /** [distance] is the stage hit distance along the ray. The button has immediate semantics. */
        fun fromPointer(ray: HandRay, distance: Float, pressed: Boolean, side: HandSide = HandSide.RIGHT, turnedUp: Boolean = false): HandPose? {
            if (!ray.origin.finite() || !ray.direction.finite() || !distance.isFinite() || distance < 0f) return null
            val forward = ray.direction.unit() ?: return null
            val horizontal = forward.cross(UP).unit() ?: P3(1f, 0f, 0f)
            // Turned up, the whole hand is rolled half round its own length.
            val roll = if (turnedUp) -1f else 1f
            val across = horizontal * (if (side == HandSide.RIGHT) roll else -roll)
            val normal = horizontal.cross(forward) * roll
            fun at(x: Float, y: Float, z: Float) = across * x + normal * y + forward * z
            val joints = mutableListOf(at(0f, 0f, 0.045f), at(0f, 0f, 0f))
            joints += at(-0.024f, -0.006f, 0.023f)
            joints += at(-0.042f, -0.009f, 0.046f)
            joints += at(-0.048f, -0.018f, 0.068f)
            joints += if (pressed) at(-0.035f, -0.028f, 0.086f) else at(-0.055f, -0.024f, 0.079f)
            for (finger in 0..3) {
                val x = (finger - 1.5f) * 0.019f
                val length = listOf(0.066f, 0.078f, 0.071f, 0.055f)[finger]
                val knuckle = 0.082f - finger * 0.004f
                joints += at(x * 0.64f, 0f, 0.018f)
                joints += at(x, 0f, knuckle)
                if (pressed && finger == 0) {
                    joints += at(x, 0.003f, 0.107f)
                    joints += at(x, -0.013f, 0.106f)
                    joints += at(-0.028f, -0.027f, 0.087f)
                } else {
                    joints += at(x * 1.08f, -length * 0.20f, knuckle + length * 0.48f)
                    joints += at(x * 1.13f, -length * 0.39f, knuckle + length * 0.66f)
                    joints += at(x * 1.16f, -length * 0.59f, knuckle + length * 0.73f)
                }
            }
            val anchor = if (pressed) mix(joints[5], joints[10], 0.5f) else joints[10]
            val offset = ray.origin + forward * distance - anchor
            if (!(anchor + offset).finite()) return null
            val points = joints.map { it + offset }
            val frame = handFrame(side, points) ?: return null
            return HandPose(side, points, frame.normal, pinch = pressed, palmUp = turnedUp, aim = HandRay(ray.origin, forward), tracked = false)
        }
    }
}

internal val FINGER_KNUCKLES = listOf(7, 12, 17, 22)
internal val UP = P3(0f, 1f, 0f)

internal data class HandFrame(val forward: P3, val across: P3, val normal: P3, val width: Float)

internal fun handFrame(side: HandSide, joints: List<P3>): HandFrame? {
    if (joints.size != HandJoint.entries.size || joints.any { !it.finite() }) return null
    val span = joints[22] - joints[7]
    val width = span.length()
    if (!width.isFinite() || width < 0.001f || width > 0.25f) return null
    val across = span * (1f / width)
    val toward = mix(joints[7], joints[22], 0.5f) - joints[1]
    val forward = toward.reject(across).unit() ?: return null
    val normal = forward.cross(across) * if (side == HandSide.RIGHT) 1f else -1f
    return HandFrame(forward, across, normal, width)
}

/** Pure gesture and tracking state. Times are monotonic milliseconds. */
internal class HandPoseFilter(private val side: HandSide) {
    private val pinch = Dwell()
    private val palmUp = Dwell()
    private val fist = Dwell()
    private var pose: HandPose? = null
    private var lastSeen = 0L
    private var missing = true

    fun sample(joints: List<P3>?, nowMs: Long, pinchValue: Float? = null, aim: HandRay? = null): HandPose? {
        val rawFrame = joints?.let { handFrame(side, it) }
        if (joints == null || rawFrame == null) {
            gap()
            return current(nowMs)
        }
        val previous = current(nowMs)
        val dtMs = nowMs - lastSeen
        if (missing) {
            pinch.interrupt()
            palmUp.interrupt()
            fist.interrupt()
        }
        val points = if (previous == null || missing) joints.toList() else {
            val travel = joints.indices.maxOf { (joints[it] - previous.joints[it]).length() } / rawFrame.width
            val timeConstant = mix(75f, 5f, ((travel - 0.018f) / 0.34f).coerceIn(0f, 1f))
            val alpha = 1f - exp(-dtMs.coerceAtLeast(1) / timeConstant)
            joints.mapIndexed { i, point ->
                val old = previous.joints[i]
                if ((point - old).length() < rawFrame.width * 0.009f) old else mix(old, point, alpha)
            }
        }
        val frame = handFrame(side, points) ?: rawFrame
        val closure = FINGER_KNUCKLES.map { knuckle ->
            val boneLength = (knuckle until knuckle + 3).sumOf {
                (points[it + 1] - points[it]).length().toDouble()
            }.toFloat()
            val tipFromBase = points[knuckle + 3] - points[knuckle]
            // Forward reach falls as a finger curls, including when its tip points back into the palm.
            tipFromBase.dot(frame.forward) / boneLength.coerceAtLeast(0.001f)
        }
        val closed = closure.all { it < if (fist.on) 0.57f else 0.38f }
        val open = closure.all { it > if (palmUp.on) 0.60f else 0.76f }
        val up = frame.normal.dot(UP) > if (palmUp.on) 0.56f else 0.73f
        val tipGap = (points[5] - points[10]).length() / frame.width
        // A ready SDK signal can confirm contact through fingertip occlusion. The joint gap still bounds it.
        val sdkContact = pinchValue != null && pinchValue >= (if (pinch.on) 0.66f else 0.88f)
        val touching = tipGap < (if (pinch.on) 0.33f else 0.23f) ||
            (sdkContact && tipGap < (if (pinch.on) 0.46f else 0.37f))
        lastSeen = nowMs
        missing = false
        val fistOn = fist.update(closed, nowMs)
        val pinchOn = pinch.update(touching && !closed, nowMs)
        val palmOn = palmUp.update(open && up && !touching, nowMs)
        return HandPose(side, points, frame.normal, pinchOn, palmOn, fistOn, aim)
            .also { pose = it }
    }

    fun current(nowMs: Long): HandPose? {
        val previous = pose ?: return null
        val age = nowMs - lastSeen
        if (age >= 200L) {
            reset()
            return null
        }
        if (age >= 80L) gap()
        return if (missing) previous.copy(tracked = false, aim = null) else previous
    }

    fun reset() {
        pose = null
        missing = true
        pinch.reset()
        palmUp.reset()
        fist.reset()
    }

    private fun gap() {
        missing = true
        pinch.interrupt()
        palmUp.interrupt()
        fist.interrupt()
    }

    private class Dwell {
        var on = false
            private set
        private var since: Long? = null

        fun update(want: Boolean, nowMs: Long): Boolean {
            if (want == on) {
                since = null
            } else {
                val start = since ?: nowMs.also { since = it }
                if (nowMs - start >= 90L) {
                    on = want
                    since = null
                }
            }
            return on
        }

        fun interrupt() { since = null }

        fun reset() {
            on = false
            interrupt()
        }
    }
}

internal operator fun P3.plus(other: P3) = P3(x + other.x, y + other.y, z + other.z)
internal operator fun P3.minus(other: P3) = P3(x - other.x, y - other.y, z - other.z)
internal operator fun P3.times(scale: Float) = P3(x * scale, y * scale, z * scale)
internal fun P3.dot(other: P3) = x * other.x + y * other.y + z * other.z
internal fun P3.cross(other: P3) = P3(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x)
internal fun P3.length() = sqrt(dot(this))
internal fun P3.unit(): P3? = length().takeIf { it.isFinite() && it > 1e-6f }?.let { this * (1f / it) }
internal fun P3.reject(axis: P3) = this - axis * dot(axis)
internal fun P3.finite() = x.isFinite() && y.isFinite() && z.isFinite()
internal fun mix(a: P3, b: P3, weight: Float) = a + (b - a) * weight
private fun mix(a: Float, b: Float, weight: Float) = a + (b - a) * weight
