package dev.inkweaver.app.form

import dev.inkweaver.app.cpuNanos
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
    fun strongBlendsStayClosed() {
        val twin = """{"k":"ball","b":0.8,"c":[0,1.5,0],"s":[0.5,0.5,0.5]}"""
        fun mirrored(x: Double) = """{"k":"ball","m":1,"b":0.4,"c":[$x,1.5,0.05],"s":[0.5,0.5,0.5]}"""
        check("twins", Sculptor.build(parsed("""{"parts":[$twin,$twin]}""").parts, 0)!!)
        check("mirrored", Sculptor.build(parsed("""{"parts":[${mirrored(0.0)},${mirrored(0.1)}]}""").parts, 0)!!)
        check("stack", Sculptor.build(List(DesignParser.MAX_PARTS) { Ball(o, P3(0.5f, 0.5f, 0.5f), false, 0.8f, true) }, 0)!!)

        val random = java.util.Random(5)
        fun r(from: Float, to: Float) = from + (to - from) * random.nextFloat()
        repeat(40) { n ->
            val parts = List(2 + random.nextInt(20)) {
                val c = P3(r(-1f, 1f), r(0.8f, 2f), r(-0.1f, 0.4f))
                val size = P3(r(0.02f, 0.7f), r(0.1f, 0.7f), r(0.1f, 0.6f))
                when (it % 3) {
                    0 -> Ball(c, size, false, r(0.1f, 0.8f), true)
                    1 -> Box(c, size, 0.05f, r(0f, 90f), r(0.1f, 0.8f), true)
                    else -> Limb(floatArrayOf(c.x, c.y, c.z, size.y, c.y, c.x + 1, c.z, size.z), r(0.1f, 0.8f), true)
                }
            }
            check("blend $n", Sculptor.build(parts, 0)!!)
        }
    }

    @Test
    fun aThinLegHoldsAcrossAWholeGridCell() {
        for (radius in floatArrayOf(0.015f, 0.02f)) {
            fun leg(x: Float, z: Float): Sculpture {
                val body = """{"k":"limb","b":0.3,"p":[[-1.2,1.9,0,0.6],[0,1.8,0,0.65],[1.2,1.9,0,0.5]]}"""
                val leg = """{"k":"limb","m":1,"b":0.05,"p":[[$x,1.6,$z,$radius],[$x,0.1,$z,$radius]]}"""
                return Sculptor.build(parsed("""{"parts":[$body,$leg]}""").parts, 0)!!
            }
            val step = leg(0.936f, 0.324f).field.step
            (0..80).toList().parallelStream().forEach { n ->
                val x = 0.936f + step * (n / 9) / 8; val z = 0.324f + step * (n % 9) / 8
                val s = leg(x, z)
                checkHolds("leg $radius at $x, $z", s, floatArrayOf(x, 1.6f, z, x, 0.1f, z))
            }
        }
    }

    @Test
    fun thinLimbsHoldAtAnyAngleAndStep() {
        val random = java.util.Random(8)
        fun r(from: Float, to: Float) = from + (to - from) * random.nextFloat()
        for (step in floatArrayOf(0.03f, 0.1f, 0.25f, 0.4f)) repeat(60) { n ->
            // Every third limb runs along a grid axis, which is where samples are easiest to miss.
            val a = floatArrayOf(r(-3f, 3f), r(1f, 6f), r(0.5f, 3f))
            val b = if (n % 3 == 0) a.copyOf().also { it[n / 3 % 3] += 3f } else floatArrayOf(r(-3f, 3f), r(1f, 6f), r(0.5f, 3f))
            val limb = Limb(floatArrayOf(a[0], a[1], a[2], 0.015f, b[0], b[1], b[2], 0.015f), 0f, false)
            checkHolds("limb $n at $step", build(limb, limits = FormLimits(sculptureStep = step))!!, a + b)
        }
    }

    @Test
    fun veryWideThinDesignsHold() {
        val random = java.util.Random(4)
        fun r(from: Float, to: Float) = from + (to - from) * random.nextFloat()
        // Nearly parallel to the grid, so each one drifts slowly between the samples.
        val parts = List(40) {
            val y = r(0f, 14f); val side = r(-14f, 14f)
            val a = floatArrayOf(-14f, y, side); val b = floatArrayOf(14f, y + r(-0.5f, 0.5f), side + r(-0.5f, 0.5f))
            if (it % 2 == 0) Limb(a + 0.015f + b + 0.015f, 0f, false)
            else Limb(floatArrayOf(a[2], a[1], a[0], 0.015f, b[2], b[1], b[0], 0.015f), 0f, false)
        }
        val s = Sculptor.build(parts, 0)!!
        check("wide", s)
        // Limbs may fuse where they cross, but a dashed limb adds pieces.
        assertTrue("${pieces(s)} pieces", pieces(s) <= parts.size)
        for (p in parts) checkCovers("wide", s, floatArrayOf(p.nodes[0], p.nodes[1], p.nodes[2], p.nodes[4], p.nodes[5], p.nodes[6]))
    }

    /** Closed, in one piece, and covering the line between two points. */
    private fun checkHolds(label: String, s: Sculpture, ends: FloatArray) {
        check(label, s)
        assertEquals("$label is one piece", 1, pieces(s))
        checkCovers(label, s, ends)
    }

    private fun pieces(s: Sculpture): Int {
        val group = IntArray(s.mesh.vertexCount) { it }
        fun find(v: Int): Int {
            var i = v
            while (group[i] != i) { group[i] = group[group[i]]; i = group[i] }
            return i
        }
        val ix = s.mesh.indices
        for (t in ix.indices) if (t % 3 != 0) group[find(ix[t])] = find(ix[t - 1])
        return group.indices.count { find(it) == it }
    }

    private fun checkCovers(label: String, s: Sculpture, ends: FloatArray) {
        val p = s.mesh.positions
        for (n in 0..20) {
            val c = FloatArray(3) { ends[it] + (ends[it + 3] - ends[it]) * n / 20 }
            var best = Float.MAX_VALUE
            for (i in p.indices step 3) {
                val x = p[i] - c[0]; val y = p[i + 1] - c[1]; val z = p[i + 2] - c[2]
                best = minOf(best, x * x + y * y + z * z)
            }
            // Inside a body the line may be far from the surface, but then the field is negative.
            assertTrue("$label is missing at $n of 20", sqrt(best) < s.field.step * 1.5f || s.field.sample(c[0], c[1], c[2]) < 0)
        }
    }

    @Test
    fun hugeDesignsStayWithinBudgetAndTime() {
        val random = java.util.Random(2)
        fun p() = floatArrayOf(random.nextFloat() * 28 - 14, random.nextFloat() * 14, random.nextFloat() * 28 - 14)
        val parts = List(DesignParser.MAX_PARTS) {
            Limb(FloatArray(DesignParser.MAX_LIMB_NODES * 4) { i -> if (i % 4 == 3) 0.015f + random.nextFloat() else p()[i % 4] }, 0.8f, true)
        }
        val start = cpuNanos()
        check("huge", Sculptor.build(parts, 0)!!)
        val seconds = (cpuNanos() - start) / 1e9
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
