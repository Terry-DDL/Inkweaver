package dev.inkweaver.app.touch

import kotlin.math.atan2

/**
 * How a touch moves things, as pure functions of the seconds since the touch. Every reaction begins and ends at rest, so
 * the ongoing animation of [dev.inkweaver.app.paint.MoverAnimator] carries on without a jump. The numbers live in
 * [TouchNumbers]; IW-16B shapes the feel by changing them, not this logic.
 */
object TouchReaction {

    /** True while a reaction of [kind] is still running at [sinceSec] after the touch. */
    fun isRunning(kind: TouchKind, sinceSec: Float): Boolean = sinceSec >= 0f && sinceSec < totalSeconds(kind)

    /** How long a reaction of [kind] lasts. A kind that only reports the touch lasts no time. */
    fun totalSeconds(kind: TouchKind): Float = when (kind) {
        TouchKind.CREATURE -> TouchNumbers.CREATURE_TURN + TouchNumbers.CREATURE_HOLD + TouchNumbers.CREATURE_RETURN
        TouchKind.SCHOOL -> TouchNumbers.SCHOOL_SCATTER + TouchNumbers.SCHOOL_APART + TouchNumbers.SCHOOL_GATHER
        TouchKind.SEABED -> TouchNumbers.SEABED_BUBBLES
        TouchKind.SUBJECT, TouchKind.OLD_TREE, TouchKind.GUQIN -> 0f
    }

    /**
     * The extra yaw, in radians, to add to the creature's resting yaw at [sinceSec] after a touch from the person at
     * [personYaw] (the yaw that faces the person). It eases from 0 up to the facing turn, holds, then eases back to 0.
     */
    fun creatureTurn(restingYaw: Float, personYaw: Float, sinceSec: Float): Float {
        val toward = wrap(personYaw - restingYaw)
        val turn = TouchNumbers.CREATURE_TURN
        val hold = TouchNumbers.CREATURE_HOLD
        val back = TouchNumbers.CREATURE_RETURN
        return when {
            sinceSec <= 0f -> 0f
            sinceSec < turn -> toward * TouchNumbers.ease(sinceSec / turn)
            sinceSec < turn + hold -> toward
            sinceSec < turn + hold + back -> toward * (1f - TouchNumbers.ease((sinceSec - turn - hold) / back))
            else -> 0f
        }
    }

    /** The yaw that faces the person standing at the ring centre from a point at ([x], [z]). */
    fun yawToPerson(x: Float, z: Float): Float = atan2(-x, -z)

    /**
     * How far, from 0 to 1, a touched fish is darted out from its place at [sinceSec]. It rises from 0, holds near 1, then
     * eases back to 0, so the school gathers onto its old path. A reaction that has ended gives 0.
     */
    fun schoolDart(sinceSec: Float): Float {
        val out = TouchNumbers.SCHOOL_SCATTER
        val apart = TouchNumbers.SCHOOL_APART
        val gather = TouchNumbers.SCHOOL_GATHER
        return when {
            sinceSec <= 0f -> 0f
            sinceSec < out -> TouchNumbers.ease(sinceSec / out)
            sinceSec < out + apart -> 1f
            sinceSec < out + apart + gather -> 1f - TouchNumbers.ease((sinceSec - out - apart) / gather)
            else -> 0f
        }
    }

    /**
     * The world-space offset (x, y, z) of one darted fish [index] of a school at [sinceSec]. It pushes each fish outward
     * from the school centre ([cx], [cz]) in its own steady direction, so the school opens and closes without a jump.
     */
    fun schoolOffset(index: Int, fx: Float, fz: Float, cx: Float, cz: Float, sinceSec: Float): FloatArray {
        val dart = schoolDart(sinceSec)
        if (dart == 0f) return floatArrayOf(0f, 0f, 0f)
        var dx = fx - cx; var dz = fz - cz
        val len = kotlin.math.hypot(dx, dz)
        if (len < 1e-4f) {
            // A fish at the centre is pushed along a fixed ring angle from its index, so it still parts.
            val a = index * 2.399f
            dx = kotlin.math.cos(a); dz = kotlin.math.sin(a)
        } else {
            dx /= len; dz /= len
        }
        val reach = dart * TouchNumbers.SCHOOL_DART
        return floatArrayOf(dx * reach, 0f, dz * reach)
    }

    /** How high, in metres, touch bubbles have risen from the seabed at [sinceSec], and whether the burst is still seen. */
    fun seabedRise(sinceSec: Float): Float {
        val span = TouchNumbers.SEABED_BUBBLES
        if (sinceSec !in 0f..span) return 0f
        return TouchNumbers.ease(sinceSec / span) * TouchNumbers.SEABED_RISE
    }

    /** Turns an angle into -PI..PI, so the creature turns the short way. */
    private fun wrap(a: Float): Float {
        val twoPi = (2.0 * Math.PI).toFloat()
        var x = a % twoPi
        if (x > Math.PI) x -= twoPi
        if (x < -Math.PI) x += twoPi
        return x
    }
}
