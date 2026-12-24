package dev.inkweaver.app.touch

/**
 * Every number that shapes how a touch feels, in one place. IW-16B tunes these without touching the logic in
 * [TouchReaction] or [TouchTargets]. Durations are seconds, distances metres, angles radians.
 *
 * The defaults are plain and unpolished on purpose: the owner and IW-16B judge the feel.
 */
object TouchNumbers {

    // --- collider sizes, as a share of a target's reach --------------------
    /** A collider is at least this wide, so a small item is still easy to touch. */
    const val MIN_RADIUS = 0.25f

    /** The subject's collider radius is its reach times this (kept compact so it never swallows school/seabed taps, IW-37). */
    const val SUBJECT_RADIUS_OF_REACH = 0.55f

    /** A school's collider radius is the spread of its fish times this. */
    const val SCHOOL_RADIUS_OF_SPREAD = 1.35f

    /** The seabed is touched through one flat box this many metres to each side of the ring centre, and this thin. */
    const val SEABED_HALF = 16f
    const val SEABED_THIN = 0.05f

    // --- the creature turns toward the person, waits, turns back -----------
    /** Seconds to turn toward the person. */
    const val CREATURE_TURN = 0.9f

    /** Seconds held facing the person. */
    const val CREATURE_HOLD = 1.2f

    /** Seconds to turn back to the resting yaw. */
    const val CREATURE_RETURN = 1.1f

    /** Exponential turn-smoothing rate (1/s) so creature turns stay frame-rate independent across 60/90 Hz. */
    const val CREATURE_TURN_RATE = 10f

    // --- a school darts apart, gathers, goes on ----------------------------
    /** Seconds the fish take to dart apart. */
    const val SCHOOL_SCATTER = 0.5f

    /** Seconds held apart before gathering. */
    const val SCHOOL_APART = 0.4f

    /** Seconds to gather back onto the path. */
    const val SCHOOL_GATHER = 0.9f

    /** How far each fish darts out from its place, in metres. */
    const val SCHOOL_DART = 0.8f

    // --- bubbles rise from the touched place on the seabed -----------------
    /** Seconds a burst of touch bubbles lasts. */
    const val SEABED_BUBBLES = 2.2f

    /** Metres the touch bubbles rise over that time. */
    const val SEABED_RISE = 2.4f

    /** Easing: a smootherstep curve applied to turns and gathers so plain motion still starts and stops softly. */
    fun ease(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * x * (x * (x * 6f - 15f) + 10f)
    }
}
