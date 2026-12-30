package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.content.smoothstep
import dev.inkweaver.app.form.VoiceFamily
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Turns and stretches that, one inside the other, push everything along x by a share of its height. */
internal class Slant(val outerTurn: Float, val stretch: Float, val innerTurn: Float) {
    companion object {
        /** Splits x' = x + [share] * y into turn, stretch and turn, because a transform has no slant of its own. */
        fun of(share: Float): Slant {
            val k = abs(share); val side = if (share < 0) -1f else 1f
            val turn = 0.5f * atan2(2f, k)
            return Slant(side * turn, k / 2 + sqrt(1 + k * k / 4), side * (turn - PI.toFloat() / 2))
        }
    }
}

/** One general air disturbance — loud call, jump landing, fast run wake, or metamorphosis gust (IW-85). */
internal data class AirImpulse(
    val x: Float,
    val z: Float,
    val strength: Float,
    var ageSec: Float,
    val durationSec: Float,
    val freqHz: Float,
    val dirX: Float = 1f,
)

/**
 * Pure-Kotlin damped air-impulse field shared by every world with zero animal names (IW-85).
 * Strength decays smoothly with distance from the source and time since release.
 */
internal class AirField {
    private val impulses = ArrayList<AirImpulse>(MAX_IMPULSES)

    val activeCount: Int get() = impulses.size

    fun pulse(
        x: Float,
        z: Float,
        strength: Float,
        durationSec: Float = 0.8f,
        freqHz: Float = 3.2f,
        dirX: Float = 1f,
    ) {
        val s = strength.coerceIn(0f, 1.5f)
        if (s < 0.02f || durationSec <= 0.01f) return
        if (impulses.size >= MAX_IMPULSES) impulses.removeAt(0)
        val dx = if (abs(dirX) < 0.05f) 1f else if (dirX > 0f) 1f else -1f
        impulses += AirImpulse(x, z, s, ageSec = 0f, durationSec = durationSec, freqHz = freqHz, dirX = dx)
    }

    fun advance(dtSec: Float) {
        val dt = dtSec.coerceIn(0f, 0.08f)
        var i = impulses.size - 1
        while (i >= 0) {
            val imp = impulses[i]
            imp.ageSec += dt
            if (imp.ageSec >= imp.durationSec) impulses.removeAt(i)
            i--
        }
    }

    /** Returns combined horizontal shear contribution at world position `(x, z)`. */
    fun sampleAt(x: Float, z: Float): Float {
        var total = 0f
        for (imp in impulses) {
            val u = (imp.ageSec / imp.durationSec).coerceIn(0f, 1f)
            val env = (1f - u) * (1f - u)
            val dx = x - imp.x
            val dz = z - imp.z
            val dist2 = dx * dx + dz * dz
            val falloff = 1f / (1f + dist2 / (FALLOFF_RADIUS_M * FALLOFF_RADIUS_M))
            val wave = 0.55f + 0.45f * sin(imp.ageSec * imp.freqHz * 2f * PI.toFloat())
            total += imp.strength * env * falloff * wave * imp.dirX * IMPULSE_GAIN
        }
        return total.coerceIn(-0.14f, 0.14f)
    }

    fun clear() = impulses.clear()

    companion object {
        private const val MAX_IMPULSES = 6
        const val FALLOFF_RADIUS_M = 5.5f
        const val IMPULSE_GAIN = 0.095f
    }
}

/** The wave of a great call: it runs out along the ground and pushes each thing when it gets there. */
internal class RoarWave {
    var x = 0f
        private set
    var z = 0f
        private set
    var strength = 0f
        private set
    private var startSec = 0f
    /** The mouth's height and how wide the head behind it is. */
    var y = 1f
        private set
    var mouth = 0.3f
        private set
    /** Which way the call goes, one metre long on the ground. */
    var dirX = 0f
        private set
    var dirZ = 1f
        private set
    private var phase = 0f

    fun start(x: Float, z: Float, strength: Float, nowSec: Float, dirX: Float = 0f, dirZ: Float = 1f, y: Float = 1f, mouth: Float = 0.3f) {
        this.x = x; this.z = z; this.strength = strength.coerceIn(0f, 1f); startSec = nowSec
        val long = hypot(dirX, dirZ)
        this.dirX = if (long > 1e-4f) dirX / long else 0f
        this.dirZ = if (long > 1e-4f) dirZ / long else 1f
        this.y = y; this.mouth = mouth
        phase = (nowSec * 7.31f + x * 3.7f + z * 5.3f) % (2f * PI.toFloat())
    }

    /**
     * A call of a being at [x], [z]: a great one starts the wave at its mouth and returns true. It goes where the face
     * looks ([facing], x and z), else to the [person] it calls to. The mouth is on that side of the [head] where the
     * head is known (x, y, z, radius), else a third of the size from the middle.
     */
    fun call(
        family: VoiceFamily, size: Float, gain: Float, x: Float, z: Float, head: FloatArray?, person: FloatArray?, nowSec: Float,
        facing: FloatArray? = null,
    ): Boolean {
        val great = strengthOf(family, size, gain)
        if (great <= 0f) return false
        val fromX = head?.get(0) ?: x
        val fromZ = head?.get(2) ?: z
        var ux = facing?.get(0) ?: ((person?.get(0) ?: 0f) - fromX)
        var uz = facing?.get(1) ?: ((person?.get(2) ?: 1f) - fromZ)
        val long = hypot(ux, uz)
        if (long > 1e-4f) { ux /= long; uz /= long } else { ux = 0f; uz = 1f }
        val radius = head?.getOrNull(3) ?: (size * 0.3f)
        val out = if (head != null) radius * 0.8f else (size * 0.33f).coerceAtMost(radius * 1.2f)
        val height = head?.let { (it[1] - radius * 0.45f).coerceAtLeast(0.1f) } ?: (size * 0.5f)
        start(fromX + ux * out, fromZ + uz * out, great, nowSec, ux, uz, height, radius)
        return true
    }

    /**
     * How much of the call goes towards [atX], [atZ], 0 to 1: a fan before the mouth and to its sides, uneven at its
     * edge, and nothing behind.
     */
    fun fan(atX: Float, atZ: Float): Float {
        val dx = atX - x
        val dz = atZ - z
        val far = hypot(dx, dz)
        if (far < 1e-3f) return 1f
        val ahead = (dx * dirX + dz * dirZ) / far
        val wide = smoothstep(BEHIND, 0.77f, ahead)
        val turn = atan2(dx * dirZ - dz * dirX, ahead * far)
        return (wide * torn(turn)).coerceIn(0f, 1f)
    }

    /** Metres that what the call tears up has been carried: fast from the mouth, then slower, so that it hangs before the person. */
    fun carried(nowSec: Float): Float = CARRY * (1f - exp(-front(nowSec) / CARRY))

    /** How ragged the call is at [turn] radians from straight ahead, 0.4 to 1. */
    fun torn(turn: Float): Float = 0.7f + 0.3f * sin(turn * 5f + phase) * sin(turn * 11f + phase * 2.3f)

    fun push(atX: Float, atZ: Float, nowSec: Float): Float = push(hypot(atX - x, atZ - z), nowSec) * fan(atX, atZ)

    /** Metres the front has run. */
    fun front(nowSec: Float): Float = SPEED * (nowSec - startSec).coerceAtLeast(0f)

    fun active(nowSec: Float) = strength > 0f && nowSec - startSec in 0f..SECONDS

    /** Seconds since the wave reached a place [distance] metres off; negative before that. */
    fun since(distance: Float, nowSec: Float): Float = nowSec - startSec - distance / SPEED

    /** How hard the wave pushes there now, 0 to 1. */
    fun push(distance: Float, nowSec: Float): Float {
        if (!active(nowSec)) return 0f
        val a = since(distance, nowSec)
        if (a <= 0f) return 0f
        val near = 1f / (1f + (distance / REACH) * (distance / REACH))
        val whole = 1f - smoothstep(SECONDS - 0.3f, SECONDS, nowSec - startSec)
        return strength * near * whole * smoothstep(0f, 0.08f, a) * (1f - smoothstep(0.15f, LINGER, a))
    }

    fun clear() { strength = 0f }

    companion object {
        const val SPEED = 7f
        const val SECONDS = 2.6f
        const val LINGER = 0.8f
        const val REACH = 14f
        private const val CARRY = 9f
        /** The cosine of the widest angle that the call still reaches. */
        private const val BEHIND = -0.17f

        /** Which way a face that looks along [angle] in its own mesh (`atan2(z, x)`) looks when the body is turned by [yaw]. */
        fun turned(angle: Float, yaw: Float): FloatArray {
            val px = cos(angle); val pz = sin(angle); val c = cos(yaw); val t = sin(yaw)
            return floatArrayOf(px * c + pz * t, pz * c - px * t)
        }

        /** A call shakes the world when its family roars or the being is larger than 2 m; a small meow does not. */
        fun strengthOf(family: VoiceFamily, size: Float, gain: Float): Float {
            val loud = family == VoiceFamily.ROAR || family == VoiceFamily.GROWL ||
                family == VoiceFamily.NEIGH || family == VoiceFamily.MOO
            if (!loud && size <= 2f) return 0f
            return gain.coerceIn(0f, 1f) * (0.55f + 0.45f * (size / 3f).coerceIn(0f, 1f))
        }
    }
}

/**
 * Bends weeds in a slow current without touching their vertices: feet stay on the seabed and a tip moves with its height.
 * Everything below [inner] sways together. It works for merged batches only: the SDK drops the slant from instanced copies,
 * which would lift them off the ground, so the low weeds of the fields stand still.
 */
internal class Current(parent: Entity, private val phase: Float) {
    private val outer = Entity().apply { setName("Current") }.also { parent.addChild(it) }
    val inner = Entity().apply { setName("CurrentInner") }.also { outer.addChild(it) }

    /**
     * Calm travelling wind wave across layers, stronger gusts during storms (IW-78 3c),
     * close-by lean away from the person or creature (IW-69), and general air impulses (IW-85).
     */
    fun animate(timeSec: Float, leanX: Float = 0f, storm: Boolean = false, gustShare: Float = 0f) {
        val speed = if (storm) 1.75f else 1.0f
        val gain = if (storm) 2.3f else 1.0f
        val breeze = 0.72f * sin(timeSec * 0.58f * speed - phase * 0.9f) + 0.28f * sin(timeSec * 1.07f * speed - phase * 1.7f)
        val gust = if (storm) 0.35f * sin(timeSec * 0.29f + phase) else 0f
        val share = (REACH * gain * (breeze + gust) + leanX.coerceIn(-0.045f, 0.045f) + gustShare).coerceIn(-0.22f, 0.22f)
        val s = Slant.of(share)
        PaintedBatchRenderer.setTransform(outer, eulerDeg = EulerAngles(0f, 0f, degrees(s.outerTurn)), scale = Vector3(s.stretch, 1 / s.stretch, 1f))
        PaintedBatchRenderer.setTransform(inner, eulerDeg = EulerAngles(0f, 0f, degrees(s.innerTurn)))
    }

    private fun degrees(radians: Float) = radians * 180f / PI.toFloat()

    companion object {
        /** Metres to the side for every metre of height, at the most. */
        const val REACH = 0.07f
    }
}
