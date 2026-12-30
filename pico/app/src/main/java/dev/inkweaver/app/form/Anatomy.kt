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
        if (design.kind != DesignKind.CREATURE || design.parts.isEmpty() || BodyFront.drawnFront(design)) return design
        if (design.details.none { it is Eye }) return design
        val turned = face(design)
        return if (bellyLine(turned) != null) rest(turned) else balance(turned)
    }

    /** The head looks along the front, the joints and feet bend as a standing animal's do. */
    private fun face(design: FormDesign): FormDesign {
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

    private fun eyePoints(design: FormDesign) = design.details.filterIsInstance<Eye>()
        .flatMap { e -> sides(e.mirror).map { s -> P3(e.center.x, e.center.y, e.center.z * s) } }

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
    private fun heads(design: FormDesign, big: BigHead? = bigHead(design, eyePoints(design))): List<Head> {
        val eyes = design.details.filterIsInstance<Eye>()
        val solids = solids(design)
        if (eyes.isEmpty() || solids.isEmpty()) return emptyList()
        fun points(e: Eye) = sides(e.mirror).map { s -> P3(e.center.x, e.center.y, e.center.z * s) }
        fun holdsEye(p: Part) = eyes.any { e -> points(e).any { distance(p, it) < e.radius } }
        // The body is the largest solid; one that carries eyes is taken for a head unless it is twice any other.
        val torso = big?.body ?: solids.filter { !hangs(it, design) }.ifEmpty { solids }
            .maxBy { volume(it) * if (holdsEye(it)) 1f else 2f }
        val carrier = if (big != null) eyes.map { big.head } else eyes.map { e ->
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
        // Asked once, of the drawing as it is, and carried over to the two sides taken apart.
        val big = bigHead(design, eyePoints(design))?.let { found ->
            fun from(p: Part) = source.getValue(p).first().part
            BigHead(parts.filter { from(it) in found.head }.toSet(), parts.first { from(it) === found.body })
        }
        return heads(design.with(parts, eyes), big).map { head ->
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

    /** A head larger than its body: the parts that turn as one, and the [body] under them. */
    internal class BigHead(val head: Set<Part>, val body: Part)

    /**
     * The one rule, for `Anatomy` and `BodyBend`, asked with the drawing's own [eyes]: the largest solid is the head where
     * it bears them all and stands on a body of its own, together with all that sits on it above its chin. Null for any
     * other being, above all for a face on a round body out of which the legs grow, and where an eye lies better on a
     * solid that is not part of that head.
     */
    internal fun bigHead(design: FormDesign, eyes: List<P3>): BigHead? {
        val solids = solids(design)
        fun one(p: Part) = volume(p) / if (p.mirror) 2f else 1f
        val skull = solids.filter { it is Ball || it is Box }.maxByOrNull(::one) ?: return null
        if (eyes.isEmpty() || solids.any { one(it) > one(skull) }) return null
        // A mirrored pair beside the middle is two things, not one head.
        if (skull.mirror && abs(centre(skull).z) > smallest(skull) * 0.5f) return null
        val half = if (skull is Ball) skull.radii else (skull as Box).half
        val middle = centre(skull)
        if (eyes.any { distance(skull, it) > ON_SKULL * min(half.x, half.y) }) return null
        val chin = middle.y - half.y
        val (floor, height) = extent(solids)
        if (chin - floor < LEAST_BODY * height) return null
        val over = chin + 0.1f * half.y
        val low = chin - 0.3f * (chin - floor)

        fun deepest(into: Part, of: Part) = samples(of).maxOf { (q, r) -> r - distance(into, q) }
        // One thick stroke under the head is a body, though it reaches down as a leg does. Two of them are legs.
        fun underSkull(s: Part) = samples(s).any { (q, r) ->
            q.y < chin + 0.35f * half.y && hypot(q.x - middle.x, q.z - middle.z) < 0.7f * half.x && distance(skull, q) < r
        }
        val trunk = solids.filter { s ->
            s is Limb && !s.mirror && s.move != PartMove.STEP && s.move != PartMove.WAG && s.move != PartMove.FLAP &&
                samples(s).maxOf { it.second } >= THICK_STROKE * min(half.x, half.y) &&
                samples(s).minOf { it.first.y } < low && one(s) > LEAST_TRUNK * one(skull) && underSkull(s)
        }.singleOrNull()

        val head = linkedSetOf(skull)
        do {
            val more = solids.filter { s ->
                s !in head && s !== trunk && !hangs(s, design) && nodes(s).minOf { it[1] } > over && head.any { h ->
                    if (s is Limb) deepest(h, s) > 0f else meet(h, s) || distance(h, centre(s)) < largest(s)
                }
            }
            head += more
        } while (more.isNotEmpty())
        val rest = solids.filter { it !in head }
        // Something as wide as a body has to stand under it and touch it, which a broad boot does not.
        val body = trunk ?: rest.filter { s ->
            s !is Limb && centre(s).y < over && one(s) > LEAST_TRUNK * one(skull) && distance(skull, centre(s)) < largest(s)
        }.maxByOrNull(::one) ?: return null
        // No leg may come out of the skull: at its root, with its thickness there, against whatever else it grows from.
        val lumps = rest.filter { it !is Limb } + listOfNotNull(trunk)
        for (leg in rest) {
            if (leg !is Limb || leg === trunk || samples(leg).none { it.first.y < low }) continue
            val root = root(leg)
            fun atRoot(into: Part) = root.maxOf { (q, r) -> r - distance(into, q) }
            val skin = atRoot(skull)
            if (skin > 0f && skin >= lumps.maxOf(::atRoot)) return null
        }
        for (q in eyes) {
            val own = abs(distance(skull, q))
            if (rest.any { s -> s !is Limb && s !== body && abs(distance(s, q)) < own }) return null
        }
        return BigHead(head, body)
    }

    /**
     * The samples within one thickness of a limb's root. A leg's root is its upper end, so that what it wears on its foot
     * says nothing of where it grows from; a tail or a wing rises from its root, which is drawn first.
     */
    private fun root(limb: Limb): List<Pair<P3, Float>> {
        val n = nodes(limb)
        val drawnFirst = limb.move == PartMove.WAG || limb.move == PartMove.FLAP || n.first()[1] >= n.last()[1]
        val end = if (drawnFirst) n.first() else n.last()
        val at = P3(end[0], end[1], end[2])
        return samples(limb).filter { (q, _) -> hypot(hypot(q.x - at.x, q.y - at.y), q.z - at.z) <= end[3] }
    }

    /** Points along a limb with its thickness there; a ball or box is its middle with its least radius. */
    private fun samples(p: Part): List<Pair<P3, Float>> {
        if (p !is Limb) return listOf(centre(p) to smallest(p))
        return nodes(p).zipWithNext().flatMap { (a, b) ->
            (0..8).map { k ->
                val t = k / 8f
                P3(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t) to a[3] + (b[3] - a[3]) * t
            }
        }
    }

    /** How far off the largest solid, by its size, an eye may be and still be on it. */
    private const val ON_SKULL = 0.12f
    /** Under a large head there is a body at least this share of the whole height, with one lump of at least this share of the skull. */
    private const val LEAST_BODY = 0.2f
    private const val LEAST_TRUNK = 0.05f
    /** A stroke this thick, by the size of the head on it, is a body and no leg. */
    private const val THICK_STROKE = 0.35f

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
                // Hooves drawn as boxes go along as paws drawn as balls do.
                val b = out[k].takeIf { it is Ball || it is Box } ?: continue
                val c = centre(b)
                if (b !== head.torso && b !in head.parts && c.y < ground && atFoot(c)) {
                    out[k] = b.moved(flip(c).x - c.x, 0f, 0f)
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

    /** One drawn leg on the ground plan: how far along the front and across it its foot stands. */
    private class Foot(val part: Int, val along: Float, val across: Float, val r: Float, val x: Float, val y: Float, val z: Float)

    private class Mass(var along: Float = 0f, var across: Float = 0f, var y: Float = 0f, var weight: Float = 0f) {
        fun add(a: Float, s: Float, h: Float, w: Float) { along += a * w; across += s * w; y += h * w; weight += w }
    }

    /** The middle of the weight of all that the legs carry: trunk, neck, head, and a tail that balances them. */
    private fun weight(parts: List<Part>, legs: Set<Part>, fx: Float, fz: Float): Mass {
        val m = Mass()
        for (p in parts) {
            if (p in legs || (p is Ball && p.cut) || (p is Limb && p.move == PartMove.FLAP)) continue
            fun add(x: Float, y: Float, z: Float, w: Float) {
                val zz = if (p.mirror) 0f else z
                m.add(x * fx + zz * fz, zz * fx - x * fz, y, w * if (p.mirror) 2f else 1f)
            }
            if (p !is Limb) {
                val c = centre(p)
                add(c.x, c.y, c.z, volume(p) / if (p.mirror) 2f else 1f)
                continue
            }
            val n = nodes(p)
            for (i in 1 until n.size) {
                val a = n[i - 1]; val b = n[i]
                val r = (a[3] + b[3]) / 2
                add((a[0] + b[0]) / 2, (a[1] + b[1]) / 2, (a[2] + b[2]) / 2, 3.14f * r * r * span(a, b))
            }
            for (e in listOf(n.first(), n.last())) add(e[0], e[1], e[2], 2.09f * e[3] * e[3] * e[3])
        }
        if (m.weight > 0f) { m.along /= m.weight; m.across /= m.weight; m.y /= m.weight }
        return m
    }

    private fun context(design: FormDesign): OrganicContext {
        val angle = BodyFront.angle(design)
        return OrganicContext.of(
            design.parts, cos(angle), sin(angle), design.details.filterIsInstance<Eye>(), details = design.details,
            declaredLegs = design.declaredLegs,
        )
    }

    /**
     * Brings the middle of the weight over the feet (IW-125). A body on two legs or one raises its trunk about the
     * hips; what is then still outside is met by the legs, which reach under it. Nothing is added.
     */
    private fun balance(design: FormDesign): FormDesign {
        // Only a drawing from the side can lean forward or back: one facing the viewer is left as it is.
        if (heads(design).none { abs(it.x - it.bodyX) > OFF_CENTRE * it.bodyHalf && sideBuilt(design, it) }) return design
        val ctx = context(design)
        val legs: Set<Part> = ctx.standingLegs
        if (legs.isEmpty()) return design
        val angle = BodyFront.angle(design)
        val fx = cos(angle); val fz = sin(angle)
        var made = design
        val at = design.parts.indices.filter { design.parts[it] in legs }

        /** The lower end of each leg, and how far from it a toe of its foot may lie. */
        val ends = at.associateWith { i ->
            val n = nodes(design.parts[i] as Limb)
            val end = if (n.first()[1] < n.last()[1]) n.first() else n.last()
            end to TOES * (n.maxOf { it[1] } - end[1])
        }
        fun onFoot(p: P3, i: Int): Boolean {
            val (end, long) = ends.getValue(i)
            return p.y <= end[1] + 2f * end[3] && hypot(p.x - end[0], abs(p.z) - abs(end[2])) < long
        }
        /** Toes, claws and paws drawn as parts of their own, each with its leg. */
        val soles = design.parts.indices.filter { it !in at }.mapNotNull { k ->
            val p = design.parts[k]
            if (p is Ball && p.cut) return@mapNotNull null
            val own = if (p is Limb) nodes(p).map { P3(it[0], it[1], it[2]) } else listOf(centre(p))
            at.firstOrNull { i -> own.all { onFoot(it, i) } }?.let { k to it }
        }.toMap()
        val bearing: Set<Part> = legs + soles.keys.map { design.parts[it] }

        // All that is drawn of a foot on the ground bears: toes as much as the ankle behind them.
        val feet = at.flatMap { i ->
            val leg = design.parts[i] as Limb
            val (end, _) = ends.getValue(i)
            val toes = design.details.filter { it !is Eye }.flatMap(::points).filter { onFoot(it, i) }
                .map { floatArrayOf(it.x, it.y, abs(it.z) * if (end[2] < 0f) -1f else 1f, 0f) }
            val drawn = soles.filter { it.value == i }.keys.flatMap { k ->
                val p = design.parts[k]
                if (p is Limb) nodes(p) else listOf(centre(p).let { floatArrayOf(it.x, it.y, it.z, smallest(p)) })
            }
            (nodes(leg).filter { it[1] - it[3] <= end[1] } + toes + drawn).flatMap { e ->
                sides(leg.mirror).map { s ->
                    val z = e[2] * s
                    Foot(i, e[0] * fx + z * fz, z * fx - e[0] * fz, e[3], e[0], e[1], z)
                }
            }
        }
        var mass = weight(made.parts, bearing, fx, fz)
        if (mass.weight <= 0f) return design

        val count = at.sumOf { (if ((design.parts[it] as Limb).mirror) 2 else 1).toInt() }
        if (count <= 2 && !ctx.isUpright && mass.along > feet.maxOf { it.along + it.r }) {
            val hips = at.map { i -> nodes(design.parts[i] as Limb).maxBy { it[1] } }
            made = raise(made, bearing, hips, fx, fz, feet.maxOf { it.along + INSIDE * it.r }, feet.minOf { it.y - it.r })
            mass = weight(made.parts, bearing, fx, fz)
        }

        /** How far the feet must go for [c] to come between them. */
        fun reach(c: Float, of: (Foot) -> Float): Float {
            val low = feet.minOf { of(it) - it.r }; val high = feet.maxOf { of(it) + it.r }
            val r = feet.map { it.r }.average().toFloat()
            // One row has no length to lend: it goes under the weight itself, not to the rim of its feet.
            val mid = (feet.maxOf(of) + feet.minOf(of)) / 2
            if (feet.maxOf(of) - feet.minOf(of) <= ROW && abs(c - mid) > INSIDE * r) return c - mid
            return when {
                c > high -> c - high + (1f - INSIDE) * r
                c < low -> c - low - (1f - INSIDE) * r
                else -> 0f
            }
        }
        val ahead = reach(mass.along) { it.along }
        // A mirrored pair stays a pair; only a single leg can step aside.
        val aside = if (at.all { (design.parts[it] as Limb).mirror }) 0f else reach(mass.across) { it.across }
        if (ahead == 0f && aside == 0f) return made

        val parts = made.parts.toMutableList()
        var details = made.details
        val front = feet.maxOf { it.along }; val back = feet.minOf { it.along }
        for (i in at) {
            val mine = feet.filter { it.part == i }
            val leg = parts[i] as Limb
            val a = if (mine.any { if (ahead > 0f) it.along > front - ROW else it.along < back + ROW }) ahead else 0f
            val s = if (leg.mirror) 0f else aside
            if (a == 0f && s == 0f) continue
            val dx = a * fx - s * fz; val dz = if (leg.mirror) 0f else a * fz + s * fx
            fun move(p: P3) = P3(p.x + dx, p.y, p.z + dz)
            val n = leg.nodes.copyOf()
            for (k in n.indices step 4) { n[k] += dx; n[k + 2] += dz }
            parts[i] = Limb(n, leg.blend, leg.mirror, leg.move, leg.color, leg.pattern).also { it.tag = leg.tag }
            // Claws, toes and paws go with the foot.
            for (k in soles.filter { it.value == i }.keys) parts[k] = shifted(parts[k], dx, dz)
            details = details.map { d -> if (d !is Eye && points(d).all { onFoot(it, i) }) moved(d, ::move) else d }
        }
        return made.with(parts, details)
    }

    private fun shifted(p: Part, dx: Float, dz: Float): Part = when (p) {
        is Limb -> {
            val n = p.nodes.copyOf()
            for (k in n.indices step 4) { n[k] += dx; n[k + 2] += dz }
            Limb(n, p.blend, p.mirror, p.move, p.color, p.pattern)
        }
        is Ball -> Ball(P3(p.center.x + dx, p.center.y, p.center.z + dz), p.radii, p.cut, p.blend, p.mirror, p.color, p.pattern)
        is Box -> Box(P3(p.center.x + dx, p.center.y, p.center.z + dz), p.half, p.round, p.yaw, p.blend, p.mirror, p.taperX, p.taperZ, p.shiftX, p.shiftZ, p.color, p.pattern)
    }.also { it.tag = p.tag }

    /** Turns all that the legs carry about the hips until its weight is no further ahead than [most]. The head stays level. */
    private fun raise(
        design: FormDesign, legs: Set<Part>, hips: List<FloatArray>, fx: Float, fz: Float, most: Float, ground: Float,
    ): FormDesign {
        val pa = hips.map { it[0] * fx + (it[2]) * fz }.average().toFloat()
        val py = hips.map { it[1] }.average().toFloat()
        val heads = heads(design).filter { it.parts.isNotEmpty() }
        val floor = ground + LOW_END * (py - ground)

        fun turned(angle: Float): FormDesign {
            val c = cos(angle); val s = sin(angle)
            fun turn(p: P3, mirror: Boolean): P3 {
                val z = if (mirror) 0f else p.z
                val a = p.x * fx + z * fz - pa; val h = p.y - py
                val along = a * c - h * s - a
                return P3(p.x + along * fx, py + a * s + h * c, p.z + if (mirror) 0f else along * fz)
            }
            val shift = heads.map { head ->
                var x = 0f; var y = 0f; var z = 0f; var w = 0f
                for (p in head.parts) { val q = centre(p); val v = volume(p); x += q.x * v; y += q.y * v; z += q.z * v; w += v }
                val from = P3(x / w, y / w, if (head.parts.all { it.mirror }) 0f else z / w)
                val to = turn(from, false)
                P3(to.x - from.x, to.y - from.y, to.z - from.z)
            }
            fun plus(p: P3, d: P3) = P3(p.x + d.x, p.y + d.y, p.z + d.z)
            val parts = design.parts.map { p ->
                if (p in legs) return@map p
                val on = heads.indexOfFirst { p in it.parts }
                fun go(q: P3, r: Float): P3 {
                    val h = if (on >= 0) on else heads.indexOfFirst { g -> g.parts.any { distance(it, q) < 0f } }
                    val to = if (h >= 0) plus(q, shift[h]) else turn(q, p.mirror)
                    // A tail or a low rump comes to lie on the ground, never under it.
                    return if (to.y < ground + r && to.y < q.y) P3(to.x, min(q.y, ground + r), to.z) else to
                }
                when (p) {
                    is Limb -> {
                        val n = p.nodes.copyOf()
                        for (k in n.indices step 4) {
                            val q = go(P3(n[k], n[k + 1], n[k + 2]), n[k + 3]); n[k] = q.x; n[k + 1] = q.y; n[k + 2] = q.z
                        }
                        Limb(n, p.blend, p.mirror, p.move, p.color, p.pattern)
                    }
                    is Ball -> Ball(go(p.center, p.radii.y), p.radii, p.cut, p.blend, p.mirror, p.color, p.pattern)
                    is Box -> Box(go(p.center, p.half.y), p.half, p.round, p.yaw, p.blend, p.mirror, p.taperX, p.taperZ, p.shiftX, p.shiftZ, p.color, p.pattern)
                }.also { it.tag = p.tag }
            }
            val details = design.details.map { d ->
                val h = heads.indexOfFirst { onFace(d, it) }
                // What is drawn on the ground stays there.
                if (h < 0 && points(d).all { it.y <= floor }) d
                else moved(d) { q -> if (h >= 0) plus(q, shift[h]) else turn(q, d.mirror) }
            }
            return design.with(parts, details)
        }

        val ahead = if (heads.any { (it.x - it.bodyX) > 0f }) 1f else -1f
        var made = design
        var angle = 0f
        while (angle < STEEPEST) {
            angle += RAISE_STEP
            // The trunk rises no further than its hind end can go down.
            val next = turned(angle)
            val sunk = next.parts.indices.any { i ->
                val p = next.parts[i]
                p !in legs && p is Limb && p.move != PartMove.WAG && p.move != PartMove.FLAP &&
                    nodes(p).any { it[1] - it[3] < floor && it[3] > 0.5f * hips[0][3] } &&
                    nodes(design.parts[i] as Limb).all { it[1] - it[3] >= floor }
            }
            // Nor so far that a head would no longer stand at the front end, where one looks for it.
            val behind = heads(next).any { (it.x - it.bodyX) * ahead <= OFF_CENTRE * it.bodyHalf }
            if (sunk || behind) break
            made = next
            if (weight(next.parts, legs, fx, fz).along <= most) break
        }
        return made
    }

    internal fun moved(d: Detail, at: (P3) -> P3): Detail = when (d) {
        is Eye -> Eye(at(d.center), d.radius, d.look, d.color, d.mirror)
        is Spike -> Spike(at(d.base), at(d.tip), d.radius, d.color, d.mirror)
        is Line -> Line(d.points.map(at), d.radius, d.color, d.mirror)
        is Fan -> Fan(at(d.root), d.tips.map(at), d.width, d.color, d.mirror, d.move, d.web)
        is Curl -> Curl(at(d.center), d.radius, d.yaw, d.roll, d.color, d.mirror)
        is Orb -> Orb(at(d.center), d.radius, d.color, d.mirror)
    }.also { it.tag = d.tag }

    /** The parts that lie on the ground when nothing stands: the body and what is nearly as large, none of it upright. */
    private fun belly(design: FormDesign): List<Part> {
        val heads = heads(design).flatMap { it.parts }.toSet()
        val solids = solids(design)
        val body = solids.filter { it !in heads && !(it is Limb && (it.move == PartMove.FLAP || it.move == PartMove.WAG)) }
            .ifEmpty { solids }
        if (body.isEmpty()) return body
        val largest = body.maxOf { volume(it) }
        return body.filter { p ->
            if (volume(p) < BODY_SHARE * largest) return@filter false
            if (p !is Limb) return@filter true
            val n = nodes(p)
            val flat = hypot(n.maxOf { it[0] } - n.minOf { it[0] }, n.maxOf { it[2] } - n.minOf { it[2] })
            flat >= n.maxOf { it[1] } - n.minOf { it[1] }
        }
    }

    private fun thickness(p: Part) = when (p) {
        is Ball -> p.radii.y
        is Box -> p.half.y
        is Limb -> nodes(p).map { it[3] }.average().toFloat()
    }

    /**
     * The height at which the underside of a creature without legs is flat, because it rests on it; null for one
     * that has legs, flies or swims, or has nothing lying level.
     */
    fun bellyLine(design: FormDesign): Float? {
        if (design.kind != DesignKind.CREATURE || design.life?.front == true) return null
        val life = design.effectiveLife()
        if (life.effectiveMotion(design).carry == MotionCarry.FLOAT) return null
        if (life.effectiveMaterial(design).let { it == SubjectMaterial.AIR || it == SubjectMaterial.WATER }) return null
        if (design.parts.any { it is Limb && it.move == PartMove.STEP }) return null
        if (context(design).effectiveLegCount > 0) return null
        val body = belly(design)
        if (body.isEmpty()) return null
        val under = body.minOf { p -> if (p is Limb) nodes(p).minOf { it[1] - it[3] } else centre(p).y - thickness(p) }
        return under + SINK * body.map(::thickness).average().toFloat()
    }

    /** Lays the belly along the ground along its length; the front lifts out of it in a curve. */
    private fun rest(design: FormDesign): FormDesign {
        val line = bellyLine(design) ?: return design
        val body = belly(design).toSet()
        val base = line - SINK * body.map(::thickness).average().toFloat()
        val angle = BodyFront.angle(design)
        val fx = cos(angle); val fz = sin(angle)
        fun along(x: Float, z: Float) = x * fx + z * fz
        val spots = body.flatMap { p -> nodes(p).map { it to (if (p is Limb) it[3] else thickness(p)) } }
        val rear = spots.minOf { along(it.first[0], it.first[2]) }
        val long = (spots.maxOf { along(it.first[0], it.first[2]) } - rear).coerceAtLeast(0.01f)
        // An end thinner than half the thickest of the body is a tail or a tip, not belly: it only goes along.
        val thick = spots.maxOf { it.second } / 2
        fun down(x: Float, y: Float, z: Float, r: Float): Float {
            val u = (((along(x, z) - rear) / long - LIFTS) / (1f - LIFTS)).coerceIn(0f, 1f)
            return y.coerceIn(base + r, base + r + u * u * long) - y
        }
        /** How far each place of the body goes, for what sits on it. */
        val drops = spots.filter { it.second >= thick }.map { (n, r) -> Triple(n[0], n[2], down(n[0], n[1], n[2], r)) }
        fun drop(x: Float, z: Float) = drops.minBy { hypot(it.first - x, abs(it.second) - abs(z)) }.third
        if (drops.all { abs(it.third) < 0.01f }) return design

        val heads = heads(design).filter { it.parts.isNotEmpty() }
        val fall = heads.map { drop(it.x, it.z) }
        fun headAt(q: P3) = heads.indexOfFirst { g -> g.parts.any { distance(it, q) < 0f } }
        val parts = design.parts.map { p ->
            val on = heads.indexOfFirst { p in it.parts }
            fun y(x: Float, y: Float, z: Float, r: Float): Float {
                if (p in body && r >= thick) return y + down(x, y, z, r)
                val h = if (on >= 0) on else headAt(P3(x, y, z))
                // Nothing that lay above the ground goes under it.
                return max(y + if (h >= 0) fall[h] else drop(x, z), min(y, line + (1f - SINK) * r))
            }
            when (p) {
                is Limb -> {
                    val n = p.nodes.copyOf()
                    for (k in n.indices step 4) n[k + 1] = y(n[k], n[k + 1], n[k + 2], n[k + 3])
                    Limb(n, p.blend, p.mirror, p.move, p.color, p.pattern)
                }
                is Ball -> Ball(
                    P3(p.center.x, y(p.center.x, p.center.y, p.center.z, p.radii.y), p.center.z),
                    p.radii, p.cut, p.blend, p.mirror, p.color, p.pattern,
                )
                is Box -> Box(
                    P3(p.center.x, y(p.center.x, p.center.y, p.center.z, p.half.y), p.center.z),
                    p.half, p.round, p.yaw, p.blend, p.mirror, p.taperX, p.taperZ, p.shiftX, p.shiftZ, p.color, p.pattern,
                )
            }.also { it.tag = p.tag }
        }
        val details = design.details.map { d ->
            val h = heads.indexOfFirst { onFace(d, it) }
            moved(d) { q -> P3(q.x, q.y + if (h >= 0) fall[h] else drop(q.x, q.z), q.z) }
        }
        return design.with(parts, details)
    }

    /** The weight aims this far into the outer foot, in foot radii, not onto its rim. */
    private const val INSIDE = 0.5f
    /** A toe reaches from its ankle less than half the length of the leg. */
    private const val TOES = 0.45f
    /** Feet this near each other along the body stand in one row, as [OrganicContext] counts rows. */
    private const val ROW = 0.22f
    /** A trunk rises in small turns and never past 60 degrees: beyond that it is a standing body, not a tipped one. */
    private const val RAISE_STEP = 0.035f
    private const val STEEPEST = 1.05f
    /** The hind end comes down to a quarter of the hips' height at most. */
    private const val LOW_END = 0.25f
    /** A resting body presses a quarter of its half height flat, which makes a belly two thirds as wide as itself. */
    private const val SINK = 0.25f
    private const val BODY_SHARE = 0.25f
    /** The rear part of a resting body lies flat; the lift begins past this share of its length. */
    private const val LIFTS = 0.6f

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

    internal fun centre(p: Part): P3 = when (p) {
        is Ball -> p.center
        is Box -> p.center
        is Limb -> {
            val n = nodes(p)
            P3(n.map { it[0] }.average().toFloat(), n.map { it[1] }.average().toFloat(), n.map { it[2] }.average().toFloat())
        }
    }

    private fun largest(p: Part): Float = when (p) {
        is Ball -> max(p.radii.x, max(p.radii.y, p.radii.z))
        is Box -> max(p.half.x, max(p.half.y, p.half.z))
        is Limb -> 0f
    }

    private fun smallest(p: Part): Float = when (p) {
        is Ball -> min(p.radii.x, min(p.radii.y, p.radii.z))
        is Box -> min(p.half.x, min(p.half.y, p.half.z))
        is Limb -> nodes(p).minOf { it[3] }
    }

    internal fun volume(p: Part): Float = when (p) {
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
    internal fun distance(p: Part, q: P3): Float = sides(p.mirror).minOf { side ->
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

    internal fun points(d: Detail): List<P3> = when (d) {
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
