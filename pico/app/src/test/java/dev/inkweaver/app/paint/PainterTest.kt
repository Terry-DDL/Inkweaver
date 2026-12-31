package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Sculptor
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PainterTest {
    private val painter = Painter(MoodPalette.DAWN)
    private val home = floatArrayOf(0f, 1.6f, 7f)
    private val sphere = Sculptor.build(listOf(Ball(P3(0f, 1.6f, 0f), P3(1f, 1f, 1f), false, 0.1f, false)), 0)!!.mesh

    /** Mean of the three colour channels over the vertices whose normal faces the light by at least, or at most, [edge]. */
    private fun mean(colors: FloatArray, lit: Boolean): Float {
        var sum = 0f; var n = 0
        for (i in 0 until sphere.vertexCount) {
            val q = (0..2).sumOf { (sphere.normals[i * 3 + it] * Painter.LIGHT[it]).toDouble() }
            if (if (lit) q > 0.6 else q < -0.6) { sum += colors[i * 4] + colors[i * 4 + 1] + colors[i * 4 + 2]; n += 3 }
        }
        return sum / n
    }

    @Test
    fun lightFallsFromTheLeftInColourAndInInk() {
        for (pigment in listOf(Pigment.Light, Pigment.Flat(0x2f7f73), Pigment.Gradient(0xcfa56a, 0x3a8a86, 2f))) {
            val p = painter.paint(sphere.positions, sphere.normals, pigment, home)
            // IW-64: shade stays luminous cool blue-green (>= 70% pigment brightness), never black silhouette.
            assertTrue("color lit=${mean(p.color, true)} shade=${mean(p.color, false)}", mean(p.color, true) > mean(p.color, false) * 1.30f)
            assertTrue("ink lit=${mean(p.ink, true)} shade=${mean(p.ink, false)}", mean(p.ink, true) > mean(p.ink, false) * 1.5f)
        }
    }

    @Test
    fun skinCarriesLightUpToOneWithoutPigment() {
        val c = painter.paint(sphere.positions, sphere.normals, Pigment.Light, home).color
        assertEquals("fully lit is one", 1f, (0 until sphere.vertexCount).maxOf { c[it * 4] }, 0.01f)
    }

    @Test
    fun aGradientRunsFromLowToHigh() {
        val up = floatArrayOf(0f, 1f, 0f, 0f, 1f, 0f)
        val c = painter.paint(floatArrayOf(0f, 0f, 0f, 0f, 4f, 0f), up, Pigment.Gradient(0xff0000, 0x0000ff, 2f), home).color
        assertTrue("red foot", c[0] > c[2]); assertTrue("blue top", c[6] > c[4])
    }

    @Test
    fun distanceFadesIntoTheMoodsPaper() {
        for (mood in MoodPalette.entries) {
            val far = Painter(mood).paint(floatArrayOf(0f, 1f, -400f), floatArrayOf(0f, 1f, 0f), Pigment.Flat(0), home).color
            val paper = Painter.rgb(mood.paper)
            for (k in 0..2) assertEquals(Painter.linear(paper[k]), far[k], 0.2f)
        }
    }

    @Test
    fun contoursThickenWithDistanceAndTurnInsideOut() {
        fun shell(z: Float): Pair<Float, Contour> {
            val p = FloatArray(sphere.positions.size) { sphere.positions[it] + if (it % 3 == 2) z else 0f }
            val c = Contours.of(p, sphere.normals, sphere.indices, home)
            var sum = 0f
            for (i in c.positions.indices step 3) sum += length(c.positions[i], c.positions[i + 1] - 1.6f, c.positions[i + 2] - z) - 1f
            return sum * 3 / c.positions.size to c
        }
        val (near, a) = shell(0f)
        val (far, b) = shell(-63f)
        assertTrue("near $near", near in 0.008f..0.03f)
        assertEquals("equally wide on screen", 10f, far / near, 2.5f)
        assertTrue(volume(a.positions, a.indices) < 0 && volume(b.positions, b.indices) < 0)
    }

    @Test
    fun hardEdgesLeaveNoGapInTheContour() {
        val mesh = MeshBuffer().apply { box(0f, 1f, 0f, 0.5f, 0.5f, 0.5f) }.build(dropDegenerate = true)!!
        assertEquals("faces are separate", 24, mesh.vertexCount)
        val c = Contours.of(mesh.positions, mesh.normals, mesh.indices, home)
        assertEquals(8, c.positions.size / 3)
        val edges = HashSet<Pair<Int, Int>>()
        for (t in c.indices.indices) edges.add(c.indices[t] to c.indices[if (t % 3 == 2) t - 2 else t + 1])
        assertEquals(36, edges.size)
        for ((a, b) in edges) assertTrue("open edge", b to a in edges)
    }

    @Test
    fun uvsAreMetresAndSeamsOnlySplitVertices() {
        val out = BatchBuffer(PaintTexture.SKIN, PaintLayer.SCULPTURE)
        out.addMetric(sphere.positions, sphere.normals, sphere.indices, painter.paint(sphere.positions, sphere.normals, Pigment.Light, home))
        val b = out.build()!!
        assertEquals(sphere.triangleCount, b.triangles)
        assertTrue(b.positions.size in sphere.positions.size + 1..sphere.positions.size * 5 / 4)
        for (t in b.indices.indices) {
            val i = b.indices[t]; val j = b.indices[if (t % 3 == 2) t - 2 else t + 1]
            val flat = hypot(b.uvs[i * 2] - b.uvs[j * 2], b.uvs[i * 2 + 1] - b.uvs[j * 2 + 1])
            val d = FloatArray(3) { abs(b.positions[i * 3 + it] - b.positions[j * 3 + it]) }
            // The dropped axis is the one along the normal, so lengths stay close to true.
            val real = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
            assertTrue("never stretched", flat <= real * 1.001f)
            assertTrue("never collapsed", flat >= real * 0.45f)
        }
    }

    @Test
    fun theEveningIsGoldInTheSunAndBlueVioletInTheShade() {
        val sun = SkyPanorama.DUSK.direction()
        /** Red, green, blue of a grey thing, on the side toward the sun or away from it. */
        fun side(mood: MoodPalette, toward: Boolean): FloatArray {
            val c = Painter(mood, light = sun, paintedLight = true)
                .paint(sphere.positions, sphere.normals, Pigment.Flat(0x999999), home).color
            val at = (0 until sphere.vertexCount).filter { i ->
                val q = (0..2).sumOf { (sphere.normals[i * 3 + it] * sun[it]).toDouble() }
                if (toward) q > 0.6 else q < -0.6
            }
            return FloatArray(3) { k -> WorldLight.linearToSrgb(at.map { c[it * 4 + k] }.average().toFloat()) }
        }
        val lit = side(MoodPalette.DUSK, true)
        val shade = side(MoodPalette.DUSK, false)
        assertTrue("gold ${lit.toList()}", lit[0] > lit[1] && lit[1] > lit[2] * 1.2f)
        assertTrue("blue violet ${shade.toList()}", shade[2] > shade[0] * 1.3f && shade[2] > shade[1] * 1.2f)
        fun contrast(mood: MoodPalette) = side(mood, true).sum() / side(mood, false).sum()
        assertTrue("stronger than at dawn", contrast(MoodPalette.DUSK) > contrast(MoodPalette.DAWN) * 1.05f)
    }

    @Test
    fun onlyTheEveningSkyIsDeepenedAndNotAtItsHorizon() {
        for (sky in SkyPanorama.entries) if (sky != SkyPanorama.DUSK) assertEquals(null, sky.grade)
        val grade = SkyPanorama.DUSK.grade!!
        assertEquals(SkyPanorama.GRADE_AT.size, grade.size)
        fun light(c: Int) = (c shr 16 and 0xff) + (c shr 8 and 0xff) + (c and 0xff)
        assertEquals("the horizon as painted", 0xffffff, grade.last())
        for (i in 1 until grade.size) assertTrue(light(grade[i]) > light(grade[i - 1]))
        assertTrue("blue overhead", (grade[0] and 0xff) > (grade[0] shr 16 and 0xff) * 1.5f)
    }

    @Test
    fun eveningGrassStaysGreenInTheShadeAndTurnsHoneyInTheSun() {
        val evening = MeadowLight.forPalette(MoodPalette.DUSK)!!
        val green = floatArrayOf(0.5f, 0.7f, 0.35f)
        val shade = green.copyOf().also { evening.warm(it, 0, 0f, 0.75f) }
        val tip = green.copyOf().also { evening.warm(it, 0, 1f, 0.75f) }
        assertTrue("green in the shade", shade.contentEquals(green))
        assertTrue("honey on the tip ${tip.toList()}", tip[0] > tip[1] && tip[1] > tip[2])
        val dawn = green.copyOf().also { MeadowLight.forPalette(MoodPalette.DAWN)!!.warm(it, 0, 1f, 0.75f) }
        assertTrue("dawn as before", dawn.contentEquals(green))
    }

    @Test
    fun onlyTheEveningDrawsAWarmEdgeTowardTheSun() {
        val points = floatArrayOf(0f, 1f, 0f, 1f, 1f, 0f)
        val ink = floatArrayOf(0.1f, 0.1f, 0.11f)
        val lit = floatArrayOf(1f, 0f)
        fun line(mood: MoodPalette) = Painter(mood, paintedLight = true).line(points, ink, home, lit).color
        val dusk = line(MoodPalette.DUSK)
        assertTrue("warm toward the sun", dusk[0] > dusk[2] * 1.5f)
        assertTrue("cool away from it", dusk[6] > dusk[4])
        val dawn = line(MoodPalette.DAWN)
        for (k in 0..2) assertEquals("dawn keeps one ink", dawn[k], dawn[4 + k], 0.02f)
    }

    @Test
    fun noRangeHidesTheEveningSun() {
        val disc = SkyPanorama.DUSK.elevation
        val pick = kotlin.random.Random(803985L)
        val seeds = listOf(803985L) + List(11) { pick.nextLong(1, 1_000_000) }
        for (seed in seeds) {
            val place = PlacePlan.of(seed, MoodPalette.DUSK.mood, SkyPanorama.DUSK)
            for (style in listOf(Ridge.PEAKS, Ridge.KARST, Ridge.HILLS)) {
                for (batch in Ridges.build(style, MoodPalette.DUSK, seed, place = place)) {
                    val p = batch.positions
                    for (i in p.indices step 3) {
                        val off = kotlin.math.atan2(p[i], -p[i + 2]) - place.sunAzimuth
                        if (abs(off) > EVENING_DISC * 0.7f) continue
                        val up = kotlin.math.atan2(p[i + 1] - SkyPlan.VIEWER_Y, hypot(p[i], p[i + 2]))
                        // Brush marks and summit detail may rise a little over the skyline.
                        assertTrue("seed $seed $style: $up over $disc", up < disc - EVENING_DISC * 0.5f)
                    }
                }
            }
        }
    }
}
