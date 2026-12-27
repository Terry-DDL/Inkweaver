package dev.inkweaver.app.content

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min

/**
 * Single 2D source sample on the floating paper in metres.
 * Paper coordinates follow Inkweaver's contract: x in [-0.5, 0.5], y up.
 */
@Immutable
data class PaperPoint(
    val x: Float,
    val y: Float,
)

/** Interaction tool for the floating Xuan paper canvas. */
enum class InkToolMode {
    DRAW,
    EDIT,
}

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

/** Closest hit result returned when selecting a stroke in [InkToolMode.EDIT]. */
@Immutable
data class StrokeHit(
    val strokeId: Long,
    val pointIndex: Int,
    val distance: Float,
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
 *   continuous gestures never truncate silently and remain one logical Undo stroke.
 * - Direct 2D local editing moves selected geometry along the user's (x, y) drag plane
 *   with reachable-range clamping so reversals at paper bounds have zero overshoot dead zone.
 * - No-op edits whose final geometry matches the baseline within [EDIT_NOOP_EPSILON]
 *   do not push invisible Undo history entries.
 * - Missed hits, cancellations, Undo, and Reset never trap input state.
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
        const val MAX_UNDO_DEPTH: Int = 50
        // 1 mm paper threshold (<1 px on the sheet): ignores exact & sub-pixel ray reversals.
        const val EDIT_NOOP_EPSILON: Float = 1e-3f

        const val RIGID_EDIT_ARC_THRESHOLD: Float = 0.08f
        const val MIN_EDIT_RADIUS: Float = 0.10f
        const val MAX_EDIT_RADIUS: Float = 0.24f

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

        private fun hasMeaningfulGeometryChange(
            baseline: List<PaperPoint>,
            finalPoints: List<PaperPoint>,
        ): Boolean {
            if (baseline.size != finalPoints.size) return true
            for (i in baseline.indices) {
                if (abs(finalPoints[i].x - baseline[i].x) > EDIT_NOOP_EPSILON ||
                    abs(finalPoints[i].y - baseline[i].y) > EDIT_NOOP_EPSILON
                ) {
                    return true
                }
            }
            return false
        }
    }

    private var nextStrokeId: Long = 1L
    private val undoStack = ArrayDeque<List<InkStroke>>()

    // In-progress edit scratch state (cleared on endEdit / missed hit / reset / mode switch)
    private var editPreState: List<InkStroke>? = null
    private var editStrokeId: Long? = null
    private var editAnchorIndex: Int = 0
    private var editBaselinePoints: List<PaperPoint>? = null
    private var editArcLengths: FloatArray? = null
    private var editTotalArcLength: Float = 0f
    private var editAccumulatedDx: Float = 0f
    private var editAccumulatedDy: Float = 0f
    private var lastSampleNanos: Long = 0L
    private var smoothedSpeed: Float = 0.25f
    private var editMinDx: Float = 0f
    private var editMaxDx: Float = 0f
    private var editMinDy: Float = 0f
    private var editMaxDy: Float = 0f

    var revision by mutableIntStateOf(0)
        private set

    var strokes by mutableStateOf<List<InkStroke>>(emptyList())
        private set

    var activeStroke by mutableStateOf<InkStroke?>(null)
        private set

    private var _mode by mutableStateOf(InkToolMode.DRAW)
    val mode: InkToolMode
        get() = _mode

    var selectedStrokeId by mutableStateOf<Long?>(null)
        private set

    var selectedPointIndex by mutableStateOf<Int?>(null)
        private set

    var isInteracting by mutableStateOf(false)
        private set

    var canUndo by mutableStateOf(false)
        private set

    var statusNote by mutableStateOf("Blank paper")
        private set

    fun captureEntrySnapshot(): FreeInkEntrySnapshot {
        finishAnyActiveInteraction(cancelled = true)
        return FreeInkEntrySnapshot(
            sourceRevision = revision,
            strokes = strokes.toList(),
        )
    }

    fun setMode(newMode: InkToolMode) {
        if (_mode == newMode && !isInteracting) return
        finishAnyActiveInteraction(cancelled = true)
        _mode = newMode
        if (newMode == InkToolMode.DRAW) {
            selectedStrokeId = null
            selectedPointIndex = null
        }
        statusNote = if (newMode == InkToolMode.DRAW) "Draw" else "Edit"
        revision++
    }

    // --- F1: Free Drawing ---

    fun beginStroke(startPoint: PaperPoint, pressure: Float = 0.65f, timeNanos: Long = 0L): Boolean {
        if (!isFinite(startPoint)) return false
        finishAnyActiveInteraction(cancelled = true)
        val clamped = clampToPaper(startPoint)
        val p = pressure.coerceIn(0.15f, 1.0f)
        lastSampleNanos = timeNanos
        smoothedSpeed = 0.12f
        activeStroke = InkStroke(id = nextStrokeId++, points = listOf(clamped), speeds = listOf(0.12f), pressures = listOf(p))
        selectedStrokeId = null
        selectedPointIndex = null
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
        pushUndoState(strokes)
        strokes = strokes + committed
        statusNote = if (cancelled) "Cancelled" else "Drawn"
        revision++
        return committed
    }

    // --- F2: Direct Local 2D Editing ---

    fun findNearestStrokeHit(point: PaperPoint, maxDistancePaper: Float): StrokeHit? {
        if (!isFinite(point) || !maxDistancePaper.isFinite() || maxDistancePaper < 0f) return null
        var bestStrokeId: Long? = null
        var bestPointIndex = 0
        var bestDist = Float.MAX_VALUE

        for (stroke in strokes) {
            val pts = stroke.points
            if (pts.isEmpty()) continue
            if (pts.size == 1) {
                val dist = hypot(point.x - pts[0].x, point.y - pts[0].y)
                if (dist < bestDist) {
                    bestDist = dist
                    bestStrokeId = stroke.id
                    bestPointIndex = 0
                }
                continue
            }

            for (i in 0 until pts.size - 1) {
                val a = pts[i]
                val b = pts[i + 1]
                val abx = b.x - a.x
                val aby = b.y - a.y
                val lenSq = abx * abx + aby * aby
                val t = if (lenSq > 1e-10f) {
                    (((point.x - a.x) * abx + (point.y - a.y) * aby) / lenSq).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val projX = a.x + abx * t
                val projY = a.y + aby * t
                val dist = hypot(point.x - projX, point.y - projY)
                if (dist < bestDist) {
                    bestDist = dist
                    bestStrokeId = stroke.id
                    bestPointIndex = if (t <= 0.5f) i else i + 1
                }
            }
        }

        return if (bestStrokeId != null && bestDist <= maxDistancePaper) {
            StrokeHit(
                strokeId = bestStrokeId,
                pointIndex = bestPointIndex,
                distance = bestDist,
            )
        } else {
            null
        }
    }

    fun beginEdit(strokeId: Long, pointIndex: Int): Boolean {
        finishAnyActiveInteraction(cancelled = true)
        val target = strokes.firstOrNull { it.id == strokeId } ?: return false
        if (target.points.isEmpty()) return false

        val clampedIndex = pointIndex.coerceIn(0, target.points.lastIndex)
        val anchor = target.points[clampedIndex]
        val arcLengths = computeArcLengths(target.points)

        editPreState = strokes
        editStrokeId = strokeId
        editAnchorIndex = clampedIndex
        editBaselinePoints = target.points
        editArcLengths = arcLengths
        editTotalArcLength = arcLengths.last()
        editAccumulatedDx = 0f
        editAccumulatedDy = 0f
        editMinDx = PAPER_MIN_X - anchor.x
        editMaxDx = PAPER_MAX_X - anchor.x
        editMinDy = PAPER_MIN_Y - anchor.y
        editMaxDy = PAPER_MAX_Y - anchor.y

        selectedStrokeId = strokeId
        selectedPointIndex = clampedIndex
        isInteracting = true
        statusNote = "Editing"
        revision++
        return true
    }

    /**
     * Applies an incremental 2D drag step in paper metres (+X right, +Y up).
     * Clamps accumulated delta to the anchor's reachable paper bounds so reversal is immediate.
     */
    fun applyEditStep(deltaX: Float, deltaY: Float) {
        val targetId = editStrokeId ?: return
        val baseline = editBaselinePoints ?: return
        val arcLengths = editArcLengths ?: return
        if (!deltaX.isFinite() || !deltaY.isFinite()) return

        editAccumulatedDx = (editAccumulatedDx + deltaX).coerceIn(editMinDx, editMaxDx)
        editAccumulatedDy = (editAccumulatedDy + deltaY).coerceIn(editMinDy, editMaxDy)

        val anchorArc = arcLengths[editAnchorIndex]
        val rigid = editTotalArcLength < RIGID_EDIT_ARC_THRESHOLD
        val radius = (editTotalArcLength * 0.35f).coerceIn(MIN_EDIT_RADIUS, MAX_EDIT_RADIUS)

        val nextPoints = ArrayList<PaperPoint>(baseline.size)
        for (i in baseline.indices) {
            val weight = if (rigid) {
                1f
            } else {
                val dist = abs(arcLengths[i] - anchorArc)
                val t = min(1f, dist / radius)
                (0.5 * (1.0 + cos(PI * t))).toFloat()
            }
            val base = baseline[i]
            val moved = clampToPaper(
                PaperPoint(
                    x = base.x + editAccumulatedDx * weight,
                    y = base.y + editAccumulatedDy * weight,
                )
            )
            nextPoints.add(moved)
        }

        strokes = strokes.map { stroke ->
            if (stroke.id == targetId) stroke.copy(points = nextPoints) else stroke
        }
        revision++
    }

    /**
     * Retains the bounded edited stroke and records one Undo entry only when the final
     * geometry meaningfully differs from the edit baseline beyond [EDIT_NOOP_EPSILON].
     */
    fun endEdit(cancelled: Boolean = false) {
        val preState = editPreState
        val targetId = editStrokeId
        val baseline = editBaselinePoints
        if (!isInteracting && preState == null) return

        val finalPoints = targetId?.let { id ->
            strokes.firstOrNull { it.id == id }?.points
        }
        val netChanged = baseline != null && finalPoints != null &&
            hasMeaningfulGeometryChange(baseline, finalPoints)

        if (netChanged && preState != null) {
            pushUndoState(preState)
        } else if (baseline != null && targetId != null && finalPoints != null && finalPoints != baseline) {
            // Restore exact baseline coordinates to eliminate tiny reversal float drift.
            strokes = strokes.map { stroke ->
                if (stroke.id == targetId) stroke.copy(points = baseline) else stroke
            }
        }
        clearEditScratch()
        isInteracting = false
        statusNote = if (cancelled) "Cancelled" else if (netChanged) "Edited" else "Unchanged"
        revision++
    }

    fun recordMissedHit() {
        finishAnyActiveInteraction(cancelled = true)
        selectedStrokeId = null
        selectedPointIndex = null
        isInteracting = false
        statusNote = "Missed"
        revision++
    }

    // --- Undo & Reset ---

    fun undo(): Boolean {
        finishAnyActiveInteraction(cancelled = true)
        if (undoStack.isEmpty()) {
            statusNote = "Nothing to undo"
            return false
        }
        val previous = undoStack.removeLast()
        strokes = previous
        canUndo = undoStack.isNotEmpty()
        reconcileSelection()
        statusNote = "Undone"
        revision++
        return true
    }

    fun reset() {
        clearEditScratch()
        activeStroke = null
        strokes = emptyList()
        undoStack.clear()
        canUndo = false
        selectedStrokeId = null
        selectedPointIndex = null
        isInteracting = false
        statusNote = "Cleared"
        revision++
    }

    private fun finishAnyActiveInteraction(cancelled: Boolean) {
        if (activeStroke != null) {
            endStroke(cancelled = cancelled)
        }
        if (editPreState != null) {
            endEdit(cancelled = cancelled)
        }
        isInteracting = false
    }

    private fun clearEditScratch() {
        editPreState = null
        editStrokeId = null
        editAnchorIndex = 0
        editBaselinePoints = null
        editArcLengths = null
        editTotalArcLength = 0f
        editAccumulatedDx = 0f
        editAccumulatedDy = 0f
        editMinDx = 0f
        editMaxDx = 0f
        editMinDy = 0f
        editMaxDy = 0f
    }

    private fun pushUndoState(state: List<InkStroke>) {
        if (undoStack.size >= MAX_UNDO_DEPTH) {
            undoStack.removeFirst()
        }
        undoStack.addLast(state.toList())
        canUndo = undoStack.isNotEmpty()
    }

    private fun reconcileSelection() {
        val selId = selectedStrokeId ?: return
        val match = strokes.firstOrNull { it.id == selId }
        if (match == null || match.points.isEmpty()) {
            selectedStrokeId = null
            selectedPointIndex = null
        } else {
            selectedPointIndex = (selectedPointIndex ?: 0).coerceIn(0, match.points.lastIndex)
        }
    }

    private fun computeArcLengths(points: List<PaperPoint>): FloatArray {
        val lengths = FloatArray(points.size)
        var total = 0f
        for (i in 1 until points.size) {
            total += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
            lengths[i] = total
        }
        return lengths
    }
}

@Composable
fun rememberFreeInkState(): FreeInkState = remember { FreeInkState() }
