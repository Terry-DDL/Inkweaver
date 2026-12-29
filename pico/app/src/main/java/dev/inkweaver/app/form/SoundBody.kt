package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Repairs in a creature's answer only what cannot be meant (IW-182): a part in the air, an eye off the head, a lone eye
 * on one flank of a head seen from the side. What was drawn stays. [settle] comes before [Anatomy]: the body onto the
 * mirror plane, one chain for one body, no wire that carries, nothing in the air. [join] comes after it, for standing can
 * pull parts apart. A sound answer comes back as the same object.
 */
object SoundBody {
    fun settle(design: FormDesign): FormDesign = each(ClosedRings.close(design), { rounded(it) }) {
        val laid = stalks(grounded(it))
        floored(if (laid.details.none { d -> d is Eye }) laid else attach(stalks(single(flatten(grounded(it))))))
    }

    /**
     * Standing up may set a leg's end elsewhere. What was a hoof or paw of its own at that end goes along, so that a
     * foot belongs to its leg.
     */
    fun shod(before: FormDesign, stood: FormDesign): FormDesign {
        if (before === stood || before.parts.size != stood.parts.size) return stood
        val moved = stood.parts.toMutableList()
        var changed = false
        for ((old, leg) in before.parts.zip(stood.parts)) {
            if (old !is Limb || leg !is Limb || old === leg || leg.move != PartMove.STEP) continue
            val a = old.nodes.size - 4; val b = leg.nodes.size - 4
            val dx = leg.nodes[b] - old.nodes[a]; val dy = leg.nodes[b + 1] - old.nodes[a + 1]; val dz = leg.nodes[b + 2] - old.nodes[a + 2]
            if (hypot(hypot(dx, dy), dz) < TOUCH) continue
            val end = P3(old.nodes[a], old.nodes[a + 1], old.nodes[a + 2])
            val thick = old.nodes[a + 3]
            for ((i, p) in before.parts.withIndex()) {
                if (p is Limb || !solid(p) || p.mirror != old.mirror) continue
                val c = Anatomy.centre(p)
                val now = Anatomy.centre(stood.parts[i])
                if (hypot(hypot(now.x - c.x, now.y - c.y), now.z - c.z) > TOUCH) continue
                val r = if (p is Ball) p.radii else (p as Box).half
                if (c.y - r.y > end.y + thick || Anatomy.distance(p, end) > thick) continue
                moved[i] = stood.parts[i].moved(dx, dy, dz)
                changed = true
            }
        }
        // The lower leg or foot of a leg drawn as a part of its own goes where its leg went, never to a place of its own.
        for ((i, p) in before.parts.withIndex()) {
            if (p !is Limb || p.move != PartMove.STEP) continue
            val from = before.parts.indices.firstOrNull { continues(before.parts[it], p) } ?: continue
            val old = before.parts[from] as Limb
            val now = moved[from] as? Limb ?: continue
            val a = old.nodes.size - 4; val b = now.nodes.size - 4
            val goes = p.moved(now.nodes[b] - old.nodes[a], now.nodes[b + 1] - old.nodes[a + 1], now.nodes[b + 2] - old.nodes[a + 2])
            if (!(goes as Limb).nodes.contentEquals((moved[i] as Limb).nodes)) { moved[i] = goes; changed = true }
        }
        return if (changed) stood.with(moved, stood.details) else stood
    }

    /** [lower] begins where the leg [upper] ends, above its own end. */
    private fun continues(upper: Part, lower: Limb): Boolean {
        if (upper !is Limb || upper === lower || upper.move != PartMove.STEP || upper.mirror != lower.mirror) return false
        val a = upper.nodes; val e = a.size - 4; val b = lower.nodes
        return hypot(hypot(a[e] - b[0], a[e + 1] - b[1]), a[e + 2] - b[2]) < max(a[e + 3], b[3]) && b[b.size - 3] < a[e + 1]
    }

    fun join(design: FormDesign): FormDesign = each(design, { setDown(paired(wheels(it))) }) {
        setDown(if (it.details.none { d -> d is Eye }) it else BodyFront.keepFrontSockets(attach(whiskers(face(paired(it))), carryRoots = true)))
    }

    /**
     * The lowest point of what stands or rolls is the ground (IW-175), wherever the answer drew it. What flies, swims
     * or floats by its own answer, or lives in air or water, stays where it was drawn.
     */
    internal fun setDown(design: FormDesign): FormDesign {
        val world = design.world
        if (world.setting == Setting.AIR || world.setting == Setting.WATER || world.setting == Setting.UNDERWATER ||
            world.ground == Ground.WATER
        ) return design
        val life = design.effectiveLife()
        val carry = life.effectiveMotion(design).carry
        if (carry != MotionCarry.ROLL && (carry == MotionCarry.FLOAT || (life.can?.fly ?: 0f) >= 0.5f ||
                design.nature.gait == Gait.FLY || design.nature.gait == Gait.SWIM)
        ) return design
        val low = lowest(design)
        if (!low.isFinite() || abs(low) < TOUCH / 3f) return design
        return design.with(design.parts.map { it.moved(0f, -low, 0f) }, design.details.map { d -> Anatomy.moved(d) { P3(it.x, it.y - low, it.z) } })
    }

    /** The underside of the lowest solid or mark. */
    internal fun lowest(design: FormDesign): Float {
        var low = Float.POSITIVE_INFINITY
        for (p in design.parts) if (solid(p)) low = min(low, when (p) {
            is Ball -> p.center.y - p.radii.y
            is Box -> p.center.y - p.half.y
            is Limb -> (p.nodes.indices step 4).minOf { p.nodes[it + 1] - p.nodes[it + 3] }
        })
        for (d in design.details) {
            val r = when (d) {
                is Eye -> d.radius
                is Spike -> 0f
                is Line -> d.radius
                is Curl -> d.radius
                is Orb -> d.radius
                is Fan -> 0f
            }
            for (q in Anatomy.points(d)) low = min(low, q.y - r)
        }
        return low
    }

    /** A creature that still has no eye gets its pair last, so that nothing is shaped or moved for their sake. */
    fun awaken(design: FormDesign): FormDesign = each(design, { it }) { eyed(it) }

    private fun each(design: FormDesign, thing: (FormDesign) -> FormDesign, repair: (FormDesign) -> FormDesign): FormDesign {
        fun one(d: FormDesign) = when {
            d.parts.none(::solid) -> d
            d.kind == DesignKind.CREATURE -> repair(d)
            d.kind == DesignKind.OBJECT -> thing(d)
            else -> d
        }
        val first = one(design)
        val others = design.others.map(::one)
        if (others.indices.all { others[it] === design.others[it] }) return first
        return first.with(first.parts, first.details, others)
    }

    private fun FormDesign.with(parts: List<Part>, details: List<Detail>, others: List<FormDesign> = this.others) = FormDesign(
        name, story, kind, viewDistance, skin, parts, details, world, nature, life, declaredLegs, others, atX, atZ, drawnLines,
    )

    private fun solid(p: Part) = !(p is Ball && p.cut)

    /** A point of a solid's axis or surface with the clay around it. */
    private class Spot(val x: Float, val y: Float, val z: Float, val r: Float)

    /** Limbs along their chain, balls and boxes by their middle and their six ends. */
    private fun spots(p: Part, side: Float): List<Spot> = when (p) {
        is Limb -> {
            val n = p.nodes
            val out = ArrayList<Spot>()
            out += Spot(n[0], n[1], n[2] * side, n[3])
            var i = 4
            while (i + 3 < n.size) {
                val long = hypot(hypot(n[i] - n[i - 4], n[i + 1] - n[i - 3]), n[i + 2] - n[i - 2])
                val steps = ceil(long / max(0.02f, min(n[i + 3], n[i - 1]))).toInt().coerceIn(1, 16)
                for (k in 1..steps) {
                    val t = k.toFloat() / steps
                    fun at(j: Int) = n[i - 4 + j] + (n[i + j] - n[i - 4 + j]) * t
                    out += Spot(at(0), at(1), at(2) * side, at(3))
                }
                i += 4
            }
            out
        }
        is Ball -> ends(p.center, p.radii, side)
        is Box -> ends(p.center, p.half, side)
    }

    private fun ends(c: P3, r: P3, side: Float): List<Spot> {
        val z = c.z * side
        return listOf(
            Spot(c.x, c.y, z, min(r.x, min(r.y, r.z))),
            Spot(c.x - r.x, c.y, z, 0f), Spot(c.x + r.x, c.y, z, 0f), Spot(c.x, c.y - r.y, z, 0f),
            Spot(c.x, c.y + r.y, z, 0f), Spot(c.x, c.y, z - r.z, 0f), Spot(c.x, c.y, z + r.z, 0f),
        )
    }

    private fun sides(mirror: Boolean) = if (mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)

    /** The eyes look along x more than along z: a being built from the side, whose pairs lie across z = 0. */
    private fun sideways(design: FormDesign): Boolean {
        if (design.life?.front == true) return false
        var x = 0f; var z = 0f
        for (e in design.details) if (e is Eye) for (s in sides(e.mirror)) { x += e.look.x; z += e.look.z * s }
        return abs(x) > SIDEWAYS * abs(z)
    }

    /** Another chain is [a] reflected: the two are a pair written out, not the spine. */
    private fun twinned(a: Limb, all: List<Part>) = all.any { b ->
        b !== a && b is Limb && b.nodes.size == a.nodes.size && a.nodes.indices.step(4).all { i ->
            abs(b.nodes[i] - a.nodes[i]) < 0.02f && abs(b.nodes[i + 1] - a.nodes[i + 1]) < 0.02f &&
                abs(b.nodes[i + 2] + a.nodes[i + 2]) < 0.02f
        }
    }

    /** A body that winds in depth is laid onto z = 0, and all that sits on it goes along, so that pairs stay pairs. */
    private fun flatten(design: FormDesign): FormDesign {
        if (!sideways(design)) return design
        val middle = design.parts.filter { solid(it) && !it.mirror }
        val spine = middle.flatMap { spots(it, 1f) }.filter { it.r > 0f }
        if (spine.isEmpty()) return design
        // The thick of the body, not its ears or the end of its tail, says where its middle is.
        val thick = spine.maxOf { it.r } / 2
        // A tail or a neck is spine however thin: every chain of the middle counts.
        val core = spine.filter { it.r >= thick } +
            middle.filter { it is Limb && it.move != PartMove.STEP && it.move != PartMove.FLAP && !twinned(it, middle) }
                .flatMap { spots(it, 1f) }
        fun under(x: Float, y: Float) = core.minBy { hypot(it.x - x, it.y - y) - it.r }
        fun mid(x: Float, y: Float) = under(x, y).z
        // Depth matters where a pair sits: if the body under every pair is on the plane, the answer is sound.
        val pairs = design.parts.filter { it.mirror }.map { Anatomy.centre(it) } +
            design.details.filter { it.mirror }.map { Anatomy.points(it)[0] }
        if (pairs.none { p -> under(p.x, p.y).let { abs(it.z) > min(OFF_PLANE * it.r, OFF_MOST) } }) return design
        /** A pair given about the body's middle comes to the plane; one given about the plane already stays. */
        fun z(x: Float, y: Float, z: Float, mirror: Boolean): Float {
            val m = mid(x, y)
            return if (!mirror || abs(z - m) < abs(z)) z - m else z
        }
        val parts = design.parts.map { p ->
            when (p) {
                is Limb -> {
                    val n = p.nodes.copyOf()
                    for (i in n.indices step 4) n[i + 2] = z(n[i], n[i + 1], n[i + 2], p.mirror)
                    Limb(n, p.blend, p.mirror, p.move, p.color, p.pattern).also { it.tag = p.tag }
                }
                is Ball -> p.moved(0f, 0f, z(p.center.x, p.center.y, p.center.z, p.mirror) - p.center.z)
                is Box -> p.moved(0f, 0f, z(p.center.x, p.center.y, p.center.z, p.mirror) - p.center.z)
            }
        }
        val details = design.details.map { d -> Anatomy.moved(d) { q -> P3(q.x, q.y, z(q.x, q.y, q.z, d.mirror)) } }
        return design.with(parts, details)
    }

    /** A chain that runs inside a thicker one for most of its length is the same body drawn twice: it is left out. */
    private fun single(design: FormDesign): FormDesign {
        val chains = design.parts.filterIsInstance<Limb>().filter { !it.mirror }.sortedByDescending { Anatomy.volume(it) }
        val gone = HashSet<Part>()
        fun long(l: Limb) = (4 until l.nodes.size step 4).sumOf {
            hypot(hypot(l.nodes[it] - l.nodes[it - 4], l.nodes[it + 1] - l.nodes[it - 3]), l.nodes[it + 2] - l.nodes[it - 2]).toDouble()
        }
        for ((i, outer) in chains.withIndex()) {
            if (outer in gone) continue
            for (inner in chains.drop(i + 1)) {
                if (inner in gone || long(inner) < SECOND_BODY * long(outer)) continue
                // A body is a long chain; a short fat one inside another shapes a chest or a rump.
                if (long(inner) < SLENDER * (3 until inner.nodes.size step 4).maxOf { inner.nodes[it] }) continue
                val of = spots(inner, 1f)
                if (of.count { Anatomy.distance(outer, P3(it.x, it.y, it.z)) < 0f } >= INSIDE * of.size) gone += inner
            }
        }
        return if (gone.isEmpty()) design else design.with(design.parts.filter { it !in gone }, design.details)
    }

    private fun depth(solids: List<Part>, x: Float, y: Float, z: Float): Float {
        val q = P3(x, y, z)
        var best = Float.MAX_VALUE
        for (p in solids) best = min(best, Anatomy.distance(p, q))
        return best
    }

    /** The direction out of the clay at [q]. */
    private fun outward(solids: List<Part>, q: P3): P3 {
        val e = 0.02f
        val x = depth(solids, q.x + e, q.y, q.z) - depth(solids, q.x - e, q.y, q.z)
        val y = depth(solids, q.x, q.y + e, q.z) - depth(solids, q.x, q.y - e, q.z)
        val z = depth(solids, q.x, q.y, q.z + e) - depth(solids, q.x, q.y, q.z - e)
        val l = sqrt(x * x + y * y + z * z)
        return if (l < 1e-6f) P3(0f, 1f, 0f) else P3(x / l, y / l, z / l)
    }

    /** The radius of the clay an eye at [q] sits on. */
    private fun girth(p: Part, q: P3): Float = when (p) {
        is Ball -> cbrt(p.radii.x * p.radii.y * p.radii.z)
        is Box -> cbrt(p.half.x * p.half.y * p.half.z)
        is Limb -> spots(p, if (p.mirror && q.z * p.nodes[2] < 0f) -1f else 1f)
            .minBy { hypot(hypot(it.x - q.x, it.y - q.y), it.z - q.z) }.r
    }

    /**
     * What was drawn stays: one eye, three eyes, eyes of different size. The one thing that cannot be meant is a lone
     * eye on one flank of a head seen from the side, whose far flank was forgotten: it gets its partner there.
     */
    private fun paired(design: FormDesign): FormDesign {
        val eyes = design.details.filterIsInstance<Eye>()
        val solids = design.parts.filter(::solid)
        if (solids.isEmpty() || eyes.all { it.mirror }) return design
        if (!sideways(design) && abs(cos(BodyFront.angle(design))) < ALONG_X) return design
        val partners = eyes.filter { !it.mirror }.mapNotNull { e ->
            val c = e.center
            val host = solids.filter { Anatomy.distance(it, c) < e.radius }.maxByOrNull { Anatomy.volume(it) }
                ?: return@mapNotNull null
            val mid = if (host is Limb) spots(host, 1f).minBy { apart(P3(it.x, it.y, it.z), c) }.z
            else if (host.mirror) 0f else Anatomy.centre(host).z
            if (abs(c.z - mid) < FLANK * e.radius) return@mapNotNull null
            val reach = max(3f * e.radius, 1.6f * girth(host, c))
            if (eyes.any { o -> o !== e && sides(o.mirror).any { apart(P3(o.center.x, o.center.y, o.center.z * it), c) <= reach } }) {
                return@mapNotNull null
            }
            Eye(P3(c.x, c.y, 2f * mid - c.z), e.radius, P3(e.look.x, e.look.y, -e.look.z), e.color, false).also { it.tag = e.tag }
        }
        return if (partners.isEmpty()) design else design.with(design.parts, design.details + partners)
    }

    private fun apart(a: P3, b: P3) = hypot(hypot(a.x - b.x, a.y - b.y), a.z - b.z)

    /** An eye sits on the head, neither buried nor in the air, and is neither a speck nor larger than the head holds. */
    private fun face(design: FormDesign): FormDesign {
        val solids = design.parts.filter(::solid)
        val eyes = design.details.filterIsInstance<Eye>()
        if (eyes.isEmpty()) return design
        // The head is the largest clay that holds an eye: a stalk or a lid under it is no measure.
        val hosts = eyes.map { e ->
            solids.filter { Anatomy.distance(it, e.center) < e.radius }.maxByOrNull { Anatomy.volume(it) }
                ?: solids.minBy { Anatomy.distance(it, e.center) }
        }
        val head = hosts.maxBy { Anatomy.volume(it) }
        val size = girth(head, eyes[0].center)
        val trunk = cbrt(solids.maxOf { Anatomy.volume(it) } / 4.19f)
        // An eye on a thin stalk is measured by the body too.
        val most = MOST_EYE * max(size, STALKED * trunk)
        val marks = design.details.filter { it is Line || it is Spike }

        var changed = false
        val details = design.details.map { d ->
            if (d !is Eye) return@map d
            val radius = d.radius.coerceIn(min(LEAST_EYE * size, most), most)
            var c = d.center
            val gap = depth(solids, c.x, c.y, c.z)
            // Two eyes drawn level and at one depth are a pair: where one sits, both are meant as they are.
            val paired = eyes.any { o ->
                o !== d && abs(o.center.y - c.y) < 0.02f && abs(o.center.z - c.z) < 0.02f &&
                    depth(solids, o.center.x, o.center.y, o.center.z) <= 0.7f * o.radius
            }
            val held = marks.any { m -> Anatomy.points(m).any { hypot(hypot(it.x - c.x, it.y - c.y), it.z - c.z) < 1.5f * radius } }
            if (!held && !paired && gap > 0.7f * radius || !held && !paired && gap < -max(2f * radius, 0.6f * size)) {
                val out = outward(solids, c)
                val far = -0.3f * radius - gap
                c = P3(c.x + out.x * far, c.y + out.y * far, c.z + out.z * far)
            }
            if (radius == d.radius && c === d.center) return@map d
            changed = true
            Eye(c, radius, d.look, d.color, d.mirror).also { it.tag = d.tag }
        }
        return if (changed) design.with(design.parts, details) else design
    }

    /** Whatever touches nothing is moved until it sits, what hangs together moving as one; far off, it is left out. */
    private fun attach(design: FormDesign, carryRoots: Boolean = false): FormDesign {
        val parts = design.parts.toMutableList<Part?>()
        val afloat = floats(design)
        val all = design.parts.indices.filter { solid(design.parts[it]) }
        var changed = false
        fun spotsOf(i: Int) = sides(parts[i]!!.mirror).map { spots(parts[i]!!, it) }
        /** The gap from [i] to the clay of [to], for the worse of its two copies, and the point where it is least. */
        fun gap(i: Int, to: List<Part>): Pair<Float, Spot> = spotsOf(i).map { side ->
            var best = Float.MAX_VALUE
            var at = side[0]
            for (s in side) {
                val d = depth(to, s.x, s.y, s.z) - s.r
                if (d < best) { best = d; at = s }
            }
            best to at
        }.maxBy { it.first }
        // Both copies of a newcomer have to sit: what touches one side of it says nothing of the other.
        fun meet(a: Int, b: Int) = gap(a, listOf(parts[b]!!)).first <= TOUCH ||
            !parts[a]!!.mirror && gap(b, listOf(parts[a]!!)).first <= TOUCH
        fun grow(from: MutableList<Int>, loose: MutableList<Int>) {
            var k = 0
            while (k < from.size) {
                val more = loose.filter { meet(it, from[k]) }
                from += more; loose -= more.toSet()
                k++
            }
        }
        val anchor = all.maxBy { Anatomy.volume(design.parts[it]) }
        val body = mutableListOf(anchor)
        val loose = (all - anchor).toMutableList()
        grow(body, loose)
        // What its own rule lifts or lets circle is meant to float.
        val floats = floats(design)
        loose.removeAll { design.parts[it].tag in floats }
        while (loose.isNotEmpty()) {
            val to = body.map { parts[it]!! }
            val (near, found) = loose.map { it to gap(it, to) }.minBy { it.second.first }
            val cluster = mutableListOf(near)
            loose -= near
            grow(cluster, loose)
            if (another(design, cluster, body, found.first)) { body += cluster; continue }
            changed = true
            if (found.first > TOO_FAR) { cluster.forEach { parts[it] = null }; continue }
            var tries = 0
            var left = found
            while (left.first > TOUCH && tries++ < 4) {
                val s = left.second
                val out = outward(to, P3(s.x, s.y, s.z))
                val far = left.first + SINK * Anatomy.volume(parts[near]!!).let { cbrt(it / 4.19f) }
                // The point found may lie on the reflected copy, whose move in z is the other way round.
                val flip = if (parts[near]!!.mirror && s.z * Anatomy.centre(parts[near]!!).z < 0f) -1f else 1f
                for (i in cluster) parts[i] = parts[i]!!.moved(-out.x * far, -out.y * far, -out.z * far * flip)
                left = gap(near, to)
            }
            body += cluster
        }

        val clay = body.map { parts[it]!! }
        fun thick(d: Detail) = when (d) {
            is Eye -> d.radius
            is Spike -> d.radius
            is Line -> d.radius
            is Orb -> d.radius
            is Curl -> d.radius
            is Fan -> d.width / 2
        }
        // Root ownership is decided before joining moves the clay. A tip near some other part does not own the mark.
        val carried = if (!carryRoots || !changed) design.details else design.details.map { d ->
            val root = Anatomy.points(d).firstOrNull() ?: return@map d
            val owner = all.minByOrNull { Anatomy.distance(design.parts[it], root) } ?: return@map d
            val was = design.parts[owner]
            val now = parts[owner] ?: return@map d
            if (was === now || Anatomy.distance(was, root) > thick(d) || d.tag in afloat) return@map d
            val from = Anatomy.centre(was)
            val to = Anatomy.centre(now)
            val side = if (was.mirror && root.z * from.z < 0f) -1f else 1f
            Anatomy.moved(d) { P3(it.x + (to.x - from.x), it.y + (to.y - from.y), it.z + side * (to.z - from.z)) }
        }
        val marks = carried.toMutableList<Detail?>()
        /** Points along the mark, so that a long line may sit anywhere on its way. */
        fun along(d: Detail, side: Float): List<P3> {
            val p = Anatomy.points(d).map { P3(it.x, it.y, it.z * side) }
            if (d is Fan) return p
            return p + p.zipWithNext { a, b -> P3((a.x + b.x) / 2, (a.y + b.y) / 2, (a.z + b.z) / 2) }
        }
        val sitting = ArrayList<Detail>()
        fun sits(d: Detail) = sides(d.mirror).all { side ->
            along(d, side).any { q ->
                depth(clay, q.x, q.y, q.z) - thick(d) <= MARK_TOUCH || sitting.any { o ->
                    sides(o.mirror).any { s -> along(o, s).any { hypot(hypot(it.x - q.x, it.y - q.y), it.z - q.z) <= thick(o) + thick(d) + TOUCH } }
                }
            }
        }
        val floating = design.details.indices.toMutableList()
        do {
            val found = floating.filter { sits(carried[it]) }
            found.forEach { sitting += carried[it] }
            floating -= found.toSet()
        } while (found.isNotEmpty())
        for (i in floating) {
            val d = carried[i]
            if (sits(d) || d.tag in afloat) continue
            changed = true
            // Of a pair the worse side is brought home; in z its move is the other side's reflected.
            val (side, q) = sides(d.mirror).map { side -> side to along(d, side).minBy { depth(clay, it.x, it.y, it.z) } }
                .maxBy { depth(clay, it.second.x, it.second.y, it.second.z) }
            val gap = depth(clay, q.x, q.y, q.z) - thick(d)
            if (gap > TOO_FAR) { marks[i] = null; continue }
            val out = outward(clay, q)
            val far = gap + 0.5f * thick(d)
            val moved = Anatomy.moved(d) { P3(it.x - out.x * far, it.y - out.y * far, it.z - out.z * far * side) }
            marks[i] = moved
            sitting += moved
        }
        return if (changed) design.with(parts.filterNotNull(), marks.filterNotNull()) else design
    }

    /**
     * Whether what hangs apart is a second being and no part in the air: it stands beside the rest, not over or under
     * it, has a face or a body of its own, and reaches the ground or is too far off to have slipped.
     */
    private fun another(design: FormDesign, cluster: List<Int>, body: List<Int>, gap: Float): Boolean {
        fun all(of: List<Int>) = of.flatMap { i -> sides(design.parts[i].mirror).flatMap { spots(design.parts[i], it) } }
        val own = all(cluster)
        val rest = all(body)
        val beside = own.minOf { it.x - it.r } > rest.maxOf { it.x + it.r } || own.maxOf { it.x + it.r } < rest.minOf { it.x - it.r }
        if (!beside) return false
        val face = design.details.any { d -> d is Eye && cluster.any { Anatomy.distance(design.parts[it], d.center) < d.radius } }
        fun size(of: List<Int>) = of.maxOf { Anatomy.volume(design.parts[it]) }
        if (!face && size(cluster) < OWN_BODY * size(body)) return false
        return gap > TOO_FAR || own.minOf { it.y - it.r } <= min(own.minOf { it.y - it.r }, rest.minOf { it.y - it.r }) + MARK_TOUCH
    }

    private fun floats(design: FormDesign): Set<String> = design.life?.rules.orEmpty().filter {
        it.kind == ActKind.SLIDE && it.axis == ActAxis.Y && it.amount > 0f || it.kind == ActKind.TURN && it.axis == ActAxis.Y ||
            it.step == LifeAction.FLY || it.step == LifeAction.CIRCLE || it.step == LifeAction.RISE
    }.map { it.target }.filter { it.isNotEmpty() }.toSet()

    private fun trunkOf(solids: List<Part>) = cbrt(solids.maxOf { Anatomy.volume(it) } / 4.19f)

    /** The line under a body that was the ground of the drawing: long, level, low and mostly in the air. */
    private fun grounded(design: FormDesign): FormDesign {
        val solids = design.parts.filter(::solid)
        val all = solids.flatMap { spots(it, 1f) }
        val low = all.minOf { it.y - it.r }; val high = all.maxOf { it.y + it.r }
        val long = all.maxOf { it.x + it.r } - all.minOf { it.x - it.r }
        val kept = design.details.filterNot { d ->
            if (d !is Line) return@filterNot false
            val p = d.points
            val wide = p.maxOf { it.x } - p.minOf { it.x }
            if (wide < TRAIL * long || p.maxOf { it.y } - p.minOf { it.y } > LEVEL * wide) return@filterNot false
            if (p.map { it.y }.average() > low + LOW * (high - low)) return@filterNot false
            val along = p + p.zipWithNext { a, b -> P3((a.x + b.x) / 2, (a.y + b.y) / 2, (a.z + b.z) / 2) }
            val gaps = along.map { depth(solids, it.x, it.y, it.z) }
            gaps.count { it > 0f } * 2 >= gaps.size && gaps.max() > AIR
        }
        return if (kept.size == design.details.size) design else design.with(design.parts, kept)
    }

    /**
     * Two thin stalks that rise side by side from a body are one pair: one is the other's reflection, with one colour,
     * length and form. Where no eye looks out of the body itself, the pair carries the eyes, large enough to be read.
     */
    private fun stalks(design: FormDesign): FormDesign {
        val solids = design.parts.filter(::solid)
        val trunk = trunkOf(solids)
        fun tip(l: Limb) = P3(l.nodes[l.nodes.size - 4], l.nodes[l.nodes.size - 3], l.nodes[l.nodes.size - 2])
        fun long(l: Limb) = (4 until l.nodes.size step 4).sumOf {
            hypot(hypot(l.nodes[it] - l.nodes[it - 4], l.nodes[it + 1] - l.nodes[it - 3]), l.nodes[it + 2] - l.nodes[it - 2]).toDouble()
        }.toFloat()
        val thin = solids.filterIsInstance<Limb>().filter { l ->
            !l.mirror && l.move == null && l.nodes.size >= 8 && (3 until l.nodes.size step 4).all { l.nodes[it] < THIN * trunk } &&
                long(l) > 0.5f * trunk && tip(l).y - l.nodes[1] > RISING * long(l) &&
                depth(solids.filter { it !== l }, l.nodes[0], l.nodes[1], l.nodes[2]) < l.nodes[3]
        }
        val pair = thin.asSequence().flatMap { a -> thin.asSequence().map { b -> a to b } }.firstOrNull { (a, b) ->
            a !== b && long(a) >= long(b) && long(a) < 2f * long(b) && a.nodes[2] * b.nodes[2] < 0f &&
                hypot(a.nodes[0] - b.nodes[0], a.nodes[1] - b.nodes[1]) < trunk
        } ?: return restalked(design, thin)
        val (a, b) = pair
        val reach = max(2.5f * a.nodes[a.nodes.size - 1], 0.12f)
        fun on(p: P3, l: Limb) = tip(l).let { hypot(hypot(p.x - it.x, p.y - it.y), p.z - it.z) } < reach
        val eyes = design.details.filterIsInstance<Eye>()
        // Only stalks that carry the eyes are a pair to be made alike; an eye left in the air was a stalk's as well.
        if (eyes.none { on(it.center, a) || on(it.center, b) } ||
            eyes.any { !on(it.center, a) && !on(it.center, b) && depth(solids, it.center.x, it.center.y, it.center.z) <= it.radius }
        ) return design
        val radius = max(eyes.maxOf { it.radius }, STALK_EYE * trunk)
        val nodes = a.nodes.copyOf()
        nodes[nodes.size - 1] = max(nodes[nodes.size - 1], 0.6f * radius)
        val made = Limb(nodes, a.blend, true, null, a.color, a.pattern).also { it.tag = a.tag }
        val parts = design.parts.mapNotNull { p ->
            when {
                p === a -> made
                p === b -> null
                p is Ball && !p.cut && on(p.center, b) -> null
                // The eye takes the place of whatever small ball was drawn at the end.
                p is Ball && !p.cut && !p.mirror && on(p.center, a) -> null
                else -> p
            }
        }
        val end = tip(a)
        val front = if (end.x >= solids.flatMap { spots(it, 1f) }.map { it.x }.average()) 1f else -1f
        val eye = Eye(end, radius, P3(0.6f * front, 0.2f, if (end.z < 0f) -1f else 1f), eyes[0].color, true)
        return design.with(parts, design.details.filter { it !is Eye } + eye)
    }

    /**
     * One thin stalk with an eye at its end, and another eye left in the air: the other stalk was lost. The pair of
     * stalks returns, each with its eye.
     */
    private fun restalked(design: FormDesign, thin: List<Limb>): FormDesign {
        val solids = design.parts.filter(::solid)
        val eyes = design.details.filterIsInstance<Eye>()
        fun tip(l: Limb) = P3(l.nodes[l.nodes.size - 4], l.nodes[l.nodes.size - 3], l.nodes[l.nodes.size - 2])
        for (a in thin) {
            val end = tip(a)
            val reach = max(2.5f * a.nodes[a.nodes.size - 1], 0.12f)
            // A stalk for an eye is thin and ends in a knob; a horn ends bare, and what ends in a head is a neck.
            val thick = a.nodes[a.nodes.size - 1]
            fun size(p: Part) = cbrt(Anatomy.volume(p) / 4.19f)
            if (thick > NECKLESS * trunkOf(solids) || solids.none { it is Ball && size(it) <= KNOB * thick && apart(it.center, end) < reach } ||
                solids.any { it is Ball && size(it) > KNOB * thick && Anatomy.distance(it, end) < 0f }
            ) continue
            val own = eyes.firstOrNull { apart(it.center, end) < reach } ?: continue
            val lost = eyes.firstOrNull { e ->
                apart(e.center, end) >= reach &&
                    // The small clay drawn at its end does not hold it up.
                    depth(solids.filter { it !is Ball || cbrt(Anatomy.volume(it) / 4.19f) > reach }, e.center.x, e.center.y, e.center.z) >
                    e.radius
            } ?: continue
            // Stalks near the mirror plane stand apart by their own width.
            val side = if (a.nodes[2] < 0f) -1f else 1f
            val shift = side * max(abs(a.nodes[2]), 2f * a.nodes[3]) - a.nodes[2]
            val radius = max(max(own.radius, lost.radius), STALK_EYE * trunkOf(solids))
            val nodes = FloatArray(a.nodes.size) { if (it % 4 == 2) a.nodes[it] + shift else a.nodes[it] }
            nodes[nodes.size - 1] = max(nodes[nodes.size - 1], 0.6f * radius)
            val made = Limb(nodes, a.blend, true, null, a.color, a.pattern).also { it.tag = a.tag }
            val parts = design.parts.mapNotNull { p ->
                when {
                    p === a -> made
                    p !is Ball || p.cut -> p
                    // What sat at the end of the lost stalk goes with it; the other end's is doubled.
                    apart(p.center, lost.center) < reach &&
                        depth(solids.filter { it !== p }, p.center.x, p.center.y, p.center.z) > 0f -> null
                    !p.mirror && apart(p.center, end) < reach ->
                        Ball(P3(p.center.x, p.center.y, p.center.z + shift), p.radii, false, p.blend, true, p.color, p.pattern)
                            .also { it.tag = p.tag }
                    else -> p
                }
            }
            val eye = Eye(tip(made), radius, P3(own.look.x, own.look.y, side * max(abs(own.look.z), 0.5f)), own.color, true)
                .also { it.tag = own.tag }
            return design.with(parts, design.details.filter { it !is Eye } + eye)
        }
        return design
    }

    /**
     * Nothing that carries a being is a mere wire: body, neck and legs are no thinner than a share of the whole being's
     * size. Tails, tentacles, horns and feelers may taper to nothing.
     */
    private fun floored(design: FormDesign): FormDesign {
        val solids = design.parts.filter(::solid)
        if (solids.isEmpty()) return design
        val all = solids.flatMap { p -> sides(p.mirror).flatMap { spots(p, it) } }
        val extent = maxOf(
            all.maxOf { it.x + it.r } - all.minOf { it.x - it.r },
            all.maxOf { it.y + it.r } - all.minOf { it.y - it.r },
            all.maxOf { it.z + it.r } - all.minOf { it.z - it.r },
        )
        fun carried(p: Part) = p is Limb && (p.move == PartMove.STEP || p.move == PartMove.FLAP || p.move == PartMove.WAG)
        val body = solids.filter { !carried(it) && !it.mirror }.maxByOrNull { Anatomy.volume(it) } ?: return design
        // The weight is shared: of more than four legs each may be thinner, its cross-section in proportion.
        val legs = solids.sumOf { (if (it is Limb && it.move == PartMove.STEP) (if (it.mirror) 2 else 1) else 0).toInt() }
        val legLeast = LEG_LEAST * sqrt(4f / max(4, legs))
        var changed = false
        val parts = design.parts.map { p ->
            if (p !is Limb) return@map p
            // A neck or a trunk has other clay on it in two places or more.
            val holds = p === body || !p.mirror && p.move != PartMove.WAG && solids.count { q ->
                q !== p && q !is Limb && Anatomy.distance(p, Anatomy.centre(q)) < cbrt(Anatomy.volume(q) / 4.19f)
            } >= 2
            val floor = extent * if (holds) NECK_LEAST else if (p.move == PartMove.STEP) legLeast else return@map p
            val n = p.nodes
            // Only a wire along its whole length is thickened: a slim ankle below a full thigh is drawn so.
            if ((3 until n.size step 4).any { n[it] >= floor }) return@map p
            changed = true
            Limb(FloatArray(n.size) { if (it % 4 == 3) max(n[it], floor) else n[it] }, p.blend, p.mirror, p.move, p.color, p.pattern)
                .also { it.tag = p.tag }
        }
        return if (changed) design.with(parts, design.details) else design
    }

    /** A creature without an eye gets a pair on its front end: the end of the body that stands out and up most. */
    private fun eyed(design: FormDesign): FormDesign {
        if (design.details.any { it is Eye }) return design
        // Five or more limbs (tentacles, a centipede's legs) are sculpted and walked by where the eyes are: left as drawn.
        if (design.parts.filterIsInstance<Limb>().sumOf { (if (it.mirror) 2 else 1).toInt() } >= MANY_LIMBS) return design
        val solids = design.parts.filter(::solid)
        val trunk = trunkOf(solids)
        val clay = solids.filter { !(it is Limb && (it.move == PartMove.STEP || it.move == PartMove.FLAP)) }.ifEmpty { solids }
        val all = clay.flatMap { spots(it, 1f) }.filter { it.r > 0f }
        // The face looks where the feet point; without feet that say it, where the body goes.
        val toes = design.parts.filterIsInstance<Limb>().filter(::footed).sumOf { l ->
            (l.nodes[foot(l)] - l.nodes[ankle(l)]).toDouble()
        }.toFloat()
        val body = BodyFront.angle(design)
        val angle = if (abs(toes) > 0.1f * trunk && abs(sin(body)) < 0.2f) (if (toes > 0f) 0f else PI.toFloat()) else body
        val fx = cos(angle); val fz = sin(angle)
        val middle = all.map { it.x * fx + it.z * fz }.let { (it.min() + it.max()) / 2 }
        val thick = all.filter { it.r >= HEADLIKE * trunk }.ifEmpty { all }
        val head = thick.maxBy { it.x * fx + it.z * fz - middle + it.y + it.r }
        // A short dark stroke high on the head is a closed eye: the face is there.
        val asleep = design.details.any { d ->
            d is Line && d.points.size >= 3 && dark(d.color) && d.points.all {
                hypot(it.x - head.x, it.y - head.y) < 1.3f * head.r && it.y > head.y
            }
        }
        if (asleep) return design
        // A face nobody drew is small and quiet: measured by the head, but never large beside the body, and set in.
        val r = min(EYE_OF_HEAD * head.r, QUIET_EYE * trunk)
        fun on(x: Float, y: Float, z: Float): P3 {
            val l = sqrt(x * x + y * y + z * z)
            var q = P3(head.x, head.y, head.z)
            var far = 0f
            // Out along the ray until the skin, so that the eye is not buried by what else is there.
            while (far < 3f * trunk && depth(solids, q.x, q.y, q.z) < -QUIET_SET * r) {
                far += 0.01f
                q = P3(head.x + x / l * far, head.y + y / l * far, head.z + z / l * far)
            }
            return q
        }
        // A face along the body has an eye on each side of it; one turned to the person has both side by side.
        val along = abs(fx) > abs(fz)
        val ahead = if (along) 0.7f else 0.8f
        val apart = if (along) 0.62f else 0.45f
        fun eye(side: Float, mirror: Boolean) = Eye(
            on(ahead * fx - apart * side * fz, 0.35f, ahead * fz + apart * side * fx), r,
            P3(fx - 0.7f * side * fz, 0f, fz + 0.7f * side * fx), DARK, mirror,
        )
        val eyes = if (abs(fz) < 0.05f && abs(head.z) < 0.3f * head.r) listOf(eye(fx, true)) else listOf(eye(1f, false), eye(-1f, false))
        // Now that it has a face, no foot points away from it.
        val parts = design.parts.map { p ->
            if (p !is Limb || !footed(p)) return@map p
            val end = foot(p); val from = ankle(p)
            val back = (p.nodes[end] - p.nodes[from]) * fx + (p.nodes[end + 2] - p.nodes[from + 2]) * fz
            if (back >= 0f) return@map p
            val n = p.nodes.copyOf()
            n[end] -= 2f * back * fx
            n[end + 2] -= 2f * back * fz
            Limb(n, p.blend, p.mirror, p.move, p.color, p.pattern).also { it.tag = p.tag }
        }
        return design.with(parts, design.details + eyes)
    }

    private fun foot(l: Limb) = if (l.nodes[1] < l.nodes[l.nodes.size - 3]) 0 else l.nodes.size - 4

    private fun ankle(l: Limb) = if (foot(l) == 0) 4 else l.nodes.size - 8

    /** A leg of three nodes or more that comes down to the ground and ends in a short piece. */
    private fun footed(l: Limb): Boolean {
        if (l.move == PartMove.FLAP || l.move == PartMove.WAG || l.nodes.size < 12) return false
        val n = l.nodes
        val ys = (1 until n.size step 4).map { n[it] }
        if (ys.min() >= 0.3f || ys.max() - ys.min() <= 0.35f) return false
        fun piece(a: Int, b: Int) = hypot(hypot(n[a] - n[b], n[a + 1] - n[b + 1]), n[a + 2] - n[b + 2])
        return piece(foot(l), ankle(l)) <= 0.45f * (4 until n.size step 4).sumOf { piece(it, it - 4).toDouble() }.toFloat()
    }

    private fun dark(color: Int) = (color shr 16 and 255) + (color shr 8 and 255) + (color and 255) < 200

    /**
     * Whiskers (two or more thin mirrored lines that stick out of the face below the eyes) start beside the nose and run
     * sideways, below the eyes, so that they are never a bar across the face.
     */
    private fun whiskers(design: FormDesign): FormDesign {
        val eyes = design.details.filterIsInstance<Eye>()
        if (eyes.isEmpty()) return design
        val solids = design.parts.filter(::solid)
        val eye = eyes.minBy { it.center.y }
        val c = eye.center
        val host = solids.filter { Anatomy.distance(it, c) < 2f * eye.radius }.maxByOrNull { Anatomy.volume(it) } ?: return design
        val size = girth(host, c)
        val found = design.details.filter { d ->
            if (d !is Line || !d.mirror || d.radius > HAIR * size) return@filter false
            val root = d.points.first(); val tip = d.points.last()
            val long = hypot(hypot(tip.x - root.x, tip.y - root.y), tip.z - root.z)
            long > 0.4f * size && root.y < c.y && hypot(hypot(root.x - c.x, root.y - c.y), abs(root.z) - abs(c.z)) < 1.5f * size &&
                depth(solids, tip.x, tip.y, tip.z) > 0.2f * size
        }
        if (found.size < 2) return design
        val under = c.y - eye.radius * 1.5f
        val details = design.details.map { d ->
            if (d !in found) return@map d
            d as Line
            val root = d.points.first()
            val side = if (root.z < 0f) -1f else 1f
            val y = min(root.y, under)
            val points = d.points.map { p ->
                val far = hypot(hypot(p.x - root.x, p.y - root.y), p.z - root.z)
                P3(root.x + (p.x - root.x) * BACK, min(under, y + (p.y - root.y) * DROOP), root.z + side * far * 0.9f)
            }
            Line(points, min(d.radius, THREAD * size), d.color, true).also { it.tag = d.tag }
        }
        return design.with(design.parts, details)
    }

    /** A box under an oval rim drawn as a closed level line is round: a cup, not a crate. */
    private fun rounded(design: FormDesign): FormDesign {
        val rims = design.details.filterIsInstance<Line>().filter { l ->
            val p = l.points
            val x = p.maxOf { it.x } - p.minOf { it.x }; val z = p.maxOf { it.z } - p.minOf { it.z }
            p.size >= 6 && hypot(hypot(p.first().x - p.last().x, p.first().y - p.last().y), p.first().z - p.last().z) < 0.1f * x &&
                z > 0.4f * x && p.maxOf { it.y } - p.minOf { it.y } < 0.15f * x
        }
        if (rims.isEmpty()) return design
        var changed = false
        val parts = design.parts.map { p ->
            if (p !is Box || p.mirror) return@map p
            val under = rims.any { l ->
                val low = l.points.minOf { it.x }; val high = l.points.maxOf { it.x }
                val half = (high - low) / 2
                abs(p.center.x - (low + high) / 2) < 0.25f * half && p.half.x < 1.3f * half && p.half.z > 0.4f * p.half.x &&
                    p.center.y < l.points.maxOf { it.y }
            }
            if (!under) return@map p
            changed = true
            Box(
                p.center, p.half, OVAL, p.yaw, p.blend, false, p.taperX, p.taperZ, p.shiftX, p.shiftZ, p.color, p.pattern,
            ).also { it.tag = p.tag }
        }
        return if (changed) design.with(parts, design.details) else design
    }

    /** A wheel (a mirrored flat disc under a thing) reaches into the body above it; what sits on it goes along. */
    private fun wheels(design: FormDesign): FormDesign {
        val discs = design.parts.filterIsInstance<Ball>().filter {
            !it.cut && it.mirror && abs(it.radii.x - it.radii.y) < 0.25f * it.radii.x && it.radii.z < 0.75f * it.radii.x
        }
        if (discs.isEmpty()) return design
        fun same(a: P3, b: P3, r: Float) = hypot(a.x - b.x, a.y - b.y) < r
        val tyres = discs.filter { d -> discs.none { it !== d && it.radii.x > d.radii.x && same(it.center, d.center, it.radii.x) } }
        val body = design.parts.filter { p -> solid(p) && !p.mirror }
        // A well carved round a wheel would leave air above it.
        val wells = design.parts.filter { p -> p is Ball && p.cut && tyres.any { hypot(p.center.x - it.center.x, p.center.y - it.center.y) < 2f * it.radii.y } }
        var parts = design.parts
        var details = design.details
        for (t in tyres) {
            val c = t.center; val r = t.radii.y
            val z = abs(c.z) - t.radii.z
            var y = c.y
            while (y < c.y + 3f * r) {
                val q = P3(c.x, y, z)
                // A box is a box here, corners and all, not the ellipsoid inside it.
                if (body.any {
                        if (it !is Box) Anatomy.distance(it, q) < 0f
                        else abs(q.x - it.center.x) < it.half.x && abs(q.y - it.center.y) < it.half.y && abs(q.z - it.center.z) < it.half.z
                    }
                ) break
                y += 0.01f
            }
            if (y >= c.y + 3f * r) continue
            val lift = y - (c.y + r) + HELD * r
            if (lift <= 0f) continue
            fun carried(p: P3) = same(p, c, 1.1f * r) && abs(p.z) > z - t.radii.z
            parts = parts.map { p -> if (p is Ball && !p.cut && p.mirror && carried(p.center)) p.moved(0f, lift, 0f) else p }
            details = details.map { d ->
                if (Anatomy.points(d).all(::carried)) Anatomy.moved(d) { P3(it.x, it.y + lift, it.z) } else d
            }
        }
        return if (parts === design.parts) design else design.with(parts.filter { it !in wells }, details)
    }

    /** A side view's eyes often look half toward the viewer; a face toward the viewer has no lean along x. */
    private const val SIDEWAYS = 0.3f
    /** A body part this far off the plane, in its own radius, breaks the mirror. */
    private const val OFF_PLANE = 0.5f
    /** Nor this far in metres, however thick: the copy of a small eye would float. */
    private const val OFF_MOST = 0.12f
    /** A second body is at least this long beside the first, and this much of it lies inside. */
    private const val SECOND_BODY = 0.6f
    private const val INSIDE = 0.7f
    private const val LEAST_EYE = 0.1f
    private const val MOST_EYE = 0.8f
    /** A tongue, a horn or a whisker is thin beside the head, and reaches no further than three head widths. */
    private const val THIN = 0.35f
    private const val TOUCH = 0.03f
    /** A whisker or a curl may hover this much by intent. */
    private const val MARK_TOUCH = 0.09f
    private const val SLENDER = 6f
    private const val STALKED = 0.35f
    private const val SINK = 0.3f
    private const val TOO_FAR = 1f
    /** A drawn ground line is this long beside the body, this level, this low, with air this high above it. */
    private const val TRAIL = 0.45f
    private const val LEVEL = 0.2f
    private const val LOW = 0.35f
    private const val AIR = 0.04f
    /** A stalk rises by this share of its length; its eye is this large beside the body. */
    private const val RISING = 0.5f
    private const val STALK_EYE = 0.25f
    /** The front end is at least this thick beside the body; its eyes are this large beside it. */
    private const val HEADLIKE = 0.35f
    private const val MANY_LIMBS = 5
    private const val EYE_OF_HEAD = 0.28f
    private const val QUIET_EYE = 0.12f
    private const val QUIET_SET = 0.6f
    /** A stalk's end is this thin beside the body, and its knob this many times as large as that. */
    private const val NECKLESS = 0.15f
    private const val KNOB = 2f
    /** The least radius of a body or neck and of a leg, as shares of the being's largest measure. */
    private const val NECK_LEAST = 0.022f
    private const val LEG_LEAST = 0.016f
    /** A front this near to x is a side view; an eye this many radii off the middle is on a flank. */
    private const val ALONG_X = 0.7f
    private const val FLANK = 0.7f
    /** A second being without a face has a body at least this large beside the first. */
    private const val OWN_BODY = 0.5f
    private const val DARK = 0x3a2a1c
    /** A whisker is this thin beside the head, is drawn this thick at most, leans this much along x and y. */
    private const val HAIR = 0.08f
    private const val THREAD = 0.022f
    private const val BACK = 0.2f
    private const val DROOP = 0.4f
    /** A wheel reaches this share of its radius into the body. */
    private const val HELD = 0.2f
}
