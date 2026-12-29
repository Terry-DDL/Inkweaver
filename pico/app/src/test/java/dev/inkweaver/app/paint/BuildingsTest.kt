package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import kotlin.math.PI
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildingsTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    @Test
    fun warmPaperHasAHeartAndAQuietDaytimeFace() {
        val rng = Random(TestSeed.value)
        for (level in 0..3) for (kind in listOf(WorldKind.HOUSE, WorldKind.HUT, WorldKind.PAGODA, WorldKind.PAVILION, WorldKind.STONE_LANTERN)) {
            val item = WorldItem(kind, rng.nextFloat() * 5f, 0f, -3f, rng.nextFloat() * 2f * PI.toFloat(), 0.8f)
            val placed = Placed(item, 0, 0f).apply { this.level = level }
            val mesh = WorldKit.build(kind, 0, level)
            val noon = paint(placed, mesh, MoodPalette.NOON)
            val dusk = paint(placed, mesh, MoodPalette.DUSK)
            val night = paint(placed, mesh, MoodPalette.NIGHT)
            val a = noon.first().colors
            val b = dusk.first().colors
            val c = night.first().colors
            assertEquals(a.size, c.size)
            val amber = (c.indices step 4).filter { c[it] > 0.62f && c[it + 2] < c[it] * 0.36f }
            assertTrue("$kind at detail $level has no warm centre", amber.isNotEmpty())
            assertTrue("$kind at detail $level has no quiet paper at noon", amber.any { a[it + 2] > c[it + 2] + 0.10f })
            assertTrue("$kind at detail $level has no warm dusk paper", amber.any { b[it + 2] < b[it] * 0.5f })
            assertTrue("$kind at detail $level has flat paper", amber.maxOf { c[it + 1] } - amber.minOf { c[it + 1] } > 0.02f)
        }
    }

    @Test
    fun gardenLanternWashStaysLocalAndSteady() {
        val rng = Random(TestSeed.value)
        repeat(8) {
            val item = WorldItem(WorldKind.STONE_LANTERN, rng.nextFloat() * 8f, 0f, rng.nextFloat() * -8f,
                rng.nextFloat() * 2f * PI.toFloat(), 0.75f + rng.nextFloat() * 0.5f)
            val placed = Placed(item, 0, 0f)
            val mesh = WorldKit.build(item.kind, 0, placed.level)
            assertTrue(paint(placed, mesh, MoodPalette.NOON).none { it.transparent })
            val night = paint(placed, mesh, MoodPalette.NIGHT).single { it.transparent }
            val dusk = paint(placed, mesh, MoodPalette.DUSK).single { it.transparent }
            assertTrue(night.colors[3] > dusk.colors[3] && dusk.colors[3] > 0f)
            for (i in night.positions.indices step 3) {
                val x = night.positions[i] - item.x
                val y = night.positions[i + 1] - 1.16f * item.scale
                val z = night.positions[i + 2] - item.z
                assertTrue("Wash reaches beyond 2 m", x * x + y * y + z * z <= 4.0001f)
                if (i / 3 > night.positions.size / 6) assertEquals(0f, night.colors[i / 3 * 4 + 3], 0f)
            }
            assertTrue(night.colors.contentEquals(paint(placed, mesh, MoodPalette.NIGHT).single { it.transparent }.colors))
        }
    }

    private fun paint(placed: Placed, mesh: ItemMesh, palette: MoodPalette): List<PaintedBatch> {
        val out = Batches()
        Placer(placed, Painter(palette), palette, out).add(mesh)
        return out.build()
    }
}
