package dev.inkweaver.app.touch

/**
 * Every number that shapes how a living creature behaves (IW-30), in one place with a comment, so the feeling can be tuned
 * later without touching the logic in the players or the way in [dev.inkweaver.app.touch.CreaturePath]. Durations
 * are seconds, distances metres, angles radians, speeds metres per second.
 */
object CreatureNumbers {

    // --- how fast it moves -------------------------------------------------
    /** Normal travel speed across the world. */
    const val SPEED = 1.4f

    /** Travel speed within [NEAR_PERSON] of the head: slower near the person. */
    const val SPEED_NEAR = 0.6f

    /** How close the creature's centre must come to a goal before it counts as reached. */
    const val REACH_EPS = 0.2f

    // --- near the person ---------------------------------------------------
    /** Within this distance of the head the creature slows and keeps off a head-on approach. */
    const val NEAR_PERSON = 2.0f

    /** The creature's surface is never nearer than this to the head; its centre keeps this plus its own radius. */
    const val HEAD_CLEARANCE = 0.8f

    // --- fierce: turns, lowers itself, roars, two slow steps, walks round --
    /** Never comes nearer than this distance (m) to the person when stalking. */
    const val FIERCE_MIN_DIST = 3.0f

    /** Distance of each of the two slow steps toward the person. */
    const val FIERCE_STEP_DIST = 0.7f
}
