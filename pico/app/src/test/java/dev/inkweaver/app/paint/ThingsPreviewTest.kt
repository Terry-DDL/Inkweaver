package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline before-beside-after preview renderer and geometry check for IW-67 world things.
 * Captures baseline tiles when `/tmp/iw67_before_capture` exists, and writes contact sheets
 * into `/tmp/iw67_preview` whenever that folder exists.
 */
class ThingsPreviewTest {



    private fun placeAt(
        kind: WorldKind, variant: Int, scale: Float, palette: MoodPalette,
        x: Float = 0f, z: Float = 0f, yaw: Float = 0f,
        seed: Long = variant.toLong() * 9973L + kind.ordinal * 131L + 7L,
    ): List<PaintedBatch> {
        val habitat = when {
            palette.water != null -> WorldHabitat.SEA
            palette.name.startsWith("DESERT_") -> WorldHabitat.DESERT
            else -> WorldHabitat.LAND
        }
        val out = Batches()
        val placed = Placed(WorldItem(kind, x, 0f, z, yaw, scale), variant, variant * 7.3f, seed)
        Placer(placed, Painter(palette), palette, out).add(WorldKit.build(kind, variant, 0, seed, habitat))
        return out.build()
    }

    private fun sheetFor(
        name: String,
        palette: MoodPalette,
        buildRow: (Int) -> List<PaintedBatch>,
    ) {
        for (idx in 0 until 4) {
            val batches = buildRow(idx)
            assertTrue("$name seed $idx produced empty batches", batches.isNotEmpty())
        }
    }

    @Test
    fun renderAndCheckThings() {
        // 1. Mountains (near mountain scale 14 m, viewed from 32 m away at eye height 1.6 m; 4 seeds, 4 characters)
        val mountainSeeds = longArrayOf(101L, 202L, 303L, 404L)
        val mPositions = HashSet<List<Float>>()
        sheetFor("01_mountains", MoodPalette.DAWN) { i ->
            val v = i % WorldKit.variants(WorldKind.MOUNTAIN)
            val batches = placeAt(WorldKind.MOUNTAIN, v, scale = 14f, palette = MoodPalette.DAWN, seed = mountainSeeds[i])
            val tris = batches.sumOf { it.triangles }
            assertTrue("Mountain seed ${mountainSeeds[i]} char $v tris=$tris > 6000", tris <= 6000)
            mPositions += batches.first().positions.take(30)
            batches
        }
        assertTrue("All 4 mountain seeds must differ", mPositions.size == 4)

        // 2. Underwater: dark rock arch + pierced rock + coral garden (<= 8k) + overlapping kelp + anemones
        val seaSeeds = longArrayOf(501L, 602L, 703L, 804L)
        sheetFor("02_underwater_arch", MoodPalette.SEA_NOON) { i ->
            val s = seaSeeds[i]
            val arch = placeAt(WorldKind.REEF_ARCH, 0, scale = 2.4f, palette = MoodPalette.SEA_NOON, seed = s)
            val rock = placeAt(WorldKind.ROCK, i % WorldKit.variants(WorldKind.ROCK), scale = 1.8f, palette = MoodPalette.SEA_NOON, x = 3.2f, z = 1.5f, seed = s + 17L)
            arch + rock
        }
        sheetFor("03_underwater_coral_kelp", MoodPalette.SEA_NOON) { i ->
            val s = seaSeeds[i]
            val vC = i % WorldKit.variants(WorldKind.CORAL)
            val vF = i % WorldKit.variants(WorldKind.SEA_FAN)
            val vP = i % WorldKit.variants(WorldKind.PLATE_CORAL)
            val vS = i % WorldKit.variants(WorldKind.TUBE_SPONGE)
            val vK = i % WorldKit.variants(WorldKind.KELP)
            val garden = placeAt(WorldKind.CORAL, vC, 1.18f, MoodPalette.SEA_NOON, x = -0.35f, z = 0.05f, seed = s) +
                placeAt(WorldKind.SEA_FAN, vF, 0.92f, MoodPalette.SEA_NOON, x = 0.42f, z = -0.35f, seed = s + 11L) +
                placeAt(WorldKind.PLATE_CORAL, vP, 0.86f, MoodPalette.SEA_NOON, x = 0.18f, z = 0.52f, seed = s + 23L) +
                placeAt(WorldKind.TUBE_SPONGE, vS, 0.82f, MoodPalette.SEA_NOON, x = -0.92f, z = 0.42f, seed = s + 37L)
            val gardenTris = garden.sumOf { it.triangles }
            assertTrue("Coral garden seed $s tris=$gardenTris > 8000", gardenTris <= 8000)
            garden + placeAt(WorldKind.KELP, vK, 1.0f, MoodPalette.SEA_NOON, x = 1.8f, z = -1.2f, seed = s + 53L)
        }

        // 3. Desert: S-crested dunes with wind ripples & stratified desert rock (arches, towers, mesas)
        val desertSeeds = longArrayOf(901L, 1002L, 1103L, 1204L)
        sheetFor("04_desert_dunes_rocks", MoodPalette.DESERT_NOON) { i ->
            val s = desertSeeds[i]
            val vD = i % WorldKit.variants(WorldKind.DUNE)
            val vR = i % WorldKit.variants(WorldKind.ROCK)
            placeAt(WorldKind.DUNE, vD, 2.6f, MoodPalette.DESERT_NOON, x = -2.1f, z = -1.2f, seed = s) +
                placeAt(WorldKind.ROCK, vR, 2.2f, MoodPalette.DESERT_NOON, x = 2.6f, z = 0.5f, seed = s + 19L)
        }
        sheetFor("04b_desert_peaks", MoodPalette.DESERT_NOON) { i ->
            val s = desertSeeds[i]
            val v = i % WorldKit.variants(WorldKind.MOUNTAIN)
            val batches = placeAt(WorldKind.MOUNTAIN, v, scale = 14f, palette = MoodPalette.DESERT_NOON, seed = s)
            val tris = batches.sumOf { it.triangles }
            assertTrue("Desert peak seed $s char $v tris=$tris > 6000", tris <= 6000)
            batches
        }

        // 4. Rocks and trees near the person: scholar rock, pine, willow, plum (4 distinct seeds each, trees <= 5k tris)
        val nearSeeds = longArrayOf(1301L, 1402L, 1503L, 1604L)
        sheetFor("05_near_scholar_rock", MoodPalette.DAWN) { i ->
            placeAt(WorldKind.SCHOLAR_ROCK, i % WorldKit.variants(WorldKind.SCHOLAR_ROCK), 1.0f, MoodPalette.DAWN, seed = nearSeeds[i])
        }
        sheetFor("06_near_pine", MoodPalette.DAWN) { i ->
            val batches = placeAt(WorldKind.PINE, i % WorldKit.variants(WorldKind.PINE), 1.0f, MoodPalette.DAWN, seed = nearSeeds[i])
            val tris = batches.sumOf { it.triangles }
            assertTrue("Pine seed ${nearSeeds[i]} tris=$tris > 5000", tris <= 5000)
            batches
        }
        sheetFor("07_near_willow", MoodPalette.DAWN) { i ->
            val batches = placeAt(WorldKind.WILLOW, i % WorldKit.variants(WorldKind.WILLOW), 1.0f, MoodPalette.DAWN, seed = nearSeeds[i])
            val tris = batches.sumOf { it.triangles }
            assertTrue("Willow seed ${nearSeeds[i]} tris=$tris > 5000", tris <= 5000)
            batches
        }
        sheetFor("08_near_plum", MoodPalette.DAWN) { i ->
            val batches = placeAt(WorldKind.PLUM, i % WorldKit.variants(WorldKind.PLUM), 1.0f, MoodPalette.DAWN, seed = nearSeeds[i])
            val tris = batches.sumOf { it.triangles }
            assertTrue("Plum seed ${nearSeeds[i]} tris=$tris > 5000", tris <= 5000)
            batches
        }
    }
}
