package dev.inkweaver.app.touch

/**
 * Every number that shapes how a living creature behaves (IW-30), in one place with a comment, so the feeling can be tuned
 * later without touching the logic in [CreatureBehaviour] or the way in [dev.inkweaver.app.touch.CreaturePath]. Durations
 * are seconds, distances metres, angles radians, speeds metres per second.
 */
object CreatureNumbers {

    // --- resting: now and then it glances at the person --------------------
    /** Shortest gap between two glances while resting. */
    const val GLANCE_GAP_MIN = 3.5f

    /** Longest gap between two glances while resting. */
    const val GLANCE_GAP_MAX = 7.0f

    /** How long one glance toward the person lasts. */
    const val GLANCE_HOLD = 1.3f

    // --- how fast it moves -------------------------------------------------
    /** Normal travel speed across the world. */
    const val SPEED = 1.4f

    /** Travel speed within [NEAR_PERSON] of the head: slower near the person. */
    const val SPEED_NEAR = 0.6f

    /** Turn rate (1/s) for the exponential smoothing of heading, so a change of mind never snaps. */
    const val TURN_RATE = 6f

    /** How close the creature's centre must come to a goal before it counts as reached. */
    const val REACH_EPS = 0.2f

    // --- near the person ---------------------------------------------------
    /** Within this distance of the head the creature slows and keeps off a head-on approach. */
    const val NEAR_PERSON = 2.0f

    /** The creature's surface is never nearer than this to the head; its centre keeps this plus its own radius. */
    const val HEAD_CLEARANCE = 0.8f

    // --- shy: flees aside, looks back, calls, comes home -------------------
    /** Nearest distance a shy creature flees from its home. */
    const val SHY_FLEE_MIN = 2.0f

    /** Farthest distance a shy creature flees from its home. */
    const val SHY_FLEE_MAX = 3.0f

    /** Seconds a shy creature waits aside, looking back and calling, before it returns. */
    const val SHY_WAIT = 2.5f

    // --- friendly: comes to the person, passes alongside, goes home --------
    /** How far to the side of the straight line to the person the friendly pass bends, so it is never frontal. */
    const val FRIENDLY_SIDE = 0.9f

    /** Seconds a friendly creature lingers at the person's side before it goes home. */
    const val FRIENDLY_LINGER = 1.0f

    // --- calm: today's turn, a call, and a quick second touch warms it -----
    /** Seconds a calm creature holds its turn toward the person (reuses TouchNumbers for the turn itself). */
    const val CALM_HOLD = 1.5f

    /** A second touch within this long after a calm touch makes the creature friendly. */
    const val WARM_WINDOW = 2.5f

    // --- fierce: turns, lowers itself, roars, two slow steps, walks round --
    /** Never comes nearer than this distance (m) to the person when stalking. */
    const val FIERCE_MIN_DIST = 3.0f

    /** Distance of each of the two slow steps toward the person. */
    const val FIERCE_STEP_DIST = 0.7f

    /** Total distance covered by the two slow stalking steps toward the person. */
    const val FIERCE_STEPS_TOTAL = FIERCE_STEP_DIST * 2f

    /** Downward crouch offset (m) while stalking and lying in wait. */
    const val FIERCE_CROUCH = -0.18f

    /** Seconds spent crouching and holding the roar before stepping forward. */
    const val FIERCE_HOLD = 0.8f

    /** Radius (m) of the short patrol round around home after stalking. */
    const val FIERCE_PATROL_RADIUS = 1.6f

    /** Slower travel speed (m/s) while taking its two stalking steps. */
    const val FIERCE_SPEED = 0.65f
}
