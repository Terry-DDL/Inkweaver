package dev.inkweaver.app.form

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The rules of a face one loves (IW-107): who looks out of a human eye, how gentle a being is, and what a gentle face
 * and the neck under it are shaped like. Everything comes from parts and numbers, never from a name, and stays within
 * what the drawing shows.
 */
object Face {
    private const val NOSE = 0x2a1a18
    private const val MUZZLE = "muzzle"
    private const val ORNAMENT = "ornament"

    /** Upright like a person: two legs under the head, two arms, no wings. Only such a face keeps white and brows. */
    fun person(design: FormDesign): Boolean {
        if (design.kind != DesignKind.CREATURE) return false
        val solids = design.parts.filter { !(it is Ball && it.cut) }
        val eyes = eyePoints(design)
        if (eyes.isEmpty() || solids.isEmpty()) return false
        if (design.parts.any { it is Limb && it.move == PartMove.FLAP } ||
            design.details.any { it is Fan && it.move == PartMove.FLAP }
        ) return false
        var low = Float.MAX_VALUE; var high = -Float.MAX_VALUE
        for (p in solids) {
            val (c, r) = extent(p)
            low = min(low, c.y - r.y); high = max(high, c.y + r.y)
        }
        val height = (high - low).coerceAtLeast(0.01f)
        val eyeX = eyes.map { it.x }.average().toFloat()
        val eyeY = eyes.map { it.y }.average().toFloat()
        if (eyeY < low + 0.62f * height) return false
        var legs = 0; var arms = 0
        val thickest = solids.maxOf { p ->
            if (p is Limb) (0 until p.nodes.size / 4).maxOf { p.nodes[it * 4 + 3] } else extent(p).second.x
        }
        for (p in solids) {
            if (p !is Limb || p.nodes.size < 8) continue
            val ys = FloatArray(p.nodes.size / 4) { p.nodes[it * 4 + 1] }
            val count = if (p.mirror) 2 else 1
            if (ys.min() < low + 0.1f * height) {
                // A leg that does not stand under the head belongs to a body that lies along the ground.
                val foot = if (ys.first() < ys.last()) 0 else p.nodes.size - 4
                if (abs(p.nodes[foot] - eyeX) > 0.3f * height) return false
                legs += count
            } else if (ys.min() < eyeY - 0.08f * height && ys.max() > low + 0.35f * height && span(p) > 0.08f * height &&
                // An arm is thinner than the body and does not run into the head: a raised trunk or a neck is none.
                (0 until p.nodes.size / 4).maxOf { p.nodes[it * 4 + 3] } < 0.6f * thickest && !intoHead(p, solids, eyes)
            ) {
                arms += count
            }
        }
        return legs == 2 && arms >= 2
    }

    /** From one end of [p] to the other: an arm held level is as long as a hanging one. */
    private fun span(p: Limb): Float {
        val n = p.nodes; val last = n.size - 4
        return hypot(hypot(n[last] - n[0], n[last + 1] - n[1]), n[last + 2] - n[2])
    }

    /** An end of [p] lies inside a ball that carries an eye. */
    private fun intoHead(p: Limb, solids: List<Part>, eyes: List<P3>): Boolean = solids.filterIsInstance<Ball>().any { b ->
        fun inside(x: Float, y: Float, z: Float, much: Float): Boolean {
            val dx = (x - b.center.x) / b.radii.x; val dy = (y - b.center.y) / b.radii.y; val dz = (z - b.center.z) / b.radii.z
            return dx * dx + dy * dy + dz * dz < much * much
        }
        eyes.any { inside(it.x, it.y, it.z, 1.3f) } &&
            listOf(0, p.nodes.size - 4).any { inside(p.nodes[it], p.nodes[it + 1], p.nodes[it + 2], 1f) }
    }

    /** 0 for a proud or wild being, 1 for one that is all friendliness and curiosity. */
    fun gentleness(design: FormDesign): Float {
        val t = design.life?.effectiveTemper()
        val base = when (design.nature.temper) {
            Temper.FRIENDLY -> 0.9f
            Temper.SHY -> 0.8f
            Temper.CALM -> 0.65f
            Temper.FIERCE -> 0.15f
        }
        if (t == null) return base
        return (base + 0.3f * (max(t.curiosity, t.play) - 0.5f) - 0.6f * max(0f, t.anger - 0.3f)).coerceIn(0f, 1f)
    }

    /** [design] with a neck that carries its head and, unless it is a person, the proportions of a face to care for. */
    fun endear(design: FormDesign): FormDesign {
        val others = design.others.map(::one)
        val made = one(design)
        if (made === design && others.indices.all { others[it] === design.others[it] }) return design
        return made.with(made.parts, made.details, others)
    }

    private fun one(design: FormDesign): FormDesign {
        if (design.kind != DesignKind.CREATURE) return design
        val head = headOf(design) ?: return design
        val person = person(design)
        val necked = necks(design, head, person)
        return if (person) figure(necked, head) else mythical(proportion(unbrowed(necked), head), head)
    }

    /** The single ball that holds the eyes: the one they sit closest into. */
    private fun headOf(design: FormDesign): Ball? {
        val eyes = eyePoints(design)
        if (eyes.isEmpty()) return null
        fun reach(b: Ball) = eyes.maxOf {
            val x = (it.x - b.center.x) / b.radii.x.coerceAtLeast(1e-3f)
            val y = (it.y - b.center.y) / b.radii.y.coerceAtLeast(1e-3f)
            val z = (it.z - b.center.z) / b.radii.z.coerceAtLeast(1e-3f)
            sqrt(x * x + y * y + z * z)
        }
        val balls = design.parts.filterIsInstance<Ball>().filter { !it.cut && !it.mirror && reach(it) < 1.4f }
        return balls.minByOrNull { abs(reach(it) - 1f) }
    }

    /**
     * A person as a painted figure of clay (IW-170), by proportion alone: one round head of a quarter of the height on a
     * short neck, two like eyes, a small mouth, nothing else across the face, hair round the head, mittens with a thumb,
     * shoes. A face with a snout or a beak is not such a figure and stays as it is.
     */
    private fun figure(design: FormDesign, head: Ball): FormDesign {
        val c = head.center; val o = head.radii
        if (max(o.x, max(o.y, o.z)) > ROUNDISH * min(o.x, min(o.y, o.z))) return design
        val eyes = design.details.filterIsInstance<Eye>()
        if (eyePoints(design).size != 2) return design
        var fx = 0f; var fz = 0f
        for (e in eyes) for (s in sides(e.mirror)) { fx += e.look.x; fz += e.look.z * s }
        val fl = hypot(fx, fz)
        if (fl < 1.2f) return design
        fx /= fl; fz /= fl
        val sx = fz; val sz = -fx

        val solids = design.parts.filter { !(it is Ball && it.cut) }
        val low = solids.minOf { extent(it).let { (m, r) -> m.y - r.y } }
        val tall = c.y + o.y - low
        val r = tall / 8f
        // Across, up and forward.
        val wide = 1.02f * r; val high = r; val deep = 0.95f * r
        val rx = hypot(wide * sx, deep * fx); val rz = hypot(wide * sz, deep * fz)
        val n = P3(c.x, c.y + o.y - high, c.z)
        val kx = rx / o.x; val ky = high / o.y; val kz = rz / o.z
        val oldWide = hypot(o.x * sx, o.z * sz); val oldDeep = hypot(o.x * fx, o.z * fz)
        fun at(p: P3) = P3(n.x + (p.x - c.x) * kx, n.y + (p.y - c.y) * ky, n.z + (p.z - c.z) * kz)
        fun far(p: P3) = hypot(hypot((p.x - c.x) / o.x, (p.y - c.y) / o.y), (p.z - c.z) / o.z)
        fun across(p: P3) = ((p.x - c.x) * sx + (p.z - c.z) * sz) / oldWide
        fun ahead(p: P3) = ((p.x - c.x) * fx + (p.z - c.z) * fz) / oldDeep
        fun up(p: P3) = (p.y - c.y) / o.y

        val limbs = design.parts.filterIsInstance<Limb>().filter { it.nodes.size >= 8 }
        fun node(l: Limb, i: Int) = P3(l.nodes[i], l.nodes[i + 1], l.nodes[i + 2])
        fun ends(l: Limb) = listOf(0, l.nodes.size - 4)
        // The trunk is what hangs below the head: a great head of hair is larger but sits higher.
        val trunk = solids.filter { it !== head && extent(it).first.y < c.y - o.y }.maxByOrNull { volume(it) } ?: return design
        val necks = limbs.filter { l ->
            l !== trunk && !l.mirror && ends(l).any { inside(head, l.nodes, it) } &&
                ends(l).any { !inside(head, l.nodes, it) && holds(trunk, l.nodes, it) }
        }
        val legs = limbs.filter { l -> l !== trunk && l !in necks && ends(l).any { l.nodes[it + 1] < low + 0.12f * tall } }
        val arms = limbs.filter { l ->
            l !== trunk && l !in necks && l !in legs && ends(l).any { holds(trunk, l.nodes, it) } &&
                ends(l).none { inside(head, l.nodes, it) }
        }
        // Only an upright body is such a figure: what lies along the ground keeps its own head.
        if (extent(trunk).second.let { it.y < 0.8f * max(it.x, it.z) }) return design
        val neckGap = 0.3f * r
        val shoulder = n.y - high - neckGap
        /** How far an arm comes down so that its root is under the shoulder line. */
        fun drop(l: Limb): Float {
            val root = ends(l).first { holds(trunk, l.nodes, it) }
            return max(0f, l.nodes[root + 1] + l.nodes[root + 3] - shoulder)
        }
        /** Each arm's far end, the way it points there and its thickness. */
        class Wrist(val at: P3, val to: P3, val r: Float, val mirror: Boolean)
        val wrists = arms.map { l ->
            val body = extent(trunk).first
            fun away(i: Int) = hypot(hypot(l.nodes[i] - body.x, l.nodes[i + 1] - body.y), l.nodes[i + 2] - body.z)
            val end = ends(l).maxBy { away(it) }
            val before = if (end == 0) 4 else end - 4
            val a = node(l, end); val b = node(l, before)
            val len = hypot(hypot(a.x - b.x, a.y - b.y), a.z - b.z).coerceAtLeast(1e-4f)
            Wrist(P3(a.x, a.y - drop(l), a.z), P3((a.x - b.x) / len, (a.y - b.y) / len, (a.z - b.z) / len), l.nodes[end + 3], l.mirror)
        }
        fun near(p: P3, q: P3, much: Float) = hypot(hypot(p.x - q.x, p.y - q.y), p.z - q.z) < much
        val oldHands = design.parts.filter { p ->
            p is Ball && p !== head && p !== trunk && !p.cut && max(p.radii.x, p.radii.y) < 0.6f * r &&
                wrists.any { near(p.center, it.at, 2.5f * it.r + 0.04f) }
        }.toSet()

        val on = design.parts.filter { p ->
            p !== head && p !== trunk && p !in oldHands && p !is Limb &&
                extent(p).first.let { far(it) < 2f && up(it) > -1.1f }
        }
        fun skin(p: Part) = (p.color ?: design.skin.tint) == (head.color ?: design.skin.tint)
        fun size(p: Part) = extent(p).second.let { max(it.x, max(it.y, it.z)) }
        val bare = on.filter { it is Ball && !it.cut && skin(it) }
        // A large part that stands out of the lower face is a snout.
        val snout = bare.any {
            val m = extent(it).first
            ahead(m) > 0.6f && up(m) < 0.2f && size(it) > 0.4f * oldWide && ahead(m) + size(it) / oldDeep > 1.45f
        }
        if (snout || design.details.any { it is Spike && ahead(it.base) > 0.6f && up(it.base) < 0.2f && far(it.base) < 1.6f }) return design
        fun nose(p: Part) = extent(p).first.let { m -> abs(across(m)) < 0.3f && ahead(m) > 0.7f && up(m) in -0.6f..0.2f } && size(p) < 0.45f * oldWide
        val hair = on.filter { p ->
            p is Ball && !p.cut && !skin(p) && size(p) > 0.6f * oldWide && extent(p).first.let { up(it) > -0.2f && ahead(it) < 0.35f && abs(across(it)) < 0.5f }
        }.maxByOrNull { size(it) }

        /** A point of the new head's front, [a] across and [h] up in shares of it, [out] before the skin. */
        fun face(a: Float, h: Float, out: Float = 0f): P3 {
            val f = deep * sqrt(max(0f, 1f - a * a - h * h)) + out
            return P3(n.x + fx * f + sx * a * wide, n.y + h * high, n.z + fz * f + sz * a * wide)
        }

        val parts = ArrayList<Part>()
        for (p in design.parts) {
            when {
                p === head -> parts += Ball(n, P3(rx, high, rz), false, CRISP, head.mirror, head.color, head.pattern).also { it.tag = p.tag }
                p in necks || p in oldHands -> {}
                p === trunk -> parts += lowered(p, shoulder, SHOULDERS * r)
                // Nor do the arms' roots rise over the shoulders and hide the neck: each arm comes down whole.
                p is Limb && p in arms -> {
                    val made = p.nodes.copyOf()
                    for (i in made.indices step 4) {
                        made[i + 1] -= drop(p)
                        // Where it leaves the body an arm is no thicker than half a head.
                        made[i + 3] = min(made[i + 3], 0.45f * r)
                    }
                    parts += Limb(made, p.blend, p.mirror, p.move, p.color, p.pattern).also { it.tag = p.tag }
                }
                p is Ball && p.cut && far(p.center) < 1.6f -> {}
                p === hair -> {
                    val h = p as Ball
                    parts += Ball(
                        P3(n.x - fx * 0.2f * deep, n.y + 0.22f * high, n.z - fz * 0.2f * deep), P3(1.1f * rx, 0.95f * high, 1.02f * rz),
                        false, CRISP, false, h.color, h.pattern,
                    ).also { it.tag = h.tag }
                }
                p in on && p in bare && nose(p) -> parts += Ball(
                    face(0f, -0.16f), P3(0.13f * r, 0.12f * r, 0.13f * r), false, CRISP, false, p.color, p.pattern,
                ).also { it.tag = p.tag }
                // Jaw and cheeks: the one round head has them.
                p in on && p in bare && far(extent(p).first) < 1.05f -> {}
                p in on -> parts += when (p) {
                    is Ball -> Ball(at(p.center), P3(p.radii.x * kx, p.radii.y * ky, p.radii.z * kz), p.cut, p.blend, p.mirror, p.color, p.pattern)
                    is Box -> Box(
                        at(p.center), P3(p.half.x * kx, p.half.y * ky, p.half.z * kz), p.round, p.yaw, p.blend, p.mirror,
                        p.taperX, p.taperZ, p.shiftX * kx, p.shiftZ * kz, p.color, p.pattern,
                    )
                    is Limb -> p
                }.also { it.tag = p.tag }
                p is Limb && p !in arms && p !in legs && ends(p).all { far(node(p, it)) < 1.8f && up(node(p, it)) > -0.9f } -> {
                    val made = p.nodes.copyOf()
                    for (i in made.indices step 4) {
                        val q = at(node(p, i))
                        made[i] = q.x; made[i + 1] = q.y; made[i + 2] = q.z; made[i + 3] = p.nodes[i + 3] * ky
                    }
                    parts += Limb(made, p.blend, p.mirror, p.move, p.color, p.pattern).also { it.tag = p.tag }
                }
                else -> parts += p
            }
        }
        val below = extent(lowered(trunk, shoulder, SHOULDERS * r)).first
        val neck = necks.firstOrNull()
        parts += Limb(
            floatArrayOf(
                0.6f * n.x + 0.4f * below.x, shoulder - 0.45f * r, 0.6f * n.z + 0.4f * below.z, 0.32f * r,
                n.x, n.y - 0.6f * high, n.z, 0.27f * r,
            ),
            CRISP, false, neck?.move, head.color, head.pattern,
        ).also { if (neck != null) it.tag = neck.tag }
        for (w in wrists) {
            val hr = max(1.35f * w.r, 0.22f * r)
            // The thumb stands up from the palm, square to the way the arm points.
            var ux = -w.to.y * w.to.x; var uy = 1f - w.to.y * w.to.y; var uz = -w.to.y * w.to.z
            val ul = hypot(hypot(ux, uy), uz)
            if (ul < 0.2f) { ux = fx; uy = 0f; uz = fz } else { ux /= ul; uy /= ul; uz /= ul }
            fun hand(along: Float, over: Float) = P3(
                w.at.x + (w.to.x * along + ux * over) * hr, w.at.y + (w.to.y * along + uy * over) * hr,
                w.at.z + (w.to.z * along + uz * over) * hr,
            )
            parts += Ball(hand(0.6f, 0f), P3(hr, hr, 0.8f * hr), false, 0.04f, w.mirror, head.color, head.pattern)
            parts += Ball(hand(0.45f, 0.95f), P3(0.48f * hr, 0.48f * hr, 0.48f * hr), false, CRISP, w.mirror, head.color, head.pattern)
        }
        for (l in legs) {
            val end = ends(l).minBy { l.nodes[it + 1] }
            val foot = node(l, end); val t = l.nodes[end + 3]
            if (solids.any { it !is Limb && near(extent(it).first, foot, 3f * t + 0.05f) }) continue
            parts += Ball(
                P3(foot.x + fx * t, max(low + t, foot.y), foot.z + fz * t),
                P3(hypot(1.4f * t * sx, 2f * t * fx), t, hypot(1.4f * t * sz, 2f * t * fz)), false, 0.04f, l.mirror, SHOE,
            )
        }

        val level = 0.04f
        val radius = 0.17f * r
        var brows = false; var mouth: Line? = null
        val details = ArrayList<Detail>()
        for (d in design.details) {
            if (d is Eye) continue
            val points = Anatomy.points(d)
            if (points.none { far(it) < 1.6f && up(it) > -1.1f }) {
                // A cuff or a band goes down with the arm it sits on.
                val arm = arms.firstOrNull { l ->
                    points.all { q -> (l.nodes.indices step 4).any { near(q, node(l, it), 2.5f * l.nodes[it + 3]) } }
                }
                details += if (arm == null) d else Anatomy.moved(d) { q -> P3(q.x, q.y - drop(arm), q.z) }
                continue
            }
            val m = P3(points.map { it.x }.average().toFloat(), points.map { it.y }.average().toFloat(), points.map { it.z }.average().toFloat())
            val facing = points.any { ahead(it) > 0.4f && up(it) in -0.95f..0.5f && abs(across(it)) < 0.95f }
            if (!facing) { details += Anatomy.moved(d, ::at); continue }
            if (d is Line && up(m) < -0.15f && abs(across(m)) < 0.3f) mouth = mouth ?: d
            else if (d is Line && d.points.size in 2..5 && up(m) in 0.05f..0.55f && abs(across(m)) > 0.1f) brows = true
        }
        val first = eyes.first()
        for (side in floatArrayOf(-1f, 1f)) {
            val spot = face(side * 0.36f, level, -0.4f * radius)
            details += Eye(spot, radius, P3(fx, 0f, fz), first.color, false).also { it.tag = first.tag }
            if (brows) {
                val y = level + 0.27f
                details += Line(
                    listOf(face(side * 0.24f, y, 0.01f * r), face(side * 0.36f, y + 0.04f, 0.01f * r), face(side * 0.48f, y, 0.01f * r)),
                    0.028f * r, BROW, false,
                )
            }
        }
        mouth?.let { l ->
            details += Line(
                listOf(face(-0.24f, -0.37f, 0.01f * r), face(0f, -0.45f, 0.01f * r), face(0.24f, -0.37f, 0.01f * r)),
                0.042f * r, l.color, false,
            ).also { it.tag = "mouth" }
        }
        return design.with(parts, details, design.others)
    }

    /** [p] with nothing reaching above [top], its top no thicker than [most], so that a neck shows over the shoulders. */
    private fun lowered(p: Part, top: Float, most: Float): Part = when (p) {
        is Limb -> {
            val n = p.nodes.copyOf()
            val high = (n.indices step 4).maxBy { n[it + 1] }
            n[high + 3] = min(n[high + 3], most)
            for (i in n.indices step 4) n[i + 1] = min(n[i + 1], top - n[i + 3])
            Limb(n, min(p.blend, 0.05f), p.mirror, p.move, p.color, p.pattern).also { it.tag = p.tag }
        }
        is Ball -> extent(p).let { (m, r) ->
            val over = max(0f, m.y + r.y - top) / 2f
            Ball(P3(m.x, m.y - over, m.z), P3(r.x, r.y - over, r.z), p.cut, min(p.blend, 0.05f), p.mirror, p.color, p.pattern).also { it.tag = p.tag }
        }
        is Box -> {
            val over = max(0f, p.center.y + p.half.y - top) / 2f
            Box(
                P3(p.center.x, p.center.y - over, p.center.z), P3(p.half.x, p.half.y - over, p.half.z), p.round, p.yaw,
                min(p.blend, 0.05f), p.mirror, p.taperX, p.taperZ, p.shiftX, p.shiftZ, p.color, p.pattern,
            ).also { it.tag = p.tag }
        }
    }

    /** How thick the trunk is at the shoulders, in head radii. */
    private const val SHOULDERS = 0.7f
    /** A ball longer than this in one direction than another is no round head. */
    private const val ROUNDISH = 1.7f
    /** So little smoothing that neck, nose and thumb stay shapes of their own. */
    private const val CRISP = 0.025f
    private const val BROW = 0x4a3326
    private const val SHOE = 0x2c2430

    /** A neck runs from the head into a larger part; it is as thick as the weight it carries asks for. */
    private fun necks(design: FormDesign, head: Ball, person: Boolean): FormDesign {
        val r = (head.radii.x + head.radii.y + head.radii.z) / 3f
        var changed = false
        val parts = design.parts.map { p ->
            if (p !is Limb || p.mirror || p.nodes.size < 8) return@map p
            val last = p.nodes.size - 4
            val atStart = inside(head, p.nodes, 0); val atEnd = inside(head, p.nodes, last)
            if (atStart == atEnd) return@map p
            val far = if (atStart) last else 0
            val torso = design.parts.firstOrNull { q ->
                q !== head && q !== p && !(q is Ball && q.cut) && volume(q) > volume(head) * 0.8f && holds(q, p.nodes, far)
            } ?: return@map p
            // A neck runs back toward the body: what pokes out of the face the other way is a mouth or a beak.
            val body = extent(torso).first
            fun away(i: Int) = hypot(hypot(p.nodes[i] - body.x, p.nodes[i + 1] - body.y), p.nodes[i + 2] - body.z)
            if (away(last - far) <= away(far)) return@map p
            val n = p.nodes.copyOf()
            val nodes = n.size / 4
            val limit = 0.9f * extent(torso).second.let { min(it.x, min(it.y, it.z)) }.coerceAtLeast(r * 0.4f)
            val top = min((if (person) 0.34f else 0.55f) * r, limit)
            val foot = min((if (person) 0.46f else 0.75f) * r, limit)
            for (i in 0 until nodes) {
                val t = i / (nodes - 1f)
                val toHead = if (atStart) 1f - t else t
                val want = foot + (top - foot) * toHead
                if (n[i * 4 + 3] < want) { n[i * 4 + 3] = want; changed = true }
            }
            Limb(n, max(p.blend, min(0.22f, 0.35f * r)), false, p.move, p.color, p.pattern).also { it.tag = p.tag }
        }
        return if (changed) design.with(parts, design.details, design.others) else design
    }

    /** Feeling in an animal's face comes from lid, ears and head: a short stroke above an eye is a brow and goes. */
    private fun unbrowed(design: FormDesign): FormDesign {
        val eyes = design.details.filterIsInstance<Eye>().flatMap { e -> sides(e.mirror).map { P3(e.center.x, e.center.y, e.center.z * it) to e.radius } }
        val kept = design.details.filterNot { d ->
            if (d !is Line || d.points.size !in 3..5) return@filterNot false
            val a = d.points.first(); val b = d.points.last(); val m = d.points[d.points.size / 2]
            val chord = hypot(hypot(b.x - a.x, b.y - a.y), b.z - a.z)
            abs(b.y - a.y) < 0.6f * chord && eyes.any { (e, r) ->
                chord < max(5.2f * r, 0.56f) && m.y - e.y in 0.6f * r..4f * r && hypot(m.x - e.x, m.z - e.z) < 2.6f * r
            }
        }
        return if (kept.size == design.details.size) design else design.with(design.parts, kept, design.others)
    }

    /** Eyes low and wide, a short soft muzzle with nose and mouth: the more of it the gentler the being. */
    private fun proportion(design: FormDesign, head: Ball): FormDesign {
        val eyes = design.details.filterIsInstance<Eye>()
        val points = eyePoints(design)
        if (points.size < 2) return design
        var fx = 0f; var fz = 0f
        for (e in eyes) for (s in sides(e.mirror)) { fx += e.look.x; fz += e.look.z * s }
        val fl = hypot(fx, fz)
        // Eyes that look to the two sides leave the face without a front of its own.
        if (fl < 0.6f * points.size) return design
        fx /= fl; fz /= fl
        val k = gentleness(design)
        val c = head.center; val r = head.radii
        val sx = -fz; val sz = fx
        fun radius(x: Float, z: Float) = 1f / sqrt((x / r.x) * (x / r.x) + (z / r.z) * (z / r.z))
        val front = radius(fx, fz)
        val wide = radius(sx, sz)
        val small = min(r.x, min(r.y, r.z))

        var details: List<Detail> = design.details
        if (points.size == 2) {
            details = details.map { d ->
                if (d !is Eye) return@map d
                val p = d.center
                val y = p.y - max(0f, p.y - (c.y - 0.06f * r.y)) * 0.7f * k
                val a = (p.x - c.x) * sx + (p.z - c.z) * sz
                val out = if (abs(a) < 0.05f * wide) 0f else max(0f, 0.46f * wide - abs(a)) * 0.7f * k * (if (a < 0f) -1f else 1f)
                val size = max(d.radius, min(d.radius * (1f + 0.22f * k), 0.24f * small))
                Eye(P3(p.x + sx * out, y, p.z + sz * out), size, d.look, d.color, d.mirror).also { it.tag = d.tag }
            }
        }

        val eyeY = details.filterIsInstance<Eye>().map { it.center.y }.average().toFloat()
        /** Something the drawing already put in front of the face below the eyes: a snout, a beak, a trunk. */
        fun ahead(x: Float, y: Float, z: Float): Boolean {
            val f = (x - c.x) * fx + (z - c.z) * fz
            val a = abs((x - c.x) * sx + (z - c.z) * sz)
            return f > 0.7f * front && a < 0.7f * wide && y < eyeY + 0.1f * r.y && y > c.y - 1.3f * r.y
        }
        val drawn = design.parts.any { p ->
            p !== head && when (p) {
                is Ball -> ahead(p.center.x, p.center.y, p.center.z)
                is Box -> ahead(p.center.x, p.center.y, p.center.z)
                is Limb -> (0 until p.nodes.size / 4).any { ahead(p.nodes[it * 4], p.nodes[it * 4 + 1], p.nodes[it * 4 + 2]) }
            }
        } || details.any { it is Spike && (ahead(it.base.x, it.base.y, it.base.z) || ahead(it.tip.x, it.tip.y, it.tip.z)) }
        if (drawn || eyeY < c.y - 0.4f * r.y) return design.with(design.parts, details, design.others)

        val size = small * (0.40f - 0.03f * k)
        val y = max(eyeY - 0.42f * r.y, c.y - 0.55f * r.y)
        val up = ((y - c.y) / r.y).coerceIn(-0.9f, 0.9f)
        val at = front * sqrt(1f - up * up) - size * (0.35f + 0.25f * k)
        val deep = size; val high = size * 0.74f; val across = size * 1.2f
        val muzzle = Ball(
            P3(c.x + fx * at, y, c.z + fz * at),
            P3(hypot(fx * deep, fz * across), high, hypot(fz * deep, fx * across)),
            false, size * 0.5f, false, head.color, head.pattern,
        ).also { it.tag = MUZZLE }

        /** A point on the front of the muzzle, [side] and [rise] in shares of its width and height. */
        fun skin(side: Float, rise: Float, out: Float): P3 {
            val f = at + deep * sqrt(max(0f, 1f - side * side - rise * rise)) + out
            val a = side * across
            return P3(c.x + fx * f + sx * a, y + rise * high, c.z + fz * f + sz * a)
        }
        val added = ArrayList<Detail>()
        for (side in floatArrayOf(-0.07f, 0.07f)) added += Orb(skin(side, 0.3f, 0f), size * 0.13f, NOSE, false)
        val mouth = details.any { d ->
            d is Line && d.points.size >= 3 && d.points[d.points.size / 2].let { ahead(it.x, it.y, it.z) && it.y < eyeY - 0.2f * r.y }
        }
        if (!mouth) {
            val corner = -0.42f + 0.1f * k
            added += Line(listOf(skin(-0.42f, corner, 0f), skin(0f, -0.45f, 0f), skin(0.42f, corner, 0f)), size * 0.06f, NOSE, false)
                .also { it.tag = "mouth" }
        }
        return design.with(design.parts + muzzle, details + added, design.others)
    }

    /** True for the muzzle this file adds, which must not count as a drawn snout. */
    internal fun isSoftMuzzle(p: Part) = p.tag == MUZZLE

    /** True for brow, mane and nostril forms this file adds: none of them is a drawn part. */
    internal fun isOrnament(p: Part) = p.tag == ORNAMENT

    internal fun isOrnament(d: Detail) = d.tag == ORNAMENT

    /** [design] as it was before brows and mane: what has bones is decided without them, so they follow the head. */
    internal fun unadorned(design: FormDesign): FormDesign =
        if (design.parts.none(::isOrnament)) design else design.with(design.parts.filterNot(::isOrnament), design.details, design.others)

    /**
     * The face of a mythical beast (IW-200) over the gentle proportions: a heavy brow, lids turned up at the corner,
     * curls, a mane and a formed snout. How proud it looks comes from the being's temper alone; a gentle one gets a
     * light, round brow and a short soft mane. Eyes that are not a pair keep their own look, hair that was drawn gets no
     * second one, and a face whose eyes look to the sides, or a thing that is not alive, is left as it is.
     */
    private fun mythical(design: FormDesign, head: Ball): FormDesign {
        val eyes = design.details.filterIsInstance<Eye>()
        val placed = eyes.flatMap { e -> sides(e.mirror).map { P3(e.center.x, e.center.y, e.center.z * it) to e.radius } }
        if (placed.isEmpty() || (design.life?.heed ?: 0f) != 0f) return design
        // Eyes that are not all in this one head, as of friends drawn together, leave no face to dress.
        val away = placed.maxOf { (p, _) ->
            hypot(hypot((p.x - head.center.x) / head.radii.x, (p.y - head.center.y) / head.radii.y), (p.z - head.center.z) / head.radii.z)
        }
        if (away > 1.5f) return design
        var fx = 0f; var fz = 0f
        for (e in eyes) for (side in sides(e.mirror)) { fx += e.look.x; fz += e.look.z * side }
        val fl = hypot(fx, fz)
        if (fl < 0.6f * placed.size) return design
        fx /= fl; fz /= fl
        val sx = -fz; val sz = fx
        val c = head.center; val r = head.radii
        fun radius(x: Float, z: Float) = 1f / sqrt((x / r.x) * (x / r.x) + (z / r.z) * (z / r.z))
        val front = radius(fx, fz); val wide = radius(sx, sz); val high = r.y
        val small = min(r.x, min(r.y, r.z))
        val strength = 1f - gentleness(design)
        val solids = design.parts.filter { !(it is Ball && it.cut) }
        val floor = solids.minOf { extent(it).let { (m, h) -> m.y - h.y } }

        /** A point given as shares of the head [forward], [up] and to the [side] of its middle. */
        fun at(forward: Float, up: Float, side: Float) = P3(
            c.x + fx * forward * front + sx * side * wide, c.y + up * high, c.z + fz * forward * front + sz * side * wide,
        )
        fun covered(p: P3) = solids.any { holdsPoint(it, p.x, p.y, p.z) || (it.mirrored() && holdsPoint(it, p.x, p.y, -p.z)) }
        /** Where the line from [from] toward [to] last leaves the body, [out] further on; null if it stays inside. */
        fun leaves(from: P3, to: P3, out: Float, most: Float = 2.6f): P3? {
            val dx = to.x - from.x; val dy = to.y - from.y; val dz = to.z - from.z
            val length = hypot(hypot(dx, dy), dz).coerceAtLeast(1e-4f)
            var t = 0f
            while (t < most * small) {
                if (!covered(P3(from.x + dx / length * t, from.y + dy / length * t, from.z + dz / length * t))) {
                    val u = t + out
                    return P3(from.x + dx / length * u, from.y + dy / length * u, from.z + dz / length * u)
                }
                t += 0.02f * small
            }
            return null
        }
        /** The skin of the face [side] and [up] of its middle (shares of the head), [out] before it. */
        fun skin(side: Float, up: Float, out: Float = 0f): P3 {
            val to = at(sqrt(max(0.04f, 1f - side * side - up * up)), up, side)
            return leaves(c, to, out, 1.6f) ?: to
        }

        val coat = head.color ?: design.skin.tint
        val parts = ArrayList(design.parts)
        val added = ArrayList<Detail>()
        fun limb(color: Int?, vararg nodes: Pair<P3, Float>) {
            val n = FloatArray(nodes.size * 4)
            nodes.forEachIndexed { i, (p, w) -> n[i * 4] = p.x; n[i * 4 + 1] = p.y; n[i * 4 + 2] = p.z; n[i * 4 + 3] = w }
            parts += Limb(n, small * 0.03f, false, null, color, head.pattern).also { it.tag = ORNAMENT }
        }
        /** A curl of one and a half turns lying on the skin around the direction ([side], [up]), opening toward [turn]. */
        fun curl(side: Float, up: Float, size: Float, turn: Float, color: Int) {
            val points = (0..20).mapNotNull { i ->
                val t = i / 20f
                val a = turn + t * 9.4f * (if (side < 0f) -1f else 1f)
                val d = size * (1f - 0.75f * t)
                val s = side + d * kotlin.math.cos(a) / wide; val u = up + d * kotlin.math.sin(a) / high
                leaves(c, at(sqrt(max(0.02f, 1f - s * s - u * u)), u, s), 0.012f * small, 1.6f)
            }
            if (points.size > 2) added += Line(points, 0.017f * small, color, false).also { it.tag = ORNAMENT }
        }

        val eyeRise = placed.map { (it.first.y - c.y) / high }.average().toFloat()
        val er = placed.map { it.second }.average().toFloat()
        val eyeSide = placed.map { abs((it.first.x - c.x) * sx + (it.first.z - c.z) * sz) / wide }.average().toFloat()
        val eu = er / high; val es = er / wide
        // Two like eyes apart from each other on a head much larger than they are.
        val pair = placed.size == 2 && er < 0.34f * small && eyeSide > es * 0.8f && eyeSide < 0.9f &&
            abs(placed[0].first.y - placed[1].first.y) < 1.5f * er
        val gold = mix(coat, 0xe2ad4a, 0.7f); val warm = mix(coat, 0x9a3f28, 0.4f)
        if (pair) for (k in floatArrayOf(-1f, 1f)) {
            val s = eyeSide * k
            // The brow is a round arch. Only a proud being's sweeps high at the temple; it never dives to the nose.
            val inner = 1.6f - 0.25f * strength; val outer = 1.45f + 0.75f * strength
            val thick = small * (0.045f + 0.055f * strength)
            limb(
                mix(coat, 0x4a2a1c, 0.12f + 0.25f * strength),
                skin(s - 0.9f * es * k, eyeRise + inner * eu) to 0.55f * thick,
                skin(s + 0.05f * es * k, eyeRise + 1.95f * eu, 0.3f * thick) to thick,
                skin(s + 0.85f * es * k, eyeRise + 1.85f * eu, 0.2f * thick) to 0.85f * thick,
                skin(s + 1.55f * es * k, eyeRise + outer * eu) to 0.35f * thick,
            )
            curl(s + 1.75f * es * k, eyeRise + (outer - 0.1f) * eu, small * (0.07f + 0.08f * strength), if (k > 0f) 3.6f else -0.5f, gold)
            // The upper lid line, its outer corner turned up.
            val lid = small * 0.014f + er * 0.04f
            added += Line(
                listOf(
                    skin(s - 1.02f * es * k, eyeRise + 0.3f * eu, lid), skin(s - 0.45f * es * k, eyeRise + 1.02f * eu, lid),
                    skin(s + 0.3f * es * k, eyeRise + 1.1f * eu, lid), skin(s + 0.95f * es * k, eyeRise + 0.72f * eu, lid),
                    skin(s + 1.5f * es * k, eyeRise + (0.9f + 0.3f * strength) * eu, lid),
                ),
                lid, 0x231715, false,
            ).also { it.tag = ORNAMENT }
        }

        // The snout, drawn or added: how far the body reaches forward below the eyes.
        fun below(p: Part): Boolean {
            val (m, h) = extent(p)
            val f = (m.x - c.x) * fx + (m.z - c.z) * fz
            return p !== head && !isOrnament(p) && f + h.x * abs(fx) + h.z * abs(fz) > 1.08f * front &&
                f > 0.5f * front && abs((m.x - c.x) * sx + (m.z - c.z) * sz) < 0.6f * wide && m.y < c.y + eyeRise * high && m.y > c.y - 1.3f * high
        }
        val snout = solids.filter(::below).maxByOrNull { extent(it).first.let { m -> (m.x - c.x) * fx + (m.z - c.z) * fz } }
        if (snout != null) {
            val m = extent(snout).first
            val level = (m.y - c.y) / high
            var reach = 0f; var t = 0f
            while (t < 4f * front) {
                if (covered(P3(c.x + fx * t, m.y, c.z + fz * t))) reach = t
                t += 0.02f * small
            }
            val tip = reach / front
            var half = 0f
            while (half < 1.2f && covered(at(tip - 0.25f * small / front, level, half))) half += 0.02f
            val flare = (min(half * wide, 0.6f * small)).coerceAtLeast(0.12f * small)
            val soft = snout.tag == MUZZLE
            val nosed = design.details.any { d ->
                d !is Eye && Anatomy.points(d).any { p ->
                    (p.x - c.x) * fx + (p.z - c.z) * fz > reach - 0.3f * small && abs(p.y - m.y) < 0.4f * small &&
                        abs((p.x - c.x) * sx + (p.z - c.z) * sz) < 0.4f * flare
                }
            } || solids.any { p -> p !== snout && p.color != null && p.color != coat && extent(p).first.let { (it.x - c.x) * fx + (it.z - c.z) * fz > reach - 0.3f * small } }
            if (!soft && !nosed) for (k in floatArrayOf(-1f, 1f)) {
                // Two nostrils that flare from the end of the snout, each with its dark opening.
                val pad = min(0.42f * flare, small * (0.1f + 0.06f * strength))
                val lift = (pad * 0.55f) / high
                val seat = leaves(at(tip - 1.4f * pad / front, level, 0.42f * flare * k / wide), at(tip + 1f, level + lift, 0.5f * flare * k / wide), -0.45f * pad)
                    ?: continue
                parts += Ball(seat, P3(pad, 0.85f * pad, pad), false, small * 0.05f, false, snout.color ?: head.color, head.pattern)
                    .also { it.tag = ORNAMENT }
                // Its opening is one curved ink stroke, crisp where a dark ball would only stain the skin.
                added += Line(
                    (0..6).map { i ->
                        val turn = -0.6f + i * 0.45f
                        val across = (0.55f + 0.32f * kotlin.math.cos(turn)) * k
                        val rise = 0.15f + 0.34f * kotlin.math.sin(turn)
                        val ahead = sqrt(max(0.05f, 1f - across * across - rise * rise)) * 1.08f
                        P3(seat.x + (fx * ahead + sx * across) * pad, seat.y + rise * 0.85f * pad, seat.z + (fz * ahead + sz * across) * pad)
                    },
                    0.11f * pad, NOSE, false,
                ).also { it.tag = ORNAMENT }
            }
            val mouthed = design.details.any { d ->
                d is Line && Anatomy.points(d).any { p ->
                    (p.x - c.x) * fx + (p.z - c.z) * fz > 0.75f * reach && p.y < m.y + 0.1f * small
                }
            }
            if (!soft && !mouthed) {
                // A quiet smile round the end of the snout, its corners lifted.
                val axis = tip - 0.9f * flare / front
                val points = (-4..4).mapNotNull { i ->
                    val a = i * 0.3f
                    val y = level - (0.42f - 0.02f * i * i) * flare / high
                    leaves(at(axis, y, 0f), at(axis + kotlin.math.cos(a), y, kotlin.math.sin(a)), 0.012f * small)
                }
                if (points.size > 4) added += Line(points, 0.018f * small, NOSE, false).also { it.tag = "mouth" }
            }
        }

        // Curls on the jaw and, where a neck gives it something to grow from, a mane: none over hair that was drawn.
        if (!haired(design, head, fx, fz)) {
            for (k in floatArrayOf(-1f, 1f)) curl(0.8f * k, max(-0.6f, eyeRise - 0.55f), small * (0.1f + 0.07f * strength), if (k > 0f) 2.2f else 0.9f, gold)
            val necked = design.parts.any { p ->
                p is Limb && !p.mirror && p.nodes.size >= 8 && inside(head, p.nodes, 0) != inside(head, p.nodes, p.nodes.size - 4)
            }
            val length = small * (0.32f + 0.3f * strength)
            if (necked) for (k in floatArrayOf(-1f, 1f)) for ((i, angle) in floatArrayOf(-1.15f, -0.78f, -0.4f, -0.02f, 0.36f).withIndex()) {
                val out = kotlin.math.cos(angle) * k; val up = kotlin.math.sin(angle)
                val root = leaves(at(-0.3f, 0f, 0f), at(-0.3f, up, out), 0f) ?: continue
                val dx = sx * out; val dz = sz * out
                fun on(away: Float, back: Float, rise: Float) = P3(
                    root.x + (dx * away - fx * back) * length, root.y + (up * away + rise) * length, root.z + (dz * away - fz * back) * length,
                )
                if (on(0.7f, 0f, -0.2f).y < floor + 0.15f * small) continue
                // Each lock flows out and back and rolls up at its end.
                limb(
                    if (i % 2 == 0) warm else mix(coat, warm, 0.45f),
                    on(-0.4f, 0f, 0f) to 0.24f * small, on(0.3f, 0.2f, -0.1f) to 0.19f * small,
                    on(0.62f, 0.5f, 0.06f) to 0.11f * small, on(0.5f, 0.62f, 0.34f) to 0.05f * small,
                )
            }
        }

        val details = design.details.map { d ->
            if (d !is Line) return@map d
            var line: Line = d
            // Drawn whiskers are hairs, not rods.
            val first = d.points.first(); val last = d.points.last()
            if (d.points.size <= 3 && d.points.all { it.y < c.y + eyeRise * high } && abs(last.z - first.z) > abs(last.y - first.y) &&
                (first.x - c.x) * fx + (first.z - c.z) * fz > 0.7f * front
            ) line = Line(d.points, d.radius * 0.55f, d.color, d.mirror).also { it.tag = d.tag }
            clearOfEyes(line, placed, c, 5f * small, fx, fz)
        }
        return design.with(parts, details + added, design.others)
    }

    /** Hair or a mane that was drawn: a fan by the head, a large lock of another colour, or many strokes at its sides. */
    private fun haired(design: FormDesign, head: Ball, fx: Float, fz: Float): Boolean {
        val c = head.center; val r = head.radii
        fun beside(p: P3): Boolean {
            val x = (p.x - c.x) / r.x; val y = (p.y - c.y) / r.y; val z = (p.z - c.z) / r.z
            val d = sqrt(x * x + y * y + z * z)
            return d in 0.6f..1.7f && x * fx + z * fz < 0.3f && y < 0.65f
        }
        var strokes = 0
        for (d in design.details) {
            val root = when (d) {
                is Line -> d.points.firstOrNull()
                is Spike -> d.base
                is Curl -> d.center
                is Fan -> d.root
                else -> null
            } ?: continue
            if (!beside(root)) continue
            strokes += (if (d.mirror) 2 else 1) * (if (d is Fan) 4 else 1)
        }
        val coat = head.color ?: design.skin.tint
        val lock = design.parts.any { p ->
            p !== head && !(p is Ball && p.cut) && p.color != null && p.color != coat && extent(p).let { (m, h) ->
                beside(m) && max(h.x, max(h.y, h.z)) > 0.55f * min(r.x, min(r.y, r.z))
            }
        }
        return lock || strokes >= 4
    }

    /** [line] bent around every eye it would cross, seen from before the face or from either side of that. */
    private fun clearOfEyes(line: Line, eyes: List<Pair<P3, Float>>, middle: P3, far: Float, fx: Float, fz: Float): Line {
        var points = ArrayList<P3>()
        for ((a, b) in line.points.zipWithNext()) {
            val steps = (hypot(hypot(b.x - a.x, b.y - a.y), b.z - a.z) / 0.04f).toInt().coerceIn(1, 24)
            for (i in 0 until steps) {
                val t = i / steps.toFloat()
                points += P3(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t)
            }
        }
        if (points.isEmpty()) return line
        points += line.points.last()
        var bent = false
        // As a person sees it from near: straight before the face and from either side of that.
        for (turn in floatArrayOf(0f, 0.6f, -0.6f, 0f)) for (side in sides(line.mirror)) for ((eye, er) in eyes) {
            val vx = fx * kotlin.math.cos(turn) - fz * kotlin.math.sin(turn)
            val vz = fz * kotlin.math.cos(turn) + fx * kotlin.math.sin(turn)
            val ax = -vz; val az = vx
            val from = P3(eye.x + vx * far, eye.y + 0.05f * far, eye.z + vz * far)
            val rx = eye.x - from.x; val ry = eye.y - from.y; val rz = eye.z - from.z
            val length = rx * rx + ry * ry + rz * rz
            /** How far [p] is across and above the line of sight to the eye, and the room it has to leave there. */
            fun off(p: P3): Triple<Float, Float, Float>? {
                val t = ((p.x - from.x) * rx + (p.y - from.y) * ry + (p.z * side - from.z) * rz) / length
                if (t <= 0f || t > 1f + er / far) return null
                val dx = p.x - from.x - rx * t; val dz = p.z * side - from.z - rz * t
                return Triple(dx * ax + dz * az, p.y - from.y - ry * t, er * 1.15f * t + line.radius)
            }
            val near = points.indices.mapNotNull { i ->
                off(points[i])?.takeIf { hypot(it.first, it.second) < it.third }?.let { i to it }
            }
            if (near.isEmpty()) continue
            bent = true
            // An upright stroke goes round the outer side of the eye, a level one under it.
            val upright = abs(near.last().second.second - near.first().second.second) >
                abs(near.last().second.first - near.first().second.first)
            val outer = if ((eye.x - middle.x) * ax + (eye.z - middle.z) * az < 0f) -1f else 1f
            for ((i, o) in near) {
                val p = points[i]
                val (a, u, room) = o
                points[i] = if (upright) {
                    val move = outer * sqrt(max(0f, room * room - u * u)) - a
                    P3(p.x + ax * move, p.y, p.z + az * move * side)
                } else {
                    P3(p.x, p.y - u - sqrt(max(0f, room * room - a * a)), p.z)
                }
            }
        }
        return if (!bent) line else Line(points, line.radius, line.color, line.mirror).also { it.tag = line.tag }
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun channel(shift: Int) = (((a shr shift) and 255) * (1f - t) + ((b shr shift) and 255) * t).toInt() shl shift
        return channel(16) or channel(8) or channel(0)
    }

    private fun Part.mirrored() = when (this) { is Ball -> mirror; is Box -> mirror; is Limb -> mirror }

    private fun holdsPoint(p: Part, x: Float, y: Float, z: Float): Boolean = when (p) {
        is Ball -> {
            val a = (x - p.center.x) / p.radii.x; val b = (y - p.center.y) / p.radii.y; val c = (z - p.center.z) / p.radii.z
            a * a + b * b + c * c < 1f
        }
        is Box -> abs(x - p.center.x) < p.half.x && abs(y - p.center.y) < p.half.y && abs(z - p.center.z) < p.half.z
        is Limb -> (1 until p.nodes.size / 4).any { i ->
            val a = (i - 1) * 4; val b = i * 4; val n = p.nodes
            val ux = n[b] - n[a]; val uy = n[b + 1] - n[a + 1]; val uz = n[b + 2] - n[a + 2]
            val t = (((x - n[a]) * ux + (y - n[a + 1]) * uy + (z - n[a + 2]) * uz) /
                (ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
            val dx = x - n[a] - ux * t; val dy = y - n[a + 1] - uy * t; val dz = z - n[a + 2] - uz * t
            sqrt(dx * dx + dy * dy + dz * dz) < n[a + 3] + (n[b + 3] - n[a + 3]) * t
        }
    }

    private fun FormDesign.with(parts: List<Part>, details: List<Detail>, others: List<FormDesign>) = FormDesign(
        name, story, kind, viewDistance, skin, parts, details, world, nature, life, declaredLegs, others, atX, atZ, drawnLines,
    )

    /** Where the eyes are and how far the head reaches round them: x, y, z, radius. Null for who has no eyes. */
    internal fun headBall(design: FormDesign): FloatArray? {
        val eyes = eyePoints(design)
        if (eyes.isEmpty()) return null
        val x = eyes.map { it.x }.average().toFloat(); val y = eyes.map { it.y }.average().toFloat(); val z = eyes.map { it.z }.average().toFloat()
        val spread = eyes.maxOf { sqrt((it.x - x) * (it.x - x) + (it.y - y) * (it.y - y) + (it.z - z) * (it.z - z)) }
        val ball = headOf(design)?.radii?.let { max(it.x, max(it.y, it.z)) } ?: 0f
        return floatArrayOf(x, y, z, max(ball, spread + 0.1f))
    }

    private fun eyePoints(design: FormDesign): List<P3> = design.details.filterIsInstance<Eye>().flatMap { e ->
        sides(e.mirror).map { P3(e.center.x, e.center.y, e.center.z * it) }
    }

    private fun sides(mirror: Boolean) = if (mirror) listOf(1f, -1f) else listOf(1f)

    private fun extent(p: Part): Pair<P3, P3> = when (p) {
        is Ball -> p.center to p.radii
        is Box -> p.center to p.half
        is Limb -> {
            val lo = FloatArray(3) { Float.MAX_VALUE }; val hi = FloatArray(3) { -Float.MAX_VALUE }
            for (i in 0 until p.nodes.size step 4) for (a in 0..2) {
                lo[a] = min(lo[a], p.nodes[i + a] - p.nodes[i + 3]); hi[a] = max(hi[a], p.nodes[i + a] + p.nodes[i + 3])
            }
            P3((lo[0] + hi[0]) / 2, (lo[1] + hi[1]) / 2, (lo[2] + hi[2]) / 2) to
                P3((hi[0] - lo[0]) / 2, (hi[1] - lo[1]) / 2, (hi[2] - lo[2]) / 2)
        }
    }

    private fun volume(p: Part): Float = when (p) {
        is Limb -> (1 until p.nodes.size / 4).sumOf { i ->
            val a = (i - 1) * 4; val b = i * 4
            val l = hypot(hypot(p.nodes[b] - p.nodes[a], p.nodes[b + 1] - p.nodes[a + 1]), p.nodes[b + 2] - p.nodes[a + 2])
            val r = (p.nodes[a + 3] + p.nodes[b + 3]) / 2
            (3.14f * r * r * l).toDouble()
        }.toFloat()
        else -> extent(p).second.let { 4.19f * it.x * it.y * it.z }
    }

    private fun inside(b: Ball, n: FloatArray, at: Int): Boolean {
        val x = (n[at] - b.center.x) / b.radii.x
        val y = (n[at + 1] - b.center.y) / b.radii.y
        val z = (n[at + 2] - b.center.z) / b.radii.z
        return x * x + y * y + z * z < 1.2f
    }

    /** Whether the node of a neck starts within [p]. */
    private fun holds(p: Part, n: FloatArray, at: Int): Boolean = when (p) {
        is Ball -> inside(p, n, at)
        is Box -> abs(n[at] - p.center.x) < p.half.x && abs(n[at + 1] - p.center.y) < p.half.y && abs(n[at + 2] - p.center.z) < p.half.z
        is Limb -> (1 until p.nodes.size / 4).any { i ->
            val a = (i - 1) * 4; val b = i * 4
            val ux = p.nodes[b] - p.nodes[a]; val uy = p.nodes[b + 1] - p.nodes[a + 1]; val uz = p.nodes[b + 2] - p.nodes[a + 2]
            val t = (((n[at] - p.nodes[a]) * ux + (n[at + 1] - p.nodes[a + 1]) * uy + (n[at + 2] - p.nodes[a + 2]) * uz) /
                (ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
            val dx = n[at] - p.nodes[a] - ux * t; val dy = n[at + 1] - p.nodes[a + 1] - uy * t; val dz = n[at + 2] - p.nodes[a + 2] - uz * t
            sqrt(dx * dx + dy * dy + dz * dz) < max(p.nodes[a + 3], p.nodes[b + 3])
        }
    }
}
