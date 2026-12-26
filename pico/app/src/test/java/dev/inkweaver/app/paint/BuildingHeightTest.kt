package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Composition
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.Filler
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Placement
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.SetPieces
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.WorldPlan
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class BuildingHeightTest {
    @Test
    fun buildingAnchorsAgreeWithPaintedFoundationsOnHills() {
        val seeds = Random(System.getProperty("inkweaver.height.seed")?.toLong() ?: 19755231L)
        var anchors = 0
        var gaps = 0
        var birds = 0
        var missedPerches = 0
        var missedFloors = 0
        var missedTables = 0
        val kinds = listOf(WorldKind.HUT, WorldKind.GATE, WorldKind.STONE_LANTERN, WorldKind.PAVILION, WorldKind.HOUSE, WorldKind.PAGODA)
        repeat(48) { n ->
            val seed = seeds.nextLong()
            val random = Random(seed)
            val kind = kinds[n % kinds.size]
            val placement = Placement(kind, random.nextFloat() * 40f - 20f, -16f - random.nextFloat() * 24f, 0.65f + random.nextFloat() * 1.2f)
            val plan = WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), listOf(placement))
            val design = FormDesign("Hill", "", DesignKind.LANDSCAPE, null, Skin(SkinPattern.NONE, 0, 0, 0f), emptyList(), emptyList(), plan)
            val layout = WorldLayout.of(design, seed, composition = Composition.entries[(n / kinds.size) % Composition.entries.size])
            val item = layout.items.first()
            val foundation = WorldKit.build(kind, 0, 0).pieces.first()
            val points = paint(item, ItemMesh(listOf(foundation), emptyList()))
            val local = foundation.mesh.positions
            val top = (1 until local.size step 3).maxOf { local[it] }
            val paintedTop = (1 until points.size step 3).maxOf { points[it] }
            if (abs(paintedTop - (item.y + top * item.scale)) > 0.03f) anchors++
            val bottom = (1 until points.size step 3).minOf { points[it] }
            if ((1 until points.size step 3).any {
                points[it] == bottom && bottom - layout.land.height(points[it - 1], points[it + 1]) > 0.03f
            }) gaps++

            if (kind in Filler.PERCHES) {
                val bird = layout.items.single { it.kind == WorldKind.SONGBIRD && it.x == item.x && it.z == item.z }
                val roof = painted(item, WorldKit.build(kind, 0, 0))
                val feet = paint(bird)
                val low = bottom(feet)
                val contacts = (1 until feet.size step 3).filter { feet[it] <= low + 0.002f }
                    .map { feet[it] - surfaceAt(roof, feet[it - 1], feet[it + 1]) }
                birds++
                // A toe can overhang a ridge. Check the nearest contact and the deepest penetration.
                if (contacts.minOf { abs(it) } > 0.05f || contacts.min() < -0.07f) missedPerches++
            }

            // Use the same authored offsets as the pavilion set piece, with varying building and passenger scales.
            val pavilion = WorldItem(WorldKind.PAVILION, item.x, 0f, item.z, item.yaw, item.scale, piece = 1)
            val scale = 0.7f + random.nextFloat() * 0.5f
            val table = pavilion.copy(kind = WorldKind.LOW_TABLE, y = 0.32f * pavilion.scale, scale = scale)
            val guqin = table.copy(kind = WorldKind.GUQIN, y = table.y + SetPieces.TABLE * scale)
            val fern = pavilion.copy(kind = WorldKind.FERN, x = item.x + 3f * item.scale, scale = 1f)
            val parts = listOf(pavilion, table, guqin, fern)
            val (placedPavilion, placedTable, placedGuqin, placedFern) =
                WorldLayout.stand(parts, layout.land, mapOf(1 to 0, 2 to 1))
            val floor = WorldKit.build(WorldKind.PAVILION, 0, 0).pieces.first()
            val floorTop = top(paint(placedPavilion, ItemMesh(listOf(floor), emptyList())))
            val tablePoints = paint(placedTable)
            if (abs(bottom(tablePoints) - floorTop) > 0.03f) missedFloors++
            // At LOD 2 the instrument omits the dangling tassel, leaving its feet as the lowest points.
            val instrument = paint(placedGuqin, WorldKit.build(WorldKind.GUQIN, 0, 2))
            if (abs(bottom(instrument) - top(tablePoints)) > 0.03f) missedTables++
            assertEquals(layout.land.lowest(fern.x, fern.z, fern.core), placedFern.y, 0f)
        }
        println("48 hill worlds: $anchors anchor mismatches, $gaps foundation gaps")
        println("$birds perches: $missedPerches missed. 48 stacks: $missedFloors missed floors, $missedTables missed tables")
        assertEquals("Painted foundation disagrees with its layout height", 0, anchors)
        assertEquals("Foundation bottom is above the ground", 0, gaps)
        assertEquals("Bird feet are off the roof", 0, missedPerches)
        assertEquals("Table feet are off the pavilion floor", 0, missedFloors)
        assertEquals("Instrument feet are off the table", 0, missedTables)
    }

    private fun top(points: FloatArray) = (1 until points.size step 3).maxOf { points[it] }
    private fun bottom(points: FloatArray) = (1 until points.size step 3).minOf { points[it] }

    /** Interpolate the visible roof surface directly under a foot using the painted triangles. */
    private fun surfaceAt(batch: PaintedBatch, x: Float, z: Float): Float {
        val p = batch.positions
        var height = Float.NEGATIVE_INFINITY
        for (i in batch.indices.indices step 3) {
            val a = batch.indices[i] * 3
            val b = batch.indices[i + 1] * 3
            val c = batch.indices[i + 2] * 3
            val bx = p[b] - p[a]
            val bz = p[b + 2] - p[a + 2]
            val cx = p[c] - p[a]
            val cz = p[c + 2] - p[a + 2]
            val area = bx * cz - bz * cx
            if (abs(area) < 1e-8f) continue
            val dx = x - p[a]
            val dz = z - p[a + 2]
            val u = (dx * cz - dz * cx) / area
            val v = (bx * dz - bz * dx) / area
            if (u >= 0f && v >= 0f && u + v <= 1f) {
                height = maxOf(height, p[a + 1] + u * (p[b + 1] - p[a + 1]) + v * (p[c + 1] - p[a + 1]))
            }
        }
        return height
    }

    private fun paint(item: WorldItem, mesh: ItemMesh = WorldKit.build(item.kind, 0, 0)) = painted(item, mesh).positions

    private fun painted(item: WorldItem, mesh: ItemMesh): PaintedBatch {
        val palette = MoodPalette.of(Mood.NOON)
        val batches = Batches()
        Placer(Placed(item, 0, 0f), Painter(palette), palette, batches).add(mesh)
        return batches.build().first { it.texture == PaintTexture.GRAIN }
    }
}
