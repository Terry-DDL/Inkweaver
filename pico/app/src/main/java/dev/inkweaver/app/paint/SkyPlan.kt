package dev.inkweaver.app.paint

import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.sceneryApproach
import java.util.IdentityHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Geometry, item adjustments, and drifting mist produced by [SkyPlan] for a cloud world. */
internal class SkyResult(
    val opaqueBatches: List<PaintedBatch>,
    val underBatches: List<PaintedBatch>,
    val overBatches: List<PaintedBatch>,
    val mistDrift: PetalFall?,
    private val adjustedItems: IdentityHashMap<WorldItem, WorldItem>,
) {
    val triangles: Int =
        opaqueBatches.sumOf { it.triangles } + underBatches.sumOf { it.triangles } + overBatches.sumOf { it.triangles }

    fun adjustItem(item: WorldItem): WorldItem = adjustedItems[item] ?: item
}

/**
 * Peak-above-the-clouds world for `Ground.CLOUD`: a mossy mountain summit under the viewer ringed by cliffside
 * rocks and pines, a rolling blue-green sea of clouds below, crag islets under every building and tree, an open
 * central flight corridor, and an unobstructed sun/moon.
 */
internal object SkyPlan {
    private const val TURN = 2f * PI.toFloat()
    private const val DEG = PI.toFloat() / 180f
    internal const val VIEWER_X = 0f
    internal const val VIEWER_Y = 1.65f
    internal const val VIEWER_Z = 7f
    private const val SUN_CLEAR_RAD = 0.132f
    /** Metres: a thing that reaches less far than this gets no crag of its own. */
    private const val CRAG_LEAST_REACH = 1.2f

    internal val BUILDINGS = setOf(WorldKind.PAGODA, WorldKind.PAVILION, WorldKind.HOUSE, WorldKind.HUT, WorldKind.GATE)
    internal val TREES = setOf(
        WorldKind.PINE, WorldKind.PLUM, WorldKind.OLD_TREE,
        WorldKind.WILLOW, WorldKind.POPLAR, WorldKind.BAMBOO, WorldKind.TAMARISK,
    )
    private val ROCKS = setOf(WorldKind.ROCK, WorldKind.SCHOLAR_ROCK)

    private val AZURITE_DEEP = Painter.rgb(0x164566)
    private val AZURITE = Painter.rgb(0x246288)
    private val MALACHITE_DEEP = Painter.rgb(0x1e5c48)
    private val MALACHITE = Painter.rgb(0x3a8762)
    private val MOSS_SUN = Painter.rgb(0x88ae5e)
    private val OCHRE = Painter.rgb(0xd4bc8e)
    private val CLIFF_STONE = Painter.rgb(0xb2ae9c)
    private val CLOUD_BELLY = Painter.rgb(0x6e91a2)
    private val VALLEY_DEEP = Painter.rgb(0x1d4b60)
    private val VALLEY_MIST = Painter.rgb(0x3c6f78)

    private class CloudColors(palette: MoodPalette, sun: FloatArray) {
        val paper = Painter.rgb(palette.paper)
        val top = Painter.rgb(palette.top)
        val tone = Painter.rgb(palette.tone)
        val inkPaper = Painter.rgb(palette.inkPaper)
        val crest = FloatArray(3) { Painter.mix(paper[it], 1f, 0.87f) * Painter.mix(0.92f, 1f, tone[it]) }
        val warm = FloatArray(3) { Painter.mix(crest[it], Painter.mix(Painter.rgb(palette.sun)[it], 1f, 0.55f), 0.30f).coerceIn(0f, 1f) }
        val shade = FloatArray(3) { Painter.mix(CLOUD_BELLY[it] * tone[it], Painter.mix(top[it], paper[it], 0.36f), 0.44f) }
        val valleyDeep = FloatArray(3) { Painter.mix(VALLEY_DEEP[it] * tone[it], paper[it], 0.16f) }
        val valleyMid = FloatArray(3) { Painter.mix(VALLEY_MIST[it] * tone[it], paper[it], 0.26f) }
        val sx: Float
        val sz: Float
        val lx: Float
        val ly: Float
        val lz: Float

        init {
            val h = hypot(sun[0], sun[2]).coerceAtLeast(1e-5f)
            sx = sun[0] / h; sz = sun[2] / h
            val l = sqrt(sun[0] * sun[0] + sun[1] * sun[1] + sun[2] * sun[2]).coerceAtLeast(1e-5f)
            lx = sun[0] / l; ly = sun[1] / l; lz = sun[2] / l
        }
    }

    fun isActive(ground: Ground): Boolean = ground == Ground.CLOUD

    internal fun sunRayFromViewer(lightDir: FloatArray): FloatArray {
        val sx = lightDir[0] * SkyCelestial.CELESTIAL_DIST - VIEWER_X
        val sy = lightDir[1] * SkyCelestial.CELESTIAL_DIST - VIEWER_Y
        val sz = lightDir[2] * SkyCelestial.CELESTIAL_DIST - VIEWER_Z
        val len = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-5f)
        return floatArrayOf(sx / len, sy / len, sz / len)
    }

    internal fun summitRimRadius(angle: Float, seed: Long): Float {
        val p = (seed and 0xfffL) * 0.013f
        val wave = 0.32f * sin(angle * 3f + p) + 0.20f * cos(angle * 5f - p * 1.3f) + 0.10f * sin(angle * 7f + p * 0.7f)
        return (3.60f + wave - 0.52f * max(0f, -sin(angle))).coerceIn(2.65f, 4.25f)
    }

    internal fun summitHeight(x: Float, z: Float, seed: Long): Float {
        val dx = x - VIEWER_X; val dz = z - VIEWER_Z
        val r = hypot(dx, dz); val a = atan2(dz, dx)
        val rim = summitRimRadius(a, seed)
        val shift = (seed and 0x7ffL) * 0.037f
        val micro = (Noise.value(x * 0.65f + shift, 1.4f, z * 0.65f) - 0.5f) * 0.14f
        if (r <= rim * 0.72f) return (micro * 0.28f).coerceIn(-0.04f, 0.05f)
        if (r <= rim) {
            val t = Painter.step(rim * 0.72f, rim, r)
            return (0.09f * sin(t * PI.toFloat()) + micro * (0.4f + 0.6f * t) - 0.16f * t * t).coerceIn(-0.24f, 0.16f)
        }
        val out = (r - rim) / 4.6f
        val crag = (Noise.value(x * 0.44f + shift, 3.7f, z * 0.44f) - 0.5f) * 0.90f
        return (-0.16f - 6.8f * out.pow(1.26f) + (crag + 0.22f * sin(out * 9.5f + a * 2f)) * Painter.step(0f, 0.42f, out)).coerceIn(-7.4f, 0.12f)
    }

    private fun cloudBankField(x: Float, z: Float, shift: Float): Float {
        val wx = x + Noise.cloud(x * 0.08f + shift, 1.3f, z * 0.09f) * 3.2f
        val wz = z + Noise.cloud(x * 0.08f - 4.1f, 3.7f + shift, z * 0.09f) * 2.8f
        val bands = 0.5f + 0.5f * sin(wz * 0.64f + Noise.cloud(wx * 0.11f, 2.5f + shift, wz * 0.11f) * 2.8f)
        val macro = Noise.cloud(wx * 0.105f + shift, 2.1f, wz * 0.115f)
        val puff = Noise.cloud((x - (wz - z) * 0.35f) * 0.20f, 5.4f + shift, (z + (wx - x) * 0.35f) * 0.21f)
        return (bands * 0.44f + macro * 0.34f + puff * 0.22f).coerceIn(0f, 1f)
    }

    internal fun cloudDeckY(x: Float, z: Float, seed: Long): Float {
        val shift = (seed and 0xfffL) * 0.071f + 13.7f
        val r = hypot(x, z)
        val wave = (cloudBankField(x, z, shift) - 0.44f) * 2.0f
        val farFade = 1f - Painter.step(64f, 102f, r) * 0.55f
        return -1.72f + Painter.step(18f, 64f, r) * 1.10f + wave * (0.98f + 0.38f * Painter.step(12f, 38f, r)) * farFade
    }

    internal fun envelope(item: WorldItem): FloatArray {
        val s = item.scale; val k = item.kind
        val rad = when {
            k == WorldKind.CLOUD -> 9.2f * s
            k == WorldKind.PINE -> 3.9f * s
            k in TREES -> max(k.reach * 1.35f, 3.6f) * s
            k in BUILDINGS -> k.reach * 1.25f * s
            k in ROCKS -> max(k.reach * 1.25f, 2.3f) * s
            k == WorldKind.MOUNTAIN -> k.reach * 1.18f * s
            else -> max(k.reach * 1.2f, 0.9f) * s
        }
        val yMin = when {
            k == WorldKind.CLOUD -> item.y - 2.6f * s
            k in ROCKS -> item.y - 0.4f * s
            k == WorldKind.MOUNTAIN -> item.y
            else -> item.y - 0.2f * s
        }
        val yMax = when {
            k == WorldKind.CLOUD -> item.y + 2.6f * s
            k == WorldKind.PINE -> item.y + 6.9f * s
            k in TREES -> item.y + max(k.height * 1.6f, 6.4f) * s
            k in BUILDINGS -> item.y + max(k.height * 1.35f, 4.5f) * s
            k in ROCKS -> item.y + max(k.height * 1.45f, 1.9f) * s
            k == WorldKind.MOUNTAIN -> item.y + 1.25f * s
            else -> item.y + max(k.height * 1.4f, 1.4f) * s
        }
        return floatArrayOf(rad, yMin, yMax)
    }

    internal fun hitsSunCylinder(cx: Float, cz: Float, rad: Float, yMin: Float, yMax: Float, sunRay: FloatArray): Boolean {
        val s0 = sunRay[0]; val s1 = sunRay[1]; val s2 = sunRay[2]
        val dx = cx - VIEWER_X; val dz = cz - VIEWER_Z
        if (dx * s0 + dz * s2 < -rad - 2f) return false
        val sh2 = s0 * s0 + s2 * s2
        val sinM = sin(SUN_CLEAR_RAD)
        fun hitsAt(t: Float): Boolean {
            if (t <= 0.2f) return false
            val dH = max(0f, hypot(VIEWER_X + t * s0 - cx, VIEWER_Z + t * s2 - cz) - rad)
            val ry = VIEWER_Y + t * s1
            val dV = if (ry < yMin) yMin - ry else if (ry > yMax) ry - yMax else 0f
            return hypot(dH, dV) <= t * sinM
        }
        val tHoriz = if (sh2 > 1e-6f) ((dx * s0 + dz * s2) / sh2).coerceAtLeast(0.4f) else 0.4f
        val tSpan = (rad + 1.5f) / sqrt(sh2).coerceAtLeast(0.2f)
        val tLo = (tHoriz - tSpan).coerceAtLeast(0.4f)
        val tHi = max(tLo, tHoriz + tSpan)
        for (i in 0..4) if (hitsAt(tLo + (tHi - tLo) * (i * 0.25f))) return true
        if (s1 > 1e-4f) {
            val tMin = ((yMin - VIEWER_Y) / s1).coerceAtLeast(0.4f)
            val tMax = ((yMax - VIEWER_Y) / s1).coerceAtLeast(0.4f)
            if (hitsAt(tMin) || hitsAt(tMax) || hitsAt((tMin + tMax) * 0.5f)) return true
        }
        return false
    }

    private fun hitsMiddleCorridor(cx: Float, cz: Float, rad: Float, topY: Float): Boolean {
        if (topY <= 0.65f) return false
        if (hypot(cx, cz) - rad < 5.5f) return true
        if (cz + rad > -4.5f && cz - rad < VIEWER_Z + 0.5f && abs(cx) - rad < 3.8f) return true
        val dV = hypot(cx - VIEWER_X, cz - VIEWER_Z)
        return dV < 14f && cz < VIEWER_Z && abs(atan2(cx - VIEWER_X, VIEWER_Z - cz)) - atan2(rad, dV.coerceAtLeast(0.5f)) < 0.44f
    }

    private fun meshClearsSunAndMiddle(mesh: ItemMesh, item: WorldItem, sunRay: FloatArray): Boolean {
        val c = cos(item.yaw); val s = sin(item.yaw); val k = item.scale; val cosLim = cos(SUN_CLEAR_RAD)
        fun ok(pos: FloatArray): Boolean {
            for (i in pos.indices step 3) {
                val wx = (pos[i] * c + pos[i + 2] * s) * k + item.x
                val wy = pos[i + 1] * k + item.y
                val wz = (pos[i + 2] * c - pos[i] * s) * k + item.z
                if (wy > 0.65f && (hypot(wx, wz) < 5.2f || (wz in -4.2f..(VIEWER_Z + 0.2f) && abs(wx) < 3.5f))) return false
                val dx = wx - VIEWER_X; val dy = wy - VIEWER_Y; val dz = wz - VIEWER_Z
                val d = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-4f)
                if ((dx * sunRay[0] + dy * sunRay[1] + dz * sunRay[2]) / d > cosLim) return false
            }
            return true
        }
        return mesh.pieces.all { ok(it.mesh.positions) } && mesh.foliage.all { ok(it.positions) } && mesh.sheets.all { ok(it.positions) }
    }

    private fun cloudBaseY(kind: WorldKind, x: Float, z: Float, scale: Float, seed: Long): Float {
        val deck = cloudDeckY(x, z, seed)
        return when {
            kind in BUILDINGS -> (deck + 0.55f).coerceIn(-1.25f, 0.35f)
            kind in TREES -> (deck + 0.15f).coerceIn(-1.95f, -0.10f)
            kind == WorldKind.MOUNTAIN -> deck - 1.65f
            kind in ROCKS -> (deck + 0.05f - 0.10f * scale).coerceIn(-2.15f, 0.10f)
            else -> (deck + 0.12f).coerceIn(-1.95f, 0.10f)
        }
    }

    private fun planAdjustedItems(world: WorldLayout, seed: Long, sunRay: FloatArray): IdentityHashMap<WorldItem, WorldItem> {
        val map = IdentityHashMap<WorldItem, WorldItem>(world.items.size * 2)
        val grounded = ArrayList<WorldItem>()
        val away = if (atan2(sunRay[0], -sunRay[2]) >= 0f) -1f else 1f

        val hasScenery = world.items.firstOrNull()?.drawnScenery == true
        for (raw in world.items) {
            if (raw.drawnScenery || hasScenery && raw.nearAnswer != null) { map[raw] = raw; continue }
            if (WorldKit.moves(raw.kind)) { map[raw] = raw; continue }
            val dx0 = raw.x - VIEWER_X; val dz0 = raw.z - VIEWER_Z; val dV0 = hypot(dx0, dz0)
            val baseA = if (dV0 > 0.2f) atan2(dz0, dx0) else -PI.toFloat() * 0.5f + away * 0.9f

            // Low things behind the viewer, and small ones anywhere, sit on the mossy summit rim: a crag of their own
            // would be far broader than they are and stand there as a bare stump. Tiny pebbles tuck onto the side rim.
            val small = raw.kind.reach * raw.scale < CRAG_LEAST_REACH
            if (!raw.kind.airborne && raw.kind !in TREES && raw.kind !in BUILDINGS && raw.kind !in ROCKS &&
                raw.kind != WorldKind.MOUNTAIN && (small || raw.z > VIEWER_Z + 0.5f)
            ) {
                val behind = raw.z > VIEWER_Z + 0.5f
                val side = if (dx0 >= 0f) 1f else -1f
                fun rim(a: Float): WorldItem {
                    val r = summitRimRadius(a, seed) * 0.86f
                    val nx = VIEWER_X + cos(a) * r; val nz = VIEWER_Z + sin(a) * r
                    return raw.copy(x = nx, y = summitHeight(nx, nz, seed), z = nz)
                }
                // Out of the way ahead and clear of the sun: at its own side as far forward as it may, else behind.
                map[raw] = if (behind) rim(baseA) else {
                    val mesh = WorldKit.build(raw.kind, 0, 1)
                    val off = abs(atan2(dx0, -dz0))
                    floatArrayOf(off.coerceAtLeast(0.9f), 1.3f, 1.7f, 2.1f, 2.5f)
                        .map { rim(-PI.toFloat() * 0.5f + side * it) }
                        .firstOrNull { meshClearsSunAndMiddle(mesh, it, sunRay) }
                        ?: rim(PI.toFloat() * 0.5f - side * 0.5f)
                }
                continue
            }
            if (raw.kind in ROCKS && raw.scale < 0.65f && dV0 < 14f) {
                val a = if (abs(atan2(dx0, -dz0)) < 0.62f) -PI.toFloat() * 0.5f + away * 1.05f else baseA
                val r = summitRimRadius(a, seed) * 0.94f
                val nx = VIEWER_X + cos(a) * r; val nz = VIEWER_Z + sin(a) * r
                val adj = raw.copy(x = nx, y = summitHeight(nx, nz, seed) - 0.12f * raw.scale, z = nz)
                val env = envelope(adj)
                if (!hitsSunCylinder(adj.x, adj.z, env[0], env[1], env[2], sunRay) && !hitsMiddleCorridor(adj.x, adj.z, env[0], env[2])) {
                    map[raw] = adj; continue
                }
            }

            val isCloud = raw.kind == WorldKind.CLOUD
            val dist = if (isCloud) max(dV0, 22f) else max(dV0, 10.5f)
            fun cand(a: Float, d: Float): WorldItem {
                val nx = VIEWER_X + cos(a) * d; val nz = VIEWER_Z + sin(a) * d
                return raw.copy(x = nx, y = if (isCloud) raw.y else cloudBaseY(raw.kind, nx, nz, raw.scale, seed), z = nz)
            }
            fun clear(c: WorldItem, sep: Boolean): Boolean {
                val e = envelope(c)
                if (hasScenery && !isCloud && sceneryApproach(c.x, c.z, c.reach)) return false
                if (!isCloud && hypot(c.x, c.z) < WorldLayout.RING_OUTER) return false
                if (hitsSunCylinder(c.x, c.z, e[0], e[1], e[2], sunRay) || hitsMiddleCorridor(c.x, c.z, e[0], e[2])) return false
                return !(sep && !isCloud && raw.kind != WorldKind.MOUNTAIN && grounded.any { hypot(it.x - c.x, it.z - c.z) < 2.2f })
            }

            val init = cand(baseA, dist)
            var chosen = if (clear(init, false)) init else null
            if (chosen == null) {
                outer@ for (sep in booleanArrayOf(true, false)) {
                    for (step in 1..24) {
                        val delta = step * 7.5f * DEG
                        for (sign in floatArrayOf(away, -away)) {
                            val c = cand(baseA + sign * delta, dist)
                            if (clear(c, sep)) { chosen = c; break@outer }
                        }
                    }
                }
            }
            val finalItem = chosen ?: cand(baseA + PI.toFloat(), max(dist, 24f))
            map[raw] = finalItem
            if (!isCloud) grounded += finalItem
        }
        return map
    }

    fun build(world: WorldLayout, painter: Painter, palette: MoodPalette, seed: Long, cancel: CancelCheck): SkyResult? {
        if (!isActive(world.ground)) return null
        cancel.check()
        val dice = Dice(seed * 41L + 73L)
        val colors = CloudColors(palette, world.plan.lightDir)
        val sunRay = sunRayFromViewer(world.plan.lightDir)
        val adjusted = planAdjustedItems(world, seed, sunRay)
        val opaqueOut = Batches()
        val underOut = ArrayList<PaintedBatch>()

        buildCloudSeaDeck(colors, seed, cancel)?.let { underOut += it }
        val (bankMeshes, bankMist) = buildRollingBanks(world, adjusted, colors, sunRay, seed, dice, cancel)
        bankMeshes?.let { underOut += it }
        bankMist?.let { underOut += it }

        buildSummitPeak(colors, seed, opaqueOut, cancel)
        addSummitRocksAndPines(world, adjusted, painter, palette, seed, sunRay, dice, opaqueOut, cancel)
        addCloudIslets(world, adjusted, colors, seed, opaqueOut, cancel)

        val built = opaqueOut.build()
        return SkyResult(
            opaqueBatches = built.filter { !it.transparent },
            underBatches = underOut,
            overBatches = built.filter { it.transparent },
            mistDrift = buildMistDrift(colors),
            adjustedItems = adjusted,
        )
    }

    private fun buildCloudSeaDeck(c: CloudColors, seed: Long, cancel: CancelCheck): PaintedBatch? {
        val segU = 72; val segR = 28; val maxR = 108f
        val shift = (seed and 0xfffL) * 0.071f + 13.7f
        val verts = (segR + 1) * (segU + 1)
        val pos = FloatArray(verts * 3); val uvs = FloatArray(verts * 2)
        val col = FloatArray(verts * 4); val ink = FloatArray(verts * 4)
        var vi = 0
        for (ir in 0..segR) {
            if (ir % 6 == 0) cancel.check()
            val t = ir.toFloat() / segR
            val r = maxR * (0.24f * t + 0.76f * t * t)
            val outerFade = 1f - Painter.step(74f, maxR, r)
            val distMist = Painter.step(40f, 102f, r) * 0.52f
            for (iu in 0..segU) {
                val a = iu.toFloat() / segU * TURN
                val x = cos(a) * r; val z = sin(a) * r; val y = cloudDeckY(x, z, seed)
                pos[vi * 3] = x; pos[vi * 3 + 1] = y; pos[vi * 3 + 2] = z
                uvs[vi * 2] = x * 0.14f; uvs[vi * 2 + 1] = z * 0.14f

                val litSlope = ((y - cloudDeckY(x + c.sx * 1.4f, z + c.sz * 1.4f, seed)) * 1.45f + 0.50f).coerceIn(0f, 1f)
                val density = cloudBankField(x, z, shift)
                val bank = Painter.step(0.28f, 0.56f, density)
                val highCrest = Painter.step(0.50f, 0.76f, density * 0.64f + litSlope * 0.36f)
                val ridgeGap = Painter.step(0.28f, 0.72f, Noise.value(x * 0.11f + shift, 8.2f, z * 0.11f))
                val bankAlpha = Painter.mix(0.92f, 1f, bank) * outerFade
                val inkDark = ((1f - bank) * 0.44f + (1f - highCrest) * 0.14f) * (1f - distMist * 0.65f)
                for (k in 0..2) {
                    val vCol = Painter.mix(c.valleyDeep[k], c.valleyMid[k], ridgeGap)
                    val body = Painter.mix(c.shade[k], c.crest[k], Painter.step(0.30f, 0.74f, density * 0.52f + litSlope * 0.48f))
                    val mixed = Painter.mix(vCol, Painter.mix(body, c.warm[k], highCrest * 0.65f), bank)
                    col[vi * 4 + k] = Painter.linear(Painter.mix(mixed, c.paper[k], distMist))
                    ink[vi * 4 + k] = Painter.linear(Painter.mix(c.inkPaper[k] * 0.97f, Painter.INK[k], inkDark))
                }
                col[vi * 4 + 3] = bankAlpha; ink[vi * 4 + 3] = bankAlpha
                vi++
            }
        }
        val buf = BatchBuffer(PaintTexture.GRAIN, PaintLayer.MIDDLE, transparent = true, twoSided = true)
        val paint = Paint(col, ink)
        for (i in 0 until verts) buf.vertex(pos, i, uvs[i * 2], uvs[i * 2 + 1], paint)
        val stride = segU + 1
        for (ir in 0 until segR) for (iu in 0 until segU) {
            val a = ir * stride + iu; val b = a + 1; val p = a + stride; val d = p + 1
            buf.triangle(a, b, p); buf.triangle(b, d, p)
        }
        return buf.build()
    }

    private fun buildRollingBanks(
        world: WorldLayout, adjusted: IdentityHashMap<WorldItem, WorldItem>,
        c: CloudColors, sunRay: FloatArray, seed: Long, dice: Dice, cancel: CancelCheck,
    ): Pair<PaintedBatch?, PaintedBatch?> {
        val domes = BatchBuffer(PaintTexture.GRAIN, PaintLayer.MIDDLE, transparent = true, twoSided = true)
        val mist = BatchBuffer(PaintTexture.MIST, PaintLayer.MIDDLE, transparent = true, twoSided = true)

        fun addDome(cx: Float, cy: Float, cz: Float, rx: Float, ry: Float, rz: Float, yaw: Float, peakAlpha: Float) {
            val maxR = max(rx, rz) * 1.36f
            if (hitsSunCylinder(cx, cz, maxR, cy, cy + ry * 1.08f, sunRay) || hitsMiddleCorridor(cx, cz, maxR, cy + ry * 1.08f)) return
            val segU = 14; val segV = 4
            val cY = cos(yaw); val sY = sin(yaw)
            val haze = Painter.step(34f, 96f, hypot(cx - VIEWER_X, cz - VIEWER_Z)) * 0.50f
            val base = domes.vertexCount
            val pT = FloatArray(3); val cT = FloatArray(4); val iT = FloatArray(4); val one = Paint(cT, iT)
            pT[0] = cx; pT[1] = cy + ry; pT[2] = cz
            for (k in 0..2) { cT[k] = Painter.linear(Painter.mix(c.warm[k], c.paper[k], haze)); iT[k] = Painter.linear(Painter.mix(c.inkPaper[k], 1f, 0.28f)) }
            cT[3] = peakAlpha; iT[3] = peakAlpha
            val apex = domes.vertex(pT, 0, cx * 0.15f, cz * 0.15f, one)
            for (iv in 1..segV) {
                val v = iv.toFloat() / segV; val elev = (1f - v) * (PI.toFloat() * 0.5f)
                val sinR = cos(elev); val cosY = sin(elev); val aRing = peakAlpha * (1f - v).pow(1.4f)
                for (iu in 0 until segU) {
                    val u = iu.toFloat() / segU * TURN
                    val lobe = 1f + 0.22f * sin(u * 2f + cx * 0.3f) + 0.14f * cos(u * 3f - cz * 0.25f)
                    val lx = cos(u) * rx * sinR * lobe; val lz = sin(u) * rz * sinR * lobe
                    val wx = cx + lx * cY - lz * sY; val wz = cz + lx * sY + lz * cY; val wy = cy + ry * cosY * (0.84f + 0.16f * lobe)
                    pT[0] = wx; pT[1] = wy; pT[2] = wz
                    val lit = (((wx - cx) / max(rx, 0.1f) * c.sx + (wz - cz) / max(rz, 0.1f) * c.sz) * 0.42f + cosY * 0.68f + 0.18f).coerceIn(0f, 1f)
                    for (k in 0..2) {
                        val body = Painter.mix(c.shade[k], c.crest[k], Painter.step(0.18f, 0.82f, lit))
                        cT[k] = Painter.linear(Painter.mix(Painter.mix(body, c.warm[k], (lit * cosY).coerceIn(0f, 1f) * 0.55f), c.paper[k], haze))
                        iT[k] = Painter.linear(Painter.mix(c.inkPaper[k] * 0.98f, Painter.INK[k], (1f - lit) * 0.26f))
                    }
                    cT[3] = aRing; iT[3] = aRing
                    domes.vertex(pT, 0, wx * 0.14f, wz * 0.14f, one)
                }
            }
            for (iu in 0 until segU) {
                val next = (iu + 1) % segU
                domes.triangle(apex, base + 1 + next, base + 1 + iu)
                for (iv in 1 until segV) {
                    val r0 = base + 1 + (iv - 1) * segU; val r1 = r0 + segU
                    domes.triangle(r0 + iu, r0 + next, r1 + next); domes.triangle(r0 + iu, r1 + next, r1 + iu)
                }
            }
        }

        fun addWisp(cx: Float, cy: Float, cz: Float, w: Float, h: Float, alpha: Float, warmMix: Float) {
            val hh = h * 0.5f
            if (hitsSunCylinder(cx, cz, w * 0.52f, cy - hh, cy + hh, sunRay) || hitsMiddleCorridor(cx, cz, w * 0.52f, cy + hh)) return
            val dx = VIEWER_X - cx; val dz = VIEWER_Z - cz; val dist = hypot(dx, dz).coerceAtLeast(1e-4f)
            val tx = -dz / dist * (w * 0.5f); val tz = dx / dist * (w * 0.5f)
            val haze = Painter.step(26f, 92f, dist) * 0.55f
            val pos = floatArrayOf(cx - tx, cy - hh, cz - tz, cx + tx, cy - hh, cz + tz, cx + tx, cy + hh, cz + tz, cx - tx, cy + hh, cz - tz)
            val col = FloatArray(16); val ink = FloatArray(16)
            for (v in 0..3) {
                val topV = v >= 2
                for (k in 0..2) {
                    val tint = if (topV) Painter.mix(c.crest[k], c.warm[k], warmMix) else Painter.mix(c.shade[k], c.crest[k], 0.26f)
                    col[v * 4 + k] = Painter.linear(Painter.mix(tint, c.paper[k], haze))
                    ink[v * 4 + k] = Painter.linear(Painter.mix(c.inkPaper[k], if (topV) 1f else Painter.INK[k], if (topV) 0.42f else 0.14f))
                }
                col[v * 4 + 3] = alpha; ink[v * 4 + 3] = alpha
            }
            mist.addPlain(pos, floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f), intArrayOf(0, 1, 2, 0, 2, 3), Paint(col, ink))
        }

        for ((ri, rad) in floatArrayOf(38f, 58f).withIndex()) for (n in 0 until 12) {
            val a = (n + dice.range(-0.22f, 0.22f)) * TURN / 12 + ri * 0.4f
            val cx = cos(a) * rad; val cz = sin(a) * rad
            val tall = if (ri == 0) dice.range(2.2f, 3.2f) else dice.range(2.8f, 4.0f)
            addWisp(cx, cloudDeckY(cx, cz, seed) + tall * 0.35f, cz, tall * dice.range(4.2f, 5.6f), tall, 0.62f, 0.50f)
        }

        val tiers = listOf(Triple(10, 7.2f..18.5f, 0.95f..1.55f), Triple(12, 19.5f..39f, 1.50f..2.45f), Triple(9, 41f..68f, 2.0f..3.1f))
        val startA = dice.range(0f, TURN)
        for ((ti, tier) in tiers.withIndex()) {
            cancel.check()
            val (count, rRange, hRange) = tier
            for (n in 0 until count) {
                val a = startA + (n + dice.range(-0.22f, 0.22f)) * TURN / count + ti * 0.55f
                val r = dice.range(rRange.start, rRange.endInclusive)
                val cx = cos(a) * r; val cz = sin(a) * r
                if (hypot(cx - VIEWER_X, cz - VIEWER_Z) < 4.8f) continue
                val ry = dice.range(hRange.start, hRange.endInclusive)
                val rx = ry * dice.range(3.6f, 5.2f); val rz = ry * dice.range(2.2f, 3.4f)
                val baseY = cloudDeckY(cx, cz, seed) - ry * 0.28f
                addDome(cx, baseY, cz, rx, ry, rz, a + PI.toFloat() * 0.5f + dice.range(-0.30f, 0.30f), if (ti == 0) 0.90f else 0.94f)
                addWisp(cx, baseY + ry * 0.48f, cz, rx * 2f, ry * 1.8f, 0.68f, 0.58f)
                if (ti <= 1) addWisp(cx + dice.range(-rx * 0.45f, rx * 0.45f), baseY + ry * 0.26f, cz + dice.range(-rz * 0.35f, rz * 0.35f), rx * 1.7f, ry * 1.45f, 0.54f, 0.22f)
            }
        }

        for (raw in world.items) {
            if (raw.kind.airborne) continue
            val item = adjusted[raw] ?: raw
            val dV = hypot(item.x - VIEWER_X, item.z - VIEWER_Z)
            if (dV < 5.0f) continue
            val deckY = cloudDeckY(item.x, item.z, seed)
            val wrapY = if (item.kind == WorldKind.MOUNTAIN) deckY + 1.2f else deckY + 0.15f
            val span = (when {
                item.kind == WorldKind.MOUNTAIN -> item.scale * 1.4f
                item.kind in BUILDINGS -> 9.0f * item.scale
                item.kind in TREES -> 6.2f * item.scale
                else -> 4.6f * item.scale
            }).coerceIn(4.4f, 20f)
            val tall = (span * 0.24f).coerceIn(1.2f, 3.8f)
            val pull = min(1.3f, span * 0.16f) / dV.coerceAtLeast(1f)
            val fx = (VIEWER_X - item.x) * pull; val fz = (VIEWER_Z - item.z) * pull
            addWisp(item.x + fx, wrapY, item.z + fz, span, tall, 0.70f, 0.52f)
            addWisp(item.x - fx * 0.7f, wrapY + tall * 0.12f, item.z - fz * 0.7f, span * 1.2f, tall * 1.1f, 0.54f, 0.25f)
        }

        for ((ri, row) in listOf(Triple(7.8f, 6, 1.55f), Triple(14.5f, 7, 2.15f), Triple(24f, 8, 2.8f)).withIndex()) {
            val (dist, count, tall) = row
            for (n in 0 until count) {
                val a = (n + 0.5f + (ri % 2) * 0.45f) * TURN / count + dice.range(-0.18f, 0.18f)
                val r = dist * dice.range(0.88f, 1.14f)
                val cx = VIEWER_X + cos(a) * r; val cz = VIEWER_Z + sin(a) * r
                addWisp(cx, cloudDeckY(cx, cz, seed) + tall * dice.range(0.15f, 0.38f), cz, tall * dice.range(3.6f, 5f), tall, if (ri == 0) 0.66f else 0.72f, 0.60f)
            }
        }
        for (n in 0 until 10) {
            val a = n * TURN / 10 + dice.range(-0.18f, 0.18f)
            val r = summitRimRadius(a, seed) + dice.range(2.4f, 4.0f)
            val cx = VIEWER_X + cos(a) * r; val cz = VIEWER_Z + sin(a) * r
            addWisp(cx, cloudDeckY(cx, cz, seed) + dice.range(0.10f, 0.55f), cz, dice.range(6.0f, 9.4f), dice.range(1.5f, 2.3f), 0.74f, 0.54f)
        }
        return domes.build() to mist.build()
    }

    /** Shared radial peak/crag builder used for both the viewer's mountain summit and cloud-sea crag islets. */
    private fun addRadialPeak(
        buf: BatchBuffer, segU: Int, segR: Int, c: CloudColors, depthRefY: Float, shift: Float,
        center: FloatArray,
        sampleRing: (ir: Int, iu: Int, out: FloatArray) -> Unit,
    ) {
        val verts = 1 + segR * segU
        val pos = FloatArray(verts * 3); val uv = FloatArray(verts * 2)
        val col = FloatArray(verts * 4); val ink = FloatArray(verts * 4)
        fun shade(idx: Int, x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, cliff: Float, rimFrac: Float) {
            val ndl = (nx * c.lx + ny * c.ly + nz * c.lz).coerceIn(0f, 1f)
            val light = 0.62f + 0.44f * ndl
            val mossMix = Painter.step(0.20f, 0.82f, Noise.value(x * 0.65f + shift, 2.3f, z * 0.65f) * 0.55f + Noise.value(x * 1.9f - shift, 5.1f, z * 1.9f) * 0.25f + ndl * 0.20f)
            val rimStone = Painter.step(0.76f, 1.02f, rimFrac) * (1f - Painter.step(1.06f, 1.45f, rimFrac))
            val strata = Noise.value(x * 0.9f, y * 1.4f + shift, z * 0.9f)
            val depthT = Painter.step(depthRefY - 0.3f, depthRefY - 4.6f, y)
            val footMist = Painter.step(depthRefY - 2.2f, depthRefY - 5.8f, y) * 0.55f
            val inkDark = (0.18f + 0.34f * cliff + 0.22f * (1f - ndl)) * (1f - footMist * 0.7f)
            for (k in 0..2) {
                val moss = Painter.mix(MALACHITE_DEEP[k], MOSS_SUN[k], mossMix)
                val stone = Painter.mix(CLIFF_STONE[k], OCHRE[k], strata)
                val cl = Painter.mix(Painter.mix(MALACHITE[k], AZURITE[k], depthT), AZURITE_DEEP[k], depthT * 0.55f)
                val base = Painter.mix(Painter.mix(moss, stone, rimStone * 0.58f), Painter.mix(cl, stone, 0.22f * (1f - depthT)), cliff)
                col[idx * 4 + k] = Painter.linear(Painter.mix((base * c.tone[k] * light).coerceIn(0f, 1f), c.paper[k], footMist))
                ink[idx * 4 + k] = Painter.linear(Painter.mix(c.inkPaper[k] * 0.96f, Painter.INK[k], inkDark))
            }
            col[idx * 4 + 3] = 1f; ink[idx * 4 + 3] = 1f
        }

        pos[0] = center[0]; pos[1] = center[1]; pos[2] = center[2]
        uv[0] = center[0] * 0.35f; uv[1] = center[2] * 0.35f
        shade(0, center[0], center[1], center[2], center[3], center[4], center[5], 0f, 0f)
        val tmp = FloatArray(8)
        var vi = 1
        for (ir in 1..segR) for (iu in 0 until segU) {
            sampleRing(ir, iu, tmp)
            pos[vi * 3] = tmp[0]; pos[vi * 3 + 1] = tmp[1]; pos[vi * 3 + 2] = tmp[2]
            uv[vi * 2] = tmp[0] * 0.35f + tmp[1] * 0.18f; uv[vi * 2 + 1] = tmp[2] * 0.35f - tmp[1] * 0.18f
            shade(vi, tmp[0], tmp[1], tmp[2], tmp[3], tmp[4], tmp[5], tmp[6], tmp[7])
            vi++
        }
        val base = buf.vertexCount
        val paint = Paint(col, ink)
        for (i in 0 until verts) buf.vertex(pos, i, uv[i * 2], uv[i * 2 + 1], paint)
        for (iu in 0 until segU) {
            val next = (iu + 1) % segU
            buf.triangle(base, base + 1 + next, base + 1 + iu)
            for (ir in 1 until segR) {
                val r0 = base + 1 + (ir - 1) * segU; val r1 = r0 + segU
                buf.triangle(r0 + iu, r0 + next, r1 + next); buf.triangle(r0 + iu, r1 + next, r1 + iu)
            }
        }
    }

    private fun buildSummitPeak(c: CloudColors, seed: Long, out: Batches, cancel: CancelCheck) {
        val segU = 44; val segR = 14; val maxOut = 8.4f
        val shift = (seed and 0x7ffL) * 0.037f
        fun normal(x: Float, z: Float, outN: FloatArray, off: Int) {
            val eps = 0.20f
            val nx = -(summitHeight(x + eps, z, seed) - summitHeight(x - eps, z, seed))
            val nz = -(summitHeight(x, z + eps, seed) - summitHeight(x, z - eps, seed))
            val ny = 2f * eps
            val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
            outN[off] = nx / nl; outN[off + 1] = ny / nl; outN[off + 2] = nz / nl
        }
        val ctr = FloatArray(6)
        ctr[0] = VIEWER_X; ctr[1] = summitHeight(VIEWER_X, VIEWER_Z, seed); ctr[2] = VIEWER_Z
        normal(VIEWER_X, VIEWER_Z, ctr, 3)
        addRadialPeak(out.of(PaintTexture.GRAIN, PaintLayer.NEAR, clear = false, open = true), segU, segR, c, 0f, shift, ctr) { ir, iu, tmp ->
            if (iu == 0 && ir % 4 == 0) cancel.check()
            val t = ir.toFloat() / segR; val a = iu.toFloat() / segU * TURN
            val rim = summitRimRadius(a, seed)
            val r = if (t <= 0.56f) rim * (t / 0.56f) else rim + (maxOut - rim) * ((t - 0.56f) / 0.44f)
            val x = VIEWER_X + cos(a) * r; val z = VIEWER_Z + sin(a) * r
            tmp[0] = x; tmp[1] = summitHeight(x, z, seed); tmp[2] = z
            normal(x, z, tmp, 3)
            val rf = r / rim
            tmp[6] = Painter.step(0.90f, 1.15f, rf); tmp[7] = rf
        }
    }

    private fun addSummitRocksAndPines(
        world: WorldLayout, adjusted: IdentityHashMap<WorldItem, WorldItem>,
        painter: Painter, palette: MoodPalette, seed: Long, sunRay: FloatArray, dice: Dice, out: Batches, cancel: CancelCheck,
    ) {
        val sunAzDeg = atan2(sunRay[0], -sunRay[2]) / DEG
        val heavySign = if (sunAzDeg <= 0f) 1f else -1f
        val rockSpecs = listOf(Triple(-42f, 0.96f, 0.50f), Triple(-60f, 0.98f, 0.38f), Triple(34f, 0.98f, 0.42f), Triple(50f, 0.94f, 0.52f), Triple(-135f, 0.96f, 0.56f))
        for ((idx, spec) in rockSpecs.withIndex()) {
            cancel.check()
            val a = (-90f + spec.first + dice.range(-3f, 3f)) * DEG
            val r = summitRimRadius(a, seed) * spec.second
            val x = VIEWER_X + cos(a) * r; val z = VIEWER_Z + sin(a) * r
            val sc = spec.third * dice.range(0.92f, 1.08f)
            val item = WorldItem(WorldKind.ROCK, x, summitHeight(x, z, seed) - 0.16f * sc, z, dice.range(0f, TURN), sc)
            val v = idx % WorldKit.variants(WorldKind.ROCK)
            val mesh = WorldKit.build(WorldKind.ROCK, v, 1)
            if (meshClearsSunAndMiddle(mesh, item, sunRay)) Placer(Placed(item, v, r), painter, palette, out).add(mesh)
        }

        val primary = floatArrayOf(52f, 60f, 68f, 76f, 86f, 96f).map { heavySign * it }
        val sunStart = max(abs(sunAzDeg) + 34f, 62f)
        val sunSide = floatArrayOf(sunStart, sunStart + 10f, sunStart + 20f, sunStart + 32f, 108f, 122f).map { -heavySign * it }
        val placed = world.items.map { adjusted[it] ?: it }
        for ((idx, plan) in listOf(Triple(primary, 1.05f, 0.46f), Triple(sunSide, 1.12f, 0.38f)).withIndex()) {
            cancel.check()
            val (cands, rimMul, baseSc) = plan
            val v = idx % WorldKit.variants(WorldKind.PINE)
            val mesh = WorldKit.build(WorldKind.PINE, v, 1)
            val sc = baseSc * dice.range(0.94f, 1.05f)
            for (bearing in cands) {
                val a = (-90f + bearing + dice.range(-2f, 2f)) * DEG
                val r = summitRimRadius(a, seed) * rimMul
                val x = VIEWER_X + cos(a) * r; val z = VIEWER_Z + sin(a) * r
                if (placed.any { !it.kind.airborne && hypot(it.x - x, it.z - z) < 2.2f }) continue
                val gy = summitHeight(x, z, seed)
                val yaw = if (bearing < 0f) 0.55f else -2.55f
                val item = WorldItem(WorldKind.PINE, x, gy - 0.34f, z, yaw, sc)
                if (!meshClearsSunAndMiddle(mesh, item, sunRay)) continue
                Placer(Placed(item, v, r), painter, palette, out).add(mesh)
                val rv = (idx + 1) % WorldKit.variants(WorldKind.ROCK)
                val rootRock = WorldItem(WorldKind.ROCK, x, gy - 0.24f, z, yaw + 1.1f, 0.46f)
                val rockMesh = WorldKit.build(WorldKind.ROCK, rv, 2)
                if (meshClearsSunAndMiddle(rockMesh, rootRock, sunRay)) Placer(Placed(rootRock, rv, r), painter, palette, out).add(rockMesh)
                break
            }
        }
    }

    /** Adds an opaque shan-shui rock crag under every building, tree, rock, and grounded prop in the clouds. */
    private fun addCloudIslets(
        world: WorldLayout, adjusted: IdentityHashMap<WorldItem, WorldItem>,
        c: CloudColors, seed: Long, out: Batches, cancel: CancelCheck,
    ) {
        val segU = 12; val segR = 4
        val ringFracs = floatArrayOf(0.55f, 0.96f, 1.35f, 1.75f)
        val ringCliffs = floatArrayOf(0f, 0.35f, 1f, 1f)
        for ((idx, raw) in world.items.withIndex()) {
            // What floats on its own, as a sky lantern does, has nothing to stand on.
            if (raw.kind.airborne || WorldKit.moves(raw.kind) || raw.kind == WorldKind.MOUNTAIN) continue
            if (raw.drawnScenery && raw.reach < CRAG_LEAST_REACH && raw.kind !in TREES && raw.kind !in BUILDINGS && raw.kind !in ROCKS) continue
            val item = adjusted[raw] ?: raw
            val dV = hypot(item.x - VIEWER_X, item.z - VIEWER_Z)
            if (dV < summitRimRadius(atan2(item.z - VIEWER_Z, item.x - VIEWER_X), seed) * 1.05f) continue
            cancel.check()
            val topY = when {
                item.kind in BUILDINGS -> item.y + 0.05f
                item.kind in TREES -> item.y + 0.14f * item.scale.coerceIn(0.6f, 1.4f)
                item.kind in ROCKS -> item.y + 0.12f
                else -> item.y + 0.06f
            }
            val capR = when {
                item.kind in BUILDINGS -> max(2.20f, item.core * 1.15f)
                item.kind in TREES -> max(1.20f, item.core * 0.88f)
                item.kind in ROCKS -> max(1.00f, item.core * 0.85f)
                else -> max(0.85f, item.core * 0.95f)
            }
            val botY = min(cloudDeckY(item.x, item.z, seed) - 2.6f, topY - 3.6f)
            val shift = ((seed + idx * 131L) and 0x7ffL) * 0.037f
            val rRadii = floatArrayOf(capR * 0.65f, capR * 1.05f, capR * 1.58f + 0.55f, capR * 2.15f + 1.35f)
            val rYs = floatArrayOf(topY, topY - 0.14f, Painter.mix(topY, botY, 0.52f), botY)
            val layer = if (dV < 17f) PaintLayer.NEAR else PaintLayer.MIDDLE
            val buf = out.of(PaintTexture.GRAIN, layer, clear = false, open = true)
            addRadialPeak(buf, segU, segR, c, topY, shift, floatArrayOf(item.x, topY, item.z, 0f, 1f, 0f)) { ir, iu, tmp ->
                val ri = ir - 1; val u = iu.toFloat() / segU * TURN
                val lobe = 1f + (if (ri == 0) 0.08f else 0.18f) * sin(u * 3f + shift) + 0.10f * cos(u * 5f - shift * 1.3f)
                val r = rRadii[ri] * lobe
                val yJ = if (ri == 0) 0.02f * sin(u * 2f + shift) else if (ri == 1) -0.06f * cos(u * 4f + shift) else 0.25f * sin(u * 3f - shift)
                val cl = ringCliffs[ri]
                val nx = cos(u) * (0.25f + 0.65f * cl); val ny = 0.96f - 0.60f * cl; val nz = sin(u) * (0.25f + 0.65f * cl)
                val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                tmp[0] = item.x + cos(u) * r; tmp[1] = if (ri == segR - 1) botY else (rYs[ri] + yJ).coerceAtMost(topY + 0.04f); tmp[2] = item.z + sin(u) * r
                tmp[3] = nx / nl; tmp[4] = ny / nl; tmp[5] = nz / nl; tmp[6] = cl; tmp[7] = ringFracs[ri]
            }
        }
    }

    private fun buildMistDrift(c: CloudColors): PetalFall {
        fun rgbHex(v: FloatArray) = (0..2).fold(0) { acc, k -> (acc shl 8) or (v[k].coerceIn(0f, 1f) * 255f + 0.5f).toInt() }
        val pale = FloatArray(3) { Painter.mix(c.paper[it], 1f, 0.82f) * c.tone[it] }
        val cool = FloatArray(3) { Painter.mix(c.top[it], c.paper[it], 0.58f) * c.tone[it] }
        val hw = 0.90f; val hh = 0.14f
        val ip = c.inkPaper
        val batch = PaintedBatch(
            texture = PaintTexture.GRAIN, layer = PaintLayer.NEAR,
            positions = floatArrayOf(-hw, 0f, 0f, 0f, hh, 0f, hw, 0f, 0f, 0f, -hh, 0f),
            uvs = floatArrayOf(0f, 0.5f, 0.5f, 1f, 1f, 0.5f, 0.5f, 0f),
            colors = floatArrayOf(1f, 1f, 1f, 0.04f, 1f, 1f, 1f, 0.36f, 1f, 1f, 1f, 0.04f, 1f, 1f, 1f, 0.24f),
            inkColors = floatArrayOf(ip[0], ip[1], ip[2], 0.04f, ip[0], ip[1], ip[2], 0.28f, ip[0], ip[1], ip[2], 0.04f, ip[0], ip[1], ip[2], 0.20f),
            indices = intArrayOf(0, 1, 2, 0, 2, 3), transparent = true, twoSided = true,
        )
        return PetalFall(batch, intArrayOf(rgbHex(pale), rgbHex(cool)), 0f, -0.92f, -1.5f, 18f, 1.4f, 14f)
    }
}
