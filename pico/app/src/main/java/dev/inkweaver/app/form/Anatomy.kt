package dev.inkweaver.app.form

import dev.inkweaver.app.paint.CreatureLife
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The step between the answer and the sculpture that makes a creature stand like a living one (IW-105).
 *
 * A drawing often shows the body from the side and the face from the front, which in space is a neck broken by a
 * quarter turn. Here the head, with everything on it, is turned until the face looks along the front of the body;
 * feet that point backward are turned round; and a joint bent the wrong way is bent back. Everything is found by
 * shape and nearness, never by name. A being built wholly facing the viewer is left as it is.
 */
object Anatomy {
    /** [design] and every further subject of the same drawing, each stood on its own. */
    fun standAll(design: FormDesign): FormDesign {
        val first = stand(design)
        val others = design.others.map(::stand)
        if (others.indices.all { others[it] === design.others[it] }) return first
        return first.with(first.parts, first.details, others)
    }

    /** [design] as a living thing would stand; the same object when nothing had to change. */
    fun stand(design: FormDesign): FormDesign {
        if (design.kind != DesignKind.CREATURE || design.parts.isEmpty() || design.life?.front == true) return design
        val heads = heads(design)
        if (heads.isEmpty()) return design
        val sideways = heads.filter { abs(it.x - it.bodyX) > OFF_CENTRE * it.bodyHalf && sideBuilt(design, it) }
        // Heads toward both ends leave no single front to look to.
        if (sideways.isEmpty() || sideways.map { it.x > it.bodyX }.distinct().size != 1) return design
        val front = if (sideways[0].x > sideways[0].bodyX) 1f else -1f
        var made = design
        for (head in sideways) {
            val look = lookOf(head.eyes) ?: continue
            val turn = CreatureLife.wrapAngle(atan2(0f, front) - atan2(look.second, look.first))
            if (abs(turn) <= AHEAD || profileEye(head)) continue
            // A single head goes onto the middle plane; several keep their places beside each other.
            made = turn(made, head, turn, if (heads.size == 1) head.bodyZ else head.z)
        }
        val legged = legs(made.parts, made.details, sideways[0], front)
        if (legged.first !== made.parts || legged.second !== made.details) made = made.with(legged.first, legged.second)
        return made
    }

    /** The trunk is longer along x than it is wide, or legs come in mirrored pairs: it was drawn from the side. */
    private fun sideBuilt(design: FormDesign, head: Head): Boolean {
        val n = nodes(head.torso)
        val x = n.maxOf { it[0] + it[3] } - n.minOf { it[0] - it[3] }
        var z = n.maxOf { it[2] + it[3] } - n.minOf { it[2] - it[3] }
        if (head.torso.mirror) z = 2f * n.maxOf { abs(it[2]) + it[3] }
        if (head.torso is Ball) z = 2f * (head.torso as Ball).radii.z
        return x >= LONG_SIDE * z || design.parts.any { it is Limb && it.mirror && it !in head.parts && hangs(it, design) }
    }

    private fun FormDesign.with(parts: List<Part>, details: List<Detail>, others: List<FormDesign> = this.others) = FormDesign(
        name, story, kind, viewDistance, skin, parts, details, world, nature, life, declaredLegs, others, atX, atZ, drawnLines,
    )

    private class Head(
        val x: Float, val z: Float, val radius: Float,
        val parts: Set<Part>, val rest: List<Part>,
        val bodyX: Float, val bodyZ: Float, val bodyHalf: Float,
        val torso: Part, val eyes: List<Eye>,
    )

    private fun solids(design: FormDesign) = design.parts.filter { !(it is Ball && it.cut) }

    /** The lowest point and the height of the whole body. */
    private fun extent(parts: List<Part>): Pair<Float, Float> {
        var low = Float.MAX_VALUE; var high = -Float.MAX_VALUE
        for (p in parts) for (n in nodes(p)) {
            val r = if (p is Ball) p.radii.y else if (p is Box) p.half.y else n[3]
            low = min(low, n[1] - r); high = max(high, n[1] + r)
        }
        return low to (high - low).coerceAtLeast(0.01f)
    }

    /** The solids that carry each face: none without eyes or without a body to set them against. */
    private fun heads(design: FormDesign): List<Head> {
        val eyes = design.details.filterIsInstance<Eye>()
        val solids = solids(design)
        if (eyes.isEmpty() || solids.isEmpty()) return emptyList()
        fun points(e: Eye) = sides(e.mirror).map { s -> P3(e.center.x, e.center.y, e.center.z * s) }
        fun holdsEye(p: Part) = eyes.any { e -> points(e).any { distance(p, it) < e.radius } }
        // The body is the largest solid; one that carries eyes is taken for a head unless it is twice any other.
        val torso = solids.filter { !hangs(it, design) }.ifEmpty { solids }
            .maxBy { volume(it) * if (holdsEye(it)) 1f else 2f }
        val carrier = eyes.map { e ->
            points(e).mapNotNull { q ->
                solids.filter { it !== torso && !hangs(it, design) && distance(it, q) < 2f * e.radius }
                    .minByOrNull { distance(it, q) }
            }.toSet()
        }
        // Solids that carry eyes and run into each other are one head.
        val groups = ArrayList<MutableSet<Part>>()
        for (found in carrier) {
            if (found.isEmpty()) continue
            val joined = groups.filter { g -> found.any { f -> g.any { it === f || meet(it, f) } } }
            val group = LinkedHashSet<Part>(found)
            joined.forEach { group += it }
            groups.removeAll(joined)
            groups += group
        }
        val cores = groups.flatten().toSet()
        for (g in groups) {
            val most = g.maxOf { volume(it) } * HEAD_GROWTH
            do {
                val more = solids.filter { s ->
                    s !== torso && s !in cores && groups.none { s in it } && !hangs(s, design) &&
                        volume(s) <= most && sitsOn(s, g, torso)
                }
                g += more
            } while (more.isNotEmpty())
        }
        val rest = solids.filter { s -> groups.none { s in it } }
        var bx = 0f; var bz: Float; var bw = 0f
        for (p in rest) {
            val c = centre(p); val v = volume(p)
            bx += c.x * v; bw += v
        }
        if (bw <= 0f) return emptyList()
        bx /= bw
        // The middle plane is the trunk's own, which a crooked tail or wing does not move.
        bz = if (torso.mirror) 0f else centre(torso).z
        var half = 0f
        for (n in nodes(torso)) half = max(half, abs(n[0] - bx) + n[3] * 0.5f)

        fun head(group: Set<Part>, own: List<Eye>): Head {
            var x = 0f; var z = 0f; var w = 0f
            var radius: Float
            if (group.isNotEmpty()) {
                val core = group.filter { p -> carrier.any { p in it } }
                for (p in core) {
                    val c = centre(p); val v = volume(p)
                    x += c.x * v; z += c.z * v * (if (p.mirror) 0f else 1f); w += v
                }
                x /= w; z /= w
                radius = cbrt(w / 4.19f)
            } else {
                // The face sits straight on the body: its end is what turns.
                val ex = own.map { it.center.x }.average().toFloat()
                val ey = own.map { it.center.y }.average().toFloat()
                val node = nodes(torso).minBy { hypot(it[0] - ex, it[1] - ey) }
                x = node[0]; z = node[2]; radius = node[3]
            }
            return Head(x, z, radius, group, rest, bx, bz, half, torso, own)
        }
        if (groups.isEmpty()) return listOf(head(emptySet(), eyes))
        return groups.map { g ->
            head(g, eyes.filterIndexed { i, _ -> carrier[i].any { it in g } })
        }
    }

    internal data class FacePart(val part: Part, val side: Float)
    internal class FaceAttachment(val center: P3, val radius: Float, val parts: Set<FacePart>)

    /** The rig uses the standing correction's face groups, allowing reflected solids to carry separate faces. */
    internal fun faceAttachments(design: FormDesign): List<FaceAttachment> {
        if (design.details.none { it is Eye }) return emptyList()
        val source = HashMap<Part, Set<FacePart>>()
        val parts = design.parts.flatMap { part ->
            val separate = part.mirror && abs(centre(part).z) > smallest(part) * 0.5f
            if (separate) sides(true).map { side ->
                oneSide(part, side).also { source[it] = setOf(FacePart(part, side)) }
            } else {
                source[part] = sides(part.mirror).map { FacePart(part, it) }.toSet()
                listOf(part)
            }
        }
        val eyes = design.details.filterIsInstance<Eye>().flatMap { eye ->
            if (!eye.mirror) listOf(eye) else sides(true).map { side ->
                val c = eye.center; val d = eye.look
                Eye(P3(c.x, c.y, c.z * side), eye.radius, P3(d.x, d.y, d.z * side), eye.color, false)
            }
        }
        return heads(design.with(parts, eyes)).map { head ->
            val center = if (head.parts.isEmpty()) {
                P3(
                    head.eyes.map { it.center.x }.average().toFloat(),
                    head.eyes.map { it.center.y }.average().toFloat(),
                    head.eyes.map { it.center.z }.average().toFloat(),
                )
            } else {
                val weight = head.parts.sumOf { volume(it).toDouble() }
                val y = head.parts.sumOf { (centre(it).y * volume(it)).toDouble() } / weight
                P3(head.x, y.toFloat(), head.z)
            }
            FaceAttachment(center, head.radius, head.parts.flatMap { source.getValue(it) }.toSet())
        }
    }

    private fun meet(a: Part, b: Part) =
        distance(a, centre(b)) < smallest(b) || distance(b, centre(a)) < smallest(a)

    /** A leg, a tail or a wing: it belongs to the body even where it comes near the face. */
    private fun hangs(p: Part, design: FormDesign): Boolean {
        if (p !is Limb) return false
        if (p.move == PartMove.STEP || p.move == PartMove.WAG || p.move == PartMove.FLAP) return true
        val (low, height) = extent(solids(design))
        return reachesGround(p, low, height)
    }

    private fun reachesGround(p: Part, low: Float, height: Float): Boolean {
        val ys = nodes(p).map { it[1] }
        return ys.min() < low + GROUND_SHARE * height && ys.max() - ys.min() > LEG_SHARE * height
    }

    private fun sitsOn(s: Part, head: Set<Part>, torso: Part): Boolean {
        fun near(p: P3) = head.minOf { distance(it, p) }
        val c = centre(s)
        if (s is Limb) {
            val n = nodes(s)
            val a = P3(n.first()[0], n.first()[1], n.first()[2]); val b = P3(n.last()[0], n.last()[1], n.last()[2])
            // A neck runs into the body; an ear, a horn or a beak ends free.
            if (distance(torso, a) < n.first()[3] * 0.2f || distance(torso, b) < n.last()[3] * 0.2f) return false
            return near(a) < n.first()[3] * 0.5f || near(b) < n.last()[3] * 0.5f
        }
        return distance(torso, c) >= 0f && near(c) < smallest(s)
    }

    /** The average direction the eyes look on the ground plan; a mirrored pair cancels sideways. */
    private fun lookOf(eyes: List<Eye>): Pair<Float, Float>? {
        var x = 0f; var z = 0f; var n = 0
        for (d in eyes) for (s in sides(d.mirror)) { x += d.look.x; z += d.look.z * s; n++ }
        if (n == 0) return null
        x /= n; z /= n
        return if (hypot(x, z) < 0.2f) null else x to z
    }

    /** One eye set toward the front of the head is an eye seen in profile, however it was told to look. */
    private fun profileEye(head: Head): Boolean {
        val eye = head.eyes.singleOrNull() ?: return false
        return !eye.mirror && (eye.center.x - head.x) * (head.x - head.bodyX) > 0f &&
            abs(eye.center.x - head.x) > 0.3f * head.radius
    }

    /** Turns the head and all that sits on it by [turn] (in `atan2(z, x)`) about its middle, onto the middle plane. */
    private fun turn(design: FormDesign, head: Head, turn: Float, mid: Float): FormDesign {
        val c = cos(turn); val s = sin(turn)
        fun at(p: P3): P3 {
            val dx = p.x - head.x; val dz = p.z - head.z
            return P3(head.x + dx * c - dz * s, p.y, mid + dx * s + dz * c)
        }
        fun dir(p: P3) = P3(p.x * c - p.z * s, p.y, p.x * s + p.z * c)
        fun radii(r: P3) = P3(hypot(r.x * c, r.z * s), r.y, hypot(r.x * s, r.z * c))

        /** A mirrored thing that is already a pair to the two sides of the body stays one. */
        val small = 0.08f * head.radius
        fun alreadyPair(x: Float, z: Float) = abs(z - mid) >= abs(x - head.x) && abs(z - mid) > small
        fun centred(x: Float, z: Float) = abs(x - head.x) < small && abs(z - mid) < small

        val onHead = head.parts + design.parts.filter { p ->
            p is Ball && p.cut && head.parts.any { distance(it, p.center) < 0.15f * head.radius }
        }
        val parts = design.parts.map { p ->
            if (p !in onHead) {
                // A neck that ends in the head stays under it where the head goes to the middle.
                if (p !is Limb || p.mirror || mid == head.z || p === head.torso) return@map p
                val n = p.nodes.copyOf()
                var moved = false
                for (i in intArrayOf(0, n.size - 4)) {
                    val q = P3(n[i], n[i + 1], n[i + 2])
                    if (head.parts.any { distance(it, q) < 0f }) { n[i + 2] += mid - head.z; moved = true }
                }
                return@map if (!moved) p else Limb(n, p.blend, false, p.move, p.color, p.pattern).also { it.tag = p.tag }
            }
            val m = centre(p)
            if (p.mirror && alreadyPair(m.x, m.z)) return@map p
            val mirror = p.mirror && !centred(m.x, m.z)
            when (p) {
                is Limb -> {
                    val n = p.nodes.copyOf()
                    var i = 0
                    while (i < n.size) {
                        val q = at(P3(n[i], n[i + 1], n[i + 2])); n[i] = q.x; n[i + 2] = q.z
                        i += 4
                    }
                    Limb(n, p.blend, mirror, p.move, p.color, p.pattern)
                }
                is Ball -> Ball(at(p.center), radii(p.radii), p.cut, p.blend, mirror, p.color, p.pattern)
                is Box -> Box(
                    at(p.center), p.half, p.round, p.yaw - turn * DEGREES, p.blend, mirror,
                    p.taperX, p.taperZ, p.shiftX, p.shiftZ, p.color, p.pattern,
                )
            }.also { it.tag = p.tag }
        }

        val details = design.details.map { d ->
            if (!onFace(d, head)) return@map d
            val m = middle(points(d))
            if (d.mirror && alreadyPair(m.x, m.z) && d !is Eye) return@map d
            val mirror = d.mirror && !centred(m.x, m.z)
            when (d) {
                is Eye -> Eye(at(d.center), d.radius, dir(d.look), d.color, mirror)
                is Spike -> Spike(at(d.base), at(d.tip), d.radius, d.color, mirror)
                is Line -> Line(d.points.map(::at), d.radius, d.color, mirror)
                is Fan -> Fan(at(d.root), d.tips.map(::at), d.width, d.color, mirror, d.move, d.web)
                is Curl -> Curl(at(d.center), d.radius, d.yaw - turn * DEGREES, d.roll, d.color, mirror)
                is Orb -> Orb(at(d.center), d.radius, d.color, mirror)
            }.also { it.tag = d.tag }
        }
        val balls = pairUp(parts, onHead.map { design.parts.indexOf(it) }, mid, 0.25f * head.radius)
        return design.with(balls, level(details, design.details, head, mid))
    }

    /** A head with two eyes holds them level, however crooked they were drawn. */
    private fun level(details: List<Detail>, was: List<Detail>, head: Head, mid: Float): List<Detail> {
        val at = was.indices.filter { i -> head.eyes.any { it === was[i] } }
        if (at.size != 2) return details
        val a = details[at[0]] as Eye; val b = details[at[1]] as Eye
        if (a.mirror || b.mirror || (a.center.z - mid) * (b.center.z - mid) >= 0f) return details
        val x = (a.center.x + b.center.x) / 2; val y = (a.center.y + b.center.y) / 2
        val z = (a.center.z - b.center.z) / 2
        val out = details.toMutableList()
        fun set(o: Eye, side: Float) = Eye(P3(x, y, mid + side), o.radius, o.look, o.color, false).also { it.tag = o.tag }
        out[at[0]] = set(a, z); out[at[1]] = set(b, -z)
        return out
    }

    /** Balls on the two sides of the face that were nearly a pair become a true one. */
    private fun pairUp(parts: List<Part>, turned: List<Int>, mid: Float, near: Float): List<Part> {
        val out = parts.toMutableList()
        val done = HashSet<Int>()
        for (i in turned) {
            val a = out[i] as? Ball ?: continue
            if (i in done || a.mirror || abs(a.center.z - mid) < near * 0.4f) continue
            val j = turned.firstOrNull { k ->
                val b = out[k] as? Ball
                k != i && k !in done && b != null && !b.mirror && b.cut == a.cut &&
                    hypot(hypot(b.center.x - a.center.x, b.center.y - a.center.y), b.center.z - (2f * mid - a.center.z)) < near
            } ?: continue
            val b = out[j] as Ball
            val x = (a.center.x + b.center.x) / 2; val y = (a.center.y + b.center.y) / 2
            val z = (a.center.z - b.center.z) / 2
            fun set(o: Ball, side: Float) =
                Ball(P3(x, y, mid + side), o.radii, o.cut, o.blend, false, o.color, o.pattern).also { it.tag = o.tag }
            out[i] = set(a, z); out[j] = set(b, -z)
            done += i; done += j
        }
        return out
    }

    /** True when [d] is rooted on the head: what only passes near it, like a ribbon along the back, is not. */
    private fun onFace(d: Detail, head: Head): Boolean {
        if (d is Eye) return head.eyes.any { it === d }
        val pts = points(d)
        fun toHead(p: P3) = if (head.parts.isEmpty()) {
            hypot(p.x - head.x, p.z - head.z) - head.radius
        } else head.parts.minOf { distance(it, p) }
        fun toRest(p: P3) = if (head.parts.isEmpty()) Float.MAX_VALUE else head.rest.minOfOrNull { distance(it, p) } ?: Float.MAX_VALUE
        fun mine(p: P3) = toHead(p) < toRest(p) + 0.02f
        val near = 0.4f * head.radius
        if (head.parts.isEmpty()) return pts.all { toHead(it) < near }
        if (d is Line) {
            val first = toHead(pts.first()) < near
            if (!first && toHead(pts.last()) >= near) return false
            // A whisker or an antler may reach over the body; no longer than the head is wide, it is still the head's.
            var length = 0f
            for (i in 1 until pts.size) {
                length += hypot(hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y), pts[i].z - pts[i - 1].z)
            }
            return pts.count(::mine) * 2 > pts.size || length < 2f * head.radius
        }
        return toHead(pts.first()) < near && mine(pts.first())
    }

    /** Turns backward feet to the front and bends a wrongly bent joint back. The shape of the legs stays. */
    private fun legs(parts: List<Part>, details: List<Detail>, head: Head, front: Float): Pair<List<Part>, List<Detail>> {
        val (low, height) = extent(parts.filter { !(it is Ball && it.cut) })
        val ground = low + GROUND_SHARE * height
        val legs = parts.indices.filter { i ->
            val p = parts[i]
            p is Limb && p !== head.torso && p.move != PartMove.FLAP && p.nodes.size >= 12 && reachesGround(p, low, height)
        }
        if (legs.isEmpty()) return parts to details
        val count = legs.sumOf { (if (parts[it].mirror) 2 else 1).toInt() }
        // The trunk's carriage is read the same way as for the sculpted leg.
        val context = OrganicContext.of(parts, front, 0f, details.filterIsInstance<Eye>(), details = details)
        val upright = StandingLeg.uprightTrunk(context)

        class Bend(val leg: Int, val node: Int, val off: Float, val strong: Boolean)
        val bends = ArrayList<Bend>()
        val out = parts.toMutableList()
        var shown = details
        var changed = false
        for (i in legs) {
            val leg = out[i] as Limb
            val n = nodes(leg)
            if (n.first()[1] < n.last()[1]) n.reverse()
            var length = 0f
            for (k in 1 until n.size) length += span(n[k - 1], n[k])
            val end = n.last(); val before = n[n.size - 2]
            val toe = end[1] < ground && span(before, end) <= 0.45f * length &&
                hypot(end[0] - before[0], end[2] - before[2]) * 1.5f > abs(end[1] - before[1])

            // The knees: only where the number of legs tells how a standing animal bends them.
            val ankle = if (toe) n.size - 2 else n.size - 1
            // Two limbs of a level body that do not carry it, as the sculptor sees it, have no knee to turn.
            val carries = count != 2 || upright || context.isStandingLeg(parts[i] as Limb)
            if ((count == 2 || count == 4) && ankle >= 2 && carries) {
                val top = n[0]; val low = n[ankle]
                val height = (top[1] - low[1]).coerceAtLeast(0.05f)
                val hind = count == 4 && (top[0] - head.bodyX) * front < 0f
                for (k in 1 until ankle) {
                    val t = ((top[1] - n[k][1]) / height).coerceIn(0f, 1f)
                    val off = n[k][0] - (top[0] + (low[0] - top[0]) * t)
                    if (abs(off) < 0.06f * length) continue
                    val want = when {
                        count == 2 -> if (upright || (ankle >= 3 && k == 1)) 1f else -1f
                        !hind -> -1f
                        ankle >= 3 -> if (k == 1) 1f else -1f
                        else -> if (t < 0.5f) 1f else -1f
                    }
                    if (off * front * want < 0f) bends += Bend(i, k, off, abs(off) > 0.15f * length)
                }
            }

            // The foot: whatever reaches backward from the ankle is turned to reach forward.
            val pivot = before[0]
            val reach = (end[0] - pivot) * front
            val back = reach < -0.25f * end[3] && span(before, end) <= 0.45f * length
            if (!back) continue
            val old = end.copyOf()
            val nodes = leg.nodes.copyOf()
            val last = if (nodes[1] < nodes[nodes.size - 3]) 0 else nodes.size - 4
            nodes[last] = 2f * pivot - nodes[last]
            out[i] = Limb(nodes, leg.blend, leg.mirror, leg.move, leg.color, leg.pattern).also { it.tag = leg.tag }
            changed = true
            // Claws, toes and paws go with the foot.
            val near = old[3] * 3f
            fun atFoot(p: P3) = hypot(hypot(p.x - old[0], p.y - old[1]), abs(p.z) - abs(old[2])) < near
            fun flip(p: P3) = P3(2f * pivot - p.x, p.y, p.z)
            for (k in out.indices) {
                val b = out[k] as? Ball ?: continue
                if (b !== head.torso && b !in head.parts && b.center.y < ground && atFoot(b.center)) {
                    out[k] = Ball(flip(b.center), b.radii, b.cut, b.blend, b.mirror, b.color, b.pattern).also { it.tag = b.tag }
                }
            }
            shown = shown.map { d ->
                if (!points(d).all(::atFoot)) return@map d
                when (d) {
                    is Spike -> Spike(flip(d.base), flip(d.tip), d.radius, d.color, d.mirror)
                    is Line -> Line(d.points.map(::flip), d.radius, d.color, d.mirror)
                    is Orb -> Orb(flip(d.center), d.radius, d.color, d.mirror)
                    else -> d
                }.also { it.tag = d.tag }
            }
        }

        // A design that bends more than one leg that clearly means it.
        if (bends.filter { it.strong }.map { it.leg }.distinct().size < 2) {
            for (b in bends) {
                val leg = out[b.leg] as Limb
                val nodes = leg.nodes.copyOf()
                val size = nodes.size / 4
                val at = (if (nodes[1] < nodes[nodes.size - 3]) size - 1 - b.node else b.node) * 4
                nodes[at] -= 2f * b.off
                out[b.leg] = Limb(nodes, leg.blend, leg.mirror, leg.move, leg.color, leg.pattern).also { it.tag = leg.tag }
                changed = true
            }
        }
        return (if (changed) out else parts) to shown
    }

    /** A head this far from the middle, in half lengths of the trunk, stands at that end of it. */
    private const val OFF_CENTRE = 0.3f
    private const val LONG_SIDE = 1.25f
    /** A face within 3 degrees of the front already looks ahead. */
    private const val AHEAD = 0.05f
    /** What belongs to a head is not much larger than what carries its eyes. */
    private const val HEAD_GROWTH = 1.5f
    /** Shares of the body's height: what counts as down at the ground, and as long enough for a leg. */
    private const val GROUND_SHARE = 0.1f
    private const val LEG_SHARE = 0.15f
    private const val DEGREES = 57.29578f

    private fun sides(mirror: Boolean) = if (mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)

    private fun nodes(p: Part): MutableList<FloatArray> = when (p) {
        is Limb -> MutableList(p.nodes.size / 4) { p.nodes.copyOfRange(it * 4, it * 4 + 4) }
        is Ball -> mutableListOf(floatArrayOf(p.center.x, p.center.y, p.center.z, max(p.radii.x, p.radii.z)))
        is Box -> mutableListOf(floatArrayOf(p.center.x, p.center.y, p.center.z, max(p.half.x, p.half.z)))
    }

    private fun span(a: FloatArray, b: FloatArray) = hypot(hypot(b[0] - a[0], b[1] - a[1]), b[2] - a[2])

    private fun centre(p: Part): P3 = when (p) {
        is Ball -> p.center
        is Box -> p.center
        is Limb -> {
            val n = nodes(p)
            P3(n.map { it[0] }.average().toFloat(), n.map { it[1] }.average().toFloat(), n.map { it[2] }.average().toFloat())
        }
    }

    private fun smallest(p: Part): Float = when (p) {
        is Ball -> min(p.radii.x, min(p.radii.y, p.radii.z))
        is Box -> min(p.half.x, min(p.half.y, p.half.z))
        is Limb -> nodes(p).minOf { it[3] }
    }

    private fun volume(p: Part): Float = when (p) {
        is Ball -> 4.19f * p.radii.x * p.radii.y * p.radii.z
        is Box -> 8f * p.half.x * p.half.y * p.half.z
        is Limb -> {
            val n = nodes(p)
            var v = 4.19f * n[0][3] * n[0][3] * n[0][3]
            for (i in 1 until n.size) {
                val r = (n[i - 1][3] + n[i][3]) / 2
                v += 3.14f * r * r * span(n[i - 1], n[i])
            }
            v
        }
    } * (if (p.mirror) 2f else 1f)

    /** Signed distance to the surface of the nearer copy, near enough for ellipsoids. */
    private fun distance(p: Part, q: P3): Float = sides(p.mirror).minOf { side ->
        val z = q.z * side
        when (p) {
            is Ball -> ellipsoid(q.x - p.center.x, q.y - p.center.y, z - p.center.z, p.radii)
            is Box -> ellipsoid(q.x - p.center.x, q.y - p.center.y, z - p.center.z, p.half)
            is Limb -> {
                val n = p.nodes
                var best = Float.MAX_VALUE
                var i = 0
                while (i + 7 < n.size) {
                    val ux = n[i + 4] - n[i]; val uy = n[i + 5] - n[i + 1]; val uz = n[i + 6] - n[i + 2]
                    val l = ux * ux + uy * uy + uz * uz
                    val t = if (l < 1e-8f) 0f else
                        (((q.x - n[i]) * ux + (q.y - n[i + 1]) * uy + (z - n[i + 2]) * uz) / l).coerceIn(0f, 1f)
                    val dx = q.x - n[i] - ux * t; val dy = q.y - n[i + 1] - uy * t; val dz = z - n[i + 2] - uz * t
                    best = min(best, sqrt(dx * dx + dy * dy + dz * dz) - (n[i + 3] + (n[i + 7] - n[i + 3]) * t))
                    i += 4
                }
                best
            }
        }
    }

    private fun ellipsoid(x: Float, y: Float, z: Float, r: P3): Float {
        val k = sqrt(x * x / (r.x * r.x) + y * y / (r.y * r.y) + z * z / (r.z * r.z))
        return if (k < 1e-4f) -min(r.x, min(r.y, r.z)) else sqrt(x * x + y * y + z * z) * (1f - 1f / k)
    }

    private fun points(d: Detail): List<P3> = when (d) {
        is Eye -> listOf(d.center)
        is Spike -> listOf(d.base, d.tip)
        is Line -> d.points
        is Fan -> listOf(d.root) + d.tips
        is Curl -> listOf(d.center)
        is Orb -> listOf(d.center)
    }

    private fun middle(p: List<P3>) =
        P3(p.map { it.x }.average().toFloat(), p.map { it.y }.average().toFloat(), p.map { it.z }.average().toFloat())
}
