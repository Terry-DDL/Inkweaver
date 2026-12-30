package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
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
