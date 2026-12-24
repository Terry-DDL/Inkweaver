package dev.inkweaver.app.form

import kotlin.math.abs

/**
 * Keeps leg counts honest without relying on any subject-name list (IW-39).
 *
 * When [declaredLegs] is provided (`0..40`), ensures drawn + mirrored legs do not exceed it by un-mirroring the closest
 * doubled mirrored pairs onto `+z` and `-z`. When [declaredLegs] is omitted, keeps the drawn count except when more than
 * two mirrored pairs stand doubled at the same place (adjacent in x within [DOUBLE_PAIR_DX]), which are split symmetrically.
 */
object LegGuard {
    const val MAX_LEGS = 40
    private const val DOUBLE_PAIR_DX = 0.35f

    fun normalize(declaredLegs: Int?, parts: List<Part>): List<Part> {
        val legIndices = parts.indices.filter { isLeg(parts[it]) }
        var total = 0
        for (idx in legIndices) total += if ((parts[idx] as Limb).mirror) 2 else 1

        val out = parts.toMutableList()
        val mirrored = legIndices.filter { (out[it] as Limb).mirror }.toMutableList()

        if (declaredLegs != null) {
            val cap = declaredLegs.coerceIn(0, MAX_LEGS)
            while (total > cap && mirrored.size >= 2) {
                val (bestA, bestB) = closestPair(out, mirrored)
                out[bestA] = withSide(out[bestA] as Limb, +1f)
                out[bestB] = withSide(out[bestB] as Limb, -1f)
                mirrored.remove(bestA)
                mirrored.remove(bestB)
                total -= 2
            }
            if (total > cap && mirrored.isNotEmpty()) {
                val idx = mirrored[0]
                val limb = out[idx] as Limb
                out[idx] = Limb(limb.nodes, limb.blend, mirror = false, move = limb.move)
            }
            return spaceNarrowLegPairs(out)
        }

        // No explicit leg count: keep drawn number unless mirrored pairs stand doubled at the same x place.
        if (total > 4) {
            while (total > 4 && mirrored.size >= 2) {
                val (bestA, bestB) = closestPair(out, mirrored)
                val dx = abs((out[bestA] as Limb).nodes[0] - (out[bestB] as Limb).nodes[0])
                if (dx > DOUBLE_PAIR_DX) break
                out[bestA] = withSide(out[bestA] as Limb, +1f)
                out[bestB] = withSide(out[bestB] as Limb, -1f)
                mirrored.remove(bestA)
                mirrored.remove(bestB)
                total -= 2
            }
        }
        return spaceNarrowLegPairs(out)
    }

    /** Spaces any mirrored leg pair whose hip z sits too close to the centre plane using the body's half-width. */
    private fun spaceNarrowLegPairs(parts: List<Part>): List<Part> {
        var maxHalfZ = 0f
        for (p in parts) {
            when (p) {
                is Ball -> if (!p.cut) maxHalfZ = maxOf(maxHalfZ, p.radii.z + abs(p.center.z))
                is Box -> maxHalfZ = maxOf(maxHalfZ, p.half.z + abs(p.center.z))
                is Limb -> if (!isLeg(p) && p.move != PartMove.STEP) {
                    var i = 2
                    while (i + 1 < p.nodes.size) { maxHalfZ = maxOf(maxHalfZ, abs(p.nodes[i]) + p.nodes[i + 1]); i += 4 }
                }
            }
        }
        if (maxHalfZ < 0.42f) return parts
        val minHipZ = (maxHalfZ * 0.60f).coerceIn(0.28f, 0.72f)
        val out = parts.toMutableList()
        for (i in out.indices) {
            val l = out[i] as? Limb ?: continue
            if (!l.mirror || (l.move != PartMove.STEP && !isLeg(l))) continue
            val hipZ = abs(l.nodes[2])
            if (hipZ >= maxHalfZ * 0.38f || hipZ >= minHipZ) continue
            val shift = minHipZ - hipZ
            val copy = l.nodes.copyOf()
            var k = 2
            while (k < copy.size) {
                val s = if (copy[k] < 0f) -1f else 1f
                copy[k] = (abs(copy[k]) + shift) * s
                k += 4
            }
            out[i] = Limb(copy, l.blend, mirror = true, move = l.move)
        }
        return out
    }

    private fun closestPair(parts: List<Part>, indices: List<Int>): Pair<Int, Int> {
        var bestA = indices[0]
        var bestB = indices[1]
        var bestDx = Float.MAX_VALUE
        for (i in indices.indices) for (j in i + 1 until indices.size) {
            val a = indices[i]; val b = indices[j]
            val dx = abs((parts[a] as Limb).nodes[0] - (parts[b] as Limb).nodes[0])
            if (dx < bestDx) { bestDx = dx; bestA = a; bestB = b }
        }
        return bestA to bestB
    }

    /** Returns a copy of [limb] placed on side [sideSign] (`+1` for `+z`, `-1` for `-z`) with `mirror = false`. */
    private fun withSide(limb: Limb, sideSign: Float): Limb {
        val copy = limb.nodes.copyOf()
        var i = 2
        while (i < copy.size) {
            copy[i] = abs(copy[i]) * sideSign
            i += 4
        }
        return Limb(copy, limb.blend, mirror = false, move = limb.move)
    }

    /** Total leg count of [parts] counting mirrored legs as two. */
    fun countLegs(parts: List<Part>): Int {
        var c = 0
        for (p in parts) if (isLeg(p)) c += if ((p as Limb).mirror) 2 else 1
        return c
    }

    internal fun isLeg(part: Part): Boolean {
        if (part !is Limb) return false
        val n = part.nodes.size / 4
        if (n < 2) return false
        val startY = part.nodes[1]
        val endY = part.nodes[(n - 1) * 4 + 1]
        return startY - endY > 0.35f && startY > 0.45f && endY < 0.45f
    }
}
