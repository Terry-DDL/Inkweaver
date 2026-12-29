package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Placement
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldPlan
import kotlin.math.PI
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildingsTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val litKinds = listOf(WorldKind.HOUSE, WorldKind.HUT, WorldKind.PAGODA, WorldKind.PAVILION, WorldKind.STONE_LANTERN)

    @Test
    fun warmPaperHasAHeartAndAQuietDaytimeFace() {
        val rng = Random(TestSeed.value)
        for (level in 0..3) for (kind in litKinds) {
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
                assertEquals(night.positions[i], night.uvs[i / 3 * 2], 0f)
                assertEquals(night.positions[i + 2], night.uvs[i / 3 * 2 + 1], 0f)
                if (i / 3 > night.positions.size / 6) assertEquals(0f, night.colors[i / 3 * 4 + 3], 0f)
            }
            assertTrue(night.colors.contentEquals(paint(placed, mesh, MoodPalette.NIGHT).single { it.transparent }.colors))
        }
    }

    @Test
    fun groundLightStaysOutOfTheTapBox() {
        val seed = TestSeed.value
        val rng = Random(seed)
        val places = litKinds.mapIndexed { i, kind ->
            Placement(kind, (i - 2) * 6f + rng.nextFloat(), -8f - rng.nextFloat() * 2f, 0.75f + rng.nextFloat() * 0.35f)
        }
        fun boxes(mood: Mood): Map<WorldKind, FloatArray> {
            val plan = WorldPlan(mood, Ground.GRASS, Ridge.PEAKS, SkyLight.NONE, emptyList(), places)
            val skin = Skin(SkinPattern.NONE, 0xefe4cf, 0x2a2220, 0f)
            val design = FormDesign("", "", DesignKind.LANDSCAPE, null, skin, emptyList(), emptyList(), plan)
            val world = PaintedWorld.of(FormEngine.build(design, seed, PaintLimits.FORM), skin, seed, PaintLimits(fields = 0))
            return world.itemRanges.filterKeys { it.drawnScenery && it.kind in litKinds }.map { (item, ranges) ->
                assertTrue("${item.kind} owns transparent geometry at $mood", ranges.none { it.batch.transparent })
                // PlacePlan changes the key light with the mood, which changes the ink contour's width.
                val body = ranges.filter { it.batch.texture == PaintTexture.GRAIN }
                val box = checkNotNull(ActBox.around(body.mapNotNull { ActBox.of(it.batch.positions, it.from, it.to) }))
                item.kind to floatArrayOf(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)
            }.toMap()
        }
        val day = boxes(Mood.NOON)
        assertEquals(litKinds.toSet(), day.keys)
        for (mood in listOf(Mood.DUSK, Mood.NIGHT)) {
            val lit = boxes(mood)
            assertEquals(day.keys, lit.keys)
            for (kind in litKinds) assertArrayEquals("$kind at $mood", day.getValue(kind), lit.getValue(kind), 0f)
        }
    }

    @Test
    fun aHouseShowsTwoWarmFrontWindowsAtEveryDetailLevel() {
        for (level in 0..3) {
            val batch = PaintedWorld.item(WorldKind.HOUSE, 0, level, palette = MoodPalette.NIGHT)
                .first { it.texture == PaintTexture.GRAIN && !it.transparent }
            val warm = (batch.colors.indices step 4).map { it / 4 }.filter { v ->
                val i = v * 4
                batch.positions[v * 3 + 2] > 1f && batch.colors[i] > 0.62f && batch.colors[i + 2] < batch.colors[i] * 0.36f
            }
            assertTrue("Left window at detail $level", warm.any { batch.positions[it * 3] < -0.5f })
            assertTrue("Right window at detail $level", warm.any { batch.positions[it * 3] > 0.5f })
        }
    }

    @Test
    fun everyHouseOfTheFamilyShowsAWarmFrontWindowAtEveryDetailLevel() {
        for (variant in 0 until HouseCraft.VARIANTS) for (level in 0..3) {
            val batch = PaintedWorld.item(WorldKind.HOUSE, variant, level, palette = MoodPalette.NIGHT)
                .first { it.texture == PaintTexture.GRAIN && !it.transparent }
            val warm = (batch.colors.indices step 4).count {
                batch.positions[it / 4 * 3 + 2] > 0.3f && batch.colors[it] > 0.62f && batch.colors[it + 2] < batch.colors[it] * 0.36f
            }
            assertTrue("House $variant at detail $level", warm > 0)
        }
    }

    private fun paint(placed: Placed, mesh: ItemMesh, palette: MoodPalette): List<PaintedBatch> {
        val out = Batches()
        Placer(placed, Painter(palette), palette, out).add(mesh)
        return out.build()
    }
}
