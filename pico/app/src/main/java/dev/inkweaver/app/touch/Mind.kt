package dev.inkweaver.app.touch

import dev.inkweaver.app.form.LifeTemper

/** How near the person is, as the body takes it. Nothing but the person moves it on (IW-57). */
enum class Stage { ALONE, NOTICED, NEAR, REACH, LEAVING }

/** What a body shows when someone comes: the strongest of its four temper numbers. */
enum class Character { SHY, BOLD, CURIOUS, PLAYFUL }

/**
 * The inner side of one living thing (IW-57): at rest until the person does something. Coming nearer moves it on stage by
 * stage, going away lets it go. A body that moves of itself never changes the stage, so it cannot answer itself.
 */
class Mind(temper: LifeTemper) {
    val character: Character = listOf(
        Character.CURIOUS to temper.curiosity, Character.SHY to temper.fear,
        Character.BOLD to temper.anger, Character.PLAYFUL to temper.play,
    ).maxByOrNull { it.second }!!.first

    var stage = Stage.ALONE; private set
    /** Seconds in [stage]. */
    var age = 0f; private set
    /** True when the person came fast into this stage. */
    var rushed = false; private set

    fun reset() {
        stage = Stage.ALONE; age = 0f; rushed = false
    }

    /**
     * [distance] to the person, [approach] their speed toward the body in m/s (negative: going away), [walking] their
     * speed over the ground; [jumped]: they are suddenly somewhere else. The three edges are where the stages begin. True when a new stage begins.
     */
    fun feel(dt: Float, distance: Float, approach: Float, walking: Float, reach: Float, near: Float, notice: Float, jumped: Boolean = false): Boolean {
        age += dt
        fun at(d: Float) = when {
            d < reach -> Stage.REACH
            d < near -> Stage.NEAR
            d < notice -> Stage.NOTICED
            else -> Stage.ALONE
        }
        val here = at(distance)
        val outward = at(distance - HYSTERESIS)
        val going = walking > WALKING && approach < -WALKING
        val next = when (stage) {
            Stage.LEAVING -> when {
                (approach > COMING || jumped) && here > Stage.NOTICED -> here
                // Far gone, it has let them go even while they still walk.
                age >= LEAVE_SEC && distance > notice + GONE -> Stage.ALONE
                age >= LEAVE_SEC && !going -> if (here == Stage.ALONE) Stage.ALONE else Stage.NOTICED
                else -> stage
            }
            Stage.ALONE -> here
            else -> when {
                // Only the person's own steps bring them nearer: a body that comes up to them does not answer itself.
                here > stage && (walking > WALKING || jumped) -> here
                // Gone, however they went: a person far off has left.
                outward < stage && (going || distance > notice + GONE) -> Stage.LEAVING
                else -> stage
            }
        }
        if (next == stage) return false
        // Going back to rest is not something that happens to it.
        rushed = next > stage && next != Stage.LEAVING && approach > RUSH
        stage = next
        age = 0f
        return true
    }

    companion object {
        const val HYSTERESIS = 0.5f
        /** Faster than this a person is walking, not swaying. */
        private const val WALKING = 0.2f
        private const val COMING = 0.3f
        /** Metres a second toward the body that startle it. */
        const val RUSH = 1.2f
        const val LEAVE_SEC = 4f
        private const val GONE = 2f
    }
}
