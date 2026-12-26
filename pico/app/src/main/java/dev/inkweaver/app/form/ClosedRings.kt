package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/** Close nearly complete chains before standing and mesh generation. */
internal object ClosedRings {
    fun close(design: FormDesign): FormDesign {
        val closedParts = design.parts.map { if (it is Limb) closeLimb(it) else it }
        val closedDetails = design.details.map { if (it is Line) closeLine(it) else it }
        val closedOthers = design.others.map(::close)
        if (closedParts.indices.all { closedParts[it] === design.parts[it] } &&
            closedDetails.indices.all { closedDetails[it] === design.details[it] } &&
            closedOthers.indices.all { closedOthers[it] === design.others[it] }
        ) return design
        return with(design) {
            FormDesign(name, story, kind, viewDistance, skin, closedParts, closedDetails, world, nature, life, declaredLegs,
                closedOthers, atX, atZ, drawnLines)
        }
    }

    private fun closeLine(line: Line): Line {
        if (!needsJoin(line.points, line.radius)) return line
        return Line(line.points + line.points.first(), line.radius, line.color, line.mirror).also { it.tag = line.tag }
    }

    private fun closeLimb(limb: Limb): Limb {
        val n = limb.nodes
        if (n.size < 16) return limb
        val points = n.indices.step(4).map { P3(n[it], n[it + 1], n[it + 2]) }
        if (!needsJoin(points, (n[3] + n.last()) * 0.5f)) return limb
        return Limb(n + n.copyOfRange(0, 4), limb.blend, limb.mirror, limb.move, limb.color, limb.pattern)
            .also { it.tag = limb.tag }
    }

    private fun needsJoin(points: List<P3>, radius: Float): Boolean {
        if (points.size < 4) return false
        val start = points.first()
        val gap = length(delta(points.last(), start))
        if (gap == 0f) return false

        // Use three widely separated points to estimate the ring plane and centre.
        val offsets = points.map { delta(it, start) }
        val chord = offsets.maxBy { dot(it, it) }
        val size = length(chord)
        if (size <= 0f) return false
        val u = scaled(chord, 1f / size)
        val third = offsets.maxBy { length(DetailBuilder.cross(u, it)) }
        val normal = DetailBuilder.cross(u, third)
        val height = length(normal)
        // A doubled-back stroke also has a small gap but encloses almost nothing.
        if (height <= 0.05f * size) return false
        if (gap < 1.5f * radius) return true

        val axis = scaled(normal, 1f / height)
        if (offsets.any { abs(dot(it, axis)) > 0.1f * size }) return false
        val v = DetailBuilder.cross(axis, u)
        val centreX = size * 0.5f
        val centreY = (dot(third, third) * 0.5f - dot(third, u) * centreX) / height
        val angles = offsets.map { atan2(dot(it, v) - centreY, dot(it, u) - centreX) }
        var sweep = 0f
        val pi = PI.toFloat()
        for (i in 1 until angles.size) {
            val change = angles[i] - angles[i - 1]
            sweep += when {
                change > pi -> change - 2f * pi
                change < -pi -> change + 2f * pi
                else -> change
            }
        }
        return abs(sweep) > 5f * pi / 3f
    }

    private fun delta(a: P3, b: P3) = P3(a.x - b.x, a.y - b.y, a.z - b.z)
    private fun scaled(p: P3, s: Float) = P3(p.x * s, p.y * s, p.z * s)
    private fun dot(a: P3, b: P3) = a.x * b.x + a.y * b.y + a.z * b.z
    private fun length(p: P3) = sqrt(dot(p, p))
}
