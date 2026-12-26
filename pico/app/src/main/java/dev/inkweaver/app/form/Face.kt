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

    /**
     * A face drawn without eyeballs on the largest round thing (a mask, a sun, a smiling ball): a mark above the middle
     * on each side and a mouth across below, all on its +z side. Such a face looks out to the viewer however wide it is.
     */
    fun looksOut(design: FormDesign): Boolean {
        if (design.details.any { it is Eye }) return false
        val ball = design.parts.filter { !(it is Ball && it.cut) }.maxByOrNull { volume(it) } as? Ball ?: return false
        val c = ball.center; val r = ball.radii
        var left = false; var right = false; var mouth = false
        for (d in design.details) {
            if (d !is Line || d.points.any { it.z - c.z < 0.5f * r.z }) continue
            val x0 = (d.points.minOf { it.x } - c.x) / r.x; val x1 = (d.points.maxOf { it.x } - c.x) / r.x
            val y = (d.points.map { it.y }.average().toFloat() - c.y) / r.y
            if (y in 0.05f..0.7f && x1 - x0 < 0.7f) {
                if (x1 < -0.1f && x0 > -1f) left = true
                if (x0 > 0.1f && x1 < 1f) right = true
            } else if (y in -0.8f..-0.2f && x0 < -0.1f && x1 > 0.1f) {
                mouth = true
            }
        }
        return left && right && mouth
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
        return if (person) figure(necked, head) else proportion(unbrowed(necked), head)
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

    private fun FormDesign.with(parts: List<Part>, details: List<Detail>, others: List<FormDesign>) = FormDesign(
        name, story, kind, viewDistance, skin, parts, details, world, nature, life, declaredLegs, others, atX, atZ, drawnLines,
    )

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
