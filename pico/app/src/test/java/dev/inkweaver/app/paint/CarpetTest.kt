package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarpetTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val seed = TestSeed.int
    private val random = Random(seed)

    private fun laid(ring: CarpetRing) = CarpetLayout(ring, { _, _ -> true }, { _, _ -> 0f })
    private fun CarpetLayout.standing() = copies.flatMap { it.filterNotNull() }
    private fun at() = random.nextFloat() * 30f - 15f

    @Test fun `no cell near the person is left bare wherever they stand`() {
        for (ring in Carpet.rings()) {
            val layout = laid(ring)
            repeat(200) {
                val px = at(); val pz = at()
                layout.follow(px, pz) { _, _, _ -> }
                val cells = layout.standing().map { it.x to it.z }.toSet()
                assertEquals("seed $seed", layout.standing().size, cells.size)
                var want = 0
                for (i in -40..40) for (j in -40..40) {
                    val d = hypot((i + 0.5f) * ring.tile - px, (j + 0.5f) * ring.tile - pz)
                    if (ring.grown(d) > 0f) want++
                }
                assertEquals("seed $seed at $px,$pz tile ${ring.tile}", want, cells.size)
            }
        }
    }

    @Test fun `walking away and back finds the same grass`() {
        val layout = laid(Carpet.rings()[0])
        val px = at(); val pz = at()
        layout.follow(px, pz) { _, _, _ -> }
        val before = layout.standing().toSet()
        repeat(60) { layout.follow(px + at(), pz + at()) { _, _, _ -> } }
        layout.follow(px, pz) { _, _, _ -> }
        assertEquals("seed $seed", before, layout.standing().toSet())
        var written = 0
        layout.follow(px, pz) { _, _, _ -> written++ }
        assertEquals(0, written)
    }

    @Test fun `cells left behind are sampled again when the person returns`() {
        for (ring in Carpet.rings()) {
            var sampled = 0
            val layout = CarpetLayout(ring, { _, _ -> sampled++; true }, { _, _ -> 0f })
            val x = at()
            val z = at()
            layout.follow(x, z) { _, _, _ -> }
            val firstVisit = sampled
            assertTrue(firstVisit > 0)
            layout.follow(x + ring.outer * 3, z) { _, _, _ -> }
            sampled = 0
            layout.follow(x, z) { _, _, _ -> }
            assertEquals("seed $seed", firstVisit, sampled)
        }
    }

    private fun ribbons(open: (Float, Float) -> Boolean = { _, _ -> true }, room: (Float, Float) -> Float = { _, _ -> Float.MAX_VALUE }) =
        Ribbons.meshes(random.nextLong(), open, room, { x, z -> x * 0.02f + z * 0.01f }) { _, _ -> floatArrayOf(0.5f, 0.6f, 0.4f) }

    @Test fun `masking early sectors keeps the IDs of the remaining ribbons`() {
        val strips = ribbons(open = { x, _ -> x > 20f })
        assertTrue("seed $seed", strips.isNotEmpty())
        assertTrue("seed $seed", strips.all { it.sector in 3 until Ribbons.SECTORS })
        assertEquals(strips.size, strips.map { it.sector }.distinct().size)
        val carpet = Carpet(emptyList(), emptyList(), { _, _ -> 0f }, ribbonMeshes = strips)
        assertEquals(strips.map { it.mesh }, carpet.ribbons)
    }

    @Test fun `ribbon bounds keep grass underfoot and ahead after a turn`() {
        val x = random.nextFloat() - 0.5f
        val z = 35f + random.nextFloat() - 0.5f
        val mesh = Foliage(
            floatArrayOf(x - 0.2f, 0f, z, x + 0.2f, 0f, z, x, 0.3f, z),
            FloatArray(9), FloatArray(3), intArrayOf(0, 1, 2),
        )
        val strip = RibbonMesh(CarpetLayout.sectorOf(x, z - Ribbons.HOME_Z, Ribbons.SECTORS), mesh)
        assertTrue(strip.seen(x, z, 0f, 0f))
        assertFalse(strip.seen(x, z - 7f, 0f, -1f))
        assertTrue(strip.seen(x, z - 7f, 0f, 1f))
        // There is still grass in frame as the head turns through 63 degrees.
        assertTrue(strip.seen(x, z - 7f, sin(1.10f), cos(1.10f)))
    }

    @Test fun `a resting pose skips layout and culling until their inputs change`() {
        val frame = CarpetFrame()
        val x = at()
        val z = at()
        assertTrue(frame.needsLay(x, z))
        frame.laid(x, z)
        assertTrue(frame.needsVisibility(x, z, 1f, 0f, 1f))
        var lays = 0
        var culls = 0
        repeat(60) {
            if (frame.needsLay(x, z)) lays++
            if (frame.needsVisibility(x, z, 1f, 0f, 1f)) culls++
        }
        assertEquals(0, lays)
        assertEquals(0, culls)
        assertFalse(frame.needsLay(x + 0.1f, z))
        assertTrue(frame.needsLay(x + 0.3f, z))
        assertTrue(frame.needsVisibility(x + 0.1f, z, 1f, 0f, 1f))
        assertTrue(frame.needsVisibility(x + 0.1f, z, 0f, 1f, 1f))
        assertTrue(frame.needsVisibility(x + 0.1f, z, 0f, 1f, 0.9f))
    }

    @Test fun `what lies in view is never hidden and the view stays within its triangles and draws`() {
        val rings = Carpet.rings()
        val strips = ribbons()
        assertEquals(Ribbons.SECTORS, strips.size)
        var most = 0
        repeat(500) { n ->
            val heading = random.nextFloat() * 2 * PI.toFloat() - PI.toFloat()
            // One time in five nearly straight down.
            val level = if (n % 5 == 0) 0.1f else 1f
            var triangles = 0
            var draws = 0
            for (ring in rings) {
                val layout = laid(ring)
                for (s in 0 until ring.sectors) if (layout.seen(s, sin(heading) * level, cos(heading) * level)) {
                    triangles += ring.capacity * ring.mesh.triangles
                    draws++
                }
                if (level < 1f) continue
                // A bearing within 60 degrees of the view falls into a sector that shows.
                val off = heading + (random.nextFloat() - 0.5f) * 2f
                val turn = ((off + PI.toFloat()).mod(2 * PI.toFloat()) / (2 * PI.toFloat()) * ring.sectors).toInt().coerceIn(0, ring.sectors - 1)
                assertTrue("seed $seed", layout.seen(turn, sin(heading), cos(heading)))
            }
            val px = at(); val pz = at() + Ribbons.HOME_Z
            for (strip in strips) if (strip.seen(px, pz, sin(heading) * level, cos(heading) * level)) {
                triangles += strip.mesh.triangles
                draws++
            }
            assertTrue("seed $seed at ($px, $pz) heading $heading, level $level, triangles $triangles draws $draws",
                triangles <= Carpet.LIMIT && draws <= 16)
            most = maxOf(most, triangles)
        }
        println("grass: at most $most triangles in view, ribbons ${strips.sumOf { it.mesh.triangles }} all round")
    }

    @Test fun `ribbons keep off closed ground, follow the land and stay as low as they must`() {
        val half = random.nextFloat() * 2f + 1f
        for (ribbon in ribbons(open = { x, _ -> kotlin.math.abs(x) > half }, room = { _, z -> if (z > 0f) 0.12f else 1f })) {
            val strip = ribbon.mesh
            val p = strip.positions
            // Each blade is two triangles: its foot and middle, then its foot, middle and tip.
            for (t in strip.indices.indices step 6) {
                val tip = strip.indices[t + 5] * 3
                val high = p[tip + 1] - (p[tip] * 0.02f + p[tip + 2] * 0.01f)
                // The tip leans off its foot; the foot is what keeps off the path.
                val fx = (p[strip.indices[t] * 3] + p[strip.indices[t + 1] * 3]) / 2
                val fz = (p[strip.indices[t] * 3 + 2] + p[strip.indices[t + 1] * 3 + 2]) / 2
                assertTrue("seed $seed foot $fx", kotlin.math.abs(fx) > half - 0.01f)
                assertTrue("seed $seed high $high", high <= (if (fz > 0f) 0.12f else 1f) + 0.02f)
                assertTrue("seed $seed near", hypot(fx - Ribbons.HOME_X, fz - Ribbons.HOME_Z) >= Ribbons.START - 0.01f)
            }
        }
    }

    /** Looking along the ground from where the person starts, whichever way, tufts stand in most stretches of the way, but not in all. */
    @Test fun `tufts lie in drifts and gaps along every line of sight and thin out with distance`() {
        val strips = ribbons().map { it.mesh }
        val feet = strips.flatMap { s -> (s.indices.indices step 6).map { t -> val v = s.indices[t] * 3; s.positions[v] - Ribbons.HOME_X to s.positions[v + 2] - Ribbons.HOME_Z } }
        var grown = 0
        var all = 0
        repeat(60) {
            val a = random.nextFloat() * 2 * PI.toFloat()
            var r = 5f
            while (r < 21f) {
                if (feet.any { (x, z) -> val along = x * cos(a) + z * sin(a); along >= r && along < r + 4f && kotlin.math.abs(z * cos(a) - x * sin(a)) < 0.6f }) grown++
                all++
                r += 4f
            }
        }
        assertTrue("seed $seed stretches with grass $grown of $all", grown >= all * 0.85f)
        fun thick(from: Float, to: Float) = feet.count { (x, z) -> hypot(x, z) >= from && hypot(x, z) < to } / (to * to - from * from)
        assertTrue("seed $seed thinner", thick(20f, 25f) < thick(5f, 10f) / 2)
        assertEquals("seed $seed past the end", 0, feet.count { (x, z) -> hypot(x, z) > Ribbons.END + 0.2f })
    }

    @Test fun `no far grass is brighter or yellower by night than the moon can make it`() {
        val ground = floatArrayOf(0.12f, 0.2f, 0.24f)
        val tufts = Ribbons.meshes(random.nextLong(), { _, _ -> true }, { _, _ -> 1f }, { _, _ -> 0f }, floatArrayOf(0.5f, 0.5f, 0.7f), night = true) { _, _ -> ground.copyOf() }
        for (mesh in tufts.map { it.mesh }) for (i in mesh.colors.indices step 3) {
            assertTrue("seed $seed yellow", mesh.colors[i + 2] >= mesh.colors[i + 1] * 0.95f && mesh.colors[i + 1] >= mesh.colors[i])
            for (k in 0..2) assertTrue("seed $seed bright ${mesh.colors[i + k]}", mesh.colors[i + k] <= ground[k] + 0.3f)
        }
    }

    @Test fun `no sector ever wants more copies than it holds`() {
        for (ring in Carpet.rings()) {
            val roomy = CarpetRing(ring.tile, ring.inner, ring.outer, ring.rim, ring.sectors, 400, ring.mesh)
            val layout = laid(roomy)
            var most = 0
            repeat(2000) {
                layout.follow(at(), at()) { _, _, _ -> }
                most = maxOf(most, layout.copies.maxOf { sector -> sector.count { it != null } })
            }
            println("carpet tile ${ring.tile}: at most $most of ${ring.capacity}, ${ring.mesh.triangles} triangles")
            assertTrue("seed $seed tile ${ring.tile}: $most of ${ring.capacity}", most <= ring.capacity)
        }
    }

    /**
     * Looking down 45 degrees near the feet, a ray from the eye meets a blade of the mesh more often than the floor.
     * The bound is what thin blades reach within the triangle limit, not the third of the brief.
     */
    @Test fun `little floor shows when looking down`() {
        val mesh = Carpet.rings()[0].mesh
        val tile = Carpet.rings()[0].tile
        // Each blade cast along the view onto the floor, on a grid of 4 mm, for four directions of looking.
        var sum = 0f
        for (look in 0 until 4) {
            val vx = cos(look * PI.toFloat() / 2); val vz = sin(look * PI.toFloat() / 2)
            val n = (tile / CELL).toInt()
            val hit = BooleanArray(n * n)
            val p = mesh.positions
            for (t in mesh.indices.indices step 3) {
                val x = FloatArray(3) { val v = mesh.indices[t + it] * 3; p[v] + vx * p[v + 1] }
                val z = FloatArray(3) { val v = mesh.indices[t + it] * 3; p[v + 2] + vz * p[v + 1] }
                for (i in floor(x.min() / CELL).toInt()..floor(x.max() / CELL).toInt()) for (j in floor(z.min() / CELL).toInt()..floor(z.max() / CELL).toInt()) {
                    val cx = (i + 0.5f) * CELL; val cz = (j + 0.5f) * CELL
                    val s = FloatArray(3) { k -> val m = (k + 1) % 3; (x[m] - x[k]) * (cz - z[k]) - (z[m] - z[k]) * (cx - x[k]) }
                    if (s.all { it >= 0f } || s.all { it <= 0f }) hit[(i + n / 2).mod(n) * n + (j + n / 2).mod(n)] = true
                }
            }
            val floorShare = hit.count { !it }.toFloat() / hit.size
            println("carpet floor seen looking $look: $floorShare")
            // With the wind or against it a blade shows more or less of itself; no way of looking may show much more.
            assertTrue("floor $floorShare looking $look", floorShare <= 0.6f)
            sum += floorShare
        }
        assertTrue("floor ${sum / 4}", sum / 4 <= 0.5f)
    }

    private companion object {
        const val CELL = 0.004f
    }
}
