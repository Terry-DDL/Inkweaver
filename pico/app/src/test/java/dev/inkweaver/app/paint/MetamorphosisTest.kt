package dev.inkweaver.app.paint

import dev.inkweaver.app.content.EnterWorldTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-Kotlin contract checks for IW-82: The Metamorphosis. */
class MetamorphosisTest {

    @Test
    fun outwardWaveTakesSixToEightSecondsAndSunComesLast() {
        assertTrue("bloom duration must be 6..8 s", Metamorphosis.BLOOM_SECONDS in 6.0f..8.0f)
        assertEquals(0f, Metamorphosis.waveRadius(0f), 1e-4f)
        assertEquals(Metamorphosis.WORLD_MAX_R, Metamorphosis.waveRadius(1f), 1e-3f)
        // Near-body opening is unhurried; horizon arrives before the sun finishes warming.
        assertTrue("wave stays intimate near body at p=0.20", Metamorphosis.waveRadius(0.20f) < 18f)
        assertTrue("wave reaches horizon by p=0.86", Metamorphosis.waveRadius(0.86f) >= Metamorphosis.WORLD_MAX_R - 0.1f)
        assertEquals("sun stays pure ink until world is nearly coloured", 0f, Metamorphosis.sunWarmth(0.80f), 1e-4f)
        assertTrue("sky washes ahead of sun", Metamorphosis.skyWash(0.76f) > 0.5f && Metamorphosis.sunWarmth(0.76f) == 0f)
        assertEquals(1f, Metamorphosis.sunWarmth(1f), 1e-4f)
    }

    @Test
    fun heartGlowIgnitesBeforeGroundFloods() {
        assertEquals(0f, Metamorphosis.heartGlow(0f), 1e-4f)
        assertTrue("heart spark peaks early", Metamorphosis.heartGlow(0.11f) > 0.8f)
        assertEquals("heart spark fades after spilling onto ground", 0f, Metamorphosis.heartGlow(0.40f), 1e-4f)
    }

    @Test
    fun grassRisesAndFlowersOpenSequentiallyWithWave() {
        val nearGrassEarly = Metamorphosis.grassRise(4f, 0.25f)
        val farGrassEarly = Metamorphosis.grassRise(18f, 0.25f)
        assertTrue("near grass rises before far grass ($nearGrassEarly vs $farGrassEarly)", nearGrassEarly > farGrassEarly)
        assertEquals(1f, Metamorphosis.grassRise(18f, 1f), 1e-4f)

        val firstFlower = Metamorphosis.flowerOpen(0.05f, 5f, 0.30f)
        val laterFlower = Metamorphosis.flowerOpen(0.90f, 5f, 0.30f)
        assertTrue("flowers open sequentially ($firstFlower vs $laterFlower)", firstFlower > laterFlower)
        assertEquals(1f, Metamorphosis.flowerOpen(0.5f, 5f, 1f), 1e-4f)
        assertTrue(Metamorphosis.isFlowerField("daisy"))
        assertTrue(Metamorphosis.isFlowerField("lotus"))
    }

    @Test
    fun mountainsDrinkAzuriteTopDownWithoutLosingTriangles() {
        val top = Metamorphosis.ridgeStratumWindow(Metamorphosis.RidgeStratum.TOP)
        val mid = Metamorphosis.ridgeStratumWindow(Metamorphosis.RidgeStratum.MID)
        val foot = Metamorphosis.ridgeStratumWindow(Metamorphosis.RidgeStratum.FOOT)
        assertTrue(top.first < mid.first && mid.first < foot.first)
        assertTrue(top.second < mid.second && mid.second < foot.second)

        // Synthetic 3-triangle ridge batch spanning y = 0..30 m.
        val pos = floatArrayOf(
            0f, 2f, 0f, 1f, 3f, 0f, 0f, 4f, 1f, // foot
            0f, 13f, 0f, 1f, 14f, 0f, 0f, 15f, 1f, // mid
            0f, 26f, 0f, 1f, 28f, 0f, 0f, 29f, 1f, // top
        )
        val dummy = PaintedBatch(
            texture = PaintTexture.GRAIN,
            layer = PaintLayer.RIDGES,
            transparent = true,
            positions = pos,
            uvs = FloatArray(18),
            colors = FloatArray(36),
            inkColors = FloatArray(36),
            indices = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8),
        )
        val split = PaintedBatchRenderer.splitRidgeStrata(dummy)
        assertEquals("all 3 strata populated", 3, split.size)
        assertEquals("total triangles preserved exactly", dummy.triangles, split.sumOf { it.first.triangles })
        assertEquals(top, split[0].second)
        assertEquals(mid, split[1].second)
        assertEquals(foot, split[2].second)
    }

    @Test
    fun colourHandoverBlendsSkyContinuouslyAndReturnHoldsPainting() {
        var prev = 0f
        for (i in 1..20) {
            val k = i / 20f
            val now = Metamorphosis.colourSkyBlend(k)
            assertTrue("sky blend monotonic at k=$k", now >= prev)
            prev = now
        }
        assertEquals(0f, Metamorphosis.colourSkyBlend(0f), 1e-4f)
        assertEquals(1f, Metamorphosis.colourSkyBlend(1f), 1e-4f)

        val tl = EnterWorldTimeline()
        tl.onEnter(); tl.onWorldUploaded(tl.generation)
        var t = 0f
        while (tl.phase != EnterWorldTimeline.Phase.STEADY && t < 20f) { tl.tick(0.05f); t += 0.05f }
        assertEquals(EnterWorldTimeline.Phase.STEADY, tl.phase)
        tl.onReturn()
        var holdTime = 0f
        var maxGather = 0f
        while (tl.phase == EnterWorldTimeline.Phase.RETURNING) {
            tl.tick(EnterWorldTimeline.MAX_RETURN_STEP_SECONDS)
            if (tl.paintingHoldAlpha > 0.85f) holdTime += EnterWorldTimeline.MAX_RETURN_STEP_SECONDS
            maxGather = maxOf(maxGather, tl.worldGather)
        }
        assertTrue("world gathers smoothly into sheet ($maxGather)", maxGather > 0.95f)
        assertTrue("miniature painting rests on sheet ($holdTime s)", holdTime >= 1.15f)
        assertEquals(0f, tl.paintingHoldAlpha, 1e-4f)
    }
}
