package dev.inkweaver.app.touch

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The same steering as one body, for a group (IW-45): each member keeps to its moving place on the school's path, flees
 * from a person who comes near or moves fast (each turns its head away first, then goes) and bursts in all directions from a touch, then slowly gathers again.
 * Positions are the path's plus [offset]; [velocity] is that of the offset.
 */
class Flock(val size: Int) {
    val offset = FloatArray(size * 3)
    val velocity = FloatArray(size * 3)
    private val burstLeft = FloatArray(size)
    /** Seconds each member has known of the person; zero while it does not. */
    private val aware = FloatArray(size)
    /** How fully member `i` points its nose along [leadX], [leadZ], away from the person, ahead of going there. */
    val lead = FloatArray(size)
    val leadX = FloatArray(size)
    val leadZ = FloatArray(size)
    private var lastX = Float.NaN
    private var lastY = 0f
    private var lastZ = 0f
    private var headSpeed = 0f

    fun reset() {
        offset.fill(0f); velocity.fill(0f); burstLeft.fill(0f); aware.fill(0f); lead.fill(0f)
        lastX = Float.NaN; headSpeed = 0f
    }

    /** Sends [members] apart, each its own way, spread evenly over all directions in space. */
    fun burst(members: IntArray) {
        for ((n, i) in members.withIndex()) {
            if (i !in 0 until size) continue
            // Points of a golden spiral on a sphere.
            val up = if (members.size == 1) 0f else 1f - 2f * (n + 0.5f) / members.size
            val ring = sqrt(1f - up * up)
            val a = n * GOLDEN
            val speed = BURST_SPEED * (0.8f + 0.4f * ((n * 7 % 10) / 10f))
            velocity[i * 3] = cos(a) * ring * speed
            velocity[i * 3 + 1] = up * speed * 0.7f
            velocity[i * 3 + 2] = sin(a) * ring * speed
            burstLeft[i] = BURST_SEC
        }
    }

    /** The person's head at ([x], [y], [z]); call once before [step]. */
    fun person(dt: Float, x: Float, y: Float, z: Float) {
        if (dt <= 0f) return
        if (!lastX.isNaN()) {
            val moved = hypot(hypot(x - lastX, y - lastY), z - lastZ)
            if (moved < 1f) headSpeed += (moved / dt - headSpeed) * (1f - exp(-6f * dt))
        }
        lastX = x; lastY = y; lastZ = z
    }

    /** Moves member [i], whose place on the path is ([x], [y], [z]). */
    fun step(i: Int, dt: Float, x: Float, y: Float, z: Float) {
        if (dt <= 0f) return
        val o = i * 3
        var ax: Float; var ay: Float; var az: Float
        if (burstLeft[i] > 0f) {
            burstLeft[i] -= dt
            val drag = 1.1f
            ax = -velocity[o] * drag; ay = -velocity[o + 1] * drag; az = -velocity[o + 2] * drag
        } else {
            // A soft spring home, well damped, so they gather slowly.
            ax = -GATHER * offset[o] - DAMP * velocity[o]
            ay = -GATHER * offset[o + 1] - DAMP * velocity[o + 1]
            az = -GATHER * offset[o + 2] - DAMP * velocity[o + 2]
        }
        lead[i] = 0f
        if (!lastX.isNaN()) {
            val dx = x + offset[o] - lastX; val dy = y + offset[o + 1] - lastY; val dz = z + offset[o + 2] - lastZ
            val d = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.05f)
            val fast = headSpeed > FAST
            val reach = if (fast) FAST_REACH else NEAR_REACH
            // It stays aware a little past the reach, so that it does not start again and again at the edge.
            aware[i] = if (d < reach || (aware[i] > 0f && d < reach + LET_GO)) aware[i] + dt else 0f
            if (aware[i] > 0f) {
                val flat = hypot(dx, dz).coerceAtLeast(0.05f)
                leadX[i] = dx / flat; leadZ[i] = dz / flat
                lead[i] = minOf(1f, aware[i] / TURN_SEC, ((LEAD_SEC - aware[i]) / TURN_SEC).coerceAtLeast(0f))
            }
            // The head first, then the way; no waiting before someone who runs.
            if (d < reach && (fast || aware[i] > TURN_SEC)) {
                val push = FLEE * (1f - d / reach) * if (fast) 2f else 1f
                ax += dx / d * push; ay += dy / d * push * 0.5f; az += dz / d * push
            }
            // Nobody stays right at the person.
            if (d < KEEP && (fast || aware[i] > TURN_SEC)) {
                val out = (KEEP - d) * (1f - exp(-KEEP_RATE * dt))
                offset[o] += dx / d * out; offset[o + 2] += dz / d * out
            }
        }
        velocity[o] += ax * dt; velocity[o + 1] += ay * dt; velocity[o + 2] += az * dt
        offset[o] += velocity[o] * dt; offset[o + 1] += velocity[o + 1] * dt; offset[o + 2] += velocity[o + 2] * dt
        // Never into the ground.
        if (y + offset[o + 1] < FLOOR && offset[o + 1] < 0f) {
            offset[o + 1] = minOf(0f, FLOOR - y)
            if (velocity[o + 1] < 0f) velocity[o + 1] = 0f
        }
    }

    /** True while member [i] is off its path enough to matter. */
    fun disturbed(i: Int): Boolean {
        val o = i * 3
        return lead[i] > 0f || offset[o] * offset[o] + offset[o + 1] * offset[o + 1] + offset[o + 2] * offset[o + 2] > 1e-4f ||
            velocity[o] * velocity[o] + velocity[o + 1] * velocity[o + 1] + velocity[o + 2] * velocity[o + 2] > 1e-3f
    }

    private companion object {
        const val GOLDEN = (PI * 0.7639320225002102 * 1.0).toFloat()
        const val BURST_SPEED = 5f
        const val BURST_SEC = 1.3f
        const val GATHER = 0.9f
        const val DAMP = 1.9f
        const val FLEE = 3.5f
        /** The school opens this far before a person, so that it is seen from where they stand (IW-57). */
        const val NEAR_REACH = 4.5f
        const val FAST_REACH = 6f
        /** Above the pace of a walk: one step of `walk` must not count as running. */
        const val FAST = 1.5f
        const val FLOOR = 0.25f
        const val LET_GO = 0.5f
        const val TURN_SEC = 0.3f
        const val LEAD_SEC = 1.2f
        const val KEEP = 1.3f
        const val KEEP_RATE = 10f
    }
}
