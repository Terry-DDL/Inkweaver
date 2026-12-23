package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class MoverAnimatorTest {

    @Test
    fun craneOrbitsAtConstantRadius() {
        val base = InstancePose(x = 12f, y = 5f, z = 0f, yawRad = 0f, scale = 1.2f)
        val p0 = MoverAnimator.computePose(WorldKind.CRANE, base, index = 0, timeSec = 0f)
        val p1 = MoverAnimator.computePose(WorldKind.CRANE, base, index = 0, timeSec = 5f)
        assertEquals(12f, hypot(p0.x, p0.z), 1e-3f)
        assertEquals(12f, hypot(p1.x, p1.z), 1e-3f)
        assertNotEquals(p0.yawRad, p1.yawRad)
        assertEquals(base.scale, p1.scale, 1e-5f)
    }

    @Test
    fun butterflyDriftsAndLanternBobsInPlace() {
        val base = InstancePose(x = 2f, y = 3f, z = -4f, yawRad = 0.5f, scale = 0.8f)
        val b0 = MoverAnimator.computePose(WorldKind.BUTTERFLY, base, index = 1, timeSec = 0f)
        val b1 = MoverAnimator.computePose(WorldKind.BUTTERFLY, base, index = 1, timeSec = 1.3f)
        assertNotEquals(b0.x, b1.x)
        assertNotEquals(b0.y, b1.y)

        val l0 = MoverAnimator.computePose(WorldKind.LANTERN, base, index = 2, timeSec = 0f)
        val l1 = MoverAnimator.computePose(WorldKind.LANTERN, base, index = 2, timeSec = 2.0f)
        assertEquals(base.x, l1.x, 1e-5f)
        assertEquals(base.z, l1.z, 1e-5f)
        assertNotEquals(l0.y, l1.y)

        val staticPose = MoverAnimator.computePose(WorldKind.PINE, base, index = 0, timeSec = 4f)
        assertEquals(base, staticPose)
    }

    @Test
    fun newAnimalsStayCloseToTheirPlacesAndMoveCalmly() {
        val base = InstancePose(x = 2f, y = 1f, z = -4f, yawRad = 0.5f, scale = 1.2f)
        for (kind in listOf(WorldKind.DRAGONFLY, WorldKind.SONGBIRD, WorldKind.KOI, WorldKind.STRIPED_FISH, WorldKind.SMALL_FISH)) {
            var last = MoverAnimator.computePose(kind, base, 3, 0f)
            for (i in 1..1200) {
                val now = MoverAnimator.computePose(kind, base, 3, i * 0.05f)
                assertTrue("$kind strays", hypot(now.x - base.x, now.z - base.z) <= 0.95f)
                assertTrue("$kind hurries", hypot(now.x - last.x, now.z - last.z) / 0.05f < 0.3f)
                last = now
            }
        }
        val bird = MoverAnimator.computePose(WorldKind.SONGBIRD, base, 0, 3f)
        assertEquals("a bird only turns", base.copy(yawRad = bird.yawRad), bird)
    }

    @Test
    fun fishSwimWhereTheyLook() {
        val base = InstancePose(x = 2f, y = 1f, z = -4f, yawRad = 0.5f, scale = 1f)
        for (t in listOf(0f, 3f, 11f)) {
            val a = MoverAnimator.computePose(WorldKind.KOI, base, 0, t); val b = MoverAnimator.computePose(WorldKind.KOI, base, 0, t + 0.01f)
            assertEquals(1f, ((b.x - a.x) * sin(a.yawRad) + (b.z - a.z) * cos(a.yawRad)) / hypot(b.x - a.x, b.z - a.z), 1e-2f)
        }
    }

    @Test
    fun aSchoolTurnsAroundTheSubjectAsOneAndSwimsTheWayItLooks() {
        // Two schools: one looks along the growing angle, the other against it.
        fun school(x: Float, z: Float, yaw: Float) = List(5) { InstancePose(x + it * 0.4f, 2f + it * 0.1f, z + (it % 2) * 0.5f, yaw, 1f) }
        val along = school(9f, 2f, -0.3f); val against = school(9f, 2f, -0.3f + Math.PI.toFloat())
        val all = along + against
        val turns = MoverAnimator.schoolTurns(all)
        assertTrue("one looks each way", turns[0] > 0 && turns[5] < 0)
        for (s in listOf(0..4, 5..9)) for (t in listOf(0f, 20f, 200f)) {
            val a = s.map { MoverAnimator.computePose(WorldKind.SMALL_FISH, all[it], it, t, turns[it]) }
            val b = s.map { MoverAnimator.computePose(WorldKind.SMALL_FISH, all[it], it, t + 0.1f, turns[it]) }
            for ((n, i) in s.withIndex()) {
                assertEquals("radius", hypot(all[i].x, all[i].z), hypot(a[n].x, a[n].z), 1e-3f)
                assertEquals("height", all[i].y, a[n].y, 0f)
                assertEquals("distance in the school", hypot(all[i].x - all[s.first].x, all[i].z - all[s.first].z), hypot(a[n].x - a[0].x, a[n].z - a[0].z), 1e-3f)
                val far = hypot(b[n].x - a[n].x, b[n].z - a[n].z)
                assertTrue("swims forward", ((b[n].x - a[n].x) * sin(a[n].yawRad) + (b[n].z - a[n].z) * cos(a[n].yawRad)) / far > 0.9f)
                assertTrue("calmly: $far", far in 0.01f..0.04f)
            }
        }
    }

    @Test
    fun jellyfishDriftUpAndDownInPlace() {
        val base = InstancePose(x = 3f, y = 3f, z = -8f, yawRad = 0.2f, scale = 1f)
        val heights = (0..400).map { MoverAnimator.computePose(WorldKind.JELLYFISH, base, 1, it * 0.1f).also { p -> assertEquals(base.copy(y = p.y), p) }.y }
        assertTrue(heights.max() - 3f in 0.2f..0.3f && 3f - heights.min() in 0.2f..0.3f)
    }
}
