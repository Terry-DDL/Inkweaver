package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.Detail
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.SubjectMaterial
import dev.inkweaver.app.form.WorldPlan
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-107b: General coat rules verified on made-up beings from random seeds (0..12 legs, varied heads/wings/materials,
 * minimal flat designs and multi-patch small-blend designs) plus optional before-beside-after preview sheet.
 */
class CoatTest {

    private val preview = CreaturePreviewTest()

    internal data class SeededBeing(val label: String, val seed: Long, val design: FormDesign)

    /** Builds a procedural made-up being purely from [seed] and optional structural profile. */
    internal fun madeUpBeing(
        seed: Long,
        forcedLegs: Int? = null,
        forcedHeads: Int? = null,
        forcedMaterial: SubjectMaterial? = null,
        forcedPattern: SkinPattern? = null,
        withPatches: Boolean? = null,
        withWings: Boolean? = null,
        withTail: Boolean? = null,
        forcedTint: Int? = null,
    ): FormDesign {
        val rng = Random(seed)
        val legChoices = intArrayOf(0, 2, 3, 4, 6, 8, 10, 12)
        val legs = forcedLegs ?: legChoices[rng.nextInt(legChoices.size)]
        val heads = forcedHeads ?: rng.nextInt(0, 3) // 0, 1, or 2 heads
        val mat = forcedMaterial ?: when (rng.nextInt(4)) {
            0 -> SubjectMaterial.SOFT
            1 -> SubjectMaterial.AIR
            2 -> SubjectMaterial.SHELL
            else -> SubjectMaterial.SOFT
        }
        val pat = forcedPattern ?: when (mat) {
            SubjectMaterial.AIR -> if (rng.nextBoolean()) SkinPattern.FEATHERS else SkinPattern.NONE
            SubjectMaterial.SHELL -> if (rng.nextBoolean()) SkinPattern.SCALES else SkinPattern.NONE
            else -> when (rng.nextInt(4)) {
                0 -> SkinPattern.NONE
                1 -> SkinPattern.STRIPES
                2 -> SkinPattern.CLOUDS
                else -> SkinPattern.NONE
            }
        }
        val patches = withPatches ?: rng.nextBoolean()
        val wings = withWings ?: (mat == SubjectMaterial.AIR || rng.nextFloat() < 0.35f)
        val tail = withTail ?: (rng.nextFloat() < 0.7f)

        val palette = intArrayOf(0x7c573c, 0x8d6346, 0x62745b, 0x5c6f82, 0xb86f3e, 0x70586e, 0x9b7a48, 0x4c685e)
        val accents = intArrayOf(0xd6a64f, 0xc44e32, 0x364a63, 0xe8cf96, 0x8f3a28, 0x568472)
        val tint = forcedTint ?: palette[rng.nextInt(palette.size)]
        val accent = accents[rng.nextInt(accents.size)]

        val bodyLen = 1.1f + rng.nextFloat() * 1.1f
        val bodyR = 0.24f + rng.nextFloat() * 0.24f
        val legLen = if (legs == 0) 0f else (0.55f + rng.nextFloat() * 0.75f)
        val bodyY = max(bodyR * 1.25f, legLen + bodyR * 0.65f)
        val arch = (rng.nextFloat() - 0.5f) * 0.28f

        val parts = ArrayList<Part>()
        val details = ArrayList<Detail>()

        // Torso spine along -X (front) to +X (rear).
        val spine = FloatArray(4 * 4)
        for (i in 0 until 4) {
            val t = i / 3f
            val x = -bodyLen * 0.5f + bodyLen * t
            val y = bodyY + sin(t * PI.toFloat()) * arch
            val r = bodyR * (0.78f + 0.34f * sin(t * PI.toFloat()))
            spine[i * 4] = x; spine[i * 4 + 1] = y; spine[i * 4 + 2] = 0f; spine[i * 4 + 3] = r
        }
        parts += Limb(spine, blend = 0.18f, mirror = false)

        // Optional small-blend colour patches (chest, saddle, crown) testing soft hair-line transitions.
        if (patches) {
            val lightPatch = 0xf0e4cc
            val darkPatch = 0x352b29
            val warmPatch = 0xb4492e
            parts += Ball(
                P3(-bodyLen * 0.42f, bodyY - bodyR * 0.14f, 0f),
                P3(bodyR * 0.72f, bodyR * 0.76f, bodyR * 0.78f),
                cut = false, blend = 0.05f, mirror = false, color = lightPatch,
            )
            parts += Ball(
                P3(bodyLen * 0.08f, bodyY + bodyR * 0.56f, 0f),
                P3(bodyLen * 0.30f, bodyR * 0.52f, bodyR * 0.76f),
                cut = false, blend = 0.055f, mirror = false, color = warmPatch,
            )
            parts += Ball(
                P3(bodyLen * 0.12f, bodyY - bodyR * 0.62f, 0f),
                P3(bodyLen * 0.36f, bodyR * 0.48f, bodyR * 0.70f),
                cut = false, blend = 0.06f, mirror = false, color = lightPatch,
            )
            if (heads > 0) {
                parts += Ball(
                    P3(-bodyLen * 0.68f, bodyY + bodyR * 1.15f, 0f),
                    P3(bodyR * 0.46f, bodyR * 0.24f, bodyR * 0.44f),
                    cut = false, blend = 0.045f, mirror = false, color = darkPatch,
                )
            }
        }

        // Heads (0, 1, or 2) with eyes.
        val headR = bodyR * (0.62f + rng.nextFloat() * 0.26f)
        for (h in 0 until heads) {
            val sideZ = if (heads == 1) 0f else if (h == 0) headR * 1.05f else -headR * 1.05f
            val neckLen = bodyR * (0.55f + rng.nextFloat() * 0.75f)
            val hx = -bodyLen * 0.5f - neckLen * 0.7f
            val hy = bodyY + neckLen * 0.65f + (if (h == 1) 0.08f else 0f)
            parts += Limb(
                floatArrayOf(
                    -bodyLen * 0.42f, bodyY + bodyR * 0.2f, sideZ * 0.35f, bodyR * 0.52f,
                    hx, hy, sideZ, headR * 0.58f,
                ),
                blend = 0.14f, mirror = false,
            )
            parts += Ball(P3(hx - headR * 0.18f, hy + headR * 0.12f, sideZ), P3(headR, headR * 0.90f, headR * 0.88f), cut = false, blend = 0.10f, mirror = false)
            val eyeZ = headR * 0.45f
            val eyeR = (headR * 0.20f).coerceIn(0.04f, 0.085f)
            details += Eye(P3(hx - headR * 0.88f, hy + headR * 0.18f, sideZ + eyeZ), eyeR, P3(-1f, 0f, 0.25f), 0x488a68, mirror = false)
            details += Eye(P3(hx - headR * 0.88f, hy + headR * 0.18f, sideZ - eyeZ), eyeR, P3(-1f, 0f, -0.25f), 0x488a68, mirror = false)
        }

        // Legs (0..12, including odd counts like 3).
        val pairs = legs / 2
        val legR = (bodyR * (0.24f + rng.nextFloat() * 0.14f)).coerceIn(0.055f, 0.16f)
        for (p in 0 until pairs) {
            val t = if (pairs == 1) 0.5f else p.toFloat() / (pairs - 1)
            val lx = -bodyLen * 0.38f + bodyLen * 0.76f * t
            val zOff = bodyR * 0.68f
            val footZ = zOff + legR * 0.5f
            parts += Limb(
                floatArrayOf(
                    lx, bodyY - bodyR * 0.30f, zOff, legR * 1.15f,
                    lx + (rng.nextFloat() - 0.5f) * 0.12f, legLen * 0.52f, footZ, legR * 0.82f,
                    lx, 0.08f, footZ, legR * 0.68f,
                ),
                blend = 0.10f, mirror = true, move = PartMove.STEP,
            )
            if (patches) {
                parts += Ball(P3(lx - 0.03f, 0.07f, footZ), P3(legR * 1.2f, legR * 0.75f, legR * 0.95f), cut = false, blend = 0.04f, mirror = true, color = 0xf0e4cc)
            }
        }
        if (legs % 2 == 1) {
            val lx = bodyLen * 0.32f
            parts += Limb(
                floatArrayOf(lx, bodyY - bodyR * 0.30f, 0f, legR * 1.1f, lx + 0.05f, legLen * 0.5f, 0f, legR * 0.8f, lx, 0.08f, 0f, legR * 0.7f),
                blend = 0.10f, mirror = false, move = PartMove.STEP,
            )
        }

        // Optional wings.
        if (wings) {
            val wx = -bodyLen * 0.08f
            val wy = bodyY + bodyR * 0.45f
            val span = bodyLen * 0.75f
            details += Fan(
                root = P3(wx, wy, bodyR * 0.68f),
                tips = listOf(
                    P3(wx - span * 0.15f, wy + span * 0.55f, bodyR * 0.68f + span * 0.85f),
                    P3(wx + span * 0.25f, wy + span * 0.42f, bodyR * 0.68f + span * 0.95f),
                    P3(wx + span * 0.58f, wy + span * 0.18f, bodyR * 0.68f + span * 0.68f),
                ),
                width = 0.18f, color = tint, mirror = true, move = PartMove.FLAP, web = 0.9f,
            )
        }

        // Optional tail.
        if (tail) {
            val tx0 = bodyLen * 0.48f
            parts += Limb(
                floatArrayOf(
                    tx0, bodyY, 0f, bodyR * 0.38f,
                    tx0 + bodyLen * 0.32f, bodyY + 0.14f, 0.06f, bodyR * 0.24f,
                    tx0 + bodyLen * 0.58f, bodyY + 0.30f, -0.04f, bodyR * 0.14f,
                ),
                blend = 0.10f, mirror = false, move = PartMove.WAG,
                color = if (patches) accent else null,
            )
        }

        return FormDesign(
            name = "seed-$seed",
            story = "Made-up creature from seed $seed.",
            kind = DesignKind.CREATURE,
            viewDistance = 6f,
            skin = Skin(pat, tint = tint, accent = accent, dark = 0.05f),
            parts = parts,
            details = details,
            world = WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
            life = LifePlan(material = mat),
        )
    }

    internal fun sixMadeUpBeings(): List<SeededBeing> = listOf(
        // 1. Minimal plain brown quadruped: no patches, SkinPattern.NONE — tests "never one flat brown"
        SeededBeing("01_minimal_brown", 1017L, madeUpBeing(1017L, forcedLegs = 4, forcedHeads = 1, forcedMaterial = SubjectMaterial.SOFT, forcedPattern = SkinPattern.NONE, withPatches = false, withWings = false, withTail = true, forcedTint = 0x7d583c)),
        // 2. Multi-patch six-legged crawler with small-blend patches — tests soft edges along hair
        SeededBeing("02_sixleg_patches", 2029L, madeUpBeing(2029L, forcedLegs = 6, forcedHeads = 1, forcedMaterial = SubjectMaterial.SOFT, forcedPattern = SkinPattern.NONE, withPatches = true, withWings = false, withTail = true, forcedTint = 0xc9833d)),
        // 3. Two-headed feathered flyer — tests feathers in their direction + readable markings
        SeededBeing("03_twohead_feathers", 3041L, madeUpBeing(3041L, forcedLegs = 2, forcedHeads = 2, forcedMaterial = SubjectMaterial.AIR, forcedPattern = SkinPattern.FEATHERS, withPatches = true, withWings = true, withTail = true, forcedTint = 0x4f748c)),
        // 4. Legless scaled wyrm — tests scales in their direction + countershading
        SeededBeing("04_legless_scales", 4057L, madeUpBeing(4057L, forcedLegs = 0, forcedHeads = 1, forcedMaterial = SubjectMaterial.SHELL, forcedPattern = SkinPattern.SCALES, withPatches = false, withWings = false, withTail = true, forcedTint = 0x4e6e58)),
        // 5. Ten-legged striped walker with patches — tests stripes readability + soft patch borders
        SeededBeing("05_tenleg_stripes", 5077L, madeUpBeing(5077L, forcedLegs = 10, forcedHeads = 1, forcedMaterial = SubjectMaterial.SOFT, forcedPattern = SkinPattern.STRIPES, withPatches = true, withWings = false, withTail = false, forcedTint = 0xb8763e)),
        // 6. Minimal headless three-legged creature — tests minimal coat + slender torso countershading
        SeededBeing("06_threeleg_minimal", 6089L, madeUpBeing(6089L, forcedLegs = 3, forcedHeads = 0, forcedMaterial = SubjectMaterial.SOFT, forcedPattern = SkinPattern.NONE, withPatches = false, withWings = false, withTail = true, forcedTint = 0x6f5a46)),
    )

    private fun lumaOf(argb: Int): Double =
        (((argb shr 16) and 255) * 0.299 + ((argb shr 8) and 255) * 0.587 + (argb and 255) * 0.114) / 255.0

    private fun sampleAt(pic: SkinPicture, u: Float, v: Float): Int {
        val px = (u * (pic.width - 1)).toInt().coerceIn(0, pic.width - 1)
        val py = (v * (pic.height - 1)).toInt().coerceIn(0, pic.height - 1)
        return pic.pixels[py * pic.width + px]
    }

    @Test
    fun minimalDesignsHaveDarkerBackLighterBellySoftEdgeAndNoFlatBrown() {
        val seeds = longArrayOf(1017L, 6089L, 7123L, 8419L, 9533L)
        val legCounts = intArrayOf(4, 3, 0, 8, 12)
        for (i in seeds.indices) {
            val seed = seeds[i]
            val design = madeUpBeing(
                seed,
                forcedLegs = legCounts[i],
                forcedHeads = if (i % 2 == 0) 1 else 0,
                forcedMaterial = SubjectMaterial.SOFT,
                forcedPattern = SkinPattern.NONE,
                withPatches = false,
                withWings = false,
                withTail = true,
                forcedTint = 0x7b563a,
            )
            val built = FormEngine.build(design, seed, PaintLimits.FORM)
            val world = PaintedWorld.of(built, design.skin, seed)
            val pic = world.skinPicture
            assertNotNull("seed=$seed has skin picture", pic)
            pic!!
            val shapes = SkinUv.shapesFor(design)
            val torsoShapes = shapes.filter { !it.isAppendage }
            assertTrue("seed=$seed keeps at least one non-appendage torso shape", torsoShapes.isNotEmpty())
            val batch = world.batches.first { it.layer == PaintLayer.SCULPTURE && it.texture == PaintTexture.SKIN }
            val pos = batch.positions
            val vc = pos.size / 3
            val isTorsoVert = BooleanArray(vc)
            var torsoMinY = Float.MAX_VALUE; var torsoMaxY = -Float.MAX_VALUE
            for (v in 0 until vc) {
                val px = pos[v * 3]; val py = pos[v * 3 + 1]; val pz = pos[v * 3 + 2]
                var bestD = Float.MAX_VALUE; var bestS: SkinUv.Shape? = null
                for (s in shapes) {
                    val d = s.distance(px, py, pz)
                    if (d < bestD) { bestD = d; bestS = s }
                }
                if (bestS != null && !bestS.isAppendage) {
                    isTorsoVert[v] = true
                    if (py < torsoMinY) torsoMinY = py
                    if (py > torsoMaxY) torsoMaxY = py
                }
            }
            val torsoH = (torsoMaxY - torsoMinY).coerceAtLeast(0.15f)
            var backSum = 0.0; var backN = 0
            var bellySum = 0.0; var bellyN = 0
            val flankLumas = ArrayList<Double>()
            val torsoMidY = (torsoMinY + torsoMaxY) * 0.5f
            for (v in 0 until vc) {
                if (!isTorsoVert[v]) continue
                val py = pos[v * 3 + 1]
                val yNorm = (py - torsoMinY) / torsoH
                val luma = lumaOf(sampleAt(pic, batch.uvs[v * 2], batch.uvs[v * 2 + 1]))
                if (yNorm > 0.72f) { backSum += luma; backN++ }
                else if (yNorm < 0.24f) { bellySum += luma; bellyN++ }
                else if (abs(py - torsoMidY) < torsoH * 0.20f) flankLumas += luma
            }
            assertTrue("seed=$seed sampled back=$backN belly=$bellyN flank=${flankLumas.size}", backN > 20 && bellyN > 20 && flankLumas.size > 20)
            val backMean = backSum / backN
            val bellyMean = bellySum / bellyN
            assertTrue(
                "seed=$seed (legs=${legCounts[i]}) belly ($bellyMean) must be clearly lighter than back ($backMean)",
                bellyMean > backMean + 0.09,
            )
            // Never one flat brown, never noisy: flank luminance has organic variation within a painterly band.
            val flankMean = flankLumas.average()
            val flankStd = sqrt(flankLumas.sumOf { (it - flankMean) * (it - flankMean) } / flankLumas.size)
            assertTrue("seed=$seed flank is not flat (std=$flankStd)", flankStd > 0.012)
            assertTrue("seed=$seed flank is not noisy (std=$flankStd)", flankStd < 0.16)
        }
    }

    @Test
    fun smallBlendLivingPatchesMeetSoftlyAlongHairNotCutPaper() {
        // Unseen creature with explicit small-blend (0.045..0.06) dark & pale patches on a mid-amber coat.
        val seeds = longArrayOf(2029L, 5077L, 7703L)
        for (seed in seeds) {
            val design = madeUpBeing(
                seed,
                forcedLegs = 4,
                forcedHeads = 1,
                forcedMaterial = SubjectMaterial.SOFT,
                forcedPattern = SkinPattern.NONE,
                withPatches = true,
                withWings = false,
                withTail = false,
                forcedTint = 0xb86e34,
            )
            val built = FormEngine.build(design, seed, PaintLimits.FORM)
            val world = PaintedWorld.of(built, design.skin, seed)
            val pic = world.skinPicture!!
            val shapes = SkinUv.shapesFor(design)
            val batch = world.batches.first { it.layer == PaintLayer.SCULPTURE && it.texture == PaintTexture.SKIN }

            // Sample the surface around small-blend cream patches (paws/chest/belly, blend <= 0.06) vs base amber coat.
            val seamLumas = ArrayList<Double>()
            val baseLumas = ArrayList<Double>()
            val creamLumas = ArrayList<Double>()
            val pos = batch.positions
            for (v in 0 until pos.size / 3) {
                val px = pos[v * 3]; val py = pos[v * 3 + 1]; val pz = pos[v * 3 + 2]
                var d1 = Float.MAX_VALUE; var s1: SkinUv.Shape? = null
                for (s in shapes) {
                    val d = s.distance(px, py, pz)
                    if (d < d1) { d1 = d; s1 = s }
                }
                if (s1 == null) continue
                val c1 = s1.color ?: design.skin.tint
                var d2 = Float.MAX_VALUE; var s2: SkinUv.Shape? = null
                for (s in shapes) {
                    val c = s.color ?: design.skin.tint
                    if (c == c1) continue
                    val d = s.distance(px, py, pz)
                    if (d < d2) { d2 = d; s2 = s }
                }
                if (s2 == null) continue
                val c2 = s2.color ?: design.skin.tint
                val isCreamPair = (c1 == 0xf0e4cc && c2 == design.skin.tint) || (c2 == 0xf0e4cc && c1 == design.skin.tint)
                if (!isCreamPair || min(s1.blend, s2.blend) > 0.075f) continue
                val delta = d2 - d1
                val lum = lumaOf(sampleAt(pic, batch.uvs[v * 2], batch.uvs[v * 2 + 1]))
                if (delta in 0.015f..0.048f) {
                    seamLumas += lum
                } else if (delta > 0.06f) {
                    if (c1 == 0xf0e4cc) creamLumas += lum else baseLumas += lum
                }
            }
            assertTrue("seed=$seed sampled seam=${seamLumas.size} base=${baseLumas.size} cream=${creamLumas.size}", seamLumas.size > 15 && baseLumas.size > 15 && creamLumas.size > 15)
            val baseMean = baseLumas.average()
            val creamMean = creamLumas.average()
            assertTrue("seed=$seed cream patches ($creamMean) remain clearly readable against body ($baseMean)", creamMean > baseMean + 0.14)
            // In delta in [0.015, 0.048], old cut-paper code (w=0.015) has ZERO blending; soft hair-feathered code blends smoothly.
            val lo = baseMean + (creamMean - baseMean) * 0.18
            val hi = creamMean - (creamMean - baseMean) * 0.18
            val midCount = seamLumas.count { it in lo..hi }
            val midFraction = midCount.toDouble() / seamLumas.size
            assertTrue(
                "seed=$seed small-blend patch boundary must be soft in 0.015..0.048m band (midFraction=$midFraction, mid=$midCount/${seamLumas.size})",
                midFraction >= 0.25,
            )
        }
    }

    @Test
    fun differentSeedsProduceDistinctButFaithfulCoats() {
        val design = madeUpBeing(
            3311L,
            forcedLegs = 4,
            forcedHeads = 1,
            forcedMaterial = SubjectMaterial.SOFT,
            forcedPattern = SkinPattern.NONE,
            withPatches = false,
            withWings = false,
            withTail = true,
            forcedTint = 0x7c573c,
        )
        val built = FormEngine.build(design, 3311L, PaintLimits.FORM)
        val picA = PaintedWorld.of(built, design.skin, 111L).skinPicture!!
        val picB = PaintedWorld.of(built, design.skin, 99991L).skinPicture!!
        var diffSum = 0.0; var lumaA = 0.0; var lumaB = 0.0
        val n = picA.pixels.size
        for (i in 0 until n) {
            val a = picA.pixels[i]; val b = picB.pixels[i]
            val dr = abs(((a shr 16) and 255) - ((b shr 16) and 255)) / 255.0
            val dg = abs(((a shr 8) and 255) - ((b shr 8) and 255)) / 255.0
            val db = abs((a and 255) - (b and 255)) / 255.0
            diffSum += (dr + dg + db) / 3.0
            lumaA += lumaOf(a); lumaB += lumaOf(b)
        }
        val meanDiff = diffSum / n
        val meanLumaDiff = abs(lumaA - lumaB) / n
        assertTrue("different seeds vary the coat visibly (meanDiff=$meanDiff)", meanDiff > 0.008)
        assertTrue("seed variation stays subtle and faithful to the design (meanDiff=$meanDiff lumaDiff=$meanLumaDiff)", meanDiff < 0.10 && meanLumaDiff < 0.07)
    }

    @Test
    fun feathersAndScalesStayDirectionalAndKeepDesignMarkingsReadable() {
        val cases = listOf(
            madeUpBeing(3041L, forcedLegs = 2, forcedHeads = 2, forcedMaterial = SubjectMaterial.AIR, forcedPattern = SkinPattern.FEATHERS, withPatches = false, withWings = true, withTail = true, forcedTint = 0x2e5e84),
            madeUpBeing(4057L, forcedLegs = 0, forcedHeads = 1, forcedMaterial = SubjectMaterial.SHELL, forcedPattern = SkinPattern.SCALES, withPatches = false, withWings = false, withTail = true, forcedTint = 0x3b6e58),
        )
        for (d in cases) {
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val world = PaintedWorld.of(built, d.skin, 7L)
            val pic = world.skinPicture!!
            var gx = 0.0; var gy = 0.0; var n = 0
            for (y in 2 until pic.height - 2 step 2) {
                for (x in 2 until pic.width - 2 step 2) {
                    val c = lumaOf(pic.pixels[y * pic.width + x])
                    val dx = abs(lumaOf(pic.pixels[y * pic.width + x + 1]) - c)
                    val dy = abs(lumaOf(pic.pixels[(y + 1) * pic.width + x]) - c)
                    if (dx + dy > 0.003 && dx < 0.25 && dy < 0.25) { gx += dx; gy += dy; n++ }
                }
            }
            assertTrue("${d.name} has clean coat texture (n=$n gx=${gx / max(1, n)} gy=${gy / max(1, n)})", n > 500 && (gx + gy) / max(1, n) > 0.012)
            // Verify accent pigment is visibly expressed in the atlas (design pattern stays readable).
            val ar = ((d.skin.accent shr 16) and 255) / 255.0
            val ag = ((d.skin.accent shr 8) and 255) / 255.0
            val ab = (d.skin.accent and 255) / 255.0
            var accentHits = 0
            for (c in pic.pixels) {
                val r = ((c shr 16) and 255) / 255.0
                val g = ((c shr 8) and 255) / 255.0
                val b = (c and 255) / 255.0
                if (abs(r - ar) + abs(g - ag) + abs(b - ab) < 0.45) accentHits++
            }
            assertTrue("${d.name} keeps accent markings readable (hits=$accentHits)", accentHits > 1500)
        }
    }

    @Test
    fun boxPartsStillKeepCrispBoundary() {
        val obj = FormDesign(
            name = "lantern-box",
            story = "A wooden lantern with a dark cap.",
            kind = DesignKind.OBJECT,
            viewDistance = 5f,
            skin = Skin(SkinPattern.NONE, tint = 0xe8d5a8, accent = 0x2c2420, dark = 0f),
            parts = listOf(
                Box(P3(0f, 1.0f, 0f), P3(0.4f, 0.5f, 0.4f), round = 0.03f, yaw = 0f, blend = 0.03f, mirror = false),
                Box(P3(0f, 1.65f, 0f), P3(0.45f, 0.15f, 0.45f), round = 0.02f, yaw = 0f, blend = 0.03f, mirror = false, color = 0x222022),
            ),
            details = emptyList(),
            world = WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
            life = LifePlan(material = SubjectMaterial.WOOD),
        )
        val shapes = SkinUv.shapesFor(obj)
        assertTrue("Box shapes keep crispBoundary=true", shapes.all { it.crispBoundary })
    }

    private fun renderTilePair(design: FormDesign, seed: Long, tile: Int): ByteArray {
        val built = FormEngine.build(design, seed, PaintLimits.FORM)
        val world = PaintedWorld.of(built, design.skin, seed)
        val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
        val skinTex = world.skinPicture?.let { preview.skinPictureTexture(it) }
        val front = BodyFront.angle(design)
        val v1 = preview.renderView(batches, skinTex, front, 28f, 10f, tile, tile)
        val v2 = preview.renderView(batches, skinTex, front, -78f, 8f, tile, tile)
        val row = ByteArray(tile * 2 * tile * 3)
        for (y in 0 until tile) {
            v1.copyInto(row, (y * tile * 2) * 3, y * tile * 3, (y + 1) * tile * 3)
            v2.copyInto(row, (y * tile * 2 + tile) * 3, y * tile * 3, (y + 1) * tile * 3)
        }
        return row
    }

    @Test
    fun captureBeforeOrAfterSheetsWhenRequested() {
        val beforeDir = System.getenv("IW107B_BEFORE_DIR")?.let { File(it) }
        val afterDir = System.getenv("IW107B_AFTER_DIR")?.let { File(it) }
        val outDir = System.getenv("IW107B_OUT_DIR")?.let { File(it) }
        val catPath = System.getenv("IW107B_CAT_JSON")
        val subjects = ArrayList<SeededBeing>()
        subjects += sixMadeUpBeings()
        if (catPath != null && File(catPath).isFile) {
            val cat = (DesignParser.parse(File(catPath).readText()) as DesignResult.Success).design
            subjects += SeededBeing("07_owner_cat", 7L, cat)
        }

        val tile = 280
        if (beforeDir != null && afterDir == null) {
            beforeDir.mkdirs()
            for (s in subjects) {
                val strip = renderTilePair(s.design, s.seed, tile)
                File(beforeDir, "${s.label}.rgb").writeBytes(strip)
            }
        }
        if (afterDir != null && outDir != null) {
            afterDir.mkdirs()
            outDir.mkdirs()
            val gap = 10
            val rowW = tile * 4 + gap
            val rows = ArrayList<ByteArray>()
            for (s in subjects) {
                val after = renderTilePair(s.design, s.seed, tile)
                File(afterDir, "${s.label}.rgb").writeBytes(after)
                val beforeFile = beforeDir?.let { File(it, "${s.label}.rgb") }
                val before = if (beforeFile != null && beforeFile.isFile) beforeFile.readBytes() else after
                val combined = ByteArray(rowW * tile * 3) { 215.toByte() }
                for (y in 0 until tile) {
                    before.copyInto(combined, (y * rowW) * 3, y * tile * 2 * 3, (y + 1) * tile * 2 * 3)
                    after.copyInto(combined, (y * rowW + tile * 2 + gap) * 3, y * tile * 2 * 3, (y + 1) * tile * 2 * 3)
                }
                rows += combined
            }
            val padY = 6
            val sheetH = rows.size * tile + (rows.size - 1) * padY
            val sheet = ByteArray(rowW * sheetH * 3) { 205.toByte() }
            for ((i, r) in rows.withIndex()) {
                r.copyInto(sheet, i * (tile + padY) * rowW * 3)
            }
            preview.writePng(File(outDir, "coat_before_after.png"), rowW, sheetH, sheet)
        }
        assertTrue("at least 6 made-up beings built", subjects.size >= 6)
    }
}
