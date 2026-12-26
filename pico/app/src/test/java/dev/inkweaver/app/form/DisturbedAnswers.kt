package dev.inkweaver.app.form

import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val MUTATION_KINDS = 12

internal class BaseAnswer(
    val label: String,
    val design: FormDesign,
    val hadEyes: Boolean,
)

internal data class DisturbedAnswer(val base: BaseAnswer, val design: FormDesign, val mutations: String)

internal fun disturbAnswer(
    entrySeed: Int,
    idx: Int,
    pool: List<BaseAnswer>,
    donors: List<BaseAnswer>,
    poolOrder: List<Int>,
    read: (BaseAnswer) -> FormDesign = { it.design },
): DisturbedAnswer {
    val rng = Random(entrySeed.toLong() * 2654435761L + 17L)
    val rawBase = pool[poolOrder[Math.floorMod(idx, pool.size)]]

    // Guarantee every disturbance kind is covered cleanly, plus ~45% two-way combinations.
    val k1 = Math.floorMod(idx, MUTATION_KINDS)
    // For eye-specific primary disturbances (missing/extra eye or eye size), prefer a base with eyes.
    val base = if ((k1 == 4 || k1 == 5) && !rawBase.hadEyes && donors.isNotEmpty()) {
        donors[Math.floorMod(idx / MUTATION_KINDS, donors.size)]
    } else {
        rawBase
    }
    val kinds = ArrayList<Int>(2)
    kinds += k1
    if (rng.nextFloat() < 0.45f) {
        var k2 = rng.nextInt(MUTATION_KINDS)
        if (k2 == k1) k2 = (k1 + 1 + rng.nextInt(MUTATION_KINDS - 1)) % MUTATION_KINDS
        if (k2 == 5 && !base.hadEyes) k2 = (k2 + 1) % MUTATION_KINDS
        if (k2 != k1) kinds += k2
    }

    var disturbed = read(base)
    val tags = ArrayList<String>(2)
    for (k in kinds) {
        val (next, tag) = disturb(disturbed, k, rng, donors, base.label)
        disturbed = next
        tags += tag
    }
    return DisturbedAnswer(base, disturbed, tags.joinToString("+"))

}

// ---------- The 12 AI-slip disturbances ----------

private fun FormDesign.copyWith(
    parts: List<Part> = this.parts,
    details: List<Detail> = this.details,
    others: List<FormDesign> = this.others,
    atX: Float = this.atX,
    atZ: Float = this.atZ,
    drawnLines: List<FloatArray> = this.drawnLines,
) = FormDesign(
    name, story, kind, viewDistance, skin, parts, details, world, nature, life, declaredLegs, others, atX, atZ, drawnLines,
)

private fun clampP(x: Float, y: Float, z: Float) =
    P3(x.coerceIn(-14f, 14f), y.coerceIn(-0.3f, 14f), z.coerceIn(-14f, 14f))

private fun clampP(p: P3) = clampP(p.x, p.y, p.z)

private fun mapPart(p: Part, mapPt: (P3) -> P3, mapR: (Float) -> Float = { it }): Part = when (p) {
    is Limb -> Limb(
        FloatArray(p.nodes.size).also { out ->
            for (k in p.nodes.indices step 4) {
                val q = clampP(mapPt(P3(p.nodes[k], p.nodes[k + 1], p.nodes[k + 2])))
                out[k] = q.x; out[k + 1] = q.y; out[k + 2] = q.z
                out[k + 3] = mapR(p.nodes[k + 3]).coerceIn(0.015f, 5f)
            }
        },
        p.blend.coerceIn(0f, 0.8f), p.mirror, p.move, p.color, p.pattern,
    )
    is Ball -> Ball(
        clampP(mapPt(p.center)),
        P3(mapR(p.radii.x).coerceIn(0.02f, 5f), mapR(p.radii.y).coerceIn(0.02f, 5f), mapR(p.radii.z).coerceIn(0.02f, 5f)),
        p.cut, p.blend.coerceIn(0f, 0.8f), p.mirror, p.color, p.pattern,
    )
    is Box -> Box(
        clampP(mapPt(p.center)),
        P3(mapR(p.half.x).coerceIn(0.02f, 5f), mapR(p.half.y).coerceIn(0.02f, 5f), mapR(p.half.z).coerceIn(0.02f, 5f)),
        p.round, p.yaw, p.blend.coerceIn(0f, 0.8f), p.mirror,
        p.taperX, p.taperZ, p.shiftX, p.shiftZ, p.color, p.pattern,
    )
}.also { it.tag = p.tag }

private fun setPartMirror(p: Part, m: Boolean): Part = when (p) {
    is Limb -> Limb(p.nodes.copyOf(), p.blend, m, p.move, p.color, p.pattern)
    is Ball -> Ball(p.center, p.radii, p.cut, p.blend, m, p.color, p.pattern)
    is Box -> Box(p.center, p.half, p.round, p.yaw, p.blend, m, p.taperX, p.taperZ, p.shiftX, p.shiftZ, p.color, p.pattern)
}.also { it.tag = p.tag }

private fun setDetailMirror(d: Detail, m: Boolean): Detail = when (d) {
    is Eye -> Eye(d.center, d.radius, d.look, d.color, m)
    is Spike -> Spike(d.base, d.tip, d.radius, d.color, m)
    is Line -> Line(d.points, d.radius, d.color, m)
    is Fan -> Fan(d.root, d.tips, d.width, d.color, m, d.move, d.web)
    is Curl -> Curl(d.center, d.radius, d.yaw, d.roll, d.color, m)
    is Orb -> Orb(d.center, d.radius, d.color, m)
}.also { it.tag = d.tag }

private fun scaleDetail(d: Detail, s: Float, mapPt: (P3) -> P3): Detail = when (d) {
    is Eye -> Eye(clampP(mapPt(d.center)), (d.radius * s).coerceIn(0.02f, 0.8f), d.look, d.color, d.mirror)
    is Spike -> Spike(clampP(mapPt(d.base)), clampP(mapPt(d.tip)), (d.radius * s).coerceIn(0.01f, 1.5f), d.color, d.mirror)
    is Line -> Line(d.points.map { clampP(mapPt(it)) }, (d.radius * s).coerceIn(0.008f, 0.6f), d.color, d.mirror)
    is Fan -> Fan(clampP(mapPt(d.root)), d.tips.map { clampP(mapPt(it)) }, (d.width * s).coerceIn(0.03f, 2f), d.color, d.mirror, d.move, d.web)
    is Curl -> Curl(clampP(mapPt(d.center)), (d.radius * s).coerceIn(0.04f, 2f), d.yaw, d.roll, d.color, d.mirror)
    is Orb -> Orb(clampP(mapPt(d.center)), (d.radius * s).coerceIn(0.02f, 2f), d.color, d.mirror)
}.also { it.tag = d.tag }

private fun mirrorXDesign(d: FormDesign): FormDesign = d.copyWith(
    parts = d.parts.map { p ->
        when (p) {
            is Limb -> Limb(
                FloatArray(p.nodes.size) { i -> if (i % 4 == 0) (-p.nodes[i]).coerceIn(-14f, 14f) else p.nodes[i] },
                p.blend, p.mirror, p.move, p.color, p.pattern,
            )
            is Ball -> Ball(clampP(-p.center.x, p.center.y, p.center.z), p.radii, p.cut, p.blend, p.mirror, p.color, p.pattern)
            is Box -> Box(
                clampP(-p.center.x, p.center.y, p.center.z), p.half, p.round, -p.yaw, p.blend, p.mirror,
                p.taperX, p.taperZ, -p.shiftX, p.shiftZ, p.color, p.pattern,
            )
        }.also { it.tag = p.tag }
    },
    details = d.details.map { x ->
        when (x) {
            is Eye -> Eye(clampP(-x.center.x, x.center.y, x.center.z), x.radius, P3(-x.look.x, x.look.y, x.look.z), x.color, x.mirror)
            is Spike -> Spike(clampP(-x.base.x, x.base.y, x.base.z), clampP(-x.tip.x, x.tip.y, x.tip.z), x.radius, x.color, x.mirror)
            is Line -> Line(x.points.map { clampP(-it.x, it.y, it.z) }, x.radius, x.color, x.mirror)
            is Fan -> Fan(clampP(-x.root.x, x.root.y, x.root.z), x.tips.map { clampP(-it.x, it.y, it.z) }, x.width, x.color, x.mirror, x.move, x.web)
            is Curl -> Curl(clampP(-x.center.x, x.center.y, x.center.z), x.radius, -x.yaw, -x.roll, x.color, x.mirror)
            is Orb -> Orb(clampP(-x.center.x, x.center.y, x.center.z), x.radius, x.color, x.mirror)
        }.also { it.tag = x.tag }
    },
    others = d.others.map { mirrorXDesign(it) },
    atX = -d.atX,
    drawnLines = d.drawnLines.map { line -> FloatArray(line.size) { i -> if (i % 2 == 0) -line[i] else line[i] } },
)

private fun designBounds(d: FormDesign): FloatArray {
    var x0 = 1e9f; var y0 = 1e9f; var z0 = 1e9f
    var x1 = -1e9f; var y1 = -1e9f; var z1 = -1e9f
    fun add(x: Float, y: Float, z: Float, rx: Float, ry: Float, rz: Float) {
        if (x - rx < x0) x0 = x - rx; if (x + rx > x1) x1 = x + rx
        if (y - ry < y0) y0 = y - ry; if (y + ry > y1) y1 = y + ry
        if (z - rz < z0) z0 = z - rz; if (z + rz > z1) z1 = z + rz
    }
    for (p in d.parts) {
        if (p is Ball && p.cut) continue
        val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
        for (s in sides) when (p) {
            is Limb -> for (k in p.nodes.indices step 4) {
                val r = p.nodes[k + 3]
                add(p.nodes[k], p.nodes[k + 1], p.nodes[k + 2] * s, r, r, r)
            }
            is Ball -> add(p.center.x, p.center.y, p.center.z * s, p.radii.x, p.radii.y, p.radii.z)
            is Box -> add(p.center.x, p.center.y, p.center.z * s, p.half.x, p.half.y, p.half.z)
        }
    }
    if (x0 > x1) return floatArrayOf(-0.5f, 0f, -0.5f, 0.5f, 1f, 0.5f)
    return floatArrayOf(x0, y0, z0, x1, y1, z1)
}

private fun headCluster(d: FormDesign): Pair<Set<Part>, Set<Detail>> {
    val headParts = HashSet<Part>()
    val headDetails = HashSet<Detail>()
    val attachments = Anatomy.faceAttachments(d)
    if (attachments.isNotEmpty()) {
        val main = attachments.first()
        for (fp in main.parts) headParts += fp.part
        val reach = max(main.radius * 1.45f, 0.25f)
        for (det in d.details) {
            val near = Anatomy.points(det).any { pt ->
                val dx = pt.x - main.center.x; val dy = pt.y - main.center.y; val dz = pt.z - main.center.z
                sqrt(dx * dx + dy * dy + dz * dz) <= reach || headParts.any { Anatomy.distance(it, pt) < 0.14f }
            }
            if (near || det is Eye) headDetails += det
        }
    }
    if (headParts.isEmpty()) {
        val solids = d.parts.filter { !(it is Ball && it.cut) }
        val eyes = d.details.filterIsInstance<Eye>()
        if (eyes.isNotEmpty()) {
            val e = eyes.first()
            val nearest = solids.minByOrNull { Anatomy.distance(it, e.center) }
            if (nearest != null) headParts += nearest
            for (det in d.details) {
                if (det is Eye || Anatomy.points(det).any { pt ->
                        hypot(hypot(pt.x - e.center.x, pt.y - e.center.y), pt.z - e.center.z) <= max(e.radius * 4f, 0.35f)
                    }
                ) headDetails += det
            }
        } else if (solids.isNotEmpty()) {
            // Highest part as head proxy for eyeless forms.
            val top = solids.maxBy { Anatomy.centre(it).y }
            headParts += top
            val c = Anatomy.centre(top)
            for (det in d.details) {
                if (Anatomy.points(det).any { pt -> hypot(hypot(pt.x - c.x, pt.y - c.y), pt.z - c.z) <= 0.35f }) {
                    headDetails += det
                }
            }
        }
    }
    return headParts to headDetails
}

private fun disturb(
    d: FormDesign,
    kind: Int,
    rng: Random,
    donors: List<BaseAnswer>,
    selfLabel: String,
): Pair<FormDesign, String> {
    fun signed(lo: Float, hi: Float) = (lo + (hi - lo) * rng.nextFloat()) * if (rng.nextBoolean()) 1f else -1f

    return when (kind) {
        // 0. Mirrored drawing (horizontal x-flip across the whole answer).
        0 -> mirrorXDesign(d) to "mirror"

        // 1. Spine wound in depth (sinusoidal z-wave along x across parts and details).
        1 -> {
            val amp = signed(0.18f, 0.55f)
            val freq = 0.7f + 0.9f * rng.nextFloat()
            val phase = rng.nextFloat() * 6.283f
            fun dz(x: Float) = amp * sin(freq * x + phase)
            d.copyWith(
                parts = d.parts.map { p -> mapPart(p, { q -> P3(q.x, q.y, q.z + dz(q.x)) }) },
                details = d.details.map { x -> Anatomy.moved(x) { q -> clampP(q.x, q.y, q.z + dz(q.x)) } },
            ) to "spineZ"
        }

        // 2. Head beside the plane (head parts & details shifted off z=0).
        2 -> {
            val dz = signed(0.18f, 0.55f)
            val (hp, hd) = headCluster(d)
            val moveDetails = rng.nextFloat() < 0.75f
            d.copyWith(
                parts = d.parts.map { p -> if (p in hp) mapPart(p, { q -> P3(q.x, q.y, q.z + dz) }) else p },
                details = if (moveDetails) d.details.map { x -> if (x in hd) Anatomy.moved(x) { q -> clampP(q.x, q.y, q.z + dz) } else x } else d.details,
            ) to "headZ"
        }

        // 3. A pair without `m` (mirror flag dropped on an eye or mirrored part/detail).
        3 -> {
            val mEyes = d.details.indices.filter { d.details[it] is Eye && d.details[it].mirror }
            val mParts = d.parts.indices.filter { d.parts[it].mirror && !(d.parts[it] is Ball && (d.parts[it] as Ball).cut) }
            val mDets = d.details.indices.filter { d.details[it].mirror }
            when {
                mEyes.isNotEmpty() && (mParts.isEmpty() || rng.nextBoolean()) -> {
                    val idx = mEyes[rng.nextInt(mEyes.size)]
                    d.copyWith(details = d.details.mapIndexed { i, x -> if (i == idx) setDetailMirror(x, false) else x }) to "noM-eye"
                }
                mParts.isNotEmpty() -> {
                    val idx = mParts[rng.nextInt(mParts.size)]
                    d.copyWith(parts = d.parts.mapIndexed { i, p -> if (i == idx) setPartMirror(p, false) else p }) to "noM-part"
                }
                mDets.isNotEmpty() -> {
                    val idx = mDets[rng.nextInt(mDets.size)]
                    d.copyWith(details = d.details.mapIndexed { i, x -> if (i == idx) setDetailMirror(x, false) else x }) to "noM-det"
                }
                else -> {
                    // Explicit L/R pair fallback: drop one side of an off-plane part or eye.
                    val off = d.parts.indices.filter { abs(Anatomy.centre(d.parts[it]).z) > 0.08f }
                    if (off.isNotEmpty()) {
                        val drop = off[rng.nextInt(off.size)]
                        d.copyWith(parts = d.parts.filterIndexed { i, _ -> i != drop }) to "noM-drop"
                    } else d to "noM-none"
                }
            }
        }

        // 4. One eye missing or three eyes.
        4 -> {
            val eyeIndices = d.details.indices.filter { d.details[it] is Eye }
            val makeThree = eyeIndices.isEmpty() || rng.nextBoolean()
            if (!makeThree) {
                val mirrored = eyeIndices.firstOrNull { d.details[it].mirror }
                when {
                    mirrored != null -> d.copyWith(
                        details = d.details.mapIndexed { i, x -> if (i == mirrored) setDetailMirror(x, false) else x },
                    ) to "eye1"
                    eyeIndices.size >= 2 -> {
                        val drop = eyeIndices[rng.nextInt(eyeIndices.size)]
                        d.copyWith(details = d.details.filterIndexed { i, _ -> i != drop }) to "eye1"
                    }
                    else -> d.copyWith(details = d.details.filterIndexed { i, _ -> i != eyeIndices.first() }) to "eye0"
                }
            } else {
                val baseEye = eyeIndices.firstOrNull()?.let { d.details[it] as Eye }
                val extra = if (baseEye != null) {
                    val offsetY = baseEye.radius * (1.2f + 0.8f * rng.nextFloat())
                    val offsetX = signed(0.0f, baseEye.radius * 0.9f)
                    val zPos = if (baseEye.mirror) 0f else signed(0.02f, baseEye.radius * 1.6f)
                    val r = (baseEye.radius * (0.75f + 0.55f * rng.nextFloat())).coerceIn(0.02f, 0.8f)
                    Eye(clampP(baseEye.center.x + offsetX, baseEye.center.y + offsetY, zPos), r, baseEye.look, baseEye.color, false)
                } else {
                    val b = designBounds(d)
                    val cx = (b[0] + b[3]) * 0.5f; val cy = b[1] + (b[4] - b[1]) * 0.72f; val cz = (b[2] + b[5]) * 0.5f
                    val r = ((b[4] - b[1]) * 0.08f).coerceIn(0.03f, 0.25f)
                    Eye(clampP(cx, cy, cz + 0.15f), r, P3(0f, 0f, 1f), 0x222222, false)
                }
                d.copyWith(details = d.details + extra) to "eye3"
            }
        }

        // 5. Eyes twice or a third as large (all eyes or one eye).
        5 -> {
            val big = rng.nextBoolean()
            val factor = if (big) 2.0f + 0.7f * rng.nextFloat() else 0.28f + 0.10f * rng.nextFloat()
            val allEyes = rng.nextBoolean()
            val firstIdx = d.details.indexOfFirst { it is Eye }
            if (firstIdx < 0) {
                d to "eyeSz-none"
            } else {
                d.copyWith(
                    details = d.details.mapIndexed { i, x ->
                        if (x is Eye && (allEyes || i == firstIdx)) {
                            Eye(x.center, (x.radius * factor).coerceIn(0.02f, 0.8f), x.look, x.color, x.mirror)
                        } else x
                    },
                ) to (if (big) "eyeBig" else "eyeSmall")
            }
        }

        // 6. A doubled chain (major limb/part duplicated slightly shifted through itself).
        6 -> {
            val limbs = d.parts.filterIsInstance<Limb>()
            val target = limbs.filter { !it.mirror }.maxByOrNull { Anatomy.volume(it) }
                ?: limbs.maxByOrNull { Anatomy.volume(it) }
            if (target != null && d.parts.size < DesignParser.MAX_PARTS) {
                val dySign = if (rng.nextBoolean()) -1f else 1f
                val dzShift = signed(0.0f, 0.12f)
                val rScale = 0.75f + 0.30f * rng.nextFloat()
                val n = FloatArray(target.nodes.size) { i ->
                    when (i % 4) {
                        1 -> (target.nodes[i] + dySign * 0.42f * target.nodes[i + 2]).coerceIn(-0.3f, 14f)
                        2 -> (target.nodes[i] + dzShift).coerceIn(-14f, 14f)
                        3 -> (target.nodes[i] * rScale).coerceIn(0.015f, 5f)
                        else -> target.nodes[i]
                    }
                }
                val dup = Limb(n, target.blend, target.mirror, null, target.color ?: 0xd9b468, target.pattern)
                d.copyWith(parts = d.parts + dup) to "dupChain"
            } else {
                val solids = d.parts.filter { !(it is Ball && it.cut) }
                val biggest = solids.maxByOrNull { Anatomy.volume(it) }
                if (biggest != null && d.parts.size < DesignParser.MAX_PARTS) {
                    val dup = mapPart(biggest, { q -> P3(q.x + 0.06f, q.y - 0.14f, q.z + 0.08f) }, { r -> r * 0.85f })
                    d.copyWith(parts = d.parts + dup) to "dupPart"
                } else d to "dupNone"
            }
        }

        // 7. Parts 0.1 to 0.6 m off.
        7 -> {
            val solids = d.parts.indices.filter { !(d.parts[it] is Ball && (d.parts[it] as Ball).cut) }
            if (solids.isEmpty()) d to "off-none"
            else {
                val moveCount = if (solids.size >= 3 && rng.nextFloat() < 0.35f) 2 else 1
                val chosen = solids.shuffled(rng).take(moveCount).toSet()
                val dist = 0.10f + 0.50f * rng.nextFloat()
                val theta = rng.nextFloat() * 6.283f
                val phi = (rng.nextFloat() - 0.5f) * 1.4f
                val dx = cos(theta) * cos(phi) * dist
                val dy = sin(theta) * cos(phi) * dist
                val dz = sin(phi) * dist
                d.copyWith(
                    parts = d.parts.mapIndexed { i, p -> if (i in chosen) mapPart(p, { q -> P3(q.x + dx, q.y + dy, q.z + dz) }) else p },
                ) to String.format(Locale.ROOT, "off%.0fcm", dist * 100f)
            }
        }

        // 8. Legs too short or much too long.
        8 -> {
            val b = designBounds(d)
            val hSpan = (b[4] - b[1]).coerceAtLeast(0.2f)
            val lowCut = b[1] + hSpan * 0.38f
            val legIndices = d.parts.indices.filter { i ->
                val p = d.parts[i]
                if (p is Ball && p.cut) return@filter false
                if (p is Limb && p.move == PartMove.STEP) return@filter true
                if (p is Limb) {
                    var minY = 1e9f; var maxY = -1e9f; var minX = 1e9f; var maxX = -1e9f
                    for (k in p.nodes.indices step 4) {
                        val x = p.nodes[k]; val y = p.nodes[k + 1]
                        if (x < minX) minX = x; if (x > maxX) maxX = x
                        if (y < minY) minY = y; if (y > maxY) maxY = y
                    }
                    minY <= lowCut && (maxY - minY) >= 0.14f && (p.mirror || (maxY - minY) >= (maxX - minX) * 0.5f)
                } else false
            }.ifEmpty {
                // Fallback: lowest non-cut parts below mid height.
                val midY = (b[1] + b[4]) * 0.5f
                d.parts.indices.filter { i -> !(d.parts[i] is Ball && (d.parts[i] as Ball).cut) && Anatomy.centre(d.parts[i]).y <= midY }
                    .sortedBy { Anatomy.centre(d.parts[it]).y }.take(2)
            }.toSet()
            val longLegs = rng.nextBoolean()
            val factor = if (longLegs) 1.9f + 1.1f * rng.nextFloat() else 0.25f + 0.20f * rng.nextFloat()
            val newParts = d.parts.mapIndexed { i, p ->
                if (i !in legIndices) p
                else when (p) {
                    is Limb -> {
                        var topY = -1e9f
                        for (k in p.nodes.indices step 4) if (p.nodes[k + 1] > topY) topY = p.nodes[k + 1]
                        Limb(
                            FloatArray(p.nodes.size) { k ->
                                if (k % 4 == 1) (topY + (p.nodes[k] - topY) * factor).coerceIn(-0.3f, 14f) else p.nodes[k]
                            },
                            p.blend, p.mirror, p.move, p.color, p.pattern,
                        ).also { it.tag = p.tag }
                    }
                    is Ball -> {
                        val topY = p.center.y + p.radii.y
                        val ry = (p.radii.y * factor).coerceIn(0.02f, 5f)
                        Ball(clampP(p.center.x, topY - ry, p.center.z), P3(p.radii.x, ry, p.radii.z), p.cut, p.blend, p.mirror, p.color, p.pattern).also { it.tag = p.tag }
                    }
                    is Box -> {
                        val topY = p.center.y + p.half.y
                        val hy = (p.half.y * factor).coerceIn(0.02f, 5f)
                        Box(clampP(p.center.x, topY - hy, p.center.z), P3(p.half.x, hy, p.half.z), p.round, p.yaw, p.blend, p.mirror, p.taperX, p.taperZ, p.shiftX, p.shiftZ, p.color, p.pattern).also { it.tag = p.tag }
                    }
                }
            }
            // Keep feet above y = 0 if elongated legs pushed below ground.
            val tmp = d.copyWith(parts = newParts)
            val nb = designBounds(tmp)
            val lift = if (nb[1] < 0f) -nb[1] else 0f
            val lifted = if (lift > 0.01f) {
                tmp.copyWith(
                    parts = tmp.parts.map { p -> mapPart(p, { q -> P3(q.x, q.y + lift, q.z) }) },
                    details = tmp.details.map { x -> Anatomy.moved(x) { q -> clampP(q.x, q.y + lift, q.z) } },
                )
            } else tmp
            lifted to (if (longLegs) "legsLong" else "legsShort")
        }

        // 9. A very thick or very thin body.
        9 -> {
            val thick = rng.nextBoolean()
            val factor = if (thick) 1.85f + 0.95f * rng.nextFloat() else 0.24f + 0.18f * rng.nextFloat()
            val solids = d.parts.filter { !(it is Ball && it.cut) }
            val maxVol = solids.maxOfOrNull { Anatomy.volume(it) } ?: 0f
            val bodySet = solids.filter { !it.mirror || Anatomy.volume(it) >= maxVol * 0.22f }.toSet()
                .ifEmpty { solids.toSet() }
            d.copyWith(
                parts = d.parts.map { p ->
                    if (p !in bodySet) p
                    else when (p) {
                        is Limb -> mapPart(p, { it }, { r -> r * factor })
                        is Ball -> Ball(
                            p.center,
                            P3((p.radii.x * (0.65f + 0.35f * factor)).coerceIn(0.02f, 5f), (p.radii.y * factor).coerceIn(0.02f, 5f), (p.radii.z * factor).coerceIn(0.02f, 5f)),
                            p.cut, p.blend, p.mirror, p.color, p.pattern,
                        ).also { it.tag = p.tag }
                        is Box -> Box(
                            p.center,
                            P3((p.half.x * (0.65f + 0.35f * factor)).coerceIn(0.02f, 5f), (p.half.y * factor).coerceIn(0.02f, 5f), (p.half.z * factor).coerceIn(0.02f, 5f)),
                            p.round, p.yaw, p.blend, p.mirror, p.taperX, p.taperZ, p.shiftX, p.shiftZ, p.color, p.pattern,
                        ).also { it.tag = p.tag }
                    }
                },
            ) to (if (thick) "bodyThick" else "bodyThin")
        }

        // 10. A very big or tiny being.
        10 -> {
            val big = rng.nextBoolean()
            val s = if (big) 2.2f + 1.6f * rng.nextFloat() else 0.22f + 0.18f * rng.nextFloat()
            val b = designBounds(d)
            val cx = (b[0] + b[3]) * 0.5f; val minY = b[1]; val cz = (b[2] + b[5]) * 0.5f
            fun sp(q: P3) = P3(cx + (q.x - cx) * s, minY + (q.y - minY) * s, cz + (q.z - cz) * s)
            d.copyWith(
                parts = d.parts.map { p ->
                    when (p) {
                        is Limb -> Limb(
                            FloatArray(p.nodes.size).also { out ->
                                for (k in p.nodes.indices step 4) {
                                    val q = clampP(sp(P3(p.nodes[k], p.nodes[k + 1], p.nodes[k + 2])))
                                    out[k] = q.x; out[k + 1] = q.y; out[k + 2] = q.z
                                    out[k + 3] = (p.nodes[k + 3] * s).coerceIn(0.015f, 5f)
                                }
                            },
                            (p.blend * s).coerceIn(0f, 0.8f), p.mirror, p.move, p.color, p.pattern,
                        )
                        is Ball -> Ball(
                            clampP(sp(p.center)),
                            P3((p.radii.x * s).coerceIn(0.02f, 5f), (p.radii.y * s).coerceIn(0.02f, 5f), (p.radii.z * s).coerceIn(0.02f, 5f)),
                            p.cut, (p.blend * s).coerceIn(0f, 0.8f), p.mirror, p.color, p.pattern,
                        )
                        is Box -> Box(
                            clampP(sp(p.center)),
                            P3((p.half.x * s).coerceIn(0.02f, 5f), (p.half.y * s).coerceIn(0.02f, 5f), (p.half.z * s).coerceIn(0.02f, 5f)),
                            (p.round * s).coerceIn(0f, 0.5f), p.yaw, (p.blend * s).coerceIn(0f, 0.8f), p.mirror,
                            p.taperX, p.taperZ, (p.shiftX * s).coerceIn(-4f, 4f), (p.shiftZ * s).coerceIn(-4f, 4f), p.color, p.pattern,
                        )
                    }.also { it.tag = p.tag }
                },
                details = d.details.map { x -> scaleDetail(x, s, ::sp) },
            ) to (if (big) "big" else "tiny")
        }

        // 11. Two answers' parts mixed (head of one on the body of another).
        else -> {
            val donor = donors.filter { it.label != selfLabel }.ifEmpty { donors }[rng.nextInt(max(1, donors.size - 1))]
            val (hostHeadP, hostHeadD) = headCluster(d)
            val (donorHeadP, donorHeadD) = headCluster(donor.design)
            val hostBodyParts = d.parts.filter { it !in hostHeadP }
            val keepParts = if (hostBodyParts.any { !(it is Ball && it.cut) }) hostBodyParts else d.parts.take(max(1, d.parts.size - 1))
            val keepDetails = d.details.filter { it !in hostHeadD && it !is Eye }

            // Find host head anchor and donor head anchor.
            val hostAnchor = if (hostHeadP.isNotEmpty()) {
                avgCentre(hostHeadP)
            } else {
                val b = designBounds(d)
                P3((b[0] + b[3]) * 0.5f, b[4], (b[2] + b[5]) * 0.5f)
            }
            val donorHeadList = donorHeadP.ifEmpty { donor.design.parts.take(1).toSet() }
            val donorAnchor = avgCentre(donorHeadList)
            val dx = hostAnchor.x - donorAnchor.x
            val dy = hostAnchor.y - donorAnchor.y
            val dz = hostAnchor.z - donorAnchor.z

            val movedHeadParts = donorHeadList.map { p -> mapPart(p, { q -> P3(q.x + dx, q.y + dy, q.z + dz) }) }
            val movedHeadDetails = donorHeadD.map { x -> Anatomy.moved(x) { q -> clampP(q.x + dx, q.y + dy, q.z + dz) } }
            val mergedParts = (keepParts + movedHeadParts).take(DesignParser.MAX_PARTS)
            val mergedDetails = (keepDetails + movedHeadDetails).take(DesignParser.MAX_DETAILS)
            d.copyWith(parts = mergedParts, details = mergedDetails) to "mix(${donor.label.substringAfterLast('/')})"
        }
    }
}

private fun avgCentre(parts: Collection<Part>): P3 {
    var sx = 0f; var sy = 0f; var sz = 0f
    for (p in parts) {
        val c = Anatomy.centre(p)
        sx += c.x; sy += c.y; sz += c.z
    }
    val n = parts.size.coerceAtLeast(1).toFloat()
    return P3(sx / n, sy / n, sz / n)
}

// ---------- Sheet composition: paged 2-up triplet grids & curated worst-N sheet ----------
