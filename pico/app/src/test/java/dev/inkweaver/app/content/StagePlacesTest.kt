package dev.inkweaver.app.content

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.touch.HandRay
import dev.inkweaver.app.touch.minus
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.hypot
import kotlin.random.Random

class StagePlacesTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val seed = TestSeed.value
    private val random = Random(seed)

    private fun any(from: Float, to: Float) = from + random.nextFloat() * (to - from)

    /** Never near nothing: a sign that is wrong has to show. */
    private fun aside() = any(0.1f, 0.5f) * if (random.nextBoolean()) 1f else -1f

    /** A home turned by each of the brief's angles, tipped by 5 degrees and moved, and the offset it is seen with. */
    private fun cases(check: (Home, StageOff) -> Unit) = repeat(50) {
        for (yaw in listOf(2f, 45f, 109f, 180f, any(-180f, 180f))) {
            val home = Home(any(-20f, 20f), any(-20f, 20f), yaw, any(-1f, 1f), pitchDeg = 5f)
            check(home, StageOff(aside(), aside()))
        }
    }

    private fun near(x: Float, y: Float, z: Float, at: P3, what: String) {
        assertEquals("$what x, seed=$seed", x, at.x, 1e-3f)
        assertEquals("$what y, seed=$seed", y, at.y, 1e-3f)
        assertEquals("$what z, seed=$seed", z, at.z, 1e-3f)
    }

    private fun somewhere() = Vec3(any(-3f, 3f), any(0f, 2f), any(-3f, 3f))

    @Test
    fun theOffsetIsReadFromWhereTheHomesRootIsTold() = cases { home, off ->
        val read = StageOff.of(P3(home.x + off.x, home.y, home.z + off.z), home)
        assertEquals("seed=$seed", off.x, read.x, 1e-3f)
        assertEquals("seed=$seed", off.z, read.z, 1e-3f)
        assertEquals(StageOff(), StageOff.of(null, home))
    }

    @Test
    fun aPlaceOfTheHomeGoesToTrackedAndBack() = cases { home, off ->
        val p = somewhere()
        val s = home.toStage(p)
        val tracked = off.tracked(ScenePoint(s.x, s.y, s.z))
        near(s.x + off.x, s.y, s.z + off.z, tracked, "tracked")
        val back = off.scene(tracked)
        near(s.x, s.y, s.z, P3(back.x, back.y, back.z), "scene")
        val own = off.inHome(home, tracked)
        near(p.x, p.y, p.z, P3(own.x, own.y, own.z), "home")
    }

    @Test
    fun whatHangsUnderByHeadIsSeenAtItsOwnNumbers() = cases { _, off ->
        val p = somewhere()
        val under = off.byHead()
        near(p.x, p.y, p.z, off.tracked(ScenePoint(under.x + p.x, p.y, under.z + p.z)), "seen")
    }

    /**
     * A person looks down at a place on the ground; the view tells a point of that look in scene metres. The line goes to
     * the place. Before, the offset was added to the eyes and left out of the point, and the line went elsewhere.
     */
    @Test
    fun theBrushsLineReachesTheGroundThatIsPointedAt() = cases { _, off ->
        val eyes = P3(any(-2f, 2f), any(1.1f, 1.9f), any(-2f, 2f))
        val to = P3(eyes.x + any(-2f, 2f), 0f, eyes.z - any(1f, 3f))
        val share = 0.6f
        val view = ScenePoint(
            eyes.x + (to.x - eyes.x) * share - off.x,
            eyes.y + (to.y - eyes.y) * share,
            eyes.z + (to.z - eyes.z) * share - off.z,
        )
        val hit = lineOnGround(HandRay(eyes, off.tracked(view) - eyes), Land.FLAT)!!
        near(to.x, 0f, to.z, hit, "line")

        val wrongEyes = P3(eyes.x + off.x, eyes.y, eyes.z + off.z)
        val wrong = lineOnGround(HandRay(wrongEyes, P3(view.x, view.y, view.z) - wrongEyes), Land.FLAT)!!
        // It missed by (2 / share - 1) offsets: 2.3 of them here, 60 cm with the 25.6 cm that was measured.
        assertEquals("old miss, seed=$seed", (2f / share - 1f) * hypot(off.x, off.z), hypot(wrong.x - to.x, wrong.z - to.z), 1e-2f)
    }
}
