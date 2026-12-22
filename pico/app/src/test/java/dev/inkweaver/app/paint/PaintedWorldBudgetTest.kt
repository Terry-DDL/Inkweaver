package dev.inkweaver.app.paint

import dev.inkweaver.app.content.InkStroke
import dev.inkweaver.app.content.PaperPoint
import dev.inkweaver.app.content.StrokeToFormAdapter
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.FormLimits
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaintedWorldBudgetTest {

    @Test
    fun worldPlusInflatedDrawingStaysUnderBudget() {
        val world = BlueGreenWorldBuilder.build()
        val strokes = listOf(
            InkStroke(1L, listOf(PaperPoint(-0.2f, -0.1f), PaperPoint(0.2f, -0.1f), PaperPoint(0.2f, 0.15f), PaperPoint(-0.2f, 0.15f), PaperPoint(-0.2f, -0.1f))),
            InkStroke(2L, listOf(PaperPoint(-0.05f, 0.02f), PaperPoint(0.05f, 0.02f))),
        )
        val inflated = FormEngine.inflate(StrokeToFormAdapter.toFormStrokes(strokes), FormLimits(inflatedTriangles = 12_000))
        assertNotNull(inflated)
        val batches = FormPainter.paintInflated(inflated!!)
        val sculpTris = batches.sumOf { it.triangles }
        val steady = world.steadyWorldTris + sculpTris
        val peak = steady * 2 + world.waterBloomOverlayTris

        assertTrue("Expected steady tris <= 120,000, got $steady (world=${world.steadyWorldTris}, sculp=$sculpTris)", steady <= 120_000)
        assertTrue("Expected peak bloom <= 175,000, got $peak", peak <= 175_000)
        batches.forEachIndexed { idx, b -> validateBatch(b, "inflated[$idx]") }
    }

    @Test
    fun worldPlusEveryBundledDesignStaysUnderBudget() {
        val world = BlueGreenWorldBuilder.build()
        val limits = FormLimits(sculptureTriangles = 16_000, detailTriangles = 10_000)
        for (name in listOf("beast", "bird", "fish", "land")) {
            val stream = javaClass.classLoader!!.getResourceAsStream("form/design-$name.json")
            assertNotNull("Missing fixture form/design-$name.json", stream)
            val json = stream!!.bufferedReader().use { it.readText() }
            val parsed = DesignParser.parse(json)
            assertTrue("Failed to parse $name: $parsed", parsed is DesignResult.Success)
            val design = (parsed as DesignResult.Success).design
            val built = FormEngine.build(design, seed = 101L, limits = limits)
            val batches = FormPainter.paintBuiltForm(design, built)
            val sculpTris = batches.sumOf { it.triangles }
            val steady = world.steadyWorldTris + sculpTris
            assertTrue("$name steady tris=$steady exceeds 120,000", steady <= 120_000)
            batches.forEachIndexed { idx, b -> validateBatch(b, "$name[$idx]") }
        }
    }

    private fun validateBatch(b: PaintedBatch, label: String) {
        val vc = b.positions.size / 3
        assertTrue("$label empty", b.triangles > 0)
        assertEquals(vc * 2, b.uvs.size, "$label uvs")
        assertEquals(vc * 4, b.colors.size, "$label colors")
        assertEquals(vc * 4, b.inkColors.size, "$label inkColors")
        for (v in b.positions) assertTrue("$label position non-finite", v.isFinite())
        for (u in b.uvs) assertTrue("$label uv non-finite", u.isFinite())
        for (c in b.colors) assertTrue("$label color out of 0..1: $c", c in 0f..1f)
        for (c in b.inkColors) assertTrue("$label inkColor out of 0..1: $c", c in 0f..1f)
        for (i in b.indices) assertTrue("$label index $i out of 0..${vc - 1}", i in 0 until vc)
    }

    private fun assertEquals(expected: Int, actual: Int, label: String) {
        assertTrue("$label mismatch: expected $expected got $actual", expected == actual)
    }
}
