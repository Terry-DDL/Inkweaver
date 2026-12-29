package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.Ridge
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import kotlinx.coroutines.yield
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import kotlin.random.Random

class PaperPlaceTonesTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    /** The colour of the sheet, PaperSheetStyle.PaperWarmFallback. */
    private val sheet = 0xF0E6D2

    private fun light(rgb: FloatArray) = 0.21f * rgb[0] + 0.72f * rgb[1] + 0.07f * rgb[2]

    @Test
    fun theSheetIsBrighterThanAllRoundIt() {
        val paper = light(PaperPlaceTones.linear(sheet))
        val dice = Random(TestSeed.value)
        repeat(2000) {
            val x = dice.nextFloat() - 0.5f; val y = dice.nextFloat() - 0.2f; val z = dice.nextFloat() - 0.5f
            assertTrue("sky, seed=${TestSeed.value}", light(PaperPlaceTones.skyLinear(x, y, z)) < paper * 0.96f)
            assertTrue("floor, seed=${TestSeed.value}", light(PaperPlaceTones.floorLinear(x * 200f, z * 200f)) < paper * 0.96f)
        }
        assertTrue(light(PaperPlaceTones.linear(PaperPlaceTones.WHITE)) < paper)
    }

    @Test
    fun theLandSoaksInFromTheHorizonOnce() {
        for (part in InkPart.entries) {
            assertTrue("$part at first", PaperPlaceTones.arrival(part, 0f) == 0f)
            assertTrue("$part there", PaperPlaceTones.arrival(part, PaperPlaceTones.ARRIVAL) == 1f)
            assertTrue("$part stays", PaperPlaceTones.arrival(part, 1000f) == 1f)
        }
        assertTrue(PaperPlaceTones.arrival(InkPart.FAR, 1f) > PaperPlaceTones.arrival(InkPart.NEAR, 1f))
    }

    @Test
    fun aDrawingWaitsAmongThePaperPlacesMountains() {
        val seed = TestSeed.value
        val dice = Random(seed)
        val line = List(12) { floatArrayOf(dice.nextFloat() - 0.5f, dice.nextFloat()) }
        val stroke = FloatArray(line.size * 2) { line[it / 2][it % 2] }
        val world = PaintedWorld.of(dev.inkweaver.app.form.FormEngine.inflate(listOf(stroke))!!, dice.nextLong(), setting = dev.inkweaver.app.form.Setting.LAND)
        val waiting = world.batches.filter { it.layer == PaintLayer.RIDGES && it.texture == PaintTexture.GRAIN }
        val paper = Ridges.build(Ridge.PEAKS, MoodPalette.DAWN, PaperPlace.SEED, detail = 1f)
        assertTrue("seed=$seed", waiting.size >= paper.size)
        fun summit(b: PaintedBatch) = (0 until b.positions.size / 3).maxBy { b.positions[it * 3 + 1] }.let { v -> FloatArray(3) { b.positions[v * 3 + it] } }
        for ((n, range) in paper.withIndex()) {
            val want = summit(range)
            var there = 0f
            for (b in waiting) for (v in 0 until b.positions.size / 3) {
                if (kotlin.math.hypot(b.positions[v * 3] - want[0], b.positions[v * 3 + 2] - want[2]) < 4f) there = maxOf(there, b.positions[v * 3 + 1])
            }
            assertTrue("range $n: paper ${want[1]} m, waiting $there m, seed=$seed", there > 0.9f * want[1])
        }
    }

    @Test
    fun whileTheLandIsNotSeenNothingWakesAndNoTimePasses() = runBlocking {
        val dice = Random(TestSeed.value)
        val seen = MutableStateFlow(true)
        var clock = 0L; var ticks = 0; var over = false
        var watched = 0f; var last = 0f; var sleeping = false
        val loop = launch {
            whileSeen(seen, { over }, { clock }, { ticks++; yield() }) { last = it }
        }
        yield()
        repeat(200) {
            if (dice.nextInt(4) == 0) { seen.value = !seen.value; sleeping = !seen.value; repeat(3) { yield() } }
            // A busy app ticks late: those seconds are seen too.
            val step = dice.nextInt(1, 600)
            val before = ticks
            if (sleeping) {
                clock += dice.nextLong(1, 100_000) * 1_000_000L
                repeat(3) { yield() }
                assertEquals("woke unseen, seed=${TestSeed.value}", before, ticks)
            } else {
                clock += step * 1_000_000L
                watched += step / 1000f
                repeat(2) { yield() }
            }
        }
        assertEquals("seconds seen, seed=${TestSeed.value}", watched, last, 0.01f + watched * 0.01f)
        over = true
        seen.value = true
        loop.join()
    }
}

/** The numbers within the one group of land, world and sheet. They say nothing about the picture (IW-424). */
class PaperOrderTest {
    @Test
    fun theLandIsBeforeTheWorldAndTheSheetAfterIt() {
        val land = InkPart.entries.map { PaperOrder.LAND + it.ordinal }
        assertTrue(PaperOrder.SKY < PaperOrder.FLOOR && PaperOrder.FLOOR < land.min())
        assertTrue("land before the world", land.max() < EnvironmentOrder.SKY_INK)
        assertTrue("sheet after the world", PaperOrder.SHEET > EnvironmentOrder.MAKING)
    }

    /** The numbers above mean something only within one group. */
    @Test
    fun theSheetHasNoGroupOfItsOwn() {
        for (name in listOf("PaperProxyOverlay", "ScrollWayIn")) {
            val source = java.io.File("src/main/java/dev/inkweaver/app/content/$name.kt").readText()
            assertTrue(name, "DrawOrderGroup.create" !in source)
        }
    }
}
