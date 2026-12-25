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

/**
 * Bends weeds in a slow current without touching their vertices: feet stay on the seabed and a tip moves with its height.
 * Everything below [inner] sways together. It works for merged batches only: the SDK drops the slant from instanced copies,
 * which would lift them off the ground, so the low weeds of the fields stand still.
 */
internal class Current(parent: Entity, private val phase: Float) {
    private val outer = Entity().apply { setName("Current") }.also { parent.addChild(it) }
    val inner = Entity().apply { setName("CurrentInner") }.also { outer.addChild(it) }

    /**
     * Calm travelling wind wave across layers, or stronger sweeping gusts during storms (IW-78 3c),
     * plus a gentle push away when [leanX] is non-zero as the person or moving creature passes close by (IW-69 Point 3).
     */
    fun animate(timeSec: Float, leanX: Float = 0f, storm: Boolean = false) {
        val speed = if (storm) 1.75f else 1.0f
        val gain = if (storm) 2.3f else 1.0f
        val breeze = 0.72f * sin(timeSec * 0.58f * speed - phase * 0.9f) + 0.28f * sin(timeSec * 1.07f * speed - phase * 1.7f)
        val gust = if (storm) 0.35f * sin(timeSec * 0.29f + phase) else 0f
        val share = (REACH * gain * (breeze + gust) + leanX.coerceIn(-0.045f, 0.045f)).coerceIn(-0.19f, 0.19f)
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
