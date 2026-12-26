package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.Detail
import dev.inkweaver.app.form.Eye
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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-99b hands, claws, and hanging-limb verification and before-beside-after sheet renderer.
 * Covers 8 stored drawings + 4 unseen random-seed beings (general across materials, postures, and yaw).
 */
class HandsAndClawsTest {

    private val renderer = LivingThingsTest()

    internal enum class UnseenArchetype {
        UPRIGHT_SOFT_GRASP,
        ANGLED_HARD_HANDS,
        ANGLED_HARD_PINCERS,
        MIXED_HANG_AND_GRASP,
    }

    internal fun unseenMadeUpBeing(seed: Long, archetype: UnseenArchetype): FormDesign {
        val rng = Random(seed)
        fun rf(lo: Float, hi: Float) = lo + rng.nextFloat() * (hi - lo)
        val yawDeg = when (archetype) {
            UnseenArchetype.UPRIGHT_SOFT_GRASP -> 0f
            UnseenArchetype.ANGLED_HARD_HANDS -> 35f
            UnseenArchetype.ANGLED_HARD_PINCERS -> -125f
            UnseenArchetype.MIXED_HANG_AND_GRASP -> 180f
        }
        val yaw = (yawDeg * PI / 180.0).toFloat()
        val cy = cos(yaw); val sy = sin(yaw)
        fun rotX(cx: Float, cz: Float) = cx * cy - cz * sy
        fun rotZ(cx: Float, cz: Float) = cx * sy + cz * cy

        val parts = ArrayList<Part>()
        val details = ArrayList<Detail>()

        return when (archetype) {
            UnseenArchetype.UPRIGHT_SOFT_GRASP -> {
                // Upright 2-legged, 2-armed soft being with bare arms (one raised/reaching, one hanging relaxed).
                val trunkR = rf(0.28f, 0.34f)
                val hipY = rf(1.05f, 1.18f)
                val shoulderY = hipY + rf(0.95f, 1.10f)
                parts += Limb(
                    floatArrayOf(0f, hipY, 0f, trunkR, 0f, (hipY + shoulderY) * 0.5f, 0f, trunkR * 0.88f, 0f, shoulderY, 0f, trunkR * 1.05f),
                    trunkR * 0.40f, false,
                )
                val hR = trunkR * 0.78f
                val hy = shoulderY + hR * 1.35f
                parts += Limb(floatArrayOf(0f, shoulderY, 0f, hR * 0.42f, 0f, hy - hR * 0.5f, 0f, hR * 0.38f), 0.05f, false)
                parts += Ball(P3(0f, hy, 0f), P3(hR, hR * 1.05f, hR * 0.94f), false, 0.05f, false)
                val eyeLook = P3(rotX(1f, 0f), 0f, rotZ(1f, 0f))
                for (es in floatArrayOf(-1f, 1f)) {
                    details += Eye(P3(rotX(hR * 0.85f, es * hR * 0.38f), hy + hR * 0.14f, rotZ(hR * 0.85f, es * hR * 0.38f)), 0.048f, eyeLook, 0x241910, false)
                }
                // Standing legs
                for (side in floatArrayOf(-1f, 1f)) {
                    val lz = side * trunkR * 0.58f
                    parts += Limb(
                        floatArrayOf(rotX(0f, lz), hipY, rotZ(0f, lz), 0.15f, rotX(0.05f, lz * 1.05f), hipY * 0.52f, rotZ(0.05f, lz * 1.05f), 0.11f, rotX(0f, lz * 1.1f), 0.09f, rotZ(0f, lz * 1.1f), 0.09f),
                        0.06f, false, PartMove.STEP,
                    )
                }
                // Bare grasping arms (no explicit hand ball!) — right arm reaching forward/up, left arm relaxed downward.
                val shLat = trunkR * 1.08f
                parts += Limb(
                    floatArrayOf(
                        rotX(0f, shLat), shoulderY, rotZ(0f, shLat), 0.125f,
                        rotX(0.32f, shLat + 0.24f), shoulderY - 0.16f, rotZ(0.32f, shLat + 0.24f), 0.105f,
                        rotX(0.68f, shLat + 0.20f), shoulderY + 0.08f, rotZ(0.68f, shLat + 0.20f), 0.088f,
                    ),
                    0.05f, false, PartMove.SWAY,
                )
                parts += Limb(
                    floatArrayOf(
                        rotX(0f, -shLat), shoulderY, rotZ(0f, -shLat), 0.125f,
                        rotX(0.08f, -shLat - 0.22f), shoulderY - 0.42f, rotZ(0.08f, -shLat - 0.22f), 0.105f,
                        rotX(0.18f, -shLat - 0.26f), shoulderY - 0.82f, rotZ(0.18f, -shLat - 0.26f), 0.088f,
                    ),
                    0.05f, false, null,
                )
                FormDesign(
                    name = "Unseen-SoftGrasp-$seed",
                    story = "Upright soft being with bare grasping arms.",
                    kind = DesignKind.CREATURE,
                    viewDistance = 7f,
                    declaredLegs = 2,
                    skin = Skin(SkinPattern.CLOUDS, 0x5b7c99, 0xd9b87a, 0.04f),
                    parts = parts,
                    details = details,
                    world = WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
                    life = LifePlan(material = SubjectMaterial.SOFT, stature = 2.4f),
                )
            }

            UnseenArchetype.ANGLED_HARD_HANDS -> {
                // Hard-material (STONE/METAL) angled upright/crouched 2-legged, 2-armed being with bare tapered arms + feet.
                val mat = if (rng.nextBoolean()) SubjectMaterial.STONE else SubjectMaterial.METAL
                val trunkR = rf(0.30f, 0.36f)
                val hipY = rf(0.95f, 1.10f)
                val shoulderY = hipY + rf(0.85f, 1.00f)
                parts += Limb(
                    floatArrayOf(
                        rotX(-0.08f, 0f), hipY, rotZ(-0.08f, 0f), trunkR,
                        rotX(0.04f, 0f), (hipY + shoulderY) * 0.52f, rotZ(0.04f, 0f), trunkR * 0.92f,
                        rotX(0.14f, 0f), shoulderY, rotZ(0.14f, 0f), trunkR * 1.10f,
                    ),
                    trunkR * 0.42f, false,
                )
                val hR = trunkR * 0.72f
                val hx = rotX(0.26f, 0f); val hy = shoulderY + hR * 1.15f; val hz = rotZ(0.26f, 0f)
                parts += Ball(P3(hx, hy, hz), P3(hR, hR * 0.95f, hR * 0.90f), false, 0.05f, false)
                val eyeLook = P3(rotX(1f, 0f), 0f, rotZ(1f, 0f))
                for (es in floatArrayOf(-1f, 1f)) {
                    details += Eye(P3(hx + rotX(hR * 0.84f, es * hR * 0.38f), hy + hR * 0.12f, hz + rotZ(hR * 0.84f, es * hR * 0.38f)), 0.045f, eyeLook, 0x201812, false)
                }
                for (side in floatArrayOf(-1f, 1f)) {
                    val lz = side * trunkR * 0.65f
                    parts += Limb(
                        floatArrayOf(rotX(-0.06f, lz), hipY, rotZ(-0.06f, lz), 0.16f, rotX(0.08f, lz * 1.05f), hipY * 0.50f, rotZ(0.08f, lz * 1.05f), 0.12f, rotX(0f, lz * 1.10f), 0.09f, rotZ(0f, lz * 1.10f), 0.105f),
                        0.06f, false, PartMove.STEP,
                    )
                    val shLat = side * trunkR * 1.12f
                    parts += Limb(
                        floatArrayOf(
                            rotX(0.14f, shLat), shoulderY, rotZ(0.14f, shLat), 0.135f,
                            rotX(0.46f, shLat + side * 0.24f), shoulderY - 0.14f, rotZ(0.46f, shLat + side * 0.24f), 0.11f,
                            rotX(0.84f, shLat + side * 0.16f), shoulderY - 0.04f, rotZ(0.84f, shLat + side * 0.16f), 0.092f,
                        ),
                        0.05f, false, PartMove.SWAY,
                    )
                }
                FormDesign(
                    name = "Unseen-HardHands-$seed",
                    story = "Hard-material angled being with bare grasping arms and clawed feet.",
                    kind = DesignKind.CREATURE,
                    viewDistance = 7f,
                    declaredLegs = 2,
                    skin = Skin(SkinPattern.LEIWEN, 0x748078, 0xc89a54, 0.05f),
                    parts = parts,
                    details = details,
                    world = WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
                    life = LifePlan(material = mat, stature = 2.2f),
                )
            }

            UnseenArchetype.ANGLED_HARD_PINCERS -> {
                // Hard SHELL 6-legged angled being with stout swelling grasping forelimbs (no explicit pincers).
                val bodyR = rf(0.42f, 0.50f)
                val bodyY = 0.72f
                parts += Ball(P3(0f, bodyY, 0f), P3(bodyR * 1.25f, bodyR * 0.58f, bodyR * 0.96f), false, 0.14f, false)
                val eyeLook = P3(rotX(1f, 0f), 0f, rotZ(1f, 0f))
                for (es in floatArrayOf(-1f, 1f)) {
                    details += Eye(P3(rotX(bodyR * 1.05f, es * 0.22f), bodyY + bodyR * 0.42f, rotZ(bodyR * 1.05f, es * 0.22f)), 0.045f, eyeLook, 0x1b1510, false)
                }
                // 6 splayed walking legs
                for (row in -1..1) {
                    val rx = row * 0.36f
                    for (side in floatArrayOf(-1f, 1f)) {
                        parts += Limb(
                            floatArrayOf(
                                rotX(rx, side * bodyR * 0.75f), bodyY - 0.08f, rotZ(rx, side * bodyR * 0.75f), 0.075f,
                                rotX(rx * 1.15f, side * (bodyR + 0.32f)), bodyY * 0.55f, rotZ(rx * 1.15f, side * (bodyR + 0.32f)), 0.058f,
                                rotX(rx * 1.25f, side * (bodyR + 0.52f)), 0.06f, rotZ(rx * 1.25f, side * (bodyR + 0.52f)), 0.052f,
                            ),
                            0.05f, false, PartMove.STEP,
                        )
                    }
                }
                // Pair of stout swelling grasping forelimbs (tipR > hipR, hard SHELL)
                for (side in floatArrayOf(-1f, 1f)) {
                    parts += Limb(
                        floatArrayOf(
                            rotX(bodyR * 0.85f, side * 0.28f), bodyY + 0.06f, rotZ(bodyR * 0.85f, side * 0.28f), 0.088f,
                            rotX(bodyR + 0.38f, side * 0.56f), bodyY + 0.24f, rotZ(bodyR + 0.38f, side * 0.56f), 0.115f,
                            rotX(bodyR + 0.64f, side * 0.46f), bodyY + 0.38f, rotZ(bodyR + 0.64f, side * 0.46f), 0.138f,
                        ),
                        0.06f, false, PartMove.WAVE,
                    )
                }
                FormDesign(
                    name = "Unseen-HardPincers-$seed",
                    story = "Six-legged shelled being with stout grasping forelimbs.",
                    kind = DesignKind.CREATURE,
                    viewDistance = 7f,
                    declaredLegs = 6,
                    skin = Skin(SkinPattern.SCALES, 0x9c4b32, 0xe0b464, 0.04f),
                    parts = parts,
                    details = details,
                    world = WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
                    life = LifePlan(material = SubjectMaterial.SHELL, stature = 1.2f),
                )
            }

            UnseenArchetype.MIXED_HANG_AND_GRASP -> {
                // Made-up being combining BOTH bare grasping upper arms AND thick blunt hanging/waving limbs + blunt tail.
                val trunkR = 0.34f
                val bodyY = 1.55f
                parts += Ball(P3(0f, bodyY, 0f), P3(trunkR * 1.15f, trunkR * 1.25f, trunkR * 1.05f), false, 0.10f, false)
                val hy = bodyY + trunkR * 1.55f
                parts += Ball(P3(0f, hy, 0f), P3(0.24f, 0.25f, 0.24f), false, 0.08f, false)
                val eyeLook = P3(rotX(1f, 0f), 0f, rotZ(1f, 0f))
                for (es in floatArrayOf(-1f, 1f)) {
                    details += Eye(P3(rotX(0.21f, es * 0.10f), hy + 0.04f, rotZ(0.21f, es * 0.10f)), 0.042f, eyeLook, 0x22160f, false)
                }
                // 2 short standing legs
                for (side in floatArrayOf(-1f, 1f)) {
                    val lz = side * 0.24f
                    parts += Limb(
                        floatArrayOf(rotX(0f, lz), bodyY - 0.30f, rotZ(0f, lz), 0.14f, rotX(0f, lz * 1.08f), 0.65f, rotZ(0f, lz * 1.08f), 0.11f, rotX(0f, lz * 1.12f), 0.09f, rotZ(0f, lz * 1.12f), 0.09f),
                        0.06f, false, PartMove.STEP,
                    )
                }
                // Upper pair of bare grasping arms
                for (side in floatArrayOf(-1f, 1f)) {
                    parts += Limb(
                        floatArrayOf(
                            rotX(0.08f, side * 0.36f), bodyY + 0.20f, rotZ(0.08f, side * 0.36f), 0.12f,
                            rotX(0.38f, side * 0.62f), bodyY + 0.06f, rotZ(0.38f, side * 0.62f), 0.10f,
                            rotX(0.68f, side * 0.56f), bodyY + 0.18f, rotZ(0.68f, side * 0.56f), 0.086f,
                        ),
                        0.05f, false, null,
                    )
                }
                // 4 thick blunt waving/hanging tendrils (must grow thin!)
                for (k in 0 until 4) {
                    val side = if (k % 2 == 0) 1f else -1f
                    val back = if (k < 2) -0.18f else -0.32f
                    val lat = side * (if (k < 2) 0.34f else 0.18f)
                    parts += Limb(
                        floatArrayOf(
                            rotX(back, lat), bodyY - 0.18f, rotZ(back, lat), 0.11f,
                            rotX(back - 0.18f, lat * 1.25f), bodyY - 0.62f, rotZ(back - 0.18f, lat * 1.25f), 0.10f,
                            rotX(back - 0.28f, lat * 1.45f), bodyY - 1.04f, rotZ(back - 0.28f, lat * 1.45f), 0.092f,
                        ),
                        0.06f, false, PartMove.WAVE,
                    )
                }
                // Unpaired blunt wagging tail (must grow thin!)
                parts += Limb(
                    floatArrayOf(
                        rotX(-0.34f, 0f), bodyY - 0.06f, rotZ(-0.34f, 0f), 0.13f,
                        rotX(-0.78f, 0f), bodyY + 0.04f, rotZ(-0.78f, 0f), 0.115f,
                        rotX(-1.18f, 0f), bodyY - 0.10f, rotZ(-1.18f, 0f), 0.10f,
                    ),
                    0.06f, false, PartMove.WAG,
                )
                FormDesign(
                    name = "Unseen-HangAndGrasp-$seed",
                    story = "Being with both grasping upper arms and blunt hanging tendrils and tail.",
                    kind = DesignKind.CREATURE,
                    viewDistance = 7f,
                    declaredLegs = 2,
                    skin = Skin(SkinPattern.STRIPES, 0x4e7a68, 0xd8c07c, 0.04f),
                    parts = parts,
                    details = details,
                    world = WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
                    life = LifePlan(material = SubjectMaterial.SOFT, stature = 2.2f),
                )
            }
        }
    }

    internal fun sheetSubjects(): List<Pair<String, FormDesign>> = listOf(
        // 8 stored drawings
        "crab" to renderer.loadDesign("src/test/resources/motion/crab.json"),
        "owner_crab" to renderer.loadDesign("src/test/resources/form/owner-crab.json"),
        "traveller" to renderer.loadDesign("src/test/resources/anything/a09.json"),
        "beast" to renderer.loadDesign("src/test/resources/form/design-beast.json"),
        "elephant" to renderer.loadDesign("src/test/resources/anything/a04.json"),
        "cat" to renderer.loadDesign("src/test/resources/ai/answer-cat.json"),
        "octopus" to renderer.loadDesign("src/test/resources/motion/octopus.json"),
        "jellyfish" to renderer.loadDesign("src/test/resources/anything/a05.json"),
        // 4 unseen random-seed drawings
        "unseen_grasp_soft" to unseenMadeUpBeing(701L, UnseenArchetype.UPRIGHT_SOFT_GRASP),
        "unseen_hard_hand" to unseenMadeUpBeing(733L, UnseenArchetype.ANGLED_HARD_HANDS),
        "unseen_hard_claw" to unseenMadeUpBeing(769L, UnseenArchetype.ANGLED_HARD_PINCERS),
        "unseen_hang_grasp" to unseenMadeUpBeing(811L, UnseenArchetype.MIXED_HANG_AND_GRASP),
    )

    private fun partInQuestionFocus(
        name: String,
        d: FormDesign,
        batches: List<PaintedBatch>,
        frontAngle: Float,
    ): FloatArray {
        val fx = cos(frontAngle); val fz = sin(frontAngle)
        val sx = -fz; val sz = fx
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (b in batches) {
            val p = b.positions
            for (i in p.indices step 3) {
                val x = p[i]; val y = p[i + 1]; val z = p[i + 2]
                if (x < minX) minX = x; if (x > maxX) maxX = x
                if (y < minY) minY = y; if (y > maxY) maxY = y
                if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
            }
        }
        val cx = (minX + maxX) * 0.5f; val cz = (minZ + maxZ) * 0.5f
        val h = (maxY - minY).coerceAtLeast(0.2f)

        // Pick the exact distal tip of the part in question (hand, claw, hanging tip, or hard foot) on the near/front side.
        var bestScore = -Float.MAX_VALUE
        var bestPt: FloatArray? = null
        val wantFoot = name == "beast" || name == "elephant"
        val wantTailOrHang = name == "cat" || name == "octopus" || name == "jellyfish"
        for (p in d.parts) {
            if (p !is Limb || p.nodes.size < 8) continue
            val lo = p.nodes.size - 4
            val r0 = p.nodes[3]; val r1 = p.nodes[lo + 3]
            val y0 = p.nodes[1]; val y1 = p.nodes[lo + 1]
            val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
            for (ms in sides) {
                val ex = p.nodes[lo]; val ey = y1; val ez = p.nodes[lo + 2] * ms
                val along = (ex - cx) * fx + (ez - cz) * fz
                val lat = (ex - cx) * sx + (ez - cz) * sz
                if (wantFoot) {
                    if (ey > minY + 0.30f || y0 - ey < 0.25f) continue
                    val score = along * 2f + lat * 0.8f
                    if (score > bestScore) { bestScore = score; bestPt = floatArrayOf(ex + fx * r1 * 0.6f, maxOf(minY + 0.08f, ey), ez + fz * r1 * 0.6f) }
                } else if (wantTailOrHang) {
                    if (p.move == PartMove.STEP || p.move == PartMove.FLAP) continue
                    if (ey <= minY + 0.20f && y0 - ey > 0.35f && p.move == null) continue
                    // Skip cranial/ears near top
                    if (name == "cat" && y0 > minY + h * 0.72f) continue
                    val score = (if (p.move == PartMove.WAVE || p.move == PartMove.WAG) 3f else 0f) + lat * 1.2f - abs(along) * 0.2f + (if (r1 < 0.16f) 1f else -2f)
                    if (score > bestScore) { bestScore = score; bestPt = floatArrayOf(ex, ey, ez) }
                } else {
                    // Grasping hand / claw / pincer tip
                    if (p.move == PartMove.STEP || p.move == PartMove.FLAP) continue
                    if (r0 > 0.28f && !p.mirror) continue
                    if (ey <= minY + 0.22f) continue
                    val score = (if (r1 >= r0 * 0.42f) 4f else -3f) + lat * 1.4f + along * 0.9f + (ey - minY) * 0.4f
                    if (score > bestScore) { bestScore = score; bestPt = floatArrayOf(ex, ey, ez) }
                }
            }
        }
        return bestPt ?: floatArrayOf(cx, minY + h * 0.5f, cz)
    }

    private fun snapFourViews(name: String, d: FormDesign, tile: Int): Pair<List<ByteArray>, Int> {
        val built = FormEngine.build(d, 7L, PaintLimits.FORM)
        val world = PaintedWorld.of(built, d.skin, 7L)
        val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
        val skinTex = world.skinPicture?.let { renderer.skinTexLinear(it) }
        val fa = BodyFront.angle(d)
        val sc = renderer.worldScaleOf(d, batches)
        val focus = partInQuestionFocus(name, d, batches, fa)
        val fullFront34 = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 35f, 8f, null, null, tile, tile)
        val fullSide = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 90f, 6f, null, null, tile, tile)
        val close34 = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 35f, 10f, 0.7f, focus, tile, tile)
        val closeSide = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 90f, 8f, 0.7f, focus, tile, tile)
        val tris = built.sculpture?.mesh?.triangleCount ?: 0
        return listOf(fullFront34, fullSide, close34, closeSide) to tris
    }

    @Test
    fun renderBeforeOrAfterSheets() {
        val beforeDir = File(System.getProperty("iw99b.before") ?: "/tmp/iw99b_before").takeIf { it.isDirectory }
        val afterDir = File(System.getProperty("iw99b.after") ?: "/tmp/iw99b_after").takeIf { it.isDirectory }
        val outDir = File(System.getProperty("iw99b.out") ?: "/tmp/iw99b_out").takeIf { it.isDirectory }
        if (beforeDir == null && afterDir == null) return

        val tile = 210
        val isAfter = afterDir != null
        val modeDir = afterDir ?: beforeDir!!
        val subjects = sheetSubjects()
        val triLog = StringBuilder()

        for ((name, d) in subjects) {
            val (views, tris) = snapFourViews(name, d, tile)
            val tags = listOf("f34", "fs", "c34", "cs")
            for (k in views.indices) {
                File(modeDir, "${name}_${tags[k]}.rgb").writeBytes(views[k])
                assertTrue(views[k].size == tile * tile * 3)
            }
            triLog.append("$name (${d.name}): $tris\n")
        }
        File(modeDir, "tris.txt").writeText(triLog.toString())

        if (isAfter && beforeDir != null && outDir != null) {
            fun writePairSheet(fileName: String, group: List<Pair<String, FormDesign>>) {
                val rows = group.map { (n, _) ->
                    listOf(
                        File(beforeDir, "${n}_f34.rgb").readBytes(),
                        File(afterDir, "${n}_f34.rgb").readBytes(),
                        File(beforeDir, "${n}_fs.rgb").readBytes(),
                        File(afterDir, "${n}_fs.rgb").readBytes(),
                        File(beforeDir, "${n}_c34.rgb").readBytes(),
                        File(afterDir, "${n}_c34.rgb").readBytes(),
                        File(beforeDir, "${n}_cs.rgb").readBytes(),
                        File(afterDir, "${n}_cs.rgb").readBytes(),
                    )
                }
                renderer.stitchGrid(rows, tile, tile, File(outDir, fileName))
            }
            // Sheet 1: first 6 stored; Sheet 2: remaining 2 stored + 4 unseen (12 total, before beside after).
            writePairSheet("sheet_1_stored.png", subjects.take(6))
            writePairSheet("sheet_2_stored_and_unseen.png", subjects.drop(6))
        }
    }

    /** Measures actual mesh geometry around a limb tip in its local (D, T, N) basis (no peeking at SDF internals). */
    private fun measureDistalMesh(
        mesh: dev.inkweaver.app.form.FormMesh,
        limb: Limb,
        mirrorSign: Float = 1f,
    ): DistalStats {
        val lo = limb.nodes.size - 4
        val prev = lo - 4
        val wx = limb.nodes[lo]; val wy = limb.nodes[lo + 1]; val wz = limb.nodes[lo + 2] * mirrorSign
        val tipR = limb.nodes[lo + 3]
        var dx = wx - limb.nodes[prev]; var dy = wy - limb.nodes[prev + 1]; var dz = wz - limb.nodes[prev + 2] * mirrorSign
        val dl = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-5f)
        dx /= dl; dy /= dl; dz /= dl
        // Build any orthonormal pair (u, v) perpendicular to D to measure transverse spread and curl offset.
        var ux = if (abs(dy) < 0.85f) 0f else 1f
        var uy = if (abs(dy) < 0.85f) 1f else 0f
        var uz = 0f
        val dotU = ux * dx + uy * dy + uz * dz
        ux -= dotU * dx; uy -= dotU * dy; uz -= dotU * dz
        val ul = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-5f)
        ux /= ul; uy /= ul; uz /= ul
        val vx = dy * uz - dz * uy
        val vy = dz * ux - dx * uz
        val vz = dx * uy - dy * ux

        val pos = mesh.positions
        val maxLat = tipR * 3.4f
        var maxD = -Float.MAX_VALUE
        var distalCount = 0
        var sumU = 0f; var sumV = 0f
        var minU = Float.MAX_VALUE; var maxU = -Float.MAX_VALUE
        var minV = Float.MAX_VALUE; var maxV = -Float.MAX_VALUE
        for (i in pos.indices step 3) {
            val rx = pos[i] - wx; val ry = pos[i + 1] - wy; val rz = pos[i + 2] - wz
            val ad = rx * dx + ry * dy + rz * dz
            if (ad < -tipR * 0.5f || ad > tipR * 4.5f) continue
            val au = rx * ux + ry * uy + rz * uz
            val av = rx * vx + ry * vy + rz * vz
            if (au * au + av * av > maxLat * maxLat) continue
            if (ad > maxD) maxD = ad
            if (ad > tipR * 1.45f) {
                distalCount++
                sumU += au; sumV += av
                if (au < minU) minU = au; if (au > maxU) maxU = au
                if (av < minV) minV = av; if (av > maxV) maxV = av
            }
        }
        val curlOff = if (distalCount > 0) {
            val mu = sumU / distalCount; val mv = sumV / distalCount
            sqrt(mu * mu + mv * mv)
        } else 0f
        val maxSpread = if (distalCount > 0) maxOf(maxU - minU, maxV - minV) else 0f
        return DistalStats(maxD, curlOff, maxSpread, distalCount)
    }

    private data class DistalStats(val maxReachD: Float, val distalBendOffset: Float, val distalSpread: Float, val distalVerts: Int)

    @Test
    fun graspingLimbsGrowPalmAndCurledFingersAndHardClawsAcrossSeeds() {
        for (seed in longArrayOf(701L, 709L, 719L, 733L)) {
            val soft = unseenMadeUpBeing(seed, UnseenArchetype.UPRIGHT_SOFT_GRASP)
            val hard = FormDesign(
                soft.name + "-Hard", soft.story, soft.kind, soft.viewDistance, soft.skin,
                soft.parts, soft.details, soft.world, soft.nature,
                life = LifePlan(material = SubjectMaterial.METAL, stature = 2.4f),
                declaredLegs = soft.declaredLegs,
            )
            val softMesh = FormEngine.build(soft, seed, PaintLimits.FORM).sculpture!!.mesh
            val hardMesh = FormEngine.build(hard, seed, PaintLimits.FORM).sculpture!!.mesh
            // Arms are the two non-STEP, non-trunk 3-node limbs.
            val arms = soft.parts.filterIsInstance<Limb>().filter { it.move != PartMove.STEP && it.nodes.size == 12 && it.nodes[3] < 0.20f }
            assertTrue("expected 2 grasping arms for seed $seed", arms.size == 2)
            for (arm in arms) {
                val tipR = arm.nodes[arm.nodes.size - 1]
                val sStats = measureDistalMesh(softMesh, arm)
                val hStats = measureDistalMesh(hardMesh, arm)
                assertTrue("seed $seed soft hand reaches past wrist (${sStats.maxReachD} vs ${tipR * 2.2f})", sStats.maxReachD > tipR * 2.2f)
                assertTrue("seed $seed soft hand has distal fingers (${sStats.distalVerts})", sStats.distalVerts >= 20)
                assertTrue("seed $seed soft fingers bend off axis at rest (${sStats.distalBendOffset} vs ${tipR * 0.25f})", sStats.distalBendOffset > tipR * 0.25f)
                assertTrue("seed $seed soft hand spans palm+fingers (${sStats.distalSpread} vs ${tipR * 2.0f})", sStats.distalSpread > tipR * 2.0f)
                // Hard material adds curved claws projecting further and hooking deeper than the soft hand on the exact same geometry.
                assertTrue("seed $seed hard claws reach further (${hStats.maxReachD}) or bend deeper (${hStats.distalBendOffset}) than soft (${sStats.maxReachD}, ${sStats.distalBendOffset})",
                    hStats.maxReachD > sStats.maxReachD + tipR * 0.12f || hStats.distalBendOffset > sStats.distalBendOffset + tipR * 0.14f)
            }
        }
    }

    @Test
    fun hardStoutGraspingLimbsSplitIntoOpposingPincersWithOpenCleft() {
        val cases = listOf(
            "crab" to renderer.loadDesign("src/test/resources/motion/crab.json"),
            "unseen_769" to unseenMadeUpBeing(769L, UnseenArchetype.ANGLED_HARD_PINCERS),
            "unseen_821" to unseenMadeUpBeing(821L, UnseenArchetype.ANGLED_HARD_PINCERS),
            "unseen_907" to unseenMadeUpBeing(907L, UnseenArchetype.ANGLED_HARD_PINCERS),
        )
        for ((label, d) in cases) {
            val mesh = FormEngine.build(d, 7L, PaintLimits.FORM).sculpture!!.mesh
            val claws = d.parts.filterIsInstance<Limb>().filter { it.move == PartMove.WAVE }
            assertTrue("$label has grasping claw limbs", claws.isNotEmpty())
            for (claw in claws) {
                val tipR = claw.nodes[claw.nodes.size - 1]
                val stats = measureDistalMesh(mesh, claw)
                assertTrue("$label pincer extends past wrist (${stats.maxReachD} vs ${tipR * 1.9f})", stats.maxReachD > tipR * 1.9f)
                assertTrue("$label pincer jaws spread wide (${stats.distalSpread} vs ${tipR * 1.4f})", stats.distalSpread > tipR * 1.4f)

                // Verify open V-cleft between opposing jaws: check mid-jaw slice has vertices on BOTH outer sides with an empty gap in the center.
                val lo = claw.nodes.size - 4; val prev = lo - 4
                val wx = claw.nodes[lo]; val wy = claw.nodes[lo + 1]; val wz = claw.nodes[lo + 2]
                var dx = wx - claw.nodes[prev]; var dy = wy - claw.nodes[prev + 1]; var dz = wz - claw.nodes[prev + 2]
                val dl = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-5f)
                dx /= dl; dy /= dl; dz /= dl
                val slicePts = ArrayList<FloatArray>()
                val pos = mesh.positions
                for (i in pos.indices step 3) {
                    val rx = pos[i] - wx; val ry = pos[i + 1] - wy; val rz = pos[i + 2] - wz
                    val ad = rx * dx + ry * dy + rz * dz
                    if (ad !in (tipR * 1.60f)..(tipR * 2.15f)) continue
                    val px = rx - dx * ad; val py = ry - dy * ad; val pz = rz - dz * ad
                    if (px * px + py * py + pz * pz > (tipR * 2.2f) * (tipR * 2.2f)) continue
                    slicePts += floatArrayOf(px, py, pz)
                }
                assertTrue("$label has mid-pincer jaw vertices (${slicePts.size})", slicePts.size >= 16)
                // Find the widest pair of points in the slice; project along that jaw-separation axis and verify center gap is empty.
                var bestD2 = 0f; var ax = 1f; var ay = 0f; var az = 0f
                var mX = 0f; var mY = 0f; var mZ = 0f
                for (p in slicePts) { mX += p[0]; mY += p[1]; mZ += p[2] }
                mX /= slicePts.size; mY /= slicePts.size; mZ /= slicePts.size
                for (i in slicePts.indices) for (j in i + 1 until slicePts.size) {
                    val vx = slicePts[j][0] - slicePts[i][0]; val vy = slicePts[j][1] - slicePts[i][1]; val vz = slicePts[j][2] - slicePts[i][2]
                    val d2 = vx * vx + vy * vy + vz * vz
                    if (d2 > bestD2) { bestD2 = d2; ax = vx; ay = vy; az = vz }
                }
                val al = sqrt(bestD2).coerceAtLeast(1e-5f)
                ax /= al; ay /= al; az /= al
                var negSide = 0; var posSide = 0; var midBand = 0
                for (p in slicePts) {
                    val s = (p[0] - mX) * ax + (p[1] - mY) * ay + (p[2] - mZ) * az
                    when {
                        s < -al * 0.22f -> negSide++
                        s > al * 0.22f -> posSide++
                        abs(s) < al * 0.08f -> midBand++
                    }
                }
                assertTrue("$label pincer has two separated jaws with open cleft (neg=$negSide, pos=$posSide, mid=$midBand)",
                    negSide >= 4 && posSide >= 4 && midBand < minOf(negSide, posSide) / 2 + 2)
                // Also check near the jaw tips (never fused into a closed ring/loop).
                var tipNeg = 0; var tipPos = 0; var tipMid = 0
                for (i in pos.indices step 3) {
                    val rx = pos[i] - wx; val ry = pos[i + 1] - wy; val rz = pos[i + 2] - wz
                    val ad = rx * dx + ry * dy + rz * dz
                    if (ad !in (tipR * 2.00f)..(tipR * 2.34f)) continue
                    val px = rx - dx * ad; val py = ry - dy * ad; val pz = rz - dz * ad
                    if (px * px + py * py + pz * pz > (tipR * 2.2f) * (tipR * 2.2f)) continue
                    val s = (px - mX) * ax + (py - mY) * ay + (pz - mZ) * az
                    when {
                        s < -al * 0.16f -> tipNeg++
                        s > al * 0.16f -> tipPos++
                        abs(s) < al * 0.08f -> tipMid++
                    }
                }
                assertTrue("$label pincer tips stay open (not fused into a loop: neg=$tipNeg, pos=$tipPos, mid=$tipMid)",
                    tipNeg >= 4 && tipPos >= 4 && tipMid * 3 < minOf(tipNeg, tipPos))
            }
        }
    }

    @Test
    fun hangingLimbsGrowThinTowardFreeTipAcrossSeeds() {
        for (seed in longArrayOf(811L, 829L, 853L, 887L)) {
            val d = unseenMadeUpBeing(seed, UnseenArchetype.MIXED_HANG_AND_GRASP)
            val mesh = FormEngine.build(d, seed, PaintLimits.FORM).sculpture!!.mesh
            val pos = mesh.positions
            val hanging = d.parts.filterIsInstance<Limb>().filter { it.move == PartMove.WAVE || it.move == PartMove.WAG }
            assertTrue("seed $seed has hanging limbs", hanging.size >= 5)
            for (limb in hanging) {
                val lo = limb.nodes.size - 4
                val prev = lo - 4
                val sx = limb.nodes[0]; val sy = limb.nodes[1]; val sz = limb.nodes[2]; val hipR = limb.nodes[3]
                val ex = limb.nodes[lo]; val ey = limb.nodes[lo + 1]; val ez = limb.nodes[lo + 2]; val rawTipR = limb.nodes[lo + 3]
                // Measure actual mesh radius around the distal end (near 90% of last segment) vs root.
                var tx = ex - limb.nodes[prev]; var ty = ey - limb.nodes[prev + 1]; var tz = ez - limb.nodes[prev + 2]
                val tl = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-5f)
                tx /= tl; ty /= tl; tz /= tl
                val qx = ex - tx * (tl * 0.12f); val qy = ey - ty * (tl * 0.12f); val qz = ez - tz * (tl * 0.12f)
                var maxR = 0f; var hits = 0
                for (i in pos.indices step 3) {
                    val rx = pos[i] - qx; val ry = pos[i + 1] - qy; val rz = pos[i + 2] - qz
                    val along = rx * tx + ry * ty + rz * tz
                    if (abs(along) > 0.05f) continue
                    val rad = sqrt((rx - tx * along) * (rx - tx * along) + (ry - ty * along) * (ry - ty * along) + (rz - tz * along) * (rz - tz * along))
                    if (rad > hipR * 1.4f) continue
                    if (rad > maxR) maxR = rad
                    hits++
                }
                assertTrue("seed $seed hanging tip resolved ($hits verts)", hits >= 6)
                assertTrue("seed $seed hanging tip grew thin (measuredR=$maxR vs rawTipR=$rawTipR, hipR=$hipR)",
                    maxR < rawTipR * 0.72f && maxR < hipR * 0.60f)
            }
        }
    }

    @Test
    fun explicitlyDrawnHandsAndClawsAreNotDuplicated() {
        // Traveller (a09.json) draws explicit ball palms + thumbs; owner-crab draws explicit pincer limbs.
        val traveller = renderer.loadDesign("src/test/resources/anything/a09.json")
        val tMesh = FormEngine.build(traveller, 7L, PaintLimits.FORM).sculpture!!.mesh
        // Right hand ball is at (1.10, 3.38, 0.02) with ry=0.14 -> top is ~3.52; no extra fingers should jut above 3.60.
        var maxHandY = -Float.MAX_VALUE
        for (i in tMesh.positions.indices step 3) {
            if (tMesh.positions[i] > 0.75f && tMesh.positions[i + 1] > 2.9f) {
                if (tMesh.positions[i + 1] > maxHandY) maxHandY = tMesh.positions[i + 1]
            }
        }
        assertTrue("traveller explicit right hand not doubled (maxHandY=$maxHandY <= 3.60)", maxHandY in 3.42f..3.60f)

        val ownerCrab = renderer.loadDesign("src/test/resources/form/owner-crab.json")
        val cMesh = FormEngine.build(ownerCrab, 7L, PaintLimits.FORM).sculpture!!.mesh
        // Explicit pincer tips end at y=2.74, r=0.06 -> top <= 2.86; no extra pincer should jut above 2.92.
        var maxClawY = -Float.MAX_VALUE
        for (i in cMesh.positions.indices step 3) {
            if (abs(tMesh.positions[0]) >= 0f && abs(cMesh.positions[i]) > 1.2f && cMesh.positions[i + 1] > 2.2f) {
                if (cMesh.positions[i + 1] > maxClawY) maxClawY = cMesh.positions[i + 1]
            }
        }
        assertTrue("owner-crab explicit pincers not doubled (maxClawY=$maxClawY <= 2.92)", maxClawY in 2.68f..2.92f)
    }

    @Test
    fun hardMaterialFeetGrowClawsWhileSoftFeetStaySoft() {
        val feetTest = FeetAndLegsTest()
        for (seed in longArrayOf(204L, 427L, 553L)) {
            val base = feetTest.randomMadeUpBeing(seed, forceLegs = 4)
            // Skip seeds that drew explicit ball feet
            if (base.parts.any { it is Ball && it.center.y < 0.35f }) continue
            val soft = FormDesign(base.name + "-Soft", base.story, base.kind, base.viewDistance, base.skin, base.parts, base.details, base.world, base.nature,
                life = LifePlan(material = SubjectMaterial.SOFT, stature = base.effectiveLife().stature), declaredLegs = 4)
            val hard = FormDesign(base.name + "-Hard", base.story, base.kind, base.viewDistance, base.skin, base.parts, base.details, base.world, base.nature,
                life = LifePlan(material = SubjectMaterial.SHELL, stature = base.effectiveLife().stature), declaredLegs = 4)
            val fa = BodyFront.angle(base); val fx = cos(fa); val fz = sin(fa)
            val sMesh = FormEngine.build(soft, seed, PaintLimits.FORM).sculpture!!.mesh
            val hMesh = FormEngine.build(hard, seed, PaintLimits.FORM).sculpture!!.mesh
            var sMaxA = -Float.MAX_VALUE; var hMaxA = -Float.MAX_VALUE
            for (i in sMesh.positions.indices step 3) {
                if (sMesh.positions[i + 1] <= sMesh.bounds.minY + 0.14f) {
                    val a = sMesh.positions[i] * fx + sMesh.positions[i + 2] * fz
                    if (a > sMaxA) sMaxA = a
                }
            }
            for (i in hMesh.positions.indices step 3) {
                if (hMesh.positions[i + 1] <= hMesh.bounds.minY + 0.14f) {
                    val a = hMesh.positions[i] * fx + hMesh.positions[i + 2] * fz
                    if (a > hMaxA) hMaxA = a
                }
            }
            assertTrue("seed $seed hard foot claws project further forward ($hMaxA) than soft toes ($sMaxA)", hMaxA > sMaxA + 0.025f)
            assertTrue("seed $seed hard foot stays grounded (minY=${hMesh.bounds.minY})", hMesh.bounds.minY >= 0.0f)
        }
    }

    @Test
    fun allSheetAndRandomBeingsStayWithinBudgetAndHoldInPartRig() {
        val subjects = sheetSubjects() + listOf(
            "rand_soft_911" to unseenMadeUpBeing(911L, UnseenArchetype.UPRIGHT_SOFT_GRASP),
            "rand_hard_929" to unseenMadeUpBeing(929L, UnseenArchetype.ANGLED_HARD_HANDS),
            "rand_claw_947" to unseenMadeUpBeing(947L, UnseenArchetype.ANGLED_HARD_PINCERS),
            "rand_mix_971" to unseenMadeUpBeing(971L, UnseenArchetype.MIXED_HANG_AND_GRASP),
        )
        for ((name, d) in subjects) {
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val mesh = built.sculpture!!.mesh
            assertTrue("$name non-empty (${mesh.triangleCount})", mesh.triangleCount > 300)
            assertTrue("$name within triangle budget (${mesh.triangleCount})", mesh.triangleCount <= PaintLimits.FORM.sculptureTriangles)
            for (v in mesh.positions) assertTrue("$name finite vertex", v.isFinite())
            val fa = BodyFront.angle(d)
            val rig = PartRig.create(d, mesh.bounds.minY, cos(fa), fa)
            if (rig != null) {
                val bind = rig.bindSmooth(mesh.positions, indices = mesh.indices)
                for (phase in floatArrayOf(0f, 0.25f, 0.5f, 0.75f)) {
                    rig.poseAt(phase = phase, active = true)
                    bind.deform(rig.boneDq)
                    assertTrue("$name phase $phase badEdgeShare=${bind.badEdgeShare()}", bind.badEdgeShare() <= 0.02f)
                }
            }
        }
    }
}
