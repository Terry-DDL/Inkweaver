package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import kotlin.math.hypot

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
}
