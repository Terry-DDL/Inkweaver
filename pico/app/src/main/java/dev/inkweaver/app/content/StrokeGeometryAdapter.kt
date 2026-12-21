package dev.inkweaver.app.content

import dev.inkweaver.app.geometry.InkPoint
import dev.inkweaver.app.geometry.StrokeFrame
import dev.inkweaver.app.geometry.StrokeGeometry
import dev.inkweaver.app.geometry.PaperPoint as GeomPaperPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** Pure-Kotlin 3D vector used by the adapter and mesh builders so they stay JVM-testable. */
data class Vec3(
    val x: Float,
    val y: Float,
    val z: Float,
)

/**
 * Single immutable result tying one [PaperStrokeSnapshot] revision to its single
 * [StrokeGeometry.shape] output. Shared across 3D ink, depth veil, live ridge preview,
 * and entered hero mountain snapshot so no consumer recomputes geometry independently.
 */
data class StrokeFrameSnapshot(
    val revision: Int,
    val paperSnapshot: PaperStrokeSnapshot,
    val frame: StrokeFrame,
)

/**
 * Immutable snapshot captured at the moment the viewer enters the landscape.
 * Survives subsequent edits or reset on the paper sheet.
 */
data class EntrySnapshot(
    val sourceRevision: Int,
    val frameSnapshot: StrokeFrameSnapshot,
)

/**
 * Explicit Float-to-Double adapter between [WhaleStrokeState] and pure [StrokeGeometry].
 *
 * Boundary note: Kotlin `0.4f.toDouble()` evaluates to `0.4000000059604645`, which exceeds
 * the strict Double upper bound [StrokeGeometry.MAX_DEPTH] (`0.4`). Only the exact accepted
 * Float maximum [WhaleStrokeState.MAX_DEPTH_METERS] (`0.4f`) maps to [StrokeGeometry.MAX_DEPTH];
 * arbitrary invalid values are passed straight through so geometry validation stays strict.
 */
object StrokeGeometryAdapter {

    /**
     * Converts a single Float pull depth in metres to the Double contract value without
     * relaxing validation or clamping arbitrary out-of-range inputs.
     */
    fun adaptDepthMeters(depthMeters: Float): Double {
        if (!depthMeters.isFinite()) return depthMeters.toDouble()
        if (depthMeters == WhaleStrokeState.MAX_DEPTH_METERS) return StrokeGeometry.MAX_DEPTH
        if (depthMeters == 0.0f) return 0.0
        return depthMeters.toDouble()
    }

    /**
     * Runs [StrokeGeometry.shape] exactly once on an immutable snapshot, preserving input order.
     */
    fun solve(
        snapshot: PaperStrokeSnapshot,
        revision: Int,
    ): StrokeFrameSnapshot {
        val geomPoints = snapshot.sourcePoints.map { pt ->
            GeomPaperPoint(pt.x.toDouble(), pt.y.toDouble())
        }
        val geomDepths = snapshot.depthsMeters.map(::adaptDepthMeters)
        val frame = StrokeGeometry.shape(geomPoints, geomDepths)
        return StrokeFrameSnapshot(
            revision = revision,
            paperSnapshot = snapshot,
            frame = frame,
        )
    }

    fun captureEntry(frameSnapshot: StrokeFrameSnapshot): EntrySnapshot = EntrySnapshot(
        sourceRevision = frameSnapshot.revision,
        frameSnapshot = frameSnapshot,
    )
}

/**
 * Single coordinate boundary mapping Inkweaver's mathematical contract space into
 * PICO Spatial SDK world space (+X right, +Y up, -Z forward, right-handed metres).
 *
 * Contract space:
 * - Fixed reference eye E = (0, 0.3, 0)
 * - Paper plane z = D = 2.0, x in [-0.5, 0.5], y up
 * - Axial pull depth d in [0, 0.4] -> ink z = 2.0 - d
 *
 * World transform (isotropic similarity map, no axis mirror):
 * - worldX = REFERENCE_EYE_WORLD.x + WORLD_SCALE * contractX
 * - worldY = REFERENCE_EYE_WORLD.y + WORLD_SCALE * (contractY - EYE_Y)
 * - worldZ = REFERENCE_EYE_WORLD.z - WORLD_SCALE * contractZ
 */
object ContractToWorldTransform {
    // Aligned to the emulator's observed initial eye height so the front silhouette stays locked.
    val REFERENCE_EYE_WORLD: Vec3 = Vec3(0f, 1.64f, 0f)
    const val WORLD_SCALE: Float = 0.65f

    const val PAPER_WORLD_Z: Float = -WORLD_SCALE * StrokeGeometry.PAPER_Z.toFloat() // -1.30 m
    const val PAPER_PANEL_Z_OFFSET: Float = -0.008f // 8 mm behind math paper plane to avoid z-fighting

    const val PAPER_PANEL_WIDTH_DP: Float = 1080f
    const val PAPER_PANEL_HEIGHT_DP: Float = 680f
    const val PAPER_PANEL_WIDTH_M: Float = 0.92f
    const val PAPER_PANEL_HEIGHT_M: Float =
        PAPER_PANEL_WIDTH_M * (PAPER_PANEL_HEIGHT_DP / PAPER_PANEL_WIDTH_DP) // ~0.579 m

    val PAPER_PANEL_CENTER_WORLD: Vec3 = Vec3(
        x = 0f,
        y = 1.48f,
        z = PAPER_WORLD_Z + PAPER_PANEL_Z_OFFSET, // -1.308 m
    )

    fun contractToWorld(x: Double, y: Double, z: Double): Vec3 = Vec3(
        x = REFERENCE_EYE_WORLD.x + WORLD_SCALE * x.toFloat(),
        y = REFERENCE_EYE_WORLD.y + WORLD_SCALE * (y - StrokeGeometry.EYE_Y).toFloat(),
        z = REFERENCE_EYE_WORLD.z - WORLD_SCALE * z.toFloat(),
    )

    fun inkToWorld(point: InkPoint): Vec3 = contractToWorld(point.x, point.y, point.z)

    fun paperToWorld(point: GeomPaperPoint): Vec3 =
        contractToWorld(point.x, point.y, StrokeGeometry.PAPER_Z)

    fun paperToWorld(point: PaperPoint): Vec3 =
        contractToWorld(point.x.toDouble(), point.y.toDouble(), StrokeGeometry.PAPER_Z)

    /**
     * Intersects the ray from [eyeWorld] through [pointWorld] with the vertical plane `z = planeZ`.
     * Used to project onto the paper panel plane and to verify front invariance / side parallax.
     */
    fun projectFromEyeToZ(eyeWorld: Vec3, pointWorld: Vec3, planeZ: Float): Vec3 {
        val dz = pointWorld.z - eyeWorld.z
        require(abs(dz) > 1e-6f) { "Ray is parallel to target z plane" }
        val t = (planeZ - eyeWorld.z) / dz
        return Vec3(
            x = eyeWorld.x + (pointWorld.x - eyeWorld.x) * t,
            y = eyeWorld.y + (pointWorld.y - eyeWorld.y) * t,
            z = planeZ,
        )
    }

    /** Normalized [0, 1] panel coordinates (u left->right, v top->bottom) for a world point on the paper panel. */
    fun paperWorldToPanelNormalized(worldPoint: Vec3): Pair<Float, Float> {
        val panelLeft = PAPER_PANEL_CENTER_WORLD.x - PAPER_PANEL_WIDTH_M * 0.5f
        val panelTop = PAPER_PANEL_CENTER_WORLD.y + PAPER_PANEL_HEIGHT_M * 0.5f
        val u = (worldPoint.x - panelLeft) / PAPER_PANEL_WIDTH_M
        val v = (panelTop - worldPoint.y) / PAPER_PANEL_HEIGHT_M
        return u to v
    }
}

/**
 * Shared scene mapping from contract ridge samples `(x, y)` to 3D world-space mountains.
 * Both the live ridge preview and the entered hero mountain consume the exact same
 * [StrokeFrame.ridge] list and mesh topology with uniform left/right orientation.
 */
object RidgeSceneMapping {
    // Live 3D ridge preview floating cleanly above the upper edge of the paper sheet.
    const val PREVIEW_Z: Float = -1.55f
    const val PREVIEW_BASE_Y: Float = 1.82f
    const val PREVIEW_WIDTH_SCALE: Float =
        ContractToWorldTransform.WORLD_SCALE * (-PREVIEW_Z / -ContractToWorldTransform.PAPER_WORLD_Z) // 0.775 m
    const val PREVIEW_HEIGHT_SCALE: Float = 0.92f
    const val PREVIEW_FRONT_DEPTH: Float = 0.032f
    const val PREVIEW_BACK_DEPTH: Float = 0.045f

    // Monumental hero mountain in the entered Chinese ink-wash landscape.
    const val HERO_Z: Float = -6.80f
    const val HERO_BASE_Y: Float = 0.25f
    const val HERO_WIDTH_SCALE: Float = 10.0f // x in [-0.5, 0.5] -> X in [-5.0, +5.0] m
    const val HERO_HEIGHT_SCALE: Float = 10.5f // +0.15 m pull adds +1.575 m peak height
    const val HERO_FRONT_DEPTH: Float = 1.15f
    const val HERO_BACK_DEPTH: Float = 1.85f

    fun mapPreviewCrest(point: GeomPaperPoint): Vec3 = Vec3(
        x = point.x.toFloat() * PREVIEW_WIDTH_SCALE,
        y = PREVIEW_BASE_Y + point.y.toFloat() * PREVIEW_HEIGHT_SCALE,
        z = PREVIEW_Z,
    )

    fun mapHeroCrest(point: GeomPaperPoint): Vec3 = Vec3(
        x = point.x.toFloat() * HERO_WIDTH_SCALE,
        y = HERO_BASE_Y + point.y.toFloat() * HERO_HEIGHT_SCALE,
        z = HERO_Z,
    )
}

/**
 * Pure-Kotlin procedural mesh data builders for dynamic RawMesh buffers and static MeshModel layers.
 * Keeps vertex/index math deterministic and unit-testable without Android or native SDK runtime.
 */
object InkMeshBuilders {
    const val TUBE_SIDES: Int = 4
    const val RIDGE_ROWS: Int = 3 // front skirt, crest spine, back skirt
    const val FLOATS_PER_POS: Int = 3
    const val FLOATS_PER_POS_UV: Int = 5

    /** 4-sided tapered brush tube around the 129-point 3D ink curve. */
    fun tubeVertexCount(sampleCount: Int): Int = sampleCount * TUBE_SIDES

    fun tubeIndexCount(sampleCount: Int): Int = (sampleCount - 1) * TUBE_SIDES * 6

    fun writeInkTubeVertices(
        inkWorld: List<Vec3>,
        outPositions: FloatArray,
        minRadius: Float = 0.0042f,
        maxRadius: Float = 0.0105f,
    ) {
        val n = inkWorld.size
        require(n >= 2) { "Need at least 2 points for ink tube, got $n" }
        require(outPositions.size >= tubeVertexCount(n) * FLOATS_PER_POS)

        var floatIdx = 0
        for (i in 0 until n) {
            val prev = inkWorld[(i - 1).coerceAtLeast(0)]
            val curr = inkWorld[i]
            val next = inkWorld[(i + 1).coerceAtMost(n - 1)]

            var tx = next.x - prev.x
            var ty = next.y - prev.y
            var tz = next.z - prev.z
            val tLen = sqrt(tx * tx + ty * ty + tz * tz)
            if (tLen > 1e-6f) {
                tx /= tLen
                ty /= tLen
                tz /= tLen
            } else {
                tx = 1f
                ty = 0f
                tz = 0f
            }

            // Pick a reference up vector not collinear with the tangent.
            val refX: Float
            val refY: Float
            val refZ: Float
            if (abs(ty) < 0.9f) {
                refX = 0f; refY = 1f; refZ = 0f
            } else {
                refX = 0f; refY = 0f; refZ = 1f
            }

            // side = normalize(tangent x refUp)
            var sx = ty * refZ - tz * refY
            var sy = tz * refX - tx * refZ
            var sz = tx * refY - ty * refX
            val sLen = sqrt(sx * sx + sy * sy + sz * sz)
            if (sLen > 1e-6f) {
                sx /= sLen
                sy /= sLen
                sz /= sLen
            } else {
                sx = 0f; sy = 0f; sz = 1f
            }

            // up = side x tangent
            val ux = sy * tz - sz * ty
            val uy = sz * tx - sx * tz
            val uz = sx * ty - sy * tx

            // Natural calligraphic brush taper: slim endpoints, fuller whale-back body.
            val uParam = i.toFloat() / (n - 1).toFloat()
            val swell = sin(PI * uParam).toFloat()
            val r = minRadius + (maxRadius - minRadius) * swell

            // 4 diamond vertices (+up, +side, -up, -side)
            // +up
            outPositions[floatIdx++] = curr.x + ux * r
            outPositions[floatIdx++] = curr.y + uy * r
            outPositions[floatIdx++] = curr.z + uz * r
            // +side
            outPositions[floatIdx++] = curr.x + sx * r
            outPositions[floatIdx++] = curr.y + sy * r
            outPositions[floatIdx++] = curr.z + sz * r
            // -up
            outPositions[floatIdx++] = curr.x - ux * r
            outPositions[floatIdx++] = curr.y - uy * r
            outPositions[floatIdx++] = curr.z - uz * r
            // -side
            outPositions[floatIdx++] = curr.x - sx * r
            outPositions[floatIdx++] = curr.y - sy * r
            outPositions[floatIdx++] = curr.z - sz * r
        }
    }

    fun buildInkTubeIndices(sampleCount: Int): ShortArray {
        val out = ShortArray(tubeIndexCount(sampleCount))
        var idx = 0
        for (i in 0 until sampleCount - 1) {
            val baseA = i * TUBE_SIDES
            val baseB = (i + 1) * TUBE_SIDES
            for (s in 0 until TUBE_SIDES) {
                val sNext = (s + 1) % TUBE_SIDES
                val a0 = (baseA + s).toShort()
                val a1 = (baseA + sNext).toShort()
                val b0 = (baseB + s).toShort()
                val b1 = (baseB + sNext).toShort()
                out[idx++] = a0
                out[idx++] = b0
                out[idx++] = a1
                out[idx++] = a1
                out[idx++] = b0
                out[idx++] = b1
            }
        }
        return out
    }

    /**
     * Ribbon connecting each paper anchor to its lifted 3D ink point.
     * Collapses cleanly along the reference-eye ray from the front view while revealing
     * physical depth separation from side/oblique viewpoints.
     */
    fun veilVertexCount(sampleCount: Int): Int = sampleCount * 2

    fun veilIndexCount(sampleCount: Int): Int = (sampleCount - 1) * 6

    fun writeDepthVeilVertices(
        paperWorld: List<Vec3>,
        inkWorld: List<Vec3>,
        outPositions: FloatArray,
    ) {
        val n = paperWorld.size
        require(n >= 2 && inkWorld.size == n)
        require(outPositions.size >= veilVertexCount(n) * FLOATS_PER_POS)

        var idx = 0
        for (i in 0 until n) {
            val p = paperWorld[i]
            val ink = inkWorld[i]
            outPositions[idx++] = p.x
            outPositions[idx++] = p.y
            outPositions[idx++] = p.z
            outPositions[idx++] = ink.x
            outPositions[idx++] = ink.y
            outPositions[idx++] = ink.z
        }
    }

    fun buildStripIndices(sampleCount: Int): ShortArray {
        val out = ShortArray(veilIndexCount(sampleCount))
        var idx = 0
        for (i in 0 until sampleCount - 1) {
            val a0 = (i * 2).toShort()
            val a1 = (i * 2 + 1).toShort()
            val b0 = ((i + 1) * 2).toShort()
            val b1 = ((i + 1) * 2 + 1).toShort()
            out[idx++] = a0
            out[idx++] = b0
            out[idx++] = a1
            out[idx++] = a1
            out[idx++] = b0
            out[idx++] = b1
        }
        return out
    }

    /**
     * Sculpted 3-row 3D mountain ridge mesh with interleaved POSITION (FLOAT3) + UV0 (FLOAT2).
     * Row 0 = front skirt at baseY, zCenter + frontDepth (v = 1.0 pale mist wash)
     * Row 1 = exact [ridge] crest spine at baseY + ridge.y * heightScale, zCenter (v = 0.0 deep ink)
     * Row 2 = back skirt at baseY, zCenter - backDepth (v = 1.0 pale mist wash)
     */
    fun ridgeVertexCount(sampleCount: Int): Int = sampleCount * RIDGE_ROWS

    fun ridgeIndexCount(sampleCount: Int): Int = (sampleCount - 1) * (RIDGE_ROWS - 1) * 6

    fun writeRidgePosUvVertices(
        ridge: List<GeomPaperPoint>,
        baseY: Float,
        zCenter: Float,
        widthScale: Float,
        heightScale: Float,
        frontDepth: Float,
        backDepth: Float,
        outInterleaved: FloatArray,
    ) {
        val n = ridge.size
        require(n >= 2)
        require(outInterleaved.size >= ridgeVertexCount(n) * FLOATS_PER_POS_UV)

        val invSpan = 1f / (n - 1).toFloat()
        var idx = 0
        for (i in 0 until n) {
            val pt = ridge[i]
            val u = i.toFloat() * invSpan
            val x = pt.x.toFloat() * widthScale
            val crestY = baseY + pt.y.toFloat() * heightScale

            // Slight forward skirt widening proportional to peak height for natural silhouette depth.
            val heightFrac = ((pt.y.toFloat() - 0.04f) / 0.28f).coerceIn(0f, 1.2f)
            val edgeTaper = sin(PI * u).toFloat().coerceAtLeast(0.08f)
            val zFront = zCenter + frontDepth * (0.35f + 0.65f * heightFrac) * edgeTaper
            val zBack = zCenter - backDepth * (0.35f + 0.65f * heightFrac) * edgeTaper

            // Row 0: front base skirt (v = 0.0 -> bitmap bottom pale mist wash in PICO UV convention)
            outInterleaved[idx++] = x
            outInterleaved[idx++] = baseY
            outInterleaved[idx++] = zFront
            outInterleaved[idx++] = u
            outInterleaved[idx++] = 0.0f

            // Row 1: exact ridge crest (v = 1.0 -> bitmap top deep charcoal ink)
            outInterleaved[idx++] = x
            outInterleaved[idx++] = crestY
            outInterleaved[idx++] = zCenter
            outInterleaved[idx++] = u
            outInterleaved[idx++] = 1.0f

            // Row 2: back base skirt (v = 0.0 -> bitmap bottom pale mist wash)
            outInterleaved[idx++] = x
            outInterleaved[idx++] = baseY
            outInterleaved[idx++] = zBack
            outInterleaved[idx++] = u
            outInterleaved[idx++] = 0.0f
        }
    }

    fun buildRidgeIndices(sampleCount: Int): ShortArray {
        val out = ShortArray(ridgeIndexCount(sampleCount))
        var idx = 0
        for (i in 0 until sampleCount - 1) {
            val colA = i * RIDGE_ROWS
            val colB = (i + 1) * RIDGE_ROWS
            for (r in 0 until RIDGE_ROWS - 1) {
                val a0 = (colA + r).toShort()
                val a1 = (colA + r + 1).toShort()
                val b0 = (colB + r).toShort()
                val b1 = (colB + r + 1).toShort()
                out[idx++] = a0
                out[idx++] = b0
                out[idx++] = a1
                out[idx++] = a1
                out[idx++] = b0
                out[idx++] = b1
            }
        }
        return out
    }

    /** Crisp vertical ink ribbon hugging the ridge crest so the mountain silhouette reads sharply. */
    fun writeCrestRibbonVertices(
        ridge: List<GeomPaperPoint>,
        baseY: Float,
        zCenter: Float,
        widthScale: Float,
        heightScale: Float,
        thicknessMeters: Float,
        outPositions: FloatArray,
    ) {
        val n = ridge.size
        require(n >= 2)
        require(outPositions.size >= veilVertexCount(n) * FLOATS_PER_POS)

        val invSpan = 1f / (n - 1).toFloat()
        var idx = 0
        for (i in 0 until n) {
            val pt = ridge[i]
            val u = i.toFloat() * invSpan
            val x = pt.x.toFloat() * widthScale
            val crestY = baseY + pt.y.toFloat() * heightScale
            val taper = 0.45f + 0.55f * sin(PI * u).toFloat()
            val t = thicknessMeters * taper

            outPositions[idx++] = x
            outPositions[idx++] = crestY - t
            outPositions[idx++] = zCenter
            outPositions[idx++] = x
            outPositions[idx++] = crestY + t * 0.35f
            outPositions[idx++] = zCenter
        }
    }

    /**
     * Evaluates smoothstep in [0, 1] for restrained atmospheric transitions.
     */
    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
