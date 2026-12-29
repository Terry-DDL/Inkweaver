package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.Ridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

class PaperLandTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val centreZ = -7f
    private val seed get() = TestSeed.value
    private val land by lazy { PaperLand(seed, centreZ).build() }

    /** Every corner as the one who sits has it: x, y, z, r, g, b, a. */
    private fun corners(part: InkPart): List<FloatArray> {
        val m = land.getValue(part)
        val z = if (part == InkPart.WATER) 0f else centreZ
        return List(m.vertices) {
            floatArrayOf(
                m.positions[it * 3], m.positions[it * 3 + 1], m.positions[it * 3 + 2] + z,
                m.colors[it * 4], m.colors[it * 4 + 1], m.colors[it * 4 + 2], m.colors[it * 4 + 3],
            )
        }
    }

    private fun bearing(v: FloatArray) = abs(atan2(v[0], -v[2]))

    /** Every triangle is drawn once, in the step of the direction in which it lies. */
    @Test
    fun theStepsOfDirectionKeepEveryTriangle() {
        for ((part, m) in land) {
            fun triangles(mesh: InkMesh) = List(mesh.triangles) { t ->
                List(3) { val v = mesh.indices[t * 3 + it]
                    mesh.positions.copyOfRange(v * 3, v * 3 + 3).toList() + mesh.colors.copyOfRange(v * 4, v * 4 + 4).toList()
                }
            }
            val pieces = m.byBand()
            for ((band, piece) in pieces) for (t in triangles(piece)) {
                val x = t.fold(0f) { s, v -> s + v[0] }; val z = t.fold(0f) { s, v -> s + v[2] }
                assertEquals("$part seed=$seed", band, PaperPlaceTones.band(x, z))
            }
            assertEquals("$part seed=$seed", triangles(m).groupingBy { it }.eachCount(), pieces.values.flatMap { triangles(it) }.groupingBy { it }.eachCount())
        }
    }

    @Test
    fun itCostsNoMoreThanIsGiven() {
        val before = 32 * 16 * 2 + 48 * 8 * 2 + Ridges.build(Ridge.PEAKS, MoodPalette.DAWN, seed, detail = 0.3f).sumOf { it.triangles }
        val now = 44 * 22 * 2 + 48 * 8 * 2 + land.values.sumOf { it.triangles }
        assertTrue("$before to $now triangles, seed=$seed", now - before <= 25_000)
        // Sky and floor, and one draw a part, against sky, floor and five ranges.
        assertTrue(2 + InkPart.entries.size - 7 <= 6)
        for ((part, m) in land) {
            assertTrue("$part, seed=$seed", m.triangles > 0 && (0 until m.triangles * 3).all { m.indices[it] < m.vertices })
        }
    }

    @Test
    fun theWholeWaitingPlaceStaysUnderItsTriangles() {
        for (one in listOf(seed, PaperPlace.SEED) + List(200) { seed + 1 + it }) {
            val all = 44 * 22 * 2 + 48 * 8 * 2 + PaperLand(one, centreZ).build().values.sumOf { it.triangles }
            assertTrue("$all triangles, seed=$one", all <= 25_000)
        }
    }

    @Test
    fun nothingComesNearOrBeforeTheSheet() {
        for (part in InkPart.entries) for (v in corners(part)) {
            assertTrue("$part ${hypot(v[0], v[2])} m, seed=$seed", v[6] == 0f || hypot(v[0], v[2]) >= 5.99f)
        }
        // The cliffs and their pines stand left and right only.
        val deep = PaperPlaceTones.linear(PaperPlaceTones.DEEP)
        val cliffs = corners(InkPart.NEAR).filter { it[3] == deep[0] && it[6] > 0.3f }
        assertTrue("seed=$seed", cliffs.any { it[0] < 0f } && cliffs.any { it[0] > 0f })
        assertTrue("seed=$seed", cliffs.none { bearing(it) < 0.75f })
    }

    @Test
    fun itIsInkOnPaperWithOneTouchOfRed() {
        val paper = PaperPlaceTones.linear(0xF0E6D2)
        var red = 0
        for (part in InkPart.entries) for (v in corners(part)) {
            if (v[3] > v[4] * 1.8f) red++
            else {
                assertTrue("$part colour, seed=$seed", v[3] >= v[4] && v[4] >= v[5] && v[5] > v[3] * 0.65f)
                assertTrue("$part brighter than the sheet, seed=$seed", v[3] < paper[0] && v[4] < paper[1])
            }
        }
        assertEquals("seed=$seed", 4, red)
    }

    @Test
    fun aThirdOfTheCircleStaysBare() {
        fun ink(part: InkPart, from: Float, to: Float) =
            corners(part).filter { bearing(it) in from..to }.map { it[6] }.average()
        for (part in listOf(InkPart.MIDDLE, InkPart.NEAR)) {
            assertEquals("$part behind, seed=$seed", 0.0, ink(part, 2.45f, 3.2f), 0.001)
            assertTrue("$part ahead, seed=$seed", ink(part, 0f, 1.5f) > 0.05)
        }
    }

    @Test
    fun theCrestsAreTheWorldsOwn() {
        for (batch in Ridges.build(Ridge.PEAKS, MoodPalette.DAWN, seed, detail = 1f)) {
            val line = PaperLand.Skyline.of(batch)
            val p = batch.positions
            val top = (0 until p.size / 3).maxBy { p[it * 3 + 1] }
            val there = line.at(atan2(p[top * 3], -p[top * 3 + 2]))
            assertTrue("$there of ${p[top * 3 + 1]} m, seed=$seed", there > p[top * 3 + 1] * 0.85f && there <= p[top * 3 + 1] * 1.001f)
        }
    }
}
