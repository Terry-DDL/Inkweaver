package dev.inkweaver.app.paint

import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.Sculptor
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-60: verifies part-axis `SkinUv` gives one consistent projection per body part (neighbouring triangles of
 * the same part never switch projection axis), keeps metric tile size, unwraps seam-straddling triangles smoothly,
 * and optionally writes a side-by-side checker-pattern comparison dump (`SKIN_UV_DUMP`).
 */
class SkinUvTest {
    private fun load(name: String) =
        (DesignParser.parse(File("src/test/resources/ai/answer-$name.json").readText()) as DesignResult.Success).design

    private fun flatPaint(vertexCount: Int): Paint =
        Paint(FloatArray(vertexCount * 4) { 1f }, FloatArray(vertexCount * 4) { 1f })

    @Test
    fun neighbouringTrianglesOfOnePartShareExactProjection() {
        val names = listOf("shelled", "cat", "bird", "fish", "winged", "long")
        val dumpDir = System.getenv("SKIN_UV_DUMP")?.let { File(it) }
        for (name in names) {
            val d = load(name)
            val sc = Sculptor.build(d.parts, 0xffffff)!!
            val mesh = sc.mesh
            val shapes = SkinUv.shapesFor(d)
            val buf = BatchBuffer(PaintTexture.SKIN, PaintLayer.SCULPTURE)
            val triPart = SkinUv.addTo(buf, mesh.positions, mesh.indices, flatPaint(mesh.positions.size / 3), shapes)
            val batch = buf.build()!!

            // Check every shared original edge where both adjacent triangles belong to the same part.
            val edgeToTri = HashMap<Long, Int>(triPart.size * 2)
            var checked = 0
            var mismatches = 0
            var maxDeltaU = 0f
            var maxDeltaV = 0f
            val uv = batch.uvs
            val bIdx = batch.indices
            for (t in triPart.indices) {
                val pid = triPart[t]
                val tiles = shapes[pid].tiles.toFloat()
                // Every triangle's unwrapped span must stay below half a wrap (zero backward seam smear).
                val u0 = uv[bIdx[t * 3] * 2]; val u1 = uv[bIdx[t * 3 + 1] * 2]; val u2 = uv[bIdx[t * 3 + 2] * 2]
                val v0 = uv[bIdx[t * 3] * 2 + 1]; val v1 = uv[bIdx[t * 3 + 1] * 2 + 1]; val v2 = uv[bIdx[t * 3 + 2] * 2 + 1]
                val spanU = max(u0, max(u1, u2)) - min(u0, min(u1, u2))
                val spanV = max(v0, max(v1, v2)) - min(v0, min(v1, v2))
                maxDeltaU = max(maxDeltaU, spanU)
                maxDeltaV = max(maxDeltaV, spanV)
                val nearPole = (0..2).any { c ->
                    val vi = mesh.indices[t * 3 + c] * 3
                    shapes[pid].nearSingularity(mesh.positions[vi], mesh.positions[vi + 1], mesh.positions[vi + 2])
                } || (max(v0, max(v1, v2)) - min(v0, min(v1, v2)) < 0.005f)
                if (!nearPole && tiles >= 2f) {
                    assertTrue("$name tri=$t part=$pid seam smear spanU=$spanU tiles=$tiles u=($u0,$u1,$u2) v=($v0,$v1,$v2)", spanU <= tiles * 0.55f + 1e-3f)
                }

                for (k in 0..2) {
                    val oa = mesh.indices[t * 3 + k]
                    val ob = mesh.indices[t * 3 + (k + 1) % 3]
                    val key = if (oa < ob) (oa.toLong() shl 32) or ob.toLong() else (ob.toLong() shl 32) or oa.toLong()
                    val prev = edgeToTri.putIfAbsent(key, t) ?: continue
                    if (triPart[prev] != pid) continue
                    checked++
                    // For matching original vertex v, UVs modulo `tiles` must match bit-closely (same projection).
                    for (vert in intArrayOf(oa, ob)) {
                        val ca = (0..2).first { mesh.indices[t * 3 + it] == vert }
                        val cb = (0..2).first { mesh.indices[prev * 3 + it] == vert }
                        val ua = uv[bIdx[t * 3 + ca] * 2]; val ub = uv[bIdx[prev * 3 + cb] * 2]
                        val va = uv[bIdx[t * 3 + ca] * 2 + 1]; val vb = uv[bIdx[prev * 3 + cb] * 2 + 1]
                        var du = abs(ua - ub) % tiles
                        if (du > tiles * 0.5f) du = tiles - du
                        if (du > 1e-3f || abs(va - vb) > 1e-3f) mismatches++
                    }
                }
            }
            assertTrue("$name checked=$checked should be non-empty", checked > 50)
            assertEquals("$name neighbouring triangles of one part must share exact projection", 0, mismatches)
            println("SKIN_UV $name parts=${shapes.size} tris=${triPart.size} sharedEdges=$checked maxSpanU=${"%.3f".format(maxDeltaU)} maxSpanV=${"%.3f".format(maxDeltaV)}")

            if (dumpDir != null && name in listOf("winged", "fish", "shelled")) {
                dumpDir.mkdirs()
                val oldBuf = BatchBuffer(PaintTexture.SKIN, PaintLayer.SCULPTURE)
                oldBuf.addMetric(mesh.positions, mesh.normals, mesh.indices, flatPaint(mesh.positions.size / 3))
                val oldB = oldBuf.build()!!
                val fa = BodyFront.angle(d)
                dumpMesh(File(dumpDir, "old_$name.txt"), oldB, fa)
                dumpMesh(File(dumpDir, "new_$name.txt"), batch, fa)
            }
        }
    }

    private fun dumpMesh(file: File, b: PaintedBatch, frontAngle: Float) {
        file.printWriter().use { w ->
            w.println("$frontAngle")
            w.println(b.positions.joinToString(" "))
            w.println(b.uvs.joinToString(" "))
            w.println(b.indices.joinToString(" "))
        }
    }
}
