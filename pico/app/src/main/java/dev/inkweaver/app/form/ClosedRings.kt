package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.sqrt

/** Close nearly complete chains and fill narrow holes in solid clay before meshing. */
internal object ClosedRings {
    fun close(design: FormDesign): FormDesign {
        val joinedParts = design.parts.map { if (it is Limb) closeLimb(it) else it }
        val closedParts = joinedParts + if (
            design.kind in setOf(DesignKind.OBJECT, DesignKind.ABSTRACT) &&
            design.life?.motion?.carry != MotionCarry.ROLL
        ) fillings(joinedParts) else emptyList()
        val closedDetails = design.details.map { if (it is Line) closeLine(it) else it }
        val closedOthers = design.others.map(::close)
        if (closedParts.size == design.parts.size && closedParts.indices.all { closedParts[it] === design.parts[it] } &&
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

    private data class End(val limb: Int, val offset: Int)

    private fun fillings(parts: List<Part>): List<Ball> {
        val strokes = parts.filterIsInstance<Limb>().filter { it.move == null }
        val ends = strokes.indices.flatMap { i -> listOf(End(i, 0), End(i, strokes[i].nodes.size - 4)) }
        val joins = ends.associateWith { a ->
            val first = strokes[a.limb]
            ends.filter { b ->
                val second = strokes[b.limb]
                a != b && first.mirror == second.mirror && first.tag == second.tag &&
                    first.color == second.color && first.pattern == second.pattern &&
                    length(delta(point(first.nodes, a.offset), point(second.nodes, b.offset))) <=
                    0.5f * minOf(first.nodes[a.offset + 3], second.nodes[b.offset + 3])
            }.singleOrNull()
        }
        val visited = mutableSetOf<Int>()
        val filled = mutableListOf<Ball>()
        for (i in strokes.indices) {
            val start = End(i, 0)
            var entry = start
            val nodes = mutableListOf<Float>()
            while (visited.add(entry.limb)) {
                val n = strokes[entry.limb].nodes
                val exit = End(entry.limb, n.size - 4 - entry.offset)
                val order = if (entry.offset == 0) n.indices step 4 else (n.size - 4 downTo 0 step 4)
                for (at in order) for (j in 0..3) nodes += n[at + j]
                val next = joins[exit] ?: break
                if (joins[next] != exit) break
                if (next == start) {
                    val loop = nodes.toFloatArray()
                    val style = strokes[i]
                    filled += fill(loop, style, parts, DesignParser.MAX_PARTS - parts.size - filled.size)
                    break
                }
                entry = next
            }
        }
        return filled
    }

    private fun fill(nodes: FloatArray, style: Limb, parts: List<Part>, budget: Int): List<Ball> {
        if (nodes.size < 16 || budget <= 0) return emptyList()
        val origin = point(nodes, 0)
        val offsets = nodes.indices.step(4).map { delta(point(nodes, it), origin) }
        val plane = plane(offsets) ?: return emptyList()
        val radius = nodes.indices.step(4).map { nodes[it + 3] }.average().toFloat()
        if (offsets.any { abs(dot(it, plane.normal)) > radius * 0.5f }) return emptyList()
        val polygon = offsets.map { dot(it, plane.u) to dot(it, plane.v) }
        val minX = polygon.minOf { it.first }; val maxX = polygon.maxOf { it.first }
        val minY = polygon.minOf { it.second }; val maxY = polygon.maxOf { it.second }
        val nx = ceil((maxX - minX) / (radius / 4f)).toInt().coerceIn(1, 64)
        val ny = ceil((maxY - minY) / (radius / 4f)).toInt().coerceIn(1, 64)
        val stepX = (maxX - minX) / nx
        val stepY = (maxY - minY) / ny
        val rim = Limb(nodes + nodes.copyOfRange(0, 4), style.blend, false)
        val holes = mutableListOf<Pair<P3, Float>>()
        for (row in 0 until ny) {
            val y = minY + (row + 0.5f) * stepY
            val edges = polygon.indices.mapNotNull { j ->
                val (ax, ay) = polygon[j]
                val (bx, by) = polygon[(j + 1) % polygon.size]
                if ((ay > y) == (by > y)) null else ax + (bx - ax) * (y - ay) / (by - ay)
            }
            for (col in 0 until nx) {
                val x = minX + (col + 0.5f) * stepX
                if (edges.count { it > x } % 2 == 0) continue
                val q = P3(origin.x + x * plane.u.x + y * plane.v.x, origin.y + x * plane.u.y + y * plane.v.y,
                    origin.z + x * plane.u.z + y * plane.v.z)
                val gap = Anatomy.distance(rim, q)
                if (gap <= 0f) continue
                if (parts.any { it is Ball && it.cut && Anatomy.distance(it, q) < radius }) return emptyList()
                if (parts.any { !(it is Ball && it.cut) && Anatomy.distance(it, q) <= 0f }) continue
                // Gap and rim radius are both half widths. A clear opening wider than the clay stays open.
                if (gap > radius) return emptyList()
                holes += q to gap
            }
        }
        val fill = mutableListOf<Ball>()
        for ((q, gap) in holes.sortedByDescending { it.second }) {
            if (fill.any { Anatomy.distance(it, q) <= -maxOf(stepX, stepY) * 0.5f }) continue
            if (fill.size >= budget) return emptyList()
            val r = minOf(radius, gap + radius * 0.5f)
            fill += Ball(q, P3(r, r, r), false, style.blend, style.mirror, style.color, style.pattern)
                .also { it.tag = style.tag }
        }
        return fill
    }

    private fun point(n: FloatArray, i: Int) = P3(n[i], n[i + 1], n[i + 2])

    private data class Plane(val u: P3, val v: P3, val normal: P3, val size: Float, val third: P3, val height: Float)

    private fun plane(offsets: List<P3>): Plane? {
        val chord = offsets.maxBy { dot(it, it) }
        val size = length(chord)
        if (size <= 0f) return null
        val u = scaled(chord, 1f / size)
        val third = offsets.maxBy { length(DetailBuilder.cross(u, it)) }
        val cross = DetailBuilder.cross(u, third)
        val height = length(cross)
        // A doubled-back stroke encloses almost nothing.
        if (height <= 0.05f * size) return null
        val normal = scaled(cross, 1f / height)
        return Plane(u, DetailBuilder.cross(normal, u), normal, size, third, height)
    }

    private fun needsJoin(points: List<P3>, radius: Float): Boolean {
        if (points.size < 4) return false
        val start = points.first()
        val gap = length(delta(points.last(), start))
        if (gap == 0f) return false

        // Use three widely separated points to estimate the ring plane and centre.
        val offsets = points.map { delta(it, start) }
        val (u, v, normal, size, third, height) = plane(offsets) ?: return false
        if (gap < 1.5f * radius) return true

        if (offsets.any { abs(dot(it, normal)) > 0.1f * size }) return false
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
