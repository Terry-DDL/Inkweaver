package dev.inkweaver.app.form

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-32C / IW-39: enforces declared `legs` cap without animal word lists, and splits doubled pairs when omitted. */
class LegGuardTest {

    private fun parse(json: String): FormDesign = (DesignParser.parse(json) as DesignResult.Success).design

    private fun legJson(x: Float, mirror: Int = 1): String =
        """{"k":"limb","m":$mirror,"b":0.16,"p":[[$x,1.25,0.28,0.22],[$x,0.68,0.32,0.14],[$x,0.10,0.34,0.12]]}"""

    @Test
    fun fourLegDesignsKeepMirroredPairs() {
        val d = parse("""{"name":"Four Leg Shape","story":"Balanced quadruped.","kind":"creature","parts":[${legJson(-0.7f)},${legJson(0.8f)}],"world":{"setting":"land"}}""")
        assertEquals(4, LegGuard.countLegs(d.parts))
        assertEquals(2, d.parts.count { it is Limb && it.mirror })
    }

    @Test
    fun doubledMirroredPairsCollapseToTwoPerSideWithoutDeclaredLegs() {
        val d = parse("""{"name":"Doubled Pairs","story":"Pairs stood too close.","kind":"creature","parts":[${legJson(-0.9f)},${legJson(-0.6f)},${legJson(0.6f)},${legJson(0.9f)}],"world":{"setting":"land"}}""")
        assertEquals(4, LegGuard.countLegs(d.parts))
        val limbs = d.parts.filterIsInstance<Limb>()
        assertEquals(0, limbs.count { it.mirror })
        assertEquals("two legs on +z", 2, limbs.count { it.nodes[2] > 0f })
        assertEquals("two legs on -z", 2, limbs.count { it.nodes[2] < 0f })
    }

    @Test
    fun threeCloseMirroredPairsCollapseOnePair() {
        val d = parse("""{"name":"Six Close","story":"One pair doubled.","kind":"creature","parts":[${legJson(-0.8f)},${legJson(-0.5f)},${legJson(0.8f)}],"world":{"setting":"land"}}""")
        assertEquals(4, LegGuard.countLegs(d.parts))
        val limbs = d.parts.filterIsInstance<Limb>()
        val plusZ = limbs.count { it.mirror || it.nodes[2] > 0f }
        val minusZ = limbs.count { it.mirror || it.nodes[2] < 0f }
        assertEquals("two legs on +z", 2, plusZ)
        assertEquals("two legs on -z", 2, minusZ)
    }

    @Test
    fun evenlySpacedSixLegsStaySixWithoutWordsOrDeclaredCount() {
        val d = parse("""{"name":"Six Spaced","story":"Spaced cleanly along body.","kind":"creature","parts":[${legJson(-0.8f)},${legJson(0f)},${legJson(0.8f)}],"world":{"setting":"land"}}""")
        assertEquals(6, LegGuard.countLegs(d.parts))
    }

    @Test
    fun declaredLegsCapsExcessMirroredPairsRegardlessOfNameOrSetting() {
        val six = parse("""{"name":"Unnamed","legs":6,"kind":"object","parts":[${legJson(-0.9f)},${legJson(-0.6f)},${legJson(0.6f)},${legJson(0.9f)}],"world":{"setting":"land"}}""")
        assertEquals(6, LegGuard.countLegs(six.parts))
        val two = parse("""{"name":"Unnamed","legs":2,"kind":"creature","parts":[${legJson(-0.6f)},${legJson(0.6f)}],"world":{"setting":"underwater"}}""")
        // Settings.enforce lifts underwater creatures upward, so count raw mirrored limbs directly.
        var total = 0
        for (p in two.parts) if (p is Limb) total += if (p.mirror) 2 else 1
        assertEquals(2, total)
    }

    @Test
    fun legGuardPreservesPartMoveHint() {
        val f = Limb(floatArrayOf(-0.4f, 0.9f, 0.2f, 0.1f, -0.4f, 0.1f, 0.2f, 0.1f), 0.1f, mirror = true, move = PartMove.STEP)
        val b = Limb(floatArrayOf(0.4f, 0.9f, 0.2f, 0.1f, 0.4f, 0.1f, 0.2f, 0.1f), 0.1f, mirror = true, move = PartMove.STEP)
        val c = Limb(floatArrayOf(-0.35f, 0.9f, 0.2f, 0.1f, -0.35f, 0.1f, 0.2f, 0.1f), 0.1f, mirror = true, move = PartMove.STEP)
        val out = LegGuard.normalize(declaredLegs = 4, parts = listOf(f, b, c))
        assertEquals(3, out.count { it is Limb && it.move == PartMove.STEP })
        assertTrue(LegGuard.countLegs(out) == 4)
    }
}
