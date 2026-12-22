package dev.inkweaver.app.content

import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Deterministic spatial mapping from canonical 2D authored strokes to 3D coordinates,
 * retained for the `interaction/` depth-lift math.
 */
object FreeInkSpatialMapping {
    val REFERENCE_EYE_WORLD: Vec3 = ContractToWorldTransform.REFERENCE_EYE_WORLD

    const val ARTWORK_CENTER_Y: Float = 1.62f
    const val ARTWORK_CENTER_Z: Float = -2.25f
    const val ARTWORK_SCALE: Float = 1.95f

    const val LAYER_STEP_Z: Float = 0.075f
    const val MAX_LAYER_HALF_SPAN_Z: Float = 0.26f
    const val STROKE_BOW_Z: Float = 0.10f
    const val BOW_FULL_LENGTH_THRESHOLD: Float = 0.06f

    const val MIN_WORLD_Z: Float = -2.80f
    const val MAX_WORLD_Z: Float = -1.65f

    fun nominalPlanePoint(point: PaperPoint): Vec3 = Vec3(
        x = point.x * ARTWORK_SCALE,
        y = ARTWORK_CENTER_Y + point.y * ARTWORK_SCALE,
        z = ARTWORK_CENTER_Z,
    )

    fun layerOffsetZ(strokeIndex: Int, totalStrokes: Int): Float =
        ((strokeIndex - (totalStrokes - 1) * 0.5f) * LAYER_STEP_Z)
            .coerceIn(-MAX_LAYER_HALF_SPAN_Z, MAX_LAYER_HALF_SPAN_Z)

    fun mapStrokeTo3DSpine(
        stroke: InkStroke,
        strokeIndex: Int,
        totalStrokes: Int,
    ): List<Vec3> {
        val pts = stroke.points
        if (pts.isEmpty()) return emptyList()

        val arcLengths = FloatArray(pts.size)
        var totalLen = 0f
        for (i in 1 until pts.size) {
            totalLen += hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
            arcLengths[i] = totalLen
        }

        val zLayer = layerOffsetZ(strokeIndex, totalStrokes)
        val bowScale = if (totalLen >= BOW_FULL_LENGTH_THRESHOLD) {
            1f
        } else {
            (totalLen / BOW_FULL_LENGTH_THRESHOLD).coerceIn(0f, 1f)
        }
        val eye = REFERENCE_EYE_WORLD
        val denom = ARTWORK_CENTER_Z - eye.z

        return List(pts.size) { i ->
            val p = pts[i]
            val u = if (totalLen > 1e-6f) arcLengths[i] / totalLen else 0.5f
            val x0 = p.x * ARTWORK_SCALE
            val y0 = ARTWORK_CENTER_Y + p.y * ARTWORK_SCALE
            val zBow = STROKE_BOW_Z * bowScale * sin(PI * u).toFloat()
            val z = (ARTWORK_CENTER_Z + zLayer + zBow).coerceIn(MIN_WORLD_Z, MAX_WORLD_Z)
            val s = (z - eye.z) / denom
            Vec3(
                x = eye.x + (x0 - eye.x) * s,
                y = eye.y + (y0 - eye.y) * s,
                z = z,
            )
        }
    }
}
