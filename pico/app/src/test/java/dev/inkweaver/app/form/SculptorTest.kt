package dev.inkweaver.app.form

import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SculptorTest {
    private val o = P3(0f, 1f, 0f)
    private fun ball(c: P3, r: Float, cut: Boolean = false, mirror: Boolean = false) =
        Ball(c, P3(r, r, r), cut, 0.1f, mirror)

    private fun build(vararg parts: Part, limits: FormLimits = FormLimits()) =
        Sculptor.build(parts.toList(), 0x808080, limits)

    private fun check(label: String, s: Sculpture, budget: Int = FormLimits().sculptureTriangles) {
        checkMesh(label, s.mesh, budget)
        checkClosed(label, s.mesh)
    }

    @Test
    fun aBallIsRound() {
        val s = build(ball(o, 0.5f))!!
        check("ball", s)
        assertEquals(4.0 / 3 * Math.PI * 0.125, signedVolume(s.mesh), 0.01)
        val p = s.mesh.positions
        val n = s.mesh.normals
        for (i in p.indices step 3) {
            val y = p[i + 1] - 1
            val r = sqrt(p[i] * p[i] + y * y + p[i + 2] * p[i + 2])
            assertEquals(0.5f, r, 0.01f)
            assertTrue("normal faces out", (p[i] * n[i] + y * n[i + 1] + p[i + 2] * n[i + 2]) / r > 0.95f)
        }
        assertEquals(-0.5f, s.field.sample(0f, 1f, 0f), 0.05f)
        assertEquals(1f, s.field.sample(50f, 0f, 0f), 0f)
    }

    @Test
    fun boxTurnsAndCutCarves() {
        val box = build(Box(o, P3(1f, 0.2f, 0.2f), 0.04f, 90f, 0f, false))!!
        check("box", box)
        assertEquals(0.2f, box.mesh.bounds.maxX, 0.03f)
        assertEquals(1f, box.mesh.bounds.maxZ, 0.03f)
        val whole = signedVolume(build(ball(o, 0.5f))!!.mesh)
        val carved = build(ball(o, 0.5f), ball(P3(0f, 1.5f, 0f), 0.3f, cut = true))!!
        check("carved", carved)
        assertTrue(signedVolume(carved.mesh) < whole - 0.02)
    }

    @Test
    fun nothingSolidGivesNull() {
        assertNull(build())
        assertNull(build(ball(o, 0.5f, cut = true)))
        assertNull(build(ball(o, 0.3f), ball(o, 0.6f, cut = true)))
    }

    @Test
    fun mirroredPartsAreSymmetrical() {
        for (name in listOf("beast", "fish", "bird")) {
            val s = Sculptor.build(design(name).parts, 0)!!
            checkSymmetric(name, s.mesh, 1e-4f)
        }
        val apart = build(ball(P3(0f, 1f, 2f), 0.3f, mirror = true))!!
        check("apart", apart)
        checkSymmetric("apart", apart.mesh, 1e-4f)
        val negative = build(ball(P3(0f, 1f, -0.2f), 0.3f, mirror = true))!!
        checkSymmetric("negative side", negative.mesh, 1e-4f)
    }

    @Test
    fun diagonalContactsStayClosed() {
        val random = java.util.Random(11)
        repeat(12) { n ->
            val parts = List(60) {
                ball(P3(random.nextFloat() * 2, random.nextFloat() * 2, random.nextFloat() * 2), 0.05f + random.nextFloat() * 0.2f, cut = it % 3 == 2)
            }
            check("cluster $n", Sculptor.build(parts, 0)!!)
        }
    }

    @Test
    fun hugeDesignsStayWithinBudgetAndTime() {
        val random = java.util.Random(2)
        fun p() = floatArrayOf(random.nextFloat() * 28 - 14, random.nextFloat() * 14, random.nextFloat() * 28 - 14)
        val parts = List(DesignParser.MAX_PARTS) {
            Limb(FloatArray(DesignParser.MAX_LIMB_NODES * 4) { i -> if (i % 4 == 3) 0.015f + random.nextFloat() else p()[i % 4] }, 0.8f, true)
        }
        val start = System.nanoTime()
        check("huge", Sculptor.build(parts, 0)!!)
        val seconds = (System.nanoTime() - start) / 1e9
        assertTrue("took $seconds s", seconds < 10)
    }

    @Test
    fun aSmallBudgetLowersTheResolution() {
        val s = Sculptor.build(design("beast").parts, 0, FormLimits(sculptureTriangles = 2000))!!
        check("small", s, 2000)
        assertTrue(s.mesh.triangleCount > 1200)
        // The feet survive the coarse grid.
        assertTrue(s.mesh.bounds.minY < 0.1f)
        assertTrue(abs(s.mesh.bounds.maxZ + s.mesh.bounds.minZ) < 1e-3f)
    }
}
