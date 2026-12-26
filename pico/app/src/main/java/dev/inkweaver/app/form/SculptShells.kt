package dev.inkweaver.app.form

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** How much wider than a leg's head the trunk may be over it where the head cannot sink in: under a tenth. */
private const val HAUNCH = 1.1f
/** How far, in its own thickness, a leg's head may move in from where the leg was drawn to begin. */
private const val SINK = 1.2f
/** How many more triangles the shells may have than the one skin. */
private const val MORE = 1.1f

/** One walking leg, one side of it: where it turns, how thick it is there, and the joints it runs along. */
private class ShellLeg(val selected: WalkingLeg, val nodes: FloatArray) {
    val limb get() = selected.limb
    val side get() = selected.identity.side
    val hipX = nodes[0]; val hipY = nodes[1]; val hipZ = nodes[2] * side
    /** The thickness drawn at the hip, not that of the muscle shaped over it, so no haunch stands out of the body. */
    val radius = min(nodes[3], limb.nodes[3])
    /** Halfway from the hip to the end of the leg: what is under this is at the foot. */
    val footLine = (nodes[1] + nodes[nodes.size - 3]) * 0.5f
    val length = (1 until nodes.size / 4).sumOf { i ->
        val a = i * 4 - 4; val b = i * 4
        sqrt((nodes[b] - nodes[a]).let { it * it } + (nodes[b + 1] - nodes[a + 1]).let { it * it } + (nodes[b + 2] - nodes[a + 2]).let { it * it }).toDouble()
    }.toFloat()

    /** How far (x, y, z) is from the leg below its upper third, less the leg's own thickness there. */
    fun below(x: Float, y: Float, z: Float): Float {
        var best = Float.MAX_VALUE
        var run = 0f
        for (i in 0 until nodes.size / 4 - 1) {
            val a = i * 4; val b = a + 4
            val dx = nodes[b] - nodes[a]; val dy = nodes[b + 1] - nodes[a + 1]; val dz = (nodes[b + 2] - nodes[a + 2]) * side
            val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-6f)
            val from = ((length * 0.35f - run) / len).coerceIn(0f, 1f)
            run += len
            if (run <= length * 0.35f) continue
            val t = (((x - nodes[a]) * dx + (y - nodes[a + 1]) * dy + (z - nodes[a + 2] * side) * dz) / (len * len)).coerceIn(from, 1f)
            val px = x - nodes[a] - t * dx; val py = y - nodes[a + 1] - t * dy; val pz = z - nodes[a + 2] * side - t * dz
            best = min(best, sqrt(px * px + py * py + pz * pz) - (nodes[a + 3] + (nodes[b + 3] - nodes[a + 3]) * t))
        }
        return best
    }
}

/** A foot reaches this many times its own size from the leg it belongs to. */
private const val FOOT_REACH = 1.6f

/**
 * The same clay as the one skin, cut into the trunk and each leg by itself. Null where there is no trunk to hang legs
 * on, or the shells cannot be had within the triangles.
 */
internal fun Sculptor.shells(
    parts: List<Part>,
    walking: List<WalkingLeg>,
    /** The one skin of all [parts], and its values as they were poured. */
    skin: SculptField,
    poured: FloatArray,
    budget: Int,
    most: Int,
    color: Int,
    cancel: CancelCheck,
    sharp: Boolean,
    ctx: OrganicContext,
): Sculpture? {
    val legs = walking.map { selected ->
        val limb = selected.limb
        ShellLeg(selected, StandingLeg.of(limb, limb.nodes, ctx, 0f).chain ?: limb.nodes)
    }
    if (legs.isEmpty()) return null

    // What was drawn about the lower leg (a foot, a hoof, a shin guard) goes with that leg.
    val trunkParts = ArrayList<Part>()
    val worn = List(legs.size) { ArrayList<Part>() }
    // Which mirrored parts each leg wears, and whether it wears or lacks anything its mirror image does not.
    val pairs = List(legs.size) { ArrayList<Int>() }
    val lopsided = BooleanArray(legs.size)
    for ((n, p) in parts.withIndex()) {
        val sides = walking.filter { it.identity.partIndex == n }
        if (sides.isNotEmpty()) {
            if (p.mirror && sides.size == 1) trunkParts.add(oneSide(p, -sides.single().identity.side))
            continue
        }
        if (p is Ball && p.cut) {
            trunkParts.add(p); worn.forEach { it.add(p) }
            if (!p.mirror && p.center.z != 0f) lopsided.fill(true)
            continue
        }
        fun owner(m: Float): Int {
            val c: FloatArray
            val size: Float
            when (p) {
                is Ball -> { c = floatArrayOf(p.center.x, p.center.y, p.center.z); size = (p.radii.x + p.radii.y + p.radii.z) / 3f }
                is Box -> { c = floatArrayOf(p.center.x, p.center.y, p.center.z); size = (p.half.x + p.half.y + p.half.z) / 3f }
                is Limb -> {
                    val n = p.nodes.size / 4
                    c = FloatArray(3) { a -> (0 until n).sumOf { p.nodes[it * 4 + a].toDouble() }.toFloat() / n }
                    size = (0 until n).maxOf { i -> sqrt((0..2).sumOf { a -> (p.nodes[i * 4 + a] - c[a]).toDouble().let { it * it } }).toFloat() + p.nodes[i * 4 + 3] }
                }
            }
            var best = -1
            var near = Float.MAX_VALUE
            for ((i, leg) in legs.withIndex()) {
                if (size > 0.5f * leg.length) continue
                val d = leg.below(c[0], c[1], c[2] * m)
                // A small piece low on a leg is its foot, also where standing or a longer leg has moved the leg from
                // under it (IW-175): it goes with that leg and never stays with the trunk.
                val foot = size < 0.25f * leg.length && c[1] < leg.footLine
                if (d < near && d < (if (foot) FOOT_REACH else 0.5f) * size) { near = d; best = i }
            }
            return best
        }
        val own = owner(1f)
        val image = if (p.mirror) owner(-1f) else -1
        if (own < 0 && image < 0) { trunkParts.add(p); continue }
        for ((m, to) in if (p.mirror) listOf(1f to own, -1f to image) else listOf(1f to own)) {
            val one = if (p.mirror) oneSide(p, m) else p
            if (to < 0) trunkParts.add(one) else {
                worn[to].add(one)
                if (p.mirror) pairs[to].add(n) else lopsided[to] = true
            }
        }
    }
    if (trunkParts.none { it !is Ball || !it.cut }) return null

    // What is shaped to the front is a mirror image only where the front lies along x.
    val straight = ctx.frontZ == 0f && ctx.bodyFwdZ == 0f
    var step = skin.step
    repeat(6) {
        val bareShapes = shapes(trunkParts, step, ctx)
        val bare = fill(bareShapes, step, cancel)
        val swell = ArrayList<Shape>()
        // Where each leg turns: inside the trunk if the trunk is thick enough there.
        val heads = legs.map { sunk(bare, it, max(it.radius, step), step) }
        for ((i, leg) in legs.withIndex()) {
            val r = max(leg.radius, step)
            val (x, y, z) = heads[i]
            // Over the head by a share of its own thickness, and never by less than the clay's grain can hold.
            val over = r + max(r * (HAUNCH - 1f), step * 0.6f)
            // A head that lies deep in the trunk needs no haunch at all.
            if (bare.sample(x, y, z) <= -over) continue
            // The slope runs out before the next leg's, so many thick legs make no band.
            val apart = heads.indices.filter { it != i }.minOfOrNull { j ->
                sqrt((x - heads[j][0]).let { it * it } + (y - heads[j][1]).let { it * it } + (z - heads[j][2]).let { it * it })
            } ?: Float.MAX_VALUE
            val slope = min(r * 0.6f, max(step * 0.5f, (apart - 2f * over) * 0.5f))
            // A leg drawn beside the body and not in it is joined to it, so that its haunch is no island.
            if (bare.sample(x, y, z) > 0f) {
                var t = 0.05f
                while (t < 1f && bare.sample(x + (ctx.coreX - x) * t, y + (ctx.coreY - y) * t, z * (1f - t)) > 0f) t += 0.05f
                val join = floatArrayOf(x, y, z, over, x + (ctx.coreX - x) * t, y + (ctx.coreY - y) * t, z * (1f - t), over)
                swell.add(CurvedLimb(join, step, r * 0.5f, false))
            }
            swell.add(Ellipsoid(P3(x, y, z), P3(over, over, over), step, slope, false))
        }
        val added = swell.map { it to false }
        // [s] with the haunches: added to what was [made] of it already, unless a cut or a wider grid forbids that.
        fun swelled(s: Shapes, made: SculptField?, values: FloatArray?): SculptField {
            val all = Shapes(s.solids + swell, s.cuts, s.ordered.filter { !it.second } + added + s.ordered.filter { it.second })
            if (made == null || values == null || s.cuts.isNotEmpty() || !Grid(all, step).holds(made)) return fill(all, step, cancel)
            val field = SculptField(made.nx, made.ny, made.nz, made.originX, made.originY, step, made.zeroLayer, values.copyOf())
            pour(field, added, cancel)
            return field
        }
        val trunk = swelled(bareShapes, bare, bare.values)
        closeDiagonals(trunk, cancel)
        var last: SculptField? = null
        val fields = legs.mapIndexed { i, leg ->
            // The other side of a pair is the same clay seen in the mirror, where head and what is worn agree.
            val other = last?.takeIf {
                leg.side < 0 && legs[i - 1].limb === leg.limb && !lopsided[i] && !lopsided[i - 1] && pairs[i] == pairs[i - 1] &&
                    (straight || pairs[i].isEmpty()) &&
                    heads[i][0] == heads[i - 1][0] && heads[i][1] == heads[i - 1][1] && heads[i][2] == -heads[i - 1][2]
            }
            val r = max(leg.radius, step)
            val whole = shapes(listOf(leg.limb), step, ctx, spined = false)
            val dressed = shapes(worn[i], step, ctx, spined = false)
            val limb = whole.solids.map { if (leg.limb.mirror) OneSide(it, leg.side) else it }
            val (x, y, z) = heads[i]
            val head = Ellipsoid(P3(x, y, z), P3(r, r, r), step, 0.001f, false)
            // The neck of the leg, from the sunk head to where it was drawn to begin.
            val neck = CurvedLimb(floatArrayOf(x, y, z, r, leg.hipX, leg.hipY, leg.hipZ, r), step, 0.001f, false)
            val solids = limb + dressed.solids + head + neck
            val own = Shapes(solids, dressed.cuts, solids.map { it to false } + dressed.cuts.map { it to true })
            val field = if (other != null) mirrored(other, Grid(own, step), step) else {
                fill(own, step, cancel).also { roundHead(it, leg, heads[i], r) }
            }
            last = if (leg.side > 0) SculptField(field.nx, field.ny, field.nz, field.originX, field.originY, step, field.zeroLayer, field.values.copyOf()) else null
            closeDiagonals(field, cancel)
            field
        }
        val total = triangles(trunk) + fields.sumOf { triangles(it) }
        val allowed = min(budget * MORE, most.toFloat())
        if (total <= allowed) {
            val meshes = (listOf(trunk) + fields).map { surface(it, color, cancel, sharp, organic = true) ?: return null }
            val union = swelled(shapes(parts, step, ctx), skin.takeIf { step == it.step }, poured)
            closeDiagonals(union, cancel)
            return joined(meshes, union, trunk, legs, heads, fields, step)
        }
        step *= sqrt(total / allowed) * 1.02f
    }
    return null
}

private fun Grid.holds(f: SculptField) =
    nx == f.nx && ny == f.ny && nz == f.nz && zero == f.zeroLayer && ox == f.originX && oy == f.originY

/** [of] seen in the mirror, on the [grid] of the mirrored shapes. Layers that only one of the two has are empty. */
private fun mirrored(of: SculptField, grid: Grid, step: Float): SculptField {
    check(grid.nx == of.nx && grid.ny == of.ny && grid.ox == of.originX && grid.oy == of.originY)
    val layer = of.nx * of.ny
    val values = FloatArray(layer * grid.nz) { 1f }
    for (k in 0 until grid.nz) {
        val from = of.zeroLayer + grid.zero - k
        if (from in 0 until of.nz) of.values.copyInto(values, k * layer, from * layer, (from + 1) * layer)
    }
    return SculptField(grid.nx, grid.ny, grid.nz, grid.ox, grid.oy, step, grid.zero, values)
}

internal fun oneSide(p: Part, m: Float): Part = when (p) {
    is Ball -> Ball(P3(p.center.x, p.center.y, p.center.z * m), p.radii, p.cut, p.blend, false, p.color, p.pattern)
    is Box -> Box(P3(p.center.x, p.center.y, p.center.z * m), p.half, p.round, p.yaw * m, p.blend, false, p.taperX, p.taperZ, p.shiftX, p.shiftZ * m, p.color, p.pattern)
    is Limb -> Limb(FloatArray(p.nodes.size) { if (it % 4 == 2) p.nodes[it] * m else p.nodes[it] }, p.blend, false, p.move, p.color, p.pattern)
}.also { it.tag = p.tag }

/**
 * The point a leg turns about: from where it was drawn to begin, moved into the trunk until a head of radius [r] is
 * covered, up to [SINK] times that. Each move goes the shortest way in, and stops where the trunk gets no deeper.
 */
private fun sunk(trunk: SculptField, leg: ShellLeg, r: Float, step: Float): FloatArray {
    val p = floatArrayOf(leg.hipX, leg.hipY, leg.hipZ)
    val deep = r + max(r * (HAUNCH - 1f), step * 0.6f)
    val e = step
    var at = trunk.sample(p[0], p[1], p[2])
    var gone = 0f
    while (at > -deep && gone < SINK * r) {
        val gx = trunk.sample(p[0] + e, p[1], p[2]) - trunk.sample(p[0] - e, p[1], p[2])
        val gy = trunk.sample(p[0], p[1] + e, p[2]) - trunk.sample(p[0], p[1] - e, p[2])
        val gz = trunk.sample(p[0], p[1], p[2] + e) - trunk.sample(p[0], p[1], p[2] - e)
        val g = sqrt(gx * gx + gy * gy + gz * gz)
        if (g < 1e-6f) break
        val move = step * 0.5f
        val x = p[0] - gx / g * move; val y = p[1] - gy / g * move; val z = p[2] - gz / g * move
        val there = trunk.sample(x, y, z)
        if (there >= at) break
        p[0] = x; p[1] = y; p[2] = z; at = there; gone += move
    }
    return p
}

/** Ends the leg's clay in a half ball about the hip: nothing of it sticks out behind the point it turns about. */
private fun roundHead(field: SculptField, leg: ShellLeg, head: FloatArray, r: Float) {
    var dx = leg.nodes[4] - head[0]; var dy = leg.nodes[5] - head[1]; var dz = leg.nodes[6] * leg.side - head[2]
    val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-6f)
    dx /= len; dy /= len; dz /= len
    val f = field.values
    for (k in 0 until field.nz) for (j in 0 until field.ny) for (i in 0 until field.nx) {
        val px = field.originX + i * field.step - head[0]
        val py = field.originY + j * field.step - head[1]
        val pz = field.z(k) - head[2]
        val d = sqrt(px * px + py * py + pz * pz)
        if (d > 2.5f * r) continue
        val at = field.index(i, j, k)
        f[at] = min(d - r, max(f[at], -(px * dx + py * dy + pz * dz)))
    }
}

/** The shells as one mesh. Near the haunch a leg takes the normals of the whole body at rest, so no edge shows. */
private fun joined(
    meshes: List<FormMesh>,
    union: SculptField,
    trunk: SculptField,
    legs: List<ShellLeg>,
    heads: List<FloatArray>,
    fields: List<SculptField>,
    step: Float,
): Sculpture {
    val count = meshes.sumOf { it.vertexCount }
    val positions = FloatArray(count * 3)
    val normals = FloatArray(count * 3)
    val colors = FloatArray(count * 3)
    val indices = IntArray(meshes.sumOf { it.indices.size })
    val shell = IntArray(count)
    var v = 0
    var t = 0
    for ((n, m) in meshes.withIndex()) {
        m.positions.copyInto(positions, v * 3)
        m.normals.copyInto(normals, v * 3)
        m.colors.copyInto(colors, v * 3)
        for (i in m.indices) indices[t++] = i + v
        shell.fill(n - 1, v, v + m.vertexCount)
        v += m.vertexCount
    }
    val e = step * 0.5f
    for (i in 0 until count) {
        val k = shell[i]
        if (k < 0) continue
        val x = positions[i * 3]; val y = positions[i * 3 + 1]; val z = positions[i * 3 + 2]
        val band = max(legs[k].radius, step) * 0.5f
        val w = 1f - kotlin.math.abs(trunk.sample(x, y, z)) / band
        if (w <= 0f) continue
        val gx = union.sample(x + e, y, z) - union.sample(x - e, y, z)
        val gy = union.sample(x, y + e, z) - union.sample(x, y - e, z)
        val gz = union.sample(x, y, z + e) - union.sample(x, y, z - e)
        val g = sqrt(gx * gx + gy * gy + gz * gz)
        if (g < 1e-6f) continue
        val nx = normals[i * 3] * (1f - w) + gx / g * w
        val ny = normals[i * 3 + 1] * (1f - w) + gy / g * w
        val nz = normals[i * 3 + 2] * (1f - w) + gz / g * w
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len < 1e-6f) continue
        normals[i * 3] = nx / len; normals[i * 3 + 1] = ny / len; normals[i * 3 + 2] = nz / len
    }
    fun low(a: Int) = meshes.minOf { listOf(it.bounds.minX, it.bounds.minY, it.bounds.minZ)[a] }
    fun high(a: Int) = meshes.maxOf { listOf(it.bounds.maxX, it.bounds.maxY, it.bounds.maxZ)[a] }
    val mesh = FormMesh(positions, normals, colors, indices, Bounds(low(0), low(1), low(2), high(0), high(1), high(2)))
    val shells = LegShells(
        trunk,
        legs.mapIndexed { i, l -> LegShell(l.selected.identity, heads[i][0], heads[i][1], heads[i][2], max(l.radius, step), fields[i]) },
        positions, shell, step,
    )
    return Sculpture(mesh, union, shells)
}
