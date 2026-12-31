package dev.inkweaver.app.content

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/** The first seal enters the world, the second ends it. */
internal enum class SealKind { FIRST, SECOND }

/** A seal's mark on the sheet. */
internal data class SealMark(val at: PaperSpot, val kind: SealKind)

/**
 * The moment a seal strikes, and where: [x], [y], [z] in metres in the space the seal stands in (the home for the desk,
 * the stage for the one in the world), and for the first seal the place on the sheet.
 */
internal data class SealStrike(val kind: SealKind, val x: Float, val y: Float, val z: Float, val onPaper: PaperSpot? = null)

/**
 * The course of one press: the seal flies up, stands a moment, strikes and goes back to rest. Also the small lift
 * while it is pointed at, and the rocking of a seal that has nothing to do.
 */
internal class SealPress {
    private var t = -1f
    private var rocking = -1f
    var pointed = false
    /** From `0`, at rest, to `1`, lifted and glowing because it is pointed at. */
    var hover = 0f
        private set

    val pressing: Boolean get() = t >= 0f
    /** Seconds since the seal was touched, below zero while it rests. */
    val pressSec: Float get() = t

    fun press(): Boolean {
        if (pressing) return false
        t = 0f
        rocking = -1f
        return true
    }

    fun rock() {
        if (!pressing) rocking = 0f
    }

    /** True in the one step in which the seal strikes. */
    fun tick(dtSec: Float): Boolean {
        val dt = dtSec.coerceIn(0f, 0.05f)
        hover += ((if (pointed) 1f else 0f) - hover) * (1f - exp(-dt / HOVER_SEC))
        if (rocking >= 0f) {
            rocking += dt
            if (rocking >= ROCK_SEC) rocking = -1f
        }
        if (!pressing) return false
        val before = t
        t += dt
        val struck = before < STRIKE_SEC && t >= STRIKE_SEC
        if (t >= STRIKE_SEC + BACK_SEC) t = -1f
        return struck
    }

    /** How far of the way from rest to where it strikes the seal is. */
    fun share(): Float = when {
        t < 0f -> 0f
        t < RISE_SEC -> STAND_SHARE * smoothstep(0f, RISE_SEC, t)
        t < RISE_SEC + STAND_SEC -> STAND_SHARE
        t < STRIKE_SEC -> {
            val k = (t - RISE_SEC - STAND_SEC) / FALL_SEC
            // Softly down onto the paper.
            STAND_SHARE + (1f - STAND_SHARE) * smoothstep(0f, 1f, k)
        }
        else -> 1f - smoothstep(STRIKE_SEC, STRIKE_SEC + BACK_SEC, t)
    }

    /** Lean to the side while rocking, in degrees. */
    fun rockDeg(): Float =
        if (rocking < 0f) 0f else 9f * sin(rocking / ROCK_SEC * 4f * PI.toFloat()) * (1f - rocking / ROCK_SEC)

    companion object {
        private const val RISE_SEC = 0.2f
        private const val STAND_SEC = 0.14f
        private const val FALL_SEC = 0.1f
        /** From the pinch to the strike: within half a second. */
        const val STRIKE_SEC = RISE_SEC + STAND_SEC + FALL_SEC
        private const val BACK_SEC = 0.35f
        private const val STAND_SHARE = 0.55f
        private const val HOVER_SEC = 0.08f
        private const val ROCK_SEC = 0.5f
        /** How high a pointed seal is lifted. */
        const val LIFT_M = 0.015f
    }
}

/**
 * The crushing of the seal in the world (IW-232, IW-632): cracks of light run through it, and after [CRACK_SECONDS]
 * it bursts. One touch takes it and they run by themselves; under a fist that [gripped] it they run only while it
 * holds, and close again when it opens.
 */
internal class SealCrush {
    /** It has been touched and has not burst yet. */
    var taken = false
        private set
    /** A tracked fist is closed on it now. */
    var gripped = false
    /** Touched or gripped. */
    val held: Boolean get() = taken || gripped
    /** Seconds it has been cracking, run back again when a grip opens. */
    private var t = 0f
    /** Seconds since it burst; below zero it is whole. */
    var burst = -1f
        private set
    /** How far the cracks have run, `0..1`. */
    val cracks: Float get() = if (burst >= 0f) 0f else t / CRACK_SECONDS

    /** True when this touch is the one that takes it: more of them do nothing. */
    fun take(): Boolean {
        if (taken || burst >= 0f) return false
        taken = true
        return true
    }

    /** True in the one step in which it bursts. The cracks wait while the brush is not [brushHome]. */
    fun tick(dtSec: Float, brushHome: Boolean = true): Boolean {
        val dt = dtSec.coerceIn(0f, 0.05f)
        if (burst >= 0f) {
            burst += dt
            return false
        }
        if (!held) t = maxOf(t - dt * 2f, 0f)
        if (!held || !brushHome) return false
        t = minOf(t + dt, CRACK_SECONDS)
        if (t < CRACK_SECONDS) return false
        burst = 0f
        taken = false
        gripped = false
        return true
    }

    fun mend() { t = 0f; burst = -1f; taken = false; gripped = false }

    companion object {
        const val CRACK_SECONDS = 0.6f
        /** How long its dust flies. */
        const val DUST_SECONDS = 2.4f
    }
}

/**
 * Where on the sheet a mark covers nothing of [strokes] and none of the [taken] places: the first of [places] (in
 * shares of the canvas) that is clear, else the clear spot nearest to the first of them, else the least covered of them.
 */
internal fun freeSpot(strokes: List<InkStroke>, places: List<PaperSpot>, taken: List<PaperSpot> = emptyList()): PaperSpot {
    val marks = taken.map { onPaper(it) }
    fun covers(place: PaperSpot): Int {
        val at = onPaper(place)
        return strokes.sumOf { stroke ->
            val p = stroke.points
            if (p.size == 1) (if (hypot(p[0].x - at.x, p[0].y - at.y) < MARK_REACH) 1 else 0)
            else (1 until p.size).count { apart(at, p[it - 1], p[it]) < MARK_REACH }
        } + marks.count { hypot(it.x - at.x, it.y - at.y) < MARK_REACH * 2f }
    }
    val first = places.first()
    return places.firstOrNull { covers(it) == 0 }
        ?: CLEAR_PLACES.sortedBy { hypot(it.u - first.u, it.v - first.v) }.firstOrNull { covers(it) == 0 }
        ?: places.minBy { covers(it) }
}

private fun onPaper(spot: PaperSpot) =
    PaperPoint((spot.u - 0.5f) * FreeInkState.PAPER_WIDTH, (0.5f - spot.v) * FreeInkState.PAPER_HEIGHT)

private fun apart(p: PaperPoint, a: PaperPoint, b: PaperPoint): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / (dx * dx + dy * dy).coerceAtLeast(1e-9f)).coerceIn(0f, 1f)
    return hypot(p.x - a.x - t * dx, p.y - a.y - t * dy)
}

/** All over the sheet, clear of its edge. */
private val CLEAR_PLACES = (0..8).flatMap { i -> (0..6).map { j -> PaperSpot(0.1f + i * 0.1f, 0.15f + j * 0.12f) } }

private const val MARK_REACH = 0.07f

/** The first seal's mark: low at the right as on a painting, else another corner. */
internal val FIRST_MARK_PLACES = listOf(PaperSpot(0.9f, 0.84f), PaperSpot(0.1f, 0.84f), PaperSpot(0.9f, 0.16f), PaperSpot(0.1f, 0.16f))

/** The second seal's mark: under the story. */
internal val SECOND_MARK_PLACES = listOf(PaperSpot(0.5f, 0.89f), PaperSpot(0.72f, 0.89f), PaperSpot(0.28f, 0.89f), PaperSpot(0.1f, 0.84f))
