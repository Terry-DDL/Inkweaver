package dev.inkweaver.app.content

import dev.inkweaver.app.TestSeed
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class SumiInkEngineTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val w = 320
    private val h = 180
    private val metrics = FreeInkCanvasMetrics(w.toFloat(), h.toFloat())

    @Test
    fun reusingScratchAfterALongCurveKeepsShortStrokePixelsIdentical() {
        val long = InkStroke(1L, List(240) { i ->
            PaperPoint(cos(i * 0.15f) * 0.1f, sin(i * 0.15f) * 0.1f)
        })
        val short = InkStroke(2L, listOf(PaperPoint(-0.1f, 0f), PaperPoint(0f, 0f), PaperPoint(0.1f, 0f)))
        val reused = SumiInkEngine(w, h)
        reused.rebuildCommitted(listOf(long), metrics)
        reused.rebuildCommitted(listOf(short), metrics)
        val fresh = SumiInkEngine(w, h)
        fresh.rebuildCommitted(listOf(short), metrics)
        assertArrayEquals(fresh.committed, reused.committed)
    }

    @Test
    fun warmInkRasterReusesPointArrays() {
        // Read the host JVM counter through reflection because Android's classpath omits these APIs.
        val counterType: Class<*>
        val bean: Any
        try {
            counterType = Class.forName("com.sun.management.ThreadMXBean")
            bean = requireNotNull(Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null))
        } catch (missing: ClassNotFoundException) {
            assumeNoException(missing)
            return
        }
        assumeTrue(counterType.isInstance(bean))
        assumeTrue(counterType.getMethod("isThreadAllocatedMemoryEnabled").invoke(bean) as Boolean)
        val allocated = counterType.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        val thread = Thread.currentThread().id
        val start = PaperPoint(-0.08f, 0f)
        val end = PaperPoint(0.08f, 0.01f)
        val points = List(512) { if (it == 511) end else start }
        val strokes = listOf(InkStroke(1L, points))
        val eng = SumiInkEngine(w, h)
        repeat(80) { eng.rebuildCommitted(strokes, metrics) }
        val before = allocated.invoke(bean, thread) as Long
        assumeTrue(before >= 0L)
        repeat(80) { eng.rebuildCommitted(strokes, metrics) }
        val bytesPerRaster = ((allocated.invoke(bean, thread) as Long) - before) / 80
        println("Warm 512-point ink raster allocated $bytesPerRaster bytes")
        assertTrue("warm raster allocated $bytesPerRaster bytes", bytesPerRaster < 4096L)
    }

    @Test
    fun dotIsSoftFeatheredDropWithNoHardOuterRing() {
        val eng = SumiInkEngine(w, h)
        val dot = InkStroke(id = 7L, points = listOf(PaperPoint(0f, 0f)), speeds = listOf(0.05f), pressures = listOf(0.8f))
        eng.rebuildCommitted(listOf(dot), metrics)
        val c = metrics.paperToCanvas(PaperPoint(0f, 0f))
        val cx = c.x.toInt(); val cy = c.y.toInt()
        val centerA = eng.alphaAt(cx, cy)
        assertTrue("Dot heart should be dense ink ($centerA)", centerA > 0.85f)
        // Average alpha in concentric rings must decrease smoothly outward (no pale ring rising back up).
        val rings = listOf(0, 6, 12, 18, 26).map { r ->
            var sum = 0f; var cnt = 0
            for (k in 0 until 16) {
                val a = k * (Math.PI * 2.0 / 16.0)
                val px = (cx + cos(a) * r).toInt()
                val py = (cy + sin(a) * r).toInt()
                sum += eng.alphaAt(px, py); cnt++
            }
            sum / cnt
        }
        for (i in 1 until rings.size) {
            assertTrue("Expected monotonic outward decay across rings=$rings", rings[i] <= rings[i - 1] + 0.04f)
        }
        assertTrue("Far exterior must be clean paper (${rings.last()})", rings.last() < 0.02f)
    }

    @Test
    fun crossingDarkensSoftlyAndLiveCommitMatchesLiftBitForBit() {
        val s1 = InkStroke(
            id = 1L,
            points = listOf(PaperPoint(-0.22f, 0f), PaperPoint(0f, 0f), PaperPoint(0.22f, 0f)),
            speeds = listOf(0.2f, 0.25f, 0.3f),
            pressures = listOf(0.75f, 0.75f, 0.75f),
        )
        val s2 = InkStroke(
            id = 2L,
            points = listOf(PaperPoint(0f, -0.14f), PaperPoint(0f, 0f), PaperPoint(0f, 0.14f)),
            speeds = listOf(0.25f, 0.25f, 0.35f),
            pressures = listOf(0.7f, 0.7f, 0.7f),
        )
        val engSingle = SumiInkEngine(w, h).apply { rebuildCommitted(listOf(s1), metrics) }
        val engCross = SumiInkEngine(w, h).apply { rebuildCommitted(listOf(s1, s2), metrics) }
        val mid = metrics.paperToCanvas(PaperPoint(0f, 0f))
        val singleA = engSingle.alphaAt(mid.x.toInt(), mid.y.toInt())
        val crossA = engCross.alphaAt(mid.x.toInt(), mid.y.toInt())
        assertTrue("Crossing alpha ($crossA) should exceed single stroke ($singleA)", crossA > singleA)

        // Live incremental draw + commitActiveIfMatches produces pixel-identical result to full rebuild.
        val engLive = SumiInkEngine(w, h)
        engLive.updateActive(s1, metrics)
        engLive.commitActiveIfMatches(s1, metrics)
        val lumSingle = lumOf(engSingle.display[mid.y.toInt() * w + mid.x.toInt()])
        val lumCross = lumOf(engCross.display[mid.y.toInt() * w + mid.x.toInt()])
        assertTrue("Crossing luminance ($lumCross) should be darker than single ($lumSingle)", lumCross <= lumSingle)

        engLive.updateActive(s2, metrics)
        engLive.commitActiveIfMatches(s2, metrics)
        var diffs = 0
        for (i in engCross.committed.indices) if (engCross.committed[i] != engLive.committed[i]) diffs++
        assertEquals("Live commit must match post-lift committed buffer identically", 0, diffs)
    }

    @Test
    fun dryFeibaiOccursOnlyInQuickStretchesNotSlowOnes() {
        val pts = (0..18).map { PaperPoint(-0.30f + it * 0.032f, 0f) }
        val slow = InkStroke(id = 10L, points = pts, speeds = List(pts.size) { 0.08f }, pressures = List(pts.size) { 0.85f })
        val fast = InkStroke(id = 11L, points = pts, speeds = List(pts.size) { 0.92f }, pressures = List(pts.size) { 0.55f })
        val engSlow = SumiInkEngine(w, h).apply { rebuildCommitted(listOf(slow), metrics) }
        val engFast = SumiInkEngine(w, h).apply { rebuildCommitted(listOf(fast), metrics) }
        val midY = metrics.paperToCanvas(PaperPoint(0f, 0f)).y.toInt()
        var slowAvg = 0f; var fastAvg = 0f; var n = 0
        for (x in (w * 0.25f).toInt()..(w * 0.70f).toInt()) {
            slowAvg += engSlow.alphaAt(x, midY)
            fastAvg += engFast.alphaAt(x, midY)
            n++
        }
        slowAvg /= n; fastAvg /= n
        assertTrue("Slow stroke ($slowAvg) should be fuller and darker than quick dry stroke ($fastAvg)", slowAvg > fastAvg + 0.12f)
    }

    @Test
    fun randomFortyStrokeSheetRendersCleanlyAndPreservesAiOutlineInvariance() {
        val rng = Random(TestSeed.value)
        val strokes = ArrayList<InkStroke>(40)
        for (id in 1L..40L) {
            val kind = id % 5
            val pts = ArrayList<PaperPoint>()
            val spds = ArrayList<Float>()
            val prss = ArrayList<Float>()
            when (kind) {
                0L -> { // dot
                    pts += PaperPoint(rng.nextFloat() * 0.8f - 0.4f, rng.nextFloat() * 0.4f - 0.2f)
                    spds += rng.nextFloat() * 0.25f
                    prss += 0.5f + rng.nextFloat() * 0.45f
                }
                1L -> { // slow curl
                    val cx = rng.nextFloat() * 0.6f - 0.3f; val cy = rng.nextFloat() * 0.28f - 0.14f
                    val r = 0.04f + rng.nextFloat() * 0.07f
                    for (k in 0..24) {
                        val a = k * 0.28f
                        pts += PaperPoint((cx + cos(a) * r).coerceIn(-0.48f, 0.48f), (cy + sin(a) * r).coerceIn(-0.24f, 0.24f))
                        spds += 0.08f + rng.nextFloat() * 0.18f
                        prss += 0.65f + rng.nextFloat() * 0.30f
                    }
                }
                2L -> { // quick slash
                    val x0 = rng.nextFloat() * 0.5f - 0.4f; val y0 = rng.nextFloat() * 0.3f - 0.15f
                    for (k in 0..10) {
                        pts += PaperPoint((x0 + k * 0.045f).coerceIn(-0.48f, 0.48f), (y0 + k * 0.01f * (rng.nextFloat() - 0.5f)).coerceIn(-0.24f, 0.24f))
                        spds += 0.72f + rng.nextFloat() * 0.28f
                        prss += 0.30f + rng.nextFloat() * 0.30f
                    }
                }
                3L -> { // very long line (180 samples)
                    for (k in 0..179) {
                        val t = k / 179f
                        pts += PaperPoint(-0.46f + 0.92f * t, sin(t * 9f + id) * 0.16f)
                        spds += 0.20f + 0.65f * t
                        prss += 0.40f + 0.50f * (1f - t)
                    }
                }
                else -> { // tiny mark
                    val x0 = rng.nextFloat() * 0.8f - 0.4f; val y0 = rng.nextFloat() * 0.4f - 0.2f
                    pts += PaperPoint(x0, y0)
                    pts += PaperPoint((x0 + 0.015f).coerceIn(-0.48f, 0.48f), (y0 + 0.008f).coerceIn(-0.24f, 0.24f))
                    spds += listOf(0.2f, 0.5f)
                    prss += listOf(0.6f, 0.4f)
                }
            }
            strokes += InkStroke(id = id, points = pts, speeds = spds, pressures = prss)
        }
        val eng = SumiInkEngine(w, h)
        eng.rebuildCommitted(strokes, metrics)
        val inked = eng.committed.count { (it ushr 24) > 8 }
        assertTrue("Expected rich ink coverage across 40 strokes, got $inked px", inked > 1500)
        // Measure incremental active stroke step latency on top of 40 committed strokes.
        val liveStroke = InkStroke(id = 41L, points = listOf(PaperPoint(-0.1f, 0f), PaperPoint(-0.08f, 0.01f), PaperPoint(-0.06f, 0.015f)))
        eng.updateActive(liveStroke, metrics)
        val t0 = System.nanoTime()
        eng.updateActive(liveStroke.copy(points = liveStroke.points + PaperPoint(-0.04f, 0.018f)), metrics)
        val stepMs = (System.nanoTime() - t0) / 1_000_000f
        assertTrue("Incremental stroke step ($stepMs ms) should stay fast even over 40 strokes", stepMs < 12f)

        // Prove AI / sculpt invariance: speed/pressure metadata does NOT change formStrokes or drawingSeed.
        val stripped = strokes.map { it.copy(speeds = emptyList(), pressures = emptyList(), releasedAtNanos = 0L) }
        val fA = StrokeToFormAdapter.toFormStrokes(strokes)
        val fB = StrokeToFormAdapter.toFormStrokes(stripped)
        assertEquals(fA.size, fB.size)
        for (i in fA.indices) assertTrue(fA[i].contentEquals(fB[i]))
        assertEquals(StrokeToFormAdapter.computeDrawingSeed(strokes), StrokeToFormAdapter.computeDrawingSeed(stripped))
    }

    @Test
    fun compactingLongTwoThousandPointStrokeKeepsSpeedsPressuresAndLook() {
        val rng = Random(TestSeed.value)
        val state = FreeInkState()
        val rawPts = ArrayList<PaperPoint>(2000)
        val rawSpds = ArrayList<Float>(2000)
        val rawPrss = ArrayList<Float>(2000)
        var tNs = 1_000_000_000L
        var x = -0.45f
        var y = 0f
        for (i in 0 until 2000) {
            x = (x + 0.008f * (if ((i / 110) % 2 == 0) 1f else -1f)).coerceIn(-0.48f, 0.48f)
            y = (y + (rng.nextFloat() - 0.5f) * 0.03f).coerceIn(-0.24f, 0.24f)
            val p = 0.25f + 0.70f * rng.nextFloat()
            val dtNs = (6_000_000L + (rng.nextFloat() * 30_000_000L).toLong())
            tNs += dtNs
            if (i == 0) state.beginStroke(PaperPoint(x, y), pressure = p, timeNanos = tNs)
            else state.appendStrokePoint(PaperPoint(x, y), pressure = p, timeNanos = tNs)
            rawPts += PaperPoint(x, y)
            rawSpds += ((0.01f / (dtNs / 1e9f)) / 1.45f).coerceIn(0f, 1f)
            rawPrss += p
        }
        val committed = state.endStroke(cancelled = false, timeNanos = tNs + 10_000_000L)!!
        assertEquals("points and speeds must stay equal length after compaction", committed.points.size, committed.speeds.size)
        assertEquals("points and pressures must stay equal length after compaction", committed.points.size, committed.pressures.size)
        assertTrue("Expected compacted stroke <= ${FreeInkState.MAX_POINTS_PER_STROKE}", committed.points.size <= FreeInkState.MAX_POINTS_PER_STROKE)

        // Compare rendered look before and after compaction of the same aligned lists.
        val before = InkStroke(id = 99L, points = rawPts.take(256), speeds = rawSpds.take(256), pressures = rawPrss.take(256))
        val kept = FreeInkState.compactStrokeIndices(before.points, FreeInkState.COMPACT_TARGET_POINTS)
        val after = InkStroke(id = 99L, points = kept.map { before.points[it] }, speeds = kept.map { before.speeds[it] }, pressures = kept.map { before.pressures[it] })
        val eBefore = SumiInkEngine(w, h).apply { rebuildCommitted(listOf(before), metrics) }
        val eAfter = SumiInkEngine(w, h).apply { rebuildCommitted(listOf(after), metrics) }
        val covBefore = eBefore.committed.count { (it ushr 24) > 20 }.toFloat()
        val covAfter = eAfter.committed.count { (it ushr 24) > 20 }.toFloat()
        val ratio = covAfter / covBefore.coerceAtLeast(1f)
        assertTrue("Compacted stroke ink coverage ratio ($ratio) should stay close to original", ratio in 0.80f..1.20f)
    }

    private fun lumOf(argb: Int): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return r * 299 + g * 587 + b * 114
    }
}
