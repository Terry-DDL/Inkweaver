package dev.inkweaver.app.content

import dev.inkweaver.app.geometry.InkPoint
import dev.inkweaver.app.geometry.StrokeFrame
import dev.inkweaver.app.geometry.StrokeGeometry
import dev.inkweaver.app.geometry.PaperPoint as GeomPaperPoint
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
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
 * the origin looking along -Z, and this carries that layout to where the person is: a point is rolled, tipped by
 * [pitchDeg] (up is positive), turned by [yawDeg] about up and then moved by ([x], [y], [z]). Height and tilt stay 0
 * for a head that moves, so that the floor stays under the feet and level.
 */
internal data class Home(
    val x: Float = 0f, val z: Float = 0f, val yawDeg: Float = 0f,
    val y: Float = 0f, val pitchDeg: Float = 0f, val rollDeg: Float = 0f,
) {

    /** A point of the layout, in stage metres. */
    fun toStage(p: Vec3): Vec3 = turn(p).let { Vec3(x + it.x, y + it.y, z + it.z) }

    /** A point of the stage, in the layout's own metres. */
    fun toLocal(p: Vec3): Vec3 = turnBack(Vec3(p.x - x, p.y - y, p.z - z))

    private fun turn(v: Vec3): Vec3 = aboutY(aboutX(aboutZ(v, rollDeg), pitchDeg), yawDeg)

    private fun turnBack(v: Vec3): Vec3 = aboutZ(aboutX(aboutY(v, -yawDeg), -pitchDeg), -rollDeg)

    /** The same turning as (x, y, z, w), for an entity. */
    fun quaternion(): FloatArray {
        val cy = cos(yawDeg * RAD / 2f); val sy = sin(yawDeg * RAD / 2f)
        val cx = cos(pitchDeg * RAD / 2f); val sx = sin(pitchDeg * RAD / 2f)
        val cz = cos(rollDeg * RAD / 2f); val sz = sin(rollDeg * RAD / 2f)
        val qx = cy * sx; val qy = sy * cx; val qz = -sy * sx; val qw = cy * cx
        return floatArrayOf(qx * cz + qy * sz, qy * cz - qx * sz, qz * cz + qw * sz, qw * cz - qz * sz)
    }

    /**
     * What stood at [old] and now hangs under this home has to be placed like this, so that nothing of it jumps. With
     * [left] below 1 it has gone that much less of the way back to where the layout has it.
     */
    fun holding(old: Home, left: Float = 1f): Home {
        val at = toLocal(Vec3(old.x, old.y, old.z))
        val side = turnBack(old.turn(Vec3(1f, 0f, 0f)))
        val up = turnBack(old.turn(Vec3(0f, 1f, 0f)))
        val back = turnBack(old.turn(Vec3(0f, 0f, 1f)))
        val k = left.coerceIn(0f, 1f)
        return Home(
            at.x * k, at.z * k, atan2(back.x, back.z) / RAD * k,
            at.y * k, asin((-back.y).coerceIn(-1f, 1f)) / RAD * k, atan2(side.y, up.y) / RAD * k,
        )
    }

    companion object {
        /** A head lying on its side has no heading: the old one holds. */
        private const val LEAST_FLAT = 0.3f
        private const val RAD = (Math.PI / 180.0).toFloat()

        /**
         * The home of a person with this [head]: before them, level, at the floor. Without head data the [old] one.
         * What is placed in the stage is drawn ([offX], [offZ]) from where the head is measured; the sheet shall be
         * seen as it was from the first place, whichever way the person has turned.
         *
         * With [eye], the height above the floor the start was seen from, the whole place comes before the look, its
         * height and its pitch too (times [tilt]): only for a camera that stands perfectly still.
         */
        fun of(head: HeadView?, old: Home, offX: Float = 0f, offZ: Float = 0f, eye: Float? = null, tilt: Float = 1f): Home {
            if (head == null) return old
            // By the head's right side: it stays level however deeply the person looks down.
            val yaw = if (hypot(head.rx, head.rz) > LEAST_FLAT) atan2(-head.rz, head.rx) / RAD else old.yawDeg
            val pitch = if (eye == null) 0f else asin(head.fy.coerceIn(-1f, 1f)) / RAD * tilt
            // From the eyes of the first start to where the layout's origin is drawn.
            val to = Home(yawDeg = yaw, pitchDeg = pitch).turn(Vec3(offX, -(eye ?: 0f), offZ))
            return Home(
                head.x + to.x - offX, head.z + to.z - offZ, yaw,
                if (eye == null) 0f else head.y + to.y, pitch,
            )
        }

        private fun aboutX(v: Vec3, deg: Float): Vec3 {
            val c = cos(deg * RAD); val s = sin(deg * RAD)
            return Vec3(v.x, v.y * c - v.z * s, v.y * s + v.z * c)
        }

        private fun aboutY(v: Vec3, deg: Float): Vec3 {
            val c = cos(deg * RAD); val s = sin(deg * RAD)
            return Vec3(v.x * c + v.z * s, v.y, v.z * c - v.x * s)
        }

        private fun aboutZ(v: Vec3, deg: Float): Vec3 {
            val c = cos(deg * RAD); val s = sin(deg * RAD)
            return Vec3(v.x * c - v.y * s, v.x * s + v.y * c, v.z)
        }
    }
}

/**
 * Whether the camera stands perfectly still. A worn headset always moves a little, the emulator's camera does not
 * move at all unless it is moved: only the latter may give the place its pitch and height.
 */
internal class HeadStill {
    private var at: HeadView? = null
    private var sec = 0f
    val still get() = sec >= STILL_SEC

    /** Once a frame. */
    fun step(head: HeadView?, dtSec: Float) {
        val from = at
        if (head == null || from == null || moved(from, head)) { at = head; sec = 0f } else sec += dtSec
    }

    companion object {
        const val STILL_SEC = 0.5f
        /** Metres of the place, and of the unit directions (about 0.006 degrees): below a headset's own noise. */
        private const val SAME = 1e-4f

        fun moved(a: HeadView, b: HeadView): Boolean = maxOf(
            abs(a.x - b.x), abs(a.y - b.y), abs(a.z - b.z),
        ) > SAME || maxOf(abs(a.fx - b.fx), abs(a.fy - b.fy), abs(a.fz - b.fz), abs(a.rx - b.rx), abs(a.rz - b.rz)) > SAME
    }
}

/**
 * Whether a head is worn: it moves a little and never pauses. A camera moved by hand jumps or goes far, and then
 * stands perfectly still again.
 */
internal class HeadLife {
    private var anchor: HeadView? = null
    private var last: HeadView? = null
    private var quietSec = 0f
    private var liveSec = 0f

    fun start(head: HeadView?) { anchor = head; last = head; quietSec = 0f; liveSec = 0f }

    /** Once a frame; true after [LIFE_SEC] of small movements without a pause. */
    fun step(head: HeadView, dtSec: Float): Boolean {
        val was = last
        if (was == null || HeadStill.moved(was, head)) { last = head; quietSec = 0f } else quietSec += dtSec
        val from = anchor
        if (from == null || quietSec >= PAUSE_SEC || far(from, head)) { anchor = head; liveSec = 0f } else liveSec += dtSec
        return liveSec >= LIFE_SEC
    }

    private fun far(a: HeadView, b: HeadView) =
        maxOf(abs(a.x - b.x), abs(a.y - b.y), abs(a.z - b.z)) > SMALL ||
            maxOf(abs(a.fx - b.fx), abs(a.fy - b.fy), abs(a.fz - b.fz), abs(a.rx - b.rx), abs(a.rz - b.rz)) > SMALL

    private companion object {
        const val LIFE_SEC = 1f
        const val PAUSE_SEC = 0.25f
        /** Metres of the place, and of the unit directions (about 6 degrees). */
        const val SMALL = 0.1f
    }
}

/**
 * The way home. A place taken with a pitch stands so, wherever a hand moves the camera, until the next way home; only
 * under a head that shows life it comes level softly, about the eyes it was taken for.
 */
internal class WayHome {
    private var look: HeadView? = null
    private var taken = Home()
    private var eye = 0f
    private var offX = 0f
    private var offZ = 0f
    private var levelledSec = -1f
    private val life = HeadLife()

    /** The level place for the look of the last way home: where a world stands, however the desk is tipped. */
    var flat = Home()
        private set

    /** The new home; [still] as [HeadStill] says, [eye] as [Home.of] takes it. */
    fun arrive(head: HeadView?, still: Boolean, old: Home, offX: Float, offZ: Float, eye: Float): Home {
        taken = Home.of(head, old, offX, offZ, eye.takeIf { still })
        flat = Home.of(head, old, offX, offZ)
        look = head.takeIf { taken.pitchDeg != 0f }
        life.start(look)
        this.eye = eye; this.offX = offX; this.offZ = offZ
        levelledSec = -1f
        return taken
    }

    /** Once a frame while at home; the home on its way to level, or null where nothing moves. */
    fun level(head: HeadView?, dtSec: Float): Home? {
        val from = look ?: return null
        if (levelledSec < 0f) {
            if (head == null || !life.step(head, dtSec)) return null
            levelledSec = 0f
        }
        levelledSec += dtSec
        val share = (levelledSec / maxOf(LEAST_SEC, abs(taken.pitchDeg) / DEG_PER_SEC)).coerceIn(0f, 1f)
        if (share >= 1f) look = null
        return Home.of(from, taken, offX, offZ, eye, tilt = 1f - share * share * (3f - 2f * share))
    }

    private companion object {
        const val LEAST_SEC = 1f
        const val DEG_PER_SEC = 20f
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
    private var startRise = Float.NaN

    /** The eye height above the floor that the desk now stands for. */
    val eye get() = LAID_OUT_M + rise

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
        val moved = stand(settled ?: y)
        if (settled != null) startRise = rise
        return moved
    }

    /** On the way home of a still camera: the desk as high as at the start, the place itself goes to the eyes. */
    fun takeAsAtStart(): Boolean {
        waiting = false
        if (startRise.isNaN() || startRise == rise) return false
        rise = startRise
        return true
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
