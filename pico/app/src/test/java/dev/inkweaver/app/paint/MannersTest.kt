package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.touch.LifePlayer
import java.io.File
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MannersTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    @Test
    fun anyBodyHasFourDifferentAnswersItCanShow() {
        val seed = TestSeed.int
        val rng = Random(seed)
        repeat(500) {
            val legs = rng.nextInt(13)
            val wings = rng.nextBoolean()
            val temper = LifeTemper(rng.nextFloat(), rng.nextFloat(), rng.nextFloat(), rng.nextFloat())
            val m = mannersOf(temper, wings, legs, rng.nextBoolean(), rng.nextBoolean(), rng.nextFloat())
            val actions = listOf(m.greet, m.stay, m.round, m.farewell).map { list -> list.last().action }
            assertEquals("seed $seed: $actions", 4, actions.toSet().size)
            if (!wings) assertTrue("seed $seed spreads no wings", LifeAction.SPREAD !in actions)
            if (legs == 0 || legs > 4) assertTrue("seed $seed rears without legs to stand on", LifeAction.REAR !in actions)
        }
    }

    /** Walk up, stand, walk round, leave: an answer that says nothing of these still answers each of them. */
    @Test
    fun aVisitorWhoOnlyWalksSeesAnAnswerAtEachMoment() {
        for (name in listOf("beast", "deerfish", "lanternbug")) {
            val design = (DesignParser.parse(File("src/test/resources/form/design-$name.json").readText()) as DesignResult.Success).design
            val plan = design.effectiveLife()
            val temper = plan.effectiveTemper()
            val manners = mannersOf(temper, name == "lanternbug", if (name == "lanternbug") 8 else 2, true, name != "lanternbug", plan.size)
            val player = LifePlayer(plan, radius = 0.8f, obstacles = emptyList(), manners = manners)
            val seen = mutableListOf<Boolean>()
            fun walk(secs: Float, far: (Float) -> Float, angle: (Float) -> Float) {
                var s = 0f
                var performed = false
                val x = player.posX
                val z = player.posZ
                while (s < secs) {
                    player.advance(1f / 60f, far(s / secs) * sin(angle(s / secs)), far(s / secs) * cos(angle(s / secs)))
                    performed = performed || player.performing
                    s += 1f / 60f
                }
                // Going after them is an answer too.
                seen += performed || hypot(player.posX - x, player.posZ - z) > 1f
            }
            walk(10f, { 8f - 5.5f * it }, { 0f })
            walk(12f, { 2.5f }, { 0f })
            walk(10f, { 2.5f }, { 2.2f * it })
            walk(8f, { 2.5f + 8f * it }, { 2.2f })
            assertEquals("$name: up, stand, round, leave", listOf(true, true, true, true), seen)
        }
    }
}
