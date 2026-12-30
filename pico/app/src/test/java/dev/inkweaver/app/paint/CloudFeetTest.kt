package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Placement
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.WorldPlan
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-514: what stands in the sea of cloud rises out of it, seen from anywhere. Made-up worlds, new ones each run. */
class CloudFeetTest {
    private val base: FormDesign = (DesignParser.parse(
        """{"name":"n","story":"s","kind":"object","parts":[{"k":"ball","c":[0,1,0],"s":[0.5,0.5,0.5]}]}""",
    ) as DesignResult.Success).design

    private val drawable = WorldKind.entries.filter { !it.airborne && !it.marine && !it.schooling && !WorldKit.moves(it) }

    private fun world(dice: Random): FormDesign {
        val place = List(1 + dice.nextInt(6)) {
            Placement(drawable.random(dice), dice.nextFloat() * 40f - 20f, -dice.nextFloat() * 25f, 0.5f + dice.nextFloat() * 6f)
        }
        val plan = WorldPlan(
            Mood.entries.random(dice), Ground.CLOUD, Ridge.entries.random(dice), SkyLight.entries.random(dice),
            emptyList(), place, Setting.AIR,
        )
        return FormDesign("n", "s", DesignKind.LANDSCAPE, null, base.skin, emptyList(), emptyList(), plan)
    }

    private fun paint(item: WorldItem, seed: Long, design: FormDesign, out: Batches) {
        val p = placedItems(listOf(item), seed).single()
        val palette = MoodPalette.of(design.world.mood, Setting.AIR, Ground.CLOUD)
        val mesh = WorldKit.build(item.kind, p.variant, WorldKit.COARSEST, p.seed, WorldHabitat.LAND, drawn = true)
        Placer(p, Painter(palette), palette, out).add(mesh)
    }

    @Test
    fun nothingInTheSeaShowsALowerEdge() {
        val run = System.nanoTime()
        val dice = Random(run)
        var afloat = 0
        repeat(200) {
            val seed = dice.nextLong(1, 1_000_000)
            val design = world(dice)
            val layout = WorldLayout.of(design, seed)
            val stood = layout.items.filter { it.adrift && it.kind != WorldKind.CLOUD }
            for (item in stood) {
                val where = "run $run, world $it, ${item.kind} ${item.scale}"
                val out = Batches()
                paint(item, seed, design, out)
                val built = out.build()
                val top = built.maxOf { b -> b.indices.maxOf { i -> b.positions[i * 3 + 1] } }
                val high = top - item.y
                assertTrue(where, high > 0f)
                for (b in built) for (i in b.indices) {
                    val up = (b.positions[i * 3 + 1] - item.y) / high
                    val alpha = b.colors[i * 4 + 3]
                    if (up < 0.12f) assertTrue("$where: shows at $up with $alpha", b.transparent && alpha < 0.05f)
                    if (!b.transparent) assertTrue("$where: solid at $up", up > 0.3f)
                }
                afloat++
            }
            // A bank of cloud as wide as the foot, not one puff, as long as there is room for it.
            if (layout.items.size < 40) for (item in stood) {
                assertTrue(
                    "run $run, world $it: no bank before ${item.kind} ${item.scale}",
                    layout.items.any { c -> c.kind == WorldKind.CLOUD && c.adrift && c.reach >= SkyPlan.foot(item) },
                )
            }
        }
        assertTrue("run $run made only $afloat things afloat", afloat > 100)
    }

    @Test
    fun dissolvingCostsAtMostSixDrawsMore() {
        val design = world(Random(1))
        for (near in listOf(1f, 40f)) {
            val whole = Batches()
            val drowned = Batches()
            for ((n, kind) in drawable.withIndex()) {
                val item = WorldItem(kind, n * 3f - 30f, -near, -1f, 0f, 2f)
                paint(item, 7L, design, whole)
                paint(item.copy(adrift = true), 7L, design, drowned)
            }
            val more = drowned.build().size - whole.build().size
            assertTrue("$more draws more", more <= 6)
        }
        assertEquals(Setting.AIR, design.world.setting)
    }
}
