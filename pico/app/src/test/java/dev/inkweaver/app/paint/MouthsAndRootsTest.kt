package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.Detail
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.FormLimits
import dev.inkweaver.app.form.Gait
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.form.LifeVoice
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Line
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Nature
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.Spike
import dev.inkweaver.app.form.Temper
import dev.inkweaver.app.form.Voice
import dev.inkweaver.app.form.VoiceFamily
import dev.inkweaver.app.form.WorldPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class MouthsAndRootsTest {

    data class SubjectCase(val label: String, val design: FormDesign)

    companion object {
        val STORED_FIXTURES = listOf(
            "stored_01" to "src/test/resources/ai/answer-cat.json",
            "stored_02" to "src/test/resources/anything/a13.json",
            "stored_03" to "src/test/resources/anything/a09.json",
            "stored_04" to "src/test/resources/form/design-beast.json",
            "stored_05" to "src/test/resources/ai/answer-bird.json",
            "stored_06" to "src/test/resources/form/design-bird.json",
            "stored_07" to "src/test/resources/ai/answer-long.json",
            "stored_08" to "src/test/resources/ai/answer-fish.json",
        )

        val UNSEEN_SEEDS = longArrayOf(104729L, 224737L, 350377L, 479909L)

        fun loadStored(): List<SubjectCase> = STORED_FIXTURES.map { (label, path) ->
            SubjectCase(label, (DesignParser.parse(File(path).readText()) as DesignResult.Success).design)
        }

        /**
         * Procedural generator for unseen creatures from a seed (zero animal names).
         * Varies leg count (0..10), head form (flat forward, slender beak, broad jawed snout, asymmetric),
         * drawn vs undrawn mouth, and head attachments (ears, crests, manes, whiskers, horns) with slight raw offsets.
         */
        fun randomUnseenCreature(seed: Long, variant: Int = -1): FormDesign {
            val rng = Random(seed)
            val mode = if (variant in 0..3) variant else rng.nextInt(4)
            val parts = ArrayList<Part>()
            val details = ArrayList<Detail>()
            val paletteTints = intArrayOf(0xC98D56, 0x6B8E78, 0x8F6A52, 0xB89A6E, 0x7A889B, 0xA66E5E)
            val accentTints = intArrayOf(0x3B2A22, 0x263B34, 0x4A2E25, 0x5B3F28, 0x2A3544, 0x4B2B2B)
            val tint = paletteTints[rng.nextInt(paletteTints.size)]
            val accent = accentTints[rng.nextInt(accentTints.size)]

            val bodyLen = 1.4f + rng.nextFloat() * 1.1f
            val bodyY = when (mode) {
                2 -> 0.55f + rng.nextFloat() * 0.25f
                else -> 1.15f + rng.nextFloat() * 0.55f
            }
            val bodyR = 0.28f + rng.nextFloat() * 0.16f
            parts += Limb(
                floatArrayOf(
                    -bodyLen * 0.5f, bodyY, 0f, bodyR * 0.92f,
                    0f, bodyY + (rng.nextFloat() - 0.5f) * 0.14f, 0f, bodyR,
                    bodyLen * 0.5f, bodyY - 0.05f, 0f, bodyR * 0.78f,
                ),
                blend = 0.18f, mirror = false,
            )

            val legPairs = when (mode) {
                0 -> 3
                1 -> 1
                2 -> 0
                else -> 4
            }
            for (pair in 0 until legPairs) {
                val u = if (legPairs == 1) 0.05f else -0.38f + 0.76f * pair / (legPairs - 1)
                val lx = u * bodyLen
                val lz = bodyR * (0.72f + rng.nextFloat() * 0.18f)
                val rTop = 0.09f + rng.nextFloat() * 0.04f
                parts += Limb(
                    floatArrayOf(
                        lx, bodyY - bodyR * 0.45f, lz, rTop,
                        lx + (rng.nextFloat() - 0.5f) * 0.12f, bodyY * 0.48f, lz + 0.04f, rTop * 0.72f,
                        lx + (rng.nextFloat() - 0.5f) * 0.10f, 0.04f, lz + 0.05f, rTop * 0.55f,
                    ),
                    blend = 0.08f, mirror = true, move = PartMove.STEP,
                )
            }

            parts += Limb(
                floatArrayOf(
                    bodyLen * 0.46f, bodyY, 0f, bodyR * 0.45f,
                    bodyLen * 0.85f, bodyY + 0.18f, 0f, bodyR * 0.22f,
                    bodyLen * 1.15f, bodyY + 0.36f, 0f, 0.05f,
                ),
                blend = 0.12f, mirror = false, move = PartMove.WAG,
            )

            val neckX = -bodyLen * 0.48f
            val headX = neckX - 0.36f - rng.nextFloat() * 0.22f
            val headY = bodyY + when (mode) {
                2 -> 0.18f + rng.nextFloat() * 0.16f
                else -> 0.45f + rng.nextFloat() * 0.35f
            }
            val headR = when (mode) {
                1 -> 0.26f + rng.nextFloat() * 0.05f
                2 -> 0.28f + rng.nextFloat() * 0.06f
                else -> 0.36f + rng.nextFloat() * 0.08f
            }
            parts += Limb(
                floatArrayOf(
                    neckX, bodyY + 0.05f, 0f, bodyR * 0.65f,
                    headX + headR * 0.35f, headY - headR * 0.25f, 0f, headR * 0.62f,
                ),
                blend = 0.14f, mirror = false,
            )
            parts += Ball(P3(headX, headY, 0f), P3(headR * 1.05f, headR * 0.95f, headR * 0.96f), false, 0.14f, false)

            val eyeR = (headR * 0.20f).coerceIn(0.055f, 0.095f)
            val mouthColor = 0x2C1E1B
            val hairColor = accent

            when (mode) {
                0 -> {
                    val eyeZ = headR * 0.92f
                    val eyeSp = headR * 0.56f
                    details += Eye(P3(headX - eyeSp * 0.5f, headY + headR * 0.16f, eyeZ), eyeR, P3(0f, 0f, 1f), 0x22201E, false)
                    details += Eye(P3(headX + eyeSp * 0.5f, headY + headR * 0.16f, eyeZ), eyeR, P3(0f, 0f, 1f), 0x22201E, false)
                    val mw = headR * 0.52f
                    val my = headY - headR * 0.30f
                    details += Line(
                        listOf(P3(headX - mw, my, eyeZ * 0.96f), P3(headX, my - 0.04f, eyeZ * 1.04f), P3(headX + mw, my, eyeZ * 0.96f)),
                        0.024f, mouthColor, false,
                    ).also { it.tag = "mouth" }
                    val earGap = 0.09f
                    details += Fan(
                        P3(headX - headR * 0.68f, headY + headR * 0.85f + earGap, 0.04f),
                        listOf(
                            P3(headX - headR * 1.22f, headY + headR * 1.65f, 0.02f),
                            P3(headX - headR * 0.95f, headY + headR * 1.82f, 0.05f),
                            P3(headX - headR * 0.62f, headY + headR * 1.62f, 0.07f),
                        ),
                        width = 0.14f, color = hairColor, mirror = false,
                    )
                    details += Fan(
                        P3(headX + headR * 0.68f, headY + headR * 0.85f + earGap, 0.04f),
                        listOf(
                            P3(headX + headR * 1.22f, headY + headR * 1.65f, 0.02f),
                            P3(headX + headR * 0.95f, headY + headR * 1.82f, 0.05f),
                            P3(headX + headR * 0.62f, headY + headR * 1.62f, 0.07f),
                        ),
                        width = 0.14f, color = hairColor, mirror = false,
                    )
                    for (s in floatArrayOf(-1f, 1f)) {
                        for (row in 0..1) {
                            val wy = my + (0.04f - row * 0.08f)
                            details += Line(
                                listOf(
                                    P3(headX + s * (headR * 0.95f + 0.07f), wy, headR * 0.55f),
                                    P3(headX + s * (headR * 1.65f), wy + (0.05f - row * 0.09f), headR * 0.45f),
                                    P3(headX + s * (headR * 2.15f), wy + (0.03f - row * 0.14f), headR * 0.32f),
                                ),
                                0.020f, hairColor, false,
                            )
                        }
                    }
                    details += Spike(
                        P3(headX, headY + headR * 0.95f + 0.06f, 0f),
                        P3(headX, headY + headR * 1.65f, -0.08f),
                        0.055f, hairColor, false,
                    )
                }
                1 -> {
                    val beakLen = 0.42f + rng.nextFloat() * 0.12f
                    parts += Limb(
                        floatArrayOf(
                            headX - headR * 0.72f, headY - 0.01f, 0f, 0.095f,
                            headX - headR * 0.72f - beakLen * 0.55f, headY - 0.03f, 0f, 0.055f,
                            headX - headR * 0.72f - beakLen, headY - 0.06f, 0f, 0.018f,
                        ),
                        blend = 0.06f, mirror = false,
                    )
                    parts += Limb(
                        floatArrayOf(
                            headX - headR * 0.70f, headY - 0.08f, 0f, 0.065f,
                            headX - headR * 0.70f - beakLen * 0.72f, headY - 0.10f, 0f, 0.020f,
                        ),
                        blend = 0.05f, mirror = false,
                    )
                    details += Eye(P3(headX - headR * 0.30f, headY + headR * 0.20f, headR * 0.72f), eyeR, P3(-0.3f, 0f, 0.95f), 0x22201E, true)
                    details += Fan(
                        P3(headX + 0.04f, headY + headR * 0.92f + 0.07f, 0f),
                        listOf(
                            P3(headX + 0.18f, headY + headR * 1.95f, 0f),
                            P3(headX + 0.34f, headY + headR * 1.78f, 0f),
                            P3(headX + 0.46f, headY + headR * 1.48f, 0f),
                        ),
                        width = 0.11f, color = hairColor, mirror = false,
                    )
                    details += Line(
                        listOf(
                            P3(headX - headR * 0.55f, headY - headR * 0.65f - 0.05f, 0.10f),
                            P3(headX - headR * 0.80f, headY - headR * 1.10f, 0.24f),
                            P3(headX - headR * 0.65f, headY - headR * 1.45f, 0.32f),
                        ),
                        0.018f, hairColor, true,
                    )
                }
                2 -> {
                    parts += Limb(
                        floatArrayOf(
                            headX - headR * 0.55f, headY + 0.02f, 0f, headR * 0.72f,
                            headX - headR * 1.75f, headY - 0.03f, 0f, headR * 0.48f,
                        ),
                        blend = 0.10f, mirror = false,
                    )
                    parts += Limb(
                        floatArrayOf(
                            headX - headR * 0.50f, headY - headR * 0.52f, 0f, headR * 0.48f,
                            headX - headR * 1.55f, headY - headR * 0.62f, 0f, headR * 0.32f,
                        ),
                        blend = 0.09f, mirror = false,
                    )
                    details += Eye(P3(headX - headR * 0.28f, headY + headR * 0.32f, headR * 0.68f), eyeR, P3(-0.35f, 0f, 0.92f), 0x22201E, true)
                    details += Fan(
                        P3(headX + headR * 0.72f, headY + headR * 0.48f + 0.08f, 0f),
                        listOf(
                            P3(headX + headR * 0.55f, headY + headR * 1.55f, 0f),
                            P3(headX + headR * 1.05f, headY + headR * 1.45f, 0f),
                            P3(headX + headR * 1.48f, headY + headR * 1.15f, 0f),
                            P3(headX + headR * 1.75f, headY + headR * 0.75f, 0f),
                        ),
                        width = 0.16f, color = hairColor, mirror = false,
                    )
                    details += Line(
                        listOf(
                            P3(headX - headR * 1.55f, headY - 0.06f, headR * 0.48f + 0.07f),
                            P3(headX - headR * 1.95f, headY + 0.08f, headR * 1.25f),
                            P3(headX - headR * 1.70f, headY + 0.25f, headR * 1.95f),
                        ),
                        0.022f, hairColor, true,
                    )
                }
                else -> {
                    val eyeZ = headR * 0.90f
                    val eyeSp = headR * 0.62f
                    details += Eye(P3(headX - eyeSp * 0.48f, headY + headR * 0.20f, eyeZ), eyeR * 1.05f, P3(0f, 0f, 1f), 0x22201E, false)
                    details += Eye(P3(headX + eyeSp * 0.52f, headY + headR * 0.14f, eyeZ), eyeR * 0.92f, P3(0f, 0f, 1f), 0x22201E, false)
                    val mw = headR * 0.62f
                    val my = headY - headR * 0.28f
                    details += Line(
                        listOf(
                            P3(headX - mw, my + 0.02f, eyeZ * 0.92f),
                            P3(headX - mw * 0.35f, my - 0.05f, eyeZ * 1.03f),
                            P3(headX + mw * 0.35f, my - 0.04f, eyeZ * 1.03f),
                            P3(headX + mw, my + 0.04f, eyeZ * 0.92f),
                        ),
                        0.026f, mouthColor, false,
                    ).also { it.tag = "mouth" }
                    details += Fan(
                        P3(headX - headR * 0.85f - 0.08f, headY + headR * 0.55f, 0.05f),
                        listOf(
                            P3(headX - headR * 1.55f, headY + headR * 1.15f, 0.10f),
                            P3(headX - headR * 1.48f, headY + headR * 0.72f, 0.05f),
                            P3(headX - headR * 1.32f, headY + headR * 0.32f, 0.02f),
                        ),
                        width = 0.16f, color = hairColor, mirror = false,
                    )
                    details += Fan(
                        P3(headX + headR * 0.75f + 0.08f, headY + headR * 0.72f, 0.02f),
                        listOf(
                            P3(headX + headR * 1.35f, headY + headR * 1.45f, 0.04f),
                            P3(headX + headR * 1.15f, headY + headR * 1.62f, 0.02f),
                        ),
                        width = 0.15f, color = hairColor, mirror = false,
                    )
                    details += Spike(
                        P3(headX - headR * 0.28f, headY + headR * 0.92f + 0.07f, 0.06f),
                        P3(headX - headR * 0.55f, headY + headR * 1.72f, 0.18f),
                        0.05f, hairColor, false,
                    )
                    details += Line(
                        listOf(
                            P3(headX + headR * 0.88f + 0.07f, my, headR * 0.45f),
                            P3(headX + headR * 1.65f, my - 0.08f, headR * 0.55f),
                        ),
                        0.020f, hairColor, false,
                    )
                }
            }

            val voices = arrayOf(VoiceFamily.ROAR, VoiceFamily.CHIRP, VoiceFamily.GROWL, VoiceFamily.MEOW)
            val gait = when (mode) { 1 -> Gait.FLY; 2 -> Gait.SWIM; else -> Gait.WALK }
            val setting = if (mode == 2) Setting.UNDERWATER else Setting.LAND
            val ground = if (mode == 2) Ground.WATER else Ground.GRASS
            return FormDesign(
                name = "unseen-$seed",
                story = "procedural unseen subject",
                kind = DesignKind.CREATURE,
                viewDistance = null,
                skin = Skin(SkinPattern.NONE, tint, accent, 0.1f),
                parts = parts,
                details = details,
                world = WorldPlan(Mood.NOON, ground, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), setting = setting),
                nature = Nature(Temper.FRIENDLY, Voice.ROAR, gait),
                life = LifePlan(
                    mood = "curious",
                    size = 0.55f,
                    voice = LifeVoice(voices[mode], 0f),
                    temper = LifeTemper(0.2f, 0.7f, 0.2f, 0.6f),
                ),
            )
        }

        fun loadAllTwelve(): List<SubjectCase> =
            loadStored() + UNSEEN_SEEDS.mapIndexed { idx, seed ->
                SubjectCase("unseen_0${idx + 1}", randomUnseenCreature(seed, variant = idx))
            }
    }

    private fun buildRiggedWorld(d: FormDesign): Triple<PaintedWorld, PartRig, Pair<Map<Int, PartRig.SkinBinding>, MouthRig>> {
        val built = FormEngine.build(d, 7L, PaintLimits.FORM)
        val world = PaintedWorld.of(built, d.skin, 7L)
        val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
        val minY = batches.filter { it.texture == PaintTexture.SKIN }.minOfOrNull { b ->
            var m = Float.MAX_VALUE
            var i = 1
            while (i < b.positions.size) { if (b.positions[i] < m) m = b.positions[i]; i += 3 }
            m
        } ?: 0f
        val rig = PartRig.create(d, groundY = minY, frontAngle = BodyFront.angle(d))!!
        val batchIdx = HashMap<PaintedBatch, Int>()
        val bindings = HashMap<Int, PartRig.SkinBinding>()
        var mainSkin: PartRig.SkinBinding? = null
        val details = ArrayList<Pair<Int, PaintedBatch>>()
        batches.forEachIndexed { idx, b ->
            batchIdx[b] = idx
            if (b.texture == PaintTexture.GRAIN) {
                details += idx to b
            } else {
                val sb = rig.bindSmooth(b.positions, indices = b.indices)
                bindings[idx] = sb
                if (b.texture == PaintTexture.SKIN) mainSkin = sb
            }
        }
        for ((idx, b) in details) {
            bindings[idx] = rig.bindDetailsByComponent(b.positions, b.indices, skinBind = mainSkin)
        }
        val mouthRig = MouthRig.create(world.mouthBindings, batchIdx, bindings, rig.frame)
        assertNotNull("Expected MouthRig for ${d.name}", mouthRig)
        return Triple(world, rig, bindings to mouthRig!!)
    }

    @Test
    fun closedMouthHasNoGapeAndHidesInteriorAcrossStoredAndRandomSeeds() {
        val cases = loadAllTwelve() + (0 until 8).map { k ->
            val seed = 700_000L + k * 7919L
            SubjectCase("rand_$k", randomUnseenCreature(seed))
        }
        for (c in cases) {
            val built = FormEngine.build(c.design, 7L, FormLimits())
            val sc = built.sculpture!!
            val mouthGroup = built.details.firstOrNull { it.mouthParts.isNotEmpty() }
            assertNotNull("${c.label} should build a mouth group", mouthGroup)
            val part = mouthGroup!!.mouthParts.first()
            val pos = mouthGroup.mesh.positions

            // Detail and sculpture triangles stay within existing budgets.
            val detailTris = built.details.sumOf { it.mesh.triangleCount }
            assertTrue("${c.label} detail tris=$detailTris exceeds budget", detailTris <= FormLimits().detailTriangles)
            assertTrue("${c.label} sculpture tris=${sc.mesh.triangleCount} exceeds budget", sc.mesh.triangleCount <= FormLimits().sculptureTriangles)

            // When closed (rest), every dark cavity and tongue vertex sits strictly inside the skull SDF (no gaping!).
            for (rg in listOf(part.cavityUpperRange, part.cavityLowerRange, part.tongueRange)) {
                for (v in rg) {
                    val sdf = sc.field.sample(pos[v * 3], pos[v * 3 + 1], pos[v * 3 + 2])
                    assertTrue(
                        "${c.label} closed interior vertex $v protrudes outside head (sdf=$sdf)",
                        sdf <= -0.008f,
                    )
                }
            }

            // Dark inside is genuinely dark (low luminance).
            val cols = mouthGroup.mesh.colors
            var darkSum = 0f; var darkN = 0
            for (v in part.cavityUpperRange) {
                val r = cols[v * 3]; val g = cols[v * 3 + 1]; val b = cols[v * 3 + 2]
                darkSum += 0.2126f * r + 0.7152f * g + 0.0722f * b
                darkN++
            }
            val meanDark = darkSum / max(1, darkN)
            assertTrue("${c.label} inner cavity should be dark (meanLum=$meanDark)", meanDark < 0.16f)

            // Tongue only where room permits; warmer/redder than dark throat when present.
            if (part.hasTongue) {
                assertFalse("${c.label} tongueRange empty despite hasTongue", part.tongueRange.isEmpty())
                assertTrue("${c.label} tongue only when mouth wide enough", part.halfWidth >= 0.08f)
                var rSum = 0f; var bSum = 0f; var tn = 0
                for (v in part.tongueRange) {
                    rSum += cols[v * 3]; bSum += cols[v * 3 + 2]; tn++
                }
                assertTrue("${c.label} tongue should be warmer than dark throat", rSum / tn > bSum / tn + 0.08f)
            }
        }
    }

    @Test
    fun openingMouthMovesDarkInsideAndJawWithoutTrippingBrakeAndRidesPartRig() {
        val cases = loadAllTwelve()
        var sawNoTongueSlimBeak = false
        var sawTongueWideMouth = false
        for (c in cases) {
            val (world, rig, pair) = buildRiggedWorld(c.design)
            val (bindings, mouthRig) = pair
            val part = world.mouthBindings.first().part
            if (part.hasTongue) sawTongueWideMouth = true else sawNoTongueSlimBeak = true

            val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
            val mouthBatchIdx = batches.indexOf(world.mouthBindings.first().batch)
            val mouthBind = bindings[mouthBatchIdx]!!
            val restSnapshot = mouthBind.basePos.copyOf()

            // 1. Open mouth to full calling openness.
            assertTrue("${c.label} update(1f) should report active", mouthRig.update(1f, bindings))
            assertEquals(1f, mouthRig.openAmount, 1e-4f)

            // Verify cavity vertices actually shifted forward into view.
            val off = world.mouthBindings.first().vertexOffset
            val cavV = off + part.cavityUpperRange.first
            val dx = mouthBind.basePos[cavV * 3] - restSnapshot[cavV * 3]
            val dy = mouthBind.basePos[cavV * 3 + 1] - restSnapshot[cavV * 3 + 1]
            val dz = mouthBind.basePos[cavV * 3 + 2] - restSnapshot[cavV * 3 + 2]
            val moveDist = sqrt(dx * dx + dy * dy + dz * dz)
            assertTrue("${c.label} dark cavity did not move on open ($moveDist)", moveDist > 0.008f)

            // 2. Verify opening mouth itself never trips PartRig's emergency brake (at rest or walking).
            rig.poseAt(0f, active = false)
            for ((idx, bind) in bindings) {
                bind.copyCanonRestToOut()
                rig.frame.toDesignInPlace(bind.outPos)
                val brake = bind.neededEmergencyScale()
                assertTrue("${c.label} batch $idx tripped brake ($brake) from mouth opening alone", brake >= 0.999f)
            }
            // Also verify walking + open mouth does not worsen brake compared to closed walking.
            rig.poseAt(0.25f, active = true, allowFlap = false, blend = 1f)
            val openBrakes = bindings.mapValues { (_, bind) ->
                bind.deform(rig.boneDq)
                rig.frame.toDesignInPlace(bind.outPos)
                bind.neededEmergencyScale()
            }

            // 3. Close mouth -> every vertex returns bit-identically to rest.
            assertTrue("${c.label} update(0f) should restore closed pose", mouthRig.update(0f, bindings))
            assertEquals(0f, mouthRig.openAmount, 1e-5f)
            var maxDiff = 0f
            for (i in restSnapshot.indices) {
                maxDiff = max(maxDiff, abs(mouthBind.basePos[i] - restSnapshot[i]))
            }
            assertTrue("${c.label} closed mouth did not return exactly to rest ($maxDiff)", maxDiff < 1e-5f)
            for ((idx, bind) in bindings) {
                bind.deform(rig.boneDq)
                rig.frame.toDesignInPlace(bind.outPos)
                val closedBrake = bind.neededEmergencyScale()
                val openBrake = openBrakes[idx]!!
                assertTrue(
                    "${c.label} batch $idx walking brake worsened on mouth open (open=$openBrake < closed=$closedBrake)",
                    openBrake >= closedBrake - 0.01f,
                )
            }
        }
        assertTrue("Expected at least one wide mouth with a tongue across the 12 subjects", sawTongueWideMouth)
        assertTrue("Expected at least one narrow beak without a tongue across the 12 subjects", sawNoTongueSlimBeak)
    }

    @Test
    fun mindAndSoundDriveMouthOpeningOnlyDuringCalls() {
        val roarDesign = randomUnseenCreature(104729L, variant = 0) // VoiceFamily.ROAR
        val chirpDesign = randomUnseenCreature(224737L, variant = 1) // VoiceFamily.CHIRP

        val roarLife = CreatureLife(roarDesign, radius = 0.8f, obstacles = emptyList(), seed = 7L)
        val chirpLife = CreatureLife(chirpDesign, radius = 0.8f, obstacles = emptyList(), seed = 7L)

        // Quiet while ALONE and far away: mouth stays strictly closed (0f).
        var t = 0f
        repeat(40) {
            t += 0.03f
            roarLife.advance(t, floatArrayOf(12f, 1.6f, 0f))
            assertEquals("Mouth must stay closed when silent", 0f, roarLife.mouthOpen, 1e-5f)
        }

        // Trigger touch call -> mouth opens promptly and closes cleanly after the call.
        roarLife.touch(t, 2.0f, 0f)
        chirpLife.touch(t, 2.0f, 0f)
        var roarPeak = 0f; var roarOpenFrames = 0
        var chirpPeak = 0f; var chirpOpenFrames = 0
        repeat(80) {
            t += 0.025f
            roarLife.advance(t, floatArrayOf(4.5f, 1.6f, 0f))
            chirpLife.advance(t, floatArrayOf(4.5f, 1.6f, 0f))
            if (roarLife.mouthOpen > roarPeak) roarPeak = roarLife.mouthOpen
            if (roarLife.mouthOpen > 0.05f) roarOpenFrames++
            if (chirpLife.mouthOpen > chirpPeak) chirpPeak = chirpLife.mouthOpen
            if (chirpLife.mouthOpen > 0.05f) chirpOpenFrames++
        }
        assertTrue("Roar call should open mouth wide (peak=$roarPeak)", roarPeak > 0.55f)
        assertTrue("Chirp call should open mouth (peak=$chirpPeak)", chirpPeak > 0.45f)
        assertTrue("Deep roar call ($roarOpenFrames) should last longer than quick chirp ($chirpOpenFrames)", roarOpenFrames > chirpOpenFrames)
        assertEquals("Roar mouth should return cleanly closed after call", 0f, roarLife.mouthOpen, 1e-5f)
        assertEquals("Chirp mouth should return cleanly closed after call", 0f, chirpLife.mouthOpen, 1e-5f)
    }

    @Test
    fun objectsAndStalkedEyesDoNotGetBogusMouths() {
        for (path in listOf("src/test/resources/ai/answer-house.json", "src/test/resources/ai/answer-flower.json")) {
            val d = (DesignParser.parse(File(path).readText()) as DesignResult.Success).design
            val built = FormEngine.build(d, 7L, FormLimits())
            assertTrue("$path should not have a mouth", built.details.none { it.mouthParts.isNotEmpty() })
        }
        val stalked = (DesignParser.parse(File("src/test/resources/ai/answer-shelled.json").readText()) as DesignResult.Success).design
        val builtStalked = FormEngine.build(stalked, 7L, FormLimits())
        // If a mouth were ever built on stalked eyes, it must sit on solid body, never floating in air.
        val sc = builtStalked.sculpture!!
        for (g in builtStalked.details) for (mp in g.mouthParts) {
            val s = sc.field.sample(mp.center.x, mp.center.y, mp.center.z)
            assertTrue("Mouth center must sit on solid head surface (sdf=$s)", abs(s) < 0.08f)
        }
    }

    @Test
    fun everyHeadAttachmentComponentRootsInsideHeadAcrossUnseenSeeds() {
        val cases = UNSEEN_SEEDS.mapIndexed { idx, seed ->
            SubjectCase("unseen_0${idx + 1}", randomUnseenCreature(seed, variant = idx))
        } + (0 until 8).map { k ->
            val seed = 810_000L + k * 6151L
            SubjectCase("randRoot_$k", randomUnseenCreature(seed))
        }
        val failures = ArrayList<String>()
        for (c in cases) {
            val built = FormEngine.build(c.design, 7L, PaintLimits.FORM)
            val sc = built.sculpture!!
            for (g in built.details) {
                if (g.eyes || g.mouthParts.isNotEmpty() || g.skinned) continue
                val pos = g.mesh.positions
                val idx = g.mesh.indices
                val vc = pos.size / 3
                val parent = IntArray(vc) { it }
                fun find(a: Int): Int {
                    var x = a
                    while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }
                    return x
                }
                fun unite(a: Int, b: Int) {
                    val ra = find(a); val rb = find(b)
                    if (ra != rb) parent[ra] = rb
                }
                for (t in idx.indices step 3) {
                    unite(idx[t], idx[t + 1])
                    unite(idx[t + 1], idx[t + 2])
                }
                val compMinSdf = HashMap<Int, Float>()
                val compMinPos = HashMap<Int, FloatArray>()
                for (v in 0 until vc) {
                    val r = find(v)
                    val x = pos[v * 3]; val y = pos[v * 3 + 1]; val z = pos[v * 3 + 2]
                    val s = sc.field.sample(x, y, z)
                    val prev = compMinSdf[r]
                    if (prev == null || s < prev) {
                        compMinSdf[r] = s
                        compMinPos[r] = floatArrayOf(x, y, z)
                    }
                }
                for ((r, minSdf) in compMinSdf) {
                    if (minSdf > -0.010f) {
                        val p = compMinPos[r]!!
                        failures += "${c.label} comp@$r minSdf=$minSdf at (${p[0]}, ${p[1]}, ${p[2]})"
                    }
                }
            }
        }
        assertTrue("Floating head attachments found:\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    @Test
    fun openMouthCavityDoesNotPokeThroughSolidUpperHeadSkin() {
        val cases = loadAllTwelve() + (0 until 8).map { k ->
            val seed = 910_000L + k * 7331L
            SubjectCase("randOpen_$k", randomUnseenCreature(seed))
        }
        val failures = ArrayList<String>()
        for (c in cases) {
            val built = FormEngine.build(c.design, 7L, PaintLimits.FORM)
            val sc = built.sculpture!!
            val (world, rig, pair) = buildRiggedWorld(c.design)
            val (bindings, mouthRig) = pair
            mouthRig.update(1.0f, bindings)
            val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
            val mb = world.mouthBindings.first()
            val part = mb.part
            val mouthBatchIdx = batches.indexOf(mb.batch)
            val mouthBind = bindings[mouthBatchIdx]!!
            mouthBind.copyCanonRestToOut()
            rig.frame.toDesignInPlace(mouthBind.outPos)
            val out = mouthBind.outPos
            var maxOutSdf = -Float.MAX_VALUE
            var worstLy = 0f
            for (v in part.cavityUpperRange) {
                val vi = mb.vertexOffset + v
                val px = out[vi * 3]; val py = out[vi * 3 + 1]; val pz = out[vi * 3 + 2]
                val s = sc.field.sample(px, py, pz)
                if (s > maxOutSdf) {
                    maxOutSdf = s
                    worstLy = (px - part.center.x) * part.up.x + (py - part.center.y) * part.up.y + (pz - part.center.z) * part.up.z
                }
            }
            val limit = if (part.isSnout) 0.008f else 0.003f
            if (maxOutSdf > limit) {
                failures += "${c.label} (isSnout=${part.isSnout}, hasDrawn=${part.hasDrawnLine}, retract=${part.retractDist}) cavityUpper pokes outside head: maxSdf=$maxOutSdf at ly=$worstLy"
            }
        }
        assertTrue("Open cavityUpper protrudes through head skin:\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    @Test
    fun captureBeforeOrComposeAfterSheetWhenRequested() {
        val mode = System.getProperty("iw99d.mode") ?: ""
        val beforeDir = File(System.getProperty("iw99d.beforeDir") ?: "/tmp/iw99d_before").takeIf { it.isDirectory }
        val afterDir = if (mode == "before") null else File(System.getProperty("iw99d.afterDir") ?: "/tmp/iw99d_after").takeIf { it.isDirectory }
        val outDir = if (mode == "before") null else File(System.getProperty("iw99d.outDir") ?: "/tmp/iw99d_out").takeIf { it.isDirectory }
        if (beforeDir == null && afterDir == null) return

        val eyeHelper = EyeToEyeTest()
        val pngHelper = CreaturePreviewTest()
        val tile = 240
        val modeDir = afterDir ?: beforeDir!!
        val isAfter = afterDir != null
        val cases = loadAllTwelve()

        for (c in cases) {
            val d = c.design
            val fa = BodyFront.angle(d)
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val world = PaintedWorld.of(built, d.skin, 7L)
            val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
            val skinTex = world.skinPicture?.let { eyeHelper.skinTexLinear(it) }
            val scale = eyeHelper.worldScaleOf(d, batches)
            val mouthPart = world.mouthBindings.firstOrNull()?.part
            val head = eyeHelper.headCenterOf(d)
            val faceAngle = if (mouthPart != null && kotlin.math.hypot(mouthPart.fwd.x, mouthPart.fwd.z) > 0.25f) {
                kotlin.math.atan2(mouthPart.fwd.z, mouthPart.fwd.x)
            } else {
                // Fall back to eye look direction if available (for before-baseline parity).
                val eyes = d.details.filterIsInstance<Eye>()
                var lx = 0f; var lz = 0f
                for (e in eyes) {
                    lx += e.look.x; lz += e.look.z
                    if (e.mirror) { lx += e.look.x; lz -= e.look.z }
                }
                if (kotlin.math.hypot(lx, lz) > 0.2f) kotlin.math.atan2(lz, lx) else fa
            }
            val focus = if (mouthPart != null && head != null) {
                floatArrayOf(
                    mouthPart.center.x * 0.45f + head[0] * 0.55f,
                    mouthPart.center.y * 0.45f + head[1] * 0.55f,
                    mouthPart.center.z * 0.45f + head[2] * 0.55f,
                )
            } else head

            val fullClosed = eyeHelper.renderAtWorldDistance(batches, skinTex, world.palette, world.ground, faceAngle, scale, 3.0f, focus, tile, tile, yawOffsetDeg = 18f)
            val nearClosed = eyeHelper.renderAtWorldDistance(batches, skinTex, world.palette, world.ground, faceAngle, scale, 0.7f, focus, tile, tile, yawOffsetDeg = 18f)
            File(modeDir, "${c.label}_full.rgb").writeBytes(fullClosed)
            File(modeDir, "${c.label}_near.rgb").writeBytes(nearClosed)

            if (isAfter) {
                // Render calling pose (mouth open = 1.0f through PartRig + MouthRig) for full and 0.7m close-up!
                val (_, rig, pair) = buildRiggedWorld(d)
                val (bindings, mouthRig) = pair
                mouthRig.update(1.0f, bindings)
                val posOverride = HashMap<PaintedBatch, FloatArray>()
                batches.forEachIndexed { idx, b ->
                    val bind = bindings[idx] ?: return@forEachIndexed
                    bind.copyCanonRestToOut()
                    rig.frame.toDesignInPlace(bind.outPos)
                    posOverride[b] = bind.outPos.copyOf()
                }
                val fullOpen = eyeHelper.renderAtWorldDistance(batches, skinTex, world.palette, world.ground, faceAngle, scale, 3.0f, focus, tile, tile, posOverride = posOverride, yawOffsetDeg = 18f)
                val nearOpen = eyeHelper.renderAtWorldDistance(batches, skinTex, world.palette, world.ground, faceAngle, scale, 0.7f, focus, tile, tile, posOverride = posOverride, yawOffsetDeg = 18f)
                File(modeDir, "${c.label}_full_open.rgb").writeBytes(fullOpen)
                File(modeDir, "${c.label}_near_open.rgb").writeBytes(nearOpen)
            }
            assertTrue(fullClosed.size == tile * tile * 3)
        }

        if (isAfter && beforeDir != null && outDir != null) {
            // Columns: Before Full | After Full (calling) | Before 0.7m | After 0.7m (closed) | After 0.7m (calling)
            fun writeSheet(fileName: String, subset: List<SubjectCase>) {
                val gap = 6
                val cols = 5
                val rows = subset.size
                val sheetW = tile * cols + gap * (cols - 1)
                val sheetH = tile * rows + gap * (rows - 1)
                val sheet = ByteArray(sheetW * sheetH * 3) { 215.toByte() }
                for ((r, c) in subset.withIndex()) {
                    val tiles = listOf(
                        File(beforeDir, "${c.label}_full.rgb").readBytes(),
                        File(afterDir, "${c.label}_full_open.rgb").readBytes(),
                        File(beforeDir, "${c.label}_near.rgb").readBytes(),
                        File(afterDir, "${c.label}_near.rgb").readBytes(),
                        File(afterDir, "${c.label}_near_open.rgb").readBytes(),
                    )
                    for ((col, bytes) in tiles.withIndex()) {
                        val ox = col * (tile + gap)
                        val oy = r * (tile + gap)
                        for (y in 0 until tile) {
                            System.arraycopy(bytes, y * tile * 3, sheet, ((oy + y) * sheetW + ox) * 3, tile * 3)
                        }
                    }
                }
                pngHelper.writePng(File(outDir, fileName), sheetW, sheetH, sheet)
            }
            writeSheet("stored_before_after.png", cases.take(8))
            writeSheet("unseen_before_after.png", cases.drop(8))
        }
    }
}
