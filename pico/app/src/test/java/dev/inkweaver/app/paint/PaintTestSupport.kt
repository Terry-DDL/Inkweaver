package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import java.io.File
import kotlin.math.abs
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

/** All batches in drawing order, with every copy of the moving items and of the fields put in its place. */
internal fun PaintedWorld.everything(): List<PaintedBatch> = everything { true }

internal fun PaintedWorld.everything(includeMover: (WorldItem) -> Boolean): List<PaintedBatch> {
    val (clear, solid) = batches.partition { it.transparent }
    return solid + movers.flatMap { m -> m.items.filter(includeMover).map { m.batch.at(it) } } +
        fields.map { it.planted() } + clear + listOfNotNull(shadows)
}

/** Tall scenery between the cloud summit at (0, 7) and the central flight space. */
internal fun PaintedWorld.countMiddleIntruders(ignored: Map<PaintedBatch, List<ItemRange>> = emptyMap()): Int {
    var hits = 0
    for (b in batches) {
        if (b.layer == PaintLayer.RIDGES || b.layer == PaintLayer.SCULPTURE) continue
        val pos = b.positions
        val spans = ignored[b].orEmpty()
        for (i in pos.indices step 3) {
            if (spans.any { i / 3 in it.from until it.to }) continue
            if (pos[i + 1] > 0.75f && pos[i + 2] in -3.5f..6.2f && abs(pos[i]) < 2.8f) hits++
        }
    }
    return hits
}

/** The copies of a field as world items, so that tests can place them like any other. */
internal fun PaintedField.items() = List(count) { n ->
    val o = n * PaintedField.STRIDE
    WorldItem(WorldKind.REED, copies[o], copies[o + 1], copies[o + 2], copies[o + 3], copies[o + 4])
}

/** Every vertex of every copy: field, x, height, z. */
internal fun PaintedWorld.eachPlant(look: (PaintedField, Float, Float, Float) -> Unit) {
    for (f in fields) for (i in f.items()) f.batch.at(i).positions.let { p -> for (v in p.indices step 3) look(f, p[v], p[v + 1], p[v + 2]) }
}

/** All copies as one batch. */
private fun PaintedField.planted(): PaintedBatch {
    val all = items().map { batch.at(it) }
    val n = batch.positions.size / 3
    fun join(part: (PaintedBatch) -> FloatArray) = FloatArray(all.size * part(batch).size) { part(all[it / part(batch).size])[it % part(batch).size] }
    return PaintedBatch(
        batch.texture, batch.layer, join { it.positions }, join { it.uvs }, join { it.colors }, join { it.inkColors },
        IntArray(all.size * batch.indices.size) { batch.indices[it % batch.indices.size] + it / batch.indices.size * n }, batch.transparent, batch.twoSided,
    )
}

internal fun PaintedBatch.at(p: WorldItem): PaintedBatch {
    val c = cos(p.yaw); val s = sin(p.yaw)
    val q = FloatArray(positions.size)
    for (i in q.indices step 3) {
        q[i] = (positions[i] * c + positions[i + 2] * s) * p.scale + p.x
        q[i + 1] = positions[i + 1] * p.scale + p.y
        q[i + 2] = (positions[i + 2] * c - positions[i] * s) * p.scale + p.z
    }
    return PaintedBatch(texture, layer, q, uvs, colors, inkColors, indices, transparent, twoSided)
}

/** On dry land and under water: 125,000 triangles for the world and 60,000 for the fields. */
internal val PaintedWorld.rich get() = patches != null || setting == Setting.UNDERWATER

/** The triangle limit that applies to a world. */
internal val PaintedWorld.limit get() = PaintLimits().let { if (rich) it.land + it.fields else if (ground == Ground.WATER) it.water else it.triangles }

/** Everything that every world must keep, on any ground and in any mood. */
internal fun checkWorld(label: String, w: PaintedWorld, limit: Int = w.limit) {
    for (b in w.batches + w.movers.map { it.batch } + w.fields.map { it.batch } + listOfNotNull(w.shadows, w.subjectShadow, w.petals?.petal)) checkBatch("$label ${b.texture} ${b.layer}", b)
    assertTrue("$label ${w.triangles} triangles", w.triangles <= limit)
    assertTrue("$label ${w.batchCount} batches", w.batchCount <= 30)
    assertTrue("$label ${w.fields.size} fields", w.fields.size <= 16)
    assertTrue("$label ${w.fields.sumOf { it.triangles }} triangles in fields", w.fields.sumOf { it.triangles } <= if (w.rich) 60_000 else 35_000)
    if (w.rich) assertTrue("$label without fields", w.triangles - w.fields.sumOf { it.triangles } <= 125_000)
    val expectedRidges = if (w.setting != Setting.UNDERWATER && w.ground == Ground.SAND) 3 else 5
    assertEquals("$label ridges", expectedRidges, w.batches.count { it.layer == PaintLayer.RIDGES })
    for (f in w.fields) {
        assertTrue("$label ${f.name} is empty", f.count > 0 && f.copies.size % PaintedField.STRIDE == 0)
        assertTrue("$label ${f.name}", f.copies.all { it.isFinite() })
        for (n in 0 until f.count) assertTrue("$label ${f.name} scale", f.copies[n * PaintedField.STRIDE + 4] in 0.05f..4f)
    }
}
