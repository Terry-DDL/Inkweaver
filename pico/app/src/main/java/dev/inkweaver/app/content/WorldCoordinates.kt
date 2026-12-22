package dev.inkweaver.app.content

import dev.inkweaver.app.geometry.InkPoint
import dev.inkweaver.app.geometry.StrokeFrame
import dev.inkweaver.app.geometry.StrokeGeometry
import dev.inkweaver.app.geometry.PaperPoint as GeomPaperPoint
import kotlin.math.abs

/** Pure-Kotlin 3D vector used by the transform and interaction helpers so they stay JVM-testable. */
data class Vec3(
    val x: Float,
    val y: Float,
    val z: Float,
)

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

/** Single shared Hermite smoothstep in `[0, 1]`, supporting both rising and falling edges. */
fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 == edge0) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
