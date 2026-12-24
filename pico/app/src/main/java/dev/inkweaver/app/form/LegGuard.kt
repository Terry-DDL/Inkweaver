package dev.inkweaver.app.form

import kotlin.math.abs

/**
 * Prevents the AI from turning a side-view four-legged animal into six or eight legs by mirroring every drawn leg (IW-32C).
 * On land (not underwater), when a creature has no hint of an insect/many-legged animal and its drawn + mirrored legs exceed
 * four, pairs mirrored legs that stand beside each other in x: one keeps +|z| and the other flips to -|z|, both un-mirrored,
 * so every pair keeps one leg on each side (front and back).
 */
object LegGuard {
    private val MANY_LEGGED = Regex(
        "\\b(insect|bug|spider|tarantula|ant|bee|beetle|crab|lobster|shrimp|octopus|squid|scorpion|centipede|millipede|mantis|grasshopper|butterfly|moth|wasp|cricket|dragonfly|caterpillar|ladybug|roach|cockroach|aphid|flea|tick|mite|arthropod)\\b",
        RegexOption.IGNORE_CASE,
    )

    fun normalize(kind: DesignKind, setting: Setting?, name: String, story: String, parts: List<Part>): List<Part> {
        if (kind != DesignKind.CREATURE || setting == Setting.UNDERWATER) return parts
        if (MANY_LEGGED.containsMatchIn(name) || MANY_LEGGED.containsMatchIn(story)) return parts

        val legIndices = parts.indices.filter { isLeg(parts[it]) }
        var total = 0
        for (idx in legIndices) total += if ((parts[idx] as Limb).mirror) 2 else 1
        if (total <= 4) return parts

        val out = parts.toMutableList()
        val mirrored = legIndices.filter { (parts[it] as Limb).mirror }.toMutableList()
        while (total > 4 && mirrored.size >= 2) {
            // Find the two mirrored legs closest in x (one front or back pair drawn on the same side).
            var bestA = mirrored[0]
            var bestB = mirrored[1]
            var bestDx = Float.MAX_VALUE
            for (i in mirrored.indices) for (j in i + 1 until mirrored.size) {
                val a = mirrored[i]; val b = mirrored[j]
                val dx = abs((out[a] as Limb).nodes[0] - (out[b] as Limb).nodes[0])
                if (dx < bestDx) { bestDx = dx; bestA = a; bestB = b }
            }
            val la = out[bestA] as Limb
            val lb = out[bestB] as Limb
            // Put one leg on +|z| and the other on -|z| at the same distance so both sides stay symmetric.
            out[bestA] = withSide(la, +1f)
            out[bestB] = withSide(lb, -1f)
            mirrored.remove(bestA)
            mirrored.remove(bestB)
            total -= 2
        }
        // Edge case: odd single mirrored leg still pushes total > 4 (e.g. 3 unmirrored + 1 mirrored = 5).
        if (total > 4 && mirrored.isNotEmpty()) {
            val idx = mirrored[0]
            val limb = out[idx] as Limb
            out[idx] = Limb(limb.nodes, limb.blend, mirror = false, move = limb.move)
        }
        return out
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
