package dev.inkweaver.app.content

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot

/**
 * Single 2D source sample on the floating paper in metres.
 * Paper coordinates follow Inkweaver's contract: x in [-0.5, 0.5], y up.
 */
@Immutable
data class PaperPoint(
    val x: Float,
    val y: Float,
)

/**
 * Single ordered 2D stroke authored on the paper plane in metres.
 * Coordinates follow Inkweaver's paper convention: +X right, +Y up.
 */
@Immutable
data class InkStroke(
    val id: Long,
    val points: List<PaperPoint>,
    /** Normalized drawing speed per point (`0` = slow heavy ink, `1` = fast thin dry brush). */
    val speeds: List<Float> = emptyList(),
    /** Normalized hand/stylus pressure per point (`0..1`). */
    val pressures: List<Float> = emptyList(),
    /** Monotonic release timestamp in nanos (`0L` while active or for synthetic strokes). */
    val releasedAtNanos: Long = 0L,
    /** Below `1` a fine brush writes: that much as wide, tapered at both ends, with no pooled ink. */
    val fine: Float = 1f,
)

/**
 * Immutable snapshot captured when entering the spatial artwork view.
 * Prevents subsequent edits or reset from mutating the entered artwork mid-transition.
 */
@Immutable
data class FreeInkEntrySnapshot(
    val sourceRevision: Int,
    val strokes: List<InkStroke>,
)

/**
 * Canonical 2D free-ink state store (IW-05).
 *
 * Guarantees:
 * - Starts blank with no forced template, grid, whale, or mountain ridge.
 * - Preserves stroke order, relative positions, proportions, dots, and short marks.
 * - Linearly subdivides sparse drag gaps without smoothing away authored shape.
 * - Keeps long uninterrupted strokes bounded to [MAX_POINTS_PER_STROKE] points via
 *   curvature-preserving decimation to [COMPACT_TARGET_POINTS] when exceeded, always
 *   retaining the exact start point, corners/bends, and latest finishing segment so
 *   continuous gestures never truncate silently and remain one logical stroke.
 */
class FreeInkState {
    companion object {
        const val PAPER_MIN_X: Float = -0.50f
        const val PAPER_MAX_X: Float = 0.50f
        const val PAPER_MIN_Y: Float = -0.26f
        const val PAPER_MAX_Y: Float = 0.26f
        const val PAPER_WIDTH: Float = PAPER_MAX_X - PAPER_MIN_X
        const val PAPER_HEIGHT: Float = PAPER_MAX_Y - PAPER_MIN_Y

        const val MIN_SAMPLE_SPACING: Float = 0.006f
        const val MAX_SEGMENT_LENGTH: Float = 0.020f
        const val MAX_POINTS_PER_STROKE: Int = 256
        const val COMPACT_TARGET_POINTS: Int = 192
        fun clampToPaper(point: PaperPoint): PaperPoint = PaperPoint(
            x = point.x.coerceIn(PAPER_MIN_X, PAPER_MAX_X),
            y = point.y.coerceIn(PAPER_MIN_Y, PAPER_MAX_Y),
        )

        fun isFinite(point: PaperPoint): Boolean = point.x.isFinite() && point.y.isFinite()

        /**
         * Curvature-preserving decimation keeping [points] bounded to [targetCount] while
         * always preserving exact endpoints (`first()` and `last()`).
         *
         * Iteratively removes the interior vertex with the smallest importance score
         * (`perpendicularDeviation + 0.03 * chordLength`), thinning collinear segments
         * uniformly before touching corners, arcs, or finishing tails.
         */
        fun compactStrokePoints(points: List<PaperPoint>, targetCount: Int): List<PaperPoint> {
            val idx = compactStrokeIndices(points, targetCount)
            return if (idx.size == points.size) points else idx.map { points[it] }
        }

        /** Returns the surviving vertex indices kept by curvature-preserving decimation so points/speeds/pressures stay aligned. */
        fun compactStrokeIndices(points: List<PaperPoint>, targetCount: Int): IntArray {
            val n = points.size
            if (n <= targetCount || targetCount < 2) return IntArray(n) { it }

            val prev = IntArray(n) { it - 1 }
            val next = IntArray(n) { if (it == n - 1) -1 else it + 1 }
            val alive = BooleanArray(n) { true }
            var remaining = n

            while (remaining > targetCount) {
                var bestIdx = -1
                var bestScore = Float.MAX_VALUE
                var i = next[0]
                while (i != -1 && next[i] != -1) {
                    val p = prev[i]
                    val q = next[i]
                    val a = points[p]
                    val b = points[i]
                    val c = points[q]
                    val chordX = c.x - a.x
                    val chordY = c.y - a.y
                    val chordLen = hypot(chordX, chordY)
                    val perp = if (chordLen > 1e-6f) {
                        abs((b.x - a.x) * chordY - (b.y - a.y) * chordX) / chordLen
                    } else {
                        hypot(b.x - a.x, b.y - a.y)
                    }
                    val score = perp + 0.03f * chordLen
                    if (score < bestScore) {
                        bestScore = score
                        bestIdx = i
                    }
                    i = q
                }
                if (bestIdx == -1) break
                alive[bestIdx] = false
                val p = prev[bestIdx]
                val q = next[bestIdx]
                if (p != -1) next[p] = q
                if (q != -1) prev[q] = p
                remaining--
            }

            val kept = IntArray(remaining)
            var k = 0
            for (idx in 0 until n) {
                if (alive[idx]) kept[k++] = idx
            }
            return kept
        }

    }

    private var nextStrokeId: Long = 1L
    private var lastSampleNanos: Long = 0L
    private var smoothedSpeed: Float = 0.25f
    var revision by mutableIntStateOf(0)
        private set

    var strokes by mutableStateOf<List<InkStroke>>(emptyList())
        private set

    var activeStroke by mutableStateOf<InkStroke?>(null)
        private set

    var isInteracting by mutableStateOf(false)
        private set

    var statusNote by mutableStateOf("Blank paper")
        private set

    /** Copies the committed ink without changing the pen gesture. */
    fun captureEntrySnapshot(): FreeInkEntrySnapshot =
        FreeInkEntrySnapshot(
            sourceRevision = revision,
            strokes = strokes.toList(),
        )

    // --- F1: Free Drawing ---

    fun beginStroke(startPoint: PaperPoint, pressure: Float = 0.65f, timeNanos: Long = 0L): Boolean {
        if (!isFinite(startPoint)) return false
        finishAnyActiveInteraction(cancelled = true)
        val clamped = clampToPaper(startPoint)
        val p = pressure.coerceIn(0.15f, 1.0f)
        lastSampleNanos = timeNanos
        smoothedSpeed = 0.12f
        activeStroke = InkStroke(id = nextStrokeId++, points = listOf(clamped), speeds = listOf(0.12f), pressures = listOf(p))
        isInteracting = true
        statusNote = "Drawing"
        revision++
        return true
    }

    fun appendStrokePoint(point: PaperPoint, pressure: Float = 0.65f, timeNanos: Long = 0L) {
        val current = activeStroke ?: return
        if (!isFinite(point)) return

        val clamped = clampToPaper(point)
        val last = current.points.last()
        val dx = clamped.x - last.x
        val dy = clamped.y - last.y
        val dist = hypot(dx, dy)
        if (dist < MIN_SAMPLE_SPACING) return

        // Map paper metres/sec into normalized speed [0..1] (0 = slow heavy pool, 1 = fast dry stroke).
        val instSpeed = if (timeNanos > 0L && lastSampleNanos > 0L && timeNanos > lastSampleNanos) {
            val dtSec = ((timeNanos - lastSampleNanos) / 1e9f).coerceAtLeast(1e-3f)
            ((dist / dtSec) / 1.45f).coerceIn(0f, 1f)
        } else 0.35f
        smoothedSpeed = smoothedSpeed * 0.62f + instSpeed * 0.38f
        if (timeNanos > 0L) lastSampleNanos = timeNanos
        val clampedP = pressure.coerceIn(0.15f, 1.0f)

        val updated = ArrayList<PaperPoint>(current.points.size + 4)
        updated.addAll(current.points)
        val updatedSpeeds = ArrayList<Float>(current.speeds.size + 4).also { it.addAll(current.speeds) }
        val updatedPressures = ArrayList<Float>(current.pressures.size + 4).also { it.addAll(current.pressures) }

        if (dist > MAX_SEGMENT_LENGTH) {
            val steps = ceil(dist / MAX_SEGMENT_LENGTH).toInt().coerceAtLeast(1)
            for (step in 1..steps) {
                val t = step.toFloat() / steps.toFloat()
                updated.add(
                    clampToPaper(
                        PaperPoint(
                            x = last.x + dx * t,
                            y = last.y + dy * t,
                        )
                    )
                )
                updatedSpeeds.add(smoothedSpeed)
                updatedPressures.add(clampedP)
            }
        } else {
            updated.add(clamped)
            updatedSpeeds.add(smoothedSpeed)
            updatedPressures.add(clampedP)
        }

        val bounded: List<PaperPoint>
        val finalSpeeds: List<Float>
        val finalPressures: List<Float>
        if (updated.size > MAX_POINTS_PER_STROKE) {
            val kept = compactStrokeIndices(updated, COMPACT_TARGET_POINTS)
            bounded = kept.map { updated[it] }
            finalSpeeds = if (updatedSpeeds.size == updated.size) kept.map { updatedSpeeds[it] } else emptyList()
            finalPressures = if (updatedPressures.size == updated.size) kept.map { updatedPressures[it] } else emptyList()
        } else {
            bounded = updated
            finalSpeeds = updatedSpeeds
            finalPressures = updatedPressures
        }
        activeStroke = current.copy(points = bounded, speeds = finalSpeeds, pressures = finalPressures)
        revision++
    }

    /**
     * Finishes the current stroke and commits it to [strokes].
     * Single-point dots and very short marks commit safely; a cancelled single-point tap is discarded.
     */
    fun endStroke(cancelled: Boolean = false, timeNanos: Long = 0L): InkStroke? {
        val current = activeStroke
        if (current == null) {
            if (isInteracting) {
                isInteracting = false
                revision++
            }
            return null
        }

        activeStroke = null
        isInteracting = false

        if (current.points.isEmpty() || (cancelled && current.points.size <= 1)) {
            statusNote = "Cancelled"
            revision++
            return null
        }

        val committed = if (timeNanos > 0L) current.copy(releasedAtNanos = timeNanos) else current
        strokes = strokes + committed
        statusNote = if (cancelled) "Cancelled" else "Drawn"
        revision++
        return committed
    }

    // --- Washing off & Reset ---

    /** Takes the last stroke off the paper; null when there is none. */
    fun washLast(): InkStroke? {
        finishAnyActiveInteraction(cancelled = true)
        val last = strokes.lastOrNull() ?: return null
        strokes = strokes.dropLast(1)
        statusNote = "Washed"
        revision++
        return last
    }

    /** A sheet that was rolled up lies open again with its lines. */
    fun restore(kept: List<InkStroke>) {
        reset()
        strokes = kept
    }

    fun reset() {
        activeStroke = null
        strokes = emptyList()
        isInteracting = false
        statusNote = "Cleared"
        revision++
    }

    /**
     * Commits a stroke whose half-widths are already metres on the sheet.
     * A negative speed marks that half-width; a stroke from the hand never has one.
     */
    internal fun commitMeasured(points: List<PaperPoint>, halves: List<Float>) {
        if (points.isEmpty()) return
        finishAnyActiveInteraction(cancelled = true)
        val clamped = points.map { clampToPaper(it) }
        val widths = List(clamped.size) { -(halves.getOrElse(it) { halves.lastOrNull() ?: 0.004f }.coerceAtLeast(0.0004f)) }
        strokes = strokes + InkStroke(
            id = nextStrokeId++,
            points = clamped,
            speeds = widths,
            pressures = List(clamped.size) { 0.67f },
        )
        statusNote = "Drawn"
        revision++
    }

    private fun finishAnyActiveInteraction(cancelled: Boolean) {
        if (activeStroke != null) {
            endStroke(cancelled = cancelled)
        }
        isInteracting = false
    }
}

@Composable
fun rememberFreeInkState(): FreeInkState = remember { FreeInkState() }
