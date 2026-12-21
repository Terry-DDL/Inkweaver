package dev.inkweaver.app.interaction

import dev.inkweaver.app.content.ContractToWorldTransform
import dev.inkweaver.app.content.FreeInkSpatialMapping
import dev.inkweaver.app.content.FreeInkState
import dev.inkweaver.app.content.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min

/**
 * Depth math for one grab on one entered ink stroke. Immutable: the caller owns the current lift.
 *
 * A lift is a signed world-z change in metres at the grabbed sample, positive toward the eye.
 * Nearby samples follow with the falloff of the 2D edit in [FreeInkState.applyEditStep]. Each
 * sample slides along its own ray from [FreeInkSpatialMapping.REFERENCE_EYE_WORLD], so the front
 * silhouette stays fixed.
 *
 * @param baseline spine as drawn when the grab starts, in world metres and sample order.
 * @param anchorIndex grabbed sample, fixed for the whole grab.
 * @throws IllegalArgumentException if [baseline] is empty, nonfinite or outside the scene depth
 * bounds, or if [anchorIndex] is out of range.
 */
class InkDepthGrab(baseline: List<Vec3>, anchorIndex: Int) {
    private val spine = baseline.toList()
    private val weights: FloatArray

    /** Farthest lift away from the eye before an influenced sample leaves the depth bounds. */
    val minLift: Float

    /** Farthest lift toward the eye before an influenced sample leaves the depth bounds. */
    val maxLift: Float

    init {
        require(anchorIndex in spine.indices) { "Anchor $anchorIndex is not in ${spine.size} samples" }
        spine.forEachIndexed { i, p ->
            require(p.x.isFinite() && p.y.isFinite() && p.z in MIN_Z..MAX_Z) {
                "Invalid spine sample at index $i: $p"
            }
        }
        weights = falloffWeights(spine, anchorIndex)

        // The anchor has weight 1, so both limits are always finite.
        var low = Float.NEGATIVE_INFINITY
        var high = Float.POSITIVE_INFINITY
        for (i in spine.indices) {
            if (weights[i] <= 0f) continue
            low = maxOf(low, (MIN_Z - spine[i].z) / weights[i])
            high = minOf(high, (MAX_Z - spine[i].z) / weights[i])
        }
        minLift = low
        maxLift = high
    }

    /** Next lift after a drag [step]. Excess motion is dropped, so reversal responds at once. */
    fun advance(lift: Float, step: Float): Float =
        if (step.isFinite()) clamp(lift + step) else clamp(lift)

    /** World-z offset for each sample at [lift], clamped to the reachable range. */
    fun depthOffsets(lift: Float): List<Float> {
        val reachable = clamp(lift)
        return weights.map { it * reachable }
    }

    /** Spine at [lift], clamped to the reachable range. Unmoved samples keep their exact values. */
    fun positions(lift: Float): List<Vec3> {
        val offsets = depthOffsets(lift)
        return spine.mapIndexed { i, p ->
            val z = (p.z + offsets[i]).coerceIn(MIN_Z, MAX_Z)
            if (z == p.z) p else ContractToWorldTransform.projectFromEyeToZ(EYE, p, z)
        }
    }

    private fun clamp(lift: Float): Float {
        require(lift.isFinite()) { "Nonfinite lift: $lift" }
        return lift.coerceIn(minLift, maxLift)
    }

    private companion object {
        val EYE = FreeInkSpatialMapping.REFERENCE_EYE_WORLD
        const val MIN_Z = FreeInkSpatialMapping.MIN_WORLD_Z
        const val MAX_Z = FreeInkSpatialMapping.MAX_WORLD_Z

        // Same fraction as the inline literal in FreeInkState.applyEditStep.
        const val RADIUS_FRACTION = 0.35f

        /** Weights over paper arc length, measured on the front silhouette so depth has no effect. */
        fun falloffWeights(spine: List<Vec3>, anchorIndex: Int): FloatArray {
            val front = spine.map {
                ContractToWorldTransform.projectFromEyeToZ(EYE, it, FreeInkSpatialMapping.ARTWORK_CENTER_Z)
            }
            val arc = FloatArray(front.size)
            for (i in 1 until front.size) {
                val length = hypot(front[i].x - front[i - 1].x, front[i].y - front[i - 1].y)
                arc[i] = arc[i - 1] + length / FreeInkSpatialMapping.ARTWORK_SCALE
            }
            val total = arc.last()
            if (total < FreeInkState.RIGID_EDIT_ARC_THRESHOLD) return FloatArray(front.size) { 1f }

            val radius = (total * RADIUS_FRACTION)
                .coerceIn(FreeInkState.MIN_EDIT_RADIUS, FreeInkState.MAX_EDIT_RADIUS)
            return FloatArray(front.size) { i ->
                val t = min(1f, abs(arc[i] - arc[anchorIndex]) / radius)
                (0.5 * (1.0 + cos(PI * t))).toFloat()
            }
        }
    }
}
