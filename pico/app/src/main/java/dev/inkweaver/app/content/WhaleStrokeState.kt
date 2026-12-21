package dev.inkweaver.app.content

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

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
 * Immutable snapshot of the editable whale-back stroke exposed for the future
 * geometry adapter (IW-04). Contains 129 source (x, y) pairs at u = i / 128
 * and 129 matching axial pull depths in metres within [0.0, 0.4].
 */
@Immutable
data class PaperStrokeSnapshot(
    val sourcePoints: List<PaperPoint>,
    val depthsMeters: List<Float>,
    val selectedIndex: Int,
    val selectedU: Float,
    val activeDepthMeters: Float,
    val isDragging: Boolean,
)

/**
 * Editable state holder for the single whale-back curve on the floating paper.
 *
 * Uses the whale reference curve and cosine local falloff from tools/verify_whale.py
 * without duplicating lift, projection, or ridge math.
 */
class WhaleStrokeState {
    companion object {
        const val SAMPLE_COUNT: Int = 129
        const val MIN_DEPTH_METERS: Float = 0.0f
        const val MAX_DEPTH_METERS: Float = 0.4f
        const val FALLOFF_HALF_WIDTH: Float = 0.2f
        const val DEFAULT_SELECTED_INDEX: Int = 64

        /** Reference whale-back curve at u = i / 128 for i in 0..128. */
        val referenceSourcePoints: List<PaperPoint> = List(SAMPLE_COUNT) { index ->
            val u = index.toDouble() / (SAMPLE_COUNT - 1).toDouble()
            val x = (u - 0.5).toFloat()
            val y = (0.04 + 0.11 * sin(PI * u) * (1.3 - u)).toFloat()
            PaperPoint(x = x, y = y)
        }

        /** Raised-cosine local falloff matching hump(u, center) in tools/verify_whale.py. */
        fun localFalloff(u: Float, centerU: Float): Float {
            val distance = min(1.0, abs(u - centerU).toDouble() / FALLOFF_HALF_WIDTH.toDouble())
            return (0.5 * (1.0 + cos(PI * distance))).toFloat()
        }

        fun indexToU(index: Int): Float =
            index.coerceIn(0, SAMPLE_COUNT - 1).toFloat() / (SAMPLE_COUNT - 1).toFloat()

        fun uToIndex(u: Float): Int =
            (u.coerceIn(0f, 1f) * (SAMPLE_COUNT - 1)).roundToInt().coerceIn(0, SAMPLE_COUNT - 1)
    }

    /** Immutable 129-point source sequence (x, y) in metres. */
    val sourcePoints: List<PaperPoint> = referenceSourcePoints

    private val depthBacking = FloatArray(SAMPLE_COUNT) { MIN_DEPTH_METERS }
    private var dragBaselineDepths: FloatArray? = null
    private var dragCenterU: Float = indexToU(DEFAULT_SELECTED_INDEX)
    private var activeDragDeltaMeters: Float = 0f
    private var minReachableDeltaMeters: Float = MIN_DEPTH_METERS
    private var maxReachableDeltaMeters: Float = MAX_DEPTH_METERS

    /** Monotonic revision counter to trigger Compose redraws on depth edits. */
    var revision by mutableIntStateOf(0)
        private set

    var selectedIndex by mutableIntStateOf(DEFAULT_SELECTED_INDEX)
        private set

    var selectedU by mutableFloatStateOf(indexToU(DEFAULT_SELECTED_INDEX))
        private set

    var isDragging by mutableStateOf(false)
        private set

    var statusNote by mutableStateOf("Ready")
        private set

    /** Matching 129-element depth sequence in metres, clamped to [0.0, 0.4]. */
    val depthsMeters: List<Float>
        get() = depthBacking.asList()

    val selectedDepthMeters: Float
        get() = depthBacking[selectedIndex]

    val maxDepthMeters: Float
        get() {
            var peak = 0f
            for (d in depthBacking) {
                if (d > peak) peak = d
            }
            return peak
        }

    fun depthAt(index: Int): Float = depthBacking[index.coerceIn(0, SAMPLE_COUNT - 1)]

    fun snapshot(): PaperStrokeSnapshot = PaperStrokeSnapshot(
        sourcePoints = sourcePoints,
        depthsMeters = depthBacking.copyOf().asList(),
        selectedIndex = selectedIndex,
        selectedU = selectedU,
        activeDepthMeters = selectedDepthMeters,
        isDragging = isDragging,
    )

    /** Begins an active drag centered at normalized curve parameter [u] in [0, 1]. */
    fun beginDrag(u: Float) {
        val clampedU = u.coerceIn(0f, 1f)
        selectedIndex = uToIndex(clampedU)
        val snappedU = indexToU(selectedIndex)
        dragCenterU = snappedU
        selectedU = snappedU
        val baseline = depthBacking.copyOf()
        dragBaselineDepths = baseline
        val grabbedBaseDepth = baseline[selectedIndex]
        activeDragDeltaMeters = 0f
        minReachableDeltaMeters = MIN_DEPTH_METERS - grabbedBaseDepth
        maxReachableDeltaMeters = MAX_DEPTH_METERS - grabbedBaseDepth
        isDragging = true
        statusNote = "Shaping"
        revision++
    }

    /**
     * Applies an incremental drag step [stepDeltaMeters] while clamping the accumulated
     * effective delta to the grabbed sample's reachable [MIN_DEPTH_METERS, MAX_DEPTH_METERS]
     * range. This prevents hidden overshoot/undershoot dead zones when reversing direction.
     */
    fun applyDragStep(stepDeltaMeters: Float) {
        if (dragBaselineDepths == null || !stepDeltaMeters.isFinite()) return
        activeDragDeltaMeters = (activeDragDeltaMeters + stepDeltaMeters)
            .coerceIn(minReachableDeltaMeters, maxReachableDeltaMeters)
        applyEffectiveDragDelta(activeDragDeltaMeters)
    }

    /**
     * Applies an absolute relative depth change [deltaDepthMeters] around the grabbed point
     * using the local cosine falloff, clamped to the grabbed sample's reachable range.
     */
    fun updateDrag(deltaDepthMeters: Float) {
        if (dragBaselineDepths == null || !deltaDepthMeters.isFinite()) return
        activeDragDeltaMeters = deltaDepthMeters
            .coerceIn(minReachableDeltaMeters, maxReachableDeltaMeters)
        applyEffectiveDragDelta(activeDragDeltaMeters)
    }

    private fun applyEffectiveDragDelta(effectiveDeltaMeters: Float) {
        val baseline = dragBaselineDepths ?: return
        for (i in 0 until SAMPLE_COUNT) {
            val sampleU = indexToU(i)
            val weight = localFalloff(sampleU, dragCenterU)
            val nextDepth = (baseline[i] + effectiveDeltaMeters * weight)
                .coerceIn(MIN_DEPTH_METERS, MAX_DEPTH_METERS)
            depthBacking[i] = nextDepth
        }
        revision++
    }

    /** Completes or cancels the current drag while retaining bounded depth values. */
    fun endDrag(cancelled: Boolean = false) {
        if (!isDragging && dragBaselineDepths == null) return
        dragBaselineDepths = null
        activeDragDeltaMeters = 0f
        isDragging = false
        statusNote = if (cancelled) "Cancelled" else "Held"
        revision++
    }

    /** Records a missed grab outside the stroke target without trapping input state. */
    fun recordMissedGrab() {
        dragBaselineDepths = null
        activeDragDeltaMeters = 0f
        isDragging = false
        statusNote = "Missed grab"
        revision++
    }

    /** Resets all 129 depth samples to 0.0 m and returns the grip to the center. */
    fun reset() {
        dragBaselineDepths = null
        activeDragDeltaMeters = 0f
        isDragging = false
        for (i in 0 until SAMPLE_COUNT) {
            depthBacking[i] = MIN_DEPTH_METERS
        }
        selectedIndex = DEFAULT_SELECTED_INDEX
        selectedU = indexToU(DEFAULT_SELECTED_INDEX)
        statusNote = "Reset"
        revision++
    }
}

@Composable
fun rememberWhaleStrokeState(): WhaleStrokeState = remember { WhaleStrokeState() }
