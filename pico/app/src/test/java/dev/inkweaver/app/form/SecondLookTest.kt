package dev.inkweaver.app.form

import dev.inkweaver.app.TestSeed
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The laws of the second look (IW-165), on things and beings made up from a new seed at each run. */
class SecondLookTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val seed = TestSeed.int % 1_000_000

    private fun parse(kind: String, parts: String, details: String = "") = (
        DesignParser.parse("""{"name":"Made","kind":"$kind","parts":[$parts],"details":[$details],"world":{"setting":"land"}}""")
            as DesignResult.Success
        ).design

    private fun Random.between(a: Float, b: Float) = a + nextFloat() * (b - a)

    @Test
    fun aCreatureWithoutEyesGetsAPairAlike() {
        val random = Random(seed)
        repeat(30) {
            val r = random.between(0.25f, 0.6f)
            val long = random.between(0.4f, 2f)
            val side = if (random.nextBoolean()) 1f else -1f
            val d = parse(
                "creature",
                """{"k":"limb","p":[[${-long * side},1,0,$r],[${long * side},${1 + random.between(0f, 0.5f)},0,$r]]},
                {"k":"ball","c":[${long * side},1.5,0],"s":[$r,$r,$r]}""",
            )
            val eyes = d.details.filterIsInstance<Eye>()
            assertEquals("seed $seed, $it", 2, eyes.sumOf { e -> if (e.mirror) 2 else 1 as Int })
            assertEquals("seed $seed, $it", 1, eyes.map { e -> e.radius to e.color }.distinct().size)
        }
    }

    @Test
    fun aWheelReachesTheBodyOfItsThing() {
        val random = Random(seed)
        repeat(30) {
            val half = random.between(0.2f, 0.5f)
            val wheel = random.between(0.15f, 0.4f)
            val x = random.between(0.4f, 1f)
            val gap = random.between(0.01f, 0.8f * wheel)
            val bottom = 1.5f - half
            val y = bottom - gap - wheel
            val d = parse(
                "object",
                """{"k":"box","c":[0,1.5,0],"s":[1.4,$half,0.6]},{"k":"ball","m":1,"c":[$x,$y,0.55],"s":[$wheel,$wheel,${0.45f * wheel}]}""",
            )
            val body = d.parts.filterIsInstance<Box>().single()
            val made = d.parts.filterIsInstance<Ball>().single { b -> !b.cut }
            assertTrue("seed $seed, $it", made.center.y + made.radii.y > body.center.y - body.half.y)
        }
    }

    @Test
    fun theGroundOfTheDrawingIsNoPartOfTheBeing() {
        val random = Random(seed)
        repeat(30) {
            val r = random.between(0.15f, 0.35f)
            val long = random.between(0.8f, 1.8f)
            val under = 1f - r - random.between(0.08f, 0.3f)
            val d = parse(
                "creature",
                """{"k":"limb","p":[[${-long},1,0,$r],[$long,1,0,$r]]}""",
                """{"k":"line","p":[[${-long},$under,0.1],[0,$under,0.1],[$long,$under,0.1]]},{"k":"eye","c":[$long,1.1,$r],"r":0.07}""",
            )
            assertTrue("seed $seed, $it", d.details.filterIsInstance<Line>().none { l -> l.points.all { p -> abs(p.y - under) < 0.05f } })
        }
    }
}
