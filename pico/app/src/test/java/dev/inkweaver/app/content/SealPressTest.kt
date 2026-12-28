package dev.inkweaver.app.content

import dev.inkweaver.app.TestSeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.random.Random

class SealPressTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val seed = TestSeed.value

    @Test
    fun onePinchStrikesOnceWithinHalfASecondAtAnyFrameRate() {
        val random = Random(seed)
        repeat(200) { n ->
            val press = SealPress()
            assertTrue(press.press())
            assertFalse("a second pinch on the way does nothing", press.press())
            var time = 0f
            var strikes = 0
            var struckAt = 0f
            var shareThen = 0f
            var step = 0f
            while (press.pressing && time < 5f) {
                step = 1f / (40 + random.nextInt(90))
                time += step
                if (press.tick(step)) { strikes++; struckAt = time; shareThen = press.share() }
            }
            assertEquals("seed $seed run $n", 1, strikes)
            assertTrue("seed $seed run $n at $struckAt", struckAt <= 0.5f)
            // The stone is at the paper when it strikes, and back at rest afterwards.
            assertTrue("seed $seed run $n share $shareThen", shareThen > 0.85f)
            assertEquals(0f, press.share(), 0f)
        }
    }

    @Test
    fun aRockingSealNeverStrikes() {
        val press = SealPress()
        press.rock()
        var leaned = 0f
        repeat(200) {
            assertFalse(press.tick(1f / 72f))
            leaned = maxOf(leaned, press.rockDeg())
        }
        assertTrue(leaned > 2f)
        assertEquals(0f, press.rockDeg(), 0f)
    }

    @Test
    fun theMarkKeepsClearOfTheDrawing() {
        val random = Random(seed)
        repeat(300) { n ->
            // Something drawn somewhere, but never over all of the places.
            val free = FIRST_MARK_PLACES.random(random)
            val strokes = FIRST_MARK_PLACES.filter { it != free && random.nextBoolean() }.mapIndexed { i, spot ->
                val x = (spot.u - 0.5f) * FreeInkState.PAPER_WIDTH
                val y = (0.5f - spot.v) * FreeInkState.PAPER_HEIGHT
                InkStroke(i.toLong(), List(2 + random.nextInt(20)) { PaperPoint(x + it * 0.001f, y) })
            }
            val chosen = freeSpot(strokes, FIRST_MARK_PLACES)
            val x = (chosen.u - 0.5f) * FreeInkState.PAPER_WIDTH
            val y = (0.5f - chosen.v) * FreeInkState.PAPER_HEIGHT
            assertTrue("seed $seed run $n", strokes.all { s -> s.points.all { hypot(it.x - x, it.y - y) > 0.05f } })
        }
    }

    @Test
    fun theSealsStandApartWithTheirPadsOnTheLedge() {
        val pad = 0.08f
        assertTrue(DeskLayout.SECOND_SEAL_X - DeskLayout.SEAL_X >= pad + 0.005f)
        assertTrue(DeskLayout.SEAL_X - DeskLayout.BOWL_X >= pad + 0.005f)
        assertTrue(DeskLayout.BOWL_X - pad * 0.5f > -ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.54f)
    }
}
