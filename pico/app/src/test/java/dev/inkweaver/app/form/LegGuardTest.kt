package dev.inkweaver.app.form

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-32C: prevents side-view four-legged land animals from becoming 6 or 8 legs when the AI mirrors every leg. */
class LegGuardTest {

    private fun parse(json: String): FormDesign = (DesignParser.parse(json) as DesignResult.Success).design

    private fun legJson(x: Float, mirror: Int = 1): String =
        """{"k":"limb","m":$mirror,"b":0.16,"p":[[$x,1.25,0.28,0.22],[$x,0.68,0.32,0.14],[$x,0.10,0.34,0.12]]}"""

    @Test
    fun savedCatLowAndMediumKeepFourLegs() {
        val catLow = """{"name":"Courtyard Lantern Cat","story":"A cheerful cat with curled tail and bright whiskers now strolls beneath dusk lanterns.","kind":"creature","dist":7,"skin":{"pattern":"stripes","tint":"#e09a3c","accent":"#8f3822","dark":0.05},"parts":[{"k":"limb","b":0.35,"p":[[-0.85,1.45,0,0.48],[0.15,1.42,0,0.52],[1.05,1.45,0,0.46],[1.32,1.6,0,0.28]]},{"k":"limb","b":0.22,"p":[[-0.85,1.65,0,0.34],[-1.12,1.98,0,0.3]]},{"k":"ball","b":0.2,"c":[-1.32,2.22,0],"s":[0.56,0.5,0.46]},{"k":"limb","b":0.06,"p":[[-1.7,2.55,0.06,0.16],[-1.84,3.05,0.08,0.05]]},{"k":"limb","b":0.06,"p":[[-0.95,2.55,0.06,0.16],[-0.8,3.06,0.08,0.05]]},{"k":"limb","m":1,"b":0.16,"p":[[-0.72,1.25,0.28,0.22],[-0.76,0.68,0.32,0.13],[-0.82,0.14,0.34,0.14],[-0.62,0.06,0.34,0.11]]},{"k":"limb","m":1,"b":0.16,"p":[[0.92,1.26,0.28,0.24],[0.96,0.68,0.32,0.14],[1.02,0.14,0.34,0.14],[1.22,0.06,0.34,0.11]]},{"k":"limb","b":0.12,"p":[[1.3,1.62,0,0.15],[1.78,1.92,0,0.12],[2.06,2.42,0,0.1],[1.98,2.88,0,0.09],[1.62,2.86,0,0.08]]}],"details":[],"world":{"setting":"land","mood":"dusk","ground":"grass","ridge":"hills","light":"moon","scatter":[],"place":[]}}"""
        val catMed = """{"name":"Cloud-Tail Courtyard Cat","story":"A cheerful cat became a warm ochre guardian with a curled silk tail under dusk lanterns.","kind":"creature","dist":7,"skin":{"pattern":"stripes","tint":"#e6b35c","accent":"#b83a24","dark":0.05},"parts":[{"k":"limb","b":0.28,"p":[[-0.85,1.52,0,0.52],[-0.15,1.42,0,0.58],[0.65,1.42,0,0.54],[1.22,1.52,0,0.42]]},{"k":"limb","b":0.22,"p":[[-0.78,1.62,0,0.44],[-1.12,2.05,0,0.34],[-1.32,2.35,0,0.36]]},{"k":"ball","b":0.22,"c":[-1.35,2.42,0.08],"s":[0.66,0.54,0.56]},{"k":"limb","b":0.1,"p":[[-1.78,2.68,0.16,0.2],[-1.95,3.16,0.18,0.06]]},{"k":"limb","b":0.1,"p":[[-0.92,2.68,0.16,0.2],[-0.75,3.16,0.18,0.06]]},{"k":"limb","m":1,"b":0.16,"p":[[-0.58,1.25,0.28,0.22],[-0.62,0.72,0.32,0.14],[-0.7,0.24,0.34,0.11],[-0.82,0.1,0.36,0.13]]},{"k":"limb","m":1,"b":0.16,"p":[[0.92,1.28,0.28,0.24],[0.98,0.74,0.32,0.14],[0.95,0.24,0.34,0.11],[0.82,0.1,0.36,0.13]]},{"k":"limb","b":0.18,"p":[[1.22,1.62,0,0.2],[1.68,1.76,0,0.15],[2.05,2.1,0,0.13],[2.16,2.58,0,0.11],[1.98,2.98,0,0.09],[1.66,2.88,0,0.07]]}],"details":[],"world":{"setting":"land","mood":"dusk","ground":"grass","ridge":"hills","light":"moon","scatter":[],"place":[]}}"""
        for (cat in listOf(catLow, catMed)) {
            val d = parse(cat)
            assertEquals("leg count for ${d.name}", 4, LegGuard.countLegs(d.parts))
            assertTrue("mirrors preserved for ${d.name}", d.parts.count { it is Limb && it.mirror } == 2)
        }
    }

    @Test
    fun eightMirroredLegsOnLandCollapseToTwoPerSide() {
        val d = parse("""{"name":"Stripe Tiger","story":"A fierce tiger strides across the meadow.","kind":"creature","parts":[${legJson(-0.9f)},${legJson(-0.6f)},${legJson(0.6f)},${legJson(0.9f)}],"world":{"setting":"land"}}""")
        assertEquals(4, LegGuard.countLegs(d.parts))
        val limbs = d.parts.filterIsInstance<Limb>()
        assertEquals(0, limbs.count { it.mirror })
        assertEquals("two legs on +z", 2, limbs.count { it.nodes[2] > 0f })
        assertEquals("two legs on -z", 2, limbs.count { it.nodes[2] < 0f })
    }

    @Test
    fun sixMirroredLegsOnLandKeepTwoPerSide() {
        val d = parse("""{"name":"Forest Stag","story":"A quiet deer steps through mist.","kind":"creature","parts":[${legJson(-0.8f)},${legJson(-0.5f)},${legJson(0.8f)}],"world":{"setting":"land"}}""")
        assertEquals(4, LegGuard.countLegs(d.parts))
        val limbs = d.parts.filterIsInstance<Limb>()
        // Closest pair (-0.8, -0.5) splits to +z and -z; rear leg (0.8) stays mirrored (1 on +z, 1 on -z).
        val plusZ = limbs.count { it.mirror || it.nodes[2] > 0f }
        val minusZ = limbs.count { it.mirror || it.nodes[2] < 0f }
        assertEquals("two legs on +z", 2, plusZ)
        assertEquals("two legs on -z", 2, minusZ)
    }

    @Test
    fun insectsAndUnderwaterCreaturesKeepMoreThanFourLegs() {
        val beetle = parse("""{"name":"Jade Beetle","story":"An armored beetle walks on six legs.","kind":"creature","parts":[${legJson(-0.8f)},${legJson(0f)},${legJson(0.8f)}],"world":{"setting":"land"}}""")
        assertEquals(6, LegGuard.countLegs(beetle.parts))
        val octo = parse("""{"name":"Lantern Swimmer","story":"Glides through deep water.","kind":"creature","parts":[${legJson(-0.9f)},${legJson(-0.3f)},${legJson(0.3f)},${legJson(0.9f)}],"world":{"setting":"underwater"}}""")
        // Settings.enforce lifts underwater creatures off the seabed, so count raw mirrored limbs directly.
        var octoLimbs = 0
        for (p in octo.parts) if (p is Limb) octoLimbs += if (p.mirror) 2 else 1
        assertEquals(8, octoLimbs)
    }
}
