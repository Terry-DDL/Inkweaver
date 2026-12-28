package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Curl
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.DetailBuilder
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Orb
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Sculptor
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldPlan
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-65 Points 5, 2, and 4 verification:
 * - Point 5: outlines thicken below and in shade, thin/break in light, and suppress at joints/detail junctions.
 * - Point 2: finer clay and 32-part anatomical budget build cleanly within PaintLimits.
 * - Point 4: face/skin sticker curls and orbs are omitted while structural pearls/noses stay and flank curls hug the surface.
 */
class FineFormTest {
    private fun loadAi(name: String) =
        (DesignParser.parse(File("src/test/resources/ai/answer-$name.json").readText()) as DesignResult.Success).design

    @Test
    fun outlineThickensBelowAndInShadeAndBreaksInLightAndAtJoints() {
        val parts = listOf(
            Ball(P3(0f, 1.2f, 0f), P3(0.6f, 0.55f, 0.5f), false, 0.1f, false),
            Limb(floatArrayOf(0.35f, 1.15f, 0.3f, 0.22f, 0.75f, 0.65f, 0.45f, 0.14f, 0.85f, 0.10f, 0.45f, 0.08f), 0.10f, true),
        )
        val sc = Sculptor.build(parts, 0x884433, PaintLimits.FORM)!!
        val mesh = sc.mesh
        val viewer = floatArrayOf(0f, 1.6f, 7f)
        val c = Contours.of(mesh.positions, mesh.normals, mesh.indices, viewer, width = 1f, field = sc.field, isDetail = false)

        // Compare extrusion along normal in the shaded bottom vs lit top and concave joint crevices.
        val weldPos = c.positions
        var shadeSum = 0.0; var shadeN = 0
        var litTopSum = 0.0; var litTopN = 0
        var brokenCount = 0
        // Map original vertices to nearest welded contour vertex by position order (weld keeps first occurrence).
        val vc = mesh.positions.size / 3
        val lx = Painter.LIGHT[0]; val ly = Painter.LIGHT[1]; val lz = Painter.LIGHT[2]
        // Measure radial extrusion against sc.field: positive SDF = extruded outside, negative = retracted (broken).
        for (i in 0 until weldPos.size / 3) {
            val x = weldPos[i * 3]; val y = weldPos[i * 3 + 1]; val z = weldPos[i * 3 + 2]
            val sdf = sc.field.sample(x, y, z)
            if (sdf < 0f) brokenCount++
            // Estimate surface normal from SDF gradient.
            val e = 0.02f
            var nx = sc.field.sample(x + e, y, z) - sc.field.sample(x - e, y, z)
            var ny = sc.field.sample(x, y + e, z) - sc.field.sample(x, y - e, z)
            var nz = sc.field.sample(x, y, z + e) - sc.field.sample(x, y, z - e)
            val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
            nx /= nl; ny /= nl; nz /= nl
            val lightDot = nx * lx + ny * ly + nz * lz
            if (ny < -0.35f && lightDot < -0.1f) { shadeSum += sdf; shadeN++ }
            if (ny > 0.45f && lightDot > 0.45f) { litTopSum += sdf; litTopN++ }
        }
        assertTrue("found shaded bottom ($shadeN) and lit top ($litTopN) samples", shadeN > 20 && litTopN > 20)
        assertTrue(
            "outline thicker below/shade (${shadeSum / shadeN}) than lit top (${litTopSum / litTopN})",
            shadeSum / shadeN > litTopSum / litTopN * 2.0,
        )
        assertTrue("outline breaks in light/joints (broken=$brokenCount)", brokenCount > 20)

        // Detail-body junction: a spike rooted inside the body must have retracted/zero outline at its buried root.
        val rootPos = floatArrayOf(0f, 1.2f, 0.5f, 0f, 1.2f, 0.52f, 0.02f, 1.2f, 0.5f)
        val rootNorm = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f)
        val detailC = Contours.of(rootPos, rootNorm, intArrayOf(0, 1, 2), viewer, width = 0.8f, field = sc.field, isDetail = true)
        assertTrue("detail root near body does not extrude outward", detailC.positions[2] <= 0.5005f)
    }

    @Test
    fun finerClayAndThirtyTwoPartAnatomyBuildWithinBudget() {
        // 30-part synthetic articulated creature with ribcage, pelvis, shoulders, elbows, wrists, paws with toes, jaw, brow.
        val parts = ArrayList<dev.inkweaver.app.form.Part>()
        parts += Limb(floatArrayOf(-0.6f, 1.15f, 0f, 0.30f, -0.1f, 1.05f, 0f, 0.24f, 0.45f, 1.20f, 0f, 0.34f), 0.14f, false)
        parts += Ball(P3(0.45f, 1.25f, 0f), P3(0.28f, 0.26f, 0.24f), false, 0.12f, false) // ribcage
        parts += Ball(P3(-0.55f, 1.12f, 0f), P3(0.24f, 0.22f, 0.22f), false, 0.12f, false) // pelvis
        parts += Limb(floatArrayOf(0.55f, 1.32f, 0f, 0.20f, 0.85f, 1.62f, 0f, 0.16f), 0.10f, false) // neck
        parts += Ball(P3(0.98f, 1.72f, 0f), P3(0.20f, 0.17f, 0.16f), false, 0.08f, false) // cranium
        parts += Ball(P3(1.12f, 1.80f, 0.10f), P3(0.08f, 0.04f, 0.05f), false, 0.04f, true) // brow
        parts += Ball(P3(1.06f, 1.68f, 0.13f), P3(0.09f, 0.07f, 0.06f), false, 0.05f, true) // cheek
        parts += Limb(floatArrayOf(1.08f, 1.70f, 0f, 0.12f, 1.30f, 1.66f, 0f, 0.09f), 0.06f, false) // upper jaw
        parts += Limb(floatArrayOf(1.06f, 1.58f, 0f, 0.09f, 1.26f, 1.56f, 0f, 0.06f), 0.05f, false) // lower jaw
        parts += Ball(P3(1.22f, 1.61f, 0f), P3(0.11f, 0.03f, 0.11f), true, 0.03f, false) // carved mouth
        parts += Limb(floatArrayOf(0.90f, 1.86f, 0.10f, 0.06f, 0.84f, 2.04f, 0.15f, 0.025f), 0.04f, true) // ears
        // Front & back legs: shoulder/haunch + upper + elbow/knee + forearm + wrist + paw + 3 toes each (mirrored).
        parts += Ball(P3(0.45f, 1.08f, 0.22f), P3(0.14f, 0.16f, 0.10f), false, 0.08f, true) // shoulder
        parts += Limb(floatArrayOf(0.45f, 1.05f, 0.24f, 0.11f, 0.38f, 0.65f, 0.26f, 0.08f), 0.06f, true) // upper arm
        parts += Ball(P3(0.38f, 0.65f, 0.26f), P3(0.08f, 0.08f, 0.07f), false, 0.04f, true) // elbow
        parts += Limb(floatArrayOf(0.38f, 0.65f, 0.26f, 0.075f, 0.44f, 0.22f, 0.26f, 0.055f), 0.05f, true) // forearm
        parts += Ball(P3(0.45f, 0.18f, 0.26f), P3(0.06f, 0.05f, 0.055f), false, 0.03f, true) // wrist
        parts += Ball(P3(0.50f, 0.09f, 0.26f), P3(0.09f, 0.055f, 0.08f), false, 0.03f, true) // front paw
        for (tz in floatArrayOf(-0.045f, 0f, 0.045f)) {
            parts += Limb(floatArrayOf(0.54f, 0.08f, 0.26f + tz, 0.03f, 0.62f, 0.055f, 0.26f + tz, 0.02f), 0.02f, true)
        }
        parts += Ball(P3(-0.55f, 1.05f, 0.22f), P3(0.16f, 0.18f, 0.11f), false, 0.08f, true) // haunch
        parts += Limb(floatArrayOf(-0.55f, 1.02f, 0.24f, 0.12f, -0.45f, 0.62f, 0.26f, 0.08f), 0.06f, true) // thigh
        parts += Ball(P3(-0.45f, 0.62f, 0.26f), P3(0.08f, 0.08f, 0.07f), false, 0.04f, true) // knee
        parts += Limb(floatArrayOf(-0.45f, 0.62f, 0.26f, 0.075f, -0.60f, 0.22f, 0.26f, 0.055f), 0.05f, true) // shin
        parts += Ball(P3(-0.56f, 0.09f, 0.26f), P3(0.09f, 0.055f, 0.08f), false, 0.03f, true) // hind paw
        for (tz in floatArrayOf(-0.045f, 0f, 0.045f)) {
            parts += Limb(floatArrayOf(-0.51f, 0.08f, 0.26f + tz, 0.03f, -0.43f, 0.055f, 0.26f + tz, 0.02f), 0.02f, true)
        }
        parts += Limb(floatArrayOf(-0.72f, 1.15f, 0f, 0.07f, -1.05f, 1.0f, 0f, 0.055f, -1.32f, 1.18f, 0f, 0.035f), 0.06f, false) // tail
        assertTrue("anatomy test has ~28-32 parts (${parts.size})", parts.size in 26..34)

        val design = FormDesign(
            "articulated-beast", "Fine-clay anatomical test.", DesignKind.CREATURE, 7f,
            Skin(SkinPattern.STRIPES, 0x9c5a2e, 0x3b2214, 0f), parts,
            listOf(Eye(P3(1.12f, 1.74f, 0.12f), 0.055f, P3(0.8f, 0f, 0.6f), 0xe0a030, true)),
            WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList()),
        )
        val built = FormEngine.build(design, 7L, PaintLimits.FORM)
        val sc = built.sculpture!!
        assertTrue(
            "finer clay exceeds old 18k cap or resolves fine step (tris=${sc.mesh.triangleCount}, step=${sc.field.step})",
            sc.mesh.triangleCount > 18_000 || sc.field.step <= 0.022f,
        )
        assertTrue("within doubled sculpture budget (${sc.mesh.triangleCount})", sc.mesh.triangleCount <= PaintLimits.FORM.sculptureTriangles)
        val world = PaintedWorld.of(built, design.skin, 7L)
        assertTrue("whole world fits budget (${world.triangles} <= ${world.limit})", world.triangles <= world.limit)
    }

    @Test
    fun ornamentOmitsFaceStickersAndConformsFlankCurlsToSurface() {
        // Shelled crab has 4 face-front curls and 1 glued forehead orb: all 5 stickers should be omitted.
        val crab = loadAi("shelled")
        val crabSc = Sculptor.build(crab.parts, crab.skin.tint, PaintLimits.FORM)!!
        val crabStickers = crab.details.filter { it is Curl || it is Orb }
        assertTrue("crab fixture has sticker curls/orbs", crabStickers.size == 5)
        val crabNonEyes = DetailBuilder.build(crabStickers + crab.details.filterIsInstance<Eye>(), crabSc, PaintLimits.FORM)
            .filter { !it.eyes && it.mouthParts.isEmpty() } // the mouth that opens is no sticker
        assertTrue("crab face stickers omitted (got ${crabNonEyes.size} non-eye groups)", crabNonEyes.isEmpty())

        // Fish has a floating golden crest pearl (kept) and a stray white fake-highlight orb on its eye (omitted).
        val fish = loadAi("fish")
        val fishSc = Sculptor.build(fish.parts, fish.skin.tint, PaintLimits.FORM)!!
        val fishOrbGroups = DetailBuilder.build(fish.details.filter { it is Orb || it is Eye }, fishSc, PaintLimits.FORM)
            .filter { !it.eyes }
        assertTrue("fish keeps its floating golden crest pearl", fishOrbGroups.any { it.color == 0xb98a35 })
        assertTrue("fish omits stray white fake-highlight orb on eye", fishOrbGroups.none { it.color == 0xf2eee2 })

        // Beast flank/shoulder curls stay and hug the 3D sculpture surface (no floating macaroni sticking out).
        val beast = (DesignParser.parse(File("src/test/resources/form/design-beast.json").readText()) as DesignResult.Success).design
        val beastSc = Sculptor.build(beast.parts, beast.skin.tint, PaintLimits.FORM)!!
        val curlGroups = DetailBuilder.build(beast.details.filterIsInstance<Curl>(), beastSc, PaintLimits.FORM)
        assertTrue("beast shoulder/haunch curls kept", curlGroups.isNotEmpty())
        val p = curlGroups.first().mesh.positions
        var maxDist = 0f
        for (i in p.indices step 3) {
            val d = abs(beastSc.field.sample(p[i], p[i + 1], p[i + 2]))
            if (d > maxDist) maxDist = d
        }
        assertTrue("beast curls conform closely to sculpture surface (maxDist=$maxDist m)", maxDist < 0.085f)
    }
}
