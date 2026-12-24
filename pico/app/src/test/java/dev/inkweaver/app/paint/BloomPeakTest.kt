package dev.inkweaver.app.paint

import dev.inkweaver.app.content.smoothstep
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.SEA
import dev.inkweaver.app.form.design
import org.junit.Assert.assertTrue
import org.junit.Test

/** While a layer changes from ink to colour it is drawn twice. The headset must hold that moment too. */
class BloomPeakTest {
    @Test
    fun noWorldPassesTheLimitsOfTheHeadsetWhileItBlooms() {
        for (name in listOf("beast", "bird", "fish", "land")) for (ground in listOf("grass", "sand", "snow", "water")) {
            val seed = SEEDS.first + (name.hashCode() + ground.hashCode()).mod(SEEDS.count())
            val (triangles, draws) = peak(world(name, ground, seed.toLong()))
            assertTrue("$name on $ground: $triangles triangles", triangles + FLAT_TRIANGLES <= 350_000)
            assertTrue("$name on $ground: $draws draws", draws + FLAT_DRAWS <= 90)
        }
    }

    @Test
    fun theSeaHoldsTheLimitsWithItsLight() {
        for (name in SEA) {
            val design = design(name); val world = PaintedWorld.of(FormEngine.build(design, 7, PaintLimits.FORM), design.skin, 7)
            val light = SeaLight.shapes(world.palette, 7); val triangles = light.sumOf { it.model.triangleIndices.size / 3 }
            assertTrue("$name: $triangles triangles of light", triangles < 5_000)
            val (peak, draws) = peak(world)
            assertTrue("$name: $peak triangles", peak + triangles + FLAT_TRIANGLES <= 350_000)
            assertTrue("$name: $draws draws", draws + light.size + FLAT_DRAWS <= 90)
        }
    }

    private fun world(name: String, ground: String, seed: Long): PaintedWorld {
        val json = javaClass.classLoader!!.getResourceAsStream("form/design-$name.json")!!.bufferedReader().use { it.readText() }
        val changed = json.replace(Regex("\"ground\"\\s*:\\s*\"[a-z]+\""), "\"ground\": \"$ground\"")
        val design = (DesignParser.parse(changed) as DesignResult.Success).design
        return PaintedWorld.of(FormEngine.build(design, seed, PaintLimits.FORM), design.skin, seed)
    }

    internal class Load(val triangles: Int, val window: Pair<Float, Float>)

    internal fun peak(world: PaintedWorld): Pair<Int, Int> {
        val loads = (world.batches + listOfNotNull(world.shadows, world.subjectShadow) + world.subjectShadows).map { Load(it.triangles, MeadowMount.bloomWindowFor(it.layer)) } +
            world.fields.map { Load(it.triangles, MeadowMount.bloomWindowFor(it.batch.layer)) } +
            world.movers.map { Load(it.batch.triangles * it.items.size, MeadowMount.MOVER_BLOOM_WINDOW) }
        val moments = (0..100).map { i ->
            loads.map { l -> l.triangles to if (smoothstep(l.window.first, l.window.second, i / 100f) in 0.005f..0.995f) 2 else 1 }
        }
        return moments.maxOf { m -> m.sumOf { (t, times) -> t * times } } to moments.maxOf { m -> m.sumOf { it.second } }
    }

    internal companion object {
        private val SEEDS = 1..7

        /** Sky, ground, rings, near ground, ripples and reflection, all visible at once. */
        const val FLAT_TRIANGLES = 30_000
        private const val FLAT_DRAWS = 18
    }
}
