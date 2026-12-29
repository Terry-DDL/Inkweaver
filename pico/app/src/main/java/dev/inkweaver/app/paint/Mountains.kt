package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.form.WorldKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** The immutable drawn mountain meshes shared by layout and painting for one build. */
internal class MountainMeshes {
    private data class Key(val variant: Int, val seed: Long, val level: Int, val habitat: WorldHabitat, val waterfall: Boolean)
    private val meshes = HashMap<Key, ItemMesh>()

    fun mesh(p: Placed, level: Int, habitat: WorldHabitat, waterfall: Boolean = p.item.waterfall): ItemMesh {
        val terrain = if (habitat == WorldHabitat.DESERT) WorldHabitat.DESERT else WorldHabitat.LAND
        return meshes.getOrPut(Key(p.variant, p.seed, level, terrain, waterfall)) {
            WorldKit.build(WorldKind.MOUNTAIN, p.variant, level, p.seed, terrain, drawn = true, waterfall = waterfall)
        }
    }
}

/**
 * Seeded real-rock Chinese landscape peaks (Zhangjiajie / Song *qinglü shanshui*):
 *
 * Four structural characters — fractured spire, stratified table massif, twin-peak saddle, and
 * overhanging leaning cliff — built from multi-scale clusters of slender jointed rock pillars,
 * deep narrow vertical clefts, localized uneven horizontal ledges, broken craggy crowns, and
 * leaning slabs. Vertices stay smooth within each cliff plane and split cleanly at real
 * geological breaks (vertical joint corners, deep clefts, localized ledge shelves, and broken
 * crowns) so the world's single low sun carves warm sunlit rock against cool shaded rock in
 * agreement with the sky. Painted in warm ochre mineral rock below with a luminous upper wash
 * of malachite and azurite, dark ink in the clefts, pale sunlit edges, moss on the ledges,
 * diagonal axe-cut (*fupi cun*) and slender hemp-fibre (*pima cun*) brush strokes, far-side
 * aerial bluing, and gentle foot mist.
 */
internal object Mountains {
    private const val TURN = 2f * PI.toFloat()

    enum class Character { NEEDLE, TABLE, SADDLE, LEANING_CLIFF }

    // Luminous Song mineral palette: warm golden-ochre sandstone below, pale light-catching edges,
    // deep cleft ink, rich ledge moss, and clear malachite & azurite wash on the upper heights.
    private val ROCK_OCHRE_WARM = Painter.rgb(0xd2a86e)
    private val ROCK_OCHRE_MID = Painter.rgb(0xa98252)
    private val ROCK_STONE_COOL = Painter.rgb(0x827b6d)
    private val ROCK_PALE_EDGE = Painter.rgb(0xf4e8cc)
    private val CLEFT_INK = Painter.rgb(0x16242f)
    private val CLEFT_UMBER = Painter.rgb(0x31261d)

    private val MALACHITE_DEEP = Painter.rgb(0x236650)
    private val MALACHITE = Painter.rgb(0x3e8f6c)
    private val AZURITE_DEEP = Painter.rgb(0x1b5280)
    private val AZURITE = Painter.rgb(0x2b6ea0)

    private val MOSS_DEEP = Painter.rgb(0x1a4227)
    private val MOSS_LEDGE = Painter.rgb(0x356d36)
    private val MOSS_WARM = Painter.rgb(0x5c8542)

    // Atmospheric veil for the far side of each peak and its dissolving foot.
    private val AIR_BLUE = Painter.rgb(0x8bb8d8)
    private val FOOT_MIST_TINT = Painter.rgb(0xd4ddd8)

    private const val STROKE_LIFT = 0.0040f

    // Harmonious mineral ink tones for cunfa brushwork (soft shadow-ink, never harsh scratches).
    private val INK_AXE_COOL = Painter.rgb(0x284d4f)
    private val INK_AXE_WARM = Painter.rgb(0x5c4a38)
    private val INK_HEMP_WARM = Painter.rgb(0x63523e)
    private val INK_HEMP_COOL = Painter.rgb(0x365856)
    private val WATER_CORE = Painter.rgb(0xf6f3e8)
    private val WATER_EDGE = Painter.rgb(0xb8dcd6)
    private val WATER_THREAD = Painter.rgb(0x487c8e)
    private val PINE_BARK = Painter.rgb(0x261d1a)
    private val PINE_LOW = floatArrayOf(0.06f, 0.24f, 0.22f)
    private val PINE_HIGH = floatArrayOf(0.18f, 0.48f, 0.36f)
    private val MIST_WHITE = floatArrayOf(1f, 1f, 1f)

    /** One vertical rock fracture cleft cutting steeply down a pillar. */
    private class Joint(
        val angle: Float,
        val drift: Float,
        val depth: Float,
        val halfWidth: Float,
        val startU: Float,
    )

    /** One localized asymmetric rock ledge jutting out on one flank of a pillar at elevation [u]. */
    private class Ledge(
        val u: Float,
        val stepOut: Float,
        val tilt: Float,
        val faceAngle: Float,
    )

    /** One ring level of a sculpted pillar, tracking localized ledge shelves. */
    private class RingDef(
        val u: Float,
        val baseTierR: Float,
        val ledgeCrease: Float,
        val ledgeLip: Float,
        val ledgeIdx: Int,
    )

    private class CragSpec(
        val character: Character,
        val ox: Float,
        val oz: Float,
        val height: Float,
        val radiusX: Float,
        val radiusZ: Float,
        val topRatio: Float,
        val ridgeLen: Float,
        val yaw: Float,
        val leanDir: Float,
        val leanAmt: Float,
        val saddleDip: Float,
        val crownTiltX: Float,
        val crownTiltZ: Float,
        val facets: Int,
        val facetSharpness: Float,
        val joints: List<Joint>,
        val ledges: List<Ledge>,
        val noiseSeed: Int,
        val farBias: Float = 0f,
    ) {
        var drawn = false
    }

    private class EvalPoint(
        val x: Float,
        val y: Float,
        val z: Float,
        val cleftVal: Float,
        val edgeVal: Float,
        val steepVal: Float,
        val ledgeCrease: Float,
        val ledgeLip: Float,
        val shelfWeight: Float,
        val creaseBreak: Boolean,
    )

    /** Cached exact ring/azimuth grid of one pillar so strokes & waterfalls hug its exact triangles. */
    private class Skin(
        val spec: CragSpec,
        val ringDefs: List<RingDef>,
        val sides: Int,
        val grid: Array<Array<EvalPoint>>,
    ) {
        val rings: Int get() = ringDefs.size - 1
    }

    fun build(b: ItemBuilder, variant: Int, seed: Long, drawn: Boolean = false, waterfall: Boolean = false) = with(b) {
        val mixSeed = seed * 6364136223846793005L + variant * 1442695040888963407L + 0x9e3779b9L
        val d = Dice(abs(mixSeed % 2_000_000_000L) + 17L)
        val character = Character.entries[Math.floorMod(variant, Character.entries.size)]
        val yaw = d.range(-0.42f, 0.42f)
        val sideSign = if ((Math.floorMod(seed + variant, 2L)) == 0L) 1f else -1f

        val crags = makeCrags(character, d, yaw, sideSign)
        if (drawn) crags.forEach { it.drawn = true }

        // Keep the three primary spanning pillars (P0, P1, P2) at every LOD including COARSEST (level 3)
        // so Composed.mountainWidth stays consistent across all LODs while level 3 stays well under 520 tris.
        val pillarCount = pick(crags.size, min(4, crags.size), min(3, crags.size), min(3, crags.size))
        val ringCounts = intArrayOf(
            pick(14, 10, 8, 6),
            pick(11, 9, 7, 5),
            pick(10, 8, 6, 5),
            pick(8, 7, 5, 4),
            pick(7, 6, 5, 4),
        )
        val sideCounts = intArrayOf(
            pick(16, 12, 10, 10),
            pick(14, 10, 8, 8),
            pick(12, 10, 8, 8),
            pick(12, 8, 8, 6),
            pick(10, 8, 6, 6),
        )

        val skins = List(pillarCount) { idx ->
            val spec = crags[idx]
            val rDefs = buildRingDefs(spec, ringCounts[idx.coerceAtMost(ringCounts.lastIndex)])
            val sides = sideCounts[idx.coerceAtMost(sideCounts.lastIndex)]
            val grid = Array(rDefs.size) { r ->
                Array(sides) { s -> evalCrag(spec, rDefs[r], s * TURN / sides) }
            }
            Skin(spec, rDefs, sides, grid)
        }

        // 1. Solid sculpted jointed rock pillars with selective geological creasing.
        solid(dark = -0.02f, line = pick(0.40f, 0.36f, 0.30f, 0f)) {
            for (skin in skins) buildSculptedCragMesh(skin, peakH = 1f)
        }

        // 2. Harmonious Chinese painter's cunfa strokes & ledge moss tufts hugging exact rock faces:
        //    - Diagonal axe-cut strokes (fupi cun) tucked under ledges and along vertical cleft flanks
        //    - Slender flowing hemp-fibre strokes (pima cun) along lower slopes and shoulders
        //    - Compact moss cushions perched along the localized horizontal ledge lips
        val cunfaBudget = pick(3, 2, 1, 0)
        if (cunfaBudget > 0) {
            solid(dark = 0.08f, line = 0f) {
                val sd = Dice(abs(mixSeed % 2_000_000_000L) + 193L)
                for ((idx, skin) in skins.withIndex()) {
                    val axeSheaves = when (idx) { 0 -> cunfaBudget * 3; 1 -> cunfaBudget * 2; 2 -> cunfaBudget * 2; else -> cunfaBudget }
                    val hempBundles = when (idx) { 0 -> cunfaBudget * 2; 1 -> cunfaBudget; 2 -> cunfaBudget * 2; else -> cunfaBudget }
                    addAxeCutSheaves(skin, axeSheaves, sd)
                    addHempFibreBundles(skin, hempBundles, sd)
                    if (cunfaBudget >= 2 && idx < 4) addLedgeMossTufts(skin, if (idx < 2) 5 else 3, sd)
                }
            }
        }

        if (drawn) {
            paintDrawn(b, crags, skins, waterfall, mixSeed, sideSign, d)
            return@with
        }

        // Non-drawn landscape mountain: optional waterfall, shoulder pine, and soft valley mist.
        val featureChoice = Math.floorMod(seed + variant * 3L, 5L).toInt()
        val hasWaterfall = level < 3 && (featureChoice == 1 || featureChoice == 3)
        val hasPine = level < 3 && (featureChoice == 0 || featureChoice == 2 || featureChoice == 4)

        if (hasWaterfall || hasPine) {
            val fol = FoliageBuilder()
            if (hasWaterfall) {
                addWaterfall(fol, b, skins[0], sideSign, d)
            }
            if (hasPine) {
                val host = skins.getOrNull(3) ?: skins.getOrNull(2) ?: skins[0]
                addShoulderPine(fol, b, host, sideSign, d)
            }
            foliage(fol)
        }

        addMistBank(b, d, sideSign, level)
    }

    /** The extra features of a drawn peak: optional waterfall and delicate foot/cleft mist. */
    private fun ItemBuilder.paintDrawn(
        b: ItemBuilder, crags: List<CragSpec>, skins: List<Skin>, waterfall: Boolean, mixSeed: Long,
        side: Float, d: Dice,
    ) {
        if (waterfall) {
            val fol = FoliageBuilder()
            addWaterfall(fol, b, skins[0], side, d)
            foliage(fol)
        }
        val mist = Dice(abs(mixSeed % 2_000_000_000L) + 41L)
        addFootMist(b, crags, mist, level)
        addWaistMist(b, crags, mist, side, level)
    }

    /** Follow the front of the tallest sandstone tower at the selected detail level. */
    fun desertWaterfall(mesh: ItemMesh, level: Int): ItemMesh {
        val rock = mesh.pieces.first().mesh
        val p = rock.positions
        val top = p.indices.step(3).maxBy { p[it + 1] }
        fun face(x: Float, y: Float): Float {
            var front = Float.NEGATIVE_INFINITY
            val triangles = rock.indices
            for (i in triangles.indices step 3) {
                val a = triangles[i] * 3
                val b = triangles[i + 1] * 3
                val c = triangles[i + 2] * 3
                val abX = p[b] - p[a]
                val abY = p[b + 1] - p[a + 1]
                val acX = p[c] - p[a]
                val acY = p[c + 1] - p[a + 1]
                val area = abX * acY - abY * acX
                if (abs(area) < 1e-8f) continue
                val u = ((x - p[a]) * acY - (y - p[a + 1]) * acX) / area
                val v = (abX * (y - p[a + 1]) - abY * (x - p[a])) / area
                if (u >= 0f && v >= 0f && u + v <= 1f) {
                    front = maxOf(front, p[a + 2] + u * (p[b + 2] - p[a + 2]) + v * (p[c + 2] - p[a + 2]))
                }
            }
            return front
        }
        val water = FoliageBuilder()
        val steps = 18 - 3 * level
        var left = -1
        var right = -1
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val y = p[top + 1] * Painter.mix(0.82f, 0.08f, t)
            val x = p[top]
            val width = Painter.mix(0.018f, 0.042f, t)
            val z = face(x, y)
            if (!z.isFinite()) {
                left = -1
                continue
            }
            val lz = face(x - width, y).takeIf { it.isFinite() } ?: z
            val rz = face(x + width, y).takeIf { it.isFinite() } ?: z
            val l = water.vertex(x - width, y, lz + STROKE_LIFT, WATER_EDGE, 0.14f)
            val r = water.vertex(x + width, y, rz + STROKE_LIFT, WATER_CORE, 0.04f)
            if (left >= 0) {
                water.triangle(left, right, r)
                water.triangle(left, r, l)
            }
            left = l
            right = r
        }
        val fall = water.build() ?: return mesh
        return ItemMesh(mesh.pieces, mesh.sheets, mesh.foliage + fall)
    }

    /**
     * Multi-scale rock massif matching the original peak's waist width and footprint across all LODs:
     * slender fractured main spire (P0), split rear companion column (P1), flanking guest pinnacle
     * (P2 — keeps the original waist span at every LOD), terraced lower shoulder (P3), and a smaller
     * leaning rock slab (P4).
     */
    private fun makeCrags(character: Character, d: Dice, yaw: Float, side: Float): List<CragSpec> {
        fun makeJoints(count: Int, deepBase: Float): List<Joint> = List(count) { i ->
            val a = i * TURN / count + d.range(-0.32f, 0.32f)
            Joint(
                angle = a,
                drift = d.range(-0.14f, 0.14f),
                depth = deepBase * d.range(0.80f, 1.25f),
                halfWidth = d.range(0.14f, 0.22f),
                startU = d.range(0.0f, 0.10f),
            )
        }

        // Localized uneven ledges facing alternating flanks around each pillar (never circular wedding-cake rings).
        fun makeLedges(count: Int, stepScale: Float): List<Ledge> {
            val us = FloatArray(count) { i ->
                val base = (i + 0.9f) / (count + 1.05f)
                (base + d.range(-0.07f, 0.07f)).coerceIn(0.16f, 0.78f)
            }
            us.sort()
            val startAng = d.range(0f, TURN)
            return List(count) { i ->
                Ledge(
                    u = us[i],
                    stepOut = stepScale * d.range(0.75f, 1.30f),
                    tilt = d.range(0.016f, 0.038f),
                    faceAngle = startAng + i * 2.25f + d.range(-0.45f, 0.45f),
                )
            }
        }

        fun seedInt() = (d.next() * 10000f).toInt() + 17

        return when (character) {
            Character.NEEDLE -> listOf(
                // P0: Soaring slender fractured spire (tallest, jagged broken crown, deep vertical clefts).
                CragSpec(
                    character = Character.NEEDLE,
                    ox = -side * d.range(0.10f, 0.16f), oz = d.range(0.02f, 0.10f),
                    height = 1.0f, radiusX = d.range(0.32f, 0.40f), radiusZ = d.range(0.28f, 0.34f),
                    topRatio = d.range(0.11f, 0.17f), ridgeLen = d.range(0.08f, 0.14f), yaw = yaw,
                    leanDir = side * d.range(0.15f, 0.65f), leanAmt = d.range(0.04f, 0.09f),
                    saddleDip = 0f, crownTiltX = d.range(-0.06f, 0.06f), crownTiltZ = d.range(-0.04f, 0.04f),
                    facets = 6, facetSharpness = 0.68f,
                    joints = makeJoints(3, 0.32f), ledges = makeLedges(3, 0.16f),
                    noiseSeed = seedInt(), farBias = 0f,
                ),
                // P1: Split twin pinnacle standing right behind/beside P0 across a narrow vertical chasm.
                CragSpec(
                    character = Character.NEEDLE,
                    ox = side * d.range(0.14f, 0.22f), oz = -d.range(0.10f, 0.20f),
                    height = d.range(0.76f, 0.88f), radiusX = d.range(0.24f, 0.30f), radiusZ = d.range(0.22f, 0.28f),
                    topRatio = d.range(0.10f, 0.16f), ridgeLen = d.range(0.06f, 0.10f), yaw = yaw + d.range(-0.4f, 0.4f),
                    leanDir = -side * d.range(0.2f, 0.7f), leanAmt = d.range(0.05f, 0.10f),
                    saddleDip = 0f, crownTiltX = d.range(-0.06f, 0.06f), crownTiltZ = d.range(-0.04f, 0.04f),
                    facets = 5, facetSharpness = 0.72f,
                    joints = makeJoints(3, 0.30f), ledges = makeLedges(2, 0.16f),
                    noiseSeed = seedInt(), farBias = 0.48f,
                ),
                // P2: Flanking guest pinnacle preserving the original waist width across all LODs.
                CragSpec(
                    character = Character.NEEDLE,
                    ox = side * d.range(0.38f, 0.48f), oz = d.range(0.06f, 0.16f),
                    height = d.range(0.60f, 0.72f), radiusX = d.range(0.26f, 0.32f), radiusZ = d.range(0.22f, 0.28f),
                    topRatio = d.range(0.16f, 0.24f), ridgeLen = d.range(0.07f, 0.12f), yaw = yaw - side * 0.35f,
                    leanDir = side * 0.35f, leanAmt = d.range(0.04f, 0.08f),
                    saddleDip = 0f, crownTiltX = d.range(-0.05f, 0.05f), crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 5, facetSharpness = 0.68f,
                    joints = makeJoints(2, 0.28f), ledges = makeLedges(2, 0.16f),
                    noiseSeed = seedInt(), farBias = 0.16f,
                ),
                // P3: Low terraced mossy shoulder buttress on the opposite flank.
                CragSpec(
                    character = Character.TABLE,
                    ox = -side * d.range(0.38f, 0.48f), oz = d.range(0.10f, 0.20f),
                    height = d.range(0.36f, 0.48f), radiusX = d.range(0.28f, 0.36f), radiusZ = d.range(0.22f, 0.30f),
                    topRatio = d.range(0.32f, 0.42f), ridgeLen = d.range(0.10f, 0.16f), yaw = yaw + side * 0.40f,
                    leanDir = 0f, leanAmt = 0.02f,
                    saddleDip = 0f, crownTiltX = d.range(-0.04f, 0.04f), crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 5, facetSharpness = 0.65f,
                    joints = makeJoints(2, 0.24f), ledges = makeLedges(2, 0.15f),
                    noiseSeed = seedInt(), farBias = 0.06f,
                ),
                // P4: Small dramatic leaning slab jutting from the far flank.
                CragSpec(
                    character = Character.LEANING_CLIFF,
                    ox = -side * d.range(0.20f, 0.30f), oz = -d.range(0.18f, 0.26f),
                    height = d.range(0.32f, 0.44f), radiusX = d.range(0.18f, 0.24f), radiusZ = d.range(0.15f, 0.20f),
                    topRatio = d.range(0.20f, 0.30f), ridgeLen = d.range(0.05f, 0.09f), yaw = yaw - side * 0.45f,
                    leanDir = if (side > 0f) PI.toFloat() - 0.35f else 0.35f, leanAmt = d.range(0.16f, 0.24f),
                    saddleDip = 0f, crownTiltX = side * 0.07f, crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 5, facetSharpness = 0.76f,
                    joints = makeJoints(2, 0.26f), ledges = makeLedges(1, 0.15f),
                    noiseSeed = seedInt(), farBias = 0.54f,
                ),
            )
            Character.TABLE -> listOf(
                // P0: Fractured stratified mesa tower with broken stepped caprock and deep vertical clefts.
                CragSpec(
                    character = Character.TABLE,
                    ox = -side * d.range(0.10f, 0.16f), oz = d.range(0.02f, 0.08f),
                    height = 1.0f, radiusX = d.range(0.42f, 0.52f), radiusZ = d.range(0.30f, 0.38f),
                    topRatio = d.range(0.36f, 0.48f), ridgeLen = d.range(0.20f, 0.28f), yaw = yaw,
                    leanDir = side * 0.2f, leanAmt = d.range(0.03f, 0.07f),
                    saddleDip = 0f, crownTiltX = d.range(-0.05f, 0.05f), crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 6, facetSharpness = 0.72f,
                    joints = makeJoints(4, 0.32f), ledges = makeLedges(3, 0.15f),
                    noiseSeed = seedInt(), farBias = 0f,
                ),
                // P1: Offset rear cliff tower across a deep shadowed chasm.
                CragSpec(
                    character = Character.TABLE,
                    ox = side * d.range(0.16f, 0.26f), oz = -d.range(0.14f, 0.22f),
                    height = d.range(0.76f, 0.88f), radiusX = d.range(0.30f, 0.38f), radiusZ = d.range(0.24f, 0.30f),
                    topRatio = d.range(0.30f, 0.42f), ridgeLen = d.range(0.14f, 0.20f), yaw = yaw + side * 0.20f,
                    leanDir = 0f, leanAmt = 0.03f,
                    saddleDip = 0f, crownTiltX = d.range(-0.05f, 0.05f), crownTiltZ = d.range(-0.04f, 0.04f),
                    facets = 6, facetSharpness = 0.70f,
                    joints = makeJoints(3, 0.28f), ledges = makeLedges(2, 0.16f),
                    noiseSeed = seedInt(), farBias = 0.50f,
                ),
                // P2: Slender sentinel spire standing off the mesa flank (preserves full waist span).
                CragSpec(
                    character = Character.NEEDLE,
                    ox = side * d.range(0.46f, 0.56f), oz = d.range(0.06f, 0.16f),
                    height = d.range(0.64f, 0.76f), radiusX = d.range(0.22f, 0.28f), radiusZ = d.range(0.20f, 0.26f),
                    topRatio = d.range(0.14f, 0.22f), ridgeLen = d.range(0.06f, 0.10f), yaw = yaw - side * 0.38f,
                    leanDir = side * 0.45f, leanAmt = d.range(0.06f, 0.12f),
                    saddleDip = 0f, crownTiltX = d.range(-0.06f, 0.06f), crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 5, facetSharpness = 0.74f,
                    joints = makeJoints(2, 0.28f), ledges = makeLedges(2, 0.16f),
                    noiseSeed = seedInt(), farBias = 0.18f,
                ),
                // P3: Low terraced mossy bench.
                CragSpec(
                    character = Character.TABLE,
                    ox = -side * d.range(0.42f, 0.52f), oz = d.range(0.12f, 0.20f),
                    height = d.range(0.38f, 0.50f), radiusX = d.range(0.26f, 0.34f), radiusZ = d.range(0.22f, 0.28f),
                    topRatio = d.range(0.36f, 0.48f), ridgeLen = d.range(0.12f, 0.18f), yaw = yaw + side * 0.35f,
                    leanDir = 0f, leanAmt = 0f,
                    saddleDip = 0f, crownTiltX = d.range(-0.03f, 0.03f), crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 5, facetSharpness = 0.66f,
                    joints = makeJoints(2, 0.22f), ledges = makeLedges(2, 0.15f),
                    noiseSeed = seedInt(), farBias = 0.08f,
                ),
                // P4: Small leaning buttress slab at the front corner.
                CragSpec(
                    character = Character.LEANING_CLIFF,
                    ox = side * d.range(0.14f, 0.22f), oz = d.range(0.18f, 0.26f),
                    height = d.range(0.26f, 0.36f), radiusX = d.range(0.18f, 0.24f), radiusZ = d.range(0.14f, 0.20f),
                    topRatio = d.range(0.22f, 0.32f), ridgeLen = d.range(0.05f, 0.08f), yaw = yaw + side * 0.55f,
                    leanDir = if (side > 0f) 0.25f else PI.toFloat() - 0.25f, leanAmt = d.range(0.14f, 0.22f),
                    saddleDip = 0f, crownTiltX = -side * 0.06f, crownTiltZ = 0.02f,
                    facets = 5, facetSharpness = 0.76f,
                    joints = makeJoints(2, 0.24f), ledges = makeLedges(1, 0.14f),
                    noiseSeed = seedInt(), farBias = 0f,
                ),
            )
            Character.SADDLE -> listOf(
                // P0: Master fractured crag pillar on one side of the twin-peak col.
                CragSpec(
                    character = Character.NEEDLE,
                    ox = -side * d.range(0.32f, 0.42f), oz = d.range(0.0f, 0.08f),
                    height = 1.0f, radiusX = d.range(0.32f, 0.40f), radiusZ = d.range(0.26f, 0.34f),
                    topRatio = d.range(0.14f, 0.22f), ridgeLen = d.range(0.14f, 0.20f), yaw = yaw,
                    leanDir = if (side > 0f) PI.toFloat() - 0.2f else 0.2f, leanAmt = d.range(0.06f, 0.11f),
                    saddleDip = 0f, crownTiltX = side * 0.06f, crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 6, facetSharpness = 0.68f,
                    joints = makeJoints(3, 0.30f), ledges = makeLedges(3, 0.15f),
                    noiseSeed = seedInt(), farBias = 0.04f,
                ),
                // P1: Companion peak pillar across the deep rocky saddle col.
                CragSpec(
                    character = Character.NEEDLE,
                    ox = side * d.range(0.34f, 0.44f), oz = -d.range(0.06f, 0.16f),
                    height = d.range(0.74f, 0.86f), radiusX = d.range(0.28f, 0.34f), radiusZ = d.range(0.24f, 0.30f),
                    topRatio = d.range(0.16f, 0.24f), ridgeLen = d.range(0.12f, 0.18f), yaw = yaw + side * 0.25f,
                    leanDir = if (side > 0f) 0.25f else PI.toFloat() - 0.25f, leanAmt = d.range(0.05f, 0.10f),
                    saddleDip = 0f, crownTiltX = -side * 0.06f, crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 6, facetSharpness = 0.70f,
                    joints = makeJoints(3, 0.28f), ledges = makeLedges(2, 0.16f),
                    noiseSeed = seedInt(), farBias = 0.44f,
                ),
                // P2: Deep terraced col bridge connecting the lower flanks.
                CragSpec(
                    character = Character.SADDLE,
                    ox = 0f, oz = d.range(0.02f, 0.10f),
                    height = d.range(0.46f, 0.56f), radiusX = d.range(0.40f, 0.48f), radiusZ = d.range(0.24f, 0.30f),
                    topRatio = d.range(0.36f, 0.46f), ridgeLen = d.range(0.24f, 0.32f), yaw = yaw,
                    leanDir = 0f, leanAmt = 0.02f,
                    saddleDip = d.range(0.24f, 0.36f), crownTiltX = 0f, crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 6, facetSharpness = 0.64f,
                    joints = makeJoints(3, 0.24f), ledges = makeLedges(2, 0.14f),
                    noiseSeed = seedInt(), farBias = 0.12f,
                ),
                // P3: Low flank crag.
                CragSpec(
                    character = Character.TABLE,
                    ox = side * d.range(0.42f, 0.52f), oz = d.range(0.14f, 0.24f),
                    height = d.range(0.34f, 0.44f), radiusX = d.range(0.24f, 0.30f), radiusZ = d.range(0.20f, 0.26f),
                    topRatio = d.range(0.32f, 0.42f), ridgeLen = d.range(0.08f, 0.14f), yaw = yaw + side * 0.48f,
                    leanDir = 0f, leanAmt = 0.03f,
                    saddleDip = 0f, crownTiltX = d.range(-0.04f, 0.04f), crownTiltZ = 0f,
                    facets = 5, facetSharpness = 0.68f,
                    joints = makeJoints(2, 0.24f), ledges = makeLedges(2, 0.14f),
                    noiseSeed = seedInt(), farBias = 0f,
                ),
                // P4: Small leaning spur behind the saddle.
                CragSpec(
                    character = Character.LEANING_CLIFF,
                    ox = -side * d.range(0.22f, 0.32f), oz = -d.range(0.18f, 0.26f),
                    height = d.range(0.32f, 0.42f), radiusX = d.range(0.18f, 0.24f), radiusZ = d.range(0.16f, 0.22f),
                    topRatio = d.range(0.20f, 0.30f), ridgeLen = d.range(0.06f, 0.10f), yaw = yaw - side * 0.42f,
                    leanDir = if (side > 0f) PI.toFloat() - 0.3f else 0.3f, leanAmt = d.range(0.16f, 0.24f),
                    saddleDip = 0f, crownTiltX = side * 0.06f, crownTiltZ = 0f,
                    facets = 5, facetSharpness = 0.74f,
                    joints = makeJoints(2, 0.26f), ledges = makeLedges(1, 0.14f),
                    noiseSeed = seedInt(), farBias = 0.52f,
                ),
            )
            Character.LEANING_CLIFF -> listOf(
                // P0: Dramatic overhanging cantilevered cliff spire.
                CragSpec(
                    character = Character.LEANING_CLIFF,
                    ox = -side * d.range(0.10f, 0.16f), oz = d.range(0.02f, 0.08f),
                    height = 1.0f, radiusX = d.range(0.34f, 0.42f), radiusZ = d.range(0.28f, 0.34f),
                    topRatio = d.range(0.20f, 0.30f), ridgeLen = d.range(0.14f, 0.22f), yaw = yaw,
                    leanDir = if (side > 0f) 0.12f else PI.toFloat() - 0.12f, leanAmt = d.range(0.28f, 0.38f),
                    saddleDip = 0f, crownTiltX = side * 0.07f, crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 6, facetSharpness = 0.72f,
                    joints = makeJoints(3, 0.32f), ledges = makeLedges(3, 0.15f),
                    noiseSeed = seedInt(), farBias = 0f,
                ),
                // P1: Split steep companion slab sheared off the back-side of the overhang.
                CragSpec(
                    character = Character.LEANING_CLIFF,
                    ox = -side * d.range(0.34f, 0.44f), oz = -d.range(0.12f, 0.20f),
                    height = d.range(0.68f, 0.80f), radiusX = d.range(0.24f, 0.32f), radiusZ = d.range(0.22f, 0.28f),
                    topRatio = d.range(0.18f, 0.28f), ridgeLen = d.range(0.10f, 0.14f), yaw = yaw - side * 0.25f,
                    leanDir = if (side > 0f) 0.20f else PI.toFloat() - 0.20f, leanAmt = d.range(0.16f, 0.24f),
                    saddleDip = 0f, crownTiltX = side * 0.06f, crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 5, facetSharpness = 0.74f,
                    joints = makeJoints(2, 0.28f), ledges = makeLedges(2, 0.16f),
                    noiseSeed = seedInt(), farBias = 0.48f,
                ),
                // P2: Counter-buttress spire anchoring the cliff mass (preserves full waist span).
                CragSpec(
                    character = Character.NEEDLE,
                    ox = side * d.range(0.36f, 0.46f), oz = d.range(0.08f, 0.18f),
                    height = d.range(0.56f, 0.68f), radiusX = d.range(0.24f, 0.30f), radiusZ = d.range(0.20f, 0.26f),
                    topRatio = d.range(0.16f, 0.24f), ridgeLen = d.range(0.07f, 0.12f), yaw = yaw + side * 0.38f,
                    leanDir = if (side > 0f) PI.toFloat() - 0.2f else 0.2f, leanAmt = d.range(0.06f, 0.12f),
                    saddleDip = 0f, crownTiltX = -side * 0.05f, crownTiltZ = 0f,
                    facets = 5, facetSharpness = 0.70f,
                    joints = makeJoints(2, 0.26f), ledges = makeLedges(2, 0.16f),
                    noiseSeed = seedInt(), farBias = 0.16f,
                ),
                // P3: Low terraced mossy bench.
                CragSpec(
                    character = Character.TABLE,
                    ox = -side * d.range(0.38f, 0.48f), oz = d.range(0.14f, 0.24f),
                    height = d.range(0.34f, 0.44f), radiusX = d.range(0.24f, 0.32f), radiusZ = d.range(0.20f, 0.26f),
                    topRatio = d.range(0.34f, 0.44f), ridgeLen = d.range(0.10f, 0.16f), yaw = yaw - side * 0.30f,
                    leanDir = 0f, leanAmt = 0.02f,
                    saddleDip = 0f, crownTiltX = 0f, crownTiltZ = 0f,
                    facets = 5, facetSharpness = 0.66f,
                    joints = makeJoints(2, 0.22f), ledges = makeLedges(1, 0.14f),
                    noiseSeed = seedInt(), farBias = 0.06f,
                ),
                // P4: Small tilted rock tooth behind the overhanging prow.
                CragSpec(
                    character = Character.LEANING_CLIFF,
                    ox = side * d.range(0.14f, 0.22f), oz = -d.range(0.16f, 0.24f),
                    height = d.range(0.28f, 0.38f), radiusX = d.range(0.16f, 0.22f), radiusZ = d.range(0.14f, 0.18f),
                    topRatio = d.range(0.18f, 0.28f), ridgeLen = d.range(0.05f, 0.08f), yaw = yaw + side * 0.45f,
                    leanDir = if (side > 0f) 0.15f else PI.toFloat() - 0.15f, leanAmt = d.range(0.16f, 0.24f),
                    saddleDip = 0f, crownTiltX = side * 0.05f, crownTiltZ = 0f,
                    facets = 5, facetSharpness = 0.76f,
                    joints = makeJoints(2, 0.24f), ledges = makeLedges(1, 0.14f),
                    noiseSeed = seedInt(), farBias = 0.48f,
                ),
            )
        }
    }

    /**
     * Non-uniform ring depths placing crisp paired rings at each localized ledge elevation so
     * rock shelves step out decisively on their chosen flanks without adding circular rings.
     */
    private fun buildRingDefs(spec: CragSpec, rings: Int): List<RingDef> {
        val total = max(4, rings)
        val uList = ArrayList<Float>(total + 1)
        val isCrease = BooleanArray(total + 1)
        val isLip = BooleanArray(total + 1)
        val ledgeIndex = IntArray(total + 1) { -1 }

        for (i in 0..total) {
            uList.add(if (i == 0) 0.0f else i.toFloat() / total)
        }

        val activeLedges = if (total >= 10) spec.ledges else if (total >= 7) spec.ledges.take(2) else spec.ledges.take(1)
        var lastUsed = 1
        for ((lIdx, ledge) in activeLedges.withIndex()) {
            val targetIdx = (ledge.u * total).toInt().coerceIn(lastUsed + 1, total - 3)
            if (targetIdx + 1 >= total - 1) continue
            uList[targetIdx] = ledge.u
            uList[targetIdx + 1] = (ledge.u + 0.025f).coerceAtMost(0.90f)
            isCrease[targetIdx] = true
            isLip[targetIdx + 1] = true
            ledgeIndex[targetIdx] = lIdx
            ledgeIndex[targetIdx + 1] = lIdx
            lastUsed = targetIdx + 1
        }
        for (i in 1 until total) {
            if (uList[i] <= uList[i - 1] + 0.008f) uList[i] = min(0.95f, uList[i - 1] + 0.012f)
        }
        uList[total] = 1.0f

        val steepDrop = (1f - spec.topRatio).coerceAtLeast(0.24f)
        return List(total + 1) { i ->
            val u = uList[i]
            // Slender concave taper from jagged crown to flared foot.
            val baseTierR = (spec.topRatio + steepDrop * (0.26f * u + 0.74f * u.pow(1.62f))).coerceIn(0.10f, 1.06f)
            RingDef(u, baseTierR, if (isCrease[i]) 1f else 0f, if (isLip[i]) 1f else 0f, ledgeIndex[i])
        }
    }

    private fun wrapAngle(a: Float): Float {
        var x = (a + PI.toFloat()) % TURN
        if (x < 0f) x += TURN
        return x - PI.toFloat()
    }

    /** Evaluates one 3D point on [spec] at [ring] and azimuth [theta] (CCW from above). */
    private fun evalCrag(spec: CragSpec, ring: RingDef, theta: Float): EvalPoint {
        val u = ring.u
        val ca = cos(theta)
        val sa = -sin(theta)
        val seed = spec.noiseSeed

        // Broken jagged rock crown (asymmetric fractured teeth & tilted caprock — never a smooth cone).
        val crownNoise = Noise.ridged(ca * 3.8f + 4.2f, sa * 2.3f + seed * 0.13f, seed, 3)
        val crownStep = if (ca > 0.22f) 0.06f else if (ca < -0.30f) -0.08f else 0.0f
        val saddleCut = if (spec.saddleDip > 0f) {
            spec.saddleDip * (1f - min(1f, abs(ca) / 0.65f)).pow(1.35f)
        } else 0f
        val crownTilt = (ca * spec.crownTiltX + sa * spec.crownTiltZ) * (1f - u).pow(1.4f)
        val crownVar = (0.93f + 0.18f * (crownNoise - 0.5f) + crownStep - saddleCut).coerceIn(0.54f, 1.07f)

        // Angular polygonal rock faces with crisp vertical ridge corners.
        val sector = TURN / spec.facets
        val shifted = theta + (seed % 31) * 0.19f
        val localA = wrapAngle(shifted - floor((shifted + sector * 0.5f) / sector) * sector)
        val polyR = (1f / max(0.74f, cos(localA))).coerceAtMost(1.20f)
        val faceted = Painter.mix(1f, polyR, spec.facetSharpness)
        val cornerFrac = abs(localA) / (sector * 0.5f)
        val cornerVal = Painter.step(0.56f, 0.96f, cornerFrac)

        // Localized asymmetric rock ledges: each ledge steps outward strongly on its chosen flank
        // and tapers gently away around the back, breaking up any circular wedding-cake rings.
        var accLedgeOut = 0f
        var ledgeDipY = 0f
        var shelfWeightHere = 0f
        for ((lIdx, l) in spec.ledges.withIndex()) {
            val flank = Painter.step(-0.40f, 0.45f, cos(theta - l.faceAngle))
            val localStep = l.stepOut * (0.14f + 0.86f * flank)
            val below = Painter.step(l.u - 0.004f, l.u + 0.022f, u)
            accLedgeOut += below * localStep * 0.58f
            val nearL = Painter.step(0.12f, 0.0f, abs(u - l.u))
            ledgeDipY += nearL * l.tilt * (ca * cos(l.faceAngle) + sa * sin(l.faceAngle)) * spec.height
            if (lIdx == ring.ledgeIdx) shelfWeightHere = flank
        }

        // Deep narrow vertical joint clefts carving inward along the pillar walls.
        var cleftVal = 0f
        var cleftCut = 0f
        val cleftEnv = Painter.step(0.0f, 0.07f, u) * Painter.step(1.0f, 0.80f, u)
        for (joint in spec.joints) {
            if (u < joint.startU) continue
            val jEnv = Painter.step(joint.startU, joint.startU + 0.07f, u) * cleftEnv
            val aCenter = joint.angle + joint.drift * u
            val da = abs(wrapAngle(theta - aCenter))
            if (da < joint.halfWidth) {
                val v = 1f - da / joint.halfWidth
                val notch = v.pow(1.15f) * jEnv
                cleftVal = max(cleftVal, notch)
                cleftCut = max(cleftCut, notch * joint.depth)
            }
        }

        // Organic angular crag modulation + localized ledge step-outs + compact grounded apron.
        val rockNoise = Noise.ridged(ca * 2.6f + u * 1.8f + seed * 0.17f, sa * 2.6f - u * 1.3f, seed + 41, 2)
        val apron = 1f + 0.14f * Painter.step(0.84f, 1.0f, u)
        val tierR = (ring.baseTierR + accLedgeOut).coerceIn(0.10f, 1.14f)
        val radialMod = (faceted * (0.87f + 0.22f * rockNoise) - cleftCut).coerceAtLeast(0.32f) * apron

        val ridgeSpan = spec.ridgeLen * 0.5f * (1f - 0.38f * u)
        val rx = spec.radiusX * tierR * radialMod
        val rz = spec.radiusZ * tierR * radialMod
        var lx = ca * (ridgeSpan + rx * (1f - 0.14f * (1f - u)))
        var lz = sa * rz

        // Overhang / leaning slab shear.
        if (spec.leanAmt > 0f) {
            val lift = (1f - u).coerceAtLeast(0f).pow(1.10f)
            val undercut = if (spec.character == Character.LEANING_CLIFF) {
                val facingCliff = (ca * cos(spec.leanDir) + sa * sin(spec.leanDir)).coerceAtLeast(0f)
                -facingCliff * spec.leanAmt * 0.36f * sin(u * PI.toFloat()).coerceAtLeast(0f).pow(1.25f)
            } else 0f
            lx += cos(spec.leanDir) * (spec.leanAmt * lift + undercut)
            lz += sin(spec.leanDir) * (spec.leanAmt * lift + undercut)
        }

        val yFrac = (1f - u).pow(0.96f)
        val footEase = Painter.step(1.0f, 0.84f, u)
        val rawY = spec.height * (yFrac * Painter.mix(crownVar, 1f, u.pow(1.15f)) + crownTilt) + ledgeDipY * footEase
        val y = if (u >= 0.999f) -0.004f else (rawY * (1f - 0.90f * Painter.step(0.88f, 1.0f, u))).coerceAtLeast(-0.004f)

        val cy = cos(spec.yaw); val sy = sin(spec.yaw)
        val wx = spec.ox + lx * cy + lz * sy
        val wz = spec.oz - lx * sy + lz * cy

        val localCrease = ring.ledgeCrease * (0.25f + 0.75f * shelfWeightHere)
        val localLip = ring.ledgeLip * (0.25f + 0.75f * shelfWeightHere)
        val steepVal = if (localLip > 0.55f) 0.14f else Painter.step(0.95f, 0.68f, u)
        val edgeVal = max(cornerVal * (1f - cleftVal), localLip * 0.92f).coerceIn(0f, 1f)
        val creaseBreak = cornerFrac > 0.78f || cleftVal > 0.42f
        return EvalPoint(wx, y, wz, cleftVal, edgeVal, steepVal, localCrease, localLip, shelfWeightHere, creaseBreak)
    }

    /**
     * Paints one rock vertex in luminous Song mineral tones:
     * - Warm golden-ochre sandstone below
     * - Clear malachite & azurite strictly as an upper mineral wash
     * - Deep ink inside vertical clefts and undercut ledge creases
     * - Pale sunlit dry-brush stone on vertical ridges and ledge lips
     * - Lush mineral moss clinging to localized horizontal ledge shelves and stepped shoulders
     * - Clear far-side atmospheric bluing + gentle dissolving foot tone
     */
    private fun paintVertex(
        p: EvalPoint,
        spec: CragSpec,
        peakH: Float,
        nyHint: Float,
        isShelf: Boolean,
        isCrown: Boolean,
        out: FloatArray,
    ) {
        val hNorm = (p.y / max(peakH, 0.1f)).coerceIn(0f, 1f)
        val n1 = Noise.cloud(p.x * 4.2f + 4f, p.y * 3.4f + 2f, p.z * 4.2f + spec.noiseSeed * 0.03f) - 0.5f
        val n2 = Noise.cloud(p.x * 6.4f + 11f, p.y * 2.8f, p.z * 6.4f + spec.noiseSeed * 0.07f) - 0.5f

        // 1. Warm weathered ochre mineral rock base below.
        val rockTone = (0.50f + n1 * 0.58f + (p.edgeVal - 0.5f) * 0.24f).coerceIn(0f, 1f)
        val strataBand = 0.5f + 0.5f * sin(hNorm * 22f + n1 * 2.6f + spec.noiseSeed * 0.11f)
        val coolStoneW = Painter.step(0.52f, 0.88f, strataBand) * 0.20f

        // 2. Luminous malachite & azurite strictly as a mineral wash on the upper part.
        val washH = hNorm + n1 * 0.15f
        val malachiteW = Painter.step(0.40f, 0.70f, washH) * (0.64f + 0.20f * (1f - p.steepVal * 0.45f))
        val azuriteW = Painter.step(0.60f, 0.90f, washH + n2 * 0.14f) * 0.66f

        // 3. Subtle directional painterly grain baked across rock strata (axe-cut diagonals on cliffs, hemp-fibres on slopes).
        val axePhase = (p.x * 9.5f + p.z * 9.5f) * 0.72f + p.y * 6.2f + spec.noiseSeed * 0.23f
        val axeCut = Painter.step(0.52f, 0.82f, Noise.value(axePhase, p.y * 7.5f, p.z * 5.5f)) * p.steepVal * 0.24f
        val hempPhase = Noise.ridged(p.x * 13f + p.z * 13f, p.y * 2.6f, spec.noiseSeed + 91, 2)
        val hempStroke = Painter.step(0.60f, 0.86f, hempPhase) * (1f - p.steepVal * 0.55f) * 0.24f

        // 4. Deep dark ink inside vertical clefts and right under localized ledge overhangs.
        val cleftDark = (p.cleftVal * 0.86f + p.ledgeCrease * 0.46f).coerceIn(0f, 0.90f) * Painter.step(0.02f, 0.14f, hNorm)

        // 5. Pale sunlit dry-brush stone along vertical ridge corners and crisp ledge lips.
        val paleEdge = (p.edgeVal * 0.44f + p.ledgeLip * 0.30f).coerceIn(0f, 0.56f) * Painter.step(0.06f, 0.20f, hNorm)

        // 6. Lush mineral moss on localized horizontal shelves and stepped shoulder crowns.
        val flatUp = Painter.step(0.42f, 0.74f, nyHint)
        val mossPatch = Painter.step(-0.22f, 0.24f, n2 + 0.18f)
        val shelfFactor = if (isCrown) 1f else (0.35f + 0.65f * p.shelfWeight)
        val mossW = if (isShelf || isCrown) {
            ((0.64f + 0.30f * mossPatch) * shelfFactor * Painter.step(0.06f, 0.18f, hNorm) * (1f - p.cleftVal * 0.55f)).coerceIn(0f, 0.90f)
        } else {
            (flatUp * mossPatch * 0.52f * Painter.step(0.10f, 0.24f, hNorm)).coerceIn(0f, 0.60f)
        }

        // 7. Air: far side of each peak & rear pillars turn paler and bluer; foot softens gently into low mist.
        val farSide = (Painter.step(0.32f, -0.36f, p.z) * 0.72f + spec.farBias * 0.58f).coerceIn(0f, 1f)
        val farAirW = farSide * (0.24f + 0.28f * Painter.step(0.12f, 0.85f, hNorm))
        val footMistW = Painter.step(0.12f, 0.0f, hNorm) * 0.26f

        for (k in 0..2) {
            var c = Painter.mix(ROCK_OCHRE_MID[k], ROCK_OCHRE_WARM[k], rockTone)
            c = Painter.mix(c, ROCK_STONE_COOL[k], coolStoneW)

            val mal = Painter.mix(MALACHITE_DEEP[k], MALACHITE[k], 0.42f + 0.40f * p.edgeVal + n2 * 0.25f)
            c = Painter.mix(c, mal, malachiteW)
            val az = Painter.mix(AZURITE_DEEP[k], AZURITE[k], 0.40f + 0.40f * p.edgeVal + n1 * 0.22f)
            c = Painter.mix(c, az, azuriteW)

            val mossCol = Painter.mix(MOSS_DEEP[k], Painter.mix(MOSS_LEDGE[k], MOSS_WARM[k], 0.40f + n1 * 0.4f), 0.52f + 0.36f * p.edgeVal)
            c = Painter.mix(c, mossCol, mossW)

            c = Painter.mix(c, ROCK_PALE_EDGE[k], paleEdge * (1f - mossW * 0.65f))
            c = Painter.mix(c, CLEFT_UMBER[k], axeCut)
            c = Painter.mix(c, CLEFT_INK[k], hempStroke)

            val creviceCol = Painter.mix(CLEFT_UMBER[k], CLEFT_INK[k], 0.50f + 0.38f * hNorm)
            c = Painter.mix(c, creviceCol, cleftDark * (1f - farSide * 0.42f))

            c = Painter.mix(c, AIR_BLUE[k], farAirW)
            c = Painter.mix(c, FOOT_MIST_TINT[k], footMistW)

            out[k] = c.coerceIn(0f, 1f)
        }
    }

    /**
     * Builds one closed sculpted rock pillar with selective geological creasing: smooth sharing
     * along unbroken cliff faces, crisp normal splits across vertical rock corners, deep clefts,
     * localized horizontal ledge shelves, and the broken crown.
     */
    private fun MeshBuffer.buildSculptedCragMesh(skin: Skin, peakH: Float) {
        val spec = skin.spec
        val rings = skin.rings
        val sides = skin.sides
        val grid = skin.grid
        val col = FloatArray(3)

        fun faceNormalY(a: EvalPoint, b: EvalPoint, c: EvalPoint): Float {
            val ux = b.x - a.x; val uy = b.y - a.y; val uz = b.z - a.z
            val vx = c.x - a.x; val vy = c.y - a.y; val vz = c.z - a.z
            val nx = uy * vz - uz * vy
            val ny = uz * vx - ux * vz
            val nz = ux * vy - uy * vx
            val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-7f)
            return ny / len
        }

        val seam = BooleanArray(sides) { s -> grid[min(2, rings)][s].creaseBreak || grid[min(rings / 2, rings)][s].creaseBreak }
        val runs = ArrayList<IntArray>()
        val start = (0 until sides).firstOrNull { seam[it] } ?: 0
        var cur = start
        var visited = 0
        while (visited < sides) {
            val cols = ArrayList<Int>()
            cols.add(cur)
            var next = (cur + 1) % sides
            visited++
            while (visited < sides && !seam[next]) {
                cols.add(next)
                next = (next + 1) % sides
                visited++
            }
            cols.add(next)
            runs.add(cols.toIntArray())
            cur = next
        }

        var r = 0
        while (r < rings) {
            val isShelfBand = skin.ringDefs[r].ledgeCrease > 0.5f && skin.ringDefs[r + 1].ledgeLip > 0.5f
            val rStart = r
            var rEnd = r + 1
            if (!isShelfBand) {
                while (rEnd < rings && !(skin.ringDefs[rEnd].ledgeCrease > 0.5f && skin.ringDefs[rEnd + 1].ledgeLip > 0.5f)) {
                    rEnd++
                }
            }
            val rowCount = rEnd - rStart + 1

            for (cols in runs) {
                val colCount = cols.size
                val verts = Array(rowCount) { IntArray(colCount) }
                for (ri in 0 until rowCount) {
                    val gr = rStart + ri
                    for (ci in 0 until colCount) {
                        val s = cols[ci]
                        val pt = grid[gr][s]
                        val rA = min(gr, rings - 1)
                        val sB = (s + 1) % sides
                        val ny = faceNormalY(grid[rA][s], grid[rA + 1][s], grid[rA + 1][sB])
                        val shelfHere = (isShelfBand && pt.shelfWeight > 0.35f) || ny > 0.52f
                        paintVertex(pt, spec, peakH, if (shelfHere) max(ny, 0.78f) else ny, shelfHere, false, col)
                        color(col[0], col[1], col[2])
                        verts[ri][ci] = vertex(pt.x, pt.y, pt.z)
                    }
                }
                for (ri in 0 until rowCount - 1) {
                    val gr = rStart + ri
                    for (ci in 0 until colCount - 1) {
                        val va = verts[ri][ci]
                        val vd = verts[ri][ci + 1]
                        val vb = verts[ri + 1][ci]
                        val vc = verts[ri + 1][ci + 1]
                        if ((gr and 1) == 0) {
                            triangle(va, vb, vc)
                            triangle(va, vc, vd)
                        } else {
                            triangle(va, vb, vd)
                            triangle(vd, vb, vc)
                        }
                    }
                }
            }
            r = rEnd
        }

        // Broken faceted rocky crown cap (split cleanly from side walls).
        val topRing = IntArray(sides)
        for (s in 0 until sides) {
            val pt = grid[0][s]
            paintVertex(pt, spec, peakH, nyHint = 0.88f, isShelf = false, isCrown = true, col)
            color(col[0], col[1], col[2])
            topRing[s] = vertex(pt.x, pt.y, pt.z)
        }
        val half = sides / 2
        for (s in 0 until half) {
            val a = topRing[s]
            val b = topRing[s + 1]
            val c = topRing[(sides - s - 1) % sides]
            val d = topRing[(sides - s) % sides]
            if (s == 0) {
                triangle(a, b, c)
            } else if (s == half - 1) {
                triangle(a, b, d)
            } else {
                triangle(a, b, c)
                triangle(a, c, d)
            }
        }

        // Paper-thin closed base cap at y = -0.004f preserving strictly positive closed signed volume.
        val footRing = IntArray(sides)
        for (s in 0 until sides) {
            val pt = grid[rings][s]
            paintVertex(pt, spec, peakH, nyHint = -1f, isShelf = false, isCrown = false, col)
            color(col[0], col[1], col[2])
            footRing[s] = vertex(pt.x, pt.y, pt.z)
        }
        val footCenter = EvalPoint(spec.ox, -0.004f, spec.oz, 0f, 0f, 0f, 0f, 0f, 0f, false)
        paintVertex(footCenter, spec, peakH, nyHint = -1f, isShelf = false, isCrown = false, col)
        color(col[0], col[1], col[2])
        val bottom = vertex(spec.ox, -0.004f, spec.oz)
        for (s in 0 until sides) {
            val t = (s + 1) % sides
            triangle(bottom, footRing[t], footRing[s])
        }
    }

    /**
     * Lays coherent diagonal sheaves of **axe-cut strokes (*fupi cun*)** on steep rock faces:
     * crisp tapered diagonal chisel wedges tucked under ledge lips and along vertical cleft flanks,
     * painted in harmonious mineral shadow-ink fading smoothly into the local rock tone.
     */
    private fun MeshBuffer.addAxeCutSheaves(skin: Skin, sheaves: Int, d: Dice) {
        if (sheaves <= 0) return
        val nrm = FloatArray(3)
        val cDark = FloatArray(3)
        val cTail = FloatArray(3)
        val spec = skin.spec

        for (sh in 0 until sheaves) {
            val useLedge = spec.ledges.isNotEmpty() && sh % 2 == 1
            val baseA = if (useLedge) {
                val l = spec.ledges[sh % spec.ledges.size]
                l.faceAngle + d.range(-0.65f, 0.65f)
            } else if (spec.joints.isNotEmpty()) {
                val j = spec.joints[sh % spec.joints.size]
                j.angle + (if (sh % 4 < 2) 1f else -1f) * (j.halfWidth * 0.85f + d.range(0.04f, 0.16f))
            } else {
                -PI.toFloat() * 0.5f + d.range(-1.9f, 1.9f)
            }
            val baseU = if (useLedge) {
                (spec.ledges[sh % spec.ledges.size].u + 0.03f).coerceIn(0.14f, 0.66f)
            } else {
                d.range(0.12f, 0.58f)
            }
            val slantDir = if (sh % 2 == 0) 1f else -1f
            val marks = 2 + (d.next() * 2f).toInt()

            for (m in 0 until marks) {
                val u0 = (baseU + m * d.range(0.042f, 0.068f) + d.range(-0.01f, 0.01f)).coerceIn(0.08f, 0.72f)
                val uLen = d.range(0.045f, 0.082f)
                val u1 = (u0 + uLen).coerceAtMost(0.82f)
                val a0 = baseA + m * slantDir * 0.055f + d.range(-0.03f, 0.03f)
                // Distinct 30–45° diagonal chisel sweep across the cliff facet (never vertical black bars).
                val aSpan = slantDir * d.range(0.15f, 0.25f)

                val pTop = onSkin(skin, u0, a0, nrm)
                if (pTop[1] < 0.18f || nrm[1] > 0.44f) continue
                val nTop = nrm.copyOf()
                val pEdge = onSkin(skin, (u0 + uLen * 0.70f).coerceAtMost(0.82f), a0 + aSpan * 0.55f, nrm)
                val pTail = onSkin(skin, u1, a0 + aSpan, nrm)
                val pBack = onSkin(skin, (u0 + uLen * 0.22f).coerceAtMost(0.80f), a0 + aSpan * 0.68f, nrm)

                val farFade = (Painter.step(0.32f, -0.36f, pTop[2]) * 0.65f + spec.farBias * 0.52f).coerceIn(0f, 0.80f)
                val upperW = Painter.step(0.42f, 0.74f, pTop[1])
                for (k in 0..2) {
                    val ink = Painter.mix(INK_AXE_WARM[k], INK_AXE_COOL[k], upperW)
                    val rock = Painter.mix(ROCK_OCHRE_MID[k], MALACHITE[k], upperW * 0.72f)
                    cDark[k] = Painter.mix(Painter.mix(ink, rock, 0.25f), AIR_BLUE[k], farFade * 0.62f)
                    cTail[k] = Painter.mix(Painter.mix(ink, rock, 0.78f), AIR_BLUE[k], farFade * 0.65f)
                }

                fun lift(pt: FloatArray, n: FloatArray) = floatArrayOf(
                    pt[0] + n[0] * STROKE_LIFT,
                    pt[1] + n[1] * STROKE_LIFT,
                    pt[2] + n[2] * STROKE_LIFT,
                )
                val a = lift(pTop, nTop)
                val b = lift(pEdge, nTop)
                val c = lift(pTail, nrm)
                val e = lift(pBack, nrm)

                val e1x = b[0] - a[0]; val e1y = b[1] - a[1]; val e1z = b[2] - a[2]
                val e2x = c[0] - a[0]; val e2y = c[1] - a[1]; val e2z = c[2] - a[2]
                val cx = e1y * e2z - e1z * e2y; val cy = e1z * e2x - e1x * e2z; val cz = e1x * e2y - e1y * e2x
                val flip = cx * nTop[0] + cy * nTop[1] + cz * nTop[2] < 0f

                color(cDark[0], cDark[1], cDark[2]); val va = vertex(a[0], a[1], a[2])
                color(cDark[0], cDark[1], cDark[2]); val vb = vertex(b[0], b[1], b[2])
                color(cTail[0], cTail[1], cTail[2]); val vc = vertex(c[0], c[1], c[2])
                color(cTail[0], cTail[1], cTail[2]); val ve = vertex(e[0], e[1], e[2])
                if (!flip) {
                    triangle(va, vb, vc); triangle(va, vc, ve)
                } else {
                    triangle(va, vc, vb); triangle(va, ve, vc)
                }
            }
        }
    }

    /**
     * Lays delicate, slender parallel bundles of **hemp-fibre strokes (*pima cun*)** flowing down
     * the gentler lower slopes and terraced shoulders of [skin].
     */
    private fun MeshBuffer.addHempFibreBundles(skin: Skin, bundles: Int, d: Dice) {
        if (bundles <= 0) return
        val cDark = FloatArray(3)
        val cTip = FloatArray(3)
        val spec = skin.spec

        for (bIdx in 0 until bundles) {
            // Anchor hemp-fibre strokes along joint flanks and curved lower shoulders, never across the centre of a bright slab.
            val baseA = if (spec.joints.isNotEmpty()) {
                val j = spec.joints[bIdx % spec.joints.size]
                j.angle + (if (bIdx % 2 == 0) 1f else -1f) * (j.halfWidth + d.range(0.08f, 0.34f))
            } else {
                -PI.toFloat() * 0.5f + d.range(-2.1f, 2.1f)
            }
            val drift = (if (bIdx % 2 == 0) 1f else -1f) * d.range(0.14f, 0.28f)
            val strands = 2
            for (k in 0 until strands) {
                val a0 = baseA + (k - 0.5f) * d.range(0.075f, 0.115f)
                val u0 = d.range(0.50f, 0.64f) + k * 0.03f
                val u1 = (u0 + d.range(0.20f, 0.30f)).coerceAtMost(0.88f)
                val steps = 3
                val pts = Array(steps + 1) { FloatArray(3) }
                val nrms = Array(steps + 1) { FloatArray(3) }
                var valid = true
                for (i in 0..steps) {
                    val t = i.toFloat() / steps
                    val u = Painter.mix(u0, u1, t)
                    val a = a0 + drift * t
                    pts[i] = onSkin(skin, u, a, nrms[i])
                    if (pts[i][1] < 0.09f) { valid = false; break }
                }
                if (!valid) continue

                val farFade = (Painter.step(0.32f, -0.36f, pts[1][2]) * 0.62f + spec.farBias * 0.50f).coerceIn(0f, 0.78f)
                val upperW = Painter.step(0.42f, 0.72f, pts[1][1])
                for (ch in 0..2) {
                    val ink = Painter.mix(INK_HEMP_WARM[ch], INK_HEMP_COOL[ch], upperW)
                    val rock = Painter.mix(ROCK_OCHRE_MID[ch], MALACHITE[ch], upperW * 0.65f)
                    cDark[ch] = Painter.mix(Painter.mix(ink, rock, 0.35f), AIR_BLUE[ch], farFade * 0.62f)
                    cTip[ch] = Painter.mix(rock, AIR_BLUE[ch], farFade * 0.60f)
                }

                // Delicate calligraphic stroke width (dry-brush hemp-fibre hairlines, never heavy scratches).
                val width = d.range(0.0042f, 0.0066f) * (spec.radiusX / 0.32f).coerceIn(0.75f, 1.25f)
                var prevL = -1; var prevR = -1
                for (i in 0..steps) {
                    val t = i.toFloat() / steps
                    val prev = pts[max(0, i - 1)]; val next = pts[min(steps, i + 1)]
                    val tx = next[0] - prev[0]; val ty = next[1] - prev[1]; val tz = next[2] - prev[2]
                    val n = nrms[i]
                    var sx = ty * n[2] - tz * n[1]
                    var sy = tz * n[0] - tx * n[2]
                    var sz = tx * n[1] - ty * n[0]
                    val sl = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-6f)
                    val w = width * sin(t * PI.toFloat()).coerceAtLeast(0f) / sl
                    sx *= w; sy *= w; sz *= w
                    val px = pts[i][0] + n[0] * STROKE_LIFT
                    val py = pts[i][1] + n[1] * STROKE_LIFT
                    val pz = pts[i][2] + n[2] * STROKE_LIFT
                    if (i == 0 || i == steps) {
                        color(cTip[0], cTip[1], cTip[2])
                        val tip = vertex(px, py, pz)
                        if (i == steps && prevL >= 0) triangle(prevL, prevR, tip)
                        prevL = tip; prevR = tip
                    } else {
                        color(cDark[0], cDark[1], cDark[2])
                        val l = vertex(px - sx, py - sy, pz - sz)
                        val r = vertex(px + sx, py + sy, pz + sz)
                        if (i == 1) {
                            triangle(prevL, r, l)
                        } else {
                            triangle(prevL, prevR, r)
                            triangle(prevL, r, l)
                        }
                        prevL = l; prevR = r
                    }
                }
            }
        }
    }

    /** Compact sculpted moss cushions hugging the localized horizontal ledge lips of [skin]. */
    private fun MeshBuffer.addLedgeMossTufts(skin: Skin, count: Int, d: Dice) {
        val lipRings = skin.ringDefs.indices.filter { skin.ringDefs[it].ledgeLip > 0.5f && skin.ringDefs[it].ledgeIdx >= 0 }
        if (lipRings.isEmpty()) return
        val nrm = FloatArray(3)
        val col = FloatArray(3)
        val spec = skin.spec

        for (i in 0 until count) {
            val rIdx = lipRings[i % lipRings.size]
            val ringDef = skin.ringDefs[rIdx]
            val ledge = spec.ledges[ringDef.ledgeIdx]
            val u = ringDef.u
            val a = ledge.faceAngle + d.range(-0.85f, 0.85f)
            val pt = onSkin(skin, u, a, nrm)
            if (pt[1] < 0.14f) continue
            val farFade = (Painter.step(0.32f, -0.36f, pt[2]) * 0.55f + spec.farBias * 0.45f).coerceIn(0f, 0.72f)
            val baseMoss = if (i % 2 == 0) MOSS_LEDGE else MOSS_DEEP
            for (k in 0..2) col[k] = Painter.mix(baseMoss[k], AIR_BLUE[k], farFade * 0.55f)

            var ux = -nrm[2]; var uz = nrm[0]
            val ul = hypot(ux, uz).coerceAtLeast(1e-4f)
            ux /= ul; uz /= ul
            val rx = d.range(0.020f, 0.038f)
            val ry = rx * d.range(0.45f, 0.68f)
            val cx = pt[0] + nrm[0] * (STROKE_LIFT + 0.003f)
            val cy = pt[1] + ry * 0.25f
            val cz = pt[2] + nrm[2] * (STROKE_LIFT + 0.003f)

            color(col[0], col[1], col[2])
            val vL = vertex(cx - ux * rx, cy - ry * 0.35f, cz - uz * rx)
            val vR = vertex(cx + ux * rx, cy - ry * 0.35f, cz + uz * rx)
            val vT = vertex(cx - nrm[0] * rx * 0.25f, cy + ry * 0.72f, cz - nrm[2] * rx * 0.25f)
            val vF = vertex(cx + nrm[0] * rx * 0.32f, cy + ry * 0.15f, cz + nrm[2] * rx * 0.32f)
            triangle(vL, vF, vT)
            triangle(vF, vR, vT)
        }
    }

    /** The point of [skin] at descent [u] and azimuth [theta], and in [nrm] the outward normal of its triangle. */
    private fun onSkin(skin: Skin, u: Float, theta: Float, nrm: FloatArray): FloatArray {
        var i = 0
        while (i < skin.rings - 1 && skin.ringDefs[i + 1].u < u) i++
        val top = skin.ringDefs[i].u
        val bottom = skin.ringDefs[i + 1].u
        val g = ((u - top) / max(bottom - top, 1e-5f)).coerceIn(0f, 1f)
        var turn = (theta / TURN * skin.sides) % skin.sides
        if (turn < 0f) turn += skin.sides
        val side = turn.toInt().coerceAtMost(skin.sides - 1)
        val nextSide = (side + 1) % skin.sides
        val f = turn - side
        val upS = skin.grid[i][side]; val upT = skin.grid[i][nextSide]
        val loS = skin.grid[i + 1][side]; val loT = skin.grid[i + 1][nextSide]
        val tri: Array<EvalPoint>
        val w: FloatArray
        if ((i and 1) == 0) {
            if (g >= f) { tri = arrayOf(upS, loS, loT); w = floatArrayOf(1f - g, g - f, f) }
            else { tri = arrayOf(upS, loT, upT); w = floatArrayOf(1f - f, g, f - g) }
        } else {
            if (f + g <= 1f) { tri = arrayOf(upS, loS, upT); w = floatArrayOf(1f - f - g, g, f) }
            else { tri = arrayOf(upT, loS, loT); w = floatArrayOf(1f - g, 1f - f, f + g - 1f) }
        }
        val (a, b, c) = tri
        val ux = b.x - a.x; val uy = b.y - a.y; val uz = b.z - a.z
        val vx = c.x - a.x; val vy = c.y - a.y; val vz = c.z - a.z
        val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
        val length = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-7f)
        nrm[0] = nx / length; nrm[1] = ny / length; nrm[2] = nz / length
        return floatArrayOf(
            a.x * w[0] + b.x * w[1] + c.x * w[2],
            a.y * w[0] + b.y * w[1] + c.y * w[2],
            a.z * w[0] + b.z * w[1] + c.z * w[2],
        )
    }

    /** A tapered brush stroke of [steps] pieces that follows the rock along [path] (u and theta for 0..1). */
    private fun addSkinStroke(
        fol: FoliageBuilder,
        skin: Skin,
        steps: Int,
        width: Float,
        col: FloatArray,
        ink: Float,
        path: (Float) -> Pair<Float, Float>,
    ) {
        val nrm = Array(steps + 1) { FloatArray(3) }
        val pts = Array(steps + 1) { i ->
            val (u, theta) = path(i.toFloat() / steps)
            onSkin(skin, u, theta, nrm[i])
        }
        var prevL = -1; var prevR = -1
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val before = pts[max(0, i - 1)]; val after = pts[min(steps, i + 1)]
            val tx = after[0] - before[0]; val ty = after[1] - before[1]; val tz = after[2] - before[2]
            val n = nrm[i]
            var sx = ty * n[2] - tz * n[1]
            var sy = tz * n[0] - tx * n[2]
            var sz = tx * n[1] - ty * n[0]
            val sl = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-7f)
            val w = width * sin(t * PI.toFloat()).coerceAtLeast(0f) / sl
            sx *= w; sy *= w; sz *= w
            val px = pts[i][0] + n[0] * STROKE_LIFT
            val py = pts[i][1] + n[1] * STROKE_LIFT
            val pz = pts[i][2] + n[2] * STROKE_LIFT
            if (i == 0 || i == steps) {
                val tip = fol.vertex(px, py, pz, col, ink)
                if (i == steps) fol.triangle(prevL, prevR, tip)
                prevL = tip; prevR = tip
            } else {
                val l = fol.vertex(px - sx, py - sy, pz - sz, col, ink)
                val r = fol.vertex(px + sx, py + sy, pz + sz, col, ink)
                if (i == 1) {
                    fol.triangle(prevL, r, l)
                } else {
                    fol.triangle(prevL, prevR, r)
                    fol.triangle(prevL, r, l)
                }
                prevL = l; prevR = r
            }
        }
    }

    /** A luminous silver-white waterfall cascading down a front cleft of [skin]. */
    private fun addWaterfall(fol: FoliageBuilder, b: ItemBuilder, skin: Skin, side: Float, d: Dice) {
        val fallAngle = -PI.toFloat() * 0.5f + side * d.range(0.08f, 0.36f)
        val nrm = FloatArray(3)
        val steps = b.pick(11, 8, 5, 4)
        val uStart = d.range(0.22f, 0.34f)
        val uEnd = 0.90f
        var pL = -1; var pR = -1; var pC = -1
        var footPos = floatArrayOf(skin.spec.ox, 0.08f, skin.spec.oz + skin.spec.radiusZ)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val u = Painter.mix(uStart, uEnd, t)
            val a = fallAngle + sin(t * 4.5f) * 0.04f
            val on = onSkin(skin, u, a, nrm)
            if (i == steps) footPos = on
            val lift = STROKE_LIFT + 0.003f
            val cx = on[0] + nrm[0] * lift; val cy = on[1] + nrm[1] * lift; val cz = on[2] + nrm[2] * lift
            var sx = -nrm[2]; var sz = nrm[0]
            val sl = hypot(sx, sz).coerceAtLeast(1e-4f)
            sx /= sl; sz /= sl
            val halfW = (0.020f + 0.030f * t) * (0.85f + 0.25f * sin(t * 9f))
            val col = if (i % 3 == 1) WATER_EDGE else WATER_CORE
            val l = fol.vertex(cx - sx * halfW, cy, cz - sz * halfW, WATER_EDGE, 0.14f)
            val c = fol.vertex(cx + nrm[0] * 0.005f, cy, cz + nrm[2] * 0.005f, col, 0.04f)
            val r = fol.vertex(cx + sx * halfW, cy, cz + sz * halfW, WATER_EDGE, 0.14f)
            if (i > 0) {
                fol.triangle(pL, pC, c); fol.triangle(pL, c, l)
                fol.triangle(pC, pR, r); fol.triangle(pC, r, c)
            }
            pL = l; pC = c; pR = r
        }
        for (thread in floatArrayOf(-0.35f, 0.30f)) {
            addSkinStroke(fol, skin, 8, 0.0045f, WATER_THREAD, 0.55f) { t ->
                Painter.mix(uStart + 0.06f, uEnd - 0.06f, t) to fallAngle + thread * 0.06f
            }
        }
        if (!skin.spec.drawn) b.sheet(
            PaintTexture.MIST,
            floatArrayOf(footPos[0], max(0.02f, footPos[1] - 0.04f), footPos[2] + 0.06f, footPos[0], footPos[1] + 0.24f, footPos[2] + 0.06f),
            1f, 0f, 0.42f, MIST_WHITE, MIST_WHITE, 0.65f,
        )
    }

    /** A tiny gnarled cliff pine perched asymmetrically on a mountain ledge/shoulder. */
    private fun addShoulderPine(fol: FoliageBuilder, b: ItemBuilder, host: Skin, side: Float, d: Dice) {
        val perchAngle = -PI.toFloat() * 0.5f - side * d.range(0.18f, 0.65f)
        val perchU = d.range(0.12f, 0.28f)
        val nrm = FloatArray(3)
        val base = onSkin(host, perchU, perchAngle, nrm)
        val bx = base[0]; val by = base[1] - 0.01f; val bz = base[2]
        val h = d.range(0.13f, 0.18f)
        val leanX = side * h * d.range(0.45f, 0.85f)
        val leanZ = h * 0.25f

        fun trunkSeg(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, w0: Float, w1: Float) {
            for (ang in floatArrayOf(0f, 1.57f)) {
                val sx = cos(ang); val sz = sin(ang)
                val a = fol.vertex(x0 - sx * w0, y0, z0 - sz * w0, PINE_BARK, 0.92f)
                val c = fol.vertex(x0 + sx * w0, y0, z0 + sz * w0, PINE_BARK, 0.92f)
                val e = fol.vertex(x1 + sx * w1, y1, z1 + sz * w1, PINE_BARK, 0.92f)
                val f = fol.vertex(x1 - sx * w1, y1, z1 - sz * w1, PINE_BARK, 0.92f)
                fol.triangle(a, c, e); fol.triangle(a, e, f)
            }
        }
        val mx = bx + leanX * 0.35f; val my = by + h * 0.55f; val mz = bz + leanZ * 0.35f
        val tx = bx + leanX; val ty = by + h; val tz = bz + leanZ
        trunkSeg(bx, by, bz, mx, my, mz, 0.011f, 0.008f)
        trunkSeg(mx, my, mz, tx, ty, tz, 0.008f, 0.004f)

        val pads = listOf(
            floatArrayOf(tx + leanX * 0.45f, ty + 0.01f, tz + 0.02f, 0.14f),
            floatArrayOf(mx + leanX * 0.75f, my + 0.02f, mz + 0.04f, 0.12f),
            floatArrayOf(tx - leanX * 0.25f, ty - 0.02f, tz - 0.02f, 0.11f),
        )
        trunkSeg(mx, my, mz, pads[1][0], pads[1][1], pads[1][2], 0.006f, 0.003f)
        trunkSeg(tx, ty, tz, pads[0][0], pads[0][1], pads[0][2], 0.005f, 0.002f)

        val crosses = b.pick(2, 2, 1, 0)
        for ((idx, pad) in pads.withIndex()) {
            val sz = pad[3]
            val ph = sz * 0.52f
            for (c in 0 until crosses) {
                val a = idx * 0.9f + c * 1.55f
                b.sheet(
                    PaintTexture.NEEDLES,
                    floatArrayOf(pad[0], pad[1] - ph * 0.18f, pad[2], pad[0], pad[1] + ph * 0.82f, pad[2]),
                    cos(a), sin(a), sz, PINE_LOW, PINE_HIGH, 0.95f,
                )
            }
        }
    }

    /** Translucent valley mist veiling the dissolving foot of a background mountain. */
    private fun addMistBank(b: ItemBuilder, d: Dice, side: Float, level: Int) {
        val count = b.pick(5, 4, 3, 2)
        val bandY = d.range(0.10f, 0.18f)
        val tilt = side * d.range(0.03f, 0.07f)
        for (i in 0 until count) {
            val f = if (count == 1) 0f else (i.toFloat() / (count - 1) - 0.5f) * 2f
            val ang = f * 0.90f + d.range(-0.10f, 0.10f)
            val dist = d.range(0.56f, 0.78f)
            val x = sin(ang) * dist
            val z = cos(ang) * dist
            val y = bandY + f * tilt + d.range(-0.02f, 0.03f)
            val h = d.range(0.18f, 0.28f)
            val w = d.range(0.58f, 0.84f)
            val sx = cos(ang); val sz = -sin(ang)
            b.sheet(
                PaintTexture.MIST,
                floatArrayOf(x, max(0.004f, y - h * 0.55f), z, x, y + h * 0.45f, z),
                sx, sz, w, MIST_WHITE, MIST_WHITE, if (level < 3) 0.50f else 0.36f,
            )
        }
    }

    /** Ultra-delicate wisp of mountain air tucked into the shadow cleft between pillars. */
    private fun addWaistMist(b: ItemBuilder, crags: List<CragSpec>, d: Dice, side: Float, level: Int) {
        if (level >= 3) return
        val host = crags[0]
        val x = host.ox + 0.14f * side + d.range(-0.06f, 0.06f)
        val z = host.oz + host.radiusZ * d.range(0.92f, 1.14f)
        val y = d.range(0.24f, 0.34f)
        val w = d.range(0.42f, 0.58f)
        val h = d.range(0.06f, 0.09f)
        b.sheet(
            PaintTexture.MIST,
            floatArrayOf(x, max(0.005f, y - h * 0.50f), z, x, y + h * 0.50f, z),
            1f, 0f, w, MIST_WHITE, MIST_WHITE, if (level < 2) 0.15f else 0.11f,
        )
    }

    /**
     * Gentle feathered mist hugging the very foot of the peak so the rock dissolves softly into
     * low cloud without washing out the cliffs or forming bright ovals at night.
     */
    private fun addFootMist(b: ItemBuilder, crags: List<CragSpec>, d: Dice, level: Int) {
        val count = b.pick(4, 3, 2, 2)
        val maxFoot = 0.92f
        for (i in 0 until count) {
            val host = crags[i % min(3, crags.size)]
            val f = if (count == 1) 0f else (i.toFloat() / (count - 1) - 0.5f) * 2f
            val x = (host.ox + f * host.radiusX * 0.85f + d.range(-0.08f, 0.08f)).coerceIn(-0.62f, 0.62f)
            val z = (host.oz + host.radiusZ * d.range(0.85f, 1.25f)).coerceIn(-0.35f, 0.68f)
            val room = sqrt(max(0f, maxFoot * maxFoot - z * z)) - abs(x)
            val width = min(d.range(0.52f, 0.78f), 2f * room)
            if (width < 0.24f) continue
            val h = d.range(0.10f, 0.16f)
            val alpha = if (level < 3) d.range(0.20f, 0.28f) else 0.18f
            b.sheet(PaintTexture.MIST, floatArrayOf(x, 0.004f, z, x, h, z), 1f, 0f, width, MIST_WHITE, MIST_WHITE, alpha)
        }
    }
}
