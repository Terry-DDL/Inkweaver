package dev.inkweaver.app.paint

/** Dynamic meshes reuse and mutate their source arrays, so retain the last uploaded values. */
internal class UploadedVertices(initial: FloatArray) {
    private var last: FloatArray? = initial.copyOf()

    inline fun write(points: FloatArray, upload: () -> Boolean) {
        val previous = last
        if (previous != null && previous.contentEquals(points)) return
        // A failed write can leave the ink and colour meshes out of step. Reapply both on the next request.
        last = null
        if (!upload()) return
        last = if (previous?.size == points.size) previous.also { points.copyInto(it) } else points.copyOf()
    }
}

/** Tracks position, rotation and scale independently so a moving part only writes the channels it changes. */
internal class TransformChanges {
    private var x = Float.NaN
    private var y = Float.NaN
    private var z = Float.NaN
    private var pitch = Float.NaN
    private var yaw = Float.NaN
    private var roll = Float.NaN
    private var sx = Float.NaN
    private var sy = Float.NaN
    private var sz = Float.NaN

    fun position(x: Float, y: Float, z: Float): Boolean {
        if (this.x == x && this.y == y && this.z == z) return false
        this.x = x; this.y = y; this.z = z
        return true
    }

    fun rotation(pitch: Float, yaw: Float, roll: Float): Boolean {
        if (this.pitch == pitch && this.yaw == yaw && this.roll == roll) return false
        this.pitch = pitch; this.yaw = yaw; this.roll = roll
        return true
    }

    fun scale(x: Float, y: Float, z: Float): Boolean {
        if (sx == x && sy == y && sz == z) return false
        sx = x; sy = y; sz = z
        return true
    }
}

internal class StandingState {
    var active = false
        private set

    fun change(active: Boolean): Boolean {
        if (this.active == active) return false
        this.active = active
        return true
    }
}

/** Avoidance in each companion sees the latest positions, including companions already advanced this frame. */
internal class AvoidancePositions(count: Int, observers: Int) {
    val bodies = Array(count) { FloatArray(3) { Float.NaN } }
    private val seen = IntArray(observers) { -1 }
    private var revision = 0

    fun update(index: Int, x: Float, z: Float, reach: Float) {
        val body = bodies[index]
        if (body[0] == x && body[1] == z && body[2] == reach) return
        body[0] = x; body[1] = z; body[2] = reach
        revision++
    }

    fun refresh(index: Int): Boolean {
        if (seen[index] == revision) return false
        seen[index] = revision
        return true
    }
}

/** Distant schools publish every other frame. Near or reacting schools publish on every frame. */
internal class SchoolCadence {
    private var last = Float.NaN
    private var skipNext = false

    fun elapsed(time: Float, frameDt: Float, fullRate: Boolean): Float? {
        if (!fullRate && skipNext && time > last) {
            skipNext = false
            return null
        }
        val elapsed = if (last.isNaN() || time < last) frameDt else (time - last).coerceIn(0f, 0.05f)
        last = time
        skipNext = true
        return elapsed
    }

    fun reset() {
        last = Float.NaN
        skipNext = false
    }
}

/** Ranges rise farthest first, divided into three steps over their mounted distance span. */
internal fun rangeStep(distance: Float, near: Float, far: Float): Int =
    if (far - near < 1f) 0 else ((far - distance) / (far - near) * 3f).toInt().coerceIn(0, 2)

/** Pose slots and instance IDs belong to the mounted mover for its entire visit. */
internal class MoverFrames(base: List<InstancePose>, schooling: Boolean) {
    class School(val members: IntArray) {
        val cadence = SchoolCadence()

        fun near(live: Array<InstancePose>, x: Float, y: Float, z: Float): Boolean = members.any { i ->
            val pose = live[i]
            val dx = pose.x - x; val dy = pose.y - y; val dz = pose.z - z
            dx * dx + dy * dy + dz * dz < NEAR_SQUARED
        }

        private companion object {
            /** Eight metres leaves a margin beyond the flock's six-metre fast approach reaction. */
            const val NEAR_SQUARED = 8f * 8f
        }
    }

    val live = base.toTypedArray()
    val ids = Array(base.size) { it.toString() }
    val schools = if (schooling) {
        MoverAnimator.schools(base).map { School(it.toIntArray()) }
    } else listOf(School(IntArray(base.size) { it }))
}
