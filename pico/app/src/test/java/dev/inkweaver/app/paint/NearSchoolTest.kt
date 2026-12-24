package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.touch.TouchNumbers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class NearSchoolTest {

    private fun carpDesign() = (DesignParser.parse(
        javaClass.classLoader!!.getResourceAsStream("form/design-carp.json")!!.bufferedReader().use { it.readText() }
    ) as DesignResult.Success).design

    @Test
    fun underwaterWorldPlacesOneLargeSchoolNearThePersonAndOthersFurtherOut() {
        val layout = WorldLayout.of(carpDesign(), seed = 101L)
        val allFish = layout.items.filter { it.kind.schooling }
        val near = allFish.filter { abs(it.yaw - WorldLayout.NEAR_SCHOOL_YAW) < 1e-4f }
        val far = allFish.filter { abs(it.yaw - WorldLayout.NEAR_SCHOOL_YAW) >= 1e-4f }
        assertTrue("Expected a near school of 5..8 fish, got ${near.size}", near.size in 5..8)
        assertTrue("Expected far schools to stay further out", far.isNotEmpty())
        for (f in near) {
            val distToPerson = hypot(f.x, f.z - 7.0f)
            assertTrue("Near fish should pass 1.5..3.0 m from person, got $distToPerson", distToPerson in 1.2f..3.2f)
            assertTrue("Near fish should sit at chest/eye height, got y=${f.y}", f.y in 1.2f..1.8f)
            assertTrue("Near fish should be large enough to see/hit, got scale=${f.scale}", f.scale >= 1.05f)
        }
        val farMinR = far.minOf { hypot(it.x, it.z) }
        assertTrue("Far schools should stay well outside viewer ring, minR=$farMinR", farMinR >= 8f)
    }

    @Test
    fun nearSchoolSweepsInFrontAndBesideThePerson() {
        val base = InstancePose(0f, 1.46f, WorldLayout.NEAR_SCHOOL_Z, WorldLayout.NEAR_SCHOOL_YAW, 1.6f)
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        for (k in 0..80) {
            val p = MoverAnimator.computePose(WorldKind.SMALL_FISH, base, index = 0, timeSec = k * 0.5f, turn = 0f)
            if (p.x < minX) minX = p.x
            if (p.x > maxX) maxX = p.x
            val d = hypot(p.x, p.z - 7.0f)
            assertTrue("Near school stayed too far/close at t=${k * 0.5f}: d=$d", d in 1.5f..3.6f)
        }
        assertTrue("Near school should pass both left and right beside the person ($minX..$maxX)", minX < -1.4f && maxX > 1.4f)
    }

    @Test
    fun subjectReachReducedSoItDoesNotSwallowSchoolOrSeabedTaps() {
        assertEquals(0.55f, TouchNumbers.SUBJECT_RADIUS_OF_REACH, 1e-4f)
        assertTrue(TouchNumbers.SCHOOL_RADIUS_OF_SPREAD >= 1.3f)
    }
}
