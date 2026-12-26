package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-99c wings and fins verification and before-beside-after sheet renderer.
 * Covers 8 stored drawings + 4 unseen random-seed beings (general across materials, pairs, moves, and yaw).
 */
class WingsAndFinsTest {

    private val renderer = LivingThingsTest()

    internal enum class UnseenArchetype {
        BARE_LIMB_FEATHER_WINGS,
        MEMBRANE_FLAP_WINGS,
        MULTI_RAY_SWIMMER,
        FOUR_WING_GLIDER,
    }

    internal fun unseenWingedOrFinned(seed: Long, archetype: UnseenArchetype): FormDesign {
        val rng = Random(seed)
        fun rf(lo: Float, hi: Float) = lo + rng.nextFloat() * (hi - lo)
        val yawDeg = when (archetype) {
            UnseenArchetype.BARE_LIMB_FEATHER_WINGS -> 28f
            UnseenArchetype.MEMBRANE_FLAP_WINGS -> -118f
            UnseenArchetype.MULTI_RAY_SWIMMER -> 148f
            UnseenArchetype.FOUR_WING_GLIDER -> -42f
        }
        val yaw = (yawDeg * PI / 180.0).toFloat()
        val cy = cos(yaw); val sy = sin(yaw)
        fun rotX(cx: Float, cz: Float) = cx * cy - cz * sy
        fun rotZ(cx: Float, cz: Float) = cx * sy + cz * cy
        fun pt(cx: Float, y: Float, cz: Float) = P3(rotX(cx, cz), y, rotZ(cx, cz))

        val parts = ArrayList<Part>()
        val details = ArrayList<Detail>()

        return when (archetype) {
            UnseenArchetype.BARE_LIMB_FEATHER_WINGS -> {
                // Paired FLAP wings drawn ONLY as Limbs (no Fan details!) on a feathered flyer at angled yaw.
                val bodyY = rf(1.42f, 1.56f)
                val bodyR = rf(0.36f, 0.42f)
                parts += Limb(
                    floatArrayOf(
                        rotX(0.75f, 0f), bodyY + 0.14f, rotZ(0.75f, 0f), bodyR * 0.72f,
                        rotX(0.20f, 0f), bodyY, rotZ(0.20f, 0f), bodyR,
                        rotX(-0.55f, 0f), bodyY + 0.04f, rotZ(-0.55f, 0f), bodyR * 0.68f,
                        rotX(-1.10f, 0f), bodyY + 0.10f, rotZ(-1.10f, 0f), bodyR * 0.28f,
                    ),
                    0.22f, false,
                )
                val hx = rotX(1.12f, 0f); val hy = bodyY + 0.46f; val hz = rotZ(1.12f, 0f)
                parts += Ball(P3(hx, hy, hz), P3(0.28f, 0.26f, 0.24f), false, 0.12f, false)
                val eyeLook = P3(rotX(1f, 0f), 0f, rotZ(1f, 0f))
                for (es in floatArrayOf(-1f, 1f)) {
                    details += Eye(P3(hx + rotX(0.18f, es * 0.18f), hy + 0.06f, hz + rotZ(0.18f, es * 0.18f)), 0.045f, eyeLook, 0x201812, false)
                }
                for (side in floatArrayOf(-1f, 1f)) {
                    // Standing legs
                    parts += Limb(
                        floatArrayOf(
                            rotX(0.15f, side * 0.18f), bodyY - 0.30f, rotZ(0.15f, side * 0.18f), 0.08f,
                            rotX(0.08f, side * 0.20f), bodyY * 0.42f, rotZ(0.08f, side * 0.20f), 0.055f,
                            rotX(0.12f, side * 0.20f), 0.06f, rotZ(0.12f, side * 0.20f), 0.055f,
                        ),
                        0.07f, false, PartMove.STEP,
                    )
                    // Bare FLAP wing limbs (no Fan!)
                    val span = rf(1.45f, 1.75f)
                    parts += Limb(
                        floatArrayOf(
                            rotX(0.32f, side * 0.26f), bodyY + 0.16f, rotZ(0.32f, side * 0.26f), 0.14f,
                            rotX(0.08f, side * (0.26f + span * 0.38f)), bodyY + 0.56f, rotZ(0.08f, side * (0.26f + span * 0.38f)), 0.11f,
                            rotX(-0.18f, side * (0.26f + span * 0.74f)), bodyY + 0.92f, rotZ(-0.18f, side * (0.26f + span * 0.74f)), 0.075f,
                            rotX(-0.48f, side * (0.26f + span)), bodyY + 1.12f, rotZ(-0.48f, side * (0.26f + span)), 0.04f,
                        ),
                        0.12f, false, PartMove.FLAP,
                    )
                }
                FormDesign(
                    name = "Unseen-BareFeatherWings-$seed",
                    story = "Feathered flyer with paired bare wing limbs.",
                    kind = DesignKind.CREATURE,
                    viewDistance = 7f,
                    declaredLegs = 2,
                    skin = Skin(SkinPattern.FEATHERS, 0x3b6c8c, 0xe5c16b, 0.04f),
                    parts = parts,
                    details = details,
                    world = WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
                    life = LifePlan(material = SubjectMaterial.AIR, stature = 2.4f),
                )
            }

            UnseenArchetype.MEMBRANE_FLAP_WINGS -> {
                // Paired webbed FLAP membrane wings on a smooth-skinned creature at rotated yaw.
                val bodyY = rf(1.55f, 1.75f)
                val bodyR = rf(0.32f, 0.38f)
                parts += Limb(
                    floatArrayOf(
                        rotX(0.72f, 0f), bodyY + 0.08f, rotZ(0.72f, 0f), bodyR * 0.78f,
                        rotX(0.08f, 0f), bodyY, rotZ(0.08f, 0f), bodyR,
                        rotX(-0.72f, 0f), bodyY - 0.04f, rotZ(-0.72f, 0f), bodyR * 0.54f,
                        rotX(-1.35f, 0f), bodyY - 0.08f, rotZ(-1.35f, 0f), bodyR * 0.22f,
                    ),
                    0.20f, false,
                )
                val hx = rotX(1.06f, 0f); val hy = bodyY + 0.26f; val hz = rotZ(1.06f, 0f)
                parts += Ball(P3(hx, hy, hz), P3(0.30f, 0.24f, 0.24f), false, 0.12f, false)
                val eyeLook = P3(rotX(1f, 0f), 0f, rotZ(1f, 0f))
                for (es in floatArrayOf(-1f, 1f)) {
                    details += Eye(P3(hx + rotX(0.20f, es * 0.17f), hy + 0.06f, hz + rotZ(0.20f, es * 0.17f)), 0.044f, eyeLook, 0x241812, false)
                }
                val span = rf(1.60f, 1.90f)
                for (side in floatArrayOf(-1f, 1f)) {
                    // Fan-only membrane wing with web=0.88 (no leading Limb -> must synthesize leading arm!).
                    val root = pt(0.24f, bodyY + 0.12f, side * 0.26f)
                    val tips = listOf(
                        pt(0.45f, bodyY + 1.05f, side * (0.28f + span)),
                        pt(0.05f, bodyY + 0.84f, side * (0.28f + span * 0.92f)),
                        pt(-0.34f, bodyY + 0.56f, side * (0.28f + span * 0.78f)),
                        pt(-0.66f, bodyY + 0.28f, side * (0.28f + span * 0.58f)),
                        pt(-0.84f, bodyY + 0.04f, side * (0.28f + span * 0.34f)),
                    )
                    details += Fan(root, tips, 0.24f, 0x9b5548, mirror = false, move = PartMove.FLAP, web = 0.88f)
                }
                FormDesign(
                    name = "Unseen-MembraneWings-$seed",
                    story = "Smooth-skinned glider with paired membrane wings.",
                    kind = DesignKind.CREATURE,
                    viewDistance = 7f,
                    declaredLegs = 0,
                    skin = Skin(SkinPattern.CLOUDS, 0x624c78, 0xd8a868, 0.05f),
                    parts = parts,
                    details = details,
                    world = WorldPlan(Mood.DUSK, Ground.GRASS, Ridge.PEAKS, SkyLight.SUN, emptyList(), emptyList(), Setting.AIR),
                    life = LifePlan(material = SubjectMaterial.SOFT, stature = 2.6f),
                )
            }

            UnseenArchetype.MULTI_RAY_SWIMMER -> {
                // Aquatic swimmer at rotated yaw with 2 pairs of pectoral/pelvic ray fins + dorsal + forked caudal fin.
                val bodyY = rf(1.45f, 1.65f)
                val bodyR = rf(0.44f, 0.52f)
                parts += Limb(
                    floatArrayOf(
                        rotX(1.38f, 0f), bodyY, rotZ(1.38f, 0f), bodyR * 0.38f,
                        rotX(0.68f, 0f), bodyY + 0.06f, rotZ(0.68f, 0f), bodyR * 0.94f,
                        rotX(-0.15f, 0f), bodyY + 0.04f, rotZ(-0.15f, 0f), bodyR,
                        rotX(-1.05f, 0f), bodyY, rotZ(-1.05f, 0f), bodyR * 0.56f,
                        rotX(-1.68f, 0f), bodyY + 0.02f, rotZ(-1.68f, 0f), bodyR * 0.24f,
                    ),
                    0.28f, false,
                )
                val eyeLook = P3(rotX(0.85f, 0f), 0f, rotZ(0.85f, 0f))
                for (es in floatArrayOf(-1f, 1f)) {
                    details += Eye(pt(1.08f, bodyY + 0.14f, es * 0.28f), 0.06f, eyeLook, 0x16242c, false)
                }
                // Dorsal ray fin (midline)
                details += Fan(
                    pt(0.15f, bodyY + bodyR * 0.88f, 0f),
                    listOf(
                        pt(0.18f, bodyY + bodyR * 0.88f + 0.78f, 0f),
                        pt(-0.18f, bodyY + bodyR * 0.88f + 0.84f, 0f),
                        pt(-0.56f, bodyY + bodyR * 0.88f + 0.68f, 0f),
                        pt(-0.92f, bodyY + bodyR * 0.88f + 0.42f, 0f),
                    ),
                    0.26f, 0x3fa0a8, mirror = false, move = PartMove.WAVE, web = 0f,
                )
                // Forked caudal tail fin (midline)
                details += Fan(
                    pt(-1.68f, bodyY + 0.02f, 0f),
                    listOf(
                        pt(-2.58f, bodyY + 0.86f, 0.04f),
                        pt(-2.74f, bodyY + 0.48f, -0.04f),
                        pt(-2.34f, bodyY + 0.02f, 0.02f),
                        pt(-2.72f, bodyY - 0.44f, -0.04f),
                        pt(-2.54f, bodyY - 0.82f, 0.04f),
                    ),
                    0.28f, 0xe2984c, mirror = false, move = PartMove.WAG, web = 0f,
                )
                // Two pairs of lateral pectoral + pelvic ray fins
                for (side in floatArrayOf(-1f, 1f)) {
                    details += Fan(
                        pt(0.55f, bodyY - 0.14f, side * 0.36f),
                        listOf(
                            pt(0.35f, bodyY - 0.44f, side * 1.18f),
                            pt(0.02f, bodyY - 0.48f, side * 1.26f),
                            pt(-0.30f, bodyY - 0.40f, side * 1.12f),
                            pt(-0.52f, bodyY - 0.26f, side * 0.86f),
                        ),
                        0.22f, 0x3fa0a8, mirror = false, move = PartMove.FLAP, web = 0f,
                    )
                    details += Fan(
                        pt(-0.35f, bodyY - 0.28f, side * 0.26f),
                        listOf(
                            pt(-0.55f, bodyY - 0.62f, side * 0.74f),
                            pt(-0.82f, bodyY - 0.60f, side * 0.72f),
                            pt(-1.02f, bodyY - 0.46f, side * 0.56f),
                        ),
                        0.18f, 0xe2984c, mirror = false, move = PartMove.SWAY, web = 0f,
                    )
                }
                FormDesign(
                    name = "Unseen-MultiRaySwimmer-$seed",
                    story = "Underwater swimmer with paired pectoral, pelvic, dorsal, and caudal ray fins.",
                    kind = DesignKind.CREATURE,
                    viewDistance = 7f,
                    declaredLegs = 0,
                    skin = Skin(SkinPattern.SCALES, 0x266c7e, 0xe8b862, 0.05f),
                    parts = parts,
                    details = details,
                    world = WorldPlan(Mood.NOON, Ground.SAND, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.UNDERWATER),
                    life = LifePlan(material = SubjectMaterial.WATER, stature = 2.8f),
                )
            }

            UnseenArchetype.FOUR_WING_GLIDER -> {
                // Four-winged angled flyer: front pair is Fan-only (no leading Limb), rear pair is bare Limb-only (no Fan).
                val bodyY = rf(1.65f, 1.85f)
                val bodyR = rf(0.30f, 0.36f)
                parts += Limb(
                    floatArrayOf(
                        rotX(0.95f, 0f), bodyY + 0.10f, rotZ(0.95f, 0f), bodyR * 0.72f,
                        rotX(0.25f, 0f), bodyY, rotZ(0.25f, 0f), bodyR,
                        rotX(-0.55f, 0f), bodyY - 0.02f, rotZ(-0.55f, 0f), bodyR * 0.78f,
                        rotX(-1.35f, 0f), bodyY + 0.04f, rotZ(-1.35f, 0f), bodyR * 0.26f,
                    ),
                    0.20f, false,
                )
                val hx = rotX(1.28f, 0f); val hy = bodyY + 0.24f; val hz = rotZ(1.28f, 0f)
                parts += Ball(P3(hx, hy, hz), P3(0.26f, 0.22f, 0.22f), false, 0.10f, false)
                val eyeLook = P3(rotX(1f, 0f), 0f, rotZ(1f, 0f))
                for (es in floatArrayOf(-1f, 1f)) {
                    details += Eye(P3(hx + rotX(0.18f, es * 0.16f), hy + 0.05f, hz + rotZ(0.18f, es * 0.16f)), 0.04f, eyeLook, 0x1e1812, false)
                }
                for (side in floatArrayOf(-1f, 1f)) {
                    // Front pair: Fan-only feathered wings
                    details += Fan(
                        pt(0.42f, bodyY + 0.16f, side * 0.26f),
                        listOf(
                            pt(0.54f, bodyY + 1.06f, side * 1.72f),
                            pt(0.24f, bodyY + 0.96f, side * 1.82f),
                            pt(-0.08f, bodyY + 0.78f, side * 1.70f),
                            pt(-0.36f, bodyY + 0.56f, side * 1.44f),
                            pt(-0.56f, bodyY + 0.34f, side * 1.08f),
                        ),
                        0.26f, 0xc8743c, mirror = false, move = PartMove.FLAP, web = 0f,
                    )
                    // Rear pair: bare FLAP limbs (no Fan!)
                    parts += Limb(
                        floatArrayOf(
                            rotX(-0.42f, side * 0.24f), bodyY + 0.08f, rotZ(-0.42f, side * 0.24f), 0.11f,
                            rotX(-0.68f, side * 0.76f), bodyY + 0.34f, rotZ(-0.68f, side * 0.76f), 0.082f,
                            rotX(-0.98f, side * 1.24f), bodyY + 0.50f, rotZ(-0.98f, side * 1.24f), 0.042f,
                        ),
                        0.10f, false, PartMove.FLAP,
                    )
                }
                FormDesign(
                    name = "Unseen-FourWingGlider-$seed",
                    story = "Four-winged angled flyer mixing fan-only and limb-only wing pairs.",
                    kind = DesignKind.CREATURE,
                    viewDistance = 7.5f,
                    declaredLegs = 0,
                    skin = Skin(SkinPattern.FEATHERS, 0x346458, 0xe0b660, 0.04f),
                    parts = parts,
                    details = details,
                    world = WorldPlan(Mood.DAWN, Ground.CLOUD, Ridge.PEAKS, SkyLight.SUN, emptyList(), emptyList(), Setting.AIR),
                    life = LifePlan(material = SubjectMaterial.AIR, stature = 2.8f),
                )
            }
        }
    }

    internal fun sheetSubjects(): List<Pair<String, FormDesign>> = listOf(
        // 8 stored wing and fin drawings
        "winged" to renderer.loadDesign("src/test/resources/ai/answer-winged.json"),
        "swallow" to renderer.loadDesign("src/test/resources/ai/answer-bird.json"),
        "bird" to renderer.loadDesign("src/test/resources/form/design-bird.json"),
        "ostrich" to renderer.loadDesign("src/test/resources/motion/ostrich.json"),
        "brocade_carp" to renderer.loadDesign("src/test/resources/ai/answer-fish.json"),
        "carp" to renderer.loadDesign("src/test/resources/form/design-carp.json"),
        "kun_fish" to renderer.loadDesign("src/test/resources/form/design-fish.json"),
        "whale" to renderer.loadDesign("src/test/resources/form/design-whale.json"),
        // 4 unseen random-seed wing and fin drawings
        "unseen_bare_wings" to unseenWingedOrFinned(911L, UnseenArchetype.BARE_LIMB_FEATHER_WINGS),
        "unseen_membrane" to unseenWingedOrFinned(929L, UnseenArchetype.MEMBRANE_FLAP_WINGS),
        "unseen_ray_fins" to unseenWingedOrFinned(947L, UnseenArchetype.MULTI_RAY_SWIMMER),
        "unseen_four_wing" to unseenWingedOrFinned(971L, UnseenArchetype.FOUR_WING_GLIDER),
    )

    private fun partInQuestionFocus(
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

        var bestScore = -Float.MAX_VALUE
        var bestPt: FloatArray? = null

        // Prefer the primary near-side wing or fin fan centroid (between root and tips).
        for (dt in d.details) {
            if (dt !is Fan || dt.tips.isEmpty()) continue
            val sides = if (dt.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
            for (ms in sides) {
                var tx = 0f; var ty = 0f; var tz = 0f
                var maxSpan = 0f
                for (t in dt.tips) {
                    val dx = t.x - dt.root.x; val dy = t.y - dt.root.y; val dz = (t.z - dt.root.z) * ms
                    maxSpan = maxOf(maxSpan, sqrt(dx * dx + dy * dy + dz * dz))
                    tx += t.x; ty += t.y; tz += t.z * ms
                }
                tx /= dt.tips.size; ty /= dt.tips.size; tz /= dt.tips.size
                val mx = dt.root.x * 0.42f + tx * 0.58f
                val my = dt.root.y * 0.42f + ty * 0.58f
                val mz = dt.root.z * ms * 0.42f + tz * 0.58f
                val lat = (mx - cx) * sx + (mz - cz) * sz
                val score = maxSpan * 3.0f + (if (dt.mirror || abs(lat) > 0.35f) 1.5f else 0f) + lat * 0.9f + (if (dt.move == PartMove.FLAP) 2f else 0f)
                if (score > bestScore) {
                    bestScore = score
                    bestPt = floatArrayOf(mx, my, mz)
                }
            }
        }
        // Also check wing/flipper Limbs (for bare-limb wings/flippers like whale or unseen_bare_wings).
        for (p in d.parts) {
            if (p !is Limb || p.nodes.size < 8) continue
            if (p.move == PartMove.STEP) continue
            val lo = p.nodes.size - 4
            val r0 = p.nodes[3]
            if (r0 > 0.28f && !p.mirror) continue
            val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
            for (ms in sides) {
                val mx = (p.nodes[0] + p.nodes[lo]) * 0.5f
                val my = (p.nodes[1] + p.nodes[lo + 1]) * 0.5f
                val mz = (p.nodes[2] + p.nodes[lo + 2]) * ms * 0.5f
                val dx = p.nodes[lo] - p.nodes[0]; val dy = p.nodes[lo + 1] - p.nodes[1]; val dz = (p.nodes[lo + 2] - p.nodes[2]) * ms
                val span = sqrt(dx * dx + dy * dy + dz * dz)
                val lat = (mx - cx) * sx + (mz - cz) * sz
                val isWingOrFlip = p.move == PartMove.FLAP || (abs(lat) > 0.45f && my > minY + 0.35f)
                if (!isWingOrFlip) continue
                val score = span * 3.0f + lat * 1.1f + (if (p.move == PartMove.FLAP) 2.5f else 0f)
                if (score > bestScore) {
                    bestScore = score
                    bestPt = floatArrayOf(mx, my, mz)
                }
            }
        }
        return bestPt ?: floatArrayOf(cx, minY + h * 0.55f, cz)
    }

    private fun snapFourViews(d: FormDesign, tile: Int): Pair<List<ByteArray>, IntArray> {
        val built = FormEngine.build(d, 7L, PaintLimits.FORM)
        val world = PaintedWorld.of(built, d.skin, 7L)
        val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
        val skinTex = world.skinPicture?.let { renderer.skinTexLinear(it) }
        val fa = BodyFront.angle(d)
        val sc = renderer.worldScaleOf(d, batches)
        val focus = partInQuestionFocus(d, batches, fa)
        val fullFront34 = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 38f, 10f, null, null, tile, tile)
        val fullSide = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 90f, 8f, null, null, tile, tile)
        val close34 = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 38f, 12f, 0.7f, focus, tile, tile)
        val closeSide = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 90f, 10f, 0.7f, focus, tile, tile)
        val scTris = built.sculpture?.mesh?.triangleCount ?: 0
        val dtTris = built.details.sumOf { it.mesh.triangleCount }
        return listOf(fullFront34, fullSide, close34, closeSide) to intArrayOf(scTris, dtTris, scTris + dtTris)
    }

    @Test
    fun renderBeforeOrAfterSheets() {
        val beforeDir = File(System.getProperty("iw99c.before") ?: "/tmp/iw99c_before").takeIf { it.isDirectory }
        val afterDir = File(System.getProperty("iw99c.after") ?: "/tmp/iw99c_after").takeIf { it.isDirectory }
        val outDir = File(System.getProperty("iw99c.out") ?: "/tmp/iw99c_out").takeIf { it.isDirectory }
        if (beforeDir == null && afterDir == null) return

        val tile = 210
        val isAfter = afterDir != null
        val modeDir = afterDir ?: beforeDir!!
        val subjects = sheetSubjects()
        val triLog = StringBuilder()

        for ((name, d) in subjects) {
            val (views, tris) = snapFourViews(d, tile)
            val tags = listOf("f34", "fs", "c34", "cs")
            for (k in views.indices) {
                File(modeDir, "${name}_${tags[k]}.rgb").writeBytes(views[k])
                assertTrue(views[k].size == tile * tile * 3)
            }
            triLog.append("$name (${d.name}): sculpt=${tris[0]} detail=${tris[1]} total=${tris[2]}\n")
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
            writePairSheet("sheet_1_stored.png", subjects.take(6))
            writePairSheet("sheet_2_stored_and_unseen.png", subjects.drop(6))
        }
    }

    @Test
    fun bareFlapLimbsGrowLayeredFeathersAndFanOutWhenOpening() {
        for (seed in longArrayOf(911L, 937L, 953L, 983L)) {
            val d = unseenWingedOrFinned(seed, UnseenArchetype.BARE_LIMB_FEATHER_WINGS)
            val built = FormEngine.build(d, seed, PaintLimits.FORM)
            val scMesh = built.sculpture!!.mesh
            val detailTris = built.details.sumOf { it.mesh.triangleCount }
            assertTrue("seed $seed bare-limb wings generated layered feathers (detailTris=$detailTris)", detailTris >= 1200)
            val transGroup = built.details.firstOrNull { it.translucency != null }
            assertTrue("seed $seed bare-limb wings emit thin translucent backlit edge group", transGroup != null && transGroup.mesh.triangleCount >= 40)

            // Verify existing PartRig bones carry the feathers and fan them wider apart when opening vs folding.
            val fa = BodyFront.angle(d)
            val rig = PartRig.create(d, scMesh.bounds.minY, cos(fa), fa)!!
            val skinBind = rig.bindSmooth(scMesh.positions, indices = scMesh.indices)
            val opaqueFeathers = built.details.filter { !it.eyes && it.translucency == null }.maxBy { it.mesh.triangleCount }.mesh
            val featherBind = rig.bindDetailsByComponent(opaqueFeathers.positions, opaqueFeathers.indices, skinBind = skinBind)

            // Measure actual inter-feather angular/tip spread across left wing feathers when folded vs open.
            fun wingSpreadMetric(pos: FloatArray): Float {
                var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
                var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
                var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
                for (i in pos.indices step 3) {
                    if (pos[i] < minX) minX = pos[i]; if (pos[i] > maxX) maxX = pos[i]
                    if (pos[i + 1] < minY) minY = pos[i + 1]; if (pos[i + 1] > maxY) maxY = pos[i + 1]
                    if (pos[i + 2] < minZ) minZ = pos[i + 2]; if (pos[i + 2] > maxZ) maxZ = pos[i + 2]
                }
                return sqrt((maxX - minX) * (maxX - minX) + (maxZ - minZ) * (maxZ - minZ)) + (maxY - minY) * 0.35f
            }

            rig.poseAt(phase = 0.15f, active = true, open = -0.85f)
            skinBind.deform(rig.boneDq)
            featherBind.deform(rig.boneDq)
            val foldedSpan = wingSpreadMetric(featherBind.outPos)

            rig.poseAt(phase = 0.15f, active = true, open = 0.90f)
            skinBind.deform(rig.boneDq)
            featherBind.deform(rig.boneDq)
            val openSpan = wingSpreadMetric(featherBind.outPos)

            assertTrue("seed $seed feathers fan wider when open ($openSpan) than folded ($foldedSpan)", openSpan > foldedSpan + 0.08f)
            assertTrue("seed $seed feather deformation stays clean (badEdge=${featherBind.badEdgeShare()})", featherBind.badEdgeShare() <= 0.02f)
        }
    }

    @Test
    fun rayFinsAndMembraneWingsHaveTranslucentBacklitEdges() {
        val cases = listOf(
            "brocade_carp" to renderer.loadDesign("src/test/resources/ai/answer-fish.json"),
            "carp" to renderer.loadDesign("src/test/resources/form/design-carp.json"),
            "kun_fish" to renderer.loadDesign("src/test/resources/form/design-fish.json"),
            "unseen_mem_929" to unseenWingedOrFinned(929L, UnseenArchetype.MEMBRANE_FLAP_WINGS),
            "unseen_mem_941" to unseenWingedOrFinned(941L, UnseenArchetype.MEMBRANE_FLAP_WINGS),
            "unseen_fin_947" to unseenWingedOrFinned(947L, UnseenArchetype.MULTI_RAY_SWIMMER),
            "unseen_fin_967" to unseenWingedOrFinned(967L, UnseenArchetype.MULTI_RAY_SWIMMER),
        )
        for ((label, d) in cases) {
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val transGroup = built.details.firstOrNull { it.translucency != null }
            assertTrue("$label has translucent foil detail group", transGroup != null && transGroup.mesh.triangleCount >= 60)

            val world = PaintedWorld.of(built, d.skin, 7L)
            val transBatches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 && it.transparent }
            assertTrue("$label emits transparent sculpture foil batch", transBatches.isNotEmpty())
            var minA = 1f; var maxA = 0f
            var edgeLumaSum = 0f; var edgeCount = 0
            var rootLumaSum = 0f; var rootCount = 0
            for (b in transBatches) {
                val c = b.colors
                for (i in c.indices step 4) {
                    val a = c[i + 3]
                    val luma = 0.299f * c[i] + 0.587f * c[i + 1] + 0.114f * c[i + 2]
                    if (a < minA) minA = a
                    if (a > maxA) maxA = a
                    if (a < 0.52f) { edgeLumaSum += luma; edgeCount++ }
                    if (a > 0.72f) { rootLumaSum += luma; rootCount++ }
                }
            }
            assertTrue("$label thin trailing edge is translucent (minA=$minA, maxA=$maxA)", minA <= 0.50f && maxA >= minA + 0.22f)
            assertTrue("$label thin edge catches transmitted light (edgeLuma=${edgeLumaSum / maxOf(1, edgeCount)} vs rootLuma=${rootLumaSum / maxOf(1, rootCount)})",
                edgeCount > 10 && rootCount > 10 && (edgeLumaSum / edgeCount) > (rootLumaSum / rootCount) * 1.08f)
        }
    }

    @Test
    fun aquaticFlippersSculptIntoHydrofoilsWithThinTrailingEdges() {
        val whale = renderer.loadDesign("src/test/resources/form/design-whale.json")
        val mesh = FormEngine.build(whale, 7L, PaintLimits.FORM).sculpture!!.mesh
        val pos = mesh.positions
        // Locate the right pectoral flipper mid node dynamically (mirrored lateral limb with r0 ~ 0.24).
        val flipper = whale.parts.filterIsInstance<Limb>().first { it.mirror && it.nodes.size >= 12 && it.nodes[3] >= 0.20f }
        val mx = flipper.nodes[4]; val my = flipper.nodes[5]; val mz = flipper.nodes[6]; val mr = flipper.nodes[7]
        val fa = BodyFront.angle(whale); val fx = cos(fa); val fz = sin(fa)
        // Measure vertical thickness in the leading half (along front > 0) vs trailing half (along front < -0.35*mr).
        var leadMinY = Float.MAX_VALUE; var leadMaxY = -Float.MAX_VALUE
        var trailMinY = Float.MAX_VALUE; var trailMaxY = -Float.MAX_VALUE
        var leadHits = 0; var trailHits = 0
        for (i in pos.indices step 3) {
            val x = pos[i]; val y = pos[i + 1]; val z = pos[i + 2]
            if (abs(z - mz) > mr * 0.95f || abs(y - my) > mr * 2.0f) continue
            val alongFwd = (x - mx) * fx + (z - mz) * fz
            if (alongFwd in (mr * 0.15f)..(mr * 1.4f)) {
                if (y < leadMinY) leadMinY = y; if (y > leadMaxY) leadMaxY = y; leadHits++
            } else if (alongFwd in (-mr * 1.8f)..(-mr * 0.55f)) {
                if (y < trailMinY) trailMinY = y; if (y > trailMaxY) trailMaxY = y; trailHits++
            }
        }
        assertTrue("whale flipper leading ($leadHits) and trailing ($trailHits) slices resolved", leadHits >= 6 && trailHits >= 6)
        val leadThick = leadMaxY - leadMinY
        val trailThick = trailMaxY - trailMinY
        assertTrue("hydrofoil flipper thicker at leading arm ($leadThick) than trailing blade ($trailThick)", leadThick > trailThick * 1.15f)
    }

    @Test
    fun sweptBackMultiLayerWingsKeepOutwardSlenderFeathers() {
        // Build unseen swept-back multi-layer wings at rotated yaws (primary + shorter covert fan + leading wing limb).
        fun sweptMultiLayerFlyer(seed: Long, yawDeg: Float): FormDesign {
            val rng = Random(seed)
            val yaw = (yawDeg * PI / 180.0).toFloat()
            val cy = cos(yaw); val sy = sin(yaw)
            fun rotX(cx: Float, cz: Float) = cx * cy - cz * sy
            fun rotZ(cx: Float, cz: Float) = cx * sy + cz * cy
            fun pt(cx: Float, y: Float, cz: Float) = P3(rotX(cx, cz), y, rotZ(cx, cz))
            val bodyY = 1.35f + rng.nextFloat() * 0.2f
            val parts = ArrayList<Part>()
            val details = ArrayList<Detail>()
            parts += Limb(
                floatArrayOf(
                    rotX(-0.9f, 0f), bodyY + 0.12f, rotZ(-0.9f, 0f), 0.34f,
                    rotX(0.0f, 0f), bodyY, rotZ(0.0f, 0f), 0.42f,
                    rotX(0.85f, 0f), bodyY + 0.05f, rotZ(0.85f, 0f), 0.24f,
                ),
                0.22f, false,
            )
            parts += Ball(pt(-1.25f, bodyY + 0.45f, 0f), P3(0.30f, 0.28f, 0.24f), false, 0.12f, false)
            val eyeLook = P3(rotX(-1f, 0f), 0f, rotZ(-1f, 0f))
            for (es in floatArrayOf(-1f, 1f)) {
                details += Eye(pt(-1.38f, bodyY + 0.52f, es * 0.20f), 0.05f, eyeLook, 0x201810, false)
            }
            for (side in floatArrayOf(-1f, 1f)) {
                // Swept-back raised leading arm (+X is backward when head is at -X!).
                parts += Limb(
                    floatArrayOf(
                        rotX(-0.35f, side * 0.24f), bodyY + 0.12f, rotZ(-0.35f, side * 0.24f), 0.16f,
                        rotX(0.05f, side * 0.58f), bodyY + 0.72f, rotZ(0.05f, side * 0.58f), 0.11f,
                        rotX(0.55f, side * 0.96f), bodyY + 1.35f, rotZ(0.55f, side * 0.96f), 0.05f,
                    ),
                    0.12f, false, PartMove.FLAP,
                )
                // Primary swept-back fan (longer, outer tip is further backward in X than inner tip!).
                details += Fan(
                    pt(-0.30f, bodyY + 0.16f, side * 0.26f),
                    listOf(
                        pt(0.65f, bodyY + 1.48f, side * 1.04f),
                        pt(0.72f, bodyY + 1.12f, side * 1.06f),
                        pt(0.64f, bodyY + 0.72f, side * 0.96f),
                        pt(0.46f, bodyY + 0.38f, side * 0.76f),
                        pt(0.22f, bodyY + 0.12f, side * 0.52f),
                    ),
                    0.24f, 0x2a5c88, mirror = false, move = PartMove.FLAP, web = 0f,
                )
                // Shorter upper covert fan over the same leading arm.
                details += Fan(
                    pt(-0.34f, bodyY + 0.14f, side * 0.28f),
                    listOf(
                        pt(0.28f, bodyY + 1.02f, side * 0.84f),
                        pt(0.30f, bodyY + 0.72f, side * 0.82f),
                        pt(0.18f, bodyY + 0.44f, side * 0.68f),
                        pt(0.04f, bodyY + 0.22f, side * 0.50f),
                    ),
                    0.17f, 0xc86432, mirror = false, move = PartMove.FLAP, web = 0f,
                )
            }
            return FormDesign(
                name = "Unseen-SweptMultiLayer-$seed",
                story = "Swept-back multi-layer feathered flyer.",
                kind = DesignKind.CREATURE,
                viewDistance = 7f,
                declaredLegs = 0,
                skin = Skin(SkinPattern.FEATHERS, 0x2a5c88, 0xe0b44c, 0.04f),
                parts = parts,
                details = details,
                world = WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.AIR),
                life = LifePlan(material = SubjectMaterial.AIR, stature = 2.4f),
            )
        }

        val cases = listOf(
            "winged" to renderer.loadDesign("src/test/resources/ai/answer-winged.json"),
            "swallow" to renderer.loadDesign("src/test/resources/ai/answer-bird.json"),
            "swept_0" to sweptMultiLayerFlyer(101L, 0f),
            "swept_65" to sweptMultiLayerFlyer(107L, 65f),
            "swept_m130" to sweptMultiLayerFlyer(113L, -130f),
        )
        for ((label, d) in cases) {
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            // Decompose non-eye opaque detail meshes into connected components and check every feather-sized component.
            var checkedFeathers = 0
            var stubbyFeathers = 0
            for (g in built.details) {
                if (g.eyes || g.translucency != null) continue
                val pos = g.mesh.positions
                val idx = g.mesh.indices
                val vc = pos.size / 3
                val parent = IntArray(vc) { it }
                fun find(x: Int): Int {
                    var r = x; while (parent[r] != r) r = parent[r]
                    var c = x; while (c != r) { val n = parent[c]; parent[c] = r; c = n }
                    return r
                }
                fun union(a: Int, b: Int) { val ra = find(a); val rb = find(b); if (ra != rb) parent[ra] = rb }
                for (t in idx.indices step 3) {
                    union(idx[t], idx[t + 1]); union(idx[t + 1], idx[t + 2])
                }
                val comps = HashMap<Int, ArrayList<Int>>()
                for (v in 0 until vc) comps.getOrPut(find(v)) { ArrayList() }.add(v)
                for (verts in comps.values) {
                    // Single sculpted feathers have 20..36 vertices (4 vertices per ring * (steps+1), steps in 3..6).
                    if (verts.size !in 16..36) continue
                    // Measure actual 3D length (max pairwise distance) and cross-axis width perpendicular to length axis.
                    var bestD2 = 0f; var aIdx = verts[0]; var bIdx = verts[0]
                    for (i in verts.indices) {
                        val vi = verts[i] * 3
                        for (j in i + 1 until verts.size) {
                            val vj = verts[j] * 3
                            val dx = pos[vj] - pos[vi]; val dy = pos[vj + 1] - pos[vi + 1]; val dz = pos[vj + 2] - pos[vi + 2]
                            val d2 = dx * dx + dy * dy + dz * dz
                            if (d2 > bestD2) { bestD2 = d2; aIdx = verts[i]; bIdx = verts[j] }
                        }
                    }
                    val len = sqrt(bestD2)
                    if (len < 0.16f) continue
                    val ax = pos[aIdx * 3]; val ay = pos[aIdx * 3 + 1]; val az = pos[aIdx * 3 + 2]
                    val ux = (pos[bIdx * 3] - ax) / len; val uy = (pos[bIdx * 3 + 1] - ay) / len; val uz = (pos[bIdx * 3 + 2] - az) / len
                    // Find max perpendicular spread across the blade (vane width).
                    var maxPerp = 0f
                    for (i in verts.indices) {
                        val vi = verts[i] * 3
                        val rx = pos[vi] - ax; val ry = pos[vi + 1] - ay; val rz = pos[vi + 2] - az
                        val proj = rx * ux + ry * uy + rz * uz
                        val px = rx - proj * ux; val py = ry - proj * uy; val pz = rz - proj * uz
                        for (j in i + 1 until verts.size) {
                            val vj = verts[j] * 3
                            val rx2 = pos[vj] - ax; val ry2 = pos[vj + 1] - ay; val rz2 = pos[vj + 2] - az
                            val proj2 = rx2 * ux + ry2 * uy + rz2 * uz
                            val px2 = rx2 - proj2 * ux; val py2 = ry2 - proj2 * uy; val pz2 = rz2 - proj2 * uz
                            val w = sqrt((px2 - px) * (px2 - px) + (py2 - py) * (py2 - py) + (pz2 - pz) * (pz2 - pz))
                            if (w > maxPerp) maxPerp = w
                        }
                    }
                    checkedFeathers++
                    if (maxPerp > len * 0.48f) stubbyFeathers++
                }
            }
            assertTrue("$label checked feathers ($checkedFeathers) >= 8", checkedFeathers >= 8)
            assertTrue("$label has no stubby/squashed feathers (stubby=$stubbyFeathers / $checkedFeathers)", stubbyFeathers == 0)

            // Also verify every wing fan tip is closely reached by the detail geometry (catches reversed/inverted tip ordering).
            val wingFans = d.details.filterIsInstance<Fan>().filter { it.move == PartMove.FLAP || it.mirror }
            for (f in wingFans) {
                for (tip in f.tips) {
                    var bestDist = Float.MAX_VALUE
                    for (g in built.details) {
                        if (g.eyes || g.translucency != null) continue
                        val p = g.mesh.positions
                        for (i in p.indices step 3) {
                            val dx = p[i] - tip.x; val dy = p[i + 1] - tip.y; val dz = p[i + 2] - tip.z
                            val dd = sqrt(dx * dx + dy * dy + dz * dz)
                            if (dd < bestDist) bestDist = dd
                        }
                    }
                    assertTrue("$label wing fan tip $tip reached closely by feathers (bestDist=$bestDist)", bestDist <= 0.22f)
                }
            }
        }
    }

    @Test
    fun allStoredAndUnseenBeingsKeepTriangleParityAndHoldInPartRig() {
        val baselineMaxTotal = mapOf(
            "winged" to 38_000,
            "swallow" to 37_000,
            "bird" to 36_500,
            "ostrich" to 31_000,
            "brocade_carp" to 40_000,
            "carp" to 38_000,
            "kun_fish" to 37_000,
            "whale" to 35_000,
        )
        val subjects = sheetSubjects() + listOf(
            "rand_bare_953" to unseenWingedOrFinned(953L, UnseenArchetype.BARE_LIMB_FEATHER_WINGS),
            "rand_mem_977" to unseenWingedOrFinned(977L, UnseenArchetype.MEMBRANE_FLAP_WINGS),
            "rand_fin_991" to unseenWingedOrFinned(991L, UnseenArchetype.MULTI_RAY_SWIMMER),
            "rand_four_997" to unseenWingedOrFinned(997L, UnseenArchetype.FOUR_WING_GLIDER),
        )
        for ((name, d) in subjects) {
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val mesh = built.sculpture!!.mesh
            val detailTris = built.details.sumOf { it.mesh.triangleCount }
            val totalTris = mesh.triangleCount + detailTris
            assertTrue("$name within sculpture budget (${mesh.triangleCount})", mesh.triangleCount <= PaintLimits.FORM.sculptureTriangles)
            assertTrue("$name within detail budget ($detailTris)", detailTris <= PaintLimits.FORM.detailTriangles)
            baselineMaxTotal[name]?.let { cap ->
                assertTrue("$name total tris $totalTris stayed near baseline (<= $cap)", totalTris <= cap)
            }
            for (v in mesh.positions) assertTrue("$name finite sculpture vertex", v.isFinite())
            for (g in built.details) for (v in g.mesh.positions) assertTrue("$name finite detail vertex", v.isFinite())

            val fa = BodyFront.angle(d)
            val rig = PartRig.create(d, mesh.bounds.minY, cos(fa), fa)
            if (rig != null) {
                val skinBind = rig.bindSmooth(mesh.positions, indices = mesh.indices)
                val smoothDetails = built.details.filter { it.smoothSkin }.map { rig.bindSmooth(it.mesh.positions, indices = it.mesh.indices) }
                for (open in floatArrayOf(-0.6f, 0f, 0.85f)) {
                    for (phase in floatArrayOf(0f, 0.25f, 0.5f, 0.75f)) {
                        rig.poseAt(phase = phase, active = true, open = open)
                        skinBind.deform(rig.boneDq)
                        assertTrue("$name skin open=$open phase=$phase badEdge=${skinBind.badEdgeShare()}", skinBind.badEdgeShare() <= 0.02f)
                        for (sd in smoothDetails) {
                            sd.deform(rig.boneDq)
                            assertTrue("$name foil open=$open phase=$phase badEdge=${sd.badEdgeShare()}", sd.badEdgeShare() <= 0.02f)
                        }
                    }
                }
            }
        }
    }
}
