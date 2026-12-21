package dev.inkweaver.app.content

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deterministic spatial mapping from canonical 2D authored strokes to a restrained
 * 3D ink artwork positioned in front of the stationary viewer.
 *
 * Guarantees:
 * - One canonical stroke list drives both flat 2D rendering and 3D spatial entry.
 * - From [REFERENCE_EYE_WORLD], every 3D spine vertex projects back onto the exact
 *   authored 2D silhouette `(x0, y0)` on the nominal artwork plane `z = ARTWORK_CENTER_Z`.
 * - Upward 2D edits strictly raise `y0` and never alter a stroke's depth layering `z`.
 * - Oblique viewpoints reveal true 3D layering, gentle along-stroke bow, sculpted tube
 *   thickness, and ray-aligned ink-wash depth echoes.
 */
object FreeInkSpatialMapping {
    val REFERENCE_EYE_WORLD: Vec3 = ContractToWorldTransform.REFERENCE_EYE_WORLD

    const val ARTWORK_CENTER_Y: Float = 1.56f
    const val ARTWORK_CENTER_Z: Float = -2.25f
    const val ARTWORK_SCALE: Float = 1.95f

    const val LAYER_STEP_Z: Float = 0.065f
    const val MAX_LAYER_HALF_SPAN_Z: Float = 0.24f
    const val STROKE_BOW_Z: Float = 0.085f
    const val BOW_FULL_LENGTH_THRESHOLD: Float = 0.06f
    const val ECHO_BACK_OFFSET_Z: Float = -0.12f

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

    /**
     * Maps one canonical 2D stroke into world-space 3D spine coordinates whose perspective
     * projection from [REFERENCE_EYE_WORLD] onto `z = ARTWORK_CENTER_Z` matches the authored 2D shape.
     */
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

    /** Computes a trailing ray-aligned point behind [spinePoint] so front silhouette stays locked. */
    fun echoBackPoint(spinePoint: Vec3): Vec3 {
        val eye = REFERENCE_EYE_WORLD
        val zBack = spinePoint.z + ECHO_BACK_OFFSET_Z
        val denom = spinePoint.z - eye.z
        val s = if (abs(denom) > 1e-6f) (zBack - eye.z) / denom else 1f
        return Vec3(
            x = eye.x + (spinePoint.x - eye.x) * s,
            y = eye.y + (spinePoint.y - eye.y) * s,
            z = zBack,
        )
    }
}

/** Pure-Kotlin triangle mesh data ready for PICO Spatial SDK `MeshModel` construction. */
data class BuiltMeshData(
    val positions: List<Vec3>,
    val uvs: List<Pair<Float, Float>>,
    val indices: List<Int>,
    val minBounds: Vec3,
    val maxBounds: Vec3,
)

/**
 * Pure-Kotlin procedural 3D mesh builder for arbitrary user-drawn multi-stroke ink artwork.
 * Supports multi-point strokes (tapered 6-sided elliptical calligraphic tubes with closed end caps)
 * and single-point dots (3D octahedron ink beads) without any subject substitution.
 */
object FreeInkMeshBuilder {
    const val TUBE_SIDES: Int = 6

    private const val MIN_WIDTH_RADIUS: Float = 0.008f
    private const val MAX_WIDTH_RADIUS: Float = 0.022f
    private const val MIN_DEPTH_RADIUS: Float = 0.015f
    private const val MAX_DEPTH_RADIUS: Float = 0.030f
    private const val DOT_XY_RADIUS: Float = 0.020f
    private const val DOT_Z_RADIUS: Float = 0.024f

    fun buildInkStrokesMesh(strokes: List<InkStroke>): BuiltMeshData? {
        if (strokes.isEmpty()) return null

        val positions = ArrayList<Vec3>()
        val uvs = ArrayList<Pair<Float, Float>>()
        val indices = ArrayList<Int>()
        val bounds = BoundsAccumulator()

        val total = strokes.size
        for (strokeIdx in strokes.indices) {
            val stroke = strokes[strokeIdx]
            if (stroke.points.isEmpty()) continue
            val spine = FreeInkSpatialMapping.mapStrokeTo3DSpine(stroke, strokeIdx, total)
            if (spine.isEmpty()) continue

            if (spine.size == 1 || isDegenerateSpine(spine)) {
                appendDotOctahedron(spine[0], positions, uvs, indices, bounds)
            } else {
                appendCalligraphicTube(spine, positions, uvs, indices, bounds)
            }
        }

        if (positions.isEmpty() || indices.isEmpty()) return null
        return BuiltMeshData(
            positions = positions,
            uvs = uvs,
            indices = indices,
            minBounds = bounds.min(),
            maxBounds = bounds.max(),
        )
    }

    /**
     * Builds double-sided translucent ink-wash depth ribbons extending behind each multi-point
     * stroke along rays from [FreeInkSpatialMapping.REFERENCE_EYE_WORLD].
     *
     * UV convention matches PICO `MeshModel` + `TextureResource(Bitmap)`:
     * `v = 1.0f` samples the bitmap top (smoky ink) at the stroke spine,
     * `v = 0.0f` samples the bitmap bottom (transparent mist) at the trailing edge.
     */
    fun buildInkWashEchoMesh(strokes: List<InkStroke>): BuiltMeshData? {
        if (strokes.isEmpty()) return null

        val positions = ArrayList<Vec3>()
        val uvs = ArrayList<Pair<Float, Float>>()
        val indices = ArrayList<Int>()
        val bounds = BoundsAccumulator()

        val total = strokes.size
        for (strokeIdx in strokes.indices) {
            val stroke = strokes[strokeIdx]
            if (stroke.points.size < 2) continue
            val spine = FreeInkSpatialMapping.mapStrokeTo3DSpine(stroke, strokeIdx, total)
            if (spine.size < 2 || isDegenerateSpine(spine)) continue

            val baseVertex = positions.size
            val invSpan = 1f / (spine.size - 1).toFloat()
            for (i in spine.indices) {
                val u = i.toFloat() * invSpan
                val front = spine[i]
                val back = FreeInkSpatialMapping.echoBackPoint(front)

                positions.add(front)
                uvs.add(u to 1.0f)
                bounds.include(front)

                positions.add(back)
                uvs.add(u to 0.0f)
                bounds.include(back)
            }

            for (i in 0 until spine.size - 1) {
                val a0 = baseVertex + i * 2
                val a1 = a0 + 1
                val b0 = a0 + 2
                val b1 = a0 + 3
                indices.add(a0); indices.add(b0); indices.add(a1)
                indices.add(a1); indices.add(b0); indices.add(b1)
            }
        }

        if (positions.isEmpty() || indices.isEmpty()) return null
        return BuiltMeshData(
            positions = positions,
            uvs = uvs,
            indices = indices,
            minBounds = bounds.min(),
            maxBounds = bounds.max(),
        )
    }

    private fun isDegenerateSpine(spine: List<Vec3>): Boolean {
        val first = spine[0]
        for (i in 1 until spine.size) {
            val p = spine[i]
            val dx = p.x - first.x
            val dy = p.y - first.y
            val dz = p.z - first.z
            if (dx * dx + dy * dy + dz * dz > 1e-8f) return false
        }
        return true
    }

    private fun appendDotOctahedron(
        center: Vec3,
        positions: MutableList<Vec3>,
        uvs: MutableList<Pair<Float, Float>>,
        indices: MutableList<Int>,
        bounds: BoundsAccumulator,
    ) {
        val base = positions.size
        val rXY = DOT_XY_RADIUS
        val rZ = DOT_Z_RADIUS
        val verts = listOf(
            Vec3(center.x + rXY, center.y, center.z), // 0: +x
            Vec3(center.x - rXY, center.y, center.z), // 1: -x
            Vec3(center.x, center.y + rXY, center.z), // 2: +y
            Vec3(center.x, center.y - rXY, center.z), // 3: -y
            Vec3(center.x, center.y, center.z + rZ),  // 4: +z
            Vec3(center.x, center.y, center.z - rZ),  // 5: -z
        )
        for (v in verts) {
            positions.add(v)
            uvs.add(0.5f to 0.5f)
            bounds.include(v)
        }
        val tris = intArrayOf(
            4, 0, 2,
            4, 2, 1,
            4, 1, 3,
            4, 3, 0,
            5, 2, 0,
            5, 1, 2,
            5, 3, 1,
            5, 0, 3,
        )
        for (offset in tris) {
            indices.add(base + offset)
        }
    }

    private fun appendCalligraphicTube(
        spine: List<Vec3>,
        positions: MutableList<Vec3>,
        uvs: MutableList<Pair<Float, Float>>,
        indices: MutableList<Int>,
        bounds: BoundsAccumulator,
    ) {
        val n = spine.size
        val baseRingStart = positions.size
        val invSpan = 1f / (n - 1).toFloat()

        // Track last valid tangent for safety on duplicate consecutive vertices.
        var lastTx = 1f
        var lastTy = 0f
        var lastTz = 0f

        for (i in 0 until n) {
            val prev = spine[(i - 1).coerceAtLeast(0)]
            val curr = spine[i]
            val next = spine[(i + 1).coerceAtMost(n - 1)]

            var tx = next.x - prev.x
            var ty = next.y - prev.y
            var tz = next.z - prev.z
            val tLen = sqrt(tx * tx + ty * ty + tz * tz)
            if (tLen > 1e-6f) {
                tx /= tLen
                ty /= tLen
                tz /= tLen
                lastTx = tx
                lastTy = ty
                lastTz = tz
            } else {
                tx = lastTx
                ty = lastTy
                tz = lastTz
            }

            val refX: Float
            val refY: Float
            val refZ: Float
            if (abs(tz) < 0.9f) {
                refX = 0f; refY = 0f; refZ = 1f
            } else {
                refX = 0f; refY = 1f; refZ = 0f
            }

            // side = normalize(tangent x ref)
            var sx = ty * refZ - tz * refY
            var sy = tz * refX - tx * refZ
            var sz = tx * refY - ty * refX
            val sLen = sqrt(sx * sx + sy * sy + sz * sz)
            if (sLen > 1e-6f) {
                sx /= sLen
                sy /= sLen
                sz /= sLen
            } else {
                sx = 1f; sy = 0f; sz = 0f
            }

            // depth = normalize(side x tangent)
            var dx = sy * tz - sz * ty
            var dy = sz * tx - sx * tz
            var dz = sx * ty - sy * tx
            val dLen = sqrt(dx * dx + dy * dy + dz * dz)
            if (dLen > 1e-6f) {
                dx /= dLen
                dy /= dLen
                dz /= dLen
            } else {
                dx = 0f; dy = 0f; dz = 1f
            }

            val u = i.toFloat() * invSpan
            val taper = sin(PI * u).toFloat().coerceIn(0f, 1f)
            val rWidth = MIN_WIDTH_RADIUS + (MAX_WIDTH_RADIUS - MIN_WIDTH_RADIUS) * taper
            val rDepth = MIN_DEPTH_RADIUS + (MAX_DEPTH_RADIUS - MIN_DEPTH_RADIUS) * taper

            for (k in 0 until TUBE_SIDES) {
                val theta = (2.0 * PI * k.toDouble() / TUBE_SIDES.toDouble())
                val c = cos(theta).toFloat() * rWidth
                val s = sin(theta).toFloat() * rDepth
                val v = Vec3(
                    x = curr.x + sx * c + dx * s,
                    y = curr.y + sy * c + dy * s,
                    z = curr.z + sz * c + dz * s,
                )
                positions.add(v)
                uvs.add(u to (k.toFloat() / TUBE_SIDES.toFloat()))
                bounds.include(v)
            }
        }

        // Connect adjacent cross-section rings.
        for (i in 0 until n - 1) {
            val ringA = baseRingStart + i * TUBE_SIDES
            val ringB = baseRingStart + (i + 1) * TUBE_SIDES
            for (k in 0 until TUBE_SIDES) {
                val kNext = (k + 1) % TUBE_SIDES
                val a0 = ringA + k
                val a1 = ringA + kNext
                val b0 = ringB + k
                val b1 = ringB + kNext
                indices.add(a0); indices.add(b0); indices.add(a1)
                indices.add(a1); indices.add(b0); indices.add(b1)
            }
        }

        // Close start cap.
        val startCap = positions.size
        positions.add(spine.first())
        uvs.add(0f to 0.5f)
        bounds.include(spine.first())
        for (k in 0 until TUBE_SIDES) {
            val kNext = (k + 1) % TUBE_SIDES
            indices.add(startCap)
            indices.add(baseRingStart + kNext)
            indices.add(baseRingStart + k)
        }

        // Close end cap.
        val endCap = positions.size
        positions.add(spine.last())
        uvs.add(1f to 0.5f)
        bounds.include(spine.last())
        val lastRing = baseRingStart + (n - 1) * TUBE_SIDES
        for (k in 0 until TUBE_SIDES) {
            val kNext = (k + 1) % TUBE_SIDES
            indices.add(endCap)
            indices.add(lastRing + k)
            indices.add(lastRing + kNext)
        }
    }

    private class BoundsAccumulator {
        private var minX = Float.POSITIVE_INFINITY
        private var minY = Float.POSITIVE_INFINITY
        private var minZ = Float.POSITIVE_INFINITY
        private var maxX = Float.NEGATIVE_INFINITY
        private var maxY = Float.NEGATIVE_INFINITY
        private var maxZ = Float.NEGATIVE_INFINITY

        fun include(p: Vec3) {
            minX = min(minX, p.x)
            minY = min(minY, p.y)
            minZ = min(minZ, p.z)
            maxX = max(maxX, p.x)
            maxY = max(maxY, p.y)
            maxZ = max(maxZ, p.z)
        }

        fun min(): Vec3 = Vec3(minX, minY, minZ)
        fun max(): Vec3 = Vec3(maxX, maxY, maxZ)
    }
}
