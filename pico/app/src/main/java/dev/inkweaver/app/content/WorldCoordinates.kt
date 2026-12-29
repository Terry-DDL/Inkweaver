package dev.inkweaver.app.content

import dev.inkweaver.app.geometry.InkPoint
import dev.inkweaver.app.geometry.StrokeFrame
import dev.inkweaver.app.geometry.StrokeGeometry
import dev.inkweaver.app.geometry.PaperPoint as GeomPaperPoint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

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

}

/**
 * Where the place of the app stands in the stage: sheet, desk, world, sound and touch are all laid out for a person at
 * the origin looking along -Z, and this carries that layout to where the person is. Over the floor only: a point is
 * turned by [yawDeg] about up and then moved by ([x], [z]).
 */
internal data class Home(val x: Float = 0f, val z: Float = 0f, val yawDeg: Float = 0f) {

    /** A point of the layout, in stage metres. */
    fun toStage(p: Vec3): Vec3 {
        val c = cos(yawDeg * RAD); val s = sin(yawDeg * RAD)
        return Vec3(x + p.x * c + p.z * s, p.y, z - p.x * s + p.z * c)
    }

    /** A point of the stage, in the layout's own metres. */
    fun toLocal(p: Vec3): Vec3 {
        val c = cos(yawDeg * RAD); val s = sin(yawDeg * RAD)
        val dx = p.x - x; val dz = p.z - z
        return Vec3(dx * c - dz * s, p.y, dx * s + dz * c)
    }

    /**
     * What stood at [old] and now hangs under this home has to be placed like this, so that nothing of it jumps. With
     * [left] below 1 it has gone that much less of the way back to where the layout has it.
     */
    fun holding(old: Home, left: Float = 1f): Home {
        val at = toLocal(Vec3(old.x, 0f, old.z))
        val k = left.coerceIn(0f, 1f)
        return Home(at.x * k, at.z * k, wrap(old.yawDeg - yawDeg) * k)
    }

    companion object {
        /** A head lying on its side has no heading: the old one holds. */
        private const val LEAST_FLAT = 0.3f
        private const val RAD = (Math.PI / 180.0).toFloat()

        /**
         * The home of a person with this [head]: before them, level, at the floor. Without head data the [old] one.
         * What is placed in the stage is drawn ([offX], [offZ]) from where the head is measured; the sheet shall be
         * seen as it was from the first place, whichever way the person has turned.
         */
        fun of(head: HeadView?, old: Home, offX: Float = 0f, offZ: Float = 0f): Home {
            if (head == null) return old
            // By the head's right side: it stays level however deeply the person looks down.
            val yaw = if (hypot(head.rx, head.rz) > LEAST_FLAT) kotlin.math.atan2(-head.rz, head.rx) / RAD else old.yawDeg
            val c = cos(yaw * RAD); val s = sin(yaw * RAD)
            return Home(head.x + offX * c + offZ * s - offX, head.z - offX * s + offZ * c - offZ, yaw)
        }

        private fun wrap(deg: Float): Float = ((deg % 360f) + 540f) % 360f - 180f
    }
}

/**
 * How high the desk stands: as the eyes are when one comes to it, so that sheet and desk are seen as from
 * [LAID_OUT_M]. Only what belongs to the desk rises by [rise]; the floor and the world stay where the feet are.
 */
internal class DeskHeight {
    var rise = 0f
        private set
    private var waiting = true
    private var given = false
    private var held = Float.NaN
    private var stillSec = 0f
    private var quiet: Float? = null

    /** One has come to the desk anew: its height is looked for again. */
    fun comeToDesk() {
        waiting = true
        stillSec = 0f
        held = Float.NaN
        quiet = null
    }

    /**
     * Once a frame with the eyes' height, null without head data; true when the desk has to move. The first reading
     * stands at once and the first quiet one settles it. Where [busy] (drawing, or away from the desk) nothing moves.
     */
    fun step(eyeY: Float?, dtSec: Float, busy: Boolean): Boolean {
        val y = eyeY?.takeIf { it > NO_HEAD_M }
        if (y != null) {
            if (kotlin.math.abs(y - held) <= STILL_M) stillSec += dtSec else { held = y; stillSec = 0f }
            if (stillSec >= QUIET_SEC) quiet = y
        }
        // Who has begun to draw keeps the desk as it is.
        if (busy) { if (given) waiting = false; return false }
        if (!waiting || y == null) return false
        val settled = quiet
        if (settled != null) waiting = false else if (given) return false
        return stand(settled ?: y)
    }

    /** While the sheet is not seen, on the way home: the last quiet height, or else the one of this moment. */
    fun take(eyeY: Float?): Boolean {
        waiting = false
        return stand(quiet ?: eyeY?.takeIf { it > NO_HEAD_M } ?: return false)
    }

    private fun stand(eyeY: Float): Boolean {
        val to = riseFor(eyeY)
        given = true
        if (to == rise) return false
        rise = to
        return true
    }

    companion object {
        /** The eye height the desk is laid out for. */
        const val LAID_OUT_M = 1.6f
        const val LOWEST_M = 0.9f
        const val HIGHEST_M = 2.0f
        const val QUIET_SEC = 0.5f
        private const val STILL_M = 0.03f
        /** Below this no head has been found yet. */
        private const val NO_HEAD_M = 0.3f

        fun riseFor(eyeY: Float): Float = eyeY.coerceIn(LOWEST_M, HIGHEST_M) - LAID_OUT_M
    }
}
