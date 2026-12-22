package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldItem
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

/**
 * Test-only preview. Each batch is one object named after its texture, layer and flags. Vertex colours are
 * linear and use the common `v x y z r g b` extension; an alpha below 1 follows as an `#a` comment.
 */
internal fun writePaintObj(file: File, batches: List<PaintedBatch>, ink: Boolean = false) {
    file.parentFile?.mkdirs()
    file.bufferedWriter().use { w ->
        var base = 1
        for (b in batches) {
            val flags = (if (b.transparent) "-transparent" else "") + if (b.twoSided) "-twosided" else ""
            w.write("o ${b.texture}-${b.layer}$flags\n")
            val c = if (ink) b.inkColors else b.colors
            for (i in 0 until b.positions.size / 3) {
                w.write("v ${b.positions[i * 3]} ${b.positions[i * 3 + 1]} ${b.positions[i * 3 + 2]} ")
                w.write("${c[i * 4]} ${c[i * 4 + 1]} ${c[i * 4 + 2]}\n")
                if (c[i * 4 + 3] < 1f) w.write("#a ${c[i * 4 + 3]}\n")
            }
            for (i in 0 until b.uvs.size / 2) w.write("vt ${b.uvs[i * 2]} ${b.uvs[i * 2 + 1]}\n")
            for (t in b.indices.indices step 3) {
                w.write("f")
                for (k in 0..2) (b.indices[t + k] + base).let { w.write(" $it/$it") }
                w.write("\n")
            }
            base += b.positions.size / 3
        }
    }
}

/** Finite values, colours in range, valid indices, no edge used twice in one direction, no empty triangles. */
internal fun checkBatch(label: String, b: PaintedBatch) {
    val n = b.positions.size / 3
    assertTrue("$label is empty", b.triangles > 0)
    assertEquals(label, 0, b.indices.size % 3)
    assertEquals("$label uvs", n * 2, b.uvs.size)
    assertEquals("$label colours", n * 4, b.colors.size)
    assertEquals("$label ink", n * 4, b.inkColors.size)
    for (v in b.positions) if (!v.isFinite()) fail("$label position $v")
    for (v in b.uvs) if (!v.isFinite()) fail("$label uv $v")
    for (c in listOf(b.colors, b.inkColors)) for (v in c) if (v !in 0f..1f) fail("$label colour $v")
    if (!b.transparent) for (i in 3 until b.colors.size step 4) if (b.colors[i] != 1f) fail("$label is opaque but has alpha")
    for (i in b.indices) if (i !in 0 until n) fail("$label index $i")
    val edges = LongArray(b.indices.size) {
        val next = if (it % 3 == 2) it - 2 else it + 1
        (b.indices[it].toLong() shl 32) or b.indices[next].toLong()
    }
    edges.sort()
    for (i in 1 until edges.size) if (edges[i] == edges[i - 1]) fail("$label winds inconsistently")
    if (b.texture == PaintTexture.SOLID) for (t in b.indices.indices step 3) {
        assertTrue("$label has an empty contour triangle", Contours.area(b.positions, b.indices[t], b.indices[t + 1], b.indices[t + 2]) > 0f)
    }
}

/** Positive when closed surfaces face out. */
internal fun volume(positions: FloatArray, indices: IntArray): Double {
    var sum = 0.0
    fun p(i: Int, k: Int) = positions[i * 3 + k].toDouble()
    for (t in indices.indices step 3) {
        val a = indices[t]; val b = indices[t + 1]; val c = indices[t + 2]
        sum += p(a, 0) * (p(b, 1) * p(c, 2) - p(b, 2) * p(c, 1)) - p(a, 1) * (p(b, 0) * p(c, 2) - p(b, 2) * p(c, 0)) +
            p(a, 2) * (p(b, 0) * p(c, 1) - p(b, 1) * p(c, 0))
    }
    return sum / 6
}

/** All batches, with every copy of the moving items put in its place. */
internal fun PaintedWorld.everything() = batches + movers.flatMap { m -> m.items.map { m.batch.at(it) } }

private fun PaintedBatch.at(p: WorldItem): PaintedBatch {
    val c = cos(p.yaw); val s = sin(p.yaw)
    val q = FloatArray(positions.size)
    for (i in q.indices step 3) {
        q[i] = (positions[i] * c + positions[i + 2] * s) * p.scale + p.x
        q[i + 1] = positions[i + 1] * p.scale + p.y
        q[i + 2] = (positions[i + 2] * c - positions[i] * s) * p.scale + p.z
    }
    return PaintedBatch(texture, layer, q, uvs, colors, inkColors, indices, transparent, twoSided)
}
