package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.content.CocoonMotion
import dev.inkweaver.app.content.ContractToWorldTransform
import dev.inkweaver.app.content.EnterWorldTimeline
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
    fun theLandSoaksOutwardFromBehindTheSheetOnce() {
        val end = PaperPlaceTones.ARRIVAL + 1e-3f
        val dice = Random(TestSeed.value)
        for (part in InkPart.entries) for (band in 0 until PaperPlaceTones.BANDS) {
            assertTrue("$part $band at first", PaperPlaceTones.arrival(part, band, 0f) == 0f)
            assertTrue("$part $band there", PaperPlaceTones.arrival(part, band, end) == 1f)
            assertTrue("$part $band stays", PaperPlaceTones.arrival(part, band, 1000f) == 1f)
            repeat(50) {
                val t = dice.nextFloat() * end
                if (band > 0) assertTrue("$part $band at $t", PaperPlaceTones.arrival(part, band, t) <= PaperPlaceTones.arrival(part, band - 1, t))
            }
        }
        assertTrue(PaperPlaceTones.arrival(InkPart.FAR, 0, 1f) > PaperPlaceTones.arrival(InkPart.NEAR, 0, 1f))
        assertEquals("ahead", 0, PaperPlaceTones.band(0f, -5f))
        assertEquals("behind", PaperPlaceTones.BANDS - 1, PaperPlaceTones.band(0f, 5f))
    }

    /** A whole way in and back by the real timeline, with frames of uneven length. */
    private fun way(silk: Boolean, stay: Float, dice: Random, seen: (returning: Boolean, waySec: Float, desk: Float, share: Float) -> Unit) {
        val timeline = EnterWorldTimeline()
        fun tell(returning: Boolean) =
            seen(returning, timeline.waySec, timeline.paperOpacity, PaperPlaceTones.landShare(timeline.paperOpacity, timeline.waySec, returning))
        timeline.onEnter()
        var time = 0f
        while (time < stay) {
            val dt = 0.005f + dice.nextFloat() * 0.03f
            time += dt
            if (time > 1.5f) timeline.onWorldUploaded(timeline.generation)
            timeline.tick(dt)
            tell(false)
        }
        timeline.onReturn(silk)
        while (timeline.phase == EnterWorldTimeline.Phase.RETURNING) {
            timeline.tick(0.005f + dice.nextFloat() * 0.03f)
            if (timeline.phase == EnterWorldTimeline.Phase.RETURNING) tell(true)
        }
        tell(false)
    }

    @Test
    fun theLandIsGoneFromTheMomentTheSheetGrowsAndComesBackWithTheDesk() {
        val dice = Random(TestSeed.value)
        repeat(40) {
            val silk = dice.nextBoolean()
            val stay = 2f + dice.nextFloat() * 70f
            var before = 1f
            var back = 0f
            way(silk, stay, dice) { returning, waySec, desk, share ->
                val said = "seed=${TestSeed.value} silk=$silk stay=$stay way=$waySec returning=$returning"
                if (!returning && waySec >= CocoonMotion.FIRST_FROM) assertTrue("$share of the land on the way in, $said", share == 0f)
                if (returning) { assertEquals(said, desk, share, 0f); back = share }
                assertTrue("a jump from $before to $share, $said", kotlin.math.abs(share - before) < 0.25f)
                before = share
            }
            assertTrue("the land is back before the return ends, seed=${TestSeed.value}", back > 0.9f)
            assertEquals(1f, before, 0f)
        }
    }

    /** The person's eye at the height of the sheet's middle: direction and height at one metre. */
    private fun seenAt(x: Float, y: Float, z: Float) =
        kotlin.math.atan2(x, -z) to (y - ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y) / kotlin.math.hypot(x, z)

    @Test
    fun theMaskCoversTheSheetAsSeenAndStandsBehindItsPaper() {
        val dice = Random(TestSeed.value)
        repeat(500) {
            val across = dice.nextFloat() * 2f - 1f
            val side = if (dice.nextBoolean()) 1f else -1f
            val mask = PaperPlaceTones.mask(across, side)
            val (az, high) = seenAt(mask[0], mask[1], mask[2])
            val (flatAz, flatHigh) = seenAt(
                CocoonMotion.AHEAD * kotlin.math.tan(az), ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y + side * CocoonMotion.HALF_HIGH, -CocoonMotion.AHEAD,
            )
            assertEquals("seed=${TestSeed.value}", flatAz, az, 1e-4f)
            assertEquals("seed=${TestSeed.value} across=$across", flatHigh, high, 1e-4f)
            assertTrue(kotlin.math.hypot(mask[0], mask[2]) > CocoonMotion.RADIUS)
        }
    }

    @Test
    fun theFirstPaperGrowsToTheRodAndNotBeyond() {
        val dice = Random(TestSeed.value)
        repeat(500) {
            val way = if (dice.nextBoolean()) 1f else -1f
            // As long as the pieces the person sees being laid.
            val long = 0.05f + dice.nextFloat() * 0.07f
            val from = CocoonMotion.EDGE + dice.nextFloat() * 0.8f
            val head = from + dice.nextFloat() * long
            val share = CocoonMotion.laid(head, from, long)
            val chord = CocoonMotion.chord(way, from, long)
            fun where(az: Float, grown: Float): Float {
                val (mx, mz) = chord.inMesh(way * kotlin.math.sin(az) * CocoonMotion.RADIUS, -kotlin.math.cos(az) * CocoonMotion.RADIUS)
                // Stretched along the mesh's x, turned, and moved, as the entity is.
                val x = mx * grown * kotlin.math.cos(chord.yaw) + mz * kotlin.math.sin(chord.yaw) + chord.shift(grown).first
                val z = -mx * grown * kotlin.math.sin(chord.yaw) + mz * kotlin.math.cos(chord.yaw) + chord.shift(grown).second
                return way * kotlin.math.atan2(x, -z)
            }
            val said = "seed=${TestSeed.value} way=$way from=$from long=$long head=$head"
            assertEquals("near end stays, $said", from, where(from, share), 1e-3f)
            assertEquals("far end at the rod, $said", head, where(from + long, share), 3e-3f)
            assertEquals("whole at the end, $said", from + long * 0.5f, where(from + long * 0.5f, 1f), 1e-3f)
        }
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
