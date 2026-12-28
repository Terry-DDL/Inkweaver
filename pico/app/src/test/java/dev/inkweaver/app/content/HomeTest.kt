package dev.inkweaver.app.content

import dev.inkweaver.app.TestSeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

class HomeTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val seed = TestSeed.value
    private val random = Random(seed)
    private val sheet = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD

    private fun any(from: Float, to: Float) = from + random.nextFloat() * (to - from)

    private fun head(x: Float, z: Float, yawDeg: Float, pitchDeg: Float): HeadView {
        val yaw = Math.toRadians(yawDeg.toDouble()); val pitch = Math.toRadians(pitchDeg.toDouble())
        return HeadView(
            x, 1.6f, z,
            (-sin(yaw) * cos(pitch)).toFloat(), sin(pitch).toFloat(), (-cos(yaw) * cos(pitch)).toFloat(),
        )
    }

    private fun near(expected: Vec3, actual: Vec3, what: String) {
        assertEquals("$what x, seed=$seed", expected.x, actual.x, 1e-3f)
        assertEquals("$what y, seed=$seed", expected.y, actual.y, 1e-3f)
        assertEquals("$what z, seed=$seed", expected.z, actual.z, 1e-3f)
    }

    @Test
    fun theSheetStandsBeforeAnyHeadAsItDidAtTheStart() {
        var home = Home()
        repeat(200) {
            val yaw = any(-180f, 180f)
            val h = head(any(-20f, 20f), any(-20f, 20f), yaw, any(-60f, 60f))
            home = Home.of(h, home)
            val at = home.toStage(sheet)
            val dx = at.x - h.x; val dz = at.z - h.z
            val flat = hypot(h.fx, h.fz)
            // Straight ahead over the ground, at the same distance and height.
            assertEquals("distance, seed=$seed", -sheet.z, hypot(dx, dz), 1e-3f)
            assertEquals("ahead, seed=$seed", -sheet.z, (dx * h.fx + dz * h.fz) / flat, 1e-3f)
            assertEquals("height, seed=$seed", sheet.y, at.y, 0f)
        }
    }

    @Test
    fun withoutHeadDataOrHeadingTheOldPlaceHolds() {
        val old = Home(3f, -4f, 110f)
        assertEquals(old, Home.of(null, old))
        val down = Home.of(head(1f, 2f, 20f, -89f), old)
        assertEquals("yaw, seed=$seed", 110f, down.yawDeg, 0f)
        assertEquals(1f, down.x, 0f)
    }

    @Test
    fun aHeadBowedDeeplyStillGivesItsHeading() {
        repeat(200) {
            val yaw = any(-179f, 179f); val pitch = any(-89.9f, 30f)
            // Turned about up, then tipped about its own right side, as a headset reports it.
            val y = Math.toRadians(yaw / 2.0); val p = Math.toRadians(pitch / 2.0)
            val h = HeadView.of(
                0f, 1.6f, 0f,
                (cos(y) * sin(p)).toFloat(), (sin(y) * cos(p)).toFloat(), (-sin(y) * sin(p)).toFloat(), (cos(y) * cos(p)).toFloat(),
            )
            assertEquals("yaw at pitch $pitch, seed=$seed", yaw, Home.of(h, Home(yawDeg = 90f)).yawDeg, 0.1f)
        }
    }

    @Test
    fun stageAndLayoutAgreeAfterAMove() {
        repeat(200) {
            val home = Home(any(-20f, 20f), any(-20f, 20f), any(-180f, 180f))
            val p = Vec3(any(-9f, 9f), any(0f, 3f), any(-9f, 9f))
            near(p, home.toLocal(home.toStage(p)), "there and back")
        }
    }

    @Test
    fun nothingJumpsWhenTheHomeMovesAndTheCarryEndsAtTheLayout() {
        repeat(200) {
            val old = Home(any(-20f, 20f), any(-20f, 20f), any(-180f, 180f))
            val new = Home(any(-20f, 20f), any(-20f, 20f), any(-180f, 180f))
            val p = Vec3(any(-9f, 9f), any(0f, 3f), any(-9f, 9f))
            near(old.toStage(p), new.toStage(new.holding(old).toStage(p)), "held")
            val end = new.holding(old, 0f)
            assertTrue("end, seed=$seed", end.x == 0f && end.z == 0f && end.yawDeg == 0f)
        }
    }

    /** The stage draws everything a fixed way off from where the head is measured. */
    @Test
    fun theSheetIsSeenAsAtTheStartThoughTheStageDrawsItElsewhere() {
        val offX = any(-0.5f, 0.5f); val offZ = any(-0.5f, 0.5f)
        // As it is first seen: at home zero, before a head at zero.
        val first = Vec3(sheet.x + offX, sheet.y, sheet.z + offZ)
        repeat(200) {
            val yaw = any(-180f, 180f)
            val h = head(any(-20f, 20f), any(-20f, 20f), yaw, any(-60f, 60f))
            val at = Home.of(h, Home(), offX, offZ).toStage(sheet)
            val drawn = Vec3(at.x + offX - h.x, at.y, at.z + offZ - h.z)
            near(first, Home(yawDeg = yaw).toLocal(drawn), "seen")
        }
    }
}
