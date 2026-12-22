package dev.inkweaver.app.form

import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

internal val SCULPTED = listOf("beast", "fish", "bird", "lighthouse")
internal val FIXTURES = SCULPTED + "land"

internal fun resource(name: String): String =
    checkNotNull(FormFixturesTest::class.java.getResource("/form/$name")) { "Missing $name" }.readText()

internal fun parsed(reply: String): FormDesign = when (val r = DesignParser.parse(reply)) {
    is DesignResult.Success -> r.design
    is DesignResult.Failure -> throw AssertionError("Unexpected failure ${r.reason}")
}

internal fun design(name: String) = parsed(resource("design-$name.json"))

internal fun strokes(name: String): List<FloatArray> =
    (JsonReader(resource("strokes-$name.json")).read() as List<*>).map { stroke ->
        (stroke as List<*>).flatMap { p -> (p as List<*>).map { (it as Double).toFloat() } }.toFloatArray()
    }

/** Finite vertices, unit normals, valid indices, true bounds and no edge used twice in one direction. */
internal fun checkMesh(label: String, mesh: FormMesh, maxTriangles: Int) {
    assertTrue("$label is empty", mesh.triangleCount > 0)
    assertTrue("$label has ${mesh.triangleCount} triangles", mesh.triangleCount <= maxTriangles)
    assertEquals(label, mesh.positions.size, mesh.normals.size)
    assertEquals(label, mesh.positions.size, mesh.colors.size)
    val lo = FloatArray(3) { Float.MAX_VALUE }
    val hi = FloatArray(3) { -Float.MAX_VALUE }
    for (i in mesh.positions.indices) {
        val v = mesh.positions[i]
        assertTrue("$label vertex", v.isFinite())
        assertTrue("$label colour", mesh.colors[i] in 0f..1f)
        lo[i % 3] = minOf(lo[i % 3], v)
        hi[i % 3] = maxOf(hi[i % 3], v)
    }
    val b = mesh.bounds
    assertTrue("$label bounds", floatArrayOf(b.minX, b.minY, b.minZ).contentEquals(lo))
    assertTrue("$label bounds", floatArrayOf(b.maxX, b.maxY, b.maxZ).contentEquals(hi))
    for (i in mesh.normals.indices step 3) {
        val x = mesh.normals[i]; val y = mesh.normals[i + 1]; val z = mesh.normals[i + 2]
        assertEquals("$label normal", 1f, sqrt(x * x + y * y + z * z), 1e-4f)
    }
    for (i in mesh.indices) if (i !in 0 until mesh.vertexCount) fail("$label index $i")
    edges(mesh).let { e -> for (i in 1 until e.size) if (e[i] == e[i - 1]) fail("$label winds inconsistently") }
}

/** Every directed edge has exactly one opposite, so each edge is shared by exactly two triangles. */
internal fun checkClosed(label: String, mesh: FormMesh) {
    val e = edges(mesh)
    for (v in e) {
        val opposite = (v shl 32) or (v ushr 32)
        assertTrue("$label has an open edge", java.util.Arrays.binarySearch(e, opposite) >= 0)
    }
    assertTrue("$label is inside out", signedVolume(mesh) > 0)
}

private fun edges(mesh: FormMesh): LongArray {
    val ix = mesh.indices
    val out = LongArray(ix.size) {
        val next = if (it % 3 == 2) it - 2 else it + 1
        (ix[it].toLong() shl 32) or ix[next].toLong()
    }
    out.sort()
    return out
}

internal fun signedVolume(mesh: FormMesh): Double {
    val p = mesh.positions
    var sum = 0.0
    for (t in mesh.indices.indices step 3) {
        val a = mesh.indices[t] * 3; val b = mesh.indices[t + 1] * 3; val c = mesh.indices[t + 2] * 3
        sum += p[a].toDouble() * (p[b + 1].toDouble() * p[c + 2] - p[b + 2].toDouble() * p[c + 1]) -
            p[a + 1].toDouble() * (p[b].toDouble() * p[c + 2] - p[b + 2].toDouble() * p[c]) +
            p[a + 2].toDouble() * (p[b].toDouble() * p[c + 1] - p[b + 1].toDouble() * p[c])
    }
    return sum / 6
}

/** Checks that reflecting every vertex across z = 0 lands on another vertex. */
internal fun checkSymmetric(label: String, mesh: FormMesh, tolerance: Float) {
    val p = mesh.positions
    val order = (0 until mesh.vertexCount).sortedBy { p[it * 3] }
    val xs = FloatArray(order.size) { p[order[it] * 3] }
    for (i in 0 until mesh.vertexCount) {
        val x = p[i * 3]
        var n = java.util.Arrays.binarySearch(xs, x - tolerance).let { if (it < 0) -it - 1 else it }
        while (n > 0 && xs[n - 1] >= x - tolerance) n--
        var found = false
        while (!found && n < xs.size && xs[n] <= x + tolerance) {
            val o = order[n++] * 3
            found = abs(p[o + 1] - p[i * 3 + 1]) <= tolerance && abs(p[o + 2] + p[i * 3 + 2]) <= tolerance
        }
        if (!found) fail("$label vertex $i has no mirror image")
    }
}

/** Test-only preview. Vertex colours use the common `v x y z r g b` extension. */
internal fun writeObj(file: File, parts: List<Pair<String, FormMesh>>) {
    if (parts.isEmpty()) return
    file.parentFile?.mkdirs()
    file.bufferedWriter().use { w ->
        var base = 1
        for ((name, m) in parts) {
            w.write("o $name\n")
            for (i in m.positions.indices step 3) {
                w.write("v ${m.positions[i]} ${m.positions[i + 1]} ${m.positions[i + 2]} ")
                w.write("${m.colors[i]} ${m.colors[i + 1]} ${m.colors[i + 2]}\n")
            }
            for (i in m.normals.indices step 3) w.write("vn ${m.normals[i]} ${m.normals[i + 1]} ${m.normals[i + 2]}\n")
            for (t in m.indices.indices step 3) {
                w.write("f")
                for (k in 0..2) (m.indices[t + k] + base).let { w.write(" $it//$it") }
                w.write("\n")
            }
            base += m.vertexCount
        }
    }
}
