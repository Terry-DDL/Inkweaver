package dev.inkweaver.app.content

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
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
 * - Oblique viewpoints reveal true 3D layering, gentle along-stroke bow, slim calligraphic
 *   sumi tubes, feathered brush-edge ribbons, and ray-aligned ink-wash depth echoes.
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
    const val ECHO_BACK_OFFSET_Z: Float = -0.13f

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
    fun echoBackPoint(spinePoint: Vec3): Vec3 = echoBackPoint(spinePoint, ECHO_BACK_OFFSET_Z)

    /** Ray-aligned trailing point with an explicit depth offset (must be negative to sit behind). */
    fun echoBackPoint(spinePoint: Vec3, depthOffsetZ: Float): Vec3 {
        val eye = REFERENCE_EYE_WORLD
        val zBack = spinePoint.z + depthOffsetZ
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
 * Produces three coordinated geometry layers derived strictly from the canonical stroke list:
 * 1. Core sumi tubes (`buildInkStrokesMesh`) — slim tapered 6-sided elliptical tubes with
 *    seam-free arc-length UVs for `ink_material_sumi.png` (U along stroke, V around tube),
 *    plus faceted ink beads for single-point dots.
 * 2. Feathered brush-edge ribbons (`buildBrushEdgeRibbonMesh`) — view-oriented strips with
 *    tapered ends and arc-length UVs for `ink_material_brush_edge.png` (U=REPEAT, V=CLAMP).
 * 3. Ray-aligned ink-wash depth echoes (`buildInkWashEchoMesh`) — translucent smoky ribbons
 *    extending smoothly behind each stroke to reveal spatial depth from oblique angles.
 */
object FreeInkMeshBuilder {
    const val TUBE_SIDES: Int = 6

    private const val MIN_WIDTH_RADIUS: Float = 0.0034f
    private const val MAX_WIDTH_RADIUS: Float = 0.0096f
    private const val MIN_DEPTH_RADIUS: Float = 0.0060f
    private const val MAX_DEPTH_RADIUS: Float = 0.0145f
    private const val DOT_XY_RADIUS: Float = 0.022f
    private const val DOT_Z_RADIUS: Float = 0.024f
    private const val DOT_EQUATOR_SIDES: Int = 10

    private const val SUMI_U_TILE_METERS: Float = 0.16f
    private const val BRUSH_EDGE_TILE_METERS: Float = 0.19f // ~5.2x mean visible ribbon width
    private const val BRUSH_EDGE_RAY_BIAS_METERS: Float = 0.004f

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
                appendDotInkBead(spine[0], positions, uvs, indices, bounds)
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
     * Builds feathered dry/wet calligraphic edge ribbons sitting immediately behind each
     * multi-point stroke spine for `ink_material_brush_edge.png`.
     *
     * UV layout matches `tools/art/README.md`:
     * - U increases along cumulative 3D arc length (`REPEAT`), ~5.2 visible widths per tile.
     * - V spans `[0, 1]` across the stroke (`CLAMP_TO_EDGE`), dry bristle flank vs. wet rim.
     */
    fun buildBrushEdgeRibbonMesh(strokes: List<InkStroke>): BuiltMeshData? {
        if (strokes.isEmpty()) return null

        val positions = ArrayList<Vec3>()
        val uvs = ArrayList<Pair<Float, Float>>()
        val indices = ArrayList<Int>()
        val bounds = BoundsAccumulator()
        val eye = FreeInkSpatialMapping.REFERENCE_EYE_WORLD

        val total = strokes.size
        for (strokeIdx in strokes.indices) {
            val stroke = strokes[strokeIdx]
            if (stroke.points.size < 2) continue
            val spine = FreeInkSpatialMapping.mapStrokeTo3DSpine(stroke, strokeIdx, total)
            if (spine.size < 2 || isDegenerateSpine(spine)) continue

            val n = spine.size
            val arcLens = computeArcLengths(spine)
            val totalArc = arcLens[n - 1]
            val flipV = (strokeIdx % 2 == 1)
            val baseVertex = positions.size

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
                    tx /= tLen; ty /= tLen; tz /= tLen
                    lastTx = tx; lastTy = ty; lastTz = tz
                } else {
                    tx = lastTx; ty = lastTy; tz = lastTz
                }

                // View vector from reference eye to spine point keeps ribbon face-on at front.
                var vx = curr.x - eye.x
                var vy = curr.y - eye.y
                var vz = curr.z - eye.z
                val vLen = sqrt(vx * vx + vy * vy + vz * vz)
                if (vLen > 1e-6f) {
                    vx /= vLen; vy /= vLen; vz /= vLen
                } else {
                    vx = 0f; vy = 0f; vz = -1f
                }

                // side = normalize(tangent x view)
                var sx = ty * vz - tz * vy
                var sy = tz * vx - tx * vz
                var sz = tx * vy - ty * vx
                val sLen = sqrt(sx * sx + sy * sy + sz * sz)
                if (sLen > 1e-6f) {
                    sx /= sLen; sy /= sLen; sz /= sLen
                } else {
                    sx = 1f; sy = 0f; sz = 0f
                }

                val tNorm = if (totalArc > 1e-6f) arcLens[i] / totalArc else i.toFloat() / (n - 1).toFloat()
                val taper = strokeProfile(i, spine, tNorm)
                val coreW = MIN_WIDTH_RADIUS + (MAX_WIDTH_RADIUS - MIN_WIDTH_RADIUS) * taper
                // Smooth end pinch avoids abrupt cutoffs because brush_edge PNG has no end caps.
                val endFade = sin(PI * tNorm).toFloat().coerceIn(0f, 1f).pow(0.45f)
                val halfW = (coreW * 2.85f).coerceIn(0.012f, 0.032f) * (0.28f + 0.72f * endFade)

                // Slight depth bias behind the opaque core tube prevents z-fighting.
                val cx = curr.x + vx * BRUSH_EDGE_RAY_BIAS_METERS
                val cy = curr.y + vy * BRUSH_EDGE_RAY_BIAS_METERS
                val cz = curr.z + vz * BRUSH_EDGE_RAY_BIAS_METERS

                val p0 = Vec3(cx - sx * halfW, cy - sy * halfW, cz - sz * halfW)
                val p1 = Vec3(cx + sx * halfW, cy + sy * halfW, cz + sz * halfW)
                val u = arcLens[i] / BRUSH_EDGE_TILE_METERS
                val v0 = if (flipV) 1f else 0f
                val v1 = if (flipV) 0f else 1f

                positions.add(p0)
                uvs.add(u to v0)
                bounds.include(p0)

                positions.add(p1)
                uvs.add(u to v1)
                bounds.include(p1)
            }

            for (i in 0 until n - 1) {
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

    /**
     * Builds detached, view-oriented soft ink-wash ribbons sitting behind each multi-point stroke
     * along rays from [FreeInkSpatialMapping.REFERENCE_EYE_WORLD].
     *
     * Unlike a front-to-back depth extrusion, no polygon spans between the front stroke and the
     * trailing wash, preventing ruled straight-edge slabs at corners or curved turning points from
     * lateral viewpoints while preserving eye-ray alignment and oblique parallax.
     */
    fun buildInkWashEchoMesh(strokes: List<InkStroke>): BuiltMeshData? {
        if (strokes.isEmpty()) return null

        val positions = ArrayList<Vec3>()
        val uvs = ArrayList<Pair<Float, Float>>()
        val indices = ArrayList<Int>()
        val bounds = BoundsAccumulator()
        val eye = FreeInkSpatialMapping.REFERENCE_EYE_WORLD

        val total = strokes.size
        for (strokeIdx in strokes.indices) {
            val stroke = strokes[strokeIdx]
            if (stroke.points.size < 2) continue
            val spine = FreeInkSpatialMapping.mapStrokeTo3DSpine(stroke, strokeIdx, total)
            if (spine.size < 2 || isDegenerateSpine(spine)) continue

            val n = spine.size
            val arcLens = computeArcLengths(spine)
            val totalArc = arcLens[n - 1]
            val backSpine = List(n) { i ->
                val tNorm = if (totalArc > 1e-6f) arcLens[i] / totalArc else i.toFloat() / (n - 1).toFloat()
                val depthFactor = 0.60f + 0.40f * sin(PI * tNorm).toFloat().coerceIn(0f, 1f)
                FreeInkSpatialMapping.echoBackPoint(
                    spine[i],
                    FreeInkSpatialMapping.ECHO_BACK_OFFSET_Z * depthFactor,
                )
            }

            val baseVertex = positions.size
            var lastTx = 1f
            var lastTy = 0f
            var lastTz = 0f

            for (i in 0 until n) {
                val prev = backSpine[(i - 1).coerceAtLeast(0)]
                val curr = backSpine[i]
                val next = backSpine[(i + 1).coerceAtMost(n - 1)]

                var tx = next.x - prev.x
                var ty = next.y - prev.y
                var tz = next.z - prev.z
                val tLen = sqrt(tx * tx + ty * ty + tz * tz)
                if (tLen > 1e-6f) {
                    tx /= tLen; ty /= tLen; tz /= tLen
                    lastTx = tx; lastTy = ty; lastTz = tz
                } else {
                    tx = lastTx; ty = lastTy; tz = lastTz
                }

                var vx = curr.x - eye.x
                var vy = curr.y - eye.y
                var vz = curr.z - eye.z
                val vLen = sqrt(vx * vx + vy * vy + vz * vz)
                if (vLen > 1e-6f) {
                    vx /= vLen; vy /= vLen; vz /= vLen
                } else {
                    vx = 0f; vy = 0f; vz = -1f
                }

                // side = normalize(tangent x viewDir) keeps the trailing wash broadside to the viewer.
                var sx = ty * vz - tz * vy
                var sy = tz * vx - tx * vz
                var sz = tx * vy - ty * vx
                val sLen = sqrt(sx * sx + sy * sy + sz * sz)
                if (sLen > 1e-6f) {
                    sx /= sLen; sy /= sLen; sz /= sLen
                } else {
                    sx = 1f; sy = 0f; sz = 0f
                }

                val tNorm = if (totalArc > 1e-6f) arcLens[i] / totalArc else i.toFloat() / (n - 1).toFloat()
                val taper = strokeProfile(i, backSpine, tNorm)
                val coreW = MIN_WIDTH_RADIUS + (MAX_WIDTH_RADIUS - MIN_WIDTH_RADIUS) * taper
                val endFade = sin(PI * tNorm).toFloat().coerceIn(0f, 1f).pow(0.45f)
                val halfW = (coreW * 2.15f).coerceIn(0.011f, 0.022f) * (0.30f + 0.70f * endFade)

                val p0 = Vec3(curr.x - sx * halfW, curr.y - sy * halfW, curr.z - sz * halfW)
                val p1 = Vec3(curr.x + sx * halfW, curr.y + sy * halfW, curr.z + sz * halfW)

                positions.add(p0)
                uvs.add(tNorm to 0.0f)
                bounds.include(p0)

                positions.add(p1)
                uvs.add(tNorm to 1.0f)
                bounds.include(p1)
            }

            for (i in 0 until n - 1) {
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

    private fun computeArcLengths(spine: List<Vec3>): FloatArray {
        val out = FloatArray(spine.size)
        var acc = 0f
        for (i in 1 until spine.size) {
            val a = spine[i - 1]
            val b = spine[i]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val dz = b.z - a.z
            acc += sqrt(dx * dx + dy * dy + dz * dz)
            out[i] = acc
        }
        return out
    }

    /** Restrained calligraphic width profile: tapered tips and slightly crisper corners. */
    private fun strokeProfile(i: Int, spine: List<Vec3>, tNorm: Float): Float {
        val swell = sin(PI * tNorm).toFloat().coerceIn(0f, 1f).pow(0.65f)
        if (i <= 0 || i >= spine.lastIndex) return swell * 0.5f

        val p = spine[i - 1]
        val c = spine[i]
        val n = spine[i + 1]
        val ax = c.x - p.x; val ay = c.y - p.y; val az = c.z - p.z
        val bx = n.x - c.x; val by = n.y - c.y; val bz = n.z - c.z
        val al = sqrt(ax * ax + ay * ay + az * az)
        val bl = sqrt(bx * bx + by * by + bz * bz)
        if (al < 1e-6f || bl < 1e-6f) return swell

        val dot = ((ax * bx + ay * by + az * bz) / (al * bl)).coerceIn(-1f, 1f)
        val cornerKeep = 0.72f + 0.28f * ((dot + 1f) * 0.5f)
        return (swell * cornerKeep).coerceIn(0f, 1f)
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

    /** Rounded 10-sided ink-drop bead so single-point tapped dots read clearly in 3D. */
    private fun appendDotInkBead(
        center: Vec3,
        positions: MutableList<Vec3>,
        uvs: MutableList<Pair<Float, Float>>,
        indices: MutableList<Int>,
        bounds: BoundsAccumulator,
    ) {
        val base = positions.size
        val frontPole = Vec3(center.x, center.y, center.z + DOT_Z_RADIUS)
        val backPole = Vec3(center.x, center.y, center.z - DOT_Z_RADIUS)
        positions.add(frontPole)
        uvs.add(0.50f to 0.50f)
        bounds.include(frontPole)

        positions.add(backPole)
        uvs.add(0.50f to 0.50f)
        bounds.include(backPole)

        val ringStart = base + 2
        for (k in 0 until DOT_EQUATOR_SIDES) {
            val theta = 2.0 * PI * k.toDouble() / DOT_EQUATOR_SIDES.toDouble()
            val c = cos(theta).toFloat()
            val s = sin(theta).toFloat()
            val v = Vec3(
                x = center.x + c * DOT_XY_RADIUS,
                y = center.y + s * DOT_XY_RADIUS,
                z = center.z,
            )
            positions.add(v)
            uvs.add((0.50f + c * 0.30f) to (0.50f + s * 0.30f))
            bounds.include(v)
        }

        val frontIdx = base
        val backIdx = base + 1
        for (k in 0 until DOT_EQUATOR_SIDES) {
            val kNext = (k + 1) % DOT_EQUATOR_SIDES
            indices.add(frontIdx)
            indices.add(ringStart + k)
            indices.add(ringStart + kNext)

            indices.add(backIdx)
            indices.add(ringStart + kNext)
            indices.add(ringStart + k)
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
        val arcLens = computeArcLengths(spine)
        val totalArc = arcLens[n - 1]
        val baseRingStart = positions.size
        val ringStride = TUBE_SIDES + 1 // Duplicate seam vertex so V runs cleanly [0, 1]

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

            val tNorm = if (totalArc > 1e-6f) arcLens[i] / totalArc else i.toFloat() / (n - 1).toFloat()
            val taper = strokeProfile(i, spine, tNorm)
            val rWidth = MIN_WIDTH_RADIUS + (MAX_WIDTH_RADIUS - MIN_WIDTH_RADIUS) * taper
            val rDepth = MIN_DEPTH_RADIUS + (MAX_DEPTH_RADIUS - MIN_DEPTH_RADIUS) * taper
            val u = arcLens[i] / SUMI_U_TILE_METERS

            for (k in 0..TUBE_SIDES) {
                val theta = (2.0 * PI * (k % TUBE_SIDES).toDouble() / TUBE_SIDES.toDouble())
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

        // Connect adjacent cross-section rings using duplicated seam column for clean V wrap.
        for (i in 0 until n - 1) {
            val ringA = baseRingStart + i * ringStride
            val ringB = baseRingStart + (i + 1) * ringStride
            for (k in 0 until TUBE_SIDES) {
                val a0 = ringA + k
                val a1 = ringA + k + 1
                val b0 = ringB + k
                val b1 = ringB + k + 1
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
            indices.add(startCap)
            indices.add(baseRingStart + k + 1)
            indices.add(baseRingStart + k)
        }

        // Close end cap.
        val endCap = positions.size
        positions.add(spine.last())
        uvs.add((totalArc / SUMI_U_TILE_METERS) to 0.5f)
        bounds.include(spine.last())
        val lastRing = baseRingStart + (n - 1) * ringStride
        for (k in 0 until TUBE_SIDES) {
            indices.add(endCap)
            indices.add(lastRing + k)
            indices.add(lastRing + k + 1)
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
