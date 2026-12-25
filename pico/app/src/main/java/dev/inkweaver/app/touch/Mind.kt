package dev.inkweaver.app.touch

import dev.inkweaver.app.form.LifeTemper
import kotlin.math.exp
import kotlin.random.Random

/** The general things a living body may want to do, whatever was drawn. */
enum class Want { WATCH, COME, FOLLOW, KEEP_AWAY, FLEE, THREATEN, HIDE, PLAY, TRICK, SOAR }

/**
 * The inner side of one living thing: what the person does feeds four values that rise and fade over seconds, and the
 * values choose the next [Want]. The temper numbers say how strongly; a seed keeps runs repeatable.
 */
class Mind(private val temper: LifeTemper, private val seed: Long) {
    var fear = 0f; private set
    var curiosity = 0f; private set
    var anger = 0f; private set
    var play = 0f; private set
    var want = Want.WATCH; private set

    /** Seconds since [want] was chosen. */
    var age = 0f; private set
    private var holdSec = FIRST_LOOK_SEC
    private var rng = Random(seed)

    fun reset() {
        rng = Random(seed)
        fear = 0f; curiosity = 0f; anger = 0f; play = 0f
        want = Want.WATCH; age = 0f; holdSec = FIRST_LOOK_SEC
    }

    /**
     * [distance] to the person, [approach] their speed toward the body in m/s (negative: going away), [stillSec] how long
     * they have stood, [aside] their speed across the line of sight.
     */
    fun feel(dt: Float, distance: Float, approach: Float, stillSec: Float, aside: Float) {
        age += dt
        val rush = (approach - 0.5f).coerceAtLeast(0f)
        val close = ((2.5f - distance) / 2f).coerceIn(0f, 1f)
        val mid = if (distance in 1.5f..SEES) 1f else 0f
        val still = if (stillSec > 1.5f) 1f else 0f
        val leaving = (-approach - 0.2f).coerceIn(0f, 1f)
        fear = fade(fear, temper.fear * 0.25f, dt) + dt * temper.fear * (rush * 1.6f + close * 0.3f)
        curiosity = fade(curiosity, temper.curiosity * 0.4f, dt) + dt * temper.curiosity * (still * mid * 0.25f + leaving * 0.8f)
        anger = fade(anger, temper.anger * 0.25f, dt) + dt * temper.anger * (close * 0.45f + rush * 0.8f)
        play = fade(play, temper.play * 0.35f, dt) + dt * temper.play * (aside.coerceAtMost(1.5f) * 0.6f + still * 0.05f)
        clamp()
    }

    fun touched() {
        fear += temper.fear * 0.6f
        anger += temper.anger * 0.5f
        curiosity += temper.curiosity * 0.25f
        play += temper.play * 0.5f
        clamp()
        holdSec = 0f
    }

    /** Something happened: the next [choose] looks again. */
    fun interrupt() { holdSec = 0f }

    /** Keeps the present want until its time is over, then takes another, never the same one twice running. */
    fun choose(distance: Float, leaving: Boolean, canHide: Boolean, hasTrick: Boolean, soar: Float = 0f): Boolean {
        if (age < holdSec) return false
        var best = Want.WATCH
        var top = -1f
        for (w in Want.entries) {
            if (w == want) continue
            val score = when (w) {
                Want.WATCH -> 0.35f
                Want.COME -> curiosity * (1f - fear) + if (distance > 3f) 0.1f else 0f
                Want.FOLLOW -> if (leaving) curiosity * (1f - fear) * 1.6f else 0f
                Want.KEEP_AWAY -> if (distance < 6f) fear * 0.9f else 0f
                Want.FLEE -> if (distance < 6f) fear * fear * 1.5f else 0f
                Want.THREATEN -> if (distance < 6.5f) anger * 1.1f else 0f
                Want.HIDE -> if (canHide) fear * 0.7f else 0f
                Want.PLAY -> play
                Want.TRICK -> if (hasTrick) 0.3f + play * 0.4f else 0f
                Want.SOAR -> if (distance < 6.5f) soar * (0.2f + play + curiosity * 0.5f) else 0f
            } * (0.6f + rng.nextFloat() * 0.8f)
            if (score > top) { top = score; best = w }
        }
        want = best
        age = 0f
        holdSec = 2.5f + rng.nextFloat() * 2.5f
        return true
    }

    /** A number from this mind's own chance, between [low] and [high]. */
    fun chance(low: Float, high: Float): Float = low + rng.nextFloat() * (high - low)

    private fun fade(v: Float, rest: Float, dt: Float): Float = rest + (v - rest) * exp(-dt / FADE_SEC)

    private fun clamp() {
        fear = fear.coerceIn(0f, 1f); curiosity = curiosity.coerceIn(0f, 1f)
        anger = anger.coerceIn(0f, 1f); play = play.coerceIn(0f, 1f)
    }

    companion object {
        /** A person who stands this near is someone to be curious about. */
        const val SEES = 8.5f
        private const val FADE_SEC = 4f
        private const val FIRST_LOOK_SEC = 1.2f
    }
}
