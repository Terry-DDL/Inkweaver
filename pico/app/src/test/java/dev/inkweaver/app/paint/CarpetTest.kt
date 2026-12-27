package dev.inkweaver.app.paint

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarpetTest {
    private val seed = Random.nextInt()
    private val random = Random(seed)

    private fun laid(ring: CarpetRing) = CarpetLayout(ring, { _, _ -> true }, { _, _ -> 0f })
    private fun CarpetLayout.standing() = copies.flatMap { it.filterNotNull() }
    private fun at() = random.nextFloat() * 30f - 15f

    @Test fun `no cell near the person is left bare wherever they stand`() {
        for (sample in 1..2) for (ring in Carpet.rings(sample)) {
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
        val layout = laid(Carpet.rings(1)[0])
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

    @Test fun `what lies in view is never hidden and the view holds at most 45000 triangles`() {
        for (sample in 1..2) {
            val rings = Carpet.rings(sample)
            repeat(500) {
                val heading = random.nextFloat() * 2 * PI.toFloat() - PI.toFloat()
                var triangles = 0
                for (ring in rings) {
                    val layout = laid(ring)
                    for (s in 0 until ring.sectors) if (layout.seen(s, sin(heading), cos(heading))) triangles += ring.capacity * ring.mesh.triangles
                    // A bearing within 60 degrees of the view falls into a sector that shows.
                    val off = heading + (random.nextFloat() - 0.5f) * 2f
                    val turn = ((off + PI.toFloat()).mod(2 * PI.toFloat()) / (2 * PI.toFloat()) * ring.sectors).toInt().coerceIn(0, ring.sectors - 1)
                    assertTrue("seed $seed", layout.seen(turn, sin(heading), cos(heading)))
                }
                assertTrue("seed $seed triangles $triangles", triangles <= 45_000)
            }
        }
    }
}
