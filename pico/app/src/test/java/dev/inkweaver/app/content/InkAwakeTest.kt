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
        assertTrue(said, shape.sources.size in 2..3)
        val size = InkAwake.size(22f, 0f)
        shape.write(AwakeTime(22f))
        // The line's own points, at the same moment.
        for (t in shape.sources.map { it.thread }) {
            val middle = t * AwakeShape.THREAD_POINTS + 2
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
        assertEquals(listOf(0.3f to 0.1f, -0.3f to 0f, -0.1f to -0.1f), found)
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
        assertTrue("$triangles triangles, $said", triangles <= 24_000)
        assertTrue("indices, $said", shape.line.indices.all { it in 0 until shape.line.vertices })
        for (s in floatArrayOf(6.6f, 9f, 14.5f, 24f, 60f)) {
            shape.write(AwakeTime(s))
            for (mesh in listOf(shape.line, shape.threads)) for (v in 0 until mesh.vertices) {
                // Only the farther ridges of the hills lie behind the sheet.
                val hill = mesh === shape.threads && v >= 3 * AwakeShape.THREAD_POINTS
                assertTrue("out of the plane at $s, $said", mesh.positions[v * 3 + 2] in (if (hill) -0.3f else 0f)..0f)
                assertTrue("not a place at $s, $said", mesh.positions[v * 3].isFinite() && mesh.positions[v * 3 + 1].isFinite())
                assertTrue("too far at $s, $said", abs(mesh.positions[v * 3]) < 3f && abs(mesh.positions[v * 3 + 1]) < 2f)
            }
        }
    }

    /** [count] short strokes and, one in [dots], taps, each in its own place on the sheet. */
    private fun marks(dice: Random, count: Int, dots: Int): List<AwakeStroke> = List(count) { k ->
        val x = -0.42f + 0.021f * (k % 40) + dice.nextFloat() * 0.004f
        val y = -0.24f + 0.016f * (k / 40) + dice.nextFloat() * 0.004f
        val n = if (k % dots == 0) 1 else 2 + dice.nextInt(4)
        AwakeStroke(FloatArray(n) { x + 0.004f * it }, FloatArray(n) { y + 0.002f * (it % 2) }, FloatArray(n) { 0.003f })
    }

    private fun assertAllThere(drawing: List<AwakeStroke>, said: String) {
        val shape = AwakeShape(drawing)
        assertTrue("not taken over, $said", shape.fits)
        val count = shape.line.triangles + shape.threads.triangles
        assertTrue("$count triangles, $said", count <= 24_000)
        // Home again the line lies where it was drawn: every stroke has ink at its beginning.
        shape.write(AwakeTime(20f, returnSec = 1f, returning = true))
        val at = shape.line.positions
        for ((k, stroke) in drawing.withIndex()) {
            val there = (0 until shape.line.vertices).any { hypot(at[it * 3] - stroke.x[0], at[it * 3 + 1] - stroke.y[0]) < 0.012f }
            assertTrue("stroke $k of ${drawing.size} is missing, $said", there)
        }
    }

    @Test
    fun noStrokeIsEverMissing() {
        val dice = Random(seed)
        assertAllThere(marks(dice, 601, 7), "seed $seed")
        assertAllThere(marks(dice, 601 + dice.nextInt(500), 2 + dice.nextInt(5)), "seed $seed")
    }

    @Test
    fun manyDotsAndALongLineKeepWithinTheTriangles() {
        val line = AwakeStroke(FloatArray(2000) { if ((it / 100) % 2 == 0) -0.4f + 0.008f * (it % 100) else 0.4f - 0.008f * (it % 100) },
            FloatArray(2000) { -0.25f + 0.00025f * it }, FloatArray(2000) { 0.004f })
        assertAllThere(marks(Random(seed), 599, 1) + line, "seed $seed")
    }

    @Test
    fun whatCannotBeShownWholeIsNotTakenOver() {
        for (drawing in listOf(marks(Random(seed), 2600, 1), List(400) { AwakeStroke(floatArrayOf(-0.4f, 0.4f), floatArrayOf(0f, 0.1f), floatArrayOf(0.004f, 0.004f)) })) {
            val shape = AwakeShape(drawing)
            assertTrue("${drawing.size} strokes", !shape.fits)
            assertEquals(0, shape.line.triangles + shape.threads.triangles)
        }
    }

    /** The centre line of stroke [k] as the mesh shows it: how much of it is seen, and how much of that within the view. */
    private fun inkOf(shape: AwakeShape, first: Int, k: Int): Pair<Float, Float> {
        var all = 0f; var inView = 0f
        val at = shape.threads.positions
        fun middle(c: Int): Pair<Float, Float> {
            val v = first + k * PaintStroke.POINTS * 2 + c * 2
            return (at[v * 3] + at[v * 3 + 3]) * 0.5f to (at[v * 3 + 1] + at[v * 3 + 4]) * 0.5f
        }
        for (c in 1 until PaintStroke.POINTS) {
            if (shape.threads.colors[(first + k * PaintStroke.POINTS * 2 + c * 2) * 4 + 3] < 0.1f) continue
            val a = middle(c - 1); val b = middle(c)
            val long = hypot(b.first - a.first, b.second - a.second)
            all += long
            // Eighty degrees before the visitor, who sits 1.308 m before the sheet.
            if (abs(b.first) <= 1.308f * kotlin.math.tan(Math.toRadians(40.0)).toFloat() && b.second > -0.8f && b.second < 0.7f) inView += long
        }
        return all to inView
    }

    private fun firstPainted(shape: AwakeShape): Int = (0 until shape.threads.vertices).first { shape.strokeOf(it) >= 0 }

    /** IW-582: 200 drawings, every half second from 8 s to 75 s: the brush is seen at work. */
    @Test
    fun aStrokeIsAlwaysGrowingWithinTheView() {
        for (k in 0 until 200) {
            val shape = AwakeShape(drawing(Random(seed + k)))
            val first = firstPainted(shape)
            var before: FloatArray? = null
            var colors: FloatArray? = null
            var inked = FloatArray(shape.painting.size)
            var half = 16
            while (half <= 150) {
                val s = half * 0.5f
                shape.write(AwakeTime(s))
                val at = shape.threads.positions
                val now = FloatArray(inked.size)
                var grown = 0f
                for (i in now.indices) {
                    val (all, inView) = inkOf(shape, first, i)
                    now[i] = all
                    if (all - inked[i] > 1e-4f) grown += (all - inked[i]) * (inView / all)
                }
                inked = now
                val old = before
                if (s > InkPainting.FROM) {
                    assertTrue("the brush rests at $s s, grown $grown m, seed ${seed + k}", grown >= 0.012f)
                } else if (old != null && grown < 0.012f) {
                    // Until then the threads and the mountains: a place of theirs has run on. A thread slows as it arrives.
                    var run = 0f
                    for (v in 0 until first) {
                        if (shape.threads.colors[v * 4 + 3] < 0.08f || abs(at[v * 3]) > 1.098f) continue
                        val moved = hypot(at[v * 3] - old[v * 3], at[v * 3 + 1] - old[v * 3 + 1])
                        // A point that is born has no place before.
                        if (colors!![v * 4 + 3] >= 0.08f || old[v * 3] != 0f) run = maxOf(run, moved)
                    }
                    assertTrue("nothing runs on at $s s: $run m, seed ${seed + k} threads ${shape.sources.map { it.thread }}", run >= 0.002f)
                }
                before = at.copyOf(); colors = shape.threads.colors.copyOf()
                half++
            }
        }
    }

    @Test
    fun onePlaceAtATimeAndNoJumpAcrossThePicture() {
        for (k in 0 until 40) {
            val shape = AwakeShape(drawing(Random(seed + k)))
            val first = firstPainted(shape)
            val inked = FloatArray(shape.painting.size)
            var last = 0
            var tenth = 200
            while (tenth <= 750) {
                shape.write(AwakeTime(tenth / 10f))
                val changed = ArrayList<Int>()
                for (i in inked.indices) {
                    val all = inkOf(shape, first, i).first
                    if (abs(all - inked[i]) > 1e-4f) changed += i
                    inked[i] = all
                }
                // One stroke, or the end of one and the ones that the brush began right after it.
                if (changed.isNotEmpty()) {
                    assertTrue("two places at ${tenth / 10f}: $changed, seed ${seed + k}", changed.first() >= last && changed.last() - changed.first() == changed.size - 1)
                    last = changed.last()
                }
                tenth++
            }
        }
    }

    @Test
    fun nothingOfThePaintingComesNearTheDrawing() {
        for (k in 0 until 200) {
            val drawing = drawing(Random(seed + k))
            val shape = AwakeShape(drawing)
            val first = firstPainted(shape)
            shape.write(AwakeTime(80f))
            var x0 = 9f; var x1 = -9f; var y0 = 9f; var y1 = -9f
            for (v in 0 until shape.line.vertices) {
                x0 = minOf(x0, shape.line.positions[v * 3]); x1 = maxOf(x1, shape.line.positions[v * 3])
                y0 = minOf(y0, shape.line.positions[v * 3 + 1]); y1 = maxOf(y1, shape.line.positions[v * 3 + 1])
            }
            // A sixth of the drawing as it is seen; the line's own breadth is part of what is measured here.
            val free = 0.16f * maxOf(x1 - x0, y1 - y0)
            var painted = 0
            for (v in first until shape.threads.vertices) {
                if (shape.threads.colors[v * 4 + 3] < 0.1f) continue
                painted++
                val x = shape.threads.positions[v * 3]; val y = shape.threads.positions[v * 3 + 1]
                assertTrue("paint at $x $y by the drawing $x0..$x1 $y0..$y1, seed ${seed + k}",
                    x < x0 - free || x > x1 + free || y < y0 - free || y > y1 + free)
            }
            assertTrue("hardly anything is painted, seed ${seed + k}", painted > 500)
            assertTrue("${shape.line.triangles + shape.threads.triangles} triangles, seed ${seed + k}", shape.line.triangles + shape.threads.triangles <= 24_000)
        }
    }

    @Test
    fun theAnswerFinishesTheStrokeInWorkAndBeginsNoOther() {
        val dice = Random(seed)
        for (k in 0 until 40) {
            val shape = AwakeShape(drawing(Random(seed + k)))
            val first = firstPainted(shape)
            val at = InkPainting.FROM + dice.nextFloat() * 50f
            fun inked() = FloatArray(shape.painting.size) { inkOf(shape, first, it).first }
            shape.write(AwakeTime(at))
            val then = inked()
            shape.write(AwakeTime(at + 0.5f, answerSec = 0.5f))
            val soon = inked()
            shape.write(AwakeTime(at + 5f, answerSec = 5f))
            val later = inked()
            val grew = then.indices.filter { soon[it] - then[it] > 1e-4f }
            assertTrue("$grew grew after the answer at $at, seed ${seed + k}", grew.size <= 1)
            for (i in then.indices) assertEquals("stroke $i goes on after the answer at $at, seed ${seed + k}", soon[i], later[i], 1e-4f)
            for (i in grew) assertEquals("not finished, seed ${seed + k}", shape.painting[i].length, soon[i], 0.02f * shape.painting[i].length + 0.002f)
        }
    }

    private fun AwakeShape.threadAt(t: Int, column: Int, row: Int): Pair<Float, Float> {
        val v = (t * AwakeShape.COLUMNS + column) * 5 + row
        return threads.positions[v * 3] to threads.positions[v * 3 + 1]
    }

    @Test
    fun theRootsStayJoinedWhileTheLineRunsOut() = eachDrawing { shape, said ->
        fun gap(t: Int): Float {
            val (x, y) = shape.threadAt(t, 0, 2)
            var near = Float.MAX_VALUE
            // To the middle of the ribbon: its two edges are pulled apart with it.
            val at = shape.line.positions
            for (v in 0 until shape.line.vertices - 1) {
                near = minOf(near, hypot(at[v * 3] - x, at[v * 3 + 1] - y))
                near = minOf(near, hypot((at[v * 3] + at[v * 3 + 3]) * 0.5f - x, (at[v * 3 + 1] + at[v * 3 + 4]) * 0.5f - y))
            }
            return near
        }
        shape.write(AwakeTime(30f))
        val before = FloatArray(3) { gap(it) }
        for (reveal in floatArrayOf(0.3f, 0.8f, 1.3f, 1.9f, 2.2f)) {
            shape.write(AwakeTime(30f, revealSec = reveal))
            for (t in shape.sources.map { it.thread }) {
                assertTrue("thread $t parts from the line by ${gap(t)} at $reveal, $said", gap(t) < before[t] + 0.006f)
                for (c in 1 until AwakeShape.COLUMNS) {
                    val way = shape.threadAt(t, c, 2).first - shape.threadAt(t, c - 1, 2).first
                    val side = shape.sources.firstOrNull { it.thread == t }?.side ?: 1f
                    assertTrue("thread $t doubles back at $reveal, column $c, $said", way * side > -0.004f)
                }
            }
        }
    }

    @Test
    fun aThreadLeavesTheLineWithoutAWedgeAndGoesDownWithoutAStep() = eachDrawing { shape, said ->
        shape.write(AwakeTime(60f))
        for (t in 0 until 3) {
            val root = shape.threadAt(t, 0, 0).first
            var width = Float.MAX_VALUE
            for (c in 0 until AwakeShape.COLUMNS) {
                val (x, y) = shape.threadAt(t, c, 0)
                if (abs(x - root) > 0.1f) break
                val (x4, y4) = shape.threadAt(t, c, 4)
                val wide = hypot(x - x4, y - y4)
                assertTrue("thread $t widens again at column $c: $width $wide, $said", wide < width + 0.0004f)
                width = wide
            }
        }
        // The near ground, the third one, lies deepest under its thread.
        for (c in 1 until AwakeShape.COLUMNS) {
            val (x0, y0) = shape.threadAt(2, c - 1, 2)
            val (x1, y1) = shape.threadAt(2, c, 2)
            val out = abs(x0 - shape.threadAt(2, 0, 2).first)
            if (out < 0.04f || out > 0.45f || abs(x1 - x0) < 0.004f) continue
            assertTrue("a step at $out: ${(y1 - y0) / (x1 - x0)}, $said", abs(y1 - y0) < 1.6f * abs(x1 - x0))
        }
    }

    @Test
    fun theThreadsAreGoneWhenTheSameDrawingIsSealedAgain() {
        val shape = AwakeShape(drawing(Random(seed)))
        shape.write(AwakeTime(40f))
        shape.write(AwakeTime(InkAwake.FROM + 0.2f))
        for (v in 0 until shape.threads.vertices) assertEquals("seed $seed", 0f, shape.threads.colors[v * 4 + 3], 0f)
    }

    @Test
    fun onReturnOnlyOneDrawsTheDrawing() {
        for (s in floatArrayOf(7f, 12f, 30f)) {
            var back = 0f
            while (back < 2.6f) {
                val time = AwakeTime(s, returnSec = back, returning = true)
                val awake = InkAwake.lineShown(time)
                val lines = InkAwake.linesBack(back, InkAwake.woken(time))
                assertTrue("both at $back: $awake $lines", awake == 0f || lines == 0f)
                assertTrue("neither at $back", awake > 0f || lines > 0f)
                if (back >= InkAwake.HOME) assertEquals("a thread beside the lines at $back", 0f, InkAwake.threadShown(time), 0f)
                back += 1f / 90f
            }
        }
        // One that had not woken, or lies under an open world, floats back as before.
        for (time in listOf(AwakeTime(5f), AwakeTime(30f, revealSec = 9f))) assertTrue(!InkAwake.woken(time))
        assertEquals(0f, InkAwake.linesBack(0.7f, false), 0f)
        assertTrue(InkAwake.linesBack(0.9f, false) > 0f)
    }

    @Test
    fun atLeastAsLargeAsASheetOfManyLongStrokesKeepsWithinTheTriangles() {
        val long = List(700) { k ->
            AwakeStroke(FloatArray(100) { -0.4f + 0.008f * it }, FloatArray(100) { -0.25f + 0.0007f * k }, FloatArray(100) { 0.005f })
        }
        val shape = AwakeShape(long)
        assertTrue("${shape.line.triangles}", shape.line.triangles + shape.threads.triangles <= 24_000)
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
    fun theLineFillsAlongTheWayItWasDrawn() {
        assertEquals(0f, InkAwake.filled(0f, 2f, 7f), 0f)
        assertTrue(InkAwake.filled(0.1f, 2f, 9f) > InkAwake.filled(1.5f, 2f, 9f))
        for (along in floatArrayOf(0f, 1f, 2f)) assertEquals(1f, InkAwake.filled(along, 2f, 12f), 1e-5f)
    }

    @Test
    fun theThreadsRunOutOneAfterTheOther() {
        for ((i, born) in floatArrayOf(8f, 10.5f, 13f).withIndex()) {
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

    /** What a person sees of the drawing: the woken line over the floating ones, two layers of the same ink. */
    private fun seenOnTheWayHome(waySec: Float, reveal: Float, back: Float): Float {
        val time = AwakeTime(waySec, revealSec = reveal, returnSec = back, returning = true)
        val held = InkAwake.woken(time)
        val floating = maxOf(if (held) InkAwake.floatingBack(time) else 0f, InkAwake.linesBack(back, held))
        return 1f - (1f - InkAwake.lineShown(time)) * (1f - floating)
    }

    /** Crushed at [waySec], the world [reveal] seconds open: never fainter than then, soon whole, no step. */
    private fun comesHomeWhole(waySec: Float, reveal: Float) {
        val said = "crushed at $waySec, open for $reveal"
        val first = seenOnTheWayHome(waySec, reveal, 0f)
        var before = first
        var back = 0f
        while (back < 2.5f) {
            val now = seenOnTheWayHome(waySec, reveal, back)
            assertTrue("fainter at $back: $now of $first, $said", now >= minOf(first, 0.999f) - 1e-4f)
            assertTrue("a snap at $back: $before to $now, $said", now - before < 0.12f)
            if (back >= 0.2f) assertTrue("only $now at $back, $said", now > 0.999f)
            before = now
            back += 1f / 90f
        }
    }

    @Test
    fun returnBetweenTheTwoRenderersBringsTheWholeDrawingHome() {
        comesHomeWhole(6.65f, 0f)
        val dice = Random(seed)
        repeat(20) { comesHomeWhole(InkAwake.FROM + 0.1f + dice.nextFloat() * 0.6f, 0f) }
    }

    @Test
    fun returnDuringTheOpeningBringsTheWholeDrawingHomeFromWhatIsSeen() {
        val dice = Random(seed)
        repeat(20) {
            val reveal = 0.1f + dice.nextFloat() * 1.6f
            val waySec = InkAwake.FROM + reveal + 0.7f + dice.nextFloat() * 20f
            // Under the opening world it is faint at the seal, and there is nothing to snap from.
            comesHomeWhole(waySec, reveal)
        }
    }

    @Test
    fun theLineThatRanOutSidewaysIsDrawnInOnTheWayHome() = eachDrawing { shape, said ->
        fun places(reveal: Float, back: Float): FloatArray {
            shape.write(AwakeTime(30f, revealSec = reveal, returnSec = back, returning = true))
            return shape.line.positions.copyOf()
        }
        val home = places(0f, InkAwake.HOME)
        val dice = Random(seed)
        val reveal = 0.8f + dice.nextFloat() * 1.2f
        val arrived = places(reveal, InkAwake.HOME)
        for (i in home.indices) assertEquals("still stretched at home, $said", home[i], arrived[i], 1e-4f)
        var before = places(reveal, 0f)
        var back = 0f
        while (back < InkAwake.HOME) {
            back += 1f / 90f
            val now = places(reveal, back)
            for (i in now.indices) assertTrue("a snap at $back, $said", abs(now[i] - before[i]) < 0.08f)
            before = now
        }
    }

    @Test
    fun nothingIsWrittenForAThreadThatIsNotBorn() = eachDrawing { shape, said ->
        for ((i, s) in floatArrayOf(InkAwake.FROM, InkAwake.BORN[0] + 1f, InkAwake.BORN[1] + 1f).withIndex()) {
            shape.write(AwakeTime(s))
            for (t in i until 3) {
                assertTrue("thread or hill $t is marked changed at $s, $said", !shape.changed[t] && !shape.changed[3 + t])
                for (v in t * AwakeShape.THREAD_POINTS * 3 until (t + 1) * AwakeShape.THREAD_POINTS * 3) {
                    assertEquals("thread $t written at $s, $said", 0f, shape.threads.positions[v], 0f)
                }
            }
        }
    }

    /**
     * Where the middle of the line lies at each place of each stroke, read from the mesh as it is drawn: each stroke has
     * two points at each of its places, then its two round ends. For drawings small enough to be made finely.
     */
    private fun middles(shape: AwakeShape): List<List<Pair<Float, Float>>> {
        var v = 0
        val at = shape.line.positions
        return shape.strokes.map { stroke ->
            val n = stroke.x.size
            if (n == 1) {
                listOf(at[v * 3] to at[v * 3 + 1]).also { v += 13 }
            } else {
                List(n) { p -> (at[(v + 2 * p) * 3] + at[(v + 2 * p + 1) * 3]) * 0.5f to (at[(v + 2 * p) * 3 + 1] + at[(v + 2 * p + 1) * 3 + 1]) * 0.5f }
                    .also { v += n * 2 + 16 }
            }
        }.also { assertEquals("the mesh is laid out otherwise", shape.line.vertices, v) }
    }

    /** Where those places would lie without a wave. */
    private fun rest(shape: AwakeShape, s: Float): List<List<Pair<Float, Float>>> {
        val all = shape.strokes
        val midX = (all.minOf { it.x.min() } + all.maxOf { it.x.max() }) * 0.5f
        val midY = (all.minOf { it.y.min() } + all.maxOf { it.y.max() }) * 0.5f
        val size = InkAwake.size(s, 0f)
        val (cx, cy) = InkAwake.middle(midX, midY, s, 0f)
        return all.map { stroke -> List(stroke.x.size) { cx + (stroke.x[it] - midX) * size to cy + (stroke.y[it] - midY) * size } }
    }

    private fun straight(x0: Float, y0: Float, x1: Float, y1: Float): AwakeStroke {
        val n = 2 + (hypot(x1 - x0, y1 - y0) / 0.01f).toInt()
        return AwakeStroke(FloatArray(n) { InkAwake.mix(x0, x1, it / (n - 1f)) }, FloatArray(n) { InkAwake.mix(y0, y1, it / (n - 1f)) }, FloatArray(n) { 0.004f })
    }

    @Test
    fun joinedPointsStayJoinedUnderTheWaveAndSmallThingsMoveAsOne() {
        for (k in 0 until 20) {
            val dice = Random(seed + k)
            // A chain of long strokes, each from where the one before ended, one dot alone and one small tick alone.
            val corners = List(5) { -0.35f + 0.17f * it + dice.nextFloat() * 0.03f to -0.1f + dice.nextFloat() * 0.2f }
            val chain = corners.zipWithNext { a, b -> straight(a.first, a.second, b.first, b.second) }
            val tick = straight(0.1f, 0.23f, 0.13f, 0.245f)
            val dot = AwakeStroke(floatArrayOf(-0.1f), floatArrayOf(0.22f), floatArrayOf(0.006f))
            val shape = AwakeShape(chain + tick + dot)
            var most = 0f
            var s = 9f
            while (s < 22f) {
                shape.write(AwakeTime(s))
                val now = middles(shape)
                val still = rest(shape, s)
                var meanX = 0f; var meanY = 0f; var count = 0
                for (i in now.indices) for (p in now[i].indices) {
                    val dx = now[i][p].first - still[i][p].first; val dy = now[i][p].second - still[i][p].second
                    most = maxOf(most, hypot(dx, dy)); meanX += dx; meanY += dy; count++
                }
                assertTrue("the drawing as a whole moves by ${hypot(meanX, meanY) / count} at $s, seed ${seed + k}", hypot(meanX, meanY) / count < 0.0005f)
                for (i in 0 until chain.size - 1) {
                    val a = now[i].last(); val b = now[i + 1].first()
                    assertTrue("strokes $i part by ${hypot(a.first - b.first, a.second - b.second)} at $s, seed ${seed + k}", hypot(a.first - b.first, a.second - b.second) < 1e-4f)
                }
                val t = chain.size
                val moved = now[t].indices.map { now[t][it].first - still[t][it].first to now[t][it].second - still[t][it].second }
                for (m in moved) assertTrue("the tick is bent at $s, seed ${seed + k}", hypot(m.first - moved[0].first, m.second - moved[0].second) < 1e-4f)
                s += 0.13f
            }
            // IW-582: the sideways wave is off.
            assertTrue("the line is carried $most, seed ${seed + k}", most < 1e-4f)
        }
    }

    @Test
    fun theWaveBeginsAtSevenIsWholeAtNineAndTheLineSwellsByAThird() {
        var low = 2f; var high = 0f; var far = 0f
        val dice = Random(seed)
        repeat(20_000) {
            val x = dice.nextFloat() - 0.5f; val y = dice.nextFloat() * 0.5f - 0.25f; val s = 9f + dice.nextFloat() * 40f
            far = maxOf(far, abs(InkAwake.waveX(x, y, s)), abs(InkAwake.waveY(x, y, s)))
            low = minOf(low, InkAwake.swell(x, y, s)); high = maxOf(high, InkAwake.swell(x, y, s))
            assertEquals(0f, InkAwake.waveX(x, y, 7f), 0f)
        }
        assertEquals("the sideways wave is off", 0f, far, 0f)
        assertTrue("$low $high", low in 0.66f..0.7f && high in 1.3f..1.34f)
    }

    @Test
    fun threeRootsStandAThirdOfTheDrawingApart() {
        for (k in 0 until 200) {
            val shape = AwakeShape(drawing(Random(seed + k)))
            val all = shape.strokes
            val drop = all.maxOf { s -> if (s.x.size == 1) 0.8f * s.r[0] else 0f }
            val side = maxOf(
                all.maxOf { it.x.max() } - all.minOf { it.x.min() }, all.maxOf { it.y.max() } - all.minOf { it.y.min() },
                // A lone dot has no extent of its own but its rim.
                1.6f * drop,
            )
            val roots = shape.sources.map { all[it.stroke].x[it.point] + it.ox to all[it.stroke].y[it.point] + it.oy }
            assertTrue("no thread, seed ${seed + k}", roots.size >= 2)
            for (i in roots.indices) for (j in i + 1 until roots.size) {
                val gap = hypot(roots[i].first - roots[j].first, roots[i].second - roots[j].second)
                assertTrue("roots $i and $j are $gap of $side apart, seed ${seed + k}", gap >= side / 3f - 1e-4f)
            }
            // Where there is a third place, it is taken.
            if (all.size == 1) assertEquals("seed ${seed + k}", 3, roots.size)
        }
    }

    @Test
    fun atEighteenSecondsTheHillsStandInsideWhatIsSeenAndAFifthOfItHigh() {
        val eyeY = 0.16f; val before = 1.308f
        for (k in 0 until 40) {
            val shape = AwakeShape(drawing(Random(seed + k)))
            for (s in floatArrayOf(18f, 60f)) {
                shape.write(AwakeTime(s))
                for (hill in 0..1) {
                    var low = 90f; var high = -90f; var out = 0f
                    for (v in 3 * AwakeShape.THREAD_POINTS until shape.threads.vertices) {
                        if (shape.hillOf(v) != hill || shape.threads.colors[v * 4 + 3] < 0.04f) continue
                        val x = shape.threads.positions[v * 3]
                        assertTrue("hill $hill is on the wrong side, seed ${seed + k}", (hill == 0) == (x > 0f))
                        val away = before - shape.threads.positions[v * 3 + 2]
                        val up = Math.toDegrees(kotlin.math.atan(((shape.threads.positions[v * 3 + 1] - eyeY) / away).toDouble())).toFloat()
                        low = minOf(low, up); high = maxOf(high, up)
                        out = maxOf(out, Math.toDegrees(kotlin.math.atan((abs(x) / away).toDouble())).toFloat())
                    }
                    assertTrue("hill $hill reaches $out degrees aside at $s, seed ${seed + k}", out in 28f..45f)
                    assertTrue("hill $hill is ${high - low} degrees high at $s, seed ${seed + k}", high - low in 9f..28f)
                    assertTrue("hill $hill from $low to $high at $s, seed ${seed + k}", low > -44f && high < 44f)
                }
            }
        }
    }

    /** How far the picture changes between two moments: the farthest that something seen moves or appears. */
    private fun changedBetween(shape: AwakeShape, from: Float, to: Float): Float {
        fun picture(s: Float): List<FloatArray> {
            shape.write(AwakeTime(s))
            return listOf(shape.line, shape.threads).flatMap { listOf(it.positions.copyOf(), it.colors.copyOf()) }
        }
        val a = picture(from); val b = picture(to)
        var most = 0f
        for (m in 0..1) for (v in 0 until a[2 * m].size / 3) {
            val before = a[2 * m + 1][v * 4 + 3]; val after = b[2 * m + 1][v * 4 + 3]
            if (before < 0.1f && after < 0.1f) continue
            val moved = hypot(b[2 * m][v * 3] - a[2 * m][v * 3], b[2 * m][v * 3 + 1] - a[2 * m][v * 3 + 1])
            most = maxOf(most, moved)
        }
        return most
    }

    @Test
    fun somethingPlainlyMovesInEverySecond() {
        // Until the drawing wakes, the ribbons of the way in turn and run on.
        for (second in 1..6) {
            val s = second.toFloat()
            var turned = abs(CocoonMotion.firstHead(s + 1f) - CocoonMotion.firstHead(s))
            for (i in 0 until 2) turned += abs(CocoonMotion.secondHead(i, s + 1f) - CocoonMotion.secondHead(i, s))
            for (k in 0 until CocoonMotion.TURNS) turned += CocoonMotion.turnAlpha(k, s) * abs(CocoonMotion.turnAz(k, s + 1f) - CocoonMotion.turnAz(k, s))
            assertTrue("the way in stands at $second: $turned", turned > 0.1f)
        }
        val dot = listOf(AwakeStroke(floatArrayOf(0.05f), floatArrayOf(0f), floatArrayOf(0.008f)))
        for ((k, drawing) in (listOf(dot) + List(12) { drawing(Random(seed + it)) }).withIndex()) {
            val shape = AwakeShape(drawing)
            for (second in 7..60) {
                // In half seconds, so that a wave that comes back to where it was is not taken for stillness.
                val moved = maxOf(changedBetween(shape, second.toFloat(), second + 0.5f), changedBetween(shape, second + 0.5f, second + 1f))
                assertTrue("drawing $k stands at $second s: $moved, seed $seed", moved > 0.002f)
            }
        }
    }

    @Test
    fun theSameBrushDrawsRidgeAfterRidge() {
        val shape = AwakeShape(drawing(Random(seed)))
        fun inked(hill: Int, s: Float): Float {
            shape.write(AwakeTime(s))
            var length = 0f
            for (v in 3 * AwakeShape.THREAD_POINTS until shape.threads.vertices - 4) {
                // The upper points of a ridge's line, one column after the other.
                if ((v - 3 * AwakeShape.THREAD_POINTS) % 4 != 0 || shape.hillOf(v) != hill || shape.hillOf(v + 4) != hill) continue
                if (shape.threads.colors[v * 4 + 3] > 0f && shape.threads.colors[(v + 4) * 4 + 3] > 0f) {
                    val step = abs(shape.threads.positions[(v + 4) * 3] - shape.threads.positions[v * 3])
                    if (step < 0.2f) length += step
                }
            }
            return length
        }
        for (hill in 0..1) {
            var before = 0f
            for (after in floatArrayOf(3f, 4.5f, 6.5f)) {
                val s = InkAwake.BORN[hill] + after
                val now = inked(hill, s)
                assertTrue("hill $hill has no more line at $s than before: $before $now, seed $seed", now > before + 0.05f)
                before = now
            }
        }
    }

    @Test
    fun noTriangleOfAThreadOrHillReachesAcrossThePicture() = eachDrawing { shape, said ->
        for (s in floatArrayOf(9f, 18f, 45f)) {
            shape.write(AwakeTime(s))
            val at = shape.threads.positions
            for (k in shape.threads.indices.indices step 3) {
                val corners = IntArray(3) { shape.threads.indices[k + it] }
                if (corners.all { shape.threads.colors[it * 4 + 3] == 0f }) continue
                for (e in 0..2) {
                    val a = corners[e]; val b = corners[(e + 1) % 3]
                    val long = hypot(at[a * 3] - at[b * 3], at[a * 3 + 1] - at[b * 3 + 1])
                    // The veil hangs straight down; nothing reaches sideways across.
                    assertTrue("a triangle reaches $long at $s, $said", abs(at[a * 3] - at[b * 3]) < 0.16f && long < 0.45f)
                }
            }
        }
    }

    /** The ridges of [hill] as they are drawn, the nearest first: of each column the middle of its line and its strength. */
    private fun ridgeLines(shape: AwakeShape, hill: Int): List<List<FloatArray>> {
        val columns = (3 * AwakeShape.THREAD_POINTS until shape.threads.vertices).filter { shape.hillOf(it) == hill }
        val at = shape.threads.positions
        return columns.chunked(96 * 4).map { ridge ->
            ridge.chunked(4).map { c ->
                // As the person sees it from between the eyes: brought back to the sheet.
                val farther = 1f - at[c[2] * 3 + 2] / 1.308f
                floatArrayOf(at[c[2] * 3] / farther, 0.16f + (at[c[2] * 3 + 1] - 0.16f) / farther, shape.threads.colors[c[0] * 4 + 3])
            }
        }
    }

    @Test
    fun noLineOfARidgeLiesInTheBodyOfANearerOne() {
        var hidden = 0
        for (k in 0 until 200) {
            val shape = AwakeShape(drawing(Random(seed + k)))
            for (s in floatArrayOf(26f, 60f)) {
                shape.write(AwakeTime(s))
                for (hill in 0..1) {
                    val ridges = ridgeLines(shape, hill)
                    for (n in 1 until ridges.size) for (p in ridges[n]) for (m in 0 until n) {
                        val under = ridges[m].zipWithNext().any { (a, b) ->
                            (p[0] - a[0]) * (p[0] - b[0]) <= 0f && abs(b[0] - a[0]) > 1e-5f &&
                                p[1] < a[1] + (b[1] - a[1]) * (p[0] - a[0]) / (b[0] - a[0]) - 0.006f
                        }
                        if (under) {
                            hidden++
                            assertTrue("ridge $n is seen through ridge $m of hill $hill at $s: ${p[2]}, seed ${seed + k}", p[2] < 0.03f)
                        }
                    }
                }
            }
        }
        assertTrue("nothing stands behind anything, seed $seed", hidden > 0)
    }

    @Test
    fun eachMountainIsBroadWithUnequalSummits() {
        for (k in 0 until 100) {
            val shape = AwakeShape(drawing(Random(seed + k)))
            shape.write(AwakeTime(40f))
            for (hill in 0..1) {
                val ridges = ridgeLines(shape, hill)
                if (ridges.isEmpty() || shape.sources.none { it.thread == hill }) continue
                val main = ridges[0]
                val foot = minOf(main.first()[1], main.last()[1])
                val top = main.maxOf { it[1] }
                val wide = abs(main.last()[0] - main.first()[0])
                assertTrue("hill $hill is $wide wide and ${top - foot} high, seed ${seed + k}", wide > 2.5f * (top - main.last()[1]))
                assertTrue("hill $hill is flat, seed ${seed + k}", top - main.last()[1] > 0.15f)
                // Behind, the summits are clearly smaller than the mountain's.
                for (n in 1 until ridges.size) {
                    val own = ridges[n].maxOf { it[1] } - maxOf(ridges[n].first()[1], ridges[n].last()[1])
                    assertTrue("ridge $n of hill $hill is as large as the mountain: $own, seed ${seed + k}", own < 0.85f * (top - main.last()[1]))
                }
            }
        }
    }
}
