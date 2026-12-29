package dev.inkweaver.app.content

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.paint.PreparedMeshData
import java.io.DataInputStream
import java.io.File
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperDeskPropTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private fun PreparedMeshData.triangles() = model.triangleIndices.size / 3

    @Test
    fun theDeskStaysUnderFortyThousandTriangles() {
        val w = ContractToWorldTransform.PAPER_PANEL_WIDTH_M
        val rolls = (DeskLayout.BLANKS - 1) * DeskCraft.roll(false, 0f).triangles() + DeskCraft.roll(false, 0f, loose = true).triangles() +
            DeskLayout.ROOM * DeskCraft.roll(true, 0f).triangles() + DeskCraft.roll(false, 0f).triangles() + DeskCraft.roll(true, 0f).triangles()
        val things = listOf(
            DeskCraft.tableTop(), DeskCraft.tray(), DeskCraft.backing(w, w), DeskCraft.inkstone(0f), DeskCraft.inkStick(0f),
            DeskCraft.bowl(0f), DeskCraft.brushRest(0f), DeskCraft.petal(0f), DeskCraft.sheetShadow(w),
        ).sumOf { it.triangles() }
        val legs = 4 * DeskCraft.leg(0.02f, 0.5f, 0f).triangles()
        // Every other shadow is one of these.
        val shadows = (DeskLayout.ROOM + 10) * DeskCraft.shadow(0.05f, 0.05f, 0.02f).triangles()
        val all = rolls + things + legs + shadows
        assertTrue("$all triangles", all < 40_000)
    }

    @Test
    fun aRollIsAsLongAndAsThickAsItsPlace() {
        for (sealed in listOf(false, true)) for (loose in listOf(false, true)) {
            for (p in DeskCraft.roll(sealed, 0f, loose).model.positions) {
                assertTrue("long ${p.x}", kotlin.math.abs(p.x) <= DeskLayout.ROD_HALF_M * 1.001f)
                assertTrue("thick ${hypot(p.y, p.z)}", hypot(p.y, p.z) <= DeskLayout.ROLL_R * 1.25f)
            }
        }
    }

    @Test
    fun thingsStandOnTheirFootAndWithinTheirPlace() {
        fun check(name: String, mesh: PreparedMeshData, halfX: Float, halfZ: Float) {
            val p = mesh.model.positions
            assertEquals("$name stands", 0f, p.minOf { it.y }, 0.0006f)
            for (at in p) assertTrue("$name ${at.x} ${at.z}", kotlin.math.abs(at.x) <= halfX * 1.05f && kotlin.math.abs(at.z) <= halfZ * 1.05f)
        }
        check("stone", DeskCraft.inkstone(0f), DeskCraft.STONE_HALF_X, DeskCraft.STONE_HALF_Z)
        check("bowl", DeskCraft.bowl(0f), DeskCraft.BOWL_R, DeskCraft.BOWL_R)
        check("stick", DeskCraft.inkStick(0f), 0.0115f, 0.036f)
        check("rest", DeskCraft.brushRest(0f), DeskCraft.REST_HALF_LONG, DeskCraft.REST_HALF_LONG)
    }

    @Test
    fun theBrushLiesBetweenTheFivePeaks() {
        val high = DeskCraft.PEAKS.map { it.second }
        val peaks = (1 until high.lastIndex).count { high[it] > high[it - 1] + 0.001f && high[it] > high[it + 1] + 0.001f }
        assertEquals(5, peaks)
        // The brush's underside, over the tray: nothing under its line stands higher.
        val under = 0.007f * 2f + 0.0102f - 0.0056f
        val line = DeskCraft.brushRest(0f).model.positions.filter { kotlin.math.abs(it.z) < 0.0056f }
        assertTrue(line.isNotEmpty())
        assertEquals(under, line.maxOf { it.y }, 0.006f)
    }

    @Test
    fun everyShadowFallsAwayFromTheWindowAndFadesOut() {
        val random = Random(TestSeed.value)
        repeat(50) {
            val x = 0.005f + random.nextFloat() * 0.3f
            val z = 0.005f + random.nextFloat() * 0.15f
            val high = 0.004f + random.nextFloat() * 0.06f
            val mesh = DeskCraft.shadow(x, z, high, square = 2f + random.nextFloat() * 8f).model
            var weight = 0f; var mx = 0f; var mz = 0f
            mesh.positions.forEachIndexed { i, p -> val a = mesh.colors!![i].alpha; weight += a; mx += p.x * a; mz += p.z * a }
            assertTrue("to the right", mx / weight > 0f)
            assertTrue("towards the person", mz / weight > 0f)
            val far = mesh.positions.indices.maxBy { mesh.positions[it].x }
            assertEquals("soft at its edge", 0f, mesh.colors!![far].alpha, 0f)
        }
    }

    @Test
    fun theLightIsWarmAboveCoolAsideAndLessToTheRight() {
        val left = DeskLight.on(0f, 1f, 0f, -0.9f)
        val right = DeskLight.on(0f, 1f, 0f, 0.9f)
        assertTrue("falls to the right", left[0] > right[0] * 1.15f)
        assertTrue("warm on top", left[0] > left[2])
        val away = DeskLight.on(1f, 0f, 0f, 0f)
        assertTrue("cool away from it", away[2] > away[0])
        fun bright(c: FloatArray) = sqrt(c.sumOf { (it * it).toDouble() }).toFloat()
        assertTrue(bright(DeskLight.on(0f, 1f, 0f, 0f)) > bright(away) * 1.6f)
        // The table as it is seen: its left third is lighter than its right third.
        val table = DeskCraft.tableTop().model
        fun third(of: (Float) -> Boolean) = table.positions.indices.filter { of(table.positions[it].x) }.map { table.colors!![it].red }.average()
        assertTrue(third { it < -0.35f } > third { it > 0.35f } * 1.2)
    }

    @Test
    fun twoPicturesOfAtMost1024PointsWithEveryCellWhereTheyWerePainted() {
        for (name in listOf("ink_desk_wood", "ink_desk_things")) {
            DataInputStream(File("src/main/res/drawable-nodpi/$name.png").inputStream()).use {
                it.skipBytes(16)
                assertTrue(it.readInt() <= 1024)
                assertTrue(it.readInt() <= 1024)
            }
        }
        val painted = File("../../tools/art/desk_materials.py").readText()
        for (cell in Cell.entries) {
            val line = "\"${cell.name.lowercase()}\": (${cell.left}, ${cell.top}, ${cell.wide}, ${cell.high})"
            assertTrue("$line is painted", line in painted)
        }
    }
}
