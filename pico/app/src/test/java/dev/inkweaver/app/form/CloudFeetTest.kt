package dev.inkweaver.app.form

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.paint.SkyPlan
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CloudFeetTest {
    @get:Rule val seed = TestSeed

    /** From before it, from both sides and wherever the person has walked on the meadow, cloud lies before each foot. */
    @Test
    fun whatStandsInTheSeaOfCloudHasCloudAllAlongItsFoot() {
        val random = Random(seed.value)
        var seen = 0
        repeat(60) { n ->
            val head = madeUpHead(random).dropLast(1)
            val places = listOf("mountain", "pagoda", "pavilion", "mountain").joinToString(",") {
                val x = random.nextInt(-16, 17); val z = -random.nextInt(10, 28)
                val s = if (it == "mountain") random.nextInt(5, 13).toFloat() else 1f + random.nextFloat() * 0.4f
                """{"k":"$it","x":$x,"z":$z,"s":$s}"""
            }
            val world = ""","world":{"setting":"air","ground":"cloud","mood":"dawn","light":"sun","place":[$places]}"""
            val design = parsed(head.replace(Regex(""","world":\{.*?\}(?=[,}]|$)"""), "") + world + "}")
            val items = WorldLayout.of(design, seed.value + n).items
            val clouds = items.filter { it.adrift && it.kind == WorldKind.CLOUD }
            for (item in items.filter { it.adrift && it.kind != WorldKind.CLOUD }) {
                seen++
                val foot = minOf(SkyPlan.foot(item), hypot(item.x, item.z - WorldLayout.VIEWER_Z) / 2f)
                val toward = atan2(-item.x, WorldLayout.VIEWER_Z - item.z)
                val own = clouds.filter { hypot(it.x - item.x, it.z - item.z) < foot + 2.5f && abs(it.y - item.y) < 1.5f }
                for (degrees in -90..90 step 15) {
                    val a = toward + degrees * PI.toFloat() / 180f
                    val x = item.x + kotlin.math.sin(a) * foot; val z = item.z + kotlin.math.cos(a) * foot
                    // A bank is about seven times as wide as its size at its narrowest.
                    assertTrue("world $n: ${item.kind} bare at $degrees", own.any { hypot(it.x - x, it.z - z) < 3.5f * it.scale + 0.3f })
                }
            }
        }
        assertTrue("only $seen things stood in the cloud", seen > 60)
    }
}
