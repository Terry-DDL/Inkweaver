package dev.inkweaver.app.content

import dev.inkweaver.app.TestSeed
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BarFollowTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val rad = (Math.PI / 180.0).toFloat()
    private val seed = TestSeed.value

    private fun head(x: Float, y: Float, z: Float, yaw: Float, pitch: Float) = HeadView(
        x, y, z, -sin(yaw * rad) * cos(pitch * rad), sin(pitch * rad), -cos(yaw * rad) * cos(pitch * rad),
    )

    private fun Random.head() = head(
        between(-4f, 4f), between(0.9f, 1.9f), between(-4f, 4f), between(-180f, 180f), between(-65f, 50f),
    )

    private fun Random.between(a: Float, b: Float) = a + nextFloat() * (b - a)

    private fun BarFollow.settle(head: HeadView): BarPose {
        repeat(400) { step(head, 1f / 72f) }
        return step(head, 1f / 72f)
    }

    /** What the person sees: how far the bar is, and where it lies from the line of sight. */
    private fun assertInSight(head: HeadView, bar: BarPose, why: String) {
        val dx = bar.x - head.x; val dy = bar.y - head.y; val dz = bar.z - head.z
        val distance = sqrt(dx * dx + dy * dy + dz * dz)
        assertTrue("$why: distance $distance", distance in 0.5f..1.3f)
        // In the head's own frame: ahead, to the right, up.
        val flat = hypot(head.fx, head.fz)
        val rx = -head.fz / flat; val rz = head.fx / flat
        val ux = -rz * head.fy; val uy = rz * head.fx - rx * head.fz; val uz = rx * head.fy
        val ahead = dx * head.fx + dy * head.fy + dz * head.fz
        val right = atan2(dx * rx + dz * rz, ahead) / rad
        val up = atan2(dx * ux + dy * uy + dz * uz, ahead) / rad
        assertTrue("$why: right $right", abs(right) < 34f)
        assertTrue("$why: up $up", up in -40f..16f)
        // The face of the panel (its own +z) is turned to the person.
        val nx = sin(bar.yawDeg * rad) * cos(bar.pitchDeg * rad)
        val ny = -sin(bar.pitchDeg * rad)
        val nz = cos(bar.yawDeg * rad) * cos(bar.pitchDeg * rad)
        val facing = -(nx * dx + ny * dy + nz * dz) / distance
        assertTrue("$why: facing $facing", facing > 0.9f)
    }

    @Test
    fun comesIntoSightWhereverThePersonTurnsAndWalks() {
        val random = Random(seed)
        val follow = BarFollow()
        repeat(500) { n ->
            val head = random.head()
            assertInSight(head, follow.settle(head), "seed $seed turn $n")
        }
    }

    @Test
    fun standsStillWhileThePersonLooksAtItOrGlancesAbout() {
        val random = Random(seed)
        repeat(200) { n ->
            val start = random.head()
            val follow = BarFollow()
            val bar = follow.step(start, 0f)
            val dx = bar.x - start.x; val dy = bar.y - start.y; val dz = bar.z - start.z
            val length = sqrt(dx * dx + dy * dy + dz * dz)
            // Turning the eyes down onto it, and leaning towards it.
            val atIt = HeadView(start.x + 0.2f * dx, start.y + 0.2f * dy, start.z + 0.2f * dz, dx / length, dy / length, dz / length)
            val after = follow.settle(atIt)
            assertEquals("seed $seed look $n", bar.x, after.x, 1e-4f)
            assertEquals("seed $seed look $n", bar.y, after.y, 1e-4f)
            assertEquals("seed $seed look $n", bar.z, after.z, 1e-4f)
            assertTrue("seed $seed aim $n", follow.isAimedAt(atIt))
        }
    }

    @Test
    fun glidesRatherThanJumps() {
        val follow = BarFollow()
        val before = follow.step(head(0f, 1.6f, 0f, 0f, 0f), 0f)
        val next = follow.step(head(0f, 1.6f, 0f, 90f, 0f), 1f / 72f)
        assertTrue(hypot(next.x - before.x, next.z - before.z) < 0.1f)
    }

    @Test
    fun standsInSightWithoutHeadData() {
        val eye = ContractToWorldTransform.REFERENCE_EYE_WORLD
        assertInSight(head(eye.x, eye.y, eye.z, 0f, 0f), BarFollow().step(null, 0.1f), "no head data")
    }

    @Test
    fun readsTheViewFromTheHeadsTurn() {
        // A quarter turn to the left about up: the view goes along -x.
        val half = sqrt(0.5f)
        val view = HeadView.of(0f, 0f, 0f, 0f, half, 0f, half)
        assertEquals(-1f, view.fx, 1e-5f)
        assertEquals(0f, view.fy, 1e-5f)
        assertEquals(0f, view.fz, 1e-5f)
        // Tipped down about its own right: the view goes down.
        val down = HeadView.of(0f, 0f, 0f, -sin(0.25f), 0f, 0f, cos(0.25f))
        assertEquals(-0.5f / rad, asin(down.fy) / rad, 1e-3f)
    }
}
