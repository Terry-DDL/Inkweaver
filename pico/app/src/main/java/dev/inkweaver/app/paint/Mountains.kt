package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.form.WorldKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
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
 * overhanging leaning cliff — built from multi-scale clusters of angular jointed rock pillars,
 * deep narrow vertical clefts, uneven horizontal step ledges, broken craggy crowns, and leaning
 * slabs. Faceted vertical faces and horizontal ledge shelves separate cleanly under the world's
 * single low sun, painted in warm weathered ochre rock below with a delicate upper wash of
 * malachite and azurite, dark ink in the clefts, pale sunlit edges, moss on the horizontal ledges,
 * axe-cut (*fupi cun*) and hemp-fibre (*pima cun*) brush strokes, far-side aerial bluing, and
 * soft foot mist.
 */
internal object Mountains {
    private const val TURN = 2f * PI.toFloat()

    enum class Character { NEEDLE, TABLE, SADDLE, LEANING_CLIFF }

    // Warm mineral rock below, pale sunlit edges, deep cleft ink, moss on horizontal ledges,
    // and mineral malachite / azurite reserved as an upper wash.
    private val ROCK_OCHRE_WARM = Painter.rgb(0xc6a372)
    private val ROCK_OCHRE_MID = Painter.rgb(0xa38258)
    private val ROCK_STONE_COOL = Painter.rgb(0x888174)
    private val ROCK_PALE_EDGE = Painter.rgb(0xe8dac0)
    private val CLEFT_INK = Painter.rgb(0x1b2b34)
    private val CLEFT_UMBER = Painter.rgb(0x352b22)

    private val MALACHITE_DEEP = Painter.rgb(0x266552)
    private val MALACHITE = Painter.rgb(0x458b69)
    private val AZURITE_DEEP = Painter.rgb(0x1f527c)
    private val AZURITE = Painter.rgb(0x35729b)

    private val MOSS_DEEP = Painter.rgb(0x1e3f2d)
    private val MOSS_LEDGE = Painter.rgb(0x3e683e)
    private val MOSS_WARM = Painter.rgb(0x618348)

    // Atmospheric veil for the far side of each peak and its dissolving foot.
    private val AIR_BLUE = Painter.rgb(0x8db2ca)
    private val FOOT_MIST_TINT = Painter.rgb(0xd8ddd6)

    private const val STROKE_LIFT = 0.0045f

    private val INK_AXE = Painter.rgb(0x212f36)
    private val INK_AXE_WARM = Painter.rgb(0x3d3227)
    private val INK_HEMP = Painter.rgb(0x2a3b3e)
    private val INK_CREST = Painter.rgb(0x16242d)
    private val MOSS_DARK = Painter.rgb(0x143127)
    private val MOSS_JADE = Painter.rgb(0x2b5a3c)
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

    /** One uneven horizontal rock ledge along a pillar's height. */
    private class Ledge(
        val u: Float,
        val stepOut: Float,
        val tilt: Float,
        val tiltAngle: Float,
    )

    /** One ring level of a sculpted pillar, tracking whether it forms a ledge crease or lip. */
    private class RingDef(
        val u: Float,
        val tierR: Float,
        val ledgeCrease: Float,
        val ledgeLip: Float,
        val shelfBand: Float,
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
        val shelfVal: Float,
        val tierIdx: Int,
    )

    /** Cached exact ring/azimuth grid of one pillar so strokes & waterfalls hug its flat triangles. */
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

        // Multi-scale pillar cluster: 5 pillars at LOD 0, 4 at LOD 1, 3 at LOD 2, 2 at LOD 3 (keeps <= 520 tris).
        val pillarCount = pick(crags.size, min(4, crags.size), min(3, crags.size), min(2, crags.size))
        val ringCounts = intArrayOf(
            pick(14, 10, 8, 6),
            pick(12, 9, 7, 5),
            pick(11, 8, 6, 5),
            pick(9, 7, 5, 4),
            pick(8, 6, 5, 4),
        )
        val sideCounts = intArrayOf(
            pick(16, 12, 10, 10),
            pick(14, 10, 8, 8),
            pick(14, 10, 8, 8),
            pick(12, 8, 8, 6),
            pick(10, 8, 6, 6),
        )

        val skins = List(pillarCount) { idx ->
            val spec = crags[idx]
            val rDefs = buildRingDefs(spec, ringCounts[idx.coerceAtMost(ringCounts.lastIndex)])
            val sides = sideCounts[idx.coerceAtMost(sideCounts.lastIndex)]
            val grid = Array(rDefs.size) { r ->
                Array(sides) { s -> evalCrag(spec, rDefs[r], s * TURN / sides, r) }
            }
            Skin(spec, rDefs, sides, grid)
        }

        // 1. Solid faceted jointed rock pillars (split hard edges across vertical ridges, clefts & ledge shelves).
        // Contours.of automatically welds coincident positions, so outlines stay watertight while normals stay crisp.
        solid(dark = -0.02f, line = pick(0.38f, 0.34f, 0.28f, 0f)) {
            for (skin in skins) buildFacetedCragMesh(skin, peakH = 1f)
        }

        // 2. Painter's cunfa strokes (axe-cut strokes on steep cliff faces, hemp-fibre strokes on gentler slopes)
        // laid directly onto the triangulated rock faces inside solid(line = 0f): zero extra draw calls,
        // one-sided outward facing, no contour bloat, never mistaken for a two-sided waterfall.
        val strokeCount = pick(100, 52, 22, 0)
        if (strokeCount > 0) {
            solid(dark = 0.08f, line = 0f) {
                val sd = Dice(abs(mixSeed % 2_000_000_000L) + 193L)
                for ((idx, skin) in skins.withIndex()) {
                    val share = when (idx) { 0 -> 0.36f; 1 -> 0.24f; 2 -> 0.20f; 3 -> 0.12f; else -> 0.08f }
                    val n = max(3, (strokeCount * share).toInt())
                    addCunfaStrokes(skin, n, sd)
                }
            }
        }

        if (drawn) {
            paintDrawn(b, crags, skins, waterfall, mixSeed, sideSign, d)
            return@with
        }

        // Non-drawn landscape mountain: optional waterfall, shoulder pine, crest accents, and soft mist.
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

    /** The extra features of a drawn peak: optional waterfall and soft foot/cleft mist. */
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
     * Builds a multi-scale geological cluster of 5 jointed pillars & leaning slabs inside the
     * peak's footprint: large primary split columns, middle flanking pillar & terraced shoulder,
     * and a smaller leaning rock slab. Uneven heights and uneven ledge elevations prevent any
     * repetitive row of equal shapes.
     */
    private fun makeCrags(character: Character, d: Dice, yaw: Float, side: Float): List<CragSpec> {
        fun makeJoints(count: Int, deepBase: Float): List<Joint> = List(count) { i ->
            val a = i * TURN / count + d.range(-0.34f, 0.34f)
            Joint(
                angle = a,
                drift = d.range(-0.18f, 0.18f),
                depth = deepBase * d.range(0.75f, 1.30f),
                halfWidth = d.range(0.18f, 0.30f),
                startU = d.range(0.0f, 0.14f),
            )
        }

        fun makeLedges(count: Int, stepScale: Float): List<Ledge> {
            val us = FloatArray(count) { i ->
                val base = (i + 1f) / (count + 1.15f)
                (base + d.range(-0.075f, 0.075f)).coerceIn(0.14f, 0.78f)
            }
            us.sort()
            return List(count) { i ->
                Ledge(
                    u = us[i],
                    stepOut = stepScale * d.range(0.70f, 1.30f),
                    tilt = d.range(0.012f, 0.036f),
                    tiltAngle = d.range(0f, TURN),
                )
            }
        }

        fun seedInt() = (d.next() * 10000f).toInt() + 17

        return when (character) {
            Character.NEEDLE -> listOf(
                // P0: Primary fractured spire pillar (tallest, broken stepped crown, deep vertical clefts).
                CragSpec(
                    character = Character.NEEDLE,
                    ox = -side * d.range(0.08f, 0.16f), oz = d.range(0.02f, 0.12f),
                    height = 1.0f, radiusX = d.range(0.30f, 0.38f), radiusZ = d.range(0.28f, 0.36f),
                    topRatio = d.range(0.24f, 0.34f), ridgeLen = d.range(0.08f, 0.15f), yaw = yaw,
                    leanDir = side * d.range(0.15f, 0.70f), leanAmt = d.range(0.04f, 0.10f),
                    saddleDip = 0f, crownTiltX = d.range(-0.06f, 0.06f), crownTiltZ = d.range(-0.04f, 0.04f),
                    facets = 6, facetSharpness = 0.78f,
                    joints = makeJoints(3, 0.25f), ledges = makeLedges(3, 0.17f),
                    noiseSeed = seedInt(), farBias = 0f,
                ),
                // P1: Split twin pinnacle standing closely behind/beside P0 across a narrow vertical chasm.
                CragSpec(
                    character = Character.NEEDLE,
                    ox = side * d.range(0.14f, 0.24f), oz = -d.range(0.08f, 0.20f),
                    height = d.range(0.78f, 0.90f), radiusX = d.range(0.26f, 0.34f), radiusZ = d.range(0.24f, 0.32f),
                    topRatio = d.range(0.22f, 0.32f), ridgeLen = d.range(0.06f, 0.12f), yaw = yaw + d.range(-0.45f, 0.45f),
                    leanDir = -side * d.range(0.2f, 0.8f), leanAmt = d.range(0.05f, 0.11f),
                    saddleDip = 0f, crownTiltX = d.range(-0.07f, 0.07f), crownTiltZ = d.range(-0.04f, 0.04f),
                    facets = 5, facetSharpness = 0.82f,
                    joints = makeJoints(3, 0.24f), ledges = makeLedges(2, 0.19f),
                    noiseSeed = seedInt(), farBias = 0.32f,
                ),
                // P2: Guest vertical pillar on the opposite flank at middle height.
                CragSpec(
                    character = Character.TABLE,
                    ox = side * d.range(0.38f, 0.50f), oz = d.range(0.04f, 0.18f),
                    height = d.range(0.56f, 0.70f), radiusX = d.range(0.26f, 0.34f), radiusZ = d.range(0.24f, 0.32f),
                    topRatio = d.range(0.36f, 0.48f), ridgeLen = d.range(0.08f, 0.14f), yaw = yaw - side * 0.35f,
                    leanDir = side * 0.3f, leanAmt = d.range(0.03f, 0.08f),
                    saddleDip = 0f, crownTiltX = d.range(-0.05f, 0.05f), crownTiltZ = d.range(-0.04f, 0.04f),
                    facets = 6, facetSharpness = 0.76f,
                    joints = makeJoints(2, 0.22f), ledges = makeLedges(2, 0.18f),
                    noiseSeed = seedInt(), farBias = 0.12f,
                ),
                // P3: Stepped mossy shoulder buttress on the lower flank.
                CragSpec(
                    character = Character.TABLE,
                    ox = -side * d.range(0.36f, 0.48f), oz = d.range(0.10f, 0.24f),
                    height = d.range(0.36f, 0.48f), radiusX = d.range(0.32f, 0.40f), radiusZ = d.range(0.26f, 0.34f),
                    topRatio = d.range(0.46f, 0.58f), ridgeLen = d.range(0.12f, 0.20f), yaw = yaw + side * 0.42f,
                    leanDir = 0f, leanAmt = 0.02f,
                    saddleDip = 0f, crownTiltX = d.range(-0.04f, 0.04f), crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 5, facetSharpness = 0.72f,
                    joints = makeJoints(2, 0.20f), ledges = makeLedges(2, 0.16f),
                    noiseSeed = seedInt(), farBias = 0.05f,
                ),
                // P4: Leaning rock slab jutting sharply out of the flank.
                CragSpec(
                    character = Character.LEANING_CLIFF,
                    ox = -side * d.range(0.18f, 0.30f), oz = -d.range(0.18f, 0.30f),
                    height = d.range(0.34f, 0.48f), radiusX = d.range(0.20f, 0.28f), radiusZ = d.range(0.18f, 0.24f),
                    topRatio = d.range(0.32f, 0.44f), ridgeLen = d.range(0.06f, 0.12f), yaw = yaw - side * 0.5f,
                    leanDir = if (side > 0f) PI.toFloat() - 0.35f else 0.35f, leanAmt = d.range(0.16f, 0.24f),
                    saddleDip = 0f, crownTiltX = side * 0.07f, crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 5, facetSharpness = 0.85f,
                    joints = makeJoints(2, 0.22f), ledges = makeLedges(1, 0.18f),
                    noiseSeed = seedInt(), farBias = 0.42f,
                ),
            )
            Character.TABLE -> listOf(
                // P0: Broad fractured mesa cliff with stepped caprock ledges and deep vertical fissures.
                CragSpec(
                    character = Character.TABLE,
                    ox = -side * d.range(0.08f, 0.16f), oz = d.range(0.02f, 0.10f),
                    height = 1.0f, radiusX = d.range(0.46f, 0.56f), radiusZ = d.range(0.34f, 0.42f),
                    topRatio = d.range(0.54f, 0.66f), ridgeLen = d.range(0.24f, 0.34f), yaw = yaw,
                    leanDir = side * 0.2f, leanAmt = d.range(0.03f, 0.07f),
                    saddleDip = 0f, crownTiltX = d.range(-0.05f, 0.05f), crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 6, facetSharpness = 0.80f,
                    joints = makeJoints(4, 0.26f), ledges = makeLedges(3, 0.16f),
                    noiseSeed = seedInt(), farBias = 0f,
                ),
                // P1: Offset rear cliff wall creating a deep shadowed chasm behind P0.
                CragSpec(
                    character = Character.TABLE,
                    ox = side * d.range(0.16f, 0.28f), oz = -d.range(0.14f, 0.24f),
                    height = d.range(0.80f, 0.90f), radiusX = d.range(0.36f, 0.44f), radiusZ = d.range(0.28f, 0.36f),
                    topRatio = d.range(0.48f, 0.60f), ridgeLen = d.range(0.18f, 0.26f), yaw = yaw + side * 0.22f,
                    leanDir = 0f, leanAmt = 0.03f,
                    saddleDip = 0f, crownTiltX = d.range(-0.05f, 0.05f), crownTiltZ = d.range(-0.04f, 0.04f),
                    facets = 6, facetSharpness = 0.78f,
                    joints = makeJoints(3, 0.24f), ledges = makeLedges(2, 0.18f),
                    noiseSeed = seedInt(), farBias = 0.38f,
                ),
                // P2: Tall fractured sentinel pinnacle standing off the cliff corner.
                CragSpec(
                    character = Character.NEEDLE,
                    ox = side * d.range(0.46f, 0.56f), oz = d.range(0.06f, 0.18f),
                    height = d.range(0.64f, 0.78f), radiusX = d.range(0.22f, 0.28f), radiusZ = d.range(0.20f, 0.26f),
                    topRatio = d.range(0.26f, 0.38f), ridgeLen = d.range(0.06f, 0.10f), yaw = yaw - side * 0.4f,
                    leanDir = side * 0.45f, leanAmt = d.range(0.06f, 0.12f),
                    saddleDip = 0f, crownTiltX = d.range(-0.06f, 0.06f), crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 5, facetSharpness = 0.84f,
                    joints = makeJoints(2, 0.24f), ledges = makeLedges(2, 0.18f),
                    noiseSeed = seedInt(), farBias = 0.14f,
                ),
                // P3: Broad lower mossy terrace block.
                CragSpec(
                    character = Character.TABLE,
                    ox = -side * d.range(0.42f, 0.52f), oz = d.range(0.12f, 0.24f),
                    height = d.range(0.40f, 0.52f), radiusX = d.range(0.30f, 0.38f), radiusZ = d.range(0.24f, 0.32f),
                    topRatio = d.range(0.52f, 0.64f), ridgeLen = d.range(0.14f, 0.22f), yaw = yaw + side * 0.35f,
                    leanDir = 0f, leanAmt = 0f,
                    saddleDip = 0f, crownTiltX = d.range(-0.03f, 0.03f), crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 5, facetSharpness = 0.75f,
                    joints = makeJoints(2, 0.18f), ledges = makeLedges(2, 0.15f),
                    noiseSeed = seedInt(), farBias = 0.06f,
                ),
                // P4: Small leaning buttress slab wedged into the front-side base.
                CragSpec(
                    character = Character.LEANING_CLIFF,
                    ox = side * d.range(0.14f, 0.24f), oz = d.range(0.24f, 0.34f),
                    height = d.range(0.28f, 0.40f), radiusX = d.range(0.20f, 0.26f), radiusZ = d.range(0.16f, 0.22f),
                    topRatio = d.range(0.36f, 0.48f), ridgeLen = d.range(0.06f, 0.10f), yaw = yaw + side * 0.6f,
                    leanDir = if (side > 0f) 0.25f else PI.toFloat() - 0.25f, leanAmt = d.range(0.14f, 0.22f),
                    saddleDip = 0f, crownTiltX = -side * 0.06f, crownTiltZ = 0.02f,
                    facets = 5, facetSharpness = 0.85f,
                    joints = makeJoints(2, 0.20f), ledges = makeLedges(1, 0.16f),
                    noiseSeed = seedInt(), farBias = 0f,
                ),
            )
            Character.SADDLE -> listOf(
                // P0: Master crag pillar on one side of the twin-peak col.
                CragSpec(
                    character = Character.NEEDLE,
                    ox = -side * d.range(0.30f, 0.40f), oz = d.range(0.0f, 0.10f),
                    height = 1.0f, radiusX = d.range(0.34f, 0.42f), radiusZ = d.range(0.30f, 0.38f),
                    topRatio = d.range(0.26f, 0.38f), ridgeLen = d.range(0.14f, 0.22f), yaw = yaw,
                    leanDir = if (side > 0f) PI.toFloat() - 0.2f else 0.2f, leanAmt = d.range(0.06f, 0.12f),
                    saddleDip = 0f, crownTiltX = side * 0.06f, crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 6, facetSharpness = 0.78f,
                    joints = makeJoints(3, 0.24f), ledges = makeLedges(3, 0.17f),
                    noiseSeed = seedInt(), farBias = 0.04f,
                ),
                // P1: Companion peak pillar across the deep saddle col.
                CragSpec(
                    character = Character.TABLE,
                    ox = side * d.range(0.32f, 0.44f), oz = -d.range(0.06f, 0.16f),
                    height = d.range(0.76f, 0.88f), radiusX = d.range(0.30f, 0.38f), radiusZ = d.range(0.28f, 0.34f),
                    topRatio = d.range(0.34f, 0.46f), ridgeLen = d.range(0.12f, 0.20f), yaw = yaw + side * 0.28f,
                    leanDir = if (side > 0f) 0.25f else PI.toFloat() - 0.25f, leanAmt = d.range(0.05f, 0.10f),
                    saddleDip = 0f, crownTiltX = -side * 0.06f, crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 6, facetSharpness = 0.78f,
                    joints = makeJoints(3, 0.22f), ledges = makeLedges(2, 0.18f),
                    noiseSeed = seedInt(), farBias = 0.28f,
                ),
                // P2: Deep terraced col bridge connecting the two peaks.
                CragSpec(
                    character = Character.SADDLE,
                    ox = 0f, oz = d.range(0.02f, 0.12f),
                    height = d.range(0.46f, 0.58f), radiusX = d.range(0.42f, 0.52f), radiusZ = d.range(0.28f, 0.36f),
                    topRatio = d.range(0.48f, 0.60f), ridgeLen = d.range(0.26f, 0.36f), yaw = yaw,
                    leanDir = 0f, leanAmt = 0.02f,
                    saddleDip = d.range(0.22f, 0.34f), crownTiltX = 0f, crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 6, facetSharpness = 0.72f,
                    joints = makeJoints(3, 0.20f), ledges = makeLedges(2, 0.15f),
                    noiseSeed = seedInt(), farBias = 0.10f,
                ),
                // P3: Lower flank crag.
                CragSpec(
                    character = Character.TABLE,
                    ox = side * d.range(0.44f, 0.54f), oz = d.range(0.18f, 0.28f),
                    height = d.range(0.36f, 0.48f), radiusX = d.range(0.26f, 0.34f), radiusZ = d.range(0.22f, 0.28f),
                    topRatio = d.range(0.42f, 0.54f), ridgeLen = d.range(0.10f, 0.16f), yaw = yaw + side * 0.5f,
                    leanDir = 0f, leanAmt = 0.03f,
                    saddleDip = 0f, crownTiltX = d.range(-0.04f, 0.04f), crownTiltZ = 0f,
                    facets = 5, facetSharpness = 0.76f,
                    joints = makeJoints(2, 0.20f), ledges = makeLedges(2, 0.16f),
                    noiseSeed = seedInt(), farBias = 0f,
                ),
                // P4: Leaning spur slab behind the saddle.
                CragSpec(
                    character = Character.LEANING_CLIFF,
                    ox = -side * d.range(0.24f, 0.36f), oz = -d.range(0.20f, 0.30f),
                    height = d.range(0.34f, 0.46f), radiusX = d.range(0.22f, 0.28f), radiusZ = d.range(0.18f, 0.24f),
                    topRatio = d.range(0.30f, 0.42f), ridgeLen = d.range(0.08f, 0.12f), yaw = yaw - side * 0.45f,
                    leanDir = if (side > 0f) PI.toFloat() - 0.3f else 0.3f, leanAmt = d.range(0.16f, 0.24f),
                    saddleDip = 0f, crownTiltX = side * 0.06f, crownTiltZ = 0f,
                    facets = 5, facetSharpness = 0.82f,
                    joints = makeJoints(2, 0.22f), ledges = makeLedges(1, 0.16f),
                    noiseSeed = seedInt(), farBias = 0.40f,
                ),
            )
            Character.LEANING_CLIFF -> listOf(
                // P0: Dramatic overhanging cantilevered cliff pillar.
                CragSpec(
                    character = Character.LEANING_CLIFF,
                    ox = -side * d.range(0.10f, 0.18f), oz = d.range(0.02f, 0.10f),
                    height = 1.0f, radiusX = d.range(0.38f, 0.46f), radiusZ = d.range(0.32f, 0.40f),
                    topRatio = d.range(0.38f, 0.50f), ridgeLen = d.range(0.16f, 0.24f), yaw = yaw,
                    leanDir = if (side > 0f) 0.12f else PI.toFloat() - 0.12f, leanAmt = d.range(0.28f, 0.38f),
                    saddleDip = 0f, crownTiltX = side * 0.07f, crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 6, facetSharpness = 0.82f,
                    joints = makeJoints(3, 0.26f), ledges = makeLedges(3, 0.17f),
                    noiseSeed = seedInt(), farBias = 0f,
                ),
                // P1: Split steep companion slab sheared off the back-side of the overhang.
                CragSpec(
                    character = Character.LEANING_CLIFF,
                    ox = -side * d.range(0.34f, 0.46f), oz = -d.range(0.10f, 0.20f),
                    height = d.range(0.72f, 0.84f), radiusX = d.range(0.26f, 0.34f), radiusZ = d.range(0.24f, 0.30f),
                    topRatio = d.range(0.32f, 0.44f), ridgeLen = d.range(0.10f, 0.16f), yaw = yaw - side * 0.25f,
                    leanDir = if (side > 0f) 0.20f else PI.toFloat() - 0.20f, leanAmt = d.range(0.16f, 0.24f),
                    saddleDip = 0f, crownTiltX = side * 0.06f, crownTiltZ = d.range(-0.03f, 0.03f),
                    facets = 5, facetSharpness = 0.84f,
                    joints = makeJoints(2, 0.24f), ledges = makeLedges(2, 0.18f),
                    noiseSeed = seedInt(), farBias = 0.34f,
                ),
                // P2: Counter-buttress pillar anchoring the cliff mass.
                CragSpec(
                    character = Character.NEEDLE,
                    ox = side * d.range(0.34f, 0.46f), oz = d.range(0.08f, 0.20f),
                    height = d.range(0.52f, 0.66f), radiusX = d.range(0.26f, 0.34f), radiusZ = d.range(0.24f, 0.30f),
                    topRatio = d.range(0.28f, 0.40f), ridgeLen = d.range(0.08f, 0.14f), yaw = yaw + side * 0.40f,
                    leanDir = if (side > 0f) PI.toFloat() - 0.2f else 0.2f, leanAmt = d.range(0.06f, 0.12f),
                    saddleDip = 0f, crownTiltX = -side * 0.05f, crownTiltZ = 0f,
                    facets = 5, facetSharpness = 0.80f,
                    joints = makeJoints(2, 0.22f), ledges = makeLedges(2, 0.18f),
                    noiseSeed = seedInt(), farBias = 0.12f,
                ),
                // P3: Terraced mossy bench at the base of the cliff.
                CragSpec(
                    character = Character.TABLE,
                    ox = -side * d.range(0.38f, 0.50f), oz = d.range(0.16f, 0.26f),
                    height = d.range(0.34f, 0.46f), radiusX = d.range(0.28f, 0.36f), radiusZ = d.range(0.22f, 0.30f),
                    topRatio = d.range(0.48f, 0.60f), ridgeLen = d.range(0.12f, 0.18f), yaw = yaw - side * 0.3f,
                    leanDir = 0f, leanAmt = 0.02f,
                    saddleDip = 0f, crownTiltX = 0f, crownTiltZ = 0f,
                    facets = 5, facetSharpness = 0.74f,
                    joints = makeJoints(2, 0.18f), ledges = makeLedges(1, 0.16f),
                    noiseSeed = seedInt(), farBias = 0.04f,
                ),
                // P4: Small tilted rock tooth beneath the overhanging prow.
                CragSpec(
                    character = Character.LEANING_CLIFF,
                    ox = side * d.range(0.16f, 0.26f), oz = -d.range(0.16f, 0.26f),
                    height = d.range(0.28f, 0.40f), radiusX = d.range(0.18f, 0.24f), radiusZ = d.range(0.16f, 0.22f),
                    topRatio = d.range(0.30f, 0.42f), ridgeLen = d.range(0.06f, 0.10f), yaw = yaw + side * 0.5f,
                    leanDir = if (side > 0f) 0.15f else PI.toFloat() - 0.15f, leanAmt = d.range(0.16f, 0.24f),
                    saddleDip = 0f, crownTiltX = side * 0.05f, crownTiltZ = 0f,
                    facets = 5, facetSharpness = 0.84f,
                    joints = makeJoints(2, 0.20f), ledges = makeLedges(1, 0.15f),
                    noiseSeed = seedInt(), farBias = 0.36f,
                ),
            )
        }
    }

    /**
     * Builds non-uniform ring depths with crisp paired horizontal step ledges at the pillar's
     * uneven [CragSpec.ledges] elevations: vertical cliff risers between steps, real flat/tilted
     * shelves at each ledge.
     */
    private fun buildRingDefs(spec: CragSpec, rings: Int): List<RingDef> {
        val total = max(4, rings)
        val uList = ArrayList<Float>(total + 1)
        val isCrease = BooleanArray(total + 1)
        val isLip = BooleanArray(total + 1)
        val ledgeStepAt = FloatArray(total + 1)

        // Start from evenly distributed anchors, then snap pairs of adjacent rings to each ledge.
        for (i in 0..total) {
            uList.add(if (i == 0) 0.0f else i.toFloat() / total)
        }

        val activeLedges = if (total >= 10) spec.ledges else if (total >= 7) spec.ledges.take(2) else spec.ledges.take(1)
        var lastUsed = 1
        for (ledge in activeLedges) {
            val targetIdx = (ledge.u * total).toInt().coerceIn(lastUsed + 1, total - 3)
            if (targetIdx + 1 >= total - 1) continue
            uList[targetIdx] = ledge.u
            uList[targetIdx + 1] = (ledge.u + 0.022f).coerceAtMost(0.90f)
            isCrease[targetIdx] = true
            isLip[targetIdx + 1] = true
            ledgeStepAt[targetIdx + 1] = ledge.stepOut
            lastUsed = targetIdx + 1
        }
        // Keep u strictly monotonic.
        for (i in 1 until total) {
            if (uList[i] <= uList[i - 1] + 0.008f) uList[i] = min(0.95f, uList[i - 1] + 0.012f)
        }
        uList[total] = 1.0f

        // Accumulate radius step-outs so each tier drops steeply (vertical cliff) and steps outward at ledges.
        val totalStep = ledgeStepAt.sum()
        val steepDrop = (1f - spec.topRatio - totalStep * 0.72f).coerceAtLeast(0.10f)
        var accStep = 0f
        return List(total + 1) { i ->
            val u = uList[i]
            accStep += ledgeStepAt[i] * 0.72f
            // Steep vertical cliff tiers with slight flare near the grounded foot apron.
            val gradual = steepDrop * (0.28f * u + 0.72f * u.pow(1.65f))
            val tierR = (spec.topRatio + accStep + gradual).coerceIn(0.18f, 1.18f)
            val shelfBand = if (isLip[i]) 1f else if (isCrease[i]) 0.5f else 0f
            RingDef(u, tierR, if (isCrease[i]) 1f else 0f, if (isLip[i]) 1f else 0f, shelfBand)
        }
    }

    private fun wrapAngle(a: Float): Float {
        var x = (a + PI.toFloat()) % TURN
        if (x < 0f) x += TURN
        return x - PI.toFloat()
    }

    /** Evaluates one 3D point on [spec] at [ring] and azimuth [theta] (CCW from above). */
    private fun evalCrag(spec: CragSpec, ring: RingDef, theta: Float, ringIdx: Int): EvalPoint {
        val u = ring.u
        val ca = cos(theta)
        val sa = -sin(theta)
        val seed = spec.noiseSeed

        // Broken craggy crown profile (asymmetric fractured teeth & tilted caprock — never a smooth cone).
        val crownNoise = Noise.ridged(ca * 3.4f + 4.2f, sa * 2.1f + seed * 0.13f, seed, 3)
        val crownStep = if (ca > 0.18f) 0.05f else if (ca < -0.35f) -0.07f else 0.0f
        val saddleCut = if (spec.saddleDip > 0f) {
            spec.saddleDip * (1f - min(1f, abs(ca) / 0.65f)).pow(1.35f)
        } else 0f
        val crownTilt = (ca * spec.crownTiltX + sa * spec.crownTiltZ) * (1f - u).pow(1.5f)
        val crownVar = (0.94f + 0.14f * (crownNoise - 0.5f) + crownStep - saddleCut).coerceIn(0.55f, 1.07f)

        // Polygonal faceted cross-section: flattens arcs between angular rock corners so cliff faces are planar.
        val sector = TURN / spec.facets
        val shifted = theta + (seed % 31) * 0.19f
        val localA = wrapAngle(shifted - kotlin.math.floor((shifted + sector * 0.5f) / sector) * sector)
        val polyR = (1f / max(0.72f, cos(localA))).coerceAtMost(1.24f)
        val faceted = Painter.mix(1f, polyR, spec.facetSharpness)
        // Corner ridge highlight: 1 right on the sharp vertical facet corners, 0 in the flat face middle.
        val cornerVal = Painter.step(0.52f, 0.96f, abs(localA) / (sector * 0.5f))

        // Deep narrow vertical joint clefts carving inward along the pillar walls.
        var cleftVal = 0f
        var cleftCut = 0f
        val cleftEnv = Painter.step(0.0f, 0.09f, u) * Painter.step(1.0f, 0.80f, u)
        for (joint in spec.joints) {
            if (u < joint.startU) continue
            val jEnv = Painter.step(joint.startU, joint.startU + 0.08f, u) * cleftEnv
            val aCenter = joint.angle + joint.drift * u
            val da = abs(wrapAngle(theta - aCenter))
            if (da < joint.halfWidth) {
                // Crisp V-notch fracture profile (sharp crease at bottom, crisp shoulders at edges).
                val v = 1f - da / joint.halfWidth
                val notch = v.pow(1.25f) * jEnv
                cleftVal = max(cleftVal, notch)
                cleftCut = max(cleftCut, notch * joint.depth)
            }
        }

        // Rock roughness (angular chiseled relief, restrained so planes stay readable and never noisy).
        val rockNoise = Noise.ridged(ca * 2.1f + u * 1.4f + seed * 0.17f, sa * 2.1f - u * 1.1f, seed + 41, 2)
        // Concave grounded apron only near the very bottom (u > 0.84) so the solid rock footprint stays compact.
        val apron = 1f + 0.14f * Painter.step(0.84f, 1.0f, u)
        val radialMod = (faceted * (0.90f + 0.16f * rockNoise) - cleftCut) * apron

        val ridgeSpan = spec.ridgeLen * 0.5f * (1f - 0.35f * u)
        val rx = spec.radiusX * ring.tierR * radialMod
        val rz = spec.radiusZ * ring.tierR * radialMod
        var lx = ca * (ridgeSpan + rx * (1f - 0.15f * (1f - u)))
        var lz = sa * rz

        // Overhang / leaning slab shear (clean tilted strata without flipping faces).
        if (spec.leanAmt > 0f) {
            val lift = (1f - u).coerceAtLeast(0f).pow(1.12f)
            val undercut = if (spec.character == Character.LEANING_CLIFF) {
                val facingCliff = (ca * cos(spec.leanDir) + sa * sin(spec.leanDir)).coerceAtLeast(0f)
                -facingCliff * spec.leanAmt * 0.36f * sin(u * PI.toFloat()).coerceAtLeast(0f).pow(1.25f)
            } else 0f
            lx += cos(spec.leanDir) * (spec.leanAmt * lift + undercut)
            lz += sin(spec.leanDir) * (spec.leanAmt * lift + undercut)
        }

        // Ledge dipping tilt gives each rock shelf a natural geological dip angle instead of a flat pancake.
        var ledgeDipY = 0f
        for (l in spec.ledges) {
            val nearL = Painter.step(0.14f, 0.0f, abs(u - l.u))
            ledgeDipY += nearL * l.tilt * (ca * cos(l.tiltAngle) + sa * sin(l.tiltAngle)) * spec.height
        }

        val yFrac = (1f - u).pow(0.98f)
        val footEase = Painter.step(1.0f, 0.84f, u)
        val rawY = spec.height * (yFrac * Painter.mix(crownVar, 1f, u.pow(1.15f)) + crownTilt) + ledgeDipY * footEase
        val y = if (u >= 0.999f) -0.004f else (rawY * (1f - 0.90f * Painter.step(0.88f, 1.0f, u))).coerceAtLeast(-0.004f)

        val cy = cos(spec.yaw); val sy = sin(spec.yaw)
        val wx = spec.ox + lx * cy + lz * sy
        val wz = spec.oz - lx * sy + lz * cy

        val steepVal = if (ring.shelfBand > 0.6f) 0.15f else Painter.step(0.95f, 0.72f, u)
        val edgeVal = max(cornerVal * (1f - cleftVal), ring.ledgeLip * 0.85f).coerceIn(0f, 1f)
        return EvalPoint(wx, y, wz, cleftVal, edgeVal, steepVal, ring.ledgeCrease, ring.ledgeLip, ring.shelfBand, ringIdx)
    }

    /**
     * Paints one rock vertex in real mineral pigments:
     * - Warm weathered ochre sandstone on the lower/mid rock
     * - Malachite and azurite strictly as an upper mineral wash
     * - Deep ink-umber inside vertical clefts and undercut ledge creases
     * - Pale warm dry-brush highlight on protruding edges and ledge lips
     * - Rich mineral moss on horizontal ledge shelves and flat crown terraces
     * - Far-side atmospheric bluing + dissolving foot mist tone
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
        val n1 = Noise.cloud(p.x * 3.6f + 4f, p.y * 3.1f + 2f, p.z * 3.6f + spec.noiseSeed * 0.03f) - 0.5f
        val n2 = Noise.cloud(p.x * 5.2f + 11f, p.y * 2.4f, p.z * 5.2f + spec.noiseSeed * 0.07f) - 0.5f

        // 1. Base mineral rock: warm ochre sandstone below, subtle weathered stone variation across strata.
        val rockTone = (0.50f + n1 * 0.55f + (p.edgeVal - 0.5f) * 0.24f).coerceIn(0f, 1f)
        val strataBand = 0.5f + 0.5f * sin(hNorm * 19f + n1 * 2.4f + spec.noiseSeed * 0.11f)
        val coolStoneW = Painter.step(0.45f, 0.85f, strataBand) * 0.28f

        // 2. Malachite & azurite strictly as a mineral wash on the upper part (never coating the lower rock!).
        val washH = hNorm + n1 * 0.16f
        val malachiteW = Painter.step(0.42f, 0.72f, washH) * (0.52f + 0.24f * (1f - p.steepVal * 0.45f))
        val azuriteW = Painter.step(0.64f, 0.94f, washH + n2 * 0.14f) * 0.58f

        // 3. Directional painterly texture modulation baked into rock strata:
        //    steep faces get crisp diagonal axe-cut value steps; gentler lower slopes get fine vertical hemp-fibre lines.
        val axePhase = (p.x * 8.5f + p.z * 8.5f) * 0.75f + p.y * 5.5f + spec.noiseSeed * 0.23f
        val axeCut = Painter.step(0.54f, 0.82f, Noise.value(axePhase, p.y * 7.0f, p.z * 5.0f)) * p.steepVal * 0.24f
        val hempPhase = Noise.ridged(p.x * 11f + p.z * 11f, p.y * 2.4f, spec.noiseSeed + 91, 2)
        val hempStroke = Painter.step(0.62f, 0.88f, hempPhase) * (1f - p.steepVal * 0.65f) * 0.22f

        // 4. Dark ink in deep vertical clefts and right under ledge overhangs.
        val cleftDark = (p.cleftVal * 0.78f + p.ledgeCrease * 0.48f).coerceIn(0f, 0.88f) * Painter.step(0.03f, 0.16f, hNorm)

        // 5. Pale light-catching stone on protruding vertical ridges and sharp ledge lips.
        val paleEdge = (p.edgeVal * 0.34f + p.ledgeLip * 0.24f).coerceIn(0f, 0.46f) * Painter.step(0.08f, 0.24f, hNorm)

        // 6. Moss clinging to horizontal ledge shelves and crown terraces (never scattered on sheer walls!).
        val flatUp = Painter.step(0.42f, 0.78f, nyHint)
        val mossPatch = Painter.step(-0.18f, 0.28f, n2 + 0.14f)
        val mossW = if (isShelf || isCrown) {
            ((0.55f + 0.35f * mossPatch) * Painter.step(0.08f, 0.22f, hNorm) * (1f - p.cleftVal * 0.6f)).coerceIn(0f, 0.86f)
        } else {
            (flatUp * mossPatch * 0.48f * Painter.step(0.14f, 0.30f, hNorm)).coerceIn(0f, 0.55f)
        }

        // 7. Air: far side of the peak (negative local z + rear pillar bias) turns paler and bluer;
        //    very foot softens into rising mist so no harsh dark seam meets the ground or water.
        val farSide = (Painter.step(0.42f, -0.48f, p.z) * 0.72f + spec.farBias * 0.48f).coerceIn(0f, 1f)
        val farAirW = farSide * (0.20f + 0.22f * Painter.step(0.15f, 0.85f, hNorm))
        val footMistW = Painter.step(0.18f, 0.0f, hNorm) * 0.52f

        for (k in 0..2) {
            // Warm ochre mineral rock base.
            var c = Painter.mix(ROCK_OCHRE_MID[k], ROCK_OCHRE_WARM[k], rockTone)
            c = Painter.mix(c, ROCK_STONE_COOL[k], coolStoneW)

            // Delicate upper mineral wash of malachite then azurite (warm rock still breathes underneath).
            val mal = Painter.mix(MALACHITE_DEEP[k], MALACHITE[k], 0.45f + 0.38f * p.edgeVal + n2 * 0.25f)
            c = Painter.mix(c, mal, malachiteW)
            val az = Painter.mix(AZURITE_DEEP[k], AZURITE[k], 0.42f + 0.38f * p.edgeVal + n1 * 0.22f)
            c = Painter.mix(c, az, azuriteW)

            // Moss on horizontal ledges and stepped shoulders.
            val mossCol = Painter.mix(MOSS_DEEP[k], Painter.mix(MOSS_LEDGE[k], MOSS_WARM[k], 0.45f + n1 * 0.4f), 0.55f + 0.35f * p.edgeVal)
            c = Painter.mix(c, mossCol, mossW)

            // Pale light-catching edges along vertical joint corners and ledge lips.
            c = Painter.mix(c, ROCK_PALE_EDGE[k], paleEdge * (1f - mossW * 0.6f))

            // Baked axe-cut & hemp-fibre tonal grain.
            c = Painter.mix(c, CLEFT_UMBER[k], axeCut)
            c = Painter.mix(c, CLEFT_INK[k], hempStroke)

            // Deep dark ink inside vertical clefts & undercut creases (softer on the far airy side).
            val creviceCol = Painter.mix(CLEFT_UMBER[k], CLEFT_INK[k], 0.45f + 0.40f * hNorm)
            c = Painter.mix(c, creviceCol, cleftDark * (1f - farSide * 0.38f))

            // Far side aerial bluing (paler and bluer than near face for monumental scale).
            c = Painter.mix(c, AIR_BLUE[k], farAirW)

            // Soft pale foot dissolving into ground mist.
            c = Painter.mix(c, FOOT_MIST_TINT[k], footMistW)

            out[k] = c.coerceIn(0f, 1f)
        }
    }

    /**
     * Builds one closed rock pillar using **split hard-edge faceted quads** across vertical ridges,
     * deep clefts, horizontal ledge shelves, and the broken rocky crown. Splitting vertices per
     * structural strip/quad prevents Gouraud normal-averaging from turning sharp rock faces into
     * smooth plastic cones, while `Contours.of` welds coincident positions for watertight outlines.
     */
    private fun MeshBuffer.buildFacetedCragMesh(skin: Skin, peakH: Float) {
        val spec = skin.spec
        val rings = skin.rings
        val sides = skin.sides
        val grid = skin.grid
        val colA = FloatArray(3)
        val colB = FloatArray(3)
        val colC = FloatArray(3)
        val colD = FloatArray(3)

        fun faceNormalY(a: EvalPoint, b: EvalPoint, c: EvalPoint): Float {
            val ux = b.x - a.x; val uy = b.y - a.y; val uz = b.z - a.z
            val vx = c.x - a.x; val vy = c.y - a.y; val vz = c.z - a.z
            val nx = uy * vz - uz * vy
            val ny = uz * vx - ux * vz
            val nz = ux * vy - uy * vx
            val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-7f)
            return ny / len
        }

        // 1. Side cliff walls and horizontal ledge shelves: emit each rock facet quad with its own
        // crisp normals (split across horizontal ledges and across vertical cliff columns so sun-facing
        // and shadow-facing facets break sharply like real fractured stone!).
        for (i in 0 until rings) {
            val isShelf = skin.ringDefs[i].ledgeCrease > 0.5f && skin.ringDefs[i + 1].ledgeLip > 0.5f
            for (s in 0 until sides) {
                val t = (s + 1) % sides
                val upS = grid[i][s]
                val upT = grid[i][t]
                val loS = grid[i + 1][s]
                val loT = grid[i + 1][t]
                val ny = faceNormalY(upS, loS, loT)
                val shelfHere = isShelf || ny > 0.52f

                paintVertex(upS, spec, peakH, ny, shelfHere, false, colA)
                paintVertex(loS, spec, peakH, ny, shelfHere, false, colB)
                paintVertex(loT, spec, peakH, ny, shelfHere, false, colC)
                paintVertex(upT, spec, peakH, ny, shelfHere, false, colD)

                color(colA[0], colA[1], colA[2]); val va = vertex(upS.x, upS.y, upS.z)
                color(colB[0], colB[1], colB[2]); val vb = vertex(loS.x, loS.y, loS.z)
                color(colC[0], colC[1], colC[2]); val vc = vertex(loT.x, loT.y, loT.z)
                color(colD[0], colD[1], colD[2]); val vd = vertex(upT.x, upT.y, upT.z)

                if ((i and 1) == 0) {
                    triangle(va, vb, vc)
                    triangle(va, vc, vd)
                } else {
                    triangle(va, vb, vd)
                    triangle(vd, vb, vc)
                }
            }
        }

        // 2. Broken faceted rocky crown cap (split from side walls so top faces catch sky light & moss cleanly).
        val topRing = IntArray(sides)
        for (s in 0 until sides) {
            val pt = grid[0][s]
            paintVertex(pt, spec, peakH, nyHint = 0.88f, isShelf = false, isCrown = true, colA)
            color(colA[0], colA[1], colA[2])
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

        // 3. Paper-thin closed base cap at y = -0.004f preserving strictly positive closed signed volume.
        val footRing = IntArray(sides)
        for (s in 0 until sides) {
            val pt = grid[rings][s]
            paintVertex(pt, spec, peakH, nyHint = -1f, isShelf = false, isCrown = false, colA)
            color(colA[0], colA[1], colA[2])
            footRing[s] = vertex(pt.x, pt.y, pt.z)
        }
        val footCenter = EvalPoint(spec.ox, -0.004f, spec.oz, 0f, 0f, 0f, 0f, 0f, 0f, rings)
        paintVertex(footCenter, spec, peakH, nyHint = -1f, isShelf = false, isCrown = false, colA)
        color(colA[0], colA[1], colA[2])
        val bottom = vertex(spec.ox, -0.004f, spec.oz)
        for (s in 0 until sides) {
            val t = (s + 1) % sides
            triangle(bottom, footRing[t], footRing[s])
        }
    }

    /**
     * Lays Chinese painter's *cunfa* texture strokes directly on the triangulated faces of [skin]:
     * - Steep cliff faces: **axe-cut strokes (*fupi cun*)** — broad chisel-edged diagonal patches
     *   sharp on the leading cut and tapering across the facet.
     * - Gentler flanks and lower slopes: **hemp-fibre strokes (*pima cun*)** — long parallel
     *   slender strokes running down the slope grain.
     * Emitted into `solid(line = 0f)` so they face outward, catch world lighting, share the single
     * rock draw call, and stay strictly inside the rock silhouette.
     */
    private fun MeshBuffer.addCunfaStrokes(skin: Skin, count: Int, d: Dice) {
        val rings = skin.rings
        val sides = skin.sides
        val grid = skin.grid
        if (rings < 3 || sides < 6) return
        val nrm = FloatArray(3)
        val cDark = FloatArray(3)
        val cFade = FloatArray(3)

        fun faceBasis(a: EvalPoint, b: EvalPoint, c: EvalPoint, outN: FloatArray): Boolean {
            val ux = b.x - a.x; val uy = b.y - a.y; val uz = b.z - a.z
            val vx = c.x - a.x; val vy = c.y - a.y; val vz = c.z - a.z
            val nx = uy * vz - uz * vy
            val ny = uz * vx - ux * vz
            val nz = ux * vy - uy * vx
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len < 1e-5f) return false
            outN[0] = nx / len; outN[1] = ny / len; outN[2] = nz / len
            return true
        }

        for (n in 0 until count) {
            val i = 1 + (d.next() * (rings - 2)).toInt().coerceIn(0, rings - 3)
            val s = (d.next() * sides).toInt().coerceIn(0, sides - 1)
            val t = (s + 1) % sides
            val upS = grid[i][s]; val upT = grid[i][t]
            val loS = grid[i + 1][s]; val loT = grid[i + 1][t]
            // Skip flat horizontal moss ledges and very low ground-buried foot quads.
            if (skin.ringDefs[i].ledgeCrease > 0.5f && skin.ringDefs[i + 1].ledgeLip > 0.5f) continue
            val midY = (upS.y + loS.y + upT.y + loT.y) * 0.25f
            if (midY < 0.11f) continue
            if (!faceBasis(upS, loS, loT, nrm)) continue
            if (nrm[1] > 0.58f) continue // horizontal shelf — moss belongs here, not axe cuts

            val isSteep = nrm[1] < 0.30f && midY > 0.20f
            // Soften strokes on the far airy side of the peak so near faces stay crisp and far faces recede.
            val midZ = (upS.z + loS.z + upT.z + loT.z) * 0.25f
            val farFade = (Painter.step(0.35f, -0.45f, midZ) * 0.60f + skin.spec.farBias * 0.45f).coerceIn(0f, 0.78f)
            val baseInk = if (isSteep) {
                if (midY < 0.52f) INK_AXE_WARM else INK_AXE
            } else INK_HEMP
            for (k in 0..2) {
                cDark[k] = Painter.mix(baseInk[k], AIR_BLUE[k], farFade * 0.65f)
                cFade[k] = Painter.mix(
                    Painter.mix(ROCK_OCHRE_MID[k], MALACHITE_DEEP[k], Painter.step(0.45f, 0.78f, midY)),
                    AIR_BLUE[k],
                    farFade * 0.55f,
                )
            }

            // Bilinear point inside this rock quad, lifted slightly along the exact face normal.
            fun quadPt(fu: Float, fv: Float): FloatArray {
                val u1 = fu.coerceIn(0.06f, 0.94f)
                val v1 = fv.coerceIn(0.06f, 0.94f)
                val tx = upS.x + (upT.x - upS.x) * u1
                val ty = upS.y + (upT.y - upS.y) * u1
                val tz = upS.z + (upT.z - upS.z) * u1
                val bx = loS.x + (loT.x - loS.x) * u1
                val by = loS.y + (loT.y - loS.y) * u1
                val bz = loS.z + (loT.z - loS.z) * u1
                return floatArrayOf(
                    tx + (bx - tx) * v1 + nrm[0] * STROKE_LIFT,
                    ty + (by - ty) * v1 + nrm[1] * STROKE_LIFT,
                    tz + (bz - tz) * v1 + nrm[2] * STROKE_LIFT,
                )
            }

            if (isSteep) {
                // Axe-cut stroke (fupi cun): broad diagonal chisel quad, sharp dark cut on one edge,
                // tapering to stone on the opposite side.
                val u0 = d.range(0.10f, 0.42f)
                val u1 = (u0 + d.range(0.32f, 0.52f)).coerceAtMost(0.92f)
                val v0 = d.range(0.08f, 0.34f)
                val v1 = (v0 + d.range(0.40f, 0.62f)).coerceAtMost(0.92f)
                val slant = d.range(0.12f, 0.26f) * if ((n and 1) == 0) 1f else -1f

                val pA = quadPt(u0, v0)
                val pB = quadPt((u0 + slant).coerceIn(0.08f, 0.90f), v1)
                val pC = quadPt((u1 + slant * 0.7f).coerceIn(0.12f, 0.94f), (v1 - 0.12f).coerceAtLeast(v0 + 0.16f))
                val pD = quadPt(u1, (v0 + 0.14f).coerceAtMost(v1 - 0.10f))

                // Ensure outward winding matches the host quad normal nrm.
                val e1x = pB[0] - pA[0]; val e1y = pB[1] - pA[1]; val e1z = pB[2] - pA[2]
                val e2x = pC[0] - pA[0]; val e2y = pC[1] - pA[1]; val e2z = pC[2] - pA[2]
                val cx = e1y * e2z - e1z * e2y; val cy = e1z * e2x - e1x * e2z; val cz = e1x * e2y - e1y * e2x
                val flip = cx * nrm[0] + cy * nrm[1] + cz * nrm[2] < 0f

                color(cDark[0], cDark[1], cDark[2]); val va = vertex(pA[0], pA[1], pA[2])
                color(cDark[0], cDark[1], cDark[2]); val vb = vertex(pB[0], pB[1], pB[2])
                color(cFade[0], cFade[1], cFade[2]); val vc = vertex(pC[0], pC[1], pC[2])
                color(cFade[0], cFade[1], cFade[2]); val vd = vertex(pD[0], pD[1], pD[2])
                if (!flip) {
                    triangle(va, vb, vc); triangle(va, vc, vd)
                } else {
                    triangle(va, vc, vb); triangle(va, vd, vc)
                }
            } else {
                // Hemp-fibre strokes (pima cun): pair of slender parallel fibrous brush strokes flowing down the slope.
                val uBase = d.range(0.18f, 0.72f)
                val slant = d.range(-0.14f, 0.14f)
                for (fiber in 0..1) {
                    val uc = (uBase + (fiber - 0.5f) * 0.18f).coerceIn(0.14f, 0.86f)
                    val hw = 0.042f
                    val p0 = quadPt(uc, 0.08f)
                    val p1L = quadPt(uc + slant * 0.5f - hw, 0.48f)
                    val p1R = quadPt(uc + slant * 0.5f + hw, 0.48f)
                    val p2 = quadPt(uc + slant, 0.92f)

                    val e1x = p1L[0] - p0[0]; val e1y = p1L[1] - p0[1]; val e1z = p1L[2] - p0[2]
                    val e2x = p1R[0] - p0[0]; val e2y = p1R[1] - p0[1]; val e2z = p1R[2] - p0[2]
                    val cx = e1y * e2z - e1z * e2y; val cy = e1z * e2x - e1x * e2z; val cz = e1x * e2y - e1y * e2x
                    val flip = cx * nrm[0] + cy * nrm[1] + cz * nrm[2] < 0f

                    color(cFade[0], cFade[1], cFade[2]); val v0 = vertex(p0[0], p0[1], p0[2])
                    color(cDark[0], cDark[1], cDark[2]); val vL = vertex(p1L[0], p1L[1], p1L[2])
                    color(cDark[0], cDark[1], cDark[2]); val vR = vertex(p1R[0], p1R[1], p1R[2])
                    color(cFade[0], cFade[1], cFade[2]); val v2 = vertex(p2[0], p2[1], p2[2])
                    if (!flip) {
                        triangle(v0, vL, vR); triangle(vL, v2, vR)
                    } else {
                        triangle(v0, vR, vL); triangle(vL, vR, v2)
                    }
                }
            }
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
            1f, 0f, 0.42f, MIST_WHITE, MIST_WHITE, 0.72f,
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

    /** A translucent bank of mist veiling the dissolving foot and lower clefts of a background mountain. */
    private fun addMistBank(b: ItemBuilder, d: Dice, side: Float, level: Int) {
        val count = b.pick(6, 4, 3, 2)
        val bandY = d.range(0.12f, 0.22f)
        val tilt = side * d.range(0.04f, 0.09f)
        for (i in 0 until count) {
            val f = if (count == 1) 0f else (i.toFloat() / (count - 1) - 0.5f) * 2f
            val ang = f * 0.92f + d.range(-0.10f, 0.10f)
            val dist = d.range(0.60f, 0.84f)
            val x = sin(ang) * dist
            val z = cos(ang) * dist
            val y = bandY + f * tilt + d.range(-0.03f, 0.04f)
            val h = d.range(0.24f, 0.36f)
            val w = d.range(0.68f, 0.96f)
            val sx = cos(ang); val sz = -sin(ang)
            b.sheet(
                PaintTexture.MIST,
                floatArrayOf(x, max(0.005f, y - h * 0.55f), z, x, y + h * 0.45f, z),
                sx, sz, w, MIST_WHITE, MIST_WHITE, if (level < 3) 0.72f else 0.54f,
            )
        }
    }

    /** Soft wispy mist tucked gently into the lower-mid clefts of a drawn peak (never ruler-straight bars). */
    private fun addWaistMist(b: ItemBuilder, crags: List<CragSpec>, d: Dice, side: Float, level: Int) {
        val count = b.pick(4, 3, 2, 1)
        val bandY = d.range(0.24f, 0.34f)
        val tilt = side * d.range(0.02f, 0.05f)
        for (i in 0 until count) {
            val host = crags[i % min(3, crags.size)]
            val f = if (count == 1) 0f else (i.toFloat() / (count - 1) - 0.5f) * 2f
            val x = host.ox + f * 0.18f + d.range(-0.08f, 0.08f)
            val z = host.oz + host.radiusZ * d.range(0.85f, 1.15f)
            val y = (bandY + f * tilt + d.range(-0.04f, 0.05f)).coerceIn(0.14f, 0.40f)
            val w = d.range(0.46f, 0.72f)
            val h = d.range(0.11f, 0.17f)
            b.sheet(
                PaintTexture.MIST,
                floatArrayOf(x, max(0.005f, y - h * 0.50f), z, x, y + h * 0.50f, z),
                1f, 0f, w, MIST_WHITE, MIST_WHITE, if (level < 3) 0.34f else 0.26f,
            )
        }
    }

    /**
     * Layered low mist enveloping the base of every pillar so the rock rises out of soft cloud
     * and loses its foot in mist without expanding the peak's layout footprint.
     */
    private fun addFootMist(b: ItemBuilder, crags: List<CragSpec>, d: Dice, level: Int) {
        val count = b.pick(7, 5, 4, 2)
        val maxFoot = 0.96f
        for (i in 0 until count) {
            val host = crags[i % min(4, crags.size)]
            val f = if (count == 1) 0f else (i.toFloat() / (count - 1) - 0.5f) * 2f
            val x = (host.ox + f * host.radiusX * 0.75f + d.range(-0.10f, 0.10f)).coerceIn(-0.70f, 0.70f)
            val z = (host.oz + host.radiusZ * d.range(0.75f, 1.25f)).coerceIn(-0.45f, 0.72f)
            val room = sqrt(max(0f, maxFoot * maxFoot - z * z)) - abs(x)
            val width = min(d.range(0.56f, 0.88f), 2f * room)
            if (width < 0.28f) continue
            val h = d.range(0.16f, 0.28f)
            val alpha = if (level < 3) d.range(0.46f, 0.62f) else 0.42f
            b.sheet(PaintTexture.MIST, floatArrayOf(x, 0.004f, z, x, h, z), 1f, 0f, width, MIST_WHITE, MIST_WHITE, alpha)
        }
    }
}
