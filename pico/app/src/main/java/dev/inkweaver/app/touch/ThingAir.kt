package dev.inkweaver.app.touch

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.SubjectMaterial
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * How a thing that is not alive gives way to a person (IW-95), from its size, weight and material only.
 * The air of someone passing tips it and it swings out; a very light one is carried a little way and comes back.
 * With [heed] it turns and leans to the person, or away. Left alone, it now and then asks to do what it is for.
 * Places are in room metres from where the thing stands.
 */
class ThingAir(
    private val width: Float,
    private val height: Float,
    /** Its lowest point over the ground: what hangs in the air swings more freely. */
    bottom: Float,
    private val mass: Float,
    private val heed: Float = 0f,
    seed: Long = 1L,
) {
    var x = 0f; private set
    var y = 0f; private set
    var z = 0f; private set
    var pitchDeg = 0f; private set
    var rollDeg = 0f; private set
    var yawDeg = 0f; private set
    /** True for one update: it has been alone and at rest for a while. */
    var pastime = false; private set

    private val hangs = bottom > HANGS_OVER
    private val area = max(width * height * FILL, 0.01f)
    private val rate = (2.0 * PI).toFloat() * (SWING_HZ / sqrt(height.coerceAtLeast(0.3f))).coerceAtMost(1.6f)
    private val damping = if (hangs) 0.12f else 0.18f
    private val rng = Random(seed)

    private var tiltX = 0f
    private var tiltZ = 0f
    private var speedX = 0f
    private var speedZ = 0f
    private var leanX = 0f
    private var leanZ = 0f
    private var turn = 0f

    private var lastX = Float.NaN
    private var lastZ = 0f
    private var walkX = 0f
    private var walkZ = 0f

    private var carried = -1f
    private var toX = 0f
    private var toZ = 0f
    private var lift = 0f
    private var rested = 0f
    private var alone = 0f
    private var wait = nextWait()

    private fun nextWait() = ALONE_SEC * (1f + 0.8f * rng.nextFloat())

    val atRest: Boolean get() = tiltX == 0f && tiltZ == 0f && speedX == 0f && speedZ == 0f && carried < 0f

    fun reset() {
        x = 0f; y = 0f; z = 0f; pitchDeg = 0f; rollDeg = 0f; yawDeg = 0f; pastime = false
        tiltX = 0f; tiltZ = 0f; speedX = 0f; speedZ = 0f; leanX = 0f; leanZ = 0f; turn = 0f
        lastX = Float.NaN; walkX = 0f; walkZ = 0f; carried = -1f; rested = 0f; alone = 0f
    }

    /** [headX] is NaN when nobody is seen. */
    fun update(dtRaw: Float, headX: Float, headZ: Float) {
        pastime = false
        val dt = if (dtRaw.isFinite()) dtRaw.coerceIn(0f, 0.05f) else 0f
        if (dt <= 0f) return
        val seen = headX.isFinite() && headZ.isFinite()
        watch(dt, seen, headX, headZ)
        val far = if (seen) hypot(headX - x, headZ - z) else Float.MAX_VALUE
        val gap = max(0f, far - width * 0.5f)

        // The push of their air: it goes the way they walk and away from their body.
        var pushX = 0f
        var pushZ = 0f
        var strength = 0f
        val walk = min(hypot(walkX, walkZ), MOST_WALK)
        if (seen && walk > STILL_WALK && gap < REACH) {
            val d = far.coerceAtLeast(1e-3f)
            var dx = walkX / walk - (headX - x) / d
            var dz = walkZ / walk - (headZ - z) / d
            val n = hypot(dx, dz)
            if (n > 1e-3f) {
                dx /= n; dz /= n
                // Drag of the air against the weight that holds it: the angle at which the two would balance.
                strength = GAIN * 0.6f * walk * walk * area / (mass.coerceAtLeast(0.05f) * 9.81f) * (1f - gap / REACH)
                if (hangs) strength *= 1.5f
                if (strength >= LEAST_TILT) {
                    pushX = dx * min(strength, MOST_TILT); pushZ = dz * min(strength, MOST_TILT)
                    if (strength > CARRIED_OVER && carried < 0f && rested <= 0f) {
                        val way = min(MOST_WAY, strength * 1.6f)
                        toX = dx * way; toZ = dz * way; lift = min(0.35f, strength * 0.6f); carried = 0f
                    }
                }
            }
        }

        speedX += (rate * rate * (pushX - tiltX) - 2f * damping * rate * speedX) * dt
        speedZ += (rate * rate * (pushZ - tiltZ) - 2f * damping * rate * speedZ) * dt
        tiltX += speedX * dt
        tiltZ += speedZ * dt
        // It comes to a real rest: no trembling.
        if (pushX == 0f && pushZ == 0f && hypot(tiltX, tiltZ) < 0.003f && hypot(speedX, speedZ) < 0.012f) {
            tiltX = 0f; tiltZ = 0f; speedX = 0f; speedZ = 0f
        }

        carry(dt)
        heed(dt, seen && gap < HEED_REACH, headX - x, headZ - z)

        pitchDeg = (tiltZ + leanZ) * DEG
        rollDeg = -(tiltX + leanX) * DEG
        yawDeg = turn * DEG

        if (atRest && gap > ALONE_OVER) {
            alone += dt
            if (alone >= wait) { pastime = true; alone = 0f; wait = nextWait() }
        } else alone = 0f
    }

    private fun watch(dt: Float, seen: Boolean, headX: Float, headZ: Float) {
        // A jump of the head is tracking, not walking.
        if (!seen || lastX.isNaN() || hypot(headX - lastX, headZ - lastZ) > 0.5f) {
            walkX = 0f; walkZ = 0f
        } else {
            val k = min(1f, dt * 8f)
            walkX += ((headX - lastX) / dt - walkX) * k
            walkZ += ((headZ - lastZ) / dt - walkZ) * k
        }
        lastX = if (seen) headX else Float.NaN
        lastZ = if (seen) headZ else 0f
    }

    private fun carry(dt: Float) {
        if (carried < 0f) { rested = max(0f, rested - dt); return }
        carried += dt
        val out = ease(carried / OUT_SEC)
        val back = ease((carried - OUT_SEC - LIE_SEC) / BACK_SEC)
        x = toX * out * (1f - back)
        z = toZ * out * (1f - back)
        y = when {
            carried < OUT_SEC -> lift * sin(PI.toFloat() * carried / OUT_SEC)
            back > 0f && back < 1f -> lift * 0.3f * sin(PI.toFloat() * back)
            else -> 0f
        }
        if (back >= 1f) { carried = -1f; rested = CARRY_GAP_SEC; x = 0f; y = 0f; z = 0f }
    }

    private fun heed(dt: Float, near: Boolean, headX: Float, headZ: Float) {
        var wantTurn = 0f
        var wantX = 0f
        var wantZ = 0f
        if (near && heed != 0f) {
            val bearing = atan2(headX, headZ)
            val d = hypot(headX, headZ).coerceAtLeast(1e-3f)
            // Right behind it there is no side to choose: the turn fades out there, so it never snaps over.
            val fade = ((PI.toFloat() - abs(bearing)) / (PI.toFloat() / 3f)).coerceIn(0f, 1f)
            wantTurn = heed * bearing.coerceIn(-MOST_TURN, MOST_TURN) * fade
            wantX = heed * MOST_LEAN * headX / d
            wantZ = heed * MOST_LEAN * headZ / d
        }
        val k = min(1f, dt / HEED_SEC)
        turn += (wantTurn - turn) * k
        leanX += (wantX - leanX) * k
        leanZ += (wantZ - leanZ) * k
    }

    private fun ease(t: Float): Float {
        val a = t.coerceIn(0f, 1f)
        return a * a * (3f - 2f * a)
    }

    companion object {
        /** A thing from its parts and the box of its drawn surface. */
        fun of(
            parts: List<Part>,
            material: SubjectMaterial,
            width: Float,
            height: Float,
            bottom: Float,
            heed: Float,
            seed: Long,
        ): ThingAir {
            val dense = density(material)
            // Skin and webs have a weight too, where the parts are only thin sticks.
            val mass = volume(parts) * dense * 1000f + width * height * FILL * 0.2f * dense
            return ThingAir(width, height, bottom, mass, heed, seed)
        }

        /** In tonnes to the cubic metre, as things are built: mostly not solid. */
        fun density(m: SubjectMaterial): Float = when (m) {
            SubjectMaterial.AIR -> 0.04f
            SubjectMaterial.PAPER -> 0.1f
            SubjectMaterial.SOFT -> 0.3f
            SubjectMaterial.WOOD -> 0.6f
            SubjectMaterial.SHELL, SubjectMaterial.WATER -> 1f
            SubjectMaterial.STONE -> 2.4f
            SubjectMaterial.METAL -> 2.7f
        }

        fun volume(parts: List<Part>): Float {
            var sum = 0f
            for (p in parts) when (p) {
                is Limb -> {
                    var i = 4
                    while (i + 3 < p.nodes.size) {
                        val dx = p.nodes[i] - p.nodes[i - 4]
                        val dy = p.nodes[i + 1] - p.nodes[i - 3]
                        val dz = p.nodes[i + 2] - p.nodes[i - 2]
                        val r = (p.nodes[i + 3] + p.nodes[i - 1]) * 0.5f
                        sum += PI.toFloat() * r * r * sqrt(dx * dx + dy * dy + dz * dz) * if (p.mirror) 2 else 1
                        i += 4
                    }
                }
                is Ball -> if (!p.cut) sum += 4.19f * p.radii.x * p.radii.y * p.radii.z
                is Box -> sum += 8f * p.half.x * p.half.y * p.half.z
                else -> Unit
            }
            return sum
        }

        private const val FILL = 0.5f
        private const val SWING_HZ = 0.9f
        private const val HANGS_OVER = 0.3f
        private const val STILL_WALK = 0.35f
        private const val MOST_WALK = 3f
        private const val REACH = 1.6f
        private const val GAIN = 1.5f
        private const val LEAST_TILT = 0.008f
        private const val MOST_TILT = 0.24f
        private const val CARRIED_OVER = 0.3f
        private const val MOST_WAY = 0.8f
        private const val OUT_SEC = 1.2f
        private const val LIE_SEC = 2f
        private const val BACK_SEC = 3.5f
        private const val CARRY_GAP_SEC = 15f
        private const val HEED_REACH = 2.5f
        private const val HEED_SEC = 1.2f
        private const val MOST_TURN = 0.6f
        private const val MOST_LEAN = 0.09f
        private const val ALONE_OVER = 2.5f
        private const val ALONE_SEC = 20f
        private const val DEG = 180f / PI.toFloat()
    }
}
