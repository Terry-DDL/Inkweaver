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
            STAND_SHARE + (1f - STAND_SHARE) * k * k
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

/** Where on the sheet a mark covers the least of [strokes]; the first of [places] (in shares of the canvas) wins a tie. */
internal fun freeSpot(strokes: List<InkStroke>, places: List<PaperSpot>): PaperSpot = places.minBy { place ->
    val x = (place.u - 0.5f) * FreeInkState.PAPER_WIDTH
    val y = (0.5f - place.v) * FreeInkState.PAPER_HEIGHT
    strokes.sumOf { stroke -> stroke.points.count { hypot(it.x - x, it.y - y) < MARK_REACH } }
}

private const val MARK_REACH = 0.07f

/** The first seal's mark: low at the right as on a painting, else another corner. */
internal val FIRST_MARK_PLACES = listOf(PaperSpot(0.9f, 0.84f), PaperSpot(0.1f, 0.84f), PaperSpot(0.9f, 0.16f), PaperSpot(0.1f, 0.16f))

/** The second seal's mark: under the story. */
internal val SECOND_MARK_PLACES = listOf(PaperSpot(0.5f, 0.89f), PaperSpot(0.72f, 0.89f), PaperSpot(0.28f, 0.89f), PaperSpot(0.1f, 0.84f))
