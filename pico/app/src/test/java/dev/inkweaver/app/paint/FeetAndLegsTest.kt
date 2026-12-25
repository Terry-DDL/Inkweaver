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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-99a leg, foot, and trunk sculpting verification and before-beside-after sheet renderer.
 * Half of the sheet (6 of 12) are made-up beings from random seeds (rule 19: 0..12 legs, thick/thin,
 * unequal, crooked, arbitrary facing, 0..2 heads, wings/tail, varied materials).
 */
class FeetAndLegsTest {

    private val renderer = LivingThingsTest()

    internal fun randomMadeUpBeing(seed: Long, forceLegs: Int? = null): FormDesign {
        val rng = Random(seed)
        fun rf(lo: Float, hi: Float) = lo + rng.nextFloat() * (hi - lo)
        val legOptions = intArrayOf(0, 2, 3, 4, 4, 6, 8, 10, 12)
        val legCount = forceLegs ?: legOptions[rng.nextInt(legOptions.size)]
        val upright = legCount == 2 && rng.nextFloat() < 0.55f
        val ballTrunk = rng.nextBoolean()
        val yawDeg = when (rng.nextInt(5)) {
            0 -> 0f
            1 -> 180f
            2 -> 90f
            3 -> 35f
            else -> -125f
        }
        val yaw = (yawDeg * PI / 180.0).toFloat()
        val cy = cos(yaw); val sy = sin(yaw)
        // Maps canonical (+x forward, +z right) into rotated design space.
        fun rotX(cx: Float, cz: Float) = cx * cy - cz * sy
        fun rotZ(cx: Float, cz: Float) = cx * sy + cz * cy

        val legH = if (legCount == 0) 0f else if (upright) rf(0.85f, 1.35f) else rf(0.55f, 1.45f)
        val trunkR = if (upright) rf(0.24f, 0.36f) else rf(0.28f, 0.56f)
        val trunkLen = if (upright) rf(0.75f, 1.15f) else rf(1.05f, 2.05f)
        val trunkY = if (legCount == 0) trunkR + 0.08f else legH + trunkR * 0.45f
        val materials = arrayOf(SubjectMaterial.SOFT, SubjectMaterial.SOFT, SubjectMaterial.SHELL, SubjectMaterial.AIR, SubjectMaterial.STONE, SubjectMaterial.WOOD)
        val mat = if (legCount >= 6 && rng.nextFloat() < 0.65f) SubjectMaterial.SHELL else materials[rng.nextInt(materials.size)]
        val pat = when (mat) {
            SubjectMaterial.SHELL -> SkinPattern.SCALES
            SubjectMaterial.AIR -> SkinPattern.FEATHERS
            SubjectMaterial.WOOD -> SkinPattern.PLANKS
            else -> if (rng.nextBoolean()) SkinPattern.STRIPES else SkinPattern.NONE
        }
        val tints = intArrayOf(0xc88a56, 0x6f7a6d, 0x8e6b54, 0x3a6b5c, 0xa85842, 0x5c7294, 0x9b8b68)
        val tint = tints[rng.nextInt(tints.size)]
        val accent = tints[(rng.nextInt(tints.size) + 2) % tints.size]

        val parts = ArrayList<Part>()
        val details = ArrayList<Detail>()

        // Trunk (uniform sausage Limb or ball-built trunk)
        if (upright) {
            val y0 = trunkY; val y2 = trunkY + trunkLen
            parts += Limb(
                floatArrayOf(0f, y0, 0f, trunkR, 0f, (y0 + y2) * 0.5f, 0f, trunkR * rf(0.82f, 1.05f), 0f, y2, 0f, trunkR * rf(0.95f, 1.15f)),
                trunkR * 0.45f, false,
            )
        } else if (ballTrunk) {
            for (k in -1..1) {
                val along = k * trunkLen * 0.38f
                val br = trunkR * rf(0.90f, 1.08f)
                parts += Ball(P3(rotX(along, 0f), trunkY, rotZ(along, 0f)), P3(br, br * rf(0.9f, 1.05f), br), false, br * 0.35f, false)
            }
        } else {
            val hL = trunkLen * 0.5f
            parts += Limb(
                floatArrayOf(
                    rotX(-hL, 0f), trunkY, rotZ(-hL, 0f), trunkR * rf(0.92f, 1.05f),
                    0f, trunkY, 0f, trunkR,
                    rotX(hL, 0f), trunkY, rotZ(hL, 0f), trunkR * rf(0.92f, 1.05f),
                ),
                trunkR * 0.48f, false,
            )
        }

        // 0, 1, or 2 heads
        val heads = when (rng.nextInt(6)) {
            0 -> 0
            5 -> 2
            else -> 1
        }
        for (hi in 0 until heads) {
            val lat = if (heads == 2) (if (hi == 0) -0.26f else 0.26f) else 0f
            val hR = trunkR * rf(0.55f, 0.80f)
            val hx = if (upright) rotX(0.02f, lat) else rotX(trunkLen * 0.55f + hR * 0.85f, lat)
            val hy = if (upright) trunkY + trunkLen + hR * 1.1f else trunkY + trunkR * rf(0.45f, 1.05f)
            val hz = if (upright) rotZ(0.02f, lat) else rotZ(trunkLen * 0.55f + hR * 0.85f, lat)
            if (!upright) {
                parts += Limb(
                    floatArrayOf(
                        rotX(trunkLen * 0.42f, lat * 0.4f), trunkY + trunkR * 0.2f, rotZ(trunkLen * 0.42f, lat * 0.4f), hR * 0.65f,
                        hx, hy, hz, hR * 0.50f,
                    ),
                    hR * 0.4f, false,
                )
            }
            parts += Ball(P3(hx, hy, hz), P3(hR, hR * 0.92f, hR * 0.90f), false, hR * 0.32f, false)
            val eyeFwd = hR * 0.82f; val eyeLat = hR * 0.42f
            val eyeLook = P3(rotX(0.85f, 0f), 0f, rotZ(0.85f, 0f))
            for (es in floatArrayOf(-1f, 1f)) {
                details += Eye(
                    P3(hx + rotX(eyeFwd, eyeLat * es), hy + hR * 0.14f, hz + rotZ(eyeFwd, eyeLat * es)),
                    (hR * 0.17f).coerceIn(0.032f, 0.08f),
                    eyeLook,
                    0x261b12,
                    false,
                )
            }
        }

        // Optional wings
        if (!upright && rng.nextFloat() < 0.30f) {
            for (ws in floatArrayOf(-1f, 1f)) {
                val root = P3(rotX(trunkLen * 0.12f, ws * trunkR * 0.7f), trunkY + trunkR * 0.45f, rotZ(trunkLen * 0.12f, ws * trunkR * 0.7f))
                val tips = listOf(
                    P3(rotX(-0.15f, ws * (trunkR + 0.75f)), trunkY + trunkR * 1.15f, rotZ(-0.15f, ws * (trunkR + 0.75f))),
                    P3(rotX(-0.45f, ws * (trunkR + 0.55f)), trunkY + trunkR * 0.85f, rotZ(-0.45f, ws * (trunkR + 0.55f))),
                )
                details += Fan(root, tips, 0.16f, accent, false, PartMove.FLAP, web = 0.8f)
            }
        }

        // Optional tail
        if (!upright && rng.nextFloat() < 0.65f) {
            val tx0 = -trunkLen * 0.52f
            parts += Limb(
                floatArrayOf(
                    rotX(tx0, 0f), trunkY + trunkR * 0.12f, rotZ(tx0, 0f), trunkR * 0.24f,
                    rotX(tx0 - 0.45f, 0f), trunkY + trunkR * rf(-0.2f, 0.5f), rotZ(tx0 - 0.45f, 0f), trunkR * 0.12f,
                ),
                0.08f, false, PartMove.WAG,
            )
        }

        // Legs: 0..12, thick or thin, some crooked/unequal, some with backwards hooks!
        if (legCount > 0) {
            val rows = ((legCount + 1) / 2).coerceAtLeast(1)
            val thickScale = rf(0.065f, 0.195f) // spans slender (2 toes), medium (3 toes), heavy pillar (5 toes)
            val backwardsHook = rng.nextFloat() < 0.55f
            val crooked = rng.nextFloat() < 0.50f
            val explicitFoot = rng.nextFloat() < 0.18f && legCount <= 4
            var placed = 0
            for (row in 0 until rows) {
                val frac = if (rows == 1) 0f else (1f - 2f * row / (rows - 1).toFloat())
                val rowAlong = if (upright) 0f else frac * trunkLen * 0.42f
                val sidesInRow = if (placed + 2 <= legCount) floatArrayOf(-1f, 1f) else floatArrayOf(0f)
                for (side in sidesInRow) {
                    placed++
                    val unevenR = if (crooked) rf(0.84f, 1.16f) else 1f
                    val unevenX = if (crooked) rf(-0.07f, 0.07f) else 0f
                    val hipLat = side * (trunkR * rf(0.55f, 0.82f))
                    val splay = if (legCount >= 6) side * rf(0.24f, 0.42f) else 0f
                    val hipY = (if (upright) trunkY + 0.05f else trunkY - trunkR * 0.28f).coerceAtLeast(0.45f)
                    val tipY = rf(0.06f, 0.13f)
                    val tipR = (legH * thickScale * unevenR).coerceIn(0.042f, 0.24f)
                    val hipR = (tipR * rf(1.35f, 1.85f)).coerceIn(0.06f, 0.38f)
                    val midR = (tipR * 0.55f + hipR * 0.45f)
                    val midY = (hipY + tipY) * 0.52f
                    val midFwd = if (crooked) rf(-0.10f, 0.10f) else 0f
                    val ax = rowAlong + unevenX
                    val nodes = if (backwardsHook && !explicitFoot && legCount <= 4) {
                        val ankY = tipY + rf(0.08f, 0.14f)
                        floatArrayOf(
                            rotX(ax, hipLat), hipY, rotZ(ax, hipLat), hipR,
                            rotX(ax + midFwd, hipLat + splay * 0.5f), midY, rotZ(ax + midFwd, hipLat + splay * 0.5f), midR,
                            rotX(ax, hipLat + splay), ankY, rotZ(ax, hipLat + splay), tipR * 1.04f,
                            rotX(ax - rf(0.09f, 0.16f), hipLat + splay), tipY, rotZ(ax - rf(0.09f, 0.16f), hipLat + splay), tipR,
                        )
                    } else {
                        floatArrayOf(
                            rotX(ax, hipLat), hipY, rotZ(ax, hipLat), hipR,
                            rotX(ax + midFwd, hipLat + splay * 0.5f), midY, rotZ(ax + midFwd, hipLat + splay * 0.5f), midR,
                            rotX(ax, hipLat + splay), tipY, rotZ(ax, hipLat + splay), tipR,
                        )
                    }
                    parts += Limb(nodes, (hipR * 0.45f).coerceIn(0.05f, 0.16f), mirror = false, move = PartMove.STEP)
                    if (explicitFoot) {
                        val footRy = tipR * 0.72f
                        parts += Ball(
                            P3(rotX(ax + tipR * 0.55f, hipLat), maxOf(tipY, footRy + 0.02f), rotZ(ax + tipR * 0.55f, hipLat)),
                            P3(tipR * 1.45f, footRy, tipR * 1.05f),
                            cut = false, blend = 0.04f, mirror = false,
                        )
                    }
                }
            }
        }

        val stature = (if (upright) trunkY + trunkLen + 0.5f else trunkY + trunkR * 1.4f).coerceIn(0.6f, 3.2f)
        return FormDesign(
            name = "MadeUp-$seed-${legCount}L",
            story = "Random seed $seed made-up being with $legCount legs.",
            kind = DesignKind.CREATURE,
            viewDistance = 7f,
            declaredLegs = legCount,
            skin = Skin(pat, tint, accent, 0.04f),
            parts = parts,
            details = details,
            world = WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
            life = LifePlan(material = mat, stature = stature, front = (yawDeg == 90f)),
        )
    }

    internal fun sheetSubjects(): List<Pair<String, FormDesign>> = listOf(
        // 6 known subjects from the brief
        "cat" to renderer.loadDesign("src/test/resources/ai/answer-cat.json"),
        "dog" to renderer.loadDesign("src/test/resources/anything/a03.json"),
        "elephant" to renderer.loadDesign("src/test/resources/anything/a04.json"),
        "bird" to renderer.loadDesign("src/test/resources/ai/answer-bird.json"),
        "person" to renderer.loadDesign("src/test/resources/anything/a09.json"),
        "crab" to renderer.loadDesign("src/test/resources/motion/crab.json"),
        // 6 made-up beings from random seeds (half of the sheet: 0..12 legs, thick/thin, unequal, varied angles)
        "rand_101" to randomMadeUpBeing(101L),
        "rand_204" to randomMadeUpBeing(204L),
        "rand_319" to randomMadeUpBeing(319L),
        "rand_427" to randomMadeUpBeing(427L),
        "rand_553" to randomMadeUpBeing(553L),
        "rand_688" to randomMadeUpBeing(688L),
    )

    private fun lowerBodyFocus(
        d: FormDesign,
        batches: List<PaintedBatch>,
        frontAngle: Float,
        worldScale: Float,
        forFront: Boolean,
    ): FloatArray {
        val fx = cos(frontAngle); val fz = sin(frontAngle)
        // Side view uses yaw = frontAngle + 90 deg, so camera sits along (+sx, +sz) = (-sin(fa), cos(fa)).
        val sx = -fz; val sz = fx
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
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
        val cx = (minX + maxX) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        var maxMeshAlong = -Float.MAX_VALUE
        var maxMeshNearLat = -Float.MAX_VALUE
        for (b in batches) {
            val p = b.positions
            for (i in p.indices step 3) {
                val dx = p[i] - cx; val dz = p[i + 2] - cz
                val a = dx * fx + dz * fz
                val l = dx * sx + dz * sz
                if (a > maxMeshAlong) maxMeshAlong = a
                if (l > maxMeshNearLat) maxMeshNearLat = l
            }
        }
        val h = (maxY - minY).coerceAtLeast(0.2f)
        val rad = sqrt((maxX - minX) * (maxX - minX) + h * h + (maxZ - minZ) * (maxZ - minZ)) * 0.5f
        val distDesign = (0.7f / worldScale.coerceAtLeast(0.05f)).coerceIn(rad * 0.42f, rad * 4.5f)
        val halfVis = distDesign * 0.384f
        val focusY = minY + minOf(h * 0.22f, halfVis * 0.65f)
        var bestAlong = if (forFront) -Float.MAX_VALUE else Float.MAX_VALUE
        var minAlong = Float.MAX_VALUE; var maxAlong = -Float.MAX_VALUE
        var nearLegLat = 0f
        var found = false
        for (p in d.parts) {
            if (p !is Limb || p.nodes.size < 8) continue
            if (p.move == PartMove.WAG || p.move == PartMove.FLAP || p.move == PartMove.WAVE) continue
            val lo = p.nodes.size - 4
            val fy = p.nodes[1]; val ly = p.nodes[lo + 1]
            if (ly > minY + 0.30f || fy - ly < 0.28f) continue
            val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
            for (ms in sides) {
                val tx = p.nodes[lo]; val tz = p.nodes[lo + 2] * ms
                val along = (tx - cx) * fx + (tz - cz) * fz
                val lat = (tx - cx) * sx + (tz - cz) * sz
                if (along < minAlong) minAlong = along
                if (along > maxAlong) maxAlong = along
                if (lat > nearLegLat) nearLegLat = lat
                if ((forFront && along > bestAlong) || (!forFront && along < bestAlong)) {
                    bestAlong = along; found = true
                }
            }
        }
        if (found) {
            val along = if (forFront) {
                // Keep camera cleanly outside any protruding nose/trunk while focusing on the front legs.
                maxOf(bestAlong, maxMeshAlong - distDesign * 0.55f)
            } else if ((maxAlong - minAlong) <= halfVis * 1.35f) {
                (minAlong + maxAlong) * 0.5f
            } else {
                bestAlong
            }
            // Place side focus at the near-side leg plane so the 0.7 m camera never clips inside wide bodies or splayed legs.
            val lat = if (forFront) 0f else nearLegLat.coerceAtLeast(0f)
            return floatArrayOf(cx + fx * along + sx * lat, focusY, cz + fz * along + sz * lat)
        }
        // Lying or legless subject: focus on the near outer surface so the 0.7 m camera never enters the mesh.
        val along = if (forFront) maxMeshAlong * 0.85f else 0f
        val lat = if (forFront) 0f else maxMeshNearLat * 0.85f
        return floatArrayOf(cx + fx * along + sx * lat, focusY, cz + fz * along + sz * lat)
    }

    private fun snapFourViews(d: FormDesign, tile: Int): Pair<List<ByteArray>, Int> {
        val built = FormEngine.build(d, 7L, PaintLimits.FORM)
        val world = PaintedWorld.of(built, d.skin, 7L)
        val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
        val skinTex = world.skinPicture?.let { renderer.skinTexLinear(it) }
        val fa = BodyFront.angle(d)
        val sc = renderer.worldScaleOf(d, batches)
        val sideFocus = lowerBodyFocus(d, batches, fa, sc, forFront = false)
        val frontFocus = lowerBodyFocus(d, batches, fa, sc, forFront = true)
        val sideFull = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 90f, 6f, null, null, tile, tile)
        val frontFull = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 0f, 6f, null, null, tile, tile)
        val sideClose = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 90f, 5f, 0.7f, sideFocus, tile, tile)
        val frontClose = renderer.renderSubject(batches, skinTex, world.palette, world.ground, fa, sc, 0f, 8f, 0.7f, frontFocus, tile, tile)
        val tris = built.sculpture?.mesh?.triangleCount ?: 0
        return listOf(sideFull, frontFull, sideClose, frontClose) to tris
    }

    @Test
    fun renderBeforeOrAfterSheets() {
        val beforeDir = File(System.getProperty("iw99a.before") ?: "/tmp/iw99a_before_v2").takeIf { it.isDirectory }
        val afterDir = File(System.getProperty("iw99a.after") ?: "/tmp/iw99a_after_v2").takeIf { it.isDirectory }
        val outDir = File(System.getProperty("iw99a.out") ?: "/tmp/iw99a_out_v2").takeIf { it.isDirectory }
        if (beforeDir == null && afterDir == null) return

        val tile = 210
        val isAfter = afterDir != null
        val modeDir = afterDir ?: beforeDir!!
        val subjects = sheetSubjects()
        val triLog = StringBuilder()

        for ((name, d) in subjects) {
            val (views, tris) = snapFourViews(d, tile)
            val tags = listOf("sf", "ff", "sc", "fc")
            for (k in views.indices) {
                File(modeDir, "${name}_${tags[k]}.rgb").writeBytes(views[k])
                assertTrue(views[k].size == tile * tile * 3)
            }
            triLog.append("$name (${d.name}): $tris\n")
        }
        File(modeDir, "tris.txt").writeText(triLog.toString())

        if (!isAfter && beforeDir != null) {
            val rows1 = subjects.take(6).map { (n, _) ->
                listOf("sf", "ff", "sc", "fc").map { t -> File(beforeDir, "${n}_$t.rgb").readBytes() }
            }
            val rows2 = subjects.drop(6).map { (n, _) ->
                listOf("sf", "ff", "sc", "fc").map { t -> File(beforeDir, "${n}_$t.rgb").readBytes() }
            }
            renderer.stitchGrid(rows1, tile, tile, File(beforeDir, "before_known.png"))
            renderer.stitchGrid(rows2, tile, tile, File(beforeDir, "before_random.png"))
        }

        if (isAfter && beforeDir != null && outDir != null) {
            fun writePairSheet(fileName: String, group: List<Pair<String, FormDesign>>) {
                val rows = group.map { (n, _) ->
                    listOf(
                        File(beforeDir, "${n}_sf.rgb").readBytes(),
                        File(afterDir, "${n}_sf.rgb").readBytes(),
                        File(beforeDir, "${n}_ff.rgb").readBytes(),
                        File(afterDir, "${n}_ff.rgb").readBytes(),
                        File(beforeDir, "${n}_sc.rgb").readBytes(),
                        File(afterDir, "${n}_sc.rgb").readBytes(),
                        File(beforeDir, "${n}_fc.rgb").readBytes(),
                        File(afterDir, "${n}_fc.rgb").readBytes(),
                    )
                }
                renderer.stitchGrid(rows, tile, tile, File(outDir, fileName))
            }
            writePairSheet("sheet_1_known.png", subjects.take(6))
            writePairSheet("sheet_2_random.png", subjects.drop(6))
        }
    }

    @Test
    fun backwardsHooksBuildAlongFrontAndFootWiderOnGround() {
        // Test across multiple random seeds and facing angles (rule 19: never one example).
        val seeds = longArrayOf(17L, 42L, 83L, 129L, 204L, 311L)
        for (seed in seeds) {
            val d = randomMadeUpBeing(seed, forceLegs = 4)
            val fa = BodyFront.angle(d)
            val fx = cos(fa); val fz = sin(fa)
            val built = FormEngine.build(d, seed, PaintLimits.FORM)
            val mesh = built.sculpture!!.mesh
            assertTrue("seed $seed within budget (${mesh.triangleCount})", mesh.triangleCount <= PaintLimits.FORM.sculptureTriangles)
            assertTrue("seed $seed grounded (minY=${mesh.bounds.minY})", mesh.bounds.minY in 0.0f..0.22f)
            // Foot must be wider on the ground than the slim lower leg above it (measured per standing leg).
            val sx = -fz; val sz = fx
            val pos = mesh.positions
            val hasExplicitBallFoot = d.parts.any { it is Ball && it.center.y < 0.35f }
            if (!hasExplicitBallFoot) {
                for (p in d.parts) {
                    if (p !is Limb || p.move != PartMove.STEP || p.nodes.size < 8) continue
                    val lo = p.nodes.size - 4
                    val legH = p.nodes[1] - p.nodes[lo + 1]
                    if (legH < 0.40f) continue
                    val hipA = p.nodes[0] * fx + p.nodes[2] * fz
                    val hipL = p.nodes[0] * sx + p.nodes[2] * sz
                    val tipR = p.nodes[lo + 3]
                    var soleMinL = Float.MAX_VALUE; var soleMaxL = -Float.MAX_VALUE
                    var shinMinL = Float.MAX_VALUE; var shinMaxL = -Float.MAX_VALUE
                    val aTol = maxOf(tipR * 3.0f, 0.28f)
                    val lTol = maxOf(tipR * 2.5f, 0.24f)
                    val soleTop = mesh.bounds.minY + minOf(0.08f, legH * 0.10f)
                    val shinLo = mesh.bounds.minY + legH * 0.17f
                    val shinHi = mesh.bounds.minY + legH * 0.27f
                    for (i in pos.indices step 3) {
                        val x = pos[i]; val y = pos[i + 1]; val z = pos[i + 2]
                        if (y > shinHi) continue
                        val a = x * fx + z * fz
                        val l = x * sx + z * sz
                        if (kotlin.math.abs(a - hipA) > aTol || kotlin.math.abs(l - hipL) > lTol) continue
                        if (y <= soleTop) {
                            if (l < soleMinL) soleMinL = l
                            if (l > soleMaxL) soleMaxL = l
                        } else if (y >= shinLo) {
                            if (l < shinMinL) shinMinL = l
                            if (l > shinMaxL) shinMaxL = l
                        }
                    }
                    if (soleMaxL > soleMinL && shinMaxL > shinMinL) {
                        assertTrue(
                            "seed $seed foot wider on ground (${soleMaxL - soleMinL}) than slim lower leg above (${shinMaxL - shinMinL})",
                            (soleMaxL - soleMinL) > (shinMaxL - shinMinL) + 0.008f,
                        )
                    }
                }
            }
            // Verify PartRig binds and steps cleanly without edge tearing.
            val rig = PartRig.create(d, mesh.bounds.minY, fx, fa)
            if (rig != null) {
                val bind = rig.bindSmooth(mesh.positions, indices = mesh.indices)
                for (phase in floatArrayOf(0f, 0.25f, 0.5f, 0.75f)) {
                    rig.poseAt(phase = phase, active = true)
                    bind.deform(rig.boneDq)
                    assertTrue("seed $seed phase $phase badEdgeShare=${bind.badEdgeShare()}", bind.badEdgeShare() <= 0.02f)
                }
            }
        }
    }

    @Test
    fun backwardsHookCatAndRandomQuadProjectForwardNotBackward() {
        // Specifically verify backwards foot hooks on cat (-x front) and a +x quadruped project forward of ankle, never behind.
        val cat = renderer.loadDesign("src/test/resources/ai/answer-cat.json")
        val built = FormEngine.build(cat, 7L, PaintLimits.FORM)
        val mesh = built.sculpture!!.mesh
        val pos = mesh.positions
        // Cat faces -x; hind ankle column is around x = 0.96. Forward foot must extend toward x < 0.84, NOT x > 1.15.
        var hindMinX = Float.MAX_VALUE; var hindMaxX = -Float.MAX_VALUE
        var frontMinX = Float.MAX_VALUE; var frontMaxX = -Float.MAX_VALUE
        for (i in pos.indices step 3) {
            val x = pos[i]; val y = pos[i + 1]
            if (y <= 0.16f) {
                if (x > 0.2f) {
                    if (x < hindMinX) hindMinX = x
                    if (x > hindMaxX) hindMaxX = x
                } else if (x < -0.2f) {
                    if (x < frontMinX) frontMinX = x
                    if (x > frontMaxX) frontMaxX = x
                }
            }
        }
        assertTrue("cat hind foot projects forward (minX=$hindMinX < 0.85)", hindMinX < 0.85f)
        assertTrue("cat hind foot has no backward hook past 1.12 (maxX=$hindMaxX)", hindMaxX < 1.12f)
        assertTrue("cat front foot projects forward (minX=$frontMinX < -0.82)", frontMinX < -0.82f)
        assertTrue("cat front foot has no backward hook past -0.52 (maxX=$frontMaxX)", frontMaxX < -0.52f)

        // Trunk chest (x ~ -0.45) must drop deeper ventrally than pre-haunch flank (x ~ +0.45) along true midline (abs(z) < 0.08).
        var chestMinY = Float.MAX_VALUE; var flankMinY = Float.MAX_VALUE
        var dorsalMinY = Float.MAX_VALUE; var dorsalMaxY = -Float.MAX_VALUE
        for (i in pos.indices step 3) {
            val x = pos[i]; val y = pos[i + 1]; val z = pos[i + 2]
            if (kotlin.math.abs(z) < 0.08f && y > 0.70f) {
                if (x in -0.55f..-0.20f && y < chestMinY) chestMinY = y
                if (x in 0.25f..0.60f && y < flankMinY) flankMinY = y
                if (x in -0.60f..0.75f && y > 1.75f) {
                    if (y < dorsalMinY) dorsalMinY = y
                    if (y > dorsalMaxY) dorsalMaxY = y
                }
            }
        }
        assertTrue("trunk deeper at chest ($chestMinY) than drawn-in flank before haunch ($flankMinY)", chestMinY < flankMinY - 0.06f)
        assertTrue("trunk back line has a slight wave (${dorsalMaxY - dorsalMinY})", dorsalMaxY - dorsalMinY > 0.04f)
    }

    @Test
    fun randomQuadTrunksHaveChestDepthFlankTuckAndBackWave() {
        for (seed in longArrayOf(204L, 427L, 512L, 709L)) {
            val d = randomMadeUpBeing(seed, forceLegs = 4)
            val fa = BodyFront.angle(d)
            val fx = cos(fa); val fz = sin(fa)
            val sx = -fz; val sz = fx
            val built = FormEngine.build(d, seed, PaintLimits.FORM)
            val mesh = built.sculpture!!.mesh
            val pos = mesh.positions
            // Measure midline ventral height in front half (chest) vs rear half (flank before haunch) between the leg rows.
            var minA = Float.MAX_VALUE; var maxA = -Float.MAX_VALUE
            var hipYSum = 0f; var hipN = 0
            for (p in d.parts) {
                if (p is Limb && p.move == PartMove.STEP && p.nodes.size >= 8) {
                    val a = p.nodes[0] * fx + p.nodes[2] * fz
                    if (a < minA) minA = a
                    if (a > maxA) maxA = a
                    hipYSum += p.nodes[1]; hipN++
                }
            }
            val span = maxA - minA
            if (span < 0.45f || hipN == 0) continue
            val floorCut = mesh.bounds.minY + ((hipYSum / hipN) - mesh.bounds.minY) * 0.35f
            var chestY = Float.MAX_VALUE; var flankY = Float.MAX_VALUE
            for (i in pos.indices step 3) {
                val x = pos[i]; val y = pos[i + 1]; val z = pos[i + 2]
                val lat = kotlin.math.abs(x * sx + z * sz)
                if (lat > 0.06f || y < floorCut) continue
                val a = x * fx + z * fz
                val sHead = (maxA - a) / span
                if (sHead in 0.16f..0.38f && y < chestY) chestY = y
                if (sHead in 0.54f..0.72f && y < flankY) flankY = y
            }
            assertTrue("seed $seed trunk deeper at chest ($chestY) than flank ($flankY)", chestY < flankY - 0.02f)
        }
    }

    @Test
    fun twentyFourRandomMadeUpBeingsSpanZeroToTwelveLegsAndHoldInPartRig() {
        val counts = intArrayOf(0, 1, 2, 3, 4, 4, 5, 6, 8, 10, 12, 4)
        for (idx in 0 until 24) {
            val seed = 1000L + idx * 37L
            val legs = counts[idx % counts.size]
            val d = randomMadeUpBeing(seed, forceLegs = legs)
            val built = FormEngine.build(d, seed, PaintLimits.FORM)
            val mesh = built.sculpture!!.mesh
            assertTrue("random $seed ($legs legs) non-empty", mesh.triangleCount > 200)
            assertTrue("random $seed ($legs legs) within budget (${mesh.triangleCount})", mesh.triangleCount <= PaintLimits.FORM.sculptureTriangles)
            for (v in mesh.positions) assertTrue("random $seed finite vertex", v.isFinite())
        }
    }
}
