package dev.inkweaver.app.touch

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.Composition
import dev.inkweaver.app.form.Gait
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.look.Renderer
import dev.inkweaver.app.look.writePng
import dev.inkweaver.app.paint.Flowers
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintTexture
import dev.inkweaver.app.paint.PaintedBatch
import dev.inkweaver.app.paint.WorldLight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

class InkWayTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    /** A new seed at each run; the message of a failure names it. */
    private val seed = TestSeed.value % 100_000

    private fun draw(way: InkWay, path: List<Pair<Float, Float>>, things: List<InkBlock>, speed: Float = 1.5f): InkLine? {
        var t = 0f
        var last = path[0]
        way.begin(last.first, last.second, t, things, 0f, 0f)
        for (p in path.drop(1)) {
            t += hypot(p.first - last.first, p.second - last.second) / speed + 0.001f
            way.move(p.first, p.second, t)
            last = p
        }
        return way.end()
    }

    /** A hand that wanders, turns and trembles. */
    private fun scrawl(r: Random): List<Pair<Float, Float>> {
        var x = r.nextFloat() * 16f - 8f; var z = r.nextFloat() * 16f - 8f
        var a = r.nextFloat() * 6.28f
        val bend = r.nextFloat() * 0.3f - 0.15f
        return List(r.nextInt(3, 160)) {
            a += bend + r.nextFloat() * 0.6f - 0.3f
            val step = r.nextFloat() * 0.25f
            x += cos(a) * step; z += sin(a) * step
            x to z
        }
    }

    private fun things(r: Random) = List(r.nextInt(0, 14)) {
        InkBlock(r.nextFloat() * 20f - 10f, r.nextFloat() * 20f - 10f, 0.2f + r.nextFloat() * 1.3f)
    }

    @Test fun everyLineIsEvenBoundedAndClear() {
        val r = Random(seed)
        var lines = 0
        repeat(600) { n ->
            val things = things(r)
            val pond = InkBlock(r.nextFloat() * 14f - 7f, r.nextFloat() * 14f - 7f, 2f)
            val way = InkWay { x, z -> hypot(x - pond.x, z - pond.z) < pond.radius }
            val line = draw(way, scrawl(r), things, 0.2f + r.nextFloat() * 5f) ?: return@repeat
            lines++
            val why = "seed $seed, line $n"
            assertTrue("$why is ${line.length} m", line.length in InkWay.SHORTEST - 1e-3f..InkWay.LONGEST + 1e-3f)
            for (i in 0 until line.size) {
                val x = line.x(i); val z = line.z(i)
                if (i > 0) assertEquals(why, InkWay.STEP, hypot(x - line.x(i - 1), z - line.z(i - 1)), 0.005f)
                assertTrue("$why stands on the person", hypot(x, z) >= InkWay.FEET)
                for (b in things) assertTrue("$why runs into a thing", hypot(x - b.x, z - b.z) >= b.radius)
                assertTrue("$why is in deep water", hypot(x - pond.x, z - pond.z) >= pond.radius)
            }
        }
        assertTrue("seed $seed made only $lines lines", lines > 200)
    }

    @Test fun aLineGoesRoundAThingAndIsNotCutByIt() {
        val r = Random(seed)
        repeat(60) {
            val radius = 0.3f + r.nextFloat() * 1.2f
            val off = (r.nextFloat() - 0.5f) * radius
            val path = List(81) { i -> -4f + i * 0.1f to -5f + off }
            val line = draw(InkWay(), path, listOf(InkBlock(0f, -5f, radius)))!!
            assertTrue("seed $seed: cut to ${line.length} m round $radius", line.length > 7.4f)
        }
    }

    @Test fun aTapIsNoLineAndANewLineLetsTheOldOneFade() {
        val way = InkWay()
        assertNull(draw(way, listOf(2f to 2f, 2.3f to 2f), emptyList()))
        assertNull(way.line)
        val first = draw(way, List(30) { 2f + it * 0.1f to 2f }, emptyList())!!
        assertNull("a tap", draw(way, listOf(5f to 5f, 5.1f to 5f), emptyList()))
        assertSame(first, way.line)
        val second = draw(way, List(30) { -2f - it * 0.1f to 2f }, emptyList())!!
        assertSame(second, way.line)
        assertSame(first, way.fading)
        assertEquals(2, way.stroke)
    }

    @Test fun whoeverCanGoRunsTheLineAndRestsAtThePersonsEndLookingAtThem() {
        val r = Random(seed)
        var runs = 0
        repeat(300) { n ->
            val way = InkWay()
            val line = draw(way, scrawl(r), emptyList()) ?: return@repeat
            val gait = Gait.values()[r.nextInt(Gait.values().size)]
            var x = r.nextFloat() * 16f - 8f; var z = r.nextFloat() * 16f - 8f
            var heading = r.nextFloat() * 6.28f - 3.14f
            val pace = 0.3f + r.nextFloat() * 2f
            val turn = 0.8f + r.nextFloat() * 1.8f
            val lift = if (gait == Gait.FLY || gait == Gait.SWIM) r.nextFloat() * 3f else 0f
            val run = InkRun.of(gait, line, x, z, 0f, 0f, pace, turn, lift = lift)
            val why = "seed $seed, run $n, $gait"
            if (gait == Gait.NONE) { assertNull(why, run); return@repeat }
            assertNotNull(why, run)
            run!!
            runs++
            val near = BooleanArray(line.size)
            var frames = 0
            while (!run.resting && frames < 60 * 300) {
                run.step(1f / 60f, x, z, heading)
                assertTrue("$why turns too sharply", abs(angle(run.heading - heading)) <= turn / 60f + 1e-4f)
                assertTrue("$why is too fast", run.speed <= pace + 1e-4f)
                assertEquals(why, lift, run.y, 1e-4f)
                x = run.x; z = run.z; heading = run.heading
                for (i in 0 until line.size) if (hypot(line.x(i) - x, line.z(i) - z) < 0.6f) near[i] = true
                frames++
            }
            assertTrue("$why never rests", run.resting)
            assertTrue("$why left out ${near.count { !it }} of ${line.size} points", near.count { it } >= line.size * 0.9f)
            val ends = listOf(0, line.size - 1).map { hypot(line.x(it), line.z(it)) }
            val endAt = if (ends[0] < ends[1]) 0 else line.size - 1
            assertTrue("$why rests away from the person's end", hypot(line.x(endAt) - x, line.z(endAt) - z) < 0.5f)
            repeat(60 * 5) { run.step(1f / 60f, x, z, heading); heading = run.heading }
            assertEquals("$why does not look at them", 0f, abs(angle(atan2(-z, -x) - heading)), 0.01f)
        }
        assertTrue("seed $seed ran only $runs", runs > 80)
    }

    private fun angle(a: Float) = atan2(sin(a), cos(a))

    private fun stroke(land: Land) = Flowers.daisy().let { f ->
        InkStroke3d(f.positions, FloatArray(f.colors.size) { WorldLight.srgbToLinear(f.colors[it]) * 0.92f }, f.indices, land)
    }

    @Test fun theMeshStaysSmallAndLiesOnTheGround() {
        val r = Random(seed)
        val land = Land(Composition.DEEP_VALLEY, level = 2f, seed = seed)
        val shape = stroke(land)
        assertTrue("${shape.indices.size / 3} triangles", shape.indices.size / 3 <= InkStroke3d.MOST_TRIANGLES)
        assertTrue("only ${shape.blooms} flowers", shape.blooms >= 8)
        repeat(100) { n ->
            val line = draw(InkWay(), scrawl(r), emptyList()) ?: return@repeat
            shape.write(line, shape.blooms.toFloat())
            for (v in 0 until shape.positions.size / 3) {
                if (shape.colors[v * 4 + 3] == 0f) continue
                val x = shape.positions[v * 3]; val y = shape.positions[v * 3 + 1]; val z = shape.positions[v * 3 + 2]
                val up = y - land.height(x, z)
                assertTrue("seed $seed, line $n: vertex $v is $up m above the ground", up > -0.05f && up < 0.5f)
            }
        }
    }

    @Test fun aRayMeetsTheGround() {
        val land = Land(Composition.TALL_PEAK, level = 2f, seed = seed)
        val hit = InkWay.onGround(HandRay(P3(0f, 1.6f, 0f), P3(0f, -0.3f, -1f)), land)!!
        assertEquals(land.height(hit.x, hit.z), hit.y, 1e-3f)
        assertNull(InkWay.onGround(HandRay(P3(0f, 1.6f, 0f), P3(0f, 1f, -1f)), Land.FLAT))
    }

    /** Pictures of the mesh itself, under build/inkway. */
    @Test fun pictures() {
        val curve = List(90) { i -> val t = i / 89f; -3.5f + 7f * t to -3f - 4.5f * t - 1.3f * sin(t * 2f * PI.toFloat()) }
        for ((name, land) in listOf("level" to Land.FLAT, "hills" to Land(Composition.DEEP_VALLEY, level = 1f, seed = 7L))) {
            val line = draw(InkWay(), curve, listOf(InkBlock(0.3f, -5f, 0.7f)))!!
            val shape = stroke(land).also { it.write(line, it.blooms.toFloat()) }
            val camera = Renderer(1000, 640, floatArrayOf(0f, land.height(0f, 0f) + 3.2f, 1f), floatArrayOf(0f, land.height(0f, -5f), -5f), 60f)
            camera.sky(floatArrayOf(0.75f, 0.85f, 0.9f), floatArrayOf(0.93f, 0.93f, 0.88f), floatArrayOf(0.5f, 0.62f, 0.4f))
            camera.draw(ground(land), null)
            camera.draw(stone(land, 0.3f, -5f, 0.7f), null)
            val count = shape.positions.size / 3
            camera.draw(
                PaintedBatch(PaintTexture.SOLID, PaintLayer.NEAR, shape.positions, FloatArray(count * 2), shape.colors, shape.colors,
                    shape.indices, transparent = true, twoSided = true),
                null,
            )
            File("build/inkway").mkdirs()
            writePng(File("build/inkway/$name.png"), camera.picture())
        }
    }

    /** Where the thing stands that the line goes round. */
    private fun stone(land: Land, x: Float, z: Float, r: Float): PaintedBatch {
        val at = FloatArray(14 * 3); val color = FloatArray(14 * 4)
        for (v in 0 until 14) {
            val a = v * 2f * PI.toFloat() / 12f
            val px = if (v == 13) x else x + cos(a) * r; val pz = if (v == 13) z else z + sin(a) * r
            at[v * 3] = px; at[v * 3 + 1] = land.height(px, pz) + if (v == 13) 0.4f else 0f; at[v * 3 + 2] = pz
            for (k in 0..2) color[v * 4 + k] = if (v == 13) 0.3f else 0.18f
            color[v * 4 + 3] = 1f
        }
        val indices = IntArray(36) { if (it % 3 == 0) 13 else it / 3 + it % 3 - 1 }
        return PaintedBatch(PaintTexture.SOLID, PaintLayer.NEAR, at, FloatArray(28), color, color, indices, twoSided = true)
    }

    private fun ground(land: Land): PaintedBatch {
        val n = 121
        val at = FloatArray(n * n * 3); val color = FloatArray(n * n * 4)
        for (i in 0 until n) for (j in 0 until n) {
            val v = i * n + j
            val x = -15f + j * 0.25f; val z = 2f - i * 0.25f
            at[v * 3] = x; at[v * 3 + 1] = land.height(x, z) - 0.005f; at[v * 3 + 2] = z
            val light = 1f + (land.height(x + 0.2f, z) - land.height(x - 0.2f, z)) * 0.9f
            color[v * 4] = 0.16f * light; color[v * 4 + 1] = 0.30f * light; color[v * 4 + 2] = 0.10f * light; color[v * 4 + 3] = 1f
        }
        val indices = ArrayList<Int>()
        for (i in 0 until n - 1) for (j in 0 until n - 1) {
            val a = i * n + j
            for (v in intArrayOf(a, a + 1, a + n, a + 1, a + n + 1, a + n)) indices.add(v)
        }
        return PaintedBatch(PaintTexture.SOLID, PaintLayer.NEAR, at, FloatArray(n * n * 2), color, color, indices.toIntArray(), twoSided = true)
    }
}
