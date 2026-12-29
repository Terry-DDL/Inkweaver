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

    /** Position in the camera's own view: right, up, forward. */
    private fun seen(h: HeadView, p: Vec3): Vec3 {
        val dx = p.x - h.x; val dy = p.y - h.y; val dz = p.z - h.z
        val ux = -h.rz * h.fy; val uy = h.rz * h.fx - h.rx * h.fz; val uz = h.rx * h.fy
        return Vec3(dx * h.rx + dz * h.rz, dx * ux + dy * uy + dz * uz, dx * h.fx + dy * h.fy + dz * h.fz)
    }

    private fun camera(x: Float, y: Float, z: Float, yawDeg: Float, pitchDeg: Float): HeadView {
        val a = Math.toRadians(yawDeg / 2.0); val b = Math.toRadians(pitchDeg / 2.0)
        return HeadView.of(
            x, y, z,
            (cos(a) * sin(b)).toFloat(), (sin(a) * cos(b)).toFloat(), (-sin(a) * sin(b)).toFloat(), (cos(a) * cos(b)).toFloat(),
        )
    }

    private fun drawn(home: Home, p: Vec3, offX: Float, offZ: Float) = home.toStage(p).let { Vec3(it.x + offX, it.y, it.z + offZ) }

    /** Wherever a still camera has gone and however it looks, each point is seen as at the first start. */
    @Test
    fun aStillCameraSeesTheWholePlaceAsAtTheStart() {
        repeat(200) {
            val offX = any(-0.5f, 0.5f); val offZ = any(-0.5f, 0.5f)
            val eye = any(1f, 2f)
            val start = camera(0f, eye, 0f, 0f, 0f)
            val h = camera(any(-20f, 20f), any(-3f, 9f), any(-20f, 20f), any(-180f, 180f), any(-89f, 89f))
            val home = Home.of(h, Home(), offX, offZ, eye)
            for (p in listOf(sheet, Vec3(any(-9f, 9f), 0f, any(-9f, 9f)), Vec3(any(-2f, 2f), any(0f, 3f), any(-2f, 2f)))) {
                near(seen(start, drawn(Home(), p, offX, offZ)), seen(h, drawn(home, p, offX, offZ)), "seen")
            }
        }
    }

    @Test
    fun aHeadThatMovesGetsNoTiltAndAStillOneIsKnown() {
        val still = HeadStill(); val worn = HeadStill()
        repeat(200) {
            still.step(camera(1f, 2f, 3f, 40f, -30f), 0.011f)
            // A head held as quietly as one can: a millimetre and a tenth of a degree.
            worn.step(camera(1f + any(-0.001f, 0.001f), 1.6f, 3f, 40f + any(-0.1f, 0.1f), -30f + any(-0.1f, 0.1f)), 0.011f)
        }
        assertTrue("seed=$seed", still.still)
        assertTrue("seed=$seed", !worn.still)
        val home = WayHome().arrive(camera(0f, 2.5f, 0f, 0f, -30f), worn.still, Home(), 0f, 0f, 1.6f)
        assertEquals("seed=$seed", 0f, home.pitchDeg, 0f)
        assertEquals("seed=$seed", 0f, home.y, 0f)
    }

    @Test
    fun aTiltedPlaceRestsWithTheLookAndComesLevelSoftlyWhenItMoves() {
        repeat(50) {
            val pitch = any(5f, 80f) * if (random.nextBoolean()) 1f else -1f
            val look = camera(any(-5f, 5f), any(0f, 4f), any(-5f, 5f), any(-180f, 180f), pitch)
            val way = WayHome()
            var home = way.arrive(look, true, Home(), 0.2f, -0.1f, 1.65f)
            repeat(30) { assertTrue("rests, seed=$seed", way.level(look, 0.1f) == null) }
            val moved = camera(look.x, look.y, look.z + 0.1f, 0f, 0f)
            var frames = 0
            while (true) {
                val next = way.level(moved, 1f / 90f) ?: break
                assertTrue("soft, seed=$seed", kotlin.math.abs(next.pitchDeg - home.pitchDeg) < 0.5f)
                home = next
                assertTrue("ends, seed=$seed", ++frames < 900)
            }
            assertEquals("level, seed=$seed", 0f, home.pitchDeg, 1e-3f)
        }
    }

    @Test
    fun nothingJumpsWhenATiltedHomeMoves() {
        fun any() = Home(this.any(-9f, 9f), this.any(-9f, 9f), this.any(-180f, 180f), this.any(-3f, 3f), this.any(-80f, 80f))
        repeat(200) {
            val old = any(); val new = any()
            val p = Vec3(this.any(-9f, 9f), this.any(0f, 3f), this.any(-9f, 9f))
            near(old.toStage(p), new.toStage(new.holding(old).toStage(p)), "held")
            // The entity is turned by the quaternion: it has to agree with the numbers.
            val (qx, qy, qz, qw) = new.holding(old).quaternion().let { listOf(it[0], it[1], it[2], it[3]) }
            val tx = 2f * (qy * p.z - qz * p.y); val ty = 2f * (qz * p.x - qx * p.z); val tz = 2f * (qx * p.y - qy * p.x)
            val turned = Vec3(p.x + qw * tx + qy * tz - qz * ty, p.y + qw * ty + qz * tx - qx * tz, p.z + qw * tz + qx * ty - qy * tx)
            val held = new.holding(old)
            near(held.toStage(p), Vec3(turned.x + held.x, turned.y + held.y, turned.z + held.z), "quaternion")
        }
    }

    @Test
    fun theDeskOfAStillCameraStandsAsAtTheStart() {
        repeat(100) {
            val desk = DeskHeight()
            val first = any(1f, 1.9f)
            repeat(10) { desk.step(first, 0.1f, false) }
            desk.take(any(0.9f, 2f))
            desk.takeAsAtStart()
            assertEquals("seed=$seed", first, desk.eye, 1e-4f)
        }
    }
}
