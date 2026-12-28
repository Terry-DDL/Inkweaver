package dev.inkweaver.app.touch

import kotlin.math.sqrt

/** A visual cue for the visitor-side targets. All positions and rays share the touch targets' local frame. */
internal class NearAttention(targets: Collection<TouchTarget>) {
    private class Centre(var x: Float, var y: Float, var z: Float)

    private val centres = targets.filter { it.nearCue != null }.associateWith { Centre(it.x, it.y, it.z) }
    private var focused: TouchTarget? = null
    private var focusAt = 0f
    private var quietSince = Float.NaN
    private var idle: TouchTarget? = null
    private var idleAt = 0f
    private var idleShown = false

    fun move(target: TouchTarget, x: Float, y: Float, z: Float) {
        centres[target]?.let { it.x = x; it.y = y; it.z = z }
    }

    fun reset() {
        focused = null
        idle = null
        idleShown = false
        quietSince = Float.NaN
    }

    fun touched(at: Float) {
        quietSince = at
        idle = null
        idleShown = false
    }

    // Preserve the existing head array's horizontal direction slots, with pitch in slot 5.
    fun advance(at: Float, pointer: TouchTarget?, head: FloatArray?, defaultZ: Float) {
        if (quietSince.isNaN()) quietSince = at
        val next = pointer?.takeIf { it in centres } ?: head?.let(::lookedAt)
        if (next !== focused) {
            focused = next
            focusAt = at
        }
        if (!idleShown && at - quietSince >= 20f) {
            idle = centres.minByOrNull { (_, p) ->
                squared(p.x - (head?.getOrNull(0) ?: 0f)) +
                    squared(p.y - (head?.getOrNull(1) ?: 1.65f)) +
                    squared(p.z - (head?.getOrNull(2) ?: defaultZ))
            }?.key
            idleAt = at
            idleShown = true
        }
    }

    fun strength(target: TouchTarget, at: Float): Float {
        val hover = if (target === focused) {
            val age = at - focusAt
            0.20f * TouchNumbers.ease((age / 0.25f).coerceIn(0f, 1f)) + 0.66f * TouchReaction.nearStir(age)
        } else 0f
        val reminder = if (target === idle) 0.72f * TouchReaction.nearStir(at - idleAt) else 0f
        return maxOf(hover, reminder)
    }

    /** Resolve the SDK hover position against the same spheres that receive a tap. */
    fun targetAt(x: Float, y: Float, z: Float): TouchTarget? {
        var best = Float.POSITIVE_INFINITY
        var target: TouchTarget? = null
        for ((t, p) in centres) {
            val d2 = squared(x - p.x) + squared(y - p.y) + squared(z - p.z)
            if (d2 <= squared(t.radius + 0.002f) && d2 < best) {
                best = d2
                target = t
            }
        }
        return target
    }

    private fun lookedAt(head: FloatArray): TouchTarget? {
        if (head.size < 6) return null
        val length = sqrt(squared(head[3]) + squared(head[4]) + squared(head[5]))
        if (!length.isFinite() || length < 0.01f) return null
        var best = Float.POSITIVE_INFINITY
        var target: TouchTarget? = null
        for ((t, p) in centres) {
            val x = p.x - head[0]; val y = p.y - head[1]; val z = p.z - head[2]
            val along = (x * head[3] + y * head[5] + z * head[4]) / length
            val inside = squared(t.radius) - (squared(x) + squared(y) + squared(z) - squared(along))
            if (along <= 0f || inside < 0f) continue
            val hit = (along - sqrt(inside)).coerceAtLeast(0f)
            if (hit < best) {
                target = t
                best = hit
            }
        }
        return target
    }

    private fun squared(v: Float) = v * v
}
