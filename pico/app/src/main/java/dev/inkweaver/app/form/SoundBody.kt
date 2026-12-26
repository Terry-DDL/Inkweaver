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
 * Makes any creature answer with eyes one sound body (IW-160), by laws of shape alone. [settle] comes before [Anatomy]:
 * the body onto the mirror plane, one chain for one body, nothing that touches nothing. [join] comes after it: eyes on
 * the head and alike, nothing on the head larger than the head, and again nothing loose, for standing can pull parts
 * apart. A sound answer comes back as the same object.
 */
object SoundBody {
    fun settle(design: FormDesign): FormDesign = each(ClosedRings.close(design), { rounded(it) }) {
        val laid = stalks(grounded(it))
        floored(if (laid.details.none { d -> d is Eye }) laid else attach(measured(stalks(single(flatten(grounded(it)))))))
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
        return if (changed) stood.with(moved, stood.details) else stood
    }

    fun join(design: FormDesign): FormDesign = each(design, { setDown(paired(wheels(it))) }, ::gathered) {
        setDown(
            if (it.details.none { d -> d is Eye }) it
            else BodyFront.keepFrontSockets(surfaced(attach(whiskers(face(paired(coated(it))))))),
        )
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

    private fun each(
        design: FormDesign,
        thing: (FormDesign) -> FormDesign,
        shapes: (FormDesign) -> FormDesign = { it },
        repair: (FormDesign) -> FormDesign,
    ): FormDesign {
        fun one(d: FormDesign) = when {
            d.parts.none(::solid) -> d
            d.kind == DesignKind.CREATURE -> repair(d)
            d.kind == DesignKind.OBJECT -> thing(d)
            d.kind == DesignKind.ABSTRACT -> shapes(d)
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
     * A four-legged being's head wears its body's coat: a bare human skin on it is a slip. On a dark coat the eyes are
     * light, so that the face can be read.
     */
    private fun coated(design: FormDesign): FormDesign {
        val solids = design.parts.filter(::solid)
        val eyes = design.details.filterIsInstance<Eye>()
        if (eyes.isEmpty() || solids.isEmpty()) return design
        val body = solids.filter { !(it is Limb && (it.move == PartMove.STEP || it.move == PartMove.FLAP)) }
            .maxByOrNull { Anatomy.volume(it) } ?: return design
        fun holds(p: Part) = eyes.any { Anatomy.distance(p, it.center) < it.radius }
        val head = solids.filter { it !== body && it is Ball && holds(it) }.maxByOrNull { Anatomy.volume(it) }
        fun colour(p: Part) = p.color ?: design.skin.tint
        val legs = solids.sumOf { (if (it is Limb && it.move == PartMove.STEP) (if (it.mirror) 2 else 1) else 0).toInt() }
        var parts = design.parts
        if (head != null && legs >= 4 && bare(colour(head)) && !bare(colour(body)) && !Face.person(design)) {
            val was = colour(head)
            val near = Anatomy.centre(head)
            val reach = 2f * cbrt(Anatomy.volume(head) / 4.19f)
            // Ears, nose and lids of the same skin go with it.
            parts = parts.map { p ->
                if (p is Limb && p !== head || !solid(p) || colour(p) != was || apart(Anatomy.centre(p), near) > reach) return@map p
                p as? Ball ?: return@map p
                Ball(p.center, p.radii, false, p.blend, p.mirror, colour(body), body.pattern).also { it.tag = p.tag }
            }
        }
        val coat = if (parts === design.parts) colour(head ?: body) else colour(body)
        var details = design.details
        if (light(coat) < DARK_COAT && eyes.any { light(it.color) < LIT_EYE }) {
            details = details.map { d ->
                if (d !is Eye || light(d.color) >= LIT_EYE) d
                else Eye(d.center, d.radius, d.look, AMBER, d.mirror).also { it.tag = d.tag }
            }
        }
        return if (parts === design.parts && details === design.details) design else design.with(parts, details)
    }

    private fun light(color: Int) = 0.3f * (color shr 16 and 255) + 0.6f * (color shr 8 and 255) + 0.1f * (color and 255)

    /** A human skin tone: light, red over green over blue, none of them far behind. */
    private fun bare(color: Int): Boolean {
        val r = color shr 16 and 255; val g = color shr 8 and 255; val b = color and 255
        return r > 170 && g > 0.68f * r && g < 0.9f * r && b > 0.5f * r && b < 0.93f * g
    }

    /** One eye as it is seen: a mirrored mark is two of them. */
    private class Seen(val of: Eye, val c: P3, val look: P3, val host: Part) {
        val r get() = of.radius
    }

    private fun apart(a: P3, b: P3) = hypot(hypot(a.x - b.x, a.y - b.y), a.z - b.z)

    /**
     * One head has two eyes, alike and side by side. A lone one gets its partner; of three or more the best pair stays,
     * unless four or more of one size in an even number make a many-eyed being. A closed eye, drawn as an arc, counts.
     */
    private fun paired(design: FormDesign): FormDesign {
        val solids = design.parts.filter(::solid)
        val eyes = design.details.filterIsInstance<Eye>()
        if (eyes.isEmpty() || solids.isEmpty()) return design
        val seen = eyes.flatMap { e ->
            val c = e.center
            val host = solids.filter { Anatomy.distance(it, c) < e.radius }.maxByOrNull { Anatomy.volume(it) }
                ?: solids.minBy { Anatomy.distance(it, c) }
            val one = Seen(e, c, e.look, host)
            if (!e.mirror || abs(c.z) < 0.5f * e.radius) listOf(one)
            else listOf(one, Seen(e, P3(c.x, c.y, -c.z), P3(e.look.x, e.look.y, -e.look.z), host))
        }
        // Eyes near each other, and the two of a mirrored mark, belong to one head.
        val heads = ArrayList<MutableList<Seen>>()
        for (e in seen) {
            val near = heads.filter { h ->
                h.any { o ->
                    o.of === e.of || o.host === e.host ||
                        abs(o.c.y - e.c.y) < min(o.r, e.r) && max(o.r, e.r) <= UNLIKE * min(o.r, e.r) ||
                        apart(o.c, e.c) <= max(3f * max(o.r, e.r), 1.6f * max(girth(o.host, o.c), girth(e.host, e.c)))
                }
            }
            val made = mutableListOf(e)
            near.forEach { made += it }
            heads.removeAll(near.toSet())
            heads += made
        }
        // Two like eyes, each alone at the end of something thin, are the two of one face.
        if (seen.size == 2 && heads.size == 2 && seen.maxOf { it.r } <= UNLIKE * seen.minOf { it.r } &&
            seen.all { girth(it.host, it.c) < TIP * it.r || depth(solids, it.c.x, it.c.y, it.c.z) > 0f }
        ) return design
        val side = sideways(design)
        val kept = ArrayList<Detail>()
        var changed = false
        for (head in heads) {
            val host = head.maxBy { Anatomy.volume(it.host) }.host
            val mid = if (host is Limb) spots(host, 1f).minBy { apart(P3(it.x, it.y, it.z), head[0].c) }.let { P3(it.x, it.y, it.z) }
            else Anatomy.centre(host).let { P3(it.x, it.y, if (host.mirror) 0f else it.z) }
            /** How far [p] is from the head's middle, across the face. */
            fun across(p: P3) = if (side) p.z - mid.z else p.x - mid.x
            val many = head.size >= 4 && head.size % 2 == 0 && head.maxOf { it.r } <= UNLIKE * head.minOf { it.r }
            if (head.size == 2 || many) {
                head.map { it.of }.distinct().forEach { kept += it }
                continue
            }
            if (head.size == 1) {
                val lone = head[0]
                if (closedEye(design, lone)) { kept += lone.of; continue }
                changed = true
                val size = girth(host, lone.c)
                val off = across(lone.c)
                if (abs(off) >= 0.7f * lone.r) {
                    val c = seated(solids, mid, mirrored(lone.c, side, mid), lone.r)
                    kept += lone.of.takeUnless { it.mirror } ?: Eye(lone.c, lone.r, lone.look, lone.of.color, false).also { it.tag = lone.of.tag }
                    kept += Eye(c, lone.r, turned(lone.look, side), lone.of.color, false).also { it.tag = lone.of.tag }
                } else {
                    // One in the middle of the face becomes two beside it, no larger than the face holds.
                    val r = min(lone.r, 0.32f * size).coerceAtLeast(min(lone.r, LEAST_EYE * size))
                    val step = max(max(1.15f * r, 0.35f * size), APART / 2)
                    for (s in floatArrayOf(-1f, 1f)) {
                        val at = if (side) P3(lone.c.x, lone.c.y, mid.z + s * step) else P3(mid.x + s * step, lone.c.y, lone.c.z)
                        val to = if (side) P3(lone.look.x, lone.look.y, s * max(abs(lone.look.x), 0.5f))
                        else P3(0.3f * s, lone.look.y, lone.look.z)
                        kept += Eye(seated(solids, mid, at, r), r, to, lone.of.color, false).also { it.tag = lone.of.tag }
                    }
                }
                continue
            }
            changed = true
            val largest = head.maxOf { it.r }
            val (a, b) = head.indices.flatMap { i -> (i + 1 until head.size).map { head[i] to head[it] } }.minBy { (a, b) ->
                val r = (a.r + b.r) / 2
                // Level, one size, one on each side; of equals the larger pair. Two on one spot are no pair.
                (abs(a.c.y - b.c.y) + abs(a.r - b.r) + abs(across(a.c) + across(b.c)) / 2) / r - r / largest +
                    if (apart(a.c, b.c) < max(r, APART)) 10f else 0f
            }
            if (a.of === b.of) kept += a.of
            else for (e in listOf(a, b)) kept += Eye(e.c, e.r, e.look, e.of.color, false).also { it.tag = e.of.tag }
        }
        if (!changed) return design
        return design.with(design.parts, design.details.filter { it !is Eye } + kept)
    }

    private fun mirrored(p: P3, side: Boolean, mid: P3) =
        if (side) P3(p.x, p.y, 2f * mid.z - p.z) else P3(2f * mid.x - p.x, p.y, p.z)

    private fun turned(look: P3, side: Boolean) = if (side) P3(look.x, look.y, -look.z) else P3(-look.x, look.y, look.z)

    /** An arc drawn level with a lone eye is the other one, shut. */
    private fun closedEye(design: FormDesign, open: Seen) = design.details.any { d ->
        d is Line && d.points.size >= 3 && dark(d.color) && d.points.all {
            abs(it.y - open.c.y) < 2.5f * open.r && apart(it, open.c) < 7f * open.r
        } && d.points.maxOf { it.x } - d.points.minOf { it.x } + d.points.maxOf { it.z } - d.points.minOf { it.z } < 5f * open.r &&
            d.points.all { apart(it, open.c) > open.r }
    }

    /** [p] brought to the skin along the ray from the head's middle, so that an eye is neither buried nor in the air. */
    private fun seated(solids: List<Part>, mid: P3, p: P3, r: Float): P3 {
        val x = p.x - mid.x; val y = p.y - mid.y; val z = p.z - mid.z
        val l = sqrt(x * x + y * y + z * z)
        if (l < 1e-4f) return p
        fun at(far: Float) = P3(mid.x + x / l * far, mid.y + y / l * far, mid.z + z / l * far)
        fun gap(q: P3) = depth(solids, q.x, q.y, q.z)
        var far = l
        while (gap(at(far)) < -0.4f * r && far < l + 3f) far += 0.01f
        while (gap(at(far)) > 0f && far > 0.02f) far -= 0.01f
        return at(far)
    }

    /**
     * A body is no thinner than what it holds up and no thicker than lets it show: its cross-section follows its own
     * length, the legs that carry it, the head on it and the limbs that have to stand out of it.
     */
    private fun measured(design: FormDesign): FormDesign {
        val solids = design.parts.filter(::solid)
        fun carried(p: Part) = p is Limb && (p.move == PartMove.STEP || p.move == PartMove.FLAP)
        val body = solids.filter { !carried(it) && !it.mirror }.maxByOrNull { Anatomy.volume(it) } ?: return design
        val limbs = solids.filterIsInstance<Limb>().filter { it !== body && it.nodes.size >= 8 }
        val legs = limbs.filter { it.move == PartMove.STEP }
        val eyes = design.details.filterIsInstance<Eye>()
        val head = solids.filter { p -> p !== body && p is Ball && eyes.any { Anatomy.distance(p, it.center) < it.radius } }
            .maxByOrNull { Anatomy.volume(it) } as Ball?
        // What holds nothing up may be as flat or as round as it was drawn.
        if (legs.isEmpty() && head == null) return design
        val spots = spots(body, 1f).filter { it.r > 0f }
        val thick: Float
        val long: Float
        if (body is Limb) {
            thick = spots.maxOf { it.r }
            long = spots.maxOf { a -> hypot(hypot(a.x - spots[0].x, a.y - spots[0].y), a.z - spots[0].z) }
        } else {
            val r = if (body is Ball) body.radii else (body as Box).half
            val sorted = floatArrayOf(r.x, r.y, r.z).also { it.sort() }
            thick = sorted[1]
            long = 2f * sorted[2]
        }
        val root = legs.maxOfOrNull { l -> max(l.nodes[3], l.nodes[l.nodes.size - 1]) } ?: 0f
        val face = head?.let { cbrt(it.radii.x * it.radii.y * it.radii.z) } ?: 0f
        val least = max(max(min(root, 2f * thick + 0.05f), HOLDS * face), long / SLIMMEST)
        var k = 1f
        if (thick < least) k = min(least / thick, FATTEN)
        else {
            // Legs and neck stand out of the body by at least half of their length, together.
            // A short neck is hidden by right; legs and arms are not.
            val out = limbs.filter { l ->
                l.move != PartMove.WAG && depth(listOf(body), l.nodes[0], l.nodes[1], l.nodes[2]) < l.nodes[3] &&
                    (head == null || spots(l, 1f).none { Anatomy.distance(head, P3(it.x, it.y, it.z)) < 0f })
            }.map { l -> spots(l, 1f) }
            fun showing(k: Float): Float {
                val slim = scaled(body, k)
                var clear = 0; var all = 0
                for (l in out) for (s in l) { all++; if (depth(listOf(slim), s.x, s.y, s.z) > 0f) clear++ }
                val hidden = head != null && Anatomy.distance(slim, head.center) < -face
                return if (hidden) 0f else if (out.size < 2) 1f else clear.toFloat() / all
            }
            // Thick for its length or for its head, and only then: a ball of a body with short legs is a sound one.
            if (out.size >= 2 || head != null) {
                if (showing(1f) < SWALLOWED) {
                    while (showing(k) < SHOWS && k > SLIM_MOST && thick * k > least) k *= 0.92f
                    if (showing(k) <= showing(1f)) k = 1f
                }
            }
        }
        if (k == 1f) return design
        val slim = scaled(body, k)
        return design.with(design.parts.map { if (it === body) slim else it }, design.details)
    }

    /** [p] with its cross-section [k] times as wide; its length stays. */
    private fun scaled(p: Part, k: Float): Part = when (p) {
        is Limb -> Limb(FloatArray(p.nodes.size) { if (it % 4 == 3) p.nodes[it] * k else p.nodes[it] }, p.blend, p.mirror, p.move, p.color, p.pattern)
        is Ball -> Ball(p.center, cross(p.radii, k), p.cut, p.blend, p.mirror, p.color, p.pattern)
        is Box -> Box(
            p.center, cross(p.half, k), p.round, p.yaw, p.blend, p.mirror, p.taperX, p.taperZ, p.shiftX, p.shiftZ, p.color, p.pattern,
        )
    }.also { it.tag = p.tag }

    private fun cross(r: P3, k: Float): P3 {
        val longest = max(r.x, max(r.y, r.z))
        // A round body has no length to keep.
        val round = longest < 1.3f * min(r.x, min(r.y, r.z))
        fun of(v: Float) = if (!round && v == longest) v else v * k
        return P3(of(r.x), of(r.y), of(r.z))
    }

    /** Eyes on the head, alike and in proportion, both of a pair; nothing thin on the head longer than the head. */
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
        val mean = eyes.map { it.radius }.average().toFloat()
        val alike = eyes.maxOf { it.radius } > UNLIKE * eyes.minOf { it.radius }

        var changed = false
        val details = design.details.map { d ->
            if (d !is Eye) return@map d
            val radius = (if (alike) mean else d.radius).coerceIn(min(LEAST_EYE * size, most), most)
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
        val parts = design.parts.map { p ->
            if (p !is Limb || p === head || p.move != null || p.nodes.size < 8) return@map p
            val n = p.nodes
            if ((0 until n.size / 4).any { n[it * 4 + 3] > THIN * size }) return@map p
            val first = Anatomy.distance(head, P3(n[0], n[1], n[2]))
            if (first > n[3]) return@map p
            val far = (4 until n.size step 4).maxOf { hypot(hypot(n[it] - n[0], n[it + 1] - n[1]), n[it + 2] - n[2]) }
            val k = LONGEST * size / far
            if (k >= 1f) return@map p
            changed = true
            val made = FloatArray(n.size) { i -> if (i % 4 == 3) n[i] else n[i % 4] + (n[i] - n[i % 4]) * k }
            Limb(made, p.blend, p.mirror, p.move, p.color, p.pattern).also { it.tag = p.tag }
        }
        val short = details.map { d ->
            if (d !is Line && d !is Spike) return@map d
            val points = Anatomy.points(d)
            val root = points.first()
            if (Anatomy.distance(head, root) > 0.25f * size) return@map d
            // A mark that ends on the body lies along it: only what sticks out can be too long.
            val tip = points.last()
            if (depth(solids, tip.x, tip.y, tip.z) < MARK_TOUCH) return@map d
            val far = points.maxOf { hypot(hypot(it.x - root.x, it.y - root.y), it.z - root.z) }
            val k = LONGEST * size / far
            if (k >= 1f) return@map d
            changed = true
            Anatomy.moved(d) { q -> P3(root.x + (q.x - root.x) * k, root.y + (q.y - root.y) * k, root.z + (q.z - root.z) * k) }
        }
        return if (changed) design.with(parts, short) else design
    }

    /** Whatever touches nothing is moved until it sits, what hangs together moving as one; far off, it is left out. */
    private fun attach(design: FormDesign): FormDesign {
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
        val marks = design.details.toMutableList<Detail?>()
        fun thick(d: Detail) = when (d) {
            is Eye -> d.radius
            is Spike -> d.radius
            is Line -> d.radius
            is Orb -> d.radius
            is Curl -> d.radius
            is Fan -> d.width / 2
        }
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
            val found = floating.filter { sits(design.details[it]) }
            found.forEach { sitting += design.details[it] }
            floating -= found.toSet()
        } while (found.isNotEmpty())
        for (i in floating) {
            val d = design.details[i]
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
        // An eye left in the air was a stalk's as well.
        val onStalks = eyes.all { on(it.center, a) || on(it.center, b) || depth(solids, it.center.x, it.center.y, it.center.z) > it.radius } &&
            (eyes.isEmpty() || eyes.any { on(it.center, a) || on(it.center, b) })
        val radius = if (onStalks) max(eyes.maxOfOrNull { it.radius } ?: 0f, STALK_EYE * trunk) else 0f
        val nodes = a.nodes.copyOf()
        if (onStalks) nodes[nodes.size - 1] = max(nodes[nodes.size - 1], 0.6f * radius)
        val made = Limb(nodes, a.blend, true, null, a.color, a.pattern).also { it.tag = a.tag }
        val parts = design.parts.mapNotNull { p ->
            when {
                p === a -> made
                p === b -> null
                p is Ball && !p.cut && on(p.center, b) -> null
                // The eye takes the place of whatever small ball was drawn at the end.
                p is Ball && !p.cut && !p.mirror && on(p.center, a) ->
                    if (onStalks) null else Ball(p.center, p.radii, false, p.blend, true, p.color, p.pattern).also { it.tag = p.tag }
                else -> p
            }
        }
        var details = design.details
        if (onStalks) {
            val end = tip(a)
            val front = if (end.x >= solids.flatMap { spots(it, 1f) }.map { it.x }.average()) 1f else -1f
            val color = eyes.firstOrNull()?.color ?: DARK
            details = details.filter { it !is Eye } + Eye(end, radius, P3(0.6f * front, 0.2f, if (end.z < 0f) -1f else 1f), color, true)
        }
        return design.with(parts, details)
    }

    /**
     * Nothing that carries a being is a mere wire: body, head, neck and limbs are no thinner than a share of the whole
     * being's size. Tails, tentacles, horns and feelers may taper to nothing.
     */
    private fun floored(design: FormDesign): FormDesign {
        val solids = design.parts.filter(::solid)
        if (solids.isEmpty()) return design
        val all = solids.flatMap { spots(it, 1f) + if (it.mirror) spots(it, -1f) else emptyList() }
        val extent = maxOf(
            all.maxOf { it.x + it.r } - all.minOf { it.x - it.r },
            all.maxOf { it.y + it.r } - all.minOf { it.y - it.r },
            all.maxOf { it.z + it.r } - all.minOf { it.z - it.r },
        )
        fun carried(p: Part) = p is Limb && (p.move == PartMove.STEP || p.move == PartMove.FLAP || p.move == PartMove.WAG)
        val body = solids.filter { !carried(it) && !it.mirror }.maxByOrNull { Anatomy.volume(it) } ?: return design
        val eyes = design.details.filterIsInstance<Eye>()
        val head = solids.filter { p -> p !== body && p is Ball && eyes.any { Anatomy.distance(p, it.center) < it.radius } }
            .maxByOrNull { Anatomy.volume(it) }
        fun inside(q: P3, p: Part) = Anatomy.distance(p, q) < 0f
        var changed = false
        val parts = design.parts.map { p ->
            if (!solid(p)) return@map p
            val made: Part = if (p is Limb) {
                val n = p.nodes
                val from = P3(n[0], n[1], n[2]); val to = P3(n[n.size - 4], n[n.size - 3], n[n.size - 2])
                val neck = head != null && p !== body && (inside(from, head) && inside(to, body) || inside(to, head) && inside(from, body))
                // A chain with clay of its own on it is part of the trunk, not a feeler.
                val trunk = !p.mirror && p.move != PartMove.WAG && solids.count { q ->
                    q !== p && q !is Limb && solid(q) && Anatomy.volume(q) > Anatomy.volume(p) &&
                        Anatomy.distance(p, Anatomy.centre(q)) < cbrt(Anatomy.volume(q) / 4.19f)
                } >= 2
                val floor = extent * when {
                    p === body || neck || trunk -> NECK_LEAST
                    p.move == PartMove.STEP -> LEG_LEAST
                    else -> return@map p
                }
                // Only a chain that is a wire along its whole length is thickened: a slim ankle below a full thigh is drawn so.
                if ((3 until n.size step 4).any { n[it] >= floor }) return@map p
                Limb(FloatArray(n.size) { if (it % 4 == 3) max(n[it], floor) else n[it] }, p.blend, p.mirror, p.move, p.color, p.pattern)
                    .also { it.tag = p.tag }
            } else {
                val least = extent * when {
                    p === body -> BODY_LEAST
                    // A small ball at the end of a stalk is no head.
                    p === head && !p.mirror && cbrt(Anatomy.volume(p) / 4.19f) > HEAD_AT_ALL * extent -> HEAD_LEAST
                    else -> return@map p
                }
                val r = if (p is Ball) p.radii else (p as Box).half
                val mid = floatArrayOf(r.x, r.y, r.z).also { it.sort() }[1]
                if (mid >= least) return@map p
                scaled(p, READS * least / mid)
            }
            changed = true
            made
        }
        return if (changed) design.with(parts, design.details) else design
    }

    /**
     * What a thicker head has swallowed comes back out to its skin at its own size: eyes, ears, muzzle and mouth.
     */
    private fun surfaced(design: FormDesign): FormDesign {
        val solids = design.parts.filter(::solid)
        val cuts = design.parts.filter { !solid(it) }
        val eyes = design.details.filterIsInstance<Eye>()
        if (eyes.isEmpty() || solids.isEmpty()) return design
        val hosts = eyes.map { e ->
            solids.filter { Anatomy.distance(it, e.center) < e.radius }.maxByOrNull { Anatomy.volume(it) }
                ?: solids.minBy { Anatomy.distance(it, e.center) }
        }
        /** The middle of [p] on the side of [q]: of a pair, or of a chain its nearest point. */
        fun middle(p: Part, q: P3): P3 {
            val m = if (p is Limb) spots(p, 1f).minBy { apart(P3(it.x, it.y, it.z), q) }.let { P3(it.x, it.y, it.z) }
            else Anatomy.centre(p)
            return if (p.mirror && m.z * q.z < 0f) P3(m.x, m.y, -m.z) else m
        }
        var changed = false
        val heads = hosts.filterIsInstance<Ball>().distinct()
        val parts = design.parts.map { p ->
            if (!solid(p) || p is Limb || p in heads) return@map p
            val r = cbrt(Anatomy.volume(p) / 4.19f)
            val c = Anatomy.centre(p)
            val head = heads.firstOrNull {
                Anatomy.volume(p) < SMALL_ON_HEAD * Anatomy.volume(it) && Anatomy.distance(it, c) + r < PEEKS * r
            } ?: return@map p
            val mid = Anatomy.centre(head)
            val x = c.x - mid.x; val y = c.y - mid.y; val z = c.z - mid.z
            val l = sqrt(x * x + y * y + z * z)
            if (l < r) return@map p
            val facing = eyes.withIndex().any { (i, e) ->
                hosts[i] === head && (e.center.x - mid.x) * x + (e.center.y - mid.y) * y + (e.center.z - mid.z) * z >
                    0.5f * l * apart(e.center, mid)
            }
            // Clay of the head's own colour deep inside its back is only its filling.
            if (!p.mirror && !facing && (p.color ?: design.skin.tint) == (head.color ?: design.skin.tint)) return@map p
            var far = l
            while (far < l + 3f && Anatomy.distance(head, P3(mid.x + x / l * far, mid.y + y / l * far, mid.z + z / l * far)) < 0f) far += 0.01f
            changed = true
            val k = far / l - 1f
            p.moved(x * k, y * k, z * k)
        }
        val clay = parts.filter(::solid)
        var next = 0
        val details = design.details.map { d ->
            if (d is Eye) {
                val host = hosts[next++]
                val c = d.center
                if (depth(clay, c.x, c.y, c.z) > -SUNK * d.radius || cuts.any { Anatomy.distance(it, c) < d.radius }) return@map d
                val out = seated(clay, middle(host, c), c, d.radius)
                if (apart(out, c) < 0.005f) return@map d
                changed = true
                return@map Eye(out, d.radius, d.look, d.color, d.mirror).also { it.tag = d.tag }
            }
            if (d !is Line) return@map d
            val head = heads.firstOrNull { h -> d.points.all { Anatomy.distance(h, it) < 0f } } ?: return@map d
            if (d.points.any { depth(clay, it.x, it.y, it.z) > -max(d.radius, MARK_SUNK) }) return@map d
            changed = true
            Anatomy.moved(d) { q -> seated(clay, middle(head, q), q, d.radius) }
        }
        return if (changed) design.with(parts, details) else design
    }

    /**
     * A shape without a body is one figure: a small bit that touches nothing is moved until it does, or left out when it
     * is far off. Pieces of like size are separate things and stay so.
     */
    private fun gathered(design: FormDesign): FormDesign {
        val all = design.parts.indices.filter { solid(design.parts[it]) }
        if (all.isEmpty()) return design
        val spots = design.parts.map { p -> spots(p, 1f) + if (p.mirror) spots(p, -1f) else emptyList() }
        /** How much clay is between two parts at their nearest, and the way from [a] there. */
        fun gap(a: Int, b: Int): Pair<Float, P3> {
            var best = Float.MAX_VALUE
            var way = P3(0f, 0f, 0f)
            for (s in spots[a]) for (o in spots[b]) {
                val x = o.x - s.x; val y = o.y - s.y; val z = o.z - s.z
                val l = sqrt(x * x + y * y + z * z)
                val between = l - s.r - o.r
                if (between < best) {
                    best = between
                    val k = if (l < 1e-6f) 0f else (between + SINK * min(s.r, o.r)) / l
                    way = P3(x * k, y * k, z * k)
                }
            }
            return best to way
        }
        val groups = ArrayList<MutableList<Int>>()
        for (i in all) {
            // A bit that only hovers is meant as it is.
            val near = groups.filter { g -> g.any { gap(i, it).first <= MARK_TOUCH } }
            val made = mutableListOf(i)
            near.forEach { made += it }
            groups.removeAll(near.toSet())
            groups += made
        }
        fun size(g: List<Int>) = g.sumOf { Anatomy.volume(design.parts[it]).toDouble() }
        val largest = groups.maxOf { size(it) }
        val body = groups.filter { size(it) >= BIT * largest }.flatten().toMutableList()
        // Where the small pieces outnumber the rest it is a scatter of things, and none is a bit of another.
        if (2 * (all.size - body.size) > all.size) return design
        val parts = design.parts.toMutableList<Part?>()
        var changed = false
        for (bit in groups.filter { size(it) < BIT * largest }) {
            val (from, found) = bit.flatMap { a -> body.map { b -> a to gap(a, b) } }.minBy { it.second.first }
            changed = true
            if (found.first > TOO_FAR) { bit.forEach { parts[it] = null }; continue }
            val w = found.second
            // The reflected copy moves the other way in z.
            val flip = if (design.parts[from].mirror) 0f else 1f
            for (i in bit) parts[i] = design.parts[i].moved(w.x, w.y, w.z * flip)
        }
        val clay = parts.filterNotNull().filter(::solid)
        val details = design.details.mapNotNull { d ->
            val thick = if (d is Fan) d.width / 2 else 0f
            val points = Anatomy.points(d)
            val along = points + points.zipWithNext { a, b -> P3((a.x + b.x) / 2, (a.y + b.y) / 2, (a.z + b.z) / 2) }
            val q = along.minBy { depth(clay, it.x, it.y, it.z) }
            val far = depth(clay, q.x, q.y, q.z) - thick
            if (far <= MARK_TOUCH) return@mapNotNull d
            changed = true
            if (far > TOO_FAR) return@mapNotNull null
            val out = outward(clay, q)
            Anatomy.moved(d) { P3(it.x - out.x * far, it.y - out.y * far, it.z - out.z * far) }
        }
        return if (changed) design.with(parts.filterNotNull(), details) else design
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
        val mouth = design.parts.filterIsInstance<Ball>().firstOrNull { it.cut }?.center
        val head = if (mouth != null) thick.minBy { hypot(it.x - mouth.x, it.y - mouth.y) }
        else thick.maxBy { it.x * fx + it.z * fz - middle + it.y + it.r }
        // A short dark stroke high on the head is a closed eye: the face is there.
        val asleep = design.details.any { d ->
            d is Line && d.points.size >= 3 && dark(d.color) && d.points.all {
                hypot(it.x - head.x, it.y - head.y) < 1.3f * head.r && it.y > head.y
            }
        }
        if (asleep) return design
        val r = EYE_OF_HEAD * head.r
        fun on(x: Float, y: Float, z: Float): P3 {
            val l = sqrt(x * x + y * y + z * z)
            var q = P3(head.x, head.y, head.z)
            var far = 0f
            // Out along the ray until the skin, so that the eye is not buried by what else is there.
            while (far < 3f * trunk && depth(solids, q.x, q.y, q.z) < -0.3f * r) {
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
    /** Eyes that differ by more than this are made alike; an eye is between these shares of what it sits on. */
    private const val UNLIKE = 1.25f
    private const val LEAST_EYE = 0.1f
    private const val MOST_EYE = 0.8f
    /** A tongue, a horn or a whisker is thin beside the head, and reaches no further than three head widths. */
    private const val THIN = 0.35f
    private const val LONGEST = 6f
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
    /** A body is at least this share of its head's radius and its length over this, and grows by no more than this. */
    /** Two eyes of one head are at least this far apart, in metres, so that a face fits between them. */
    /** A coat darker than this takes eyes at least as light as [LIT_EYE]. */
    private const val DARK_COAT = 60f
    private const val LIT_EYE = 100f
    private const val AMBER = 0xd9a441
    private const val APART = 0.15f
    private const val HOLDS = 0.4f
    private const val SLIMMEST = 40f
    private const val FATTEN = 2.5f
    /** A body with less than this of its legs and neck out has swallowed them: it is slimmed until this much shows. */
    private const val SWALLOWED = 0.25f
    private const val SHOWS = 0.5f
    private const val SLIM_MOST = 0.55f
    private const val EYE_OF_HEAD = 0.28f
    /** A stalk's end is this thin beside the body, and its knob this many times as large as that. */
    private const val NECKLESS = 0.15f
    private const val KNOB = 2f
    /** Clay under an eye that is thinner than this many eye radii is the end of a stalk, not a head. */
    private const val TIP = 3f
    /** The least radius of a body or neck, a leg or arm and a head, as shares of the being's largest measure. */
    private const val NECK_LEAST = 0.022f
    private const val BODY_LEAST = 0.009f
    private const val LEG_LEAST = 0.016f
    private const val HEAD_LEAST = 0.05f
    private const val HEAD_AT_ALL = 0.025f
    private const val READS = 1.8f
    /** An eye deeper than this share of its radius is sunk; a mouth this deep in metres is gone. */
    private const val SUNK = 1f
    private const val MARK_SUNK = 0.04f
    /** A part smaller than this share of the head belongs on it, and shows by this share of its radius at least. */
    private const val SMALL_ON_HEAD = 0.25f
    private const val PEEKS = 0.1f
    /** A piece of a shape smaller than this share of the largest is a bit of it. */
    private const val BIT = 0.25
    private const val DARK = 0x3a2a1c
    /** A whisker is this thin beside the head, is drawn this thick at most, leans this much along x and y. */
    private const val HAIR = 0.08f
    private const val THREAD = 0.022f
    private const val BACK = 0.2f
    private const val DROOP = 0.4f
    /** A wheel reaches this share of its radius into the body. */
    private const val HELD = 0.2f
}
