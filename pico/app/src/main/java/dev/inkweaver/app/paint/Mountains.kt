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
 * Seeded real-rock Chinese landscape peaks (*A Thousand Li of Rivers and Mountains* / Song
 * *qinglü shanshui*):
 *
 * Four structural characters — fractured spire, stratified table massif, twin-peak saddle, and
 * overhanging leaning cliff — built from multi-scale clusters of slender jointed rock pillars,
 * deep narrow vertical clefts, localized uneven horizontal ledges, broken craggy crowns, and
 * leaning slabs. Vertices stay smooth within each cliff plane and split cleanly at real
 * geological breaks (vertical joint corners, deep clefts, localized ledge shelves, and broken
 * crowns) so the world's single low sun carves rice-paper sunlit faces against cool silver-blue
 * shade in agreement with the sky.
 *
 * Mineral azurite and malachite sit on crowns, shoulders and ledges and stream unevenly down the
 * vertical clefts, thinning out over more than a third of each peak's height with no level line;
 * a breath of warm ochre appears only low down on sun-facing rock; dense families of fine dark
 * *cunfa* strokes follow the fall of the rock in the shade and sparse whispers in the light;
 * miniature dark-stroke far pines crown the summits for monumental scale; and layered mist veils
 * dissolve the lower third while clouds drift before one peak and behind the next.
 */
internal object Mountains {
    private const val TURN = 2f * PI.toFloat()

    enum class Character { NEEDLE, TABLE, SADDLE, LEANING_CLIFF }

    // Song mineral & rice-paper stone palette (no clay brown): pale silver-grey rock whose lit
    // faces glow nearly rice-paper, cool blue in shade, deep indigo-blue under moonlight, with
    // mineral azurite & malachite reused from the original peaks and a faint warm ochre breath
    // reserved only for exposed lower slopes.
    private val STONE_RICE = Painter.rgb(0xf0ece2)
    private val STONE_SILVER_LIGHT = Painter.rgb(0xdce1e4)
    private val STONE_SILVER = Painter.rgb(0xc2cbd1)
    private val STONE_SHADE_BLUE = Painter.rgb(0x7492b0)
    private val OCHRE_BREATH = Painter.rgb(0xdfd0ae)
    private val CREVICE_INK = Painter.rgb(0x142f44)

    private val MALACHITE_DEEP = Painter.rgb(0x1f6956)
    private val MALACHITE = Painter.rgb(0x3e936d)
    private val MALACHITE_PALE = Painter.rgb(0x6da88d)
    private val AZURITE_DEEP = Painter.rgb(0x174a7c)
    private val AZURITE = Painter.rgb(0x286ca0)
    private val AZURITE_LIGHT = Painter.rgb(0x5b96be)

    private val MOSS_DEEP = Painter.rgb(0x1a463b)
    private val MOSS_JADE = Painter.rgb(0x2f6d57)

    // Silver-blue mountain air for farther peaks and soft misty dissolution of the lower third.
    private val AIR_SILVER_BLUE = Painter.rgb(0x9bc4e8)
    private val MIST_VEIL = Painter.rgb(0xe9eef2)

    private const val STROKE_LIFT = 0.0028f

    // Cool pine-soot indigo ink for fine rock-fall cunfa families and distant summit pines.
    private val INK_STROKE_DEEP = Painter.rgb(0x182e3d)
    private val INK_STROKE_SOFT = Painter.rgb(0x466174)
    private val PINE_INK_DARK = Painter.rgb(0x13262c)
    private val PINE_INK_NEEDLE = Painter.rgb(0x1f3f3c)
    private val WATER_CORE = Painter.rgb(0xf6f3e8)
    private val WATER_EDGE = Painter.rgb(0xb8dcd6)
    private val WATER_THREAD = Painter.rgb(0x487c8e)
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

    /** Per-pillar seeded mineral wash profile so every peak wears azurite/malachite unevenly with no level line. */
    private class WashProfile(
        val base: Float,
        val span: Float,
        val tiltAngle: Float,
        val tiltAmp: Float,
        val cleftFlow: Float,
        val azuriteShare: Float,
        val jointReach: FloatArray,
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

        // Derived deterministically from noiseSeed alone so makeCrags' geometry dice stay bit-for-bit identical.
        val wash: WashProfile = run {
            val wd = Dice(abs(noiseSeed.toLong() * 31337L + 101L) + 19L)
            WashProfile(
                base = wd.range(0.54f, 0.78f),
                span = wd.range(0.38f, 0.54f),
                tiltAngle = wd.range(0f, TURN),
                tiltAmp = wd.range(0.22f, 0.34f),
                cleftFlow = wd.range(0.44f, 0.66f),
                azuriteShare = wd.range(0.28f, 0.86f),
                jointReach = FloatArray(joints.size) { wd.range(0.44f, 0.88f) },
            )
        }
    }

    private class EvalPoint(
        val x: Float,
        val y: Float,
        val z: Float,
        val theta: Float,
        val cleftVal: Float,
        val cleftRunoff: Float,
        val ledgeDrip: Float,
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
        // so Composed.mountainWidth stays consistent across all LODs while coarsest matches pre-IW-373 (<= 260 tris).
        val pillarCount = pick(crags.size, min(4, crags.size), min(3, crags.size), min(3, crags.size))
        val ringCounts = intArrayOf(
            pick(14, 10, 8, 5),
            pick(11, 9, 7, 4),
            pick(10, 8, 6, 4),
            pick(8, 7, 5, 4),
            pick(7, 6, 5, 4),
        )
        val sideCounts = intArrayOf(
            pick(16, 12, 10, 10),
            pick(14, 10, 8, 8),
            pick(12, 10, 8, 6),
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
        //    Slightly finer ink outline preserves the thin silver moonlit rim at night.
        solid(dark = -0.02f, line = pick(0.30f, 0.26f, 0.20f, 0f)) {
            for (skin in skins) buildSculptedCragMesh(skin, peakH = 1f)
        }

        // 2. Painterly brushwork & distant summit pines in one shared GRAIN solid (zero extra draw calls):
        //    - Families of fine ink strokes along the fall of the rock (dense in shade, few in light)
        //    - Small clustered ink-jade moss dabs (dian tai) along upper localized ledge lips
        //    - Small far pines as fine dark strokes crowning the summits to tell the mountain's scale
        val cunfaBudget = pick(3, 2, 1, 0)
        if (cunfaBudget > 0) {
            solid(dark = 0.06f, line = 0f) {
                val sd = Dice(abs(mixSeed % 2_000_000_000L) + 193L)
                for ((idx, skin) in skins.withIndex()) {
                    val families = when (idx) {
                        0 -> cunfaBudget * 2 + 1
                        1 -> cunfaBudget + 1
                        2 -> cunfaBudget + 1
                        else -> cunfaBudget
                    }
                    addCunfaFamilies(skin, families, sideSign, sd)
                    if (cunfaBudget >= 2 && idx < 3) addLedgeMossTufts(skin, if (idx == 0) 4 else 2, sd)
                }
                addCrownPines(skins, level, sideSign, sd)
            }
        }

        if (drawn) {
            paintDrawn(b, crags, skins, waterfall, mixSeed, sideSign, d)
            return@with
        }

        // Non-drawn landscape mountain: optional waterfall and layered valley mist/cloud ribbons.
        val featureChoice = Math.floorMod(seed + variant * 3L, 5L).toInt()
        val hasWaterfall = level < 3 && (featureChoice == 1 || featureChoice == 3)
        if (hasWaterfall) {
            val fol = FoliageBuilder()
            addWaterfall(fol, b, skins[0], sideSign, d)
            foliage(fol)
        }

        addMistBank(b, crags, d, sideSign, level)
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
            if (lastUsed + 1 > total - 3) break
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
        var ledgeDrip = 0f
        for ((lIdx, l) in spec.ledges.withIndex()) {
            val flank = Painter.step(-0.40f, 0.45f, cos(theta - l.faceAngle))
            val localStep = l.stepOut * (0.14f + 0.86f * flank)
            val below = Painter.step(l.u - 0.004f, l.u + 0.022f, u)
            accLedgeOut += below * localStep * 0.58f
            val nearL = Painter.step(0.12f, 0.0f, abs(u - l.u))
            ledgeDipY += nearL * l.tilt * (ca * cos(l.faceAngle) + sa * sin(l.faceAngle)) * spec.height
            if (lIdx == ring.ledgeIdx) shelfWeightHere = flank
            // Mineral pigment settles on each ledge lip and trickles unevenly below it.
            val dripSpan = 0.09f + 0.09f * (0.5f + 0.5f * sin(theta * 3.0f + lIdx * 1.9f + seed * 0.13f))
            val dripU = if (u >= l.u - 0.025f && u <= l.u + dripSpan) {
                val up = Painter.step(l.u - 0.025f, l.u + 0.012f, u)
                val dn = Painter.step(l.u + dripSpan, l.u + 0.02f, u)
                up * dn
            } else 0f
            ledgeDrip = max(ledgeDrip, dripU * flank)
        }

        // Deep narrow vertical joint clefts carving inward along the pillar walls.
        var cleftVal = 0f
        var cleftCut = 0f
        var cleftRunoff = 0f
        val cleftEnv = Painter.step(0.0f, 0.07f, u) * Painter.step(1.0f, 0.80f, u)
        for ((jIdx, joint) in spec.joints.withIndex()) {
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
            // Wider uneven mineral stream pouring down each cleft to its own seeded reach.
            val runoffW = joint.halfWidth * 2.35f
            if (da < runoffW) {
                val reach = spec.wash.jointReach[jIdx]
                val reachFade = Painter.step(reach + 0.14f, reach - 0.22f, u)
                val vRun = (1f - da / runoffW).pow(0.85f) * reachFade * Painter.step(joint.startU, joint.startU + 0.06f, u)
                cleftRunoff = max(cleftRunoff, vRun)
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
        return EvalPoint(
            wx, y, wz, theta, cleftVal, cleftRunoff, ledgeDrip, edgeVal, steepVal,
            localCrease, localLip, shelfWeightHere, creaseBreak,
        )
    }

    /**
     * Paints one rock vertex in *A Thousand Li of Rivers and Mountains* mineral & paper tones:
     * - Pale silver-grey rock body (lit faces glow nearly rice paper; shade turns cool silver-blue;
     *   night turns deep blue with a thin silver edge toward the moon via [Painter])
     * - A breath of pale warm ochre ONLY low down on exposed open faces (never muddy brown)
     * - Azurite and malachite following the rock — sitting on crowns, shoulders and ledges and
     *   pouring unevenly down vertical clefts, thinning out over > 1/3 height differently per peak
     *   (never a level line or ring)
     * - Fine directional rock-fall grain in shaded pockets & deep cool indigo ink in clefts
     * - Lower third dissolving smoothly into soft mist, and farther pillars turning paler and bluer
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
        val localH = (p.y / max(spec.height, 0.14f)).coerceIn(0f, 1f)
        val n1 = Noise.cloud(p.x * 3.8f + 4f, p.y * 3.0f + 2f, p.z * 3.8f + spec.noiseSeed * 0.03f) - 0.5f
        val n2 = Noise.cloud(p.x * 6.6f + 11f, p.y * 2.8f, p.z * 6.6f + spec.noiseSeed * 0.07f) - 0.5f
        val farSide = (Painter.step(0.28f, -0.34f, p.z) * 0.68f + spec.farBias * 0.68f).coerceIn(0f, 1f)
        val wash = spec.wash

        // 1. Pale silver-grey rock body with cool slate-blue in recessed pockets & strata.
        val rockTone = (0.50f + n1 * 0.44f + (p.edgeVal - 0.5f) * 0.28f).coerceIn(0f, 1f)
        val strataBand = 0.5f + 0.5f * sin(localH * 19f + n1 * 3.2f + spec.noiseSeed * 0.11f)
        val coolPocketW = (p.cleftRunoff * 0.48f + p.ledgeCrease * 0.42f + Painter.step(0.48f, 0.86f, strataBand) * 0.22f)
            .coerceIn(0f, 0.72f) * Painter.step(0.08f, 0.28f, hNorm)

        // 2. Breath of warm pale ochre ONLY low down on open non-cleft rock (sun warms it; shade & night stay blue).
        val lowBand = Painter.step(0.05f, 0.15f, hNorm + n1 * 0.06f) * Painter.step(0.38f, 0.18f, hNorm + n1 * 0.08f)
        val openFace = (1f - p.cleftRunoff * 0.85f) * (1f - p.ledgeCrease) * (1f - farSide * 0.72f) *
            Painter.step(-0.20f, 0.30f, nyHint + 0.32f)
        val ochreBreathW = (lowBand * openFace * (0.28f + 0.10f * p.edgeVal)).coerceIn(0f, 0.32f)

        // 3. NO LEVEL LINE: azurite & malachite follow crowns, ledges, shoulders and stream unevenly down clefts,
        //    tilted diagonally across each pillar and thinning gradually over wash.span (> 1/3 height).
        //    Open protruding rock faces stay luminous pale silver-grey while clefts, ledges and tops hold rich mineral.
        val washTilt = cos(p.theta - wash.tiltAngle) * wash.tiltAmp
        val effectiveH = localH + n1 * 0.28f + n2 * 0.16f + washTilt +
            p.cleftRunoff * wash.cleftFlow + p.ledgeDrip * 0.42f - p.edgeVal * 0.22f
        val mistClear = Painter.step(0.08f, 0.34f, hNorm + n1 * 0.08f)

        val malRaw = Painter.step(wash.base - wash.span * 0.55f, wash.base + wash.span * 0.45f, effectiveH)
        var malachiteW = max(malRaw * (0.72f + 0.20f * (1f - p.steepVal * 0.35f)), p.ledgeDrip * 0.72f)
        if (isCrown) malachiteW = max(malachiteW, 0.68f + 0.22f * n2)
        if (isShelf) malachiteW = max(malachiteW, (0.56f + 0.32f * p.shelfWeight) * Painter.step(0.12f, 0.28f, localH))
        malachiteW = (malachiteW * mistClear).coerceIn(0f, 0.90f)

        val azStart = wash.base + 0.10f - wash.azuriteShare * 0.16f
        val azRaw = Painter.step(azStart - wash.span * 0.45f, azStart + wash.span * 0.55f, effectiveH + n2 * 0.18f + p.cleftVal * 0.24f)
        var azuriteW = max(azRaw * (0.48f + 0.40f * wash.azuriteShare), p.cleftRunoff * 0.42f * Painter.step(0.24f, 0.65f, localH))
        if (isCrown) azuriteW = max(azuriteW, 0.50f + 0.34f * wash.azuriteShare)
        azuriteW = (azuriteW * mistClear).coerceIn(0f, 0.88f)

        // 4. Fine rock-fall painterly brushwork grain concentrated in cleft flanks and shaded hollows (never loud on lit faces).
        val fallGrain = Noise.ridged((p.x + p.z) * 14.5f + p.y * 2.4f, p.y * 3.2f, spec.noiseSeed + 91, 2)
        val shadeGrainW = Painter.step(0.56f, 0.88f, fallGrain) *
            (0.10f + 0.22f * p.cleftRunoff + 0.12f * p.ledgeCrease) * (1f - p.edgeVal * 0.65f) * mistClear

        // 5. Cool deep indigo-slate ink inside vertical clefts & under ledges (fades in lower-third mist and far air).
        val cleftDark = (p.cleftVal * 0.82f + p.ledgeCrease * 0.36f).coerceIn(0f, 0.84f) *
            Painter.step(0.10f, 0.34f, hNorm) * (1f - farSide * 0.50f)

        // 6. Luminous rice-paper dry-brush stone on vertical ridge corners & crown lips (catches moon rim at night!).
        val paleEdge = (p.edgeVal * 0.42f + p.ledgeLip * 0.24f).coerceIn(0f, 0.52f) * Painter.step(0.08f, 0.22f, hNorm)

        // 7. Subtle mineral jade-moss on localized horizontal ledges and broken crowns.
        val flatUp = Painter.step(0.46f, 0.78f, nyHint)
        val mossPatch = Painter.step(-0.22f, 0.24f, n2 + 0.14f)
        val shelfFactor = if (isCrown) 0.75f else (0.28f + 0.72f * p.shelfWeight)
        val mossW = if (isShelf || isCrown) {
            ((0.46f + 0.30f * mossPatch) * shelfFactor * mistClear * (1f - p.cleftVal * 0.55f)).coerceIn(0f, 0.76f)
        } else {
            (flatUp * mossPatch * 0.34f * mistClear).coerceIn(0f, 0.44f)
        }

        // 8. THE AIR: farther pillars & back flanks turn paler and bluer; lower third dissolves smoothly in soft mist.
        val farAirW = farSide * (0.40f + 0.32f * Painter.step(0.08f, 0.85f, hNorm))
        val lowerMistW = Painter.step(0.38f, 0.0f, hNorm + n1 * 0.09f) * 0.56f

        for (k in 0..2) {
            var c = Painter.mix(STONE_SILVER[k], STONE_SILVER_LIGHT[k], rockTone)
            c = Painter.mix(c, STONE_SHADE_BLUE[k], coolPocketW * 0.52f)
            c = Painter.mix(c, OCHRE_BREATH[k], ochreBreathW)

            val malTone = Painter.mix(MALACHITE_DEEP[k], Painter.mix(MALACHITE[k], MALACHITE_PALE[k], 0.36f + 0.34f * p.edgeVal), 0.44f + 0.36f * p.edgeVal + n2 * 0.22f)
            c = Painter.mix(c, malTone, malachiteW)

            val azTone = Painter.mix(AZURITE_DEEP[k], Painter.mix(AZURITE[k], AZURITE_LIGHT[k], 0.32f + 0.36f * p.edgeVal), 0.42f + 0.36f * p.edgeVal + n1 * 0.20f)
            c = Painter.mix(c, azTone, azuriteW)

            val mossCol = Painter.mix(MOSS_DEEP[k], MOSS_JADE[k], 0.45f + 0.35f * p.edgeVal + n1 * 0.25f)
            c = Painter.mix(c, mossCol, mossW)

            c = Painter.mix(c, STONE_RICE[k], paleEdge * (1f - mossW * 0.55f))
            c = Painter.mix(c, CREVICE_INK[k], shadeGrainW)
            c = Painter.mix(c, CREVICE_INK[k], cleftDark)

            c = Painter.mix(c, AIR_SILVER_BLUE[k], farAirW)
            val mistTarget = Painter.mix(MIST_VEIL[k], AIR_SILVER_BLUE[k], 0.30f + 0.46f * farSide)
            c = Painter.mix(c, mistTarget, lowerMistW)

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
        val footCenter = EvalPoint(spec.ox, -0.004f, spec.oz, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, false)
        paintVertex(footCenter, spec, peakH, nyHint = -1f, isShelf = false, isCrown = false, col)
        color(col[0], col[1], col[2])
        val bottom = vertex(spec.ox, -0.004f, spec.oz)
        for (s in 0 until sides) {
            val t = (s + 1) % sides
            triangle(bottom, footRing[t], footRing[s])
        }
    }

    /** Samples the underlying rock vertex pigment at ([pt], [theta], [nyHint]) so ink strokes blend seamlessly. */
    private fun sampleRockTone(spec: CragSpec, pt: FloatArray, theta: Float, nyHint: Float, cleftRunoff: Float, out: FloatArray) {
        val fake = EvalPoint(pt[0], pt[1], pt[2], theta, cleftRunoff * 0.35f, cleftRunoff, 0f, 0.28f, 1f - nyHint.coerceIn(0f, 1f), 0f, 0f, 0f, false)
        paintVertex(fake, spec, peakH = 1f, nyHint = nyHint, isShelf = false, isCrown = false, out = out)
    }

    /**
     * Lays coherent parallel **families of fine *cunfa* ink strokes** following the downward fall
     * of the rock:
     * - Dense families (5–7 fine strokes of changing length) tucked into cleft flanks, under ledges,
     *   and along shaded hollows
     * - Sparse whisper-light families (3–4 fine strokes) along edge flanks, leaving open sunlit rock
     *   bright like rice paper — never a single isolated crack standing alone.
     */
    private fun MeshBuffer.addCunfaFamilies(skin: Skin, families: Int, side: Float, d: Dice) {
        if (families <= 0) return
        val nrm = FloatArray(3)
        val rockLocal = FloatArray(3)
        val cCore = FloatArray(3)
        val cTip = FloatArray(3)
        val spec = skin.spec

        // Natural downward fall slant matching the pillar's geological character (never random criss-cross).
        val baseTilt = when (spec.character) {
            Character.NEEDLE -> side * 0.16f
            Character.LEANING_CLIFF -> cos(spec.leanDir) * 0.24f
            Character.TABLE -> side * 0.28f
            Character.SADDLE -> side * 0.22f
        }

        for (fam in 0 until families) {
            // Most families anchor tightly in shaded cleft flanks & under ledges; only 1 in 4 sits on a broader flank.
            val mode = fam % 4
            val denseShade = mode != 3
            val baseA: Float
            val baseU: Float
            val familyTilt: Float
            when {
                mode == 1 && spec.ledges.isNotEmpty() -> {
                    val l = spec.ledges[fam % spec.ledges.size]
                    baseA = l.faceAngle + d.range(-0.42f, 0.42f)
                    baseU = (l.u + 0.025f).coerceIn(0.14f, 0.64f)
                    familyTilt = baseTilt + d.range(-0.08f, 0.08f)
                }
                spec.joints.isNotEmpty() -> {
                    val j = spec.joints[fam % spec.joints.size]
                    val flankSign = if (fam % 2 == 0) 1f else -1f
                    val offset = if (denseShade) j.halfWidth * d.range(0.55f, 1.15f) else j.halfWidth * d.range(1.35f, 1.95f)
                    baseA = j.angle + flankSign * offset
                    baseU = d.range(0.14f, 0.56f)
                    familyTilt = j.drift * 0.85f + baseTilt * 0.55f
                }
                else -> {
                    baseA = -PI.toFloat() * 0.5f + d.range(-1.8f, 1.8f)
                    baseU = d.range(0.18f, 0.58f)
                    familyTilt = baseTilt
                }
            }

            // Always a coherent family: 5-7 parallel strokes in shaded pockets, 3-4 delicate strokes on lighter flanks.
            val count = if (denseShade) 5 + (d.next() * 3f).toInt().coerceAtMost(2) else 3 + (d.next() * 2f).toInt().coerceAtMost(1)
            val spacingA = if (denseShade) d.range(0.028f, 0.044f) else d.range(0.040f, 0.058f)
            val baseLen = if (denseShade) d.range(0.075f, 0.135f) else d.range(0.050f, 0.090f)
            val sizeScale = (spec.radiusX / 0.30f).coerceIn(0.75f, 1.25f)

            for (k in 0 until count) {
                val rank = k - (count - 1) * 0.5f
                val a0 = baseA + rank * spacingA + d.range(-0.008f, 0.008f)
                // Changing stroke lengths in natural calligraphic rhythm (long anchor + shorter companions).
                val lenFactor = when (k % 3) {
                    0 -> d.range(0.95f, 1.32f)
                    1 -> d.range(0.56f, 0.84f)
                    else -> d.range(0.38f, 0.68f)
                }
                val uLen = (baseLen * lenFactor).coerceIn(0.038f, 0.175f)
                val u0 = (baseU + rank * 0.014f + d.range(-0.035f, 0.045f)).coerceIn(0.06f, 0.72f)
                val uMid = (u0 + uLen * 0.42f).coerceAtMost(0.84f)
                val u1 = (u0 + uLen).coerceAtMost(0.86f)
                val aMid = a0 + familyTilt * (uMid - u0)
                val a1 = a0 + familyTilt * (u1 - u0)

                val p0 = onSkin(skin, u0, a0, nrm)
                val n0 = nrm.copyOf()
                val pMid = onSkin(skin, uMid, aMid, nrm)
                val nMid = nrm.copyOf()
                val p1 = onSkin(skin, u1, a1, nrm)
                val n1 = nrm.copyOf()

                // Keep strokes above the dissolving foot mist and off horizontal shelves.
                if (p1[1] < 0.16f || nMid[1] > 0.46f) continue

                val tx = p1[0] - p0[0]; val ty = p1[1] - p0[1]; val tz = p1[2] - p0[2]
                val tLen = sqrt(tx * tx + ty * ty + tz * tz)
                if (tLen < 0.012f) continue
                var sx = ty * nMid[2] - tz * nMid[1]
                var sy = tz * nMid[0] - tx * nMid[2]
                var sz = tx * nMid[1] - ty * nMid[0]
                val sl = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-6f)
                val halfW = d.range(0.0020f, 0.0038f) * sizeScale * (if (denseShade) 1.05f else 0.80f) / sl
                sx *= halfW; sy *= halfW; sz *= halfW

                val mistFade = Painter.step(0.16f, 0.40f, pMid[1])
                val farFade = (Painter.step(0.28f, -0.34f, pMid[2]) * 0.55f + spec.farBias * 0.60f).coerceIn(0f, 0.82f)
                val runoffHint = if (denseShade) 0.55f else 0.12f
                sampleRockTone(spec, pMid, aMid, nMid[1], runoffHint, rockLocal)
                val inkBase = if (denseShade) INK_STROKE_DEEP else INK_STROKE_SOFT
                val inkWeight = (if (denseShade) d.range(0.46f, 0.62f) else d.range(0.22f, 0.34f)) * mistFade * (1f - farFade * 0.55f)
                for (ch in 0..2) {
                    cCore[ch] = Painter.mix(rockLocal[ch], inkBase[ch], inkWeight)
                    cTip[ch] = rockLocal[ch]
                }

                val ax = p0[0] + n0[0] * STROKE_LIFT; val ay = p0[1] + n0[1] * STROKE_LIFT; val az = p0[2] + n0[2] * STROKE_LIFT
                val mx = pMid[0] + nMid[0] * STROKE_LIFT; val my = pMid[1] + nMid[1] * STROKE_LIFT; val mz = pMid[2] + nMid[2] * STROKE_LIFT
                val bx = p1[0] + n1[0] * STROKE_LIFT; val by = p1[1] + n1[1] * STROKE_LIFT; val bz = p1[2] + n1[2] * STROKE_LIFT

                val lx = mx - sx; val ly = my - sy; val lz = mz - sz
                val rx = mx + sx; val ry = my + sy; val rz = mz + sz

                val e1x = lx - ax; val e1y = ly - ay; val e1z = lz - az
                val e2x = rx - ax; val e2y = ry - ay; val e2z = rz - az
                val crx = e1y * e2z - e1z * e2y; val cry = e1z * e2x - e1x * e2z; val crz = e1x * e2y - e1y * e2x
                val flip = crx * nMid[0] + cry * nMid[1] + crz * nMid[2] < 0f

                color(cTip[0], cTip[1], cTip[2]); val vStart = vertex(ax, ay, az)
                color(cCore[0], cCore[1], cCore[2]); val vLeft = vertex(lx, ly, lz)
                color(cCore[0], cCore[1], cCore[2]); val vRight = vertex(rx, ry, rz)
                color(cTip[0], cTip[1], cTip[2]); val vEnd = vertex(bx, by, bz)
                if (!flip) {
                    triangle(vStart, vLeft, vRight)
                    triangle(vLeft, vEnd, vRight)
                } else {
                    triangle(vStart, vRight, vLeft)
                    triangle(vRight, vEnd, vLeft)
                }
            }
        }
    }

    /** Compact calligraphic ink-moss dabs (*dian tai*) clustered along upper localized ledge lips of [skin]. */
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
            val a = ledge.faceAngle + d.range(-0.55f, 0.55f)
            val pt = onSkin(skin, u, a, nrm)
            if (pt[1] < 0.24f) continue
            val farFade = (Painter.step(0.28f, -0.34f, pt[2]) * 0.55f + spec.farBias * 0.58f).coerceIn(0f, 0.78f)
            val baseMoss = if (i % 2 == 0) MOSS_JADE else MOSS_DEEP
            for (k in 0..2) col[k] = Painter.mix(baseMoss[k], AIR_SILVER_BLUE[k], farFade * 0.62f)

            var ux = -nrm[2]; var uz = nrm[0]
            val ul = hypot(ux, uz).coerceAtLeast(1e-4f)
            ux /= ul; uz /= ul
            val rx = d.range(0.013f, 0.024f)
            val ry = rx * d.range(0.42f, 0.62f)
            val cx = pt[0] + nrm[0] * (STROKE_LIFT + 0.002f)
            val cy = pt[1] + ry * 0.22f
            val cz = pt[2] + nrm[2] * (STROKE_LIFT + 0.002f)

            color(col[0], col[1], col[2])
            val vL = vertex(cx - ux * rx, cy - ry * 0.30f, cz - uz * rx)
            val vR = vertex(cx + ux * rx, cy - ry * 0.30f, cz + uz * rx)
            val vT = vertex(cx - nrm[0] * rx * 0.22f, cy + ry * 0.68f, cz - nrm[2] * rx * 0.22f)
            val vF = vertex(cx + nrm[0] * rx * 0.28f, cy + ry * 0.14f, cz + nrm[2] * rx * 0.28f)
            triangle(vL, vF, vT)
            triangle(vF, vR, vT)
        }
    }

    /**
     * Small distant pines painted as fine dark ink strokes perched in asymmetric groves on the
     * summit crowns and highest ledges — their miniature stature tells how monumental each peak is.
     */
    private fun MeshBuffer.addCrownPines(skins: List<Skin>, level: Int, side: Float, d: Dice) {
        val counts = when (level) {
            0 -> intArrayOf(4, 3, 2)
            1 -> intArrayOf(3, 2, 0)
            2 -> intArrayOf(2, 0, 0)
            else -> return
        }
        val nrm = FloatArray(3)
        val trunkCol = FloatArray(3)
        val needleCol = FloatArray(3)

        for (sIdx in counts.indices) {
            val nPines = counts[sIdx]
            if (nPines <= 0 || sIdx >= skins.size) continue
            val skin = skins[sIdx]
            val spec = skin.spec
            // Cluster pines asymmetrically on one ridge side of the crown so they read as a natural windswept grove.
            val clusterAngle = d.range(-1.2f, 1.2f) + (if (sIdx % 2 == 0) 0f else PI.toFloat() * 0.55f)
            for (pIdx in 0 until nPines) {
                val u = if (pIdx == 0) 0.012f else d.range(0.012f, 0.11f)
                val a = clusterAngle + (pIdx - (nPines - 1) * 0.5f) * d.range(0.32f, 0.54f) + d.range(-0.14f, 0.14f)
                val pt = onSkin(skin, u, a, nrm)
                if (pt[1] < spec.height * 0.62f) continue

                val h = d.range(0.025f, 0.044f) * (0.88f + 0.18f * spec.height)
                val wind = side * h * d.range(0.12f, 0.36f)
                val windZ = d.range(-0.16f, 0.16f) * h
                val bx = pt[0]; val by = pt[1] - 0.004f; val bz = pt[2]
                val tx = bx + wind; val ty = by + h; val tz = bz + windZ

                val farFade = (Painter.step(0.28f, -0.34f, bz) * 0.45f + spec.farBias * 0.62f).coerceIn(0f, 0.74f)
                for (k in 0..2) {
                    trunkCol[k] = Painter.mix(PINE_INK_DARK[k], AIR_SILVER_BLUE[k], farFade * 0.66f)
                    needleCol[k] = Painter.mix(PINE_INK_NEEDLE[k], AIR_SILVER_BLUE[k], farFade * 0.66f)
                }

                // 1. Slender 3-sided vertical ink trunk stroke (3 triangles, visible from 360 deg).
                val rTrunk = h * 0.068f
                color(trunkCol[0], trunkCol[1], trunkCol[2])
                val b0 = vertex(bx + rTrunk, by, bz)
                val b1 = vertex(bx - rTrunk * 0.5f, by, bz + rTrunk * 0.866f)
                val b2 = vertex(bx - rTrunk * 0.5f, by, bz - rTrunk * 0.866f)
                val top = vertex(tx, ty, tz)
                triangle(b0, b2, top)
                triangle(b2, b1, top)
                triangle(b1, b0, top)

                // 2. Two horizontal dark-ink pine-needle bough stroke tiers (3 triangles each, 360 deg visible).
                val tiers = 2
                for (tIdx in 0 until tiers) {
                    val frac = if (tIdx == 0) 0.58f else 0.86f
                    val span = h * (if (tIdx == 0) d.range(0.46f, 0.64f) else d.range(0.32f, 0.46f))
                    val lift = h * 0.14f
                    val cx = Painter.mix(bx, tx, frac) + wind * (if (tIdx == 0) 0.18f else -0.06f)
                    val cy = Painter.mix(by, ty, frac)
                    val cz = Painter.mix(bz, tz, frac)
                    val rot = a + tIdx * 1.05f
                    val c0 = cos(rot); val s0 = sin(rot)
                    val c1 = cos(rot + 2.094f); val s1 = sin(rot + 2.094f)
                    val c2 = cos(rot + 4.189f); val s2 = sin(rot + 4.189f)

                    color(needleCol[0], needleCol[1], needleCol[2])
                    val p0 = vertex(cx + c0 * span, cy - lift * 0.25f, cz + s0 * span)
                    val p1 = vertex(cx + c1 * span, cy - lift * 0.25f, cz + s1 * span)
                    val p2 = vertex(cx + c2 * span, cy - lift * 0.25f, cz + s2 * span)
                    color(trunkCol[0], trunkCol[1], trunkCol[2])
                    val apex = vertex(cx, cy + lift, cz)
                    triangle(p0, p2, apex)
                    triangle(p2, p1, apex)
                    triangle(p1, p0, apex)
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
            1f, 0f, 0.42f, MIST_WHITE, MIST_WHITE, 0.65f,
        )
    }

    /**
     * Soft layered mist & clouds for landscape mountains (reused from the pre-IW-373 air):
     * lower-third mist dissolves the foot, while higher thin cloud wisps drift before the
     * foreground crag and behind it in front of the rear companion peaks.
     */
    private fun addMistBank(b: ItemBuilder, crags: List<CragSpec>, d: Dice, side: Float, level: Int) {
        val count = b.pick(6, 4, 3, 2)
        val bandY = d.range(0.14f, 0.26f)
        val tilt = side * d.range(0.04f, 0.09f)
        for (i in 0 until count) {
            val f = if (count == 1) 0f else (i.toFloat() / (count - 1) - 0.5f) * 2f
            val ang = f * 0.94f + d.range(-0.10f, 0.10f)
            val dist = d.range(0.64f, 0.88f)
            val x = sin(ang) * dist
            val z = cos(ang) * dist
            val y = bandY + f * tilt + d.range(-0.03f, 0.03f)
            val h = d.range(0.24f, 0.34f)
            val w = d.range(0.76f, 1.08f)
            val sx = cos(ang); val sz = -sin(ang)
            b.sheet(
                PaintTexture.MIST,
                floatArrayOf(x, max(0.005f, y - h * 0.52f), z, x, y + h * 0.48f, z),
                sx, sz, w, MIST_WHITE, MIST_WHITE, if (level < 3) 0.68f else 0.50f,
            )
        }
        // Layered cloud ribbons: one weaving between front and rear pillars, one drifting across the waist.
        val ribbons = b.pick(3, 2, 2, 1)
        val front = crags[0]
        val rear = crags.getOrNull(1) ?: front
        val midZ = (front.oz + rear.oz) * 0.5f
        for (i in 0 until ribbons) {
            val between = i % 2 == 0
            val x = (if (between) (front.ox + rear.ox) * 0.5f else front.ox) + d.range(-0.24f, 0.24f)
            val z = if (between) midZ + d.range(-0.04f, 0.05f) else front.oz + d.range(0.54f, 0.78f)
            val y = if (between) d.range(0.38f, 0.56f) else d.range(0.26f, 0.40f)
            val w = d.range(0.92f, 1.24f)
            val h = w * d.range(0.075f, 0.105f)
            b.sheet(
                PaintTexture.MIST,
                floatArrayOf(x, max(0.005f, y - h * 0.5f), z, x, y + h * 0.5f, z),
                1f, 0f, w, MIST_WHITE, MIST_WHITE, if (level < 3) 0.50f else 0.38f,
            )
        }
    }

    /**
     * Layered thin cloud ribbons across drawn peaks (restored from pre-IW-373):
     * alternates ribbons drifting in front of the foreground pillar and ribbons weaving behind it
     * in front of the taller/rear companion peak.
     */
    private fun addWaistMist(b: ItemBuilder, crags: List<CragSpec>, d: Dice, side: Float, level: Int) {
        val count = b.pick(5, 4, 3, 2)
        val bandY = d.range(0.32f, 0.44f)
        val tilt = side * d.range(0.01f, 0.03f)
        val front = crags[0]
        val rear = crags.getOrNull(1) ?: front
        val gapZ = (front.oz + rear.oz) * 0.5f
        for (i in 0 until count) {
            val f = if (count == 1) 0f else (i.toFloat() / (count - 1) - 0.5f) * 2f
            val between = i % 2 == 1
            val x = if (between) {
                (front.ox + rear.ox) * 0.5f + f * 0.36f + d.range(-0.08f, 0.08f)
            } else {
                val ang = f * 0.65f + d.range(-0.08f, 0.08f)
                sin(ang) * d.range(0.62f, 0.86f)
            }
            val z = if (between) {
                gapZ + d.range(-0.05f, 0.05f)
            } else {
                val ang = f * 0.65f
                cos(ang) * d.range(0.60f, 0.84f)
            }
            val y = bandY + (if (between) d.range(0.06f, 0.16f) else 0f) + f * tilt + d.range(-0.02f, 0.02f)
            val w = d.range(0.84f, 1.14f)
            val h = w * d.range(0.075f, 0.105f)
            b.sheet(
                PaintTexture.MIST,
                floatArrayOf(x, max(0.005f, y - h * 0.50f), z, x, y + h * 0.50f, z),
                1f, 0f, w, MIST_WHITE, MIST_WHITE, if (level < 3) 0.48f else 0.38f,
            )
        }
    }

    /**
     * Soft mist veiling the lower third of a drawn peak so the rock rises out of air and no hard
     * line meets the ground. Stays within the rock's footprint radius so staging is unchanged.
     */
    private fun addFootMist(b: ItemBuilder, crags: List<CragSpec>, d: Dice, level: Int) {
        val count = b.pick(6, 4, 3, 2)
        val maxFoot = 0.92f
        for (i in 0 until count) {
            val host = crags[i % min(3, crags.size)]
            val f = if (count == 1) 0f else (i.toFloat() / (count - 1) - 0.5f) * 2f
            val x = (host.ox + f * host.radiusX * 0.90f + d.range(-0.07f, 0.07f)).coerceIn(-0.62f, 0.62f)
            val z = (host.oz + host.radiusZ * d.range(0.82f, 1.24f)).coerceIn(-0.35f, 0.68f)
            val room = sqrt(max(0f, maxFoot * maxFoot - z * z)) - abs(x)
            val width = min(d.range(0.60f, 0.94f), 2f * room)
            if (width < 0.28f) continue
            val h = d.range(0.16f, 0.28f)
            val alpha = if (level < 3) d.range(0.38f, 0.48f) else 0.32f
            b.sheet(PaintTexture.MIST, floatArrayOf(x, 0.005f, z, x, h, z), 1f, 0f, width, MIST_WHITE, MIST_WHITE, alpha)
        }
    }
}
