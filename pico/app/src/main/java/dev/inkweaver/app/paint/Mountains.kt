package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.form.WorldKind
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
 * Seeded blue-green shan shui mountains (IW-67).
 *
 * Four distinct structural characters — needle spire, stratified table, twin-peak saddle, and
 * overhanging leaning cliff — built from closed 3D crag massifs with broken crest lines, stepped
 * shoulders, forking folds (spurs and gullies), calligraphic ink texture strokes (cunfa), moss
 * dots (dian tai), a cutting mist bank, and occasional waterfalls or cliff pines.
 *
 * A mountain that somebody drew is painted as a great peak instead: folds washed light on the ridges
 * and dark in the hollows, a few strokes, mist at the waist and the foot, no dots and no pines. The
 * mountains of the landscape keep their own look.
 */
internal object Mountains {
    private const val TURN = 2f * PI.toFloat()

    enum class Character { NEEDLE, TABLE, SADDLE, LEANING_CLIFF }

    private val AZURITE_DEEP = Painter.rgb(0x144474)
    private val AZURITE = Painter.rgb(0x21639b)
    private val AZURITE_LIGHT = Painter.rgb(0x478cb5)
    private val MALACHITE_DEEP = Painter.rgb(0x1f6956)
    private val MALACHITE = Painter.rgb(0x3e936d)
    private val MALACHITE_WARM = Painter.rgb(0x63ab79)
    // Pale mineral ochre — used only as a delicate breath near the lower waist, never orange.
    private val OCHRE = Painter.rgb(0xd8c6a2)
    private val PAPER_FOOT = Painter.rgb(0xf2eee3)
    private val CLIFF_STONE = Painter.rgb(0xc4bfb0)
    private val CREVICE_INK = Painter.rgb(0x143344)

    private const val STROKE_LIFT = 0.003f

    private val INK_STROKE = Painter.rgb(0x132b38)
    private val INK_CREST = Painter.rgb(0x0f202b)
    private val MOSS_DARK = Painter.rgb(0x102c27)
    private val MOSS_JADE = Painter.rgb(0x1e4e3d)
    private val WATER_CORE = Painter.rgb(0xf6f3e8)
    private val WATER_EDGE = Painter.rgb(0xb8dcd6)
    private val WATER_THREAD = Painter.rgb(0x487c8e)
    private val PINE_BARK = Painter.rgb(0x261d1a)
    private val PINE_LOW = floatArrayOf(0.06f, 0.24f, 0.22f)
    private val PINE_HIGH = floatArrayOf(0.18f, 0.48f, 0.36f)
    private val MIST_WHITE = floatArrayOf(1f, 1f, 1f)

    private class Rib(
        val angle: Float,
        val bend: Float,
        val forkAt: Float,
        val forkSpread: Float,
        val strength: Float,
        val width: Float,
    )

    private class CragSpec(
        val character: Character,
        val ox: Float,
        val oz: Float,
        val height: Float,
        val radiusX: Float,
        val radiusZ: Float,
        val ridgeLen: Float,
        val yaw: Float,
        val leanDir: Float,
        val leanAmt: Float,
        val saddleDip: Float,
        val tableFlat: Float,
        val strataAmp: Float,
        val strataFreq: Float,
        val ribs: List<Rib>,
        val noiseSeed: Int,
    ) {
        /** Somebody drew this mountain, so it gets the folds of a great peak. */
        var drawn = false
    }

    private class EvalPoint(
        val x: Float,
        val y: Float,
        val z: Float,
        val ribVal: Float,
        val gullyVal: Float,
        val cliffVal: Float,
        val foldVal: Float = 0.5f,
    )

    /**
     * The surface of a crag as its mesh draws it. Paint laid by the smooth function would stand off the
     * flat triangles and show against the sky, so strokes on a drawn peak take their points from the triangles.
     */
    private class Skin(val spec: CragSpec, val rings: Int, val sides: Int)

    fun build(b: ItemBuilder, variant: Int, seed: Long, drawn: Boolean = false, waterfall: Boolean = false) = with(b) {
        val mixSeed = seed * 6364136223846793005L + variant * 1442695040888963407L + 0x9e3779b9L
        val d = Dice(abs(mixSeed % 2_000_000_000L) + 17L)
        val character = Character.entries[Math.floorMod(variant, Character.entries.size)]
        val yaw = d.range(-0.42f, 0.42f)
        val sideSign = if ((Math.floorMod(seed + variant, 2L)) == 0L) 1f else -1f

        val crags = makeCrags(character, d, yaw, sideSign)
        val main = crags[0]
        val guest = crags[1]
        val shoulder = crags.getOrNull(2)
        if (drawn) crags.forEach { it.drawn = true }
        val skins = listOfNotNull(
            Skin(main, pick(18, 12, 8, 6), pick(34, 24, 16, 12)),
            Skin(guest, pick(12, 9, 6, 5), pick(22, 16, 12, 8)),
            shoulder?.takeIf { level < 3 }?.let { Skin(it, pick(9, 7, 5, 4), pick(18, 14, 10, 8)) },
        )

        // 1. Solid sculpted rock massifs (thin flared foot running smoothly to y = 0, positive signed volume).
        solid(dark = -0.03f, line = pick(0.42f, 0.38f, 0.32f, 0f)) {
            for (skin in skins) buildCragMesh(skin.spec, skin.rings, skin.sides, peakH = 1f)
        }

        if (drawn) {
            paintDrawn(b, crags, skins, waterfall, mixSeed, sideSign, d)
            return@with
        }

        // 2. Calligraphic ink strokes (cunfa) in coherent fold-following groups, crest lines, moss dots, waterfall/pine.
        val inkGroups = pick(16, 10, 5, 0)
        val mossClusters = pick(14, 8, 3, 0)
        val featureChoice = Math.floorMod(seed + variant * 3L, 5L).toInt()
        val hasWaterfall = level < 3 && (featureChoice == 1 || featureChoice == 3)
        val hasPine = level < 3 && (featureChoice == 0 || featureChoice == 2 || featureChoice == 4)

        if (inkGroups > 0 || mossClusters > 0 || hasWaterfall || hasPine) {
            val fol = FoliageBuilder()
            if (inkGroups > 0) {
                addCrestStrokes(fol, main, pick(14, 9, 5, 0), d)
                addCrestStrokes(fol, guest, pick(8, 5, 3, 0), d)
                addFoldStrokes(fol, main, pick(5, 4, 3, 0), d)
                addFoldStrokes(fol, guest, pick(4, 3, 2, 0), d)
                if (shoulder != null) addFoldStrokes(fol, shoulder, pick(3, 2, 1, 0), d)
            }
            if (mossClusters > 0) {
                addMossDots(fol, main, (mossClusters * 0.6f).toInt(), d)
                addMossDots(fol, guest, max(2, (mossClusters * 0.4f).toInt()), d)
                if (shoulder != null && level < 2) addMossDots(fol, shoulder, 3, d)
            }
            if (hasWaterfall) {
                addWaterfall(fol, b, main, null, sideSign, d)
            }
            if (hasPine) {
                addShoulderPine(fol, b, shoulder ?: guest, sideSign, d)
            }
            foliage(fol)
        }

        // 3. A bank of mist cutting across the lower-mid waist of the mountain.
        addMistBank(b, d, sideSign, level)
    }

    /** The paint of a drawn peak: on some a waterfall, mist at waist and foot. */
    private fun ItemBuilder.paintDrawn(
        b: ItemBuilder, crags: List<CragSpec>, skins: List<Skin>, waterfall: Boolean, mixSeed: Long,
        side: Float, d: Dice,
    ) {
        // No ink strokes: on a near face they read as scratches. The wash of the rock itself models the folds.
        if (waterfall) {
            val fol = FoliageBuilder()
            addWaterfall(fol, b, skins[0].spec, skins[0], side, d)
            foliage(fol)
        }
        // Their own dice: the clouds stay where they are, however much is painted on the rock.
        val mist = Dice(abs(mixSeed % 2_000_000_000L) + 41L)
        crags.forEach { addFootMist(b, it, mist) }
        addWaistMist(b, mist, side, level)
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

    private fun makeCrags(character: Character, d: Dice, yaw: Float, side: Float): List<CragSpec> {
        fun makeRibs(count: Int, forkBase: Float, strength: Float): List<Rib> = List(count) { i ->
            val a = i * TURN / count + d.range(-0.28f, 0.28f)
            Rib(
                angle = a,
                bend = d.range(-0.35f, 0.35f),
                forkAt = (forkBase + d.range(-0.10f, 0.12f)).coerceIn(0.32f, 0.68f),
                forkSpread = d.range(0.30f, 0.56f),
                strength = strength * d.range(0.75f, 1.25f),
                width = d.range(0.24f, 0.42f),
            )
        }

        val s1 = (d.next() * 10000f).toInt() + 13
        val s2 = (d.next() * 10000f).toInt() + 137
        val s3 = (d.next() * 10000f).toInt() + 271

        return when (character) {
            Character.NEEDLE -> listOf(
                CragSpec(
                    character = Character.NEEDLE,
                    ox = -side * d.range(0.06f, 0.16f), oz = d.range(-0.08f, 0.06f),
                    height = 1.0f, radiusX = d.range(0.46f, 0.58f), radiusZ = d.range(0.40f, 0.52f),
                    ridgeLen = d.range(0.14f, 0.24f), yaw = yaw,
                    leanDir = side * d.range(0.1f, 0.7f), leanAmt = d.range(0.06f, 0.13f),
                    saddleDip = 0f, tableFlat = 0f, strataAmp = 0.024f, strataFreq = 3.8f,
                    ribs = makeRibs(5, 0.48f, 0.22f), noiseSeed = s1,
                ),
                CragSpec(
                    character = Character.NEEDLE,
                    ox = side * d.range(0.42f, 0.56f), oz = d.range(0.10f, 0.26f),
                    height = d.range(0.56f, 0.72f), radiusX = d.range(0.30f, 0.40f), radiusZ = d.range(0.28f, 0.36f),
                    ridgeLen = d.range(0.10f, 0.16f), yaw = yaw + d.range(-0.5f, 0.5f),
                    leanDir = -side * 0.4f, leanAmt = d.range(0.04f, 0.09f),
                    saddleDip = 0f, tableFlat = 0f, strataAmp = 0.020f, strataFreq = 3.4f,
                    ribs = makeRibs(4, 0.50f, 0.18f), noiseSeed = s2,
                ),
                CragSpec(
                    character = Character.SADDLE,
                    ox = -side * d.range(0.44f, 0.58f), oz = d.range(0.14f, 0.30f),
                    height = d.range(0.36f, 0.48f), radiusX = d.range(0.42f, 0.52f), radiusZ = d.range(0.34f, 0.44f),
                    ridgeLen = d.range(0.18f, 0.28f), yaw = yaw + side * 0.45f,
                    leanDir = 0f, leanAmt = 0f,
                    saddleDip = 0.14f, tableFlat = 0f, strataAmp = 0.018f, strataFreq = 3.2f,
                    ribs = makeRibs(4, 0.45f, 0.16f), noiseSeed = s3,
                ),
            )
            Character.TABLE -> listOf(
                CragSpec(
                    character = Character.TABLE,
                    ox = -side * d.range(0.10f, 0.18f), oz = d.range(-0.08f, 0.04f),
                    height = 1.0f, radiusX = d.range(0.68f, 0.80f), radiusZ = d.range(0.48f, 0.58f),
                    ridgeLen = d.range(0.38f, 0.50f), yaw = yaw,
                    leanDir = side * 0.2f, leanAmt = d.range(0.04f, 0.08f),
                    saddleDip = 0f, tableFlat = d.range(0.48f, 0.62f), strataAmp = 0.036f, strataFreq = 4.6f,
                    ribs = makeRibs(5, 0.54f, 0.20f), noiseSeed = s1,
                ),
                CragSpec(
                    character = Character.NEEDLE,
                    ox = side * d.range(0.56f, 0.68f), oz = d.range(0.08f, 0.22f),
                    height = d.range(0.66f, 0.80f), radiusX = d.range(0.28f, 0.36f), radiusZ = d.range(0.26f, 0.34f),
                    ridgeLen = d.range(0.10f, 0.16f), yaw = yaw - side * 0.4f,
                    leanDir = side * 0.5f, leanAmt = 0.07f,
                    saddleDip = 0f, tableFlat = 0f, strataAmp = 0.024f, strataFreq = 3.8f,
                    ribs = makeRibs(4, 0.48f, 0.18f), noiseSeed = s2,
                ),
                CragSpec(
                    character = Character.TABLE,
                    ox = -side * d.range(0.50f, 0.62f), oz = d.range(0.16f, 0.30f),
                    height = d.range(0.42f, 0.54f), radiusX = d.range(0.38f, 0.48f), radiusZ = d.range(0.30f, 0.40f),
                    ridgeLen = d.range(0.22f, 0.30f), yaw = yaw + side * 0.35f,
                    leanDir = 0f, leanAmt = 0f,
                    saddleDip = 0f, tableFlat = 0.50f, strataAmp = 0.028f, strataFreq = 4.0f,
                    ribs = makeRibs(4, 0.50f, 0.16f), noiseSeed = s3,
                ),
            )
            Character.SADDLE -> listOf(
                CragSpec(
                    character = Character.SADDLE,
                    ox = 0f, oz = d.range(-0.06f, 0.06f),
                    height = 1.0f, radiusX = d.range(0.94f, 1.08f), radiusZ = d.range(0.52f, 0.64f),
                    ridgeLen = d.range(0.72f, 0.86f), yaw = yaw,
                    leanDir = side * 0.15f, leanAmt = d.range(0.03f, 0.07f),
                    saddleDip = d.range(0.42f, 0.54f), tableFlat = 0f, strataAmp = 0.022f, strataFreq = 3.5f,
                    ribs = makeRibs(6, 0.46f, 0.22f), noiseSeed = s1,
                ),
                CragSpec(
                    character = Character.NEEDLE,
                    ox = side * d.range(0.48f, 0.62f), oz = d.range(0.24f, 0.38f),
                    height = d.range(0.46f, 0.58f), radiusX = d.range(0.34f, 0.44f), radiusZ = d.range(0.30f, 0.38f),
                    ridgeLen = d.range(0.14f, 0.22f), yaw = yaw + side * 0.55f,
                    leanDir = 0f, leanAmt = 0.04f,
                    saddleDip = 0f, tableFlat = 0f, strataAmp = 0.020f, strataFreq = 3.2f,
                    ribs = makeRibs(4, 0.46f, 0.18f), noiseSeed = s2,
                ),
                CragSpec(
                    character = Character.SADDLE,
                    ox = -side * d.range(0.44f, 0.58f), oz = d.range(0.24f, 0.38f),
                    height = d.range(0.34f, 0.44f), radiusX = d.range(0.36f, 0.46f), radiusZ = d.range(0.28f, 0.38f),
                    ridgeLen = d.range(0.20f, 0.28f), yaw = yaw - side * 0.5f,
                    leanDir = 0f, leanAmt = 0f,
                    saddleDip = 0.24f, tableFlat = 0f, strataAmp = 0.018f, strataFreq = 3.0f,
                    ribs = makeRibs(4, 0.48f, 0.16f), noiseSeed = s3,
                ),
            )
            Character.LEANING_CLIFF -> listOf(
                CragSpec(
                    character = Character.LEANING_CLIFF,
                    ox = -side * d.range(0.10f, 0.18f), oz = d.range(-0.08f, 0.06f),
                    height = 1.0f, radiusX = d.range(0.58f, 0.70f), radiusZ = d.range(0.46f, 0.56f),
                    ridgeLen = d.range(0.26f, 0.36f), yaw = yaw,
                    leanDir = if (side > 0f) 0.10f else PI.toFloat() - 0.10f, leanAmt = d.range(0.32f, 0.42f),
                    saddleDip = 0f, tableFlat = 0.18f, strataAmp = 0.030f, strataFreq = 4.2f,
                    ribs = makeRibs(5, 0.48f, 0.21f), noiseSeed = s1,
                ),
                CragSpec(
                    character = Character.NEEDLE,
                    ox = -side * d.range(0.48f, 0.62f), oz = d.range(0.14f, 0.28f),
                    height = d.range(0.52f, 0.68f), radiusX = d.range(0.36f, 0.46f), radiusZ = d.range(0.30f, 0.40f),
                    ridgeLen = d.range(0.16f, 0.24f), yaw = yaw - side * 0.35f,
                    leanDir = if (side > 0f) PI.toFloat() else 0f, leanAmt = 0.07f,
                    saddleDip = 0f, tableFlat = 0f, strataAmp = 0.022f, strataFreq = 3.6f,
                    ribs = makeRibs(4, 0.50f, 0.18f), noiseSeed = s2,
                ),
                CragSpec(
                    character = Character.TABLE,
                    ox = side * d.range(0.46f, 0.58f), oz = d.range(0.16f, 0.30f),
                    height = d.range(0.34f, 0.46f), radiusX = d.range(0.34f, 0.44f), radiusZ = d.range(0.28f, 0.36f),
                    ridgeLen = d.range(0.16f, 0.24f), yaw = yaw + side * 0.5f,
                    leanDir = 0f, leanAmt = 0f,
                    saddleDip = 0f, tableFlat = 0.42f, strataAmp = 0.024f, strataFreq = 3.8f,
                    ribs = makeRibs(4, 0.48f, 0.16f), noiseSeed = s3,
                ),
            )
        }
    }

    private fun wrapAngle(a: Float): Float {
        var x = (a + PI.toFloat()) % TURN
        if (x < 0f) x += TURN
        return x - PI.toFloat()
    }

    /** Evaluates one 3D point on [spec] at descent fraction [u] (0 = crest, 1 = foot) and azimuth [theta] (CCW from above). */
    private fun evalCrag(spec: CragSpec, u: Float, theta: Float): EvalPoint {
        val ca = cos(theta)
        val sa = -sin(theta)
        val seed = spec.noiseSeed

        // Broken skyline height along the ridge axis (ca in -1..1).
        val ridgeNoise = Noise.ridged(ca * 3.1f + 4.7f, seed * 0.13f, seed, 3)
        val crestProfile = when (spec.character) {
            Character.NEEDLE -> {
                val main = 1f - 0.32f * abs(ca - 0.12f).pow(1.25f)
                val notch = 1f - 0.20f * Painter.step(0.34f, 0.74f, abs(ca + 0.36f))
                (main * notch * (0.84f + 0.22f * ridgeNoise)).coerceIn(0.56f, 1.06f)
            }
            Character.TABLE -> {
                // Slightly slanted rocky mesa crown with one chipped notch.
                val tilt = 0.96f + 0.05f * ca
                val chip = 0.12f * Painter.step(0.28f, 0.0f, abs(ca - 0.32f))
                (tilt - chip + 0.06f * (ridgeNoise - 0.5f)).coerceIn(0.74f, 1.03f)
            }
            Character.SADDLE -> {
                // Master peak on one end, guest peak on the other, deep sweeping concave col in between.
                val p1 = 1.02f * (1f - 0.72f * min(1f, abs(ca + 0.68f) / 0.62f).pow(1.45f))
                val p2 = 0.84f * (1f - 0.72f * min(1f, abs(ca - 0.68f) / 0.58f).pow(1.45f))
                val col = 1f - spec.saddleDip * (1f - min(1f, abs(ca - 0.02f) / 0.68f)).pow(1.4f)
                val base = max(col, max(p1, p2)).coerceIn(0.42f, 1.04f)
                (base * (0.88f + 0.18f * ridgeNoise)).coerceIn(0.42f, 1.06f)
            }
            Character.LEANING_CLIFF -> {
                // High sheer precipice edge on the leaning side, stepping down into broken shoulders opposite.
                val leanBias = ca * cos(spec.leanDir) + sa * sin(spec.leanDir)
                val high = 0.93f + 0.13f * leanBias
                val step = 0.22f * Painter.step(0.15f, -0.75f, leanBias)
                (high - step + 0.12f * (ridgeNoise - 0.45f)).coerceIn(0.58f, 1.06f)
            }
        }

        // Vertical drop profile & horizontal radial flare per character.
        val yFrac: Float
        val flare: Float
        var cliffBand = 0f
        when (spec.character) {
            Character.NEEDLE -> {
                yFrac = (1f - u.pow(1.06f))
                flare = 0.06f + 0.94f * u.pow(1.32f)
                cliffBand = Painter.step(0.12f, 0.35f, u) * Painter.step(0.85f, 0.55f, u) * 0.7f
            }
            Character.TABLE -> {
                // Broad top plateau for u in 0..0.24, sheer cliff wall for 0.24..0.72, flared foot for 0.72..1.0.
                val plat = spec.tableFlat
                if (u < 0.24f) {
                    val t = u / 0.24f
                    yFrac = 1f - 0.06f * t * t
                    flare = plat * (0.18f + 0.82f * t.pow(0.75f))
                    cliffBand = 0.15f
                } else if (u < 0.72f) {
                    val t = (u - 0.24f) / 0.48f
                    yFrac = 0.94f - 0.68f * t
                    flare = plat + (0.76f - plat) * t.pow(1.4f)
                    cliffBand = 0.95f
                } else {
                    val t = (u - 0.72f) / 0.28f
                    yFrac = 0.26f * (1f - t)
                    flare = 0.76f + 0.24f * t.pow(0.85f)
                    cliffBand = 0.25f * (1f - t)
                }
            }
            Character.SADDLE -> {
                yFrac = (1f - u).pow(0.95f)
                flare = 0.05f + 0.95f * u.pow(1.08f)
                cliffBand = Painter.step(0.18f, 0.42f, u) * Painter.step(0.80f, 0.52f, u) * 0.55f
            }
            Character.LEANING_CLIFF -> {
                val onCliff = Painter.step(-0.15f, 0.55f, ca * cos(spec.leanDir) + sa * sin(spec.leanDir))
                // Cliff side drops sheer and undercuts; back side descends in broad terraced shoulders.
                yFrac = (1f - u.pow(Painter.mix(1.18f, 0.86f, onCliff)))
                val backFlare = 0.12f + 0.88f * u.pow(1.02f)
                val cliffFlare = 0.22f + 0.78f * u.pow(1.65f)
                flare = Painter.mix(backFlare, cliffFlare, onCliff)
                cliffBand = onCliff * Painter.step(0.08f, 0.25f, u) * Painter.step(0.92f, 0.65f, u)
            }
        }

        // Forking folds (ribs that descend and split into two spurs at rib.forkAt).
        var ribVal = 0f
        var gullyVal = 0f
        val ribEnv = Painter.step(0.03f, 0.22f, u) * Painter.step(1.0f, 0.84f, u)
        for (rib in spec.ribs) {
            val baseA = rib.angle + rib.bend * u
            if (u < rib.forkAt) {
                val da = abs(wrapAngle(theta - baseA))
                val r = (1f - da / rib.width).coerceAtLeast(0f)
                ribVal = max(ribVal, r.pow(1.55f) * rib.strength)
            } else {
                val f = (u - rib.forkAt) / (1f - rib.forkAt)
                val sep = rib.forkSpread * f.pow(0.82f)
                val aL = baseA - sep
                val aR = baseA + sep
                val w = rib.width * (0.88f - 0.18f * f)
                val rL = (1f - abs(wrapAngle(theta - aL)) / w).coerceAtLeast(0f).pow(1.5f)
                val rR = (1f - abs(wrapAngle(theta - aR)) / w).coerceAtLeast(0f).pow(1.5f)
                ribVal = max(ribVal, max(rL, rR) * rib.strength * (0.95f - 0.15f * f))
                // Incised concave valley right between the two forked spurs.
                val midD = abs(wrapAngle(theta - baseA))
                if (midD < sep && sep > 0.04f) {
                    val g = (1f - midD / sep) * Painter.step(0f, 0.35f, f)
                    gullyVal = max(gullyVal, g * rib.strength * 0.85f)
                }
            }
        }
        ribVal *= ribEnv
        gullyVal *= ribEnv

        // One fold per rib: 1 on the ridge line, 0 in the hollow halfway to the next one.
        var fold = 0f
        var foldVal = 0.5f
        if (spec.drawn) {
            var nearest = PI.toFloat()
            for (rib in spec.ribs) {
                val split = if (u <= rib.forkAt) 0f else rib.forkSpread * ((u - rib.forkAt) / (1f - rib.forkAt)).pow(0.82f) * 0.5f
                val da = abs(wrapAngle(theta - rib.angle - rib.bend * u))
                nearest = min(nearest, abs(da - split))
            }
            val halfGap = PI.toFloat() / spec.ribs.size
            foldVal = 0.5f + 0.5f * cos(min(1f, nearest / halfGap) * PI.toFloat())
            fold = (foldVal - 0.5f) * 0.20f * ribEnv
        }

        // Smoothly eroded geological rock terraces and natural folds (below Nyquist — erosion, never broken glass).
        val cragNoise = Noise.ridged(ca * 1.75f + u * 1.55f + seed * 0.17f, sa * 1.75f - u * 1.25f, seed + 41, 2)
        val strataPhase = yFrac * spec.strataFreq + 0.35f * Noise.value(ca * 1.8f + seed, sa * 1.8f, u * 2.2f)
        val strataStep = sin(strataPhase * TURN) * spec.strataAmp * Painter.step(0.08f, 0.26f, u) * Painter.step(0.92f, 0.72f, u)
        // Thin concave foot apron flares gently outward near u -> 1 so the base runs out softly into any ground.
        val apron = 1f + 0.16f * Painter.step(0.72f, 1.0f, u)
        val facet = (0.88f + 0.18f * cragNoise + ribVal * 0.64f - gullyVal * 0.42f + strataStep * 0.75f + fold) * apron

        // Ridge line spine spreads points along local X even at u = 0 (eliminates cone point!).
        val ridgeSpan = spec.ridgeLen * 0.5f * (1f - 0.45f * u)
        val rx = spec.radiusX * flare * facet
        val rz = spec.radiusZ * flare * facet
        var lx = ca * (ridgeSpan + rx * (1f - 0.22f * (1f - u)))
        var lz = sa * rz

        // Overhang / lean shear: upper crag shifts sideways along leanDir without flipping faces.
        if (spec.leanAmt > 0f) {
            val lift = (1f - u).coerceAtLeast(0f).pow(1.22f)
            val undercut = if (spec.character == Character.LEANING_CLIFF) {
                val facingCliff = (ca * cos(spec.leanDir) + sa * sin(spec.leanDir)).coerceAtLeast(0f)
                -facingCliff * spec.leanAmt * 0.42f * sin(u * PI.toFloat()).coerceAtLeast(0f).pow(1.30f)
            } else 0f
            lx += cos(spec.leanDir) * (spec.leanAmt * lift + undercut)
            lz += sin(spec.leanDir) * (spec.leanAmt * lift + undercut)
        }

        // Concave run-out at the foot (u > 0.78) so the mountain tapers paper-thin into the ground with no hard plate.
        val footEase = Painter.step(1.0f, 0.76f, u)
        val shoulderLedge = strataStep * 0.26f * spec.height * footEase
        val rawY = spec.height * yFrac * Painter.mix(crestProfile, 1f, u.pow(1.1f)) * (0.28f + 0.72f * footEase) + shoulderLedge
        val y = if (u >= 0.999f) -0.004f else (rawY * (1f - 0.92f * Painter.step(0.84f, 1.0f, u))).coerceAtLeast(-0.004f)

        // Rotate by crag yaw and translate to (ox, oz).
        val cy = cos(spec.yaw); val sy = sin(spec.yaw)
        val wx = spec.ox + lx * cy + lz * sy
        val wz = spec.oz - lx * sy + lz * cy

        val cliffVal = (cliffBand + abs(strataStep) * 3.5f).coerceIn(0f, 1f)
        return EvalPoint(wx, y, wz, ribVal, gullyVal, cliffVal, foldVal)
    }

    /** Vertex sRGB pigment in blue-green shan shui layers: pale paper foot, breath of ochre, malachite, azurite. */
    private fun paintVertex(p: EvalPoint, spec: CragSpec, peakH: Float, out: FloatArray) {
        val hNorm = (p.y / max(peakH, 0.1f)).coerceIn(0f, 1f)
        val n1 = Noise.cloud(p.x * 3.1f + 4f, p.y * 2.8f + 2f, p.z * 3.1f + spec.noiseSeed * 0.03f) - 0.5f
        val n2 = Noise.cloud(p.x * 2.2f + 11f, p.y * 3.4f, p.z * 2.2f + spec.noiseSeed * 0.07f) - 0.5f

        // Thin, pale bare-paper run-out at the foot so any ground can meet it; ochre only as a gentle breath.
        val hWarp = (hNorm + n1 * 0.14f).coerceIn(0f, 1f)
        val ochreBreath = Painter.step(0.06f, 0.18f, hWarp) * Painter.step(0.42f, 0.20f, hWarp) * 0.36f
        // A drawn peak stands near, with no air to pale it: the paper of its foot climbs higher.
        val malachiteW = if (spec.drawn) Painter.step(0.22f, 0.52f, hNorm + n1 * 0.20f) else Painter.step(0.14f, 0.44f, hNorm + n1 * 0.20f)
        val azuriteW = Painter.step(0.48f, 0.84f, hNorm + n2 * 0.24f)

        val ribBoost = (p.ribVal * 2.2f).coerceIn(0f, 1f)
        val gullyDark = (p.gullyVal * 2.4f).coerceIn(0f, 1f) * Painter.step(0.06f, 0.22f, hNorm)
        val cliffMix = (p.cliffVal * (0.36f + 0.28f * (1f - azuriteW * 0.5f))).coerceIn(0f, 0.44f) * Painter.step(0.08f, 0.24f, hNorm)

        val wash = if (spec.drawn) Painter.step(0.03f, 0.20f, hNorm) else 0f
        for (k in 0..2) {
            var c = Painter.mix(PAPER_FOOT[k], OCHRE[k], ochreBreath)
            val mal = Painter.mix(MALACHITE_DEEP[k], MALACHITE_WARM[k], 0.45f + 0.42f * ribBoost + n2 * 0.30f)
            c = Painter.mix(c, Painter.mix(MALACHITE[k], mal, 0.65f), malachiteW)
            val az = Painter.mix(AZURITE_DEEP[k], AZURITE_LIGHT[k], 0.35f + 0.45f * ribBoost + n1 * 0.28f)
            c = Painter.mix(c, Painter.mix(AZURITE[k], az, 0.65f), azuriteW)
            // Sheer cliff faces expose cool weathered mineral stone washed with bare paper.
            c = Painter.mix(c, CLIFF_STONE[k], cliffMix * 0.42f)
            // Forked gullies gather deep ink-teal mineral shade (fading cleanly out at the pale foot).
            c = Painter.mix(c, CREVICE_INK[k], gullyDark * 0.48f)
            if (spec.drawn) {
                // The wash of the folds: ink gathers in the hollows, bare light stays on the ridges.
                c = Painter.mix(c, CREVICE_INK[k], (1f - p.foldVal) * 0.72f * wash)
                c = Painter.mix(c, PAPER_FOOT[k], p.foldVal * p.foldVal * p.foldVal * 0.42f * wash)
            }
            out[k] = c.coerceIn(0f, 1f)
        }
    }

    private fun MeshBuffer.buildCragMesh(spec: CragSpec, rings: Int, sides: Int, peakH: Float) {
        val col = FloatArray(3)
        // Build descending rings from crest (u = 0.012) to thin foot (u = 1.0) with aligned meridian flow (no sawtooth shift).
        val ringStarts = IntArray(rings + 1)
        for (i in 0..rings) {
            val u = ringDepth(i, rings)
            ringStarts[i] = vertexCount
            for (s in 0 until sides) {
                val theta = s * TURN / sides
                val pt = evalCrag(spec, u, theta)
                paintVertex(pt, spec, peakH, col)
                color(col[0], col[1], col[2])
                vertex(pt.x, pt.y, pt.z)
            }
        }

        // Paper-thin closed base cap at y = -0.004f preserves strictly positive signed volume without a hard plate.
        val footCenter = EvalPoint(spec.ox, -0.004f, spec.oz, 0f, 0f, 0f)
        paintVertex(footCenter, spec, peakH, col)
        color(col[0], col[1], col[2])
        val bottom = vertex(spec.ox, -0.004f, spec.oz)

        // Stitch the top crest ring across the ridge axis (preserving concave saddles and broken peaks!).
        val half = sides / 2
        val r0 = ringStarts[0]
        for (s in 0 until half) {
            val a = r0 + s
            val b = r0 + s + 1
            val c = r0 + (sides - s - 1) % sides
            val d = r0 + (sides - s) % sides
            if (s == 0) {
                triangle(a, b, c)
            } else if (s == half - 1) {
                triangle(a, b, d)
            } else {
                triangle(a, b, c)
                triangle(a, c, d)
            }
        }

        // Side skirt rings: theta increases CCW from above (cos, -sin), matching Shapes.kt outward winding!
        for (s in 0 until sides) {
            val t = (s + 1) % sides
            for (i in 0 until rings) {
                val up = ringStarts[i]
                val lo = ringStarts[i + 1]
                if ((i and 1) == 0) {
                    triangle(up + s, lo + s, lo + t)
                    triangle(up + s, lo + t, up + t)
                } else {
                    triangle(up + s, lo + s, up + t)
                    triangle(up + t, lo + s, lo + t)
                }
            }
            val last = ringStarts[rings]
            triangle(bottom, last + t, last + s)
        }
    }

    /** Approximates outward surface normal of [spec] at ([u], [theta]). */
    private fun cragNormal(spec: CragSpec, u: Float, theta: Float, out: FloatArray) {
        val p0 = evalCrag(spec, (u - 0.02f).coerceAtLeast(0.01f), theta)
        val p1 = evalCrag(spec, (u + 0.02f).coerceAtMost(0.99f), theta)
        val q0 = evalCrag(spec, u, theta - 0.06f)
        val q1 = evalCrag(spec, u, theta + 0.06f)
        val ux = p1.x - p0.x; val uy = p1.y - p0.y; val uz = p1.z - p0.z
        val vx = q1.x - q0.x; val vy = q1.y - q0.y; val vz = q1.z - q0.z
        // Cross(d/dtheta, d/du) points outward when theta is CCW from above and u goes downward.
        var nx = vy * uz - vz * uy
        var ny = vz * ux - vx * uz
        var nz = vx * uy - vy * ux
        val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
        nx /= nl; ny /= nl; nz /= nl
        val rx = p0.x - spec.ox; val rz = p0.z - spec.oz
        if (nx * rx + nz * rz < 0f && ny < 0.35f) { nx = -nx; ny = -ny; nz = -nz }
        out[0] = nx; out[1] = ny; out[2] = nz
    }

    /** Adds a tapered calligraphic stroke along [pts] lifted slightly off the rock surface. */
    private fun addRibbonStroke(
        fol: FoliageBuilder,
        pts: Array<FloatArray>,
        nrm: FloatArray,
        width: Float,
        col: FloatArray,
        ink: Float,
    ) {
        val n = pts.size
        if (n < 3) return
        val tx = pts[n - 1][0] - pts[0][0]
        val ty = pts[n - 1][1] - pts[0][1]
        val tz = pts[n - 1][2] - pts[0][2]
        var sx = ty * nrm[2] - tz * nrm[1]
        var sy = tz * nrm[0] - tx * nrm[2]
        var sz = tx * nrm[1] - ty * nrm[0]
        val sl = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-5f)
        sx /= sl; sy /= sl; sz /= sl
        val lift = width * 1.15f + 0.005f

        var prevL = -1; var prevR = -1
        for (i in 0 until n) {
            val t = i.toFloat() / (n - 1)
            val w = width * sin(t * PI.toFloat()).coerceAtLeast(0.05f)
            val px = pts[i][0] + nrm[0] * lift
            val py = pts[i][1] + nrm[1] * lift
            val pz = pts[i][2] + nrm[2] * lift
            if (i == 0 || i == n - 1) {
                val tip = fol.vertex(px, py, pz, col, ink)
                if (i == n - 1 && prevL >= 0) fol.triangle(prevL, prevR, tip)
                prevL = tip; prevR = tip
            } else {
                val l = fol.vertex(px - sx * w, py - sy * w, pz - sz * w, col, ink)
                val r = fol.vertex(px + sx * w, py + sy * w, pz + sz * w, col, ink)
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

    private fun ringDepth(i: Int, rings: Int) = if (i == 0) 0.012f else (i.toFloat() / rings).pow(1.02f)

    /** The point of [skin] at descent [u] and azimuth [theta], and in [nrm] the outward normal of its triangle. */
    private fun onSkin(skin: Skin, u: Float, theta: Float, nrm: FloatArray): FloatArray {
        var i = 0
        while (i < skin.rings - 1 && ringDepth(i + 1, skin.rings) < u) i++
        val top = ringDepth(i, skin.rings)
        val bottom = ringDepth(i + 1, skin.rings)
        val g = ((u - top) / (bottom - top)).coerceIn(0f, 1f)
        var turn = (theta / TURN * skin.sides) % skin.sides
        if (turn < 0f) turn += skin.sides
        val side = turn.toInt().coerceAtMost(skin.sides - 1)
        val f = turn - side
        fun corner(ring: Int, s: Int) = evalCrag(skin.spec, ringDepth(ring, skin.rings), (s % skin.sides) * TURN / skin.sides)
        val upS = corner(i, side); val upT = corner(i, side + 1)
        val loS = corner(i + 1, side); val loT = corner(i + 1, side + 1)
        // The same split of each quad as in buildCragMesh.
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
            // Just clear of the rock, never as far as would show beside the outline.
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

    /** Broken ink strokes tracing the jagged ridge crest and upper cliff lips. */
    private fun addCrestStrokes(fol: FoliageBuilder, spec: CragSpec, count: Int, d: Dice) {
        val nrm = FloatArray(3)
        for (i in 0 until count) {
            val a0 = i * TURN / count + d.range(-0.12f, 0.12f)
            val span = d.range(0.20f, 0.42f)
            val uBase = d.range(0.02f, 0.16f)
            val pts = Array(4) { k ->
                val f = k / 3f
                val p = evalCrag(spec, (uBase + f * 0.04f).coerceAtMost(0.3f), a0 + f * span)
                floatArrayOf(p.x, p.y, p.z)
            }
            cragNormal(spec, uBase + 0.02f, a0 + span * 0.5f, nrm)
            addRibbonStroke(fol, pts, nrm, d.range(0.005f, 0.011f), INK_CREST, 0.92f)
        }
    }

    /**
     * Calligraphic texture strokes (*cunfa*) laid in coherent parallel bundles/sheaves hugging the
     * shaded flank of every descending fold and forked gully — never scattered as isolated single marks.
     */
    private fun addFoldStrokes(fol: FoliageBuilder, spec: CragSpec, perSheaf: Int, d: Dice) {
        if (perSheaf <= 0 || spec.ribs.isEmpty()) return
        val nrm = FloatArray(3)
        for ((rIdx, rib) in spec.ribs.withIndex()) {
            // Alternate which side of each rib carries the main shaded hemp-fiber (*pima cun*) sheaf.
            val shadeSide = if (rIdx % 2 == 0) 1f else -1f

            // 1. Upper-to-mid primary sheaf following the rib crest down toward its fork.
            val uBase0 = d.range(0.10f, 0.22f)
            val uLen0 = d.range(0.24f, 0.38f)
            for (k in 0 until perSheaf) {
                val frac = k.toFloat() / max(1, perSheaf - 1)
                val off = shadeSide * (0.022f + frac * 0.13f) + d.range(-0.008f, 0.008f)
                val u0 = (uBase0 + frac * 0.06f + d.range(-0.02f, 0.02f)).coerceIn(0.06f, 0.65f)
                val u1 = (u0 + uLen0 * (0.82f + 0.28f * (1f - frac))).coerceAtMost(0.76f)
                val pts = Array(5) { m ->
                    val u = Painter.mix(u0, u1, m / 4f)
                    val base = rib.angle + rib.bend * u
                    val a = if (u < rib.forkAt) base + off
                    else base + shadeSide * rib.forkSpread * ((u - rib.forkAt) / (1f - rib.forkAt)).pow(0.82f) + off * 0.85f
                    val p = evalCrag(spec, u, a)
                    floatArrayOf(p.x, p.y, p.z)
                }
                if (pts[4][1] < 0.07f) continue
                cragNormal(spec, (u0 + u1) * 0.5f, rib.angle + rib.bend * (u0 + u1) * 0.5f + off, nrm)
                val w = d.range(0.006f, 0.0105f) * (1.10f - 0.25f * frac)
                addRibbonStroke(fol, pts, nrm, w, INK_STROKE, 0.84f)
            }

            // 2. Lower forked-leg sheaf curving down the opposite fork branch into the incised gully.
            val forkCount = max(2, perSheaf - 1)
            val legBranch = -shadeSide
            for (k in 0 until forkCount) {
                val frac = k.toFloat() / max(1, forkCount - 1)
                val off = -legBranch * (0.018f + frac * 0.10f)
                val u0 = (rib.forkAt - 0.04f + frac * 0.05f).coerceIn(0.28f, 0.62f)
                val u1 = (u0 + d.range(0.18f, 0.28f)).coerceAtMost(0.78f)
                val pts = Array(4) { m ->
                    val u = Painter.mix(u0, u1, m / 3f)
                    val base = rib.angle + rib.bend * u
                    val split = if (u <= rib.forkAt) 0f else legBranch * rib.forkSpread * ((u - rib.forkAt) / (1f - rib.forkAt)).pow(0.82f)
                    val p = evalCrag(spec, u, base + split + off)
                    floatArrayOf(p.x, p.y, p.z)
                }
                if (pts[3][1] < 0.07f) continue
                cragNormal(spec, (u0 + u1) * 0.5f, rib.angle + rib.bend * (u0 + u1) * 0.5f + off, nrm)
                val col = FoliageBuilder.blend(INK_STROKE, CREVICE_INK, 0.35f)
                addRibbonStroke(fol, pts, nrm, d.range(0.0055f, 0.0095f), col, 0.78f)
            }
        }
    }

    /** Clusters of dark moss dots (dian tai) along ridge shoulders and rock ledges. */
    private fun addMossDots(fol: FoliageBuilder, spec: CragSpec, clusters: Int, d: Dice) {
        val nrm = FloatArray(3)
        for (c in 0 until clusters) {
            val baseU = d.range(0.06f, 0.58f)
            val baseA = if (spec.ribs.isNotEmpty() && c % 2 == 0) {
                spec.ribs[c % spec.ribs.size].angle + d.range(-0.18f, 0.18f)
            } else {
                d.range(0f, TURN)
            }
            val dots = 3 + (d.next() * 4f).toInt()
            for (k in 0 until dots) {
                val u = (baseU + d.range(-0.07f, 0.07f)).coerceIn(0.03f, 0.72f)
                val a = baseA + d.range(-0.22f, 0.22f)
                val pt = evalCrag(spec, u, a)
                if (pt.y < 0.10f) continue
                cragNormal(spec, u, a, nrm)
                // Build a tangent frame for a flat painted ink dab (2 triangles = 1 diamond/oval).
                var ux = -nrm[2]; var uy = 0f; var uz = nrm[0]
                val ul = hypot(ux, uz)
                if (ul < 1e-4f) { ux = 1f; uz = 0f } else { ux /= ul; uz /= ul }
                val vx = nrm[1] * uz - nrm[2] * uy
                val vy = nrm[2] * ux - nrm[0] * uz
                val vz = nrm[0] * uy - nrm[1] * ux
                val lift = 0.010f
                val cx = pt.x + nrm[0] * lift; val cy = pt.y + nrm[1] * lift; val cz = pt.z + nrm[2] * lift
                val rx = d.range(0.018f, 0.032f)
                val ry = rx * d.range(0.62f, 0.95f)
                val col = if (k % 2 == 0) MOSS_DARK else MOSS_JADE
                val v0 = fol.vertex(cx - ux * rx, cy - uy * rx, cz - uz * rx, col, 0.94f)
                val v1 = fol.vertex(cx + vx * ry, cy + vy * ry, cz + vz * ry, col, 0.88f)
                val v2 = fol.vertex(cx + ux * rx, cy + uy * rx, cz + uz * rx, col, 0.94f)
                val v3 = fol.vertex(cx - vx * ry, cy - vy * ry, cz - vz * ry, col, 0.92f)
                fol.triangle(v0, v1, v2)
                fol.triangle(v0, v2, v3)
            }
        }
    }

    /** A luminous silver-white waterfall cascading down a cleft into a mist puff at the foot. */
    private fun addWaterfall(fol: FoliageBuilder, b: ItemBuilder, main: CragSpec, skin: Skin?, side: Float, d: Dice) {
        // With sa = -sin(theta), front (+z) is at theta = -PI/2 (3*PI/2).
        val fallAngle = -PI.toFloat() * 0.5f + side * d.range(0.08f, 0.42f)
        val nrm = FloatArray(3)
        val steps = b.pick(11, 8, 5, if (skin == null) 0 else 4)
        if (steps == 0) return
        val uStart = d.range(0.24f, 0.36f)
        val uEnd = 0.90f
        var pL = -1; var pR = -1; var pC = -1
        var footPt = evalCrag(main, uEnd, fallAngle)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val u = Painter.mix(uStart, uEnd, t)
            val a = fallAngle + sin(t * 4.5f) * 0.045f
            val pt = evalCrag(main, u, a)
            if (i == steps) footPt = pt
            val on: FloatArray
            val lift: Float
            if (skin == null) {
                cragNormal(main, u, a, nrm)
                on = floatArrayOf(pt.x, pt.y, pt.z)
                lift = 0.018f + 0.008f * sin(t * PI.toFloat())
            } else {
                on = onSkin(skin, u, a, nrm)
                lift = STROKE_LIFT
            }
            val cx = on[0] + nrm[0] * lift; val cy = on[1] + nrm[1] * lift; val cz = on[2] + nrm[2] * lift
            var sx = -nrm[2]; var sz = nrm[0]
            val sl = hypot(sx, sz).coerceAtLeast(1e-4f)
            sx /= sl; sz /= sl
            val halfW = (0.022f + 0.032f * t) * (0.85f + 0.25f * sin(t * 9f))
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
        // Two thin ink-jade water threads inside the cascade.
        for (thread in floatArrayOf(-0.35f, 0.30f)) {
            if (skin != null) {
                addSkinStroke(fol, skin, 8, 0.0045f, WATER_THREAD, 0.55f) { t ->
                    Painter.mix(uStart + 0.06f, uEnd - 0.06f, t) to fallAngle + thread * 0.06f
                }
                continue
            }
            val pts = Array(5) { k ->
                val f = k / 4f
                val p = evalCrag(main, Painter.mix(uStart + 0.06f, uEnd - 0.06f, f), fallAngle + thread * 0.06f)
                floatArrayOf(p.x, p.y, p.z)
            }
            cragNormal(main, 0.55f, fallAngle, nrm)
            addRibbonStroke(fol, pts, nrm, 0.0045f, WATER_THREAD, 0.55f)
        }
        // Spray mist at the waterfall foot. On a near drawn peak it would swell to a cloud lying on the face.
        if (skin == null) b.sheet(
            PaintTexture.MIST,
            floatArrayOf(footPt.x, max(0.02f, footPt.y - 0.04f), footPt.z + 0.06f, footPt.x, footPt.y + 0.24f, footPt.z + 0.06f),
            1f, 0f, 0.42f, MIST_WHITE, MIST_WHITE, 0.72f,
        )
    }

    /** A tiny gnarled cliff pine perched asymmetrically on a mountain shoulder. */
    private fun addShoulderPine(fol: FoliageBuilder, b: ItemBuilder, host: CragSpec, side: Float, d: Dice) {
        val perchAngle = -PI.toFloat() * 0.5f - side * d.range(0.18f, 0.65f)
        val perchU = d.range(0.16f, 0.30f)
        val base = evalCrag(host, perchU, perchAngle)
        val bx = base.x; val by = base.y - 0.01f; val bz = base.z
        val h = d.range(0.13f, 0.18f)
        val leanX = side * h * d.range(0.45f, 0.85f)
        val leanZ = h * 0.25f

        // Crooked gnarled trunk built as crossed dark ink ribbons.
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

        // Two reaching horizontal boughs + flat pine-needle cloud pads.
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

    /** A translucent bank of mist cutting across the waist and softly veiling the dissolving mountain foot. */
    private fun addMistBank(b: ItemBuilder, d: Dice, side: Float, level: Int) {
        val count = b.pick(6, 4, 3, 2)
        val bandY = d.range(0.14f, 0.25f)
        val tilt = side * d.range(0.05f, 0.10f)
        for (i in 0 until count) {
            val f = if (count == 1) 0f else (i.toFloat() / (count - 1) - 0.5f) * 2f
            // Wrap gently around the front/side arc of the mountain.
            val ang = f * 0.96f + d.range(-0.10f, 0.10f)
            val dist = d.range(0.66f, 0.90f)
            val x = sin(ang) * dist
            val z = cos(ang) * dist
            val y = bandY + f * tilt + d.range(-0.04f, 0.04f)
            val h = d.range(0.24f, 0.36f)
            val w = d.range(0.72f, 1.04f)
            // Tangent across the mountain flank so the mist reads both from eye level and from 45 degrees aside.
            val sx = cos(ang); val sz = -sin(ang)
            b.sheet(
                PaintTexture.MIST,
                floatArrayOf(x, max(0.005f, y - h * 0.52f), z, x, y + h * 0.48f, z),
                sx, sz, w, MIST_WHITE, MIST_WHITE, if (level < 3) 0.74f else 0.56f,
            )
        }
    }

    /** The bank of mist of a drawn peak: thin wisps high on the waist. */
    private fun addWaistMist(b: ItemBuilder, d: Dice, side: Float, level: Int) {
        val count = b.pick(6, 4, 3, 2)
        val bandY = d.range(0.36f, 0.43f)
        val tilt = side * d.range(0.005f, 0.02f)
        for (i in 0 until count) {
            val f = if (count == 1) 0f else (i.toFloat() / (count - 1) - 0.5f) * 2f
            // Wrap gently around the front/side arc of the mountain.
            val ang = f * 0.65f + d.range(-0.08f, 0.08f)
            val dist = d.range(0.66f, 0.90f)
            val x = sin(ang) * dist
            val z = cos(ang) * dist
            val y = bandY + f * tilt + d.range(-0.015f, 0.015f)
            val w = d.range(0.85f, 1.10f)
            val h = w * 0.075f
            // Each wisp lies across the face, with the off-centre wisps wrapping back along the shoulders.
            b.sheet(
                PaintTexture.MIST,
                floatArrayOf(x, max(0.005f, y - h * 0.52f), z, x, y + h * 0.48f, z),
                1f, 0f, w, MIST_WHITE, MIST_WHITE, if (level < 3) 0.50f else 0.42f,
            )
        }
    }

    /**
     * Low mist in front of the foot, so the rock rises out of it and no hard line meets the ground. It stays
     * within the circle of the rock itself: mist never makes a mountain wider or moves what stands around it.
     */
    private fun addFootMist(b: ItemBuilder, crag: CragSpec, d: Dice) {
        val count = b.pick(4, 3, 3, 2)
        val far = (0 until 24).maxOf { k -> evalCrag(crag, 1f, k * TURN / 24).let { hypot(it.x, it.z) } }
        for (i in 0 until count) {
            val f = (i.toFloat() / (count - 1) - 0.5f) * 2f
            val x = crag.ox + f * crag.radiusX * 0.9f + d.range(-0.06f, 0.06f)
            val z = crag.oz + crag.radiusZ * (1.12f - 0.30f * f * f) + d.range(-0.03f, 0.03f)
            val h = crag.height * d.range(0.08f, 0.13f)
            val room = sqrt(max(0f, far * far - z * z)) - abs(x)
            val width = min(crag.radiusX * d.range(0.8f, 1.1f), 2f * room)
            // A short piece would show as a round puff.
            if (width < crag.radiusX * 0.6f) continue
            b.sheet(PaintTexture.MIST, floatArrayOf(x, 0.005f, z, x, h, z), 1f, 0f, width, MIST_WHITE, MIST_WHITE, 0.40f)
        }
    }
}
