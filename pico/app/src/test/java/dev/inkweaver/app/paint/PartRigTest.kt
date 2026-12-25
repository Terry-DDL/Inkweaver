package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Gait
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import dev.inkweaver.app.form.Nature
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.Temper
import dev.inkweaver.app.form.Voice
import dev.inkweaver.app.form.WaveAxis
import dev.inkweaver.app.form.WorldPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class PartRigTest {

    private fun design(parts: List<Limb>, details: List<Fan> = emptyList(), gait: Gait = Gait.WALK, kind: DesignKind = DesignKind.CREATURE): FormDesign = FormDesign(
        name = "Test", story = "", kind = kind, viewDistance = null,
        skin = Skin(SkinPattern.NONE, 0x2f7f73, 0xd4552c, 0f),
        parts = parts, details = details,
        world = WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.PEAKS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
        nature = Nature(Temper.CALM, Voice.NONE, gait),
    )

    private fun bodyLimb() = Limb(floatArrayOf(-0.6f, 1.0f, 0f, 0.25f, 0.6f, 1.0f, 0f, 0.25f), blend = 0.1f, mirror = false)
    private fun legLimb(x: Float, move: PartMove? = null, mirror: Boolean = true) = Limb(
        floatArrayOf(x, 0.9f, 0.2f, 0.12f, x + 0.05f, 0.45f, 0.2f, 0.09f, x, 0.0f, 0.2f, 0.08f),
        blend = 0.08f, mirror = mirror, move = move,
    )

    @Test
    fun fallsBackToGeometricLegsWhenNoExplicitMoveGiven() {
        val rig = PartRig.create(design(listOf(bodyLimb(), legLimb(-0.4f), legLimb(0.4f))), groundY = 0f)
        assertNotNull(rig)
        assertEquals(4, rig!!.legCount)
        assertTrue(rig.hasLegs)
        assertTrue(rig.spineBoneCount in 5..7)
    }

    @Test
    fun supportsZeroTwoFourSixAndFortyLegsAndNonLegPartMoves() {
        val noMove = PartRig.create(design(listOf(bodyLimb()), gait = Gait.NONE), groundY = 0f)
        assertNotNull("A still creature can still take other forms", noMove?.form)
        val house = design(listOf(bodyLimb()), gait = Gait.NONE, kind = DesignKind.OBJECT)
        assertNull("A thing with no movable parts should yield null rig", PartRig.create(house, groundY = 0f))

        val biped = PartRig.create(design(listOf(bodyLimb(), legLimb(0f, PartMove.STEP, mirror = true))), groundY = 0f)!!
        assertEquals(2, biped.legCount)

        val hexapod = PartRig.create(design(listOf(bodyLimb(), legLimb(-0.4f, PartMove.STEP), legLimb(0f, PartMove.STEP), legLimb(0.4f, PartMove.STEP))), groundY = 0f)!!
        assertEquals(6, hexapod.legCount)

        val twentyPairs = listOf(bodyLimb()) + List(20) { i -> legLimb(-1.9f + i * 0.2f, PartMove.STEP, mirror = true) }
        val many = PartRig.create(design(twentyPairs), groundY = 0f)!!
        assertEquals(40, many.legCount)

        val winged = PartRig.create(
            design(
                parts = listOf(bodyLimb()),
                details = listOf(
                    Fan(P3(0f, 1.0f, 0.2f), listOf(P3(0.4f, 1.4f, 0.9f)), width = 0.2f, color = 0xcc3322, mirror = true, move = PartMove.FLAP),
                ),
            ),
            groundY = 0f,
        )!!
        assertEquals(0, winged.legCount)
        assertTrue(winged.hasMotionParts)
    }

    @Test
    fun explicitMoveOverridesFallbackForOtherLimbs() {
        val wagOnly = Limb(floatArrayOf(0.6f, 1.0f, 0f, 0.08f, 1.1f, 1.2f, 0f, 0.05f), blend = 0.05f, mirror = false, move = PartMove.WAG)
        val rig = PartRig.create(design(listOf(bodyLimb(), legLimb(-0.4f, move = null), wagOnly)), groundY = 0f)!!
        assertEquals("When an explicit move exists, unmarked limbs stay passive unless marked STEP", 0, rig.legCount)
        assertTrue(rig.hasMotionParts)
    }

    @Test
    fun spineWaveGrowsFromFrontToBackAndRespectsAxis() {
        val m = MotionParams(carry = MotionCarry.FLOAT, wave = 0.7f, waveAxis = WaveAxis.SIDE, waveLen = 1.1f)
        var maxFront = 0f; var maxBack = 0f
        for (i in 0 until 40) {
            val p = i / 40f
            maxFront = maxOf(maxFront, abs(PartRig.spineWaveAngle(0f, p, m)))
            maxBack = maxOf(maxBack, abs(PartRig.spineWaveAngle(1f, p, m)))
        }
        assertTrue("Wave must be small at front ($maxFront) and large at back ($maxBack)", maxBack > maxFront * 4f)
    }

    @Test
    fun dualQuaternionRestPoseMatchesBaseAndActiveDeformsSmoothly() {
        val rig = PartRig.create(design(listOf(bodyLimb(), legLimb(-0.4f, PartMove.STEP), legLimb(0.4f, PartMove.STEP))), groundY = 0f)!!
        val pts = floatArrayOf(-0.4f, 0.05f, 0.2f, 0.4f, 0.05f, -0.2f, 0f, 1.0f, 0f)
        val bind = rig.bindSmooth(pts)
        rig.poseAt(0.25f, active = false)
        bind.deform(rig.boneDq)
        for (i in pts.indices) assertEquals(pts[i], bind.outPos[i], 1e-4f)

        rig.poseAt(0.35f, active = true)
        bind.deform(rig.boneDq)
        val stanceMoved = hypot(bind.outPos[0] - pts[0], bind.outPos[1] - pts[1])
        assertTrue("Expected lower leg vertex to move in stance, moved=$stanceMoved", stanceMoved > 0.02f)

        rig.poseAt(0.80f, active = true)
        bind.deform(rig.boneDq)
        val moved = hypot(bind.outPos[0] - pts[0], bind.outPos[1] - pts[1])
        assertTrue("Expected lower leg vertex to move while stepping, moved=$moved", moved > 0.05f)
        for (b in rig.bones.indices) {
            val q = b * 8
            val len = hypot(hypot(rig.boneDq[q], rig.boneDq[q + 1]), hypot(rig.boneDq[q + 2], rig.boneDq[q + 3]))
            assertEquals(1f, len, 1e-3f)
        }
    }

    @Test
    fun detailConnectedComponentMovesRigidlyTogether() {
        val rig = PartRig.create(design(listOf(bodyLimb(), legLimb(-0.4f, PartMove.STEP))), groundY = 0f)!!
        val detPos = floatArrayOf(-0.40f, 0.45f, 0.25f, -0.32f, 0.45f, 0.25f, -0.36f, 0.53f, 0.25f)
        val detIdx = intArrayOf(0, 1, 2)
        val bind = rig.bindDetailsByComponent(detPos, detIdx)
        val restLen = hypot(detPos[3] - detPos[0], detPos[4] - detPos[1])
        rig.poseAt(0.75f, active = true)
        bind.deform(rig.boneDq)
        val poseLen = hypot(bind.outPos[3] - bind.outPos[0], bind.outPos[4] - bind.outPos[1])
        assertTrue("Connected detail component must stay rigid (no stretch/tear)", abs(poseLen - restLen) < 1e-3f)
    }

    @Test
    fun blendEasesSmoothlyBetweenRestAndPoseAndDisablesFlapOnGround() {
        val wing = Fan(P3(0f, 1.0f, 0.2f), listOf(P3(0.4f, 1.4f, 0.9f)), width = 0.2f, color = 0xcc3322, mirror = true, move = PartMove.FLAP)
        val rig = PartRig.create(design(parts = listOf(bodyLimb(), legLimb(-0.4f, PartMove.STEP)), details = listOf(wing)), groundY = 0f)!!
        val tipPos = floatArrayOf(0.4f, 1.4f, 0.9f)
        val bind = rig.bindSmooth(tipPos)

        rig.poseAt(0.25f, active = true, allowFlap = true, blend = 1f)
        bind.deform(rig.boneDq)
        val fullDisp = hypot(bind.outPos[0] - tipPos[0], hypot(bind.outPos[1] - tipPos[1], bind.outPos[2] - tipPos[2]))

        rig.poseAt(0.25f, active = true, allowFlap = true, blend = 0.5f)
        bind.deform(rig.boneDq)
        val halfDisp = hypot(bind.outPos[0] - tipPos[0], hypot(bind.outPos[1] - tipPos[1], bind.outPos[2] - tipPos[2]))
        assertTrue("Expected half blend to ease cleanly ($halfDisp vs $fullDisp)", halfDisp > 0.01f && halfDisp < fullDisp)

        rig.poseAt(0.25f, active = true, allowFlap = false, blend = 1f)
        val wingBone = rig.bones.first { it.role == PartRig.Role.FLAP }.index * 8
        assertTrue("Wing should not flap when grounded", abs(rig.boneDq[wingBone + 1]) < 0.03f)
    }
}
