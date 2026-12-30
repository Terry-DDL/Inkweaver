package dev.inkweaver.app.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/** IW-529: the drawing that wakes while the answer is awaited. Drawings are made up from seeds. */
class InkAwakeTest {
    private val seed = System.nanoTime().toInt()

    /** From one dot to 60 strokes, anywhere on the sheet, also along its edge. */
    private fun drawing(dice: Random): List<AwakeStroke> {
        val count = if (dice.nextInt(5) == 0) 1 else 1 + dice.nextInt(60)
        val cx = dice.nextFloat() * 0.7f - 0.35f
        val cy = dice.nextFloat() * 0.4f - 0.2f
        val wide = 0.02f + dice.nextFloat() * 0.4f
        return List(count) {
            val n = if (dice.nextInt(6) == 0) 1 else 2 + dice.nextInt(40)
            var x = cx + (dice.nextFloat() - 0.5f) * wide
            var y = cy + (dice.nextFloat() - 0.5f) * wide * 0.6f
            val xs = FloatArray(n); val ys = FloatArray(n)
            for (i in 0 until n) {
                x = (x + (dice.nextFloat() - 0.5f) * 0.03f).coerceIn(-0.43f, 0.43f)
                y = (y + (dice.nextFloat() - 0.5f) * 0.03f).coerceIn(-0.25f, 0.25f)
                xs[i] = x; ys[i] = y
            }
            AwakeStroke(xs, ys, FloatArray(n) { 0.003f + dice.nextFloat() * 0.008f })
        }
    }

    private fun eachDrawing(check: (AwakeShape, String) -> Unit) {
        for (k in 0 until 40) check(AwakeShape(drawing(Random(seed + k))), "seed ${seed + k}")
    }

    @Test
    fun threeThreadsAtMostAndEachStartsOnAStroke() = eachDrawing { shape, said ->
        assertEquals(said, 3, shape.sources.size)
        val size = InkAwake.size(22f, 0f)
        shape.write(AwakeTime(22f))
        // The line's own points, at the same moment.
        for (t in 0 until 3) {
            val middle = t * AwakeShape.COLUMNS * 5 + 2
            val x = shape.threads.positions[middle * 3]
            val y = shape.threads.positions[middle * 3 + 1]
            var near = Float.MAX_VALUE
            for (v in 0 until shape.line.vertices) {
                near = minOf(near, hypot(shape.line.positions[v * 3] - x, shape.line.positions[v * 3 + 1] - y))
            }
            assertTrue("thread $t begins $near m from the line, $said", near < 0.02f * size)
            assertTrue("thread $t is black where it begins, $said", shape.threads.colors[middle * 4] < 0.01f)
            assertTrue("thread $t has the stroke's own black, $said", shape.threads.colors[middle * 4 + 3] > 0.9f)
        }
    }

    @Test
    fun theSourcesAreOutermostPointsOnBothSides() {
        val cross = listOf(
            AwakeStroke(floatArrayOf(-0.2f, 0.3f), floatArrayOf(0.1f, 0.1f), floatArrayOf(0.004f, 0.004f)),
            AwakeStroke(floatArrayOf(-0.3f, 0.2f), floatArrayOf(0f, 0f), floatArrayOf(0.004f, 0.004f)),
            AwakeStroke(floatArrayOf(-0.1f, 0.25f), floatArrayOf(-0.1f, -0.1f), floatArrayOf(0.004f, 0.004f)),
        )
        val found = InkAwake.sources(cross).map { cross[it.stroke].x[it.point] to cross[it.stroke].y[it.point] }
        assertEquals(listOf(0.3f to 0.1f, -0.3f to 0f, 0.25f to -0.1f), found)
    }

    @Test
    fun nothingForAnEmptyDrawing() {
        for (empty in listOf(emptyList(), listOf(AwakeStroke(FloatArray(0), FloatArray(0), FloatArray(0))))) {
            val shape = AwakeShape(empty)
            shape.write(AwakeTime(20f))
            assertEquals(0, shape.sources.size)
            assertEquals(0, shape.line.triangles + shape.threads.triangles)
        }
    }

    @Test
    fun thePlaneIsNeverLeftAndTheTrianglesKeepWithinTheirNumber() = eachDrawing { shape, said ->
        val triangles = shape.line.triangles + shape.threads.triangles
        assertTrue("$triangles triangles, $said", triangles <= 12_000)
        assertTrue("indices, $said", shape.line.indices.all { it in 0 until shape.line.vertices })
        for (s in floatArrayOf(6.6f, 9f, 14.5f, 24f, 60f)) {
            shape.write(AwakeTime(s))
            for (mesh in listOf(shape.line, shape.threads)) for (v in 0 until mesh.vertices) {
                assertEquals("out of the plane at $s, $said", 0f, mesh.positions[v * 3 + 2], 0f)
                assertTrue("not a place at $s, $said", mesh.positions[v * 3].isFinite() && mesh.positions[v * 3 + 1].isFinite())
                assertTrue("too far at $s, $said", abs(mesh.positions[v * 3]) < 3f && abs(mesh.positions[v * 3 + 1]) < 2f)
            }
        }
    }

    @Test
    fun atLeastAsLargeAsASheetOfManyLongStrokesKeepsWithinTheTriangles() {
        val long = List(700) { k ->
            AwakeStroke(FloatArray(100) { -0.4f + 0.008f * it }, FloatArray(100) { -0.25f + 0.0007f * k }, FloatArray(100) { 0.005f })
        }
        val shape = AwakeShape(long)
        assertTrue("${shape.line.triangles}", shape.line.triangles + shape.threads.triangles <= 12_000)
    }

    @Test
    fun beforeItTakesOverTheWayIsAsItWas() {
        for (s in floatArrayOf(0f, 3f, InkAwake.FROM)) assertEquals(0f, InkAwake.share(AwakeTime(s)), 0f)
        // An answer at 3 seconds: this never comes.
        for (s in floatArrayOf(6.6f, 7f, 9f)) assertEquals(0f, InkAwake.share(AwakeTime(s, revealSec = s - 3f)), 0f)
        assertEquals(1f, InkAwake.share(AwakeTime(12f)), 0f)
    }

    @Test
    fun theDrawingGlidesNearerAndThenLiesStill() {
        assertEquals(InkAwake.NEARER, InkAwake.size(14f, 0f), 1e-5f)
        var s = 14f
        while (s < 60f) {
            assertEquals("size at $s", InkAwake.NEARER, InkAwake.size(s, 0f), 1e-5f)
            val (x, y) = InkAwake.middle(0.2f, 0.1f, s, 0f)
            assertEquals("x at $s", 0f, x, 1e-5f)
            assertEquals("y at $s", InkAwake.AIM_Y, y, 1e-5f)
            s += 0.37f
        }
        // It takes over where the floating lines are, and goes on without a step.
        assertEquals(1f + HeartLines.grown(InkAwake.FROM, 0f), InkAwake.size(InkAwake.FROM, 0f), 1e-5f)
        var before = InkAwake.size(InkAwake.FROM, 0f)
        s = InkAwake.FROM
        while (s < 15f) {
            val now = InkAwake.size(s, 0f)
            assertTrue("a step at $s: $before $now", abs(now - before) < 0.003f)
            before = now
            s += 1f / 90f
        }
    }

    @Test
    fun theInkSwimsTwoToFourMillimetresAndTheDrawingNowhere() {
        val dice = Random(seed)
        var most = 0f
        var meanX = 0f
        val count = 20_000
        repeat(count) {
            val x = dice.nextFloat() - 0.5f; val y = dice.nextFloat() * 0.5f - 0.25f; val s = 15f + dice.nextFloat() * 45f
            most = maxOf(most, hypot(InkAwake.swimX(x, y, s), InkAwake.swimY(x, y, s)))
            meanX += InkAwake.swimX(x, y, s) / count
        }
        assertTrue("most $most, seed $seed", most in 0.002f..0.0048f)
        assertTrue("as a whole $meanX, seed $seed", abs(meanX) < 0.0002f)
        assertEquals(0f, InkAwake.swimX(0.1f, 0.1f, 9f), 0f)
    }

    @Test
    fun theLineFillsAlongTheWayItWasDrawn() {
        assertEquals(0f, InkAwake.filled(0f, 2f, 7f), 0f)
        assertTrue(InkAwake.filled(0.1f, 2f, 9f) > InkAwake.filled(1.5f, 2f, 9f))
        for (along in floatArrayOf(0f, 1f, 2f)) assertEquals(1f, InkAwake.filled(along, 2f, 12f), 1e-5f)
    }

    @Test
    fun theThreadsRunOutOneAfterTheOther() {
        for ((i, born) in floatArrayOf(12f, 15f, 18.5f).withIndex()) {
            assertEquals(0f, InkAwake.run(i, born - 0.25f), 0f)
            assertTrue(InkAwake.run(i, born + 2f) > 0.2f)
        }
    }

    @Test
    fun itEndsAtOnceWhenTheAnswerComes() {
        for (answer in floatArrayOf(7f, 12f, 16f, 27f, 60f)) {
            val open = AwakeTime(answer + 2.2f, revealSec = 2.2f)
            assertEquals("line after an answer at $answer", 0f, InkAwake.lineShown(open), 0f)
            assertEquals("threads after an answer at $answer", 0f, InkAwake.threadShown(open), 0f)
        }
        assertEquals(1f, InkAwake.breath(AwakeTime(28f, revealSec = 1.5f)), 0f)
        assertEquals(0f, InkAwake.breath(AwakeTime(28f)), 0f)
        // The colour comes with the answer, before the world is built and shows.
        assertEquals(1f, InkAwake.breath(AwakeTime(28f, answerSec = 1.5f)), 0f)
        assertEquals(1f, InkAwake.lineShown(AwakeTime(28f, answerSec = 9f)), 0f)
    }

    @Test
    fun returnInEachPartBringsTheDrawingHome() {
        val shape = AwakeShape(drawing(Random(seed)))
        for (s in floatArrayOf(5f, 8f, 13f, 19f, 40f)) {
            // By the seal.
            assertEquals("left at $s", 0f, InkAwake.lineShown(AwakeTime(s + 0.9f, returnSec = 0.9f, returning = true)), 0f)
            assertEquals("home at $s", 1f, InkAwake.home(AwakeTime(s + 0.7f, returnSec = 0.7f, returning = true)), 0f)
            // By the back key: home before it is gone.
            val half = AwakeTime(s + 0.4f, returnFade = 0.5f, returning = true)
            assertEquals("home by the key at $s", 1f, InkAwake.home(half), 0f)
            assertEquals("gone by the key at $s", 0f, InkAwake.lineShown(AwakeTime(s + 0.8f, returnFade = 0f, returning = true)), 0f)
            // Home is the sheet's own place and size, and the threads are drawn back into the line.
            shape.write(half)
            assertEquals(1f, InkAwake.size(s, 1f), 1e-5f)
        }
    }
}
