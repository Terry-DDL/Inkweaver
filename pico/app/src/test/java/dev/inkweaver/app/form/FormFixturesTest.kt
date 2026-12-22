package dev.inkweaver.app.form

import java.io.File
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FormFixturesTest {
    private val limits = FormLimits()
    private val preview = File("build/form-preview")

    @Test
    fun everyFixtureBuildsWithinBudget() {
        val report = StringBuilder("Triangles and median times in a warm JVM on this computer. These are not headset times.\n")
        // Warm up first, so that the first fixture is not charged for compilation.
        repeat(8) { for (name in FIXTURES) run(name) }
        for (name in FIXTURES) {
            val d = design(name)
            val built = FormEngine.build(d, 7)
            val inflated = FormEngine.inflate(strokes(name))!!
            val body = inflated.body!!
            checkMesh("$name body", body, limits.inflatedTriangles)
            checkClosed("$name body", body)

            if (name == "land") {
                assertNull(built.sculpture)
                assertTrue(built.details.isEmpty())
            } else {
                val s = built.sculpture!!.mesh
                checkMesh("$name sculpture", s, limits.sculptureTriangles)
                checkClosed("$name sculpture", s)
                checkBounds(name, s, d)
            }
            for (g in built.details) checkMesh("$name detail", g.mesh, limits.detailTriangles)
            val detail = built.details.sumOf { it.mesh.triangleCount }
            assertTrue("$name details", detail <= limits.detailTriangles)
            assertTrue("$name world", built.world.items.size > 20)

            writeObj(
                File(preview, "$name-design.obj"),
                listOfNotNull(built.sculpture?.let { "sculpture" to it.mesh }) +
                    built.details.map { (if (it.eyes) "eyes_" else "detail_") + "%06x".format(it.color) to it.mesh },
            )
            writeObj(File(preview, "$name-drawing.obj"), listOfNotNull("body" to body, inflated.marks?.let { "marks" to it }))
            File(preview, "$name-world.csv").writeText(
                "kind,x,y,z,yaw,scale\n" +
                    built.world.items.joinToString("\n") { "${it.kind},${it.x},${it.y},${it.z},${it.yaw},${it.scale}" } + "\n",
            )

            val times = List(9) { run(name) }
            fun median(k: Int) = times.map { it[k] }.sorted()[4]
            val total = times.map { it.sum() }.sorted()[4]
            report.append(
                "%-10s body %5d + marks %4d | sculpture %5d (step %.4f) | details %5d in %d groups | world %3d, dropped %d | ".format(
                    name, body.triangleCount, inflated.marks?.triangleCount ?: 0, built.sculpture?.mesh?.triangleCount ?: 0,
                    built.sculpture?.field?.step ?: 0f, detail, built.details.size, built.world.items.size, built.world.dropped,
                ),
            )
            report.append(
                "ms: parse %.1f inflate %.1f sculpt %.1f details %.1f world %.1f total %.1f\n"
                    .format(median(0), median(1), median(2), median(3), median(4), total),
            )
            assertTrue("$name took $total ms", total < 1000)
        }
        File(preview, "report.txt").writeText(report.toString())
        println(report)
    }

    /** Runs every stage once and returns milliseconds for parse, inflate, sculpt, details and world. */
    private fun run(name: String): DoubleArray {
        val json = resource("design-$name.json")
        val drawing = strokes(name)
        val t = LongArray(6)
        t[0] = System.nanoTime()
        val d = parsed(json)
        t[1] = System.nanoTime()
        Inflater.build(drawing)
        t[2] = System.nanoTime()
        val s = Sculptor.build(d.parts, d.skin.tint)
        t[3] = System.nanoTime()
        val details = DetailBuilder.build(d.details, s)
        t[4] = System.nanoTime()
        WorldLayout.of(d, 7, listOfNotNull(s?.mesh) + details.map { it.mesh })
        t[5] = System.nanoTime()
        return DoubleArray(5) { (t[it + 1] - t[it]) / 1e6 }
    }

    /** Expected extents worked out by hand from the parts: outermost node plus or minus its radius. */
    private fun checkBounds(name: String, mesh: FormMesh, design: FormDesign) {
        val b = mesh.bounds
        val expected = when (name) {
            "beast" -> floatArrayOf(-2.4f, -0.04f, -0.58f, 1.44f, 2.94f, 0.58f)
            "fish" -> floatArrayOf(-3f, 1.58f, -1.12f, 2.2f, 3.82f, 1.12f)
            "bird" -> floatArrayOf(-1.77f, 0.055f, -0.46f, 1.42f, 3.24f, 0.46f)
            else -> floatArrayOf(-1.32f, -0.42f, -0.95f, 1.4f, 3.68f, 1.05f)
        }
        val actual = floatArrayOf(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ)
        for (i in 0..5) assertEquals("$name bound $i of ${design.name}", expected[i], actual[i], 0.12f)
    }

    @Test
    fun repeatedAndParallelBuildsAreIdentical() {
        val d = design("beast")
        val first = FormEngine.build(d, 7)
        val others = List(4) { d }.parallelStream().map { FormEngine.build(it, 7) }.toList()
        for (o in others) {
            assertTrue(first.sculpture!!.mesh.positions.contentEquals(o.sculpture!!.mesh.positions))
            assertTrue(first.sculpture.mesh.indices.contentEquals(o.sculpture.mesh.indices))
            assertEquals(first.world.items, o.world.items)
        }
    }

    @Test
    fun cancellingStopsEveryStage() {
        val d = design("beast")
        var checks = 0
        FormEngine.build(d, 7, cancel = { checks++; false })
        assertTrue("only $checks checks", checks > 100)
        for (stop in listOf(1, checks / 4, checks / 2, checks - 1)) {
            var seen = 0
            assertThrows(CancellationException::class.java) { FormEngine.build(d, 7, cancel = { ++seen >= stop }) }
            assertEquals("stops at once", stop, seen)
        }
        assertThrows(CancellationException::class.java) { FormEngine.inflate(strokes("beast"), cancel = { true }) }
        assertThrows(CancellationException::class.java) { DetailBuilder.build(d.details, null, cancel = { true }) }
        assertThrows(CancellationException::class.java) { WorldLayout.of(d, 7, cancel = { true }) }
    }
}
