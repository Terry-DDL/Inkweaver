package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldKind
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

class SmallRepairsTest {
    private fun top(mesh: ItemMesh) = (mesh.pieces.map { it.mesh.positions } + mesh.foliage.map { it.positions })
        .maxOf { p -> (1 until p.size step 3).maxOf { p[it] } }

    /** Level 3 is the bare thing: nothing grows on it there. */
    @Test
    fun growthNeverMakesAThingMuchTaller() {
        val seed = System.nanoTime()
        val random = Random(seed)
        for (kind in listOf(WorldKind.ROCK, WorldKind.REEF_ARCH, WorldKind.COLUMN)) repeat(40) {
            val variant = random.nextInt(WorldKit.variants(kind))
            val s = random.nextLong(1_000_000)
            val habitat = if (kind == WorldKind.ROCK) WorldHabitat.SEA else WorldHabitat.entries.random(random)
            val bare = top(WorldKit.build(kind, variant, WorldKit.COARSEST, s, habitat))
            val most = maxOf(bare, kind.height * MOST_GROWTH)
            for (level in 0 until WorldKit.COARSEST) {
                val high = top(WorldKit.build(kind, variant, level, s, habitat))
                assertTrue("seed $seed: $kind $variant $s level $level is $high m high, most $most", high <= most * 1.08f)
            }
        }
    }
}
