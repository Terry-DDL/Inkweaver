package dev.inkweaver.app.content

import dev.inkweaver.app.form.BondWord
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.touch.Feat
import dev.inkweaver.app.touch.LifePlayer
import kotlin.math.hypot

/** A world position visited by the being, in metres relative to its starting spot. */
data class StorySpot(
    val x: Float,
    val y: Float,
    val z: Float,
    val timeSec: Float,
)

/** One touch interaction and what the being answered with. */
data class StoryTouch(
    val timeSec: Float,
    val atX: Float,
    val atZ: Float,
    val personX: Float,
    val personZ: Float,
    val answerAction: LifeAction? = null,
    val answerWord: BondWord? = null,
)

/** What the being visibly showed during the visit, observed from its motion (never a species list). */
enum class StoryShow {
    FLEW,
    LEAPT,
    DIVED,
    RAN,
    COILED,
    SPREAD,
    REARED,
}

/** How the being travelled during the visit, derived from physics and environment rather than animal kinds. */
enum class TravelMode {
    GROUND,
    AIR,
    WATER,
    ROLL,
}

/**
 * Minimal factual record of what actually happened during a visit in the world (IW-208).
 * Everything drawn onto the paper by [StoryStrokes] comes from these facts and the [WorldLayout].
 */
data class StoryLog(
    val path: List<StorySpot>,
    val nearestBeingX: Float = Float.NaN,
    val nearestBeingZ: Float = Float.NaN,
    val nearestPersonX: Float = Float.NaN,
    val nearestPersonZ: Float = Float.NaN,
    val nearestDistance: Float = Float.POSITIVE_INFINITY,
    val nearCount: Int = 0,
    val touches: List<StoryTouch> = emptyList(),
    val shows: List<StoryShow> = emptyList(),
    val travelMode: TravelMode = TravelMode.GROUND,
    val peakTrust: Float = 0f,
    val durationSec: Float = 0f,
    val nearDurationSec: Float = 0f,
) {
    /** True when the person came near the being or touched it at least once. */
    val hadContact: Boolean
        get() = touches.isNotEmpty() || nearCount > 0

    /** True when the person and being spent a sustained stretch close together. */
    val stayedLong: Boolean
        get() = hadContact && (nearDurationSec >= 14f || (durationSec >= 30f && nearDurationSec >= 10f))

    /** True when there is a valid nearest encounter position for placing the tiny person figure. */
    val hasNearestEncounter: Boolean
        get() = hadContact &&
            nearestBeingX.isFinite() && nearestBeingZ.isFinite() &&
            nearestPersonX.isFinite() && nearestPersonZ.isFinite()

    /** Total horizontal distance the being actually moved across [path], in metres. */
    val pathLength: Float
        get() {
            var sum = 0f
            for (i in 1 until path.size) {
                sum += hypot(path[i].x - path[i - 1].x, path[i].z - path[i - 1].z)
            }
            return sum
        }

    /**
     * Stateful observer that watches a [LifePlayer] and its [dev.inkweaver.app.touch.Relationship]
     * during a visit and builds an immutable [StoryLog].
     */
    class Recorder(
        var underwater: Boolean = false,
        private val carry: MotionCarry = MotionCarry.GROUND,
    ) {
        private val spots = ArrayList<StorySpot>(64)
        private val touches = ArrayList<StoryTouch>(8)
        private val shows = LinkedHashSet<StoryShow>()

        private var elapsed = 0f
        private var lastSpotX = Float.NaN
        private var lastSpotY = 0f
        private var lastSpotZ = 0f
        private var lastSpotTime = -10f

        private var nearNow = false
        private var nearCount = 0
        private var nearDurationSec = 0f
        private var nearestDist = Float.POSITIVE_INFINITY
        private var nearestBeingX = Float.NaN
        private var nearestBeingZ = Float.NaN
        private var nearestPersonX = Float.NaN
        private var nearestPersonZ = Float.NaN
        private var peakTrust = 0f

        private var pendingTouchIndex = -1
        private var pendingTouchUntil = -1f
        private var observedCarry = carry
        private var observedCanFly = 0f
        private var observedCanDive = 0f
        private var totalMoved = 0f
        private var startY = Float.NaN

        /**
         * Records one tick after [LifePlayer.advance]. [x], [y], [z] are where the being is seen, and [aloft] says
         * that something else than the player carries it through the air.
         */
        fun sample(
            player: LifePlayer, headX: Float, headZ: Float, dt: Float,
            x: Float = player.posX, y: Float = player.altitude + player.offsetY, z: Float = player.posZ,
            aloft: Boolean = false,
        ) {
            elapsed += dt.coerceAtLeast(0f)
            observedCarry = player.motion.carry
            observedCanFly = maxOf(observedCanFly, player.can.fly)
            observedCanDive = maxOf(observedCanDive, player.can.dive)
            val bx = x
            val by = y
            val bz = z
            if (startY.isNaN()) startY = by

            val horizStep = if (lastSpotX.isNaN()) 0f else hypot(bx - lastSpotX, bz - lastSpotZ)
            val moved = if (lastSpotX.isNaN()) {
                Float.POSITIVE_INFINITY
            } else {
                hypot(horizStep, by - lastSpotY)
            }
            if (spots.isEmpty() || moved >= SPOT_MIN_STEP || elapsed - lastSpotTime >= SPOT_MAX_GAP_SEC) {
                if (spots.isNotEmpty()) totalMoved += horizStep
                spots += StorySpot(bx, by, bz, elapsed)
                lastSpotX = bx
                lastSpotY = by
                lastSpotZ = bz
                lastSpotTime = elapsed
                // A long visit keeps the shape of its way in fewer places, so that the log never grows without end.
                if (spots.size > MAX_SPOTS) for (i in spots.size - 2 downTo 1 step 2) spots.removeAt(i)
            }

            val dist = hypot(headX - bx, headZ - bz)
            val nearThreshold = maxOf(player.nearEdge, 3.2f)
            val isNear = dist <= nearThreshold || player.relation.contact
            if (isNear) {
                nearDurationSec += dt.coerceAtLeast(0f)
            }
            if (isNear && !nearNow) {
                nearCount++
                nearNow = true
            } else if (nearNow && dist > nearThreshold + NEAR_HYSTERESIS && !player.relation.contact) {
                nearNow = false
            }

            if ((isNear || touches.isNotEmpty()) && dist < nearestDist) {
                nearestDist = dist
                nearestBeingX = bx
                nearestBeingZ = bz
                nearestPersonX = headX
                nearestPersonZ = headZ
            }

            val riseAboveStart = by - startY
            val g = player.gesture
            if (aloft || player.flying || player.altitude > 0.45f || player.feat == Feat.FLY || g == LifeAction.FLY ||
                (player.motion.carry == MotionCarry.FLOAT && player.can.fly >= 0.5f && totalMoved > 0.6f)
            ) {
                shows += StoryShow.FLEW
            }
            if (player.diving || player.altitude < -0.15f || (underwater && by - startY < -0.12f) ||
                player.feat == Feat.DIVE || g == LifeAction.DIVE
            ) {
                shows += StoryShow.DIVED
            }
            if (player.hop > 0.16f || player.feat == Feat.LEAP || g == LifeAction.HOP ||
                (player.motion.carry == MotionCarry.GROUND && !player.flying && !aloft && riseAboveStart > 0.18f)
            ) {
                shows += StoryShow.LEAPT
            }
            if (player.galloping || player.feat == Feat.GALLOP) shows += StoryShow.RAN
            if (player.curl > 0.18f || player.feat == Feat.COIL || g == LifeAction.COIL) shows += StoryShow.COILED
            if (player.spread > 0.18f || player.feat == Feat.SPREAD || g == LifeAction.SPREAD) shows += StoryShow.SPREAD
            if (player.rise > 0.18f || player.feat == Feat.REAR || g == LifeAction.REAR) shows += StoryShow.REARED

            peakTrust = maxOf(peakTrust, player.relation.trust)

            // Fill in the being's answer right after a touch if it begins on a following tick.
            if (pendingTouchIndex in touches.indices) {
                val cur = touches[pendingTouchIndex]
                val action = cur.answerAction ?: player.gesture
                val word = cur.answerWord ?: player.relation.word
                if (action != cur.answerAction || word != cur.answerWord) {
                    touches[pendingTouchIndex] = cur.copy(answerAction = action, answerWord = word)
                }
                if (elapsed >= pendingTouchUntil || (action != null && word != null)) {
                    pendingTouchIndex = -1
                }
            }
        }

        /** Records a touch event at the current moment (call right after [LifePlayer.triggerTouch]). */
        fun recordTouch(
            player: LifePlayer, headX: Float, headZ: Float, x: Float = player.posX, z: Float = player.posZ,
        ) {
            val bx = x
            val bz = z
            val dist = hypot(headX - bx, headZ - bz)
            if (dist < nearestDist) {
                nearestDist = dist
                nearestBeingX = bx
                nearestBeingZ = bz
                nearestPersonX = headX
                nearestPersonZ = headZ
            }
            if (touches.size >= MAX_TOUCHES) touches.removeAt(1)
            touches += StoryTouch(
                timeSec = elapsed,
                atX = bx,
                atZ = bz,
                personX = headX,
                personZ = headZ,
                answerAction = player.gesture,
                answerWord = player.relation.word,
            )
            pendingTouchIndex = touches.lastIndex
            pendingTouchUntil = elapsed + 0.6f
        }

        /** Builds the immutable [StoryLog] for this visit. */
        fun build(): StoryLog {
            val mode = when {
                underwater || StoryShow.DIVED in shows -> TravelMode.WATER
                observedCarry == MotionCarry.FLOAT && observedCanDive >= 0.5f && observedCanFly < 0.5f -> TravelMode.WATER
                StoryShow.FLEW in shows || (observedCarry == MotionCarry.FLOAT && observedCanFly >= 0.4f) -> TravelMode.AIR
                observedCarry == MotionCarry.ROLL -> TravelMode.ROLL
                else -> TravelMode.GROUND
            }
            return StoryLog(
                path = spots.toList(),
                nearestBeingX = nearestBeingX,
                nearestBeingZ = nearestBeingZ,
                nearestPersonX = nearestPersonX,
                nearestPersonZ = nearestPersonZ,
                nearestDistance = nearestDist,
                nearCount = nearCount,
                touches = touches.toList(),
                shows = shows.toList(),
                travelMode = mode,
                peakTrust = peakTrust,
                durationSec = elapsed,
                nearDurationSec = nearDurationSec,
            )
        }

        private companion object {
            const val MAX_SPOTS = 96
            const val MAX_TOUCHES = 12
            const val SPOT_MIN_STEP = 0.35f
            const val SPOT_MAX_GAP_SEC = 2.0f
            const val NEAR_HYSTERESIS = 1.0f
        }
    }
}

/** One visit: watches the being from the time it is there, and gives the story's strokes when the person leaves. */
class VisitStory {
    private var recorder: StoryLog.Recorder? = null
    private var world: WorldLayout? = null

    /** The recorder of this visit, for the being that now stands in [world]. */
    fun recorder(world: WorldLayout): StoryLog.Recorder {
        this.world = world
        val under = world.setting == Setting.UNDERWATER
        return (recorder ?: StoryLog.Recorder(under).also { recorder = it }).also { it.underwater = under }
    }

    /**
     * The work of making the lines that join [drawn] on its sheet, to be run off the frame; null when no being was
     * seen. What was seen is taken now, on the caller's thread.
     */
    fun ending(drawn: List<InkStroke>): (() -> List<InkStroke>)? {
        val log = recorder?.build()?.takeIf { it.path.isNotEmpty() && it.durationSec > 0f } ?: return null
        val place = world ?: return null
        return { fineWhereSmall(StoryStrokes.of(drawn, log, place).drop(drawn.size), drawn) }
    }
}

/**
 * Small figures are written with a finer brush than the big drawing, or their strokes run together. Lines that touch
 * are one figure; it is small when it stands less high than a third of the longer side of [drawn].
 */
internal fun fineWhereSmall(lines: List<InkStroke>, drawn: List<InkStroke>): List<InkStroke> {
    val all = drawn.flatMap { it.points }
    if (all.isEmpty()) return lines
    val being = maxOf(all.maxOf { it.x } - all.minOf { it.x }, all.maxOf { it.y } - all.minOf { it.y })
    val boxes = lines.map { line ->
        floatArrayOf(line.points.minOf { it.x }, line.points.minOf { it.y }, line.points.maxOf { it.x }, line.points.maxOf { it.y })
    }
    val figure = IntArray(lines.size) { it }
    fun root(i: Int): Int = if (figure[i] == i) i else root(figure[i]).also { figure[i] = it }
    val near = being * 0.02f
    for (i in boxes.indices) for (j in 0 until i) {
        val a = boxes[i]; val b = boxes[j]
        if (a[0] <= b[2] + near && b[0] <= a[2] + near && a[1] <= b[3] + near && b[1] <= a[3] + near) figure[root(i)] = root(j)
    }
    val high = lines.indices.groupBy { root(it) }.mapValues { (_, of) -> of.maxOf { boxes[it][3] } - of.minOf { boxes[it][1] } }
    return lines.mapIndexed { i, line -> if (high.getValue(root(i)) < being / 3f) line.copy(fine = FINE_BRUSH) else line }
        // A crumb of a fine line is only a dot.
        .filter { it.fine == 1f || length(it) >= being * FINE_LEAST }
        .map { if (it.fine == 1f) it else smoothed(it) }
}

private fun length(line: InkStroke) = (1 until line.points.size).sumOf {
    hypot(line.points[it].x - line.points[it - 1].x, line.points[it].y - line.points[it - 1].y).toDouble()
}.toFloat()

/** The hand's tremble does not show in a fine line: it is evened out, the ends stay. */
private fun smoothed(line: InkStroke): InkStroke {
    var points = line.points
    repeat(3) {
        points = points.mapIndexed { i, p ->
            if (i == 0 || i == points.lastIndex) p
            else PaperPoint((points[i - 1].x + 2f * p.x + points[i + 1].x) / 4f, (points[i - 1].y + 2f * p.y + points[i + 1].y) / 4f)
        }
    }
    return line.copy(points = points)
}

private const val FINE_BRUSH = 0.5f
private const val FINE_LEAST = 0.05f
