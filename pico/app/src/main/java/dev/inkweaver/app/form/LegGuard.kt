package dev.inkweaver.app.form

/**
 * Prevents the AI from turning a side-view four-legged animal into six or eight legs by mirroring every drawn leg (IW-32C).
 * On land (not underwater), when a creature has no hint of an insect/many-legged animal and its drawn + mirrored legs exceed
 * four, removes mirroring from mirrored leg parts until at most four legs remain.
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
        // Un-mirror mirrored legs until total <= 4, preferring pairs that stand beside each other in x.
        val mirrored = legIndices.filter { (parts[it] as Limb).mirror }.toMutableList()
        while (total > 4 && mirrored.isNotEmpty()) {
            val pick = if (mirrored.size >= 2) {
                var bestA = mirrored[0]
                var bestB = mirrored[1]
                var bestDx = Float.MAX_VALUE
                for (i in mirrored.indices) for (j in i + 1 until mirrored.size) {
                    val a = mirrored[i]; val b = mirrored[j]
                    val dx = kotlin.math.abs((parts[a] as Limb).nodes[0] - (parts[b] as Limb).nodes[0])
                    if (dx < bestDx) { bestDx = dx; bestA = a; bestB = b }
                }
                if (total >= 6) listOf(bestA, bestB) else listOf(bestA)
            } else listOf(mirrored[0])
            for (idx in pick) {
                val limb = out[idx] as Limb
                if (limb.mirror && total > 4) {
                    out[idx] = Limb(limb.nodes, limb.blend, mirror = false)
                    total--
                }
                mirrored.remove(idx)
            }
        }
        return out
    }

    /** Total leg count of [parts] counting mirrored legs as two. */
    fun countLegs(parts: List<Part>): Int {
        var c = 0
        for (p in parts) if (isLeg(p)) c += if ((p as Limb).mirror) 2 else 1
        return c
    }

    private fun isLeg(part: Part): Boolean {
        if (part !is Limb) return false
        val n = part.nodes.size / 4
        if (n < 2) return false
        val startY = part.nodes[1]
        val endY = part.nodes[(n - 1) * 4 + 1]
        return startY - endY > 0.35f && startY > 0.45f && endY < 0.45f
    }
}
