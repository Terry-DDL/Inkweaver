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
    /** The one debug switch of IW-131: the face of today or one of three directions to choose from. */
    enum class Style { TODAY, A, B, C }

    @Volatile var style = Style.TODAY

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
            } else if (ys.max() < eyeY && ys.max() > low + 0.35f * height && ys.max() - ys.min() > 0.08f * height &&
                // An arm is thinner than the body and does not run into the head: a raised trunk or a neck is none.
                (0 until p.nodes.size / 4).maxOf { p.nodes[it * 4 + 3] } < 0.6f * thickest && !intoHead(p, solids, eyes)
            ) {
                arms += count
            }
        }
        return legs == 2 && arms >= 2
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
        if (person) return necked
        return if (style == Style.TODAY) proportion(unbrowed(necked), head) else restyled(unbrowed(necked), head)
    }

    /** IW-131: a face of one of the three directions, built on the head as drawn. Sizes are shares of head and eye. */
    private fun restyled(design: FormDesign, drawnHead: Ball): FormDesign {
        val points = eyePoints(design)
        if (points.size < 2) return design
        var fx = 0f; var fz = 0f
        for (e in design.details.filterIsInstance<Eye>()) for (s in sides(e.mirror)) { fx += e.look.x; fz += e.look.z * s }
        val fl = hypot(fx, fz)
        if (fl < 0.6f * points.size) return design
        fx /= fl; fz /= fl
        val sx = -fz; val sz = fx
        val c = drawnHead.center
        // The painted head is larger and simpler; everything on it moves out with it.
        val grow = if (style == Style.B) 1.14f else 1f
        val head = if (grow == 1f) drawnHead else Ball(
            c, P3(drawnHead.radii.x * grow, drawnHead.radii.y * grow, drawnHead.radii.z * grow), false,
            drawnHead.blend, false, drawnHead.color, drawnHead.pattern,
        ).also { it.tag = drawnHead.tag }
        val r = head.radii
        fun radius(x: Float, z: Float) = 1f / sqrt((x / r.x) * (x / r.x) + (z / r.z) * (z / r.z))
        val front = radius(fx, fz)
        val wide = radius(sx, sz)
        val high = r.y
        val small = min(r.x, min(r.y, r.z))

        /** The point [side] and [rise] (shares of the head) on the front of its skin, [out] further forward. */
        fun skin(side: Float, rise: Float, out: Float = 0f): P3 {
            val f = front * sqrt(max(0.04f, 1f - side * side - rise * rise)) + out
            return P3(c.x + fx * f + sx * side * wide, c.y + rise * high, c.z + fz * f + sz * side * wide)
        }

        val pair = points.size == 2
        val eyes = design.details.filterIsInstance<Eye>()
        val wantRise = when (style) { Style.B -> -0.08f; Style.C -> 0.2f; else -> 0.1f }
        val wantSide = when (style) { Style.B -> 0.45f; Style.C -> 0.4f; else -> 0.4f }
        val size = when (style) { Style.B -> 0.19f; Style.C -> 0.145f; else -> 0.155f } * small
        val newEyes = eyes.map { d ->
            val p = d.center
            if (!pair) return@map d
            val side = (p.x - c.x) * sx + (p.z - c.z) * sz
            val rise = (p.y - c.y) / high
            val u = rise + (wantRise - rise) * 0.7f
            val a = if (abs(side) < 0.05f * wide) 0f else (if (side < 0f) -wantSide else wantSide)
            // As deep in the head as it was drawn, on the skin of the new one.
            val q = skin(a, u, -size * 0.45f)
            Eye(P3(q.x, q.y, if (d.mirror) abs(q.z - c.z) + c.z else q.z), size, d.look, d.color, d.mirror).also { it.tag = d.tag }
        }
        val placed = newEyes.flatMap { e -> sides(e.mirror).map { P3(e.center.x, e.center.y, e.center.z * it) to e.radius } }
        val eyeRise = placed.map { (it.first.y - c.y) / high }.average().toFloat()
        val er = placed.map { it.second }.average().toFloat() * 1.35f
        val eyeSide = placed.map { abs((it.first.x - c.x) * sx + (it.first.z - c.z) * sz) / wide }.average().toFloat()

        /** Something the drawing already put in front of the face below the eyes. */
        fun ahead(x: Float, y: Float, z: Float): Boolean {
            val f = (x - c.x) * fx + (z - c.z) * fz
            val a = abs((x - c.x) * sx + (z - c.z) * sz)
            return f > 0.7f * front && a < 0.7f * wide && y < c.y + (eyeRise + 0.1f) * high && y > c.y - 1.3f * high
        }
        val drawnSnout = design.parts.any { p ->
            p !== drawnHead && when (p) {
                is Ball -> !p.cut && ahead(p.center.x, p.center.y, p.center.z)
                is Box -> ahead(p.center.x, p.center.y, p.center.z)
                is Limb -> (0 until p.nodes.size / 4).any { ahead(p.nodes[it * 4], p.nodes[it * 4 + 1], p.nodes[it * 4 + 2]) }
            }
        }
        val drawnMouth = design.details.any { d ->
            d is Line && d.points.size >= 3 && d.points[d.points.size / 2].let { ahead(it.x, it.y, it.z) && it.y < c.y + (eyeRise - 0.2f) * high }
        }

        val coat = head.color ?: design.skin.tint
        val ink = 0x231715
        val parts = ArrayList<Part>(design.parts.map { if (it === drawnHead) head else it })
        val added = ArrayList<Detail>()
        fun ball(at: P3, x: Float, y: Float, z: Float, color: Int? = head.color, blend: Float = 0.3f, cut: Boolean = false) {
            // Radii are given as forward, up and across of the face.
            parts += Ball(at, P3(hypot(fx * x, fz * z), y, hypot(fz * x, fx * z)), cut, small * blend * 0.3f, false, color, head.pattern)
                .also { it.tag = MUZZLE }
        }
        fun limb(blend: Float, color: Int?, vararg nodes: Pair<P3, Float>) {
            val n = FloatArray(nodes.size * 4)
            nodes.forEachIndexed { i, (p, w) -> n[i * 4] = p.x; n[i * 4 + 1] = p.y; n[i * 4 + 2] = p.z; n[i * 4 + 3] = w }
            parts += Limb(n, small * blend * 0.3f, false, null, color, head.pattern).also { it.tag = MUZZLE }
        }
        fun line(w: Float, color: Int, vararg p: P3) { added += Line(p.toList(), w, color, false) }
        val eu = er / high; val es = er / wide
        val both = floatArrayOf(-1f, 1f)
        val low = max(eyeRise - 0.52f, -0.62f)

        when (style) {
            Style.A -> {
                // A snout with a bridge from between the eyes, two pads, a chin; brows, cheeks and sockets in the skin.
                val tip = skin(0f, low + 0.04f, 0.24f * small)
                if (!drawnSnout) {
                    limb(0.5f, head.color, skin(0f, eyeRise, -0.3f * front) to 0.2f * small, skin(0f, (eyeRise + low) / 2, -0.04f * small) to 0.17f * small, tip to 0.15f * small)
                    for (k in both) ball(skin(0.15f * k, low - 0.08f, 0.1f * small), 0.2f * small, 0.17f * small, 0.19f * small, blend = 0.35f)
                    ball(skin(0f, low - 0.28f, -0.02f * small), 0.2f * small, 0.13f * small, 0.24f * small, blend = 0.5f)
                    for (k in both) added += Orb(skin(0.035f * k, low + 0.075f, 0.39f * small), 0.065f * small, NOSE, false)
                    val lip = skin(0f, low - 0.14f, 0.32f * small)
                    line(0.022f * small, ink, skin(0f, low, 0.4f * small), lip)
                    for (k in both) line(0.026f * small, ink, lip, skin(0.14f * k, low - 0.2f, 0.24f * small), skin(0.3f * k, low - 0.16f, 0.06f * small))
                }
                for (k in both) {
                    val s = eyeSide * k
                    ball(skin(s, eyeRise, 0.55f * er), 1.15f * er, 1.3f * er, 1.55f * er, blend = 0.12f, cut = true)
                    // The brow overhangs the socket; the cheek under it pushes the lower lid up.
                    limb(0.14f, head.color,
                        skin(s - 1.0f * es * k, eyeRise + 1.15f * eu, -0.04f * small) to 0.11f * small,
                        skin(s, eyeRise + 1.5f * eu, 0.07f * small) to 0.16f * small,
                        skin(s + 1.3f * es * k, eyeRise + 1.05f * eu, -0.06f * small) to 0.09f * small)
                    limb(0.2f, head.color,
                        skin(s - 0.8f * es * k, eyeRise - 1.35f * eu, -0.1f * small) to 0.1f * small,
                        skin(s + 1.1f * es * k, eyeRise - 1.2f * eu, -0.07f * small) to 0.14f * small)
                    ball(skin(0.6f * k, low + 0.04f, -0.14f * small), 0.25f * small, 0.22f * small, 0.27f * small, blend = 0.3f)
                    line(0.05f * er, ink,
                        skin(s - 1.0f * es * k, eyeRise + 0.1f * eu, 0.2f * er), skin(s - 0.3f * es * k, eyeRise + 0.95f * eu, 0.3f * er),
                        skin(s + 0.5f * es * k, eyeRise + 0.9f * eu, 0.3f * er), skin(s + 1.15f * es * k, eyeRise + 0.3f * eu, 0.15f * er))
                }
            }
            Style.B -> {
                val rose = mix(coat, 0xd9736a, 0.6f); val pale = mix(coat, 0xf6ead2, 0.7f)
                for (k in both) {
                    val s = eyeSide * k
                    // Washes of colour: a pale round about each eye and a blush on the cheek, hardly any relief.
                    ball(skin(s, eyeRise - 0.3f * eu, -1.25f * er), 1.3f * er, 1.55f * er, 1.7f * er, pale, 0.3f)
                    ball(skin(0.62f * k, low + 0.04f, -0.2f * small), 0.22f * small, 0.15f * small, 0.2f * small, rose, 0.5f)
                    // The dark upper lid line of a gongbi painter, thin at the nose, with a flick past the outer corner.
                    line(0.085f * er, ink,
                        skin(s - 1.05f * es * k, eyeRise + 0.35f * eu, 0.28f * er), skin(s - 0.45f * es * k, eyeRise + 1.05f * eu, 0.3f * er),
                        skin(s + 0.35f * es * k, eyeRise + 1.12f * eu, 0.3f * er), skin(s + 1.05f * es * k, eyeRise + 0.62f * eu, 0.28f * er),
                        skin(s + 1.6f * es * k, eyeRise + 0.95f * eu, 0.1f * er))
                }
                if (!drawnSnout) {
                    ball(skin(0f, low + 0.02f, -0.1f * small), 0.2f * small, 0.16f * small, 0.28f * small, pale, 0.8f)
                    ball(skin(0f, low + 0.1f, 0.08f * small), 0.05f * small, 0.055f * small, 0.085f * small, mix(rose, 0x5a2a24, 0.45f), 0.08f)
                    if (!drawnMouth) for (k in both) {
                        line(0.016f * small, ink, skin(0f, low + 0.02f, 0.13f * small), skin(0f, low - 0.08f, 0.11f * small),
                            skin(0.09f * k, low - 0.14f, 0.09f * small), skin(0.18f * k, low - 0.07f, 0.07f * small))
                    }
                }
            }
            Style.C -> {
                val dark = mix(coat, 0x23303a, 0.55f); val gold = mix(coat, 0xd9a441, 0.75f); val jade = mix(coat, 0x2f7f7a, 0.7f)
                for (k in both) {
                    val s = eyeSide * k
                    // A heavy arched brow each, apart at the nose, that sweeps up to the temple and ends in a curl.
                    limb(0.14f, mix(coat, 0x23303a, 0.3f),
                        skin(s - 1.0f * es * k, eyeRise + 0.85f * eu, 0.02f * small) to 0.06f * small,
                        skin(s - 0.3f * es * k, eyeRise + 1.65f * eu, 0.08f * small) to 0.12f * small,
                        skin(s + 0.7f * es * k, eyeRise + 1.7f * eu, 0.06f * small) to 0.11f * small,
                        skin(s + 1.7f * es * k, eyeRise + 2.45f * eu, 0f) to 0.05f * small)
                    added += Curl(skin(s + 1.9f * es * k, eyeRise + 2.3f * eu), 0.2f * small, 0f, if (k > 0f) 30f else 150f, gold, false)
                    // Lid lines with the outer corner turned up.
                    line(0.09f * er, ink,
                        skin(s - 1.0f * es * k, eyeRise - 0.15f * eu, 0.3f * er), skin(s - 0.2f * es * k, eyeRise + 0.95f * eu, 0.32f * er),
                        skin(s + 0.9f * es * k, eyeRise + 0.8f * eu, 0.3f * er), skin(s + 1.8f * es * k, eyeRise + 1.45f * eu, 0.1f * er))
                    ball(skin(0.55f * k, low + 0.02f, -0.14f * small), 0.24f * small, 0.2f * small, 0.24f * small, blend = 0.3f)
                    added += Curl(skin(0.66f * k, low + 0.02f, 0.02f * small), 0.17f * small, 0f, if (k > 0f) -40f else 220f, jade, false)
                }
                if (!drawnSnout) {
                    limb(0.4f, head.color, skin(0f, eyeRise, -0.2f * front) to 0.15f * small, skin(0f, low + 0.08f, 0.14f * small) to 0.14f * small)
                    for (k in both) {
                        ball(skin(0.12f * k, low + 0.06f, 0.14f * small), 0.13f * small, 0.12f * small, 0.13f * small, blend = 0.2f)
                        added += Orb(skin(0.14f * k, low + 0.06f, 0.27f * small), 0.05f * small, NOSE, false)
                        ball(skin(0.17f * k, low - 0.11f, 0.06f * small), 0.18f * small, 0.12f * small, 0.19f * small, blend = 0.25f)
                        line(0.032f * small, ink, skin(0f, low - 0.24f, 0.24f * small), skin(0.2f * k, low - 0.27f, 0.19f * small),
                            skin(0.36f * k, low - 0.22f, 0.04f * small), skin(0.46f * k, low - 0.1f, -0.02f * small))
                        added += Spike(skin(0.17f * k, low - 0.23f, 0.15f * small), skin(0.18f * k, low - 0.4f, 0.2f * small), 0.035f * small, 0xf2ead8, false)
                    }
                    ball(skin(0f, low - 0.36f, -0.06f * small), 0.24f * small, 0.14f * small, 0.26f * small, blend = 0.3f)
                }
                // A mane of curled locks round the face, only where a neck gives it something to grow from.
                val necked = design.parts.any { p ->
                    p is Limb && !p.mirror && p.nodes.size >= 8 && inside(drawnHead, p.nodes, 0) != inside(drawnHead, p.nodes, p.nodes.size - 4)
                }
                if (necked) for (k in both) for ((i, turn) in floatArrayOf(-0.15f, 0.3f, 0.75f, 1.2f, 4.4f).withIndex()) {
                    val a = if (turn > 3f) -1.0f else -turn * 0.75f
                    fun rim(out: Float, drop: Float, back: Float) = P3(
                        c.x + sx * k * kotlin.math.cos(a) * wide * out - fx * front * back,
                        c.y + (kotlin.math.sin(a) * out + drop) * high,
                        c.z + sz * k * kotlin.math.cos(a) * wide * out - fz * front * back,
                    )
                    val colour = if (i % 2 == 0) jade else dark
                    limb(0.12f, colour, rim(0.85f, 0f, 0.1f) to 0.19f * small, rim(1.3f, -0.08f, 0.22f) to 0.13f * small, rim(1.5f, 0.14f, 0.3f) to 0.05f * small)
                }
            }
            Style.TODAY -> {}
        }

        // Drawn whiskers are hairs, not rods.
        val details = newEyes.iterator().let { fresh ->
            design.details.map { d ->
                when {
                    d is Eye -> fresh.next()
                    d is Line && d.points.size <= 3 && d.points.all { it.y < c.y + eyeRise * high } &&
                        abs(d.points.last().z - d.points.first().z) > abs(d.points.last().y - d.points.first().y) &&
                        ahead(d.points.first().x, d.points.first().y, d.points.first().z) ->
                        Line(d.points, d.radius * 0.45f, d.color, d.mirror).also { it.tag = d.tag }
                    else -> d
                }
            }
        }
        return design.with(parts, details + added, design.others)
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun channel(shift: Int) = (((a shr shift) and 255) * (1f - t) + ((b shr shift) and 255) * t).toInt() shl shift
        return channel(16) or channel(8) or channel(0)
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
