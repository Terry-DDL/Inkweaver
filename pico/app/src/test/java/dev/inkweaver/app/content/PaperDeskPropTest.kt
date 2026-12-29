package dev.inkweaver.app.content

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.paint.PreparedMeshData
import java.io.DataInputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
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
    fun aShadowOfAThingAskewTurnsItsFootAndNotTheWindow() {
        val random = Random(TestSeed.value)
        repeat(50) {
            val turn = random.nextFloat() * 3f - 1.5f
            val long = 0.06f + random.nextFloat() * 0.1f
            val high = 0.004f + random.nextFloat() * 0.03f
            val mesh = DeskCraft.shadow(long, long * 0.15f, high, square = 2f, turn = turn).model
            var weight = 0f; var mx = 0f; var mz = 0f
            mesh.positions.forEachIndexed { i, p -> val a = mesh.colors!![i].alpha; weight += a; mx += p.x * a; mz += p.z * a }
            mx /= weight; mz /= weight
            assertTrue("falls right and near, turn=$turn", mx > 0f && mz > 0f)
            // Two soft ovals of four rings each; the outermost ring of the wide one is its shape.
            val one = mesh.positions.size / 8
            val rim = mesh.positions.subList(3 * one, 4 * one)
            val cx = rim.map { it.x }.average().toFloat(); val cz = rim.map { it.z }.average().toFloat()
            var xx = 0f; var zz = 0f; var xz = 0f
            rim.forEach { xx += (it.x - cx) * (it.x - cx); zz += (it.z - cz) * (it.z - cz); xz += (it.x - cx) * (it.z - cz) }
            assertEquals("lies as the thing does", turn, 0.5f * atan2(2f * xz, xx - zz), 0.05f)
        }
        // The mountain's ridge, measured on the mountain.
        val ridge = DeskCraft.brushRest(0f).model.positions
        val xz = ridge.sumOf { (it.x * it.z).toDouble() }
        val xx = ridge.sumOf { (it.x * it.x - it.z * it.z).toDouble() }
        assertEquals(DeskCraft.REST_TURN, (0.5 * kotlin.math.atan2(2 * xz, xx)).toFloat(), 0.1f)
    }

    /** As the desk lays it: turned a quarter turn for each step of [RollPose.along] about the upright. */
    @Test
    fun aLaidRollIsLitFromTheSideOfTheWindow() {
        val places = (0 until DeskLayout.BLANKS).map { DeskLayout.blankSlot(it) } +
            (0 until DeskLayout.ROOM).map { DeskLayout.finishedSlot(it, DeskLayout.ROOM) }
        for (place in places) {
            val yaw = (PI / 2 * place.along).toFloat()
            val mesh = DeskCraft.roll(sealed = false, atX = place.x).model
            var left = 0f; var right = 0f; var ofLeft = 0; var ofRight = 0
            mesh.positions.forEachIndexed { i, p ->
                val x = p.x * cos(yaw) + p.z * sin(yaw)
                val c = mesh.colors!![i]
                val bright = c.red + c.green + c.blue
                if (x < -0.6f * DeskLayout.ROLL_R) { left += bright; ofLeft++ }
                if (x > 0.6f * DeskLayout.ROLL_R) { right += bright; ofRight++ }
            }
            assertTrue("$place: ${left / ofLeft} left, ${right / ofRight} right", left / ofLeft > right / ofRight * 1.1f)
        }
    }

    /** Only front faces are drawn: whatever one sees of the bowl first has to show its front. */
    @Test
    fun noLipOfTheBowlIsHidden() {
        val random = Random(TestSeed.value)
        val mesh = DeskCraft.bowl(0f).model
        val p = mesh.positions
        val triangles = mesh.triangleIndices.chunked(3)
        var seen = 0; var backs = 0
        repeat(600) {
            // An eye above the desk, and a point of the bowl it looks at.
            val around = random.nextFloat() * 2f * PI.toFloat()
            val far = 0.15f + random.nextFloat() * 0.5f
            val eye = floatArrayOf(far * cos(around), 0.06f + random.nextFloat() * 0.6f, far * sin(around))
            val (a, b, c) = triangles[random.nextInt(triangles.size)]
            val to = floatArrayOf((p[a].x + p[b].x + p[c].x) / 3f, (p[a].y + p[b].y + p[c].y) / 3f, (p[a].z + p[b].z + p[c].z) / 3f)
            val ray = FloatArray(3) { to[it] - eye[it] }
            var nearest = Float.MAX_VALUE; var front = true
            for ((i, j, k) in triangles) {
                val u = floatArrayOf(p[j].x - p[i].x, p[j].y - p[i].y, p[j].z - p[i].z)
                val v = floatArrayOf(p[k].x - p[i].x, p[k].y - p[i].y, p[k].z - p[i].z)
                val n = cross(u, v)
                val across = dot(n, ray)
                if (abs(across) < 1e-12f) continue
                val start = floatArrayOf(eye[0] - p[i].x, eye[1] - p[i].y, eye[2] - p[i].z)
                val t = -dot(n, start) / across
                if (t <= 0f || t >= nearest) continue
                val w = FloatArray(3) { start[it] + ray[it] * t }
                val s = dot(cross(w, v), n) / dot(n, n)
                val r = dot(cross(u, w), n) / dot(n, n)
                if (s >= 0f && r >= 0f && s + r <= 1f) { nearest = t; front = across < 0f }
            }
            if (nearest < Float.MAX_VALUE) { seen++; if (!front) backs++ }
        }
        assertTrue("$seen seen", seen > 500)
        // The foot is open underneath and the water meets the wall: a ray may slip through there.
        assertTrue("$backs of $seen show their back", backs <= seen / 100)
    }

    private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    private fun cross(a: FloatArray, b: FloatArray) =
        floatArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])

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
