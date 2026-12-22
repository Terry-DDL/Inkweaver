package dev.inkweaver.app.form

import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailBuilderTest {
    private val a = P3(0f, 1f, 0.5f)
    private val b = P3(1f, 1.5f, 0.8f)

    private fun every(mirror: Boolean) = listOf(
        Eye(a, 0.1f, P3(-1f, 0f, 0.6f), 1, mirror),
        Spike(a, b, 0.05f, 2, mirror),
        Line(listOf(a, b, P3(1.5f, 1f, 1f)), 0.04f, 3, mirror),
        Fan(a, listOf(b, P3(0.5f, 2f, 0.5f), P3(0f, 3f, 0.5f)), 0.2f, 4, mirror),
        Curl(a, 0.2f, 30f, 60f, 5, mirror),
        Orb(a, 0.1f, 6, mirror),
    )

    @Test
    fun everyKindBuildsAndMirrorsExactly() {
        val groups = DetailBuilder.build(every(true), null)
        assertEquals(listOf(1, 2, 3, 4, 5, 6), groups.map { it.color })
        for (g in groups) {
            checkMesh("colour ${g.color}", g.mesh, 15_000)
            checkSymmetric("colour ${g.color}", g.mesh, 1e-6f)
        }
        for (g in DetailBuilder.build(every(false), null)) {
            if (g.color in listOf(1, 3, 5, 6)) checkClosed("colour ${g.color}", g.mesh)
            else assertTrue("colour ${g.color} faces out", signedVolume(g.mesh.centered()) > 0)
        }
    }

    /** Moves the mesh to its own centre, so the volume of nearly closed pieces is meaningful. */
    private fun FormMesh.centered(): FormMesh {
        val c = floatArrayOf((bounds.minX + bounds.maxX) / 2, (bounds.minY + bounds.maxY) / 2, (bounds.minZ + bounds.maxZ) / 2)
        return FormMesh(FloatArray(positions.size) { positions[it] - c[it % 3] }, normals, colors, indices, bounds)
    }

    @Test
    fun groupsByColourAndKeepsEyesApart() {
        val groups = DetailBuilder.build(
            listOf(Orb(a, 0.1f, 9, false), Orb(b, 0.1f, 8, false), Eye(a, 0.1f, b, 9, false), Spike(a, b, 0.1f, 9, false)), null,
        )
        assertEquals(listOf(9 to false, 8 to false, 9 to true), groups.map { it.color to it.eyes })
    }

    @Test
    fun eyesEndUpOnTheSurface() {
        var eyes = 0
        for (name in SCULPTED) {
            val d = design(name)
            val s = Sculptor.build(d.parts, 0)!!
            for (e in d.details.filterIsInstance<Eye>()) for (side in floatArrayOf(1f, -1f)) {
                val c = DetailBuilder.settle(e, s, side)
                assertEquals("$name eye depth", -e.radius / 4, s.field.sample(c.x, c.y, c.z * side), 0.004f)
                eyes++
            }
        }
        assertEquals(6, eyes)
    }

    @Test
    fun builtEyesSitOnTheSurface() {
        val s = Sculptor.build(design("beast").parts, 0)!!
        val fixture = design("beast").details.filterIsInstance<Eye>().first()
        val floating = Eye(P3(fixture.center.x, fixture.center.y, fixture.center.z + 0.4f), fixture.radius, fixture.look, fixture.color, true)
        for (eye in listOf(fixture, floating)) {
            val mesh = DetailBuilder.build(listOf(eye), s).single { it.eyes }.mesh
            val p = mesh.positions
            val half = mesh.vertexCount / 2
            for (n in 0..1) {
                // The first and last vertex of each eye are its poles.
                val a = n * half * 3; val b = ((n + 1) * half - 1) * 3
                val depth = s.field.sample((p[a] + p[b]) / 2, (p[a + 1] + p[b + 1]) / 2, (p[a + 2] + p[b + 2]) / 2)
                assertEquals("eye $n depth", -eye.radius / 4, depth, 0.004f)
            }
        }
    }

    @Test
    fun aMisplacedEyeStillFindsTheSurface() {
        val s = Sculptor.build(listOf(Ball(P3(0f, 1f, 0f), P3(0.5f, 0.5f, 0.5f), false, 0.1f, false)), 0)!!
        // Far away looking elsewhere, deep inside, and floating in front.
        for (c in listOf(P3(3f, 4f, 2f), P3(0f, 1f, 0f), P3(0f, 1f, 0.9f), P3(0f, 1.7f, 0f))) {
            val p = DetailBuilder.settle(Eye(c, 0.1f, P3(0f, 0f, 1f), 0, false), s, 1f)
            val r = sqrt(p.x * p.x + (p.y - 1) * (p.y - 1) + p.z * p.z)
            assertEquals(0.475f, r, 0.012f)
        }
    }

    @Test
    fun overBudgetDropsTheSmallestButKeepsEyes() {
        val lines = List(100) { Line(listOf(P3(0f, 0f, 0f), P3(0.1f + it * 0.1f, 1f, 0f), P3(0f, 2f, 1f)), 0.03f, it + 10, true) }
        val eye = Eye(a, 0.02f, b, 1, true)
        val limits = FormLimits(detailTriangles = 4000)
        val groups = DetailBuilder.build(lines + eye, null, limits)
        assertTrue(groups.sumOf { it.mesh.triangleCount } in 3000..4000)
        assertTrue(groups.any { it.eyes })
        val kept = groups.filter { !it.eyes }.map { it.color }
        assertEquals("the largest are kept", (110 - kept.size until 110).toList(), kept)
    }

    @Test
    fun degenerateDetailsAreHarmless() {
        val groups = DetailBuilder.build(
            listOf(
                Spike(a, a, 0.1f, 1, false),
                Line(listOf(a, a, a), 0.1f, 2, true),
                Line(listOf(a, b, a), 0.1f, 3, true),
                Fan(a, listOf(a, P3(0f, -0.3f, 0.5f)), 2f, 4, false),
            ),
            null,
        )
        assertEquals(listOf(3, 4), groups.map { it.color })
        for (g in groups) checkMesh("colour ${g.color}", g.mesh, 15_000)
        assertTrue(abs(groups[0].mesh.bounds.maxZ + groups[0].mesh.bounds.minZ) < 1e-6f)
    }
}
