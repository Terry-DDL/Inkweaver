package dev.inkweaver.app.touch

import dev.inkweaver.app.form.WorldKind
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sin

/**
 * How a touch moves things, as pure functions of the seconds since the touch. Every reaction begins and ends at rest, so
 * the ongoing animation of [dev.inkweaver.app.paint.MoverAnimator] carries on without a jump. The numbers live in
 * [TouchNumbers]; IW-16B shapes the feel by changing them, not this logic.
 */
object TouchReaction {

    /** The same small rise and fall drives a point highlight and the movement of its sign. */
    fun nearStir(seconds: Float): Float = envelope(seconds, 0.25f, 0.2f, 0.75f)

    /** Local movement around the near placement. All members of one group get the same horizontal offset. */
    fun nearPass(kind: WorldKind, seconds: Float): FloatArray {
        if (!kind.schooling && kind != WorldKind.CRANE) return FloatArray(3)
        val phase = seconds * if (kind.schooling) 0.68f else 0.48f
        return floatArrayOf(0.15f * sin(phase), 0.12f * sin(phase), 0.06f * sin(phase * 2f))
    }

    /** True while a reaction of [kind] is still running at [sinceSec] after the touch. */
    fun isRunning(kind: TouchKind, sinceSec: Float): Boolean = sinceSec >= 0f && sinceSec < totalSeconds(kind)

    /** How long a reaction of [kind] lasts. A kind that only reports the touch lasts no time. */
    fun totalSeconds(kind: TouchKind): Float = when (kind) {
        TouchKind.CREATURE -> TouchNumbers.CREATURE_TURN + TouchNumbers.CREATURE_HOLD + TouchNumbers.CREATURE_RETURN
        TouchKind.SCHOOL -> TouchNumbers.SCHOOL_SCATTER + TouchNumbers.SCHOOL_APART + TouchNumbers.SCHOOL_GATHER
        TouchKind.SEABED -> TouchNumbers.SEABED_BUBBLES
        TouchKind.SUBJECT, TouchKind.OLD_TREE, TouchKind.GUQIN, TouchKind.ITEM, TouchKind.GROUND -> 0f
    }

    /**
     * The yaw, in radians, to add to the creature's current transform at [sinceSec] so its front faces the person. The
     * sculpture sits at the origin, so the front points along world x in the direction [frontX] (+1 or -1) and the person
     * is at ([headX], [headZ]). The turn eases to face the person the short way, holds, then eases back to 0.
     */
    fun creatureTurn(frontX: Float, headX: Float, headZ: Float, sinceSec: Float): Float {
        if (frontX == 0f || hypot(headX, headZ) < 1e-3f) return 0f
        return creatureTurnAngle(atan2(0f, frontX), headX, headZ, sinceSec)
    }

    /** Same as [creatureTurn] for any horizontal [frontAngle] in radians (`atan2(z, x)`). */
    fun creatureTurnAngle(frontAngle: Float, headX: Float, headZ: Float, sinceSec: Float): Float {
        if (hypot(headX, headZ) < 1e-3f) return 0f
        val personAngle = atan2(headZ, headX)
        val toward = wrap(frontAngle - personAngle)
        return toward * envelope(sinceSec, TouchNumbers.CREATURE_TURN, TouchNumbers.CREATURE_HOLD, TouchNumbers.CREATURE_RETURN)
    }

    /**
     * How far, from 0 to 1, a touched fish is darted out from its place at [sinceSec]. It rises from 0, holds near 1, then
     * eases back to 0, so the school gathers onto its old path. A reaction that has ended gives 0.
     */
    fun schoolDart(sinceSec: Float): Float =
        envelope(sinceSec, TouchNumbers.SCHOOL_SCATTER, TouchNumbers.SCHOOL_APART, TouchNumbers.SCHOOL_GATHER)

    /**
     * The steady outward direction (dx, dz, unit length) that fish [index] darts along: away from the school centre, or a
     * fixed ring angle for a fish at the centre. Compute once at the touch; [schoolDart] scales it over time.
     */
    fun dartDirection(index: Int, fx: Float, fz: Float, cx: Float, cz: Float): FloatArray {
        var dx = fx - cx; var dz = fz - cz
        val len = hypot(dx, dz)
        if (len < 1e-4f) {
            val a = index * 2.399f
            return floatArrayOf(kotlin.math.cos(a), kotlin.math.sin(a))
        }
        return floatArrayOf(dx / len, dz / len)
    }

    /** How high, in metres, touch bubbles have risen from the seabed at [sinceSec]. 0 before and after the burst. */
    fun seabedRise(sinceSec: Float): Float {
        val span = TouchNumbers.SEABED_BUBBLES
        if (sinceSec !in 0f..span) return 0f
        return TouchNumbers.ease(sinceSec / span) * TouchNumbers.SEABED_RISE
    }

    /** 0 at the touch, eases up to 1, holds, eases back to 0 over [up] + [hold] + [down] seconds, then stays 0. */
    private fun envelope(sinceSec: Float, up: Float, hold: Float, down: Float): Float = when {
        sinceSec <= 0f -> 0f
        sinceSec < up -> TouchNumbers.ease(sinceSec / up)
        sinceSec < up + hold -> 1f
        sinceSec < up + hold + down -> 1f - TouchNumbers.ease((sinceSec - up - hold) / down)
        else -> 0f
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
