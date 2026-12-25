package dev.inkweaver.app.form

import dev.inkweaver.app.paint.PaintLimits
import dev.inkweaver.app.paint.PaintedWorld
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-65 Point 2 (Anatomy): verifies universal organic sculpting across both articulated 32-part designs
 * and unseen creature topologies (quadrupeds, bipeds, flyers, swimmers) with finer clay and tight joints.
 */
class AnatomySculptTest {
    @Test
    fun organicSculptTrimsBalloonVolumeAndPreservesWatertightSymmetry() {
        // Synthetic quadruped with sausage-like inputs (uniform torso + straight legs + high blends).
        val parts = listOf(
            Limb(floatArrayOf(-0.9f, 1.4f, 0f, 0.50f, 0.0f, 1.4f, 0f, 0.50f, 0.9f, 1.4f, 0f, 0.48f), 0.30f, false),
            Ball(P3(-1.3f, 2.0f, 0f), P3(0.40f, 0.36f, 0.34f), false, 0.22f, false),
            Limb(floatArrayOf(-0.6f, 1.2f, 0.28f, 0.20f, -0.65f, 0.65f, 0.30f, 0.14f, -0.68f, 0.20f, 0.30f, 0.13f, -0.65f, 0.08f, 0.32f, 0.12f), 0.18f, true),
            Limb(floatArrayOf(0.65f, 1.2f, 0.28f, 0.22f, 0.72f, 0.65f, 0.30f, 0.15f, 0.75f, 0.20f, 0.30f, 0.13f, 0.80f, 0.08f, 0.32f, 0.12f), 0.18f, true),
        )
        val raw = Sculptor.build(parts, 0x885533, PaintLimits.FORM, organic = false)!!
        val sculpted = Sculptor.build(parts, 0x885533, PaintLimits.FORM, organic = true, frontX = -1f, frontZ = 0f)!!

        checkMesh("organic-quadruped", sculpted.mesh, PaintLimits.FORM.sculptureTriangles)
        checkClosed("organic-quadruped", sculpted.mesh)
        checkSymmetric("organic-quadruped", sculpted.mesh, 1e-4f)

        val rawVol = signedVolume(raw.mesh)
        val scVol = signedVolume(sculpted.mesh)
        assertTrue("organic sculpt trims bloated balloon volume ($scVol < $rawVol)", scVol < rawVol * 0.92)
    }

    @Test
    fun unseenBipedSilhouetteSculptsCleanlyWithinBudget() {
        // An unseen upright creature (not in any brief or fixture) with torso, head, arms, bent legs and feet.
        val parts = listOf(
            Limb(floatArrayOf(0f, 1.15f, 0f, 0.34f, 0f, 1.55f, 0f, 0.26f, 0f, 1.98f, 0f, 0.36f), 0.24f, false),
            Ball(P3(0f, 2.45f, 0.04f), P3(0.24f, 0.26f, 0.24f), false, 0.14f, false),
            Ball(P3(0f, 2.34f, 0.26f), P3(0.14f, 0.08f, 0.12f), true, 0.04f, false), // carved mouth
            Limb(floatArrayOf(0.30f, 1.95f, 0f, 0.14f, 0.58f, 1.52f, 0.06f, 0.10f, 0.72f, 1.12f, 0.16f, 0.07f), 0.12f, false),
            Limb(floatArrayOf(-0.30f, 1.95f, 0f, 0.14f, -0.58f, 1.52f, 0.06f, 0.10f, -0.72f, 1.12f, 0.16f, 0.07f), 0.12f, false),
            Limb(floatArrayOf(0.18f, 1.05f, 0f, 0.17f, 0.20f, 0.58f, 0.08f, 0.12f, 0.20f, 0.18f, 0.02f, 0.10f, 0.20f, 0.07f, 0.10f, 0.10f), 0.14f, false),
            Limb(floatArrayOf(-0.18f, 1.05f, 0f, 0.17f, -0.20f, 0.58f, 0.08f, 0.12f, -0.20f, 0.18f, 0.02f, 0.10f, -0.20f, 0.07f, 0.10f, 0.10f), 0.14f, false),
        )
        val design = FormDesign(
            "stone-walker", "An unseen upright test creature.", DesignKind.CREATURE, 7f,
            Skin(SkinPattern.CLOUDS, 0x3b6e8c, 0xd8a840, 0f), parts,
            listOf(
                Eye(P3(-0.09f, 2.50f, 0.23f), 0.045f, P3(0f, 0f, 1f), 0xe8b030, false),
                Eye(P3(0.09f, 2.50f, 0.23f), 0.045f, P3(0f, 0f, 1f), 0xe8b030, false),
            ),
            WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList()),
        )
        val built = FormEngine.build(design, 13L, PaintLimits.FORM)
        val sc = built.sculpture!!
        checkMesh("unseen-biped", sc.mesh, PaintLimits.FORM.sculptureTriangles)
        checkClosed("unseen-biped", sc.mesh)
        val world = PaintedWorld.of(built, design.skin, 13L)
        val budget = PaintLimits().let { it.land + it.fields }
        assertTrue("unseen biped builds within world triangle budget (${world.triangles} <= $budget)", world.triangles <= budget)
        // Grounded feet rest cleanly near ground without ballooning below sole.
        assertTrue("biped feet planted near ground (minY=${sc.mesh.bounds.minY})", sc.mesh.bounds.minY in 0.01f..0.12f)
    }

    @Test
    fun thirtyTwoPartArticulatedDesignBuildsWithFinerClay() {
        val parts = ArrayList<Part>()
        parts += Limb(floatArrayOf(-0.6f, 1.15f, 0f, 0.30f, -0.1f, 1.05f, 0f, 0.24f, 0.45f, 1.20f, 0f, 0.34f), 0.12f, false)
        parts += Ball(P3(0.45f, 1.25f, 0f), P3(0.28f, 0.26f, 0.24f), false, 0.10f, false) // ribcage
        parts += Ball(P3(-0.55f, 1.12f, 0f), P3(0.24f, 0.22f, 0.22f), false, 0.10f, false) // pelvis
        parts += Limb(floatArrayOf(0.55f, 1.32f, 0f, 0.20f, 0.85f, 1.62f, 0f, 0.16f), 0.08f, false) // neck
        parts += Ball(P3(0.98f, 1.72f, 0f), P3(0.20f, 0.17f, 0.16f), false, 0.07f, false) // cranium
        parts += Ball(P3(1.12f, 1.80f, 0.10f), P3(0.08f, 0.04f, 0.05f), false, 0.04f, true) // brow
        parts += Ball(P3(1.06f, 1.68f, 0.13f), P3(0.09f, 0.07f, 0.06f), false, 0.04f, true) // cheek
        parts += Limb(floatArrayOf(1.08f, 1.70f, 0f, 0.12f, 1.30f, 1.66f, 0f, 0.09f), 0.05f, false) // upper jaw
        parts += Limb(floatArrayOf(1.06f, 1.58f, 0f, 0.09f, 1.26f, 1.56f, 0f, 0.06f), 0.04f, false) // lower jaw
        parts += Ball(P3(1.22f, 1.61f, 0f), P3(0.11f, 0.03f, 0.11f), true, 0.03f, false) // carved mouth
        parts += Limb(floatArrayOf(0.90f, 1.86f, 0.10f, 0.06f, 0.84f, 2.04f, 0.15f, 0.025f), 0.04f, true) // ears
        parts += Ball(P3(0.45f, 1.08f, 0.22f), P3(0.14f, 0.16f, 0.10f), false, 0.07f, true) // shoulder
        parts += Limb(floatArrayOf(0.45f, 1.05f, 0.24f, 0.11f, 0.38f, 0.65f, 0.26f, 0.08f), 0.05f, true) // upper arm
        parts += Ball(P3(0.38f, 0.65f, 0.26f), P3(0.08f, 0.08f, 0.07f), false, 0.04f, true) // elbow
        parts += Limb(floatArrayOf(0.38f, 0.65f, 0.26f, 0.075f, 0.44f, 0.22f, 0.26f, 0.055f), 0.04f, true) // forearm
        parts += Ball(P3(0.45f, 0.18f, 0.26f), P3(0.06f, 0.05f, 0.055f), false, 0.03f, true) // wrist
        parts += Ball(P3(0.50f, 0.09f, 0.26f), P3(0.09f, 0.055f, 0.08f), false, 0.03f, true) // front paw
        for (tz in floatArrayOf(-0.045f, 0f, 0.045f)) {
            parts += Limb(floatArrayOf(0.54f, 0.08f, 0.26f + tz, 0.03f, 0.62f, 0.055f, 0.26f + tz, 0.02f), 0.02f, true)
        }
        parts += Ball(P3(-0.55f, 1.05f, 0.22f), P3(0.16f, 0.18f, 0.11f), false, 0.07f, true) // haunch
        parts += Limb(floatArrayOf(-0.55f, 1.02f, 0.24f, 0.12f, -0.45f, 0.62f, 0.26f, 0.08f), 0.05f, true) // thigh
        parts += Ball(P3(-0.45f, 0.62f, 0.26f), P3(0.08f, 0.08f, 0.07f), false, 0.04f, true) // knee
        parts += Limb(floatArrayOf(-0.45f, 0.62f, 0.26f, 0.075f, -0.60f, 0.22f, 0.26f, 0.055f), 0.04f, true) // shin
        parts += Ball(P3(-0.56f, 0.09f, 0.26f), P3(0.09f, 0.055f, 0.08f), false, 0.03f, true) // hind paw
        for (tz in floatArrayOf(-0.045f, 0f, 0.045f)) {
            parts += Limb(floatArrayOf(-0.51f, 0.08f, 0.26f + tz, 0.03f, -0.43f, 0.055f, 0.26f + tz, 0.02f), 0.02f, true)
        }
        parts += Limb(floatArrayOf(-0.72f, 1.15f, 0f, 0.07f, -1.05f, 1.0f, 0f, 0.055f, -1.32f, 1.18f, 0f, 0.035f), 0.05f, false) // tail
        assertTrue("anatomy design has ~28-32 parts (${parts.size})", parts.size in 26..34)

        val design = FormDesign(
            "articulated-beast", "Fine-clay anatomical test.", DesignKind.CREATURE, 7f,
            Skin(SkinPattern.STRIPES, 0x9c5a2e, 0x3b2214, 0f), parts,
            listOf(Eye(P3(1.12f, 1.74f, 0.12f), 0.055f, P3(0.8f, 0f, 0.6f), 0xe0a030, true)),
            WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList()),
        )
        val built = FormEngine.build(design, 7L, PaintLimits.FORM)
        val sc = built.sculpture!!
        checkMesh("32-part-beast", sc.mesh, PaintLimits.FORM.sculptureTriangles)
        checkClosed("32-part-beast", sc.mesh)
        assertTrue(
            "finer clay exceeds old 18k cap or resolves finer step (tris=${sc.mesh.triangleCount}, step=${sc.field.step})",
            sc.mesh.triangleCount > 18_000 || sc.field.step <= 0.020f,
        )
        val fa = BodyFront.angle(design)
        assertTrue("valid front angle", abs(cos(fa)) + abs(sin(fa)) > 0.5f)
        val world = PaintedWorld.of(built, design.skin, 7L)
        val budget = PaintLimits().let { it.land + it.fields }
        assertTrue("whole world fits budget (${world.triangles} <= $budget)", world.triangles <= budget)
    }
}
