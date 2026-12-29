package dev.inkweaver.app.content

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlowShellTest {
    /** A closed egg of random thickness, each triangle with its own corners, wound to face outward. */
    private fun egg(random: Random): Pair<FloatArray, IntArray> {
        val r = FloatArray(3) { 0.01f + random.nextFloat() * 0.08f }
        val sides = 12
        fun at(row: Int, side: Int): FloatArray {
            val lat = Math.PI * row / 8 - Math.PI / 2
            val lon = 2 * Math.PI * (side % sides) / sides
            val ring = if (row == 0 || row == 8) 0.0 else cos(lat)
            return floatArrayOf((r[0] * ring * cos(lon)).toFloat(), (r[1] * sin(lat)).toFloat(), (-r[2] * ring * sin(lon)).toFloat())
        }
        val positions = ArrayList<Float>()
        fun face(a: FloatArray, b: FloatArray, c: FloatArray) = listOf(a, b, c).forEach { p -> p.forEach { positions += it } }
        for (row in 0 until 8) for (i in 0 until sides) {
            if (row > 0) face(at(row, i), at(row, i + 1), at(row + 1, i + 1))
            if (row < 7) face(at(row, i), at(row + 1, i + 1), at(row + 1, i))
        }
        return positions.toFloatArray() to IntArray(positions.size / 3) { it }
    }

    /** Six times the volume inside: above zero where the faces look outward. */
    private fun volume(p: FloatArray, faces: IntArray, from: Int, to: Int): Float {
        var sum = 0f
        for (i in from until to step 3) {
            val (a, b, c) = List(3) { faces[i + it] * 3 }
            sum += p[a] * (p[b + 1] * p[c + 2] - p[b + 2] * p[c + 1]) - p[a + 1] * (p[b] * p[c + 2] - p[b + 2] * p[c]) +
                p[a + 2] * (p[b] * p[c + 1] - p[b + 1] * p[c])
        }
        return sum
    }

    @Test
    fun theLightFollowsTheOutlineCloselyAndShowsOnlyPastIt() {
        val random = Random(System.nanoTime())
        repeat(20) {
            val (positions, indices) = egg(random)
            val width = 0.002f + random.nextFloat() * 0.01f
            val shell = glowShell(positions, indices, width)
            val count = positions.size / 3
            val layers = shell.alphas.size / count
            var widest = 0f
            for (v in shell.alphas.indices) {
                val from = v % count * 3
                val far = sqrt((0..2).sumOf { axis -> (shell.positions[v * 3 + axis] - positions[from + axis]).toDouble().let { it * it } }).toFloat()
                assertTrue("within the width", far <= width * 1.001f)
                widest = maxOf(widest, far)
                // Corners in one place go the same way: no gap along an edge.
                val twin = (0 until count).first { u -> (0..2).all { abs(positions[u * 3 + it] - positions[from + it]) < 1e-5f } }
                val mine = v / count * count + twin
                for (axis in 0..2) assertEquals(shell.positions[mine * 3 + axis], shell.positions[v * 3 + axis], 1e-5f)
            }
            assertEquals("it reaches the width", width, widest, width * 0.01f)
            var soft = 0f
            for (layer in 0 until layers) {
                val turned = volume(shell.positions, shell.indices, layer * indices.size, (layer + 1) * indices.size) < 0f
                // All but the faint warmth on the thing itself are inside out: they cannot lie in front of it.
                if (!turned) assertTrue("warmth is faint", shell.alphas[layer * count] <= 0.25f) else soft += shell.alphas[layer * count]
            }
            assertTrue("seen", soft > 0.6f)
        }
    }

    @Test
    fun theFrameOfTheSheetIsFourClosedBarsFacingOutward() {
        val random = Random(System.nanoTime())
        repeat(20) {
            val w = 0.1f + random.nextFloat()
            val h = 0.1f + random.nextFloat()
            val thick = 0.001f + random.nextFloat() * 0.01f
            val (positions, indices) = frameShape(w, h, thick)
            for (bar in 0 until 4) assertTrue("outward", volume(positions, indices, bar * 36, (bar + 1) * 36) > 0f)
            // Nothing fills the middle.
            for (v in positions.indices step 3) assertTrue(abs(positions[v]) >= w - thick || abs(positions[v + 1]) >= h - thick)
        }
    }

    @Test
    fun theLightHasABrightLineCloseToTheThing() {
        val (positions, indices) = egg(Random(System.nanoTime()))
        val shell = glowShell(positions, indices, 0.01f)
        assertTrue(shell.alphas.take(positions.size / 3).all { it >= GLOW_LINE_ALPHA })
        assertTrue(shell.alphas.drop(positions.size / 3).all { it < GLOW_LINE_ALPHA })
    }
}
