package dev.inkweaver.app.form

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-48: tapered and shifted boxes, sharp QEF edges, small-gap closing, and backward compatibility. */
class TaperedShapesTest {

    private fun parse(json: String): FormDesign = (DesignParser.parse(json) as DesignResult.Success).design

    private fun maxY(m: FormMesh): Float = (1 until m.positions.size step 3).maxOf { m.positions[it] }
    private fun minY(m: FormMesh): Float = (1 until m.positions.size step 3).minOf { m.positions[it] }

    private fun widthAtY(m: FormMesh, yLo: Float, yHi: Float, axis: Int): Pair<Float, Float>? {
        var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE; var found = 0
        var i = 0
        while (i < m.positions.size) {
            val y = m.positions[i + 1]
            if (y in yLo..yHi) {
                val v = m.positions[i + axis]
                lo = min(lo, v); hi = max(hi, v); found++
            }
            i += 3
        }
        return if (found == 0) null else lo to hi
    }

    @Test
    fun parserReadsAndClampsTaperAndShiftAndKeepsStraightDefaults() {
        val d = parse(
            """{"kind":"object","parts":[
                {"k":"box","c":[0,1,0],"s":[1,1,1],"tx":2.5,"tz":-0.5,"sx":99,"sz":-99},
                {"k":"box","c":[3,1,0],"s":[1,1,1]}
            ]}""",
        )
        val tapered = d.parts[0] as Box
        assertTrue(tapered.hasTaper)
        assertEquals(1f, tapered.taperX, 0f)
        assertEquals(0f, tapered.taperZ, 0f)
        assertEquals(4f, tapered.shiftX, 0f)
        assertEquals(-4f, tapered.shiftZ, 0f)
        assertEquals(0f, tapered.round, 0f)
        assertEquals(0.03f, tapered.blend, 1e-4f)

        val straight = d.parts[1] as Box
        assertFalse(straight.hasTaper)
        assertEquals(0.04f, straight.round, 1e-4f)
        assertEquals(0.12f, straight.blend, 1e-4f)
    }

    @Test
    fun sixTaperedBuiltShapesHaveCleanFacesSharpPeaksAndStayInBudget() {
        val samples = listOf(
            // Pyramid (narrows to point in x and z)
            """{"kind":"object","parts":[{"k":"box","c":[0,1.0,0],"s":[1.0,1.0,1.0],"tx":1,"tz":1,"r":0,"b":0.01}]}""",
            // Wedge / ridge prism (narrows in z to an edge)
            """{"kind":"object","parts":[{"k":"box","c":[0,0.8,0],"s":[1.2,0.8,0.9],"tx":0,"tz":1,"r":0,"b":0.01}]}""",
            // Sheared crystal leaning +X
            """{"kind":"object","parts":[{"k":"box","c":[0,1.2,0],"s":[0.5,1.2,0.5],"tx":0.6,"tz":0.6,"sx":0.9,"sz":0.2,"r":0,"b":0.01}]}""",
            // Base + gable top with small 0.14 m gap closed automatically
            """{"kind":"object","parts":[
                {"k":"box","c":[0,0.7,0],"s":[1.1,0.7,0.8],"r":0,"b":0.02},
                {"k":"box","c":[0,2.04,0],"s":[1.3,0.5,0.95],"tx":0,"tz":1,"r":0,"b":0.02}
            ]}""",
            // Rotated tapered spire on pedestal
            """{"kind":"object","parts":[
                {"k":"box","c":[0,0.5,0],"s":[0.6,0.5,0.6],"r":0,"b":0.02},
                {"k":"box","c":[0,1.8,0],"s":[0.55,0.8,0.55],"tx":1,"tz":1,"yaw":45,"r":0,"b":0.02}
            ]}""",
            // Stepped tapered pair joined horizontally
            """{"kind":"object","parts":[
                {"k":"box","c":[0,1.0,0],"s":[0.8,1.0,0.7],"tx":0.2,"tz":0.2,"r":0,"b":0.02},
                {"k":"box","c":[1.4,0.9,0],"s":[0.5,0.6,0.4],"tx":0.8,"r":0,"b":0.02}
            ]}""",
        )
        val limits = FormLimits()
        for ((idx, json) in samples.withIndex()) {
            val d = parse(json)
            val s = Sculptor.build(d.parts, 0x336699, limits)
            assertNotNull("sample $idx failed to build", s)
            val mesh = s!!.mesh
            assertTrue("sample $idx over budget: ${mesh.triangleCount}", mesh.triangleCount <= limits.sculptureTriangles)
            assertTrue("sample $idx empty", mesh.triangleCount > 20)
            for (v in mesh.positions) assertTrue("non-finite vertex in $idx", v.isFinite())
        }
        // Check pyramid narrows cleanly toward top and reaches near y = 2.0.
        val pyr = Sculptor.build(parse(samples[0]).parts, 0x336699, limits)!!.mesh
        val botW = widthAtY(pyr, 0.0f, 0.2f, 0)!!
        val topW = widthAtY(pyr, 1.7f, 2.05f, 0)!!
        assertTrue("pyramid should narrow at top: bot=${botW.second - botW.first} top=${topW.second - topW.first}", (topW.second - topW.first) < (botW.second - botW.first) * 0.35f)
        assertTrue("sharp pyramid apex should reach near 2.0, got ${maxY(pyr)}", maxY(pyr) > 1.88f)

        // Check sheared crystal top shifts strongly toward +X.
        val cry = Sculptor.build(parse(samples[2]).parts, 0x336699, limits)!!.mesh
        val cBot = widthAtY(cry, 0.0f, 0.3f, 0)!!
        val cTop = widthAtY(cry, 2.0f, 2.45f, 0)!!
        assertTrue("sheared crystal top did not shift +X: bot=$cBot top=$cTop", (cTop.first + cTop.second) * 0.5f > (cBot.first + cBot.second) * 0.5f + 0.5f)
    }

    @Test
    fun closeSmallGapsSeatsUpperAndSmallerPartsWithoutMovingGroundOrWideGaps() {
        val base = Box(P3(0f, 0.5f, 0f), P3(1f, 0.5f, 1f), 0f, 0f, 0.02f, false) // y: 0..1
        val roofWithSmallGap = Box(P3(0f, 1.62f, 0f), P3(1.1f, 0.5f, 1.1f), 0f, 0f, 0.02f, false, taperZ = 1f) // y: 1.12..2.12 (gap 0.12)
        val wideFloat = Box(P3(0f, 3.4f, 0f), P3(0.4f, 0.4f, 0.4f), 0f, 0f, 0.02f, false) // y: 3.0..3.8 (gap > 0.25)
        val joined = Sculptor.closeSmallGaps(listOf(base, roofWithSmallGap, wideFloat))
        val bAfter = joined[0] as Box
        val rAfter = joined[1] as Box
        val wAfter = joined[2] as Box
        assertEquals("ground part moved", base.center.y, bAfter.center.y, 1e-4f)
        assertTrue("roof should drop into base: topBase=1.0 botRoof=${rAfter.center.y - rAfter.half.y}", (rAfter.center.y - rAfter.half.y) <= 1.0f)
        assertEquals("wide gap must stay open", wideFloat.center.y, wAfter.center.y, 1e-4f)
    }

    @Test
    fun oldFixturesKeepStraightZeroTaperPath() {
        for (name in listOf("weathervane", "seesaw", "gramophone")) {
            val json = javaClass.classLoader!!.getResourceAsStream("interact/$name.json")!!.bufferedReader().use { it.readText() }
            val d = parse(json)
            for (p in d.parts) if (p is Box) assertFalse("$name unexpectedly tapered", p.hasTaper)
            val s = Sculptor.build(d.parts, d.skin.tint)
            assertNotNull(name, s)
            assertTrue(name, minY(s!!.mesh) < maxY(s.mesh))
        }
    }

    @Test
    fun ridgeJoinGapClosesWhenRenderedInSculptor() {
        val d = parse(
            """{"kind":"object","parts":[
                {"k":"box","c":[0,0.6,0],"s":[1.0,0.6,0.7],"r":0,"b":0.02},
                {"k":"box","c":[0,1.88,0],"s":[1.15,0.5,0.85],"tz":1,"r":0,"b":0.02}
            ]}""",
        )
        // Gap between y=1.20 and y=1.38 is 0.18 m -> must fuse into one continuous mesh (no gap slice).
        val s = Sculptor.build(d.parts, 0x775533)!!
        val mid = widthAtY(s.mesh, 1.18f, 1.32f, 0)
        assertNotNull("expected joined solid band between base and wedge", mid)
        assertTrue("expected non-zero width in joined band", abs(mid!!.second - mid.first) > 1.0f)
    }
}
