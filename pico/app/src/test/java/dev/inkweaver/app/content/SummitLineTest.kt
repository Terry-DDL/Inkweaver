package dev.inkweaver.app.content

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.paint.SeaSky
import dev.inkweaver.app.touch.HandRay
import dev.inkweaver.app.touch.InkWay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.random.Random

class SummitLineTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val seed = TestSeed.value % 100_000

    private fun ray(eye: P3, around: Float, down: Float) = HandRay(eye, P3(cos(around), -tan(down), sin(around)))

    @Test fun `every pointer that looks down from a summit draws on the meadow`() {
        val dice = Random(seed)
        repeat(400) {
            val land = Land(null, Land.RIM_AHEAD, seed = dice.nextLong(), summit = true)
            val eye = P3(dice.nextFloat() - 0.5f, 1f + dice.nextFloat(), WorldLayout.VIEWER_Z + dice.nextFloat() - 0.5f)
            val hit = lineOnGround(ray(eye, dice.nextFloat() * 6.28f, 0.005f + dice.nextFloat() * 1.3f), land)
            assertNotNull("seed $seed, turn $it", hit)
            assertTrue("seed $seed, turn $it: $hit", land.onTop(hit!!.x, hit.z))
            assertEquals("seed $seed, turn $it", land.height(hit.x, hit.z), hit.y, 0.01f)
        }
    }

    @Test fun `a sweep over things beyond the rim leaves a line`() {
        val dice = Random(seed + 1)
        repeat(50) {
            val land = Land(null, Land.RIM_AHEAD, seed = dice.nextLong(), summit = true)
            val eye = P3(0f, 1.2f + dice.nextFloat() * 0.6f, WorldLayout.VIEWER_Z)
            val down = 0.01f + dice.nextFloat() * 0.15f
            val way = InkWay()
            var begun = false
            // Ahead is toward smaller z, a quarter turn back from x.
            for (i in 0..20) {
                val at = lineOnGround(ray(eye, -2.0f + i * 0.043f, down), land) ?: continue
                if (begun) way.move(at.x, at.z, i * 0.03f) else way.begin(at.x, at.z, 0f, emptyList(), eye.x, eye.z)
                begun = true
            }
            assertNotNull("seed $seed, turn $it", way.end())
        }
    }

    @Test fun `the sky draws nothing and level land is as before`() {
        val eye = P3(0f, 1.5f, WorldLayout.VIEWER_Z)
        assertNull(lineOnGround(ray(eye, -1.5f, -0.2f), Land(null, Land.RIM_AHEAD, seed = seed.toLong(), summit = true)))
        val down = ray(eye, -1.5f, 0.2f)
        val want = InkWay.onGround(down, Land.FLAT)!!
        val got = lineOnGround(down, Land.FLAT)!!
        assertEquals(want.x, got.x, 0f)
        assertEquals(want.z, got.z, 0f)
    }

    @Test fun `a painted sky ends at the horizon over the sea of cloud`() {
        for (upperOnly in listOf(true, false)) {
            val sky = SeaSky.of(4096, upperOnly)
            assertEquals(sky.width, sky.height * 2)
            // A painting of the upper half stops at the middle; a made sky covers all and is painted over below.
            assertEquals(if (upperOnly) sky.height / 2 else sky.height, sky.skyBottom)
        }
    }
}
