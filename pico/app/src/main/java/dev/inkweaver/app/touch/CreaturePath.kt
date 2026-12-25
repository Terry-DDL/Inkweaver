package dev.inkweaver.app.touch

import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.paint.MoverAnimator
import dev.inkweaver.app.paint.MoverRef
import kotlin.math.hypot

/** A round thing the creature must keep clear of: an item's footprint, in the world's local metres. */
class Obstacle(
    val x: Float, val z: Float, val radius: Float,
    /** What stands there; null for another subject. */
    val kind: WorldKind? = null,
    /** How the world moves it; null for what stays where it is. */
    private val mover: MoverRef? = null,
    /** The origin [x] and [z] are seen from, in the world. */
    private val originX: Float = 0f, private val originZ: Float = 0f,
) {
    /** The same thing seen from another origin. */
    fun from(dx: Float, dz: Float) = Obstacle(x - dx, z - dz, radius, kind, mover, originX + dx, originZ + dz)
    /** Where it is at the world's [timeSec], as x and z. */
    fun at(timeSec: Float): Pair<Float, Float> {
        val m = mover ?: return x to z
        val p = MoverAnimator.computePose(kind!!, m.base, m.index, timeSec, m.turn)
        return p.x - originX to p.z - originZ
    }
    /** Whether it stands in the way of who walks. */
    val solid: Boolean get() = kind?.airborne != true
}

/**
 * The way (IW-30), as pure Kotlin so it tests on the JVM. Given where the creature is, where it wants to go, where the
 * person's head is, and the round footprints of the placed items and filling, [step] returns the next centre it may take
 * this tick. It steers toward the goal, slides around the obstacles and the person, slows near the head, keeps its surface
 * at least [CreatureNumbers.HEAD_CLEARANCE] from the head, and never walks head-on at the person. When nothing is free it
 * stays put, so the creature answers in place. The caller holds the ground/height: this plans only x and z.
 */
object CreaturePath {

    /**
     * @param radius the creature's own footprint half-width, so its surface, not its centre, keeps the clearances.
     * @return the next (x, z). Equal to the input when the way is blocked.
     */
    fun step(
        x: Float, z: Float,
        goalX: Float, goalZ: Float,
        headX: Float, headZ: Float,
        radius: Float,
        obstacles: List<Obstacle>,
        dt: Float,
    ): FloatArray = FloatArray(2).also { stepInto(x, z, goalX, goalZ, headX, headZ, radius, obstacles, dt, it) }

    /** Zero-allocation variant of [step]; writes next `(x, z)` into [out]. */
    fun stepInto(
        x: Float, z: Float,
        goalX: Float, goalZ: Float,
        headX: Float, headZ: Float,
        radius: Float,
        obstacles: List<Obstacle>,
        dt: Float,
        out: FloatArray,
        maxSpeed: Float = Float.MAX_VALUE,
    ) {
        val toGoal = hypot(goalX - x, goalZ - z)
        if (toGoal < 1e-4f) { out[0] = x; out[1] = z; return }

        val near = hypot(headX - x, headZ - z) < CreatureNumbers.NEAR_PERSON
        val speed = minOf(maxSpeed, if (near) CreatureNumbers.SPEED_NEAR else CreatureNumbers.SPEED)
        val stepLen = minOf(toGoal, speed * dt.coerceAtLeast(0f))
        if (stepLen <= 0f) { out[0] = x; out[1] = z; return }

        val dirX = (goalX - x) / toGoal
        val dirZ = (goalZ - z) / toGoal

        // Try straight, then a few fanned side angles, and take the first that lands in a free, non-frontal spot.
        for (deg in ANGLES) {
            val a = deg * (Math.PI.toFloat() / 180f)
            val cx = kotlin.math.cos(a); val sx = kotlin.math.sin(a)
            val sdx = dirX * cx - dirZ * sx
            val sdz = dirX * sx + dirZ * cx
            val nx = x + sdx * stepLen
            val nz = z + sdz * stepLen
            if (isFree(nx, nz, headX, headZ, radius, obstacles) && !walksIntoHead(x, z, nx, nz, headX, headZ, radius)) {
                out[0] = nx; out[1] = nz; return
            }
        }
        out[0] = x; out[1] = z
    }

    /** The clamped point the creature should aim for so its surface never comes nearer than the clearance to the head. */
    fun clampToHeadClearance(goalX: Float, goalZ: Float, headX: Float, headZ: Float, radius: Float): FloatArray =
        FloatArray(2).also { clampInto(goalX, goalZ, headX, headZ, radius, it) }

    /** Zero-allocation variant of [clampToHeadClearance]; writes clamped `(x, z)` into [out]. */
    fun clampInto(goalX: Float, goalZ: Float, headX: Float, headZ: Float, radius: Float, out: FloatArray) {
        val keep = CreatureNumbers.HEAD_CLEARANCE + radius
        val d = hypot(goalX - headX, goalZ - headZ)
        if (d >= keep || d < 1e-4f) { out[0] = goalX; out[1] = goalZ; return }
        val ux = (goalX - headX) / d; val uz = (goalZ - headZ) / d
        out[0] = headX + ux * keep; out[1] = headZ + uz * keep
    }

    private fun isFree(nx: Float, nz: Float, headX: Float, headZ: Float, radius: Float, obstacles: List<Obstacle>): Boolean {
        if (hypot(nx - headX, nz - headZ) < CreatureNumbers.HEAD_CLEARANCE + radius) return false
        for (o in obstacles) if (hypot(nx - o.x, nz - o.z) < o.radius + radius) return false
        return true
    }

    /** True when the step reduces the distance to the head while already within the clearance band: a head-on push. */
    private fun walksIntoHead(x: Float, z: Float, nx: Float, nz: Float, headX: Float, headZ: Float, radius: Float): Boolean {
        val before = hypot(x - headX, z - headZ)
        val after = hypot(nx - headX, nz - headZ)
        val band = CreatureNumbers.HEAD_CLEARANCE + radius + CreatureNumbers.NEAR_PERSON
        return after < before && after < band && frontOn(x, z, nx, nz, headX, headZ)
    }

    /** True when the move heads almost straight at the head (within about 25 degrees), so a pass is bent aside instead. */
    private fun frontOn(x: Float, z: Float, nx: Float, nz: Float, headX: Float, headZ: Float): Boolean {
        val mvx = nx - x; val mvz = nz - z
        val toHx = headX - x; val toHz = headZ - z
        val mLen = hypot(mvx, mvz); val hLen = hypot(toHx, toHz)
        if (mLen < 1e-5f || hLen < 1e-5f) return false
        val cos = (mvx * toHx + mvz * toHz) / (mLen * hLen)
        return cos > FRONT_COS
    }

    /** Straight first, then wider side steps left and right, up to a right angle, so it rounds what blocks it. */
    private val ANGLES = floatArrayOf(0f, 20f, -20f, 40f, -40f, 60f, -60f, 80f, -80f, 90f, -90f)

    /** cos 25 degrees: a move within this of the head direction counts as frontal. */
    private const val FRONT_COS = 0.906f
}
