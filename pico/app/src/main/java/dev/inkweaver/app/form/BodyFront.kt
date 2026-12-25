package dev.inkweaver.app.form

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Horizontal frame mapping a drawing's true front angle (`atan2(z, x)`) onto canonical `+x`,
 * and back again. Lets rigging, bending, and posture math stay in one canonical frame for any facing angle (IW-56).
 */
class BodyFrame(val frontAngle: Float) {
    private val c = cos(frontAngle)
    private val s = sin(frontAngle)

    /** Rotates a horizontal design-space vector into canonical `+x`-front space. */
    fun toCanonX(x: Float, z: Float): Float = x * c + z * s
    fun toCanonZ(x: Float, z: Float): Float = -x * s + z * c

    /** Rotates a horizontal canonical `+x`-front vector back into design space. */
    fun toDesignX(cx: Float, cz: Float): Float = cx * c - cz * s
    fun toDesignZ(cx: Float, cz: Float): Float = cx * s + cz * c

    /** Converts packed `(x, y, z, ...)` positions in place from design space to canonical space. */
    fun toCanonInPlace(pos: FloatArray) {
        if (s == 0f && c == 1f) return
        var i = 0
        while (i + 2 < pos.size) {
            val x = pos[i]; val z = pos[i + 2]
            pos[i] = x * c + z * s
            pos[i + 2] = -x * s + z * c
            i += 3
        }
    }

    /** Converts packed `(x, y, z, ...)` positions in place from canonical space back to design space. */
    fun toDesignInPlace(pos: FloatArray) {
        if (s == 0f && c == 1f) return
        var i = 0
        while (i + 2 < pos.size) {
            val cx = pos[i]; val cz = pos[i + 2]
            pos[i] = cx * c - cz * s
            pos[i + 2] = cx * s + cz * c
            i += 3
        }
    }

    companion object {
        val IDENTITY = BodyFrame(0f)
    }
}

/** Finds which horizontal angle `atan2(z, x)` a drawing faces (IW-56). */
object BodyFront {
    /** True when the design carries eye details. */
    fun hasEyes(design: FormDesign?): Boolean = design?.details?.any { it is Eye } == true

    /**
     * Returns the design's front angle in radians (`atan2(z, x)`):
     * 1. Eyes relative to body centre and where they look (averaged horizontally across mirrored pairs too).
     * 2. Else the end of the longest non-leg, non-flap limb chain relative to body centre.
     * 3. Else `0f` (`+x`).
     */
    fun angle(design: FormDesign): Float {
        var sumX = 0f; var sumZ = 0f; var volSum = 0f
        for (p in design.parts) {
            when (p) {
                is Limb -> for (i in p.nodes.indices step 4) {
                    val w = (p.nodes[i + 3] * p.nodes[i + 3]).coerceAtLeast(1e-4f)
                    sumX += p.nodes[i] * w
                    sumZ += if (p.mirror) 0f else p.nodes[i + 2] * w
                    volSum += w
                }
                is Ball -> if (!p.cut) {
                    val w = (p.radii.x * p.radii.y * p.radii.z).coerceAtLeast(1e-4f)
                    sumX += p.center.x * w
                    sumZ += if (p.mirror) 0f else p.center.z * w
                    volSum += w
                }
                is Box -> {
                    val w = (p.half.x * p.half.y * p.half.z).coerceAtLeast(1e-4f)
                    sumX += p.center.x * w
                    sumZ += if (p.mirror) 0f else p.center.z * w
                    volSum += w
                }
            }
        }
        val cx = if (volSum > 1e-5f) sumX / volSum else 0f
        val cz = if (volSum > 1e-5f) sumZ / volSum else 0f

        val eyes = design.details.filterIsInstance<Eye>()
        if (eyes.isNotEmpty()) {
            var posX = 0f; var posZ = 0f
            var dirX = 0f; var dirZ = 0f
            var n = 0
            for (e in eyes) {
                val ex = e.center.x - cx
                val ez = if (e.mirror) 0f else (e.center.z - cz)
                val gx = e.look.x
                val gz = if (e.mirror) 0f else e.look.z
                posX += ex; posZ += ez
                dirX += gx; dirZ += gz
                n++
            }
            posX /= n; posZ /= n
            dirX /= n; dirZ /= n
            val posLen = hypot(posX, posZ)
            val dirLen = hypot(dirX, dirZ)
            if (posLen > 0.08f && dirLen > 0.08f) {
                val px = posX / posLen; val pz = posZ / posLen
                val dx = dirX / dirLen; val dz = dirZ / dirLen
                // Prefer where the eyes sit relative to body centre when gaze mostly agrees; snap cleanly for cardinal fronts.
                val bx = if (px * dx + pz * dz > -0.2f) px * 0.65f + dx * 0.35f else px
                val bz = if (px * dx + pz * dz > -0.2f) pz * 0.65f + dz * 0.35f else pz
                return snapCardinal(atan2(bz, bx))
            }
            if (posLen > 0.08f) return snapCardinal(atan2(posZ, posX))
            if (dirLen > 0.08f) return snapCardinal(atan2(dirZ, dirX))
        }

        // Fallback: longest non-leg, non-flap limb span relative to body centre.
        var bestLen = 0f
        var bestX = 0f; var bestZ = 0f
        for (p in design.parts) {
            if (p !is Limb || p.mirror || p.move == PartMove.STEP || p.move == PartMove.FLAP) continue
            val count = p.nodes.size / 4
            if (count < 2) continue
            val x0 = p.nodes[0]; val z0 = p.nodes[2]
            val x1 = p.nodes[(count - 1) * 4]; val z1 = p.nodes[(count - 1) * 4 + 2]
            val span = hypot(x1 - x0, z1 - z0)
            if (span > bestLen) {
                bestLen = span
                val d0 = hypot(x0 - cx, z0 - cz)
                val d1 = hypot(x1 - cx, z1 - cz)
                if (d0 >= d1) { bestX = x0 - cx; bestZ = z0 - cz } else { bestX = x1 - cx; bestZ = z1 - cz }
            }
        }
        if (bestLen > 0.25f && hypot(bestX, bestZ) > 0.08f) {
            return snapCardinal(atan2(bestZ, bestX))
        }
        return 0f
    }

    /** Snaps angles within ~12 degrees of +x, -x, +z, -z so side-view drawings stay exact. */
    private fun snapCardinal(a: Float): Float {
        val tol = 0.21f
        val halfPi = (Math.PI * 0.5).toFloat()
        val pi = Math.PI.toFloat()
        return when {
            kotlin.math.abs(a) < tol -> 0f
            kotlin.math.abs(a - halfPi) < tol -> halfPi
            kotlin.math.abs(a + halfPi) < tol -> -halfPi
            kotlin.math.abs(a - pi) < tol || kotlin.math.abs(a + pi) < tol -> pi
            else -> a
        }
    }
}
