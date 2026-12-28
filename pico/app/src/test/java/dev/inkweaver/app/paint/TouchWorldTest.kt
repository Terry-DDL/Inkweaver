package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.SetPieces
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.design
import dev.inkweaver.app.form.parsed
import dev.inkweaver.app.touch.TouchKind
import dev.inkweaver.app.touch.TouchReaction
import kotlin.math.hypot
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The touch targets read from real worlds built with [PaintedWorld.of], against the actual places of the things. */
class TouchWorldTest {

    private fun built(name: String) = design(name).let { d -> d to PaintedWorld.of(FormEngine.build(d, 7, PaintLimits.FORM), d.skin, 7) }

    @Test
    fun aSeaWorldHasATargetOverTheNearSchoolAndTheShell() {
        val (d, world) = built("carp")
        val targets = TouchWorld.targetsOf(world, d)
        assertEquals("the carp is a creature", TouchKind.CREATURE, targets.first().kind)
        assertEquals(3, targets.size)
        val shell = targets.single { it.kind == TouchKind.SEABED }
        assertEquals(WorldKind.GIANT_CLAM, shell.nearCue?.scenery)
        assertTrue("the shell replaces the broad seabed collider", shell.radius < 0.6f)

        val schools = targets.filter { it.kind == TouchKind.SCHOOL }
        assertEquals(1, schools.size)
        val fishKinds = world.movers.filter { it.kind.schooling && it.items.isNotEmpty() }
        assertTrue("there are fish to school", fishKinds.isNotEmpty())
        // Every school target sits over the average place of its own member fish, not the middle of the world.
        for (t in schools) {
            val mover = world.movers.first { m -> m.items.any { it.x == t.anchorX && it.z == t.anchorZ } }
            val matched = NearOutline.members(t, mover.kind, mover.items)
            assertEquals(t.members.toList(), matched)
            assertTrue(checkNotNull(mover.nearOutline).triangles > 0)
            val members = matched.map { mover.items[it] }
            val cx = members.map { it.x }.average().toFloat(); val cz = members.map { it.z }.average().toFloat()
            assertEquals("school x", cx, t.x, 1e-3f); assertEquals("school z", cz, t.z, 1e-3f)
        }
    }

    @Test
    fun theNearPiecesAddAtMostSixThousandTriangles() {
        val habitats = listOf(
            Setting.LAND to Ground.GRASS, Setting.LAND to Ground.SAND, Setting.LAND to Ground.SNOW,
            Setting.WATER to Ground.WATER, Setting.UNDERWATER to Ground.SAND, Setting.AIR to Ground.CLOUD,
        )
        for ((setting, ground) in habitats) {
            val plan = WorldPlan(Mood.DAWN, ground, Ridge.HILLS, SkyLight.NONE, emptyList(), emptyList(), setting)
            val cost = SetPieces.nearAnswers(plan).flatten().sumOf { prop ->
                (0 until WorldKit.variants(prop.kind)).maxOf { variant ->
                    (0..WorldKit.COARSEST).maxOf { level ->
                        val mesh = WorldKit.build(prop.kind, variant, level)
                        val snow = if (ground == Ground.SNOW && level < WorldKit.COARSEST) {
                            Snow.cover(prop.kind, mesh).triangles - mesh.triangles
                        } else 0
                        PaintedWorld.item(prop.kind, variant, level, x = 1.5f).sumOf { it.triangles } + snow
                    }
                }
            }
            assertTrue("$setting $ground adds $cost triangles", cost <= 6000)
        }
    }

    @Test
    fun theNearSchoolPassDataKeepsItsFishWithinReach() {
        val (d, world) = built("carp")
        val targets = TouchWorld.targetsOf(world, d).filter { it.kind == TouchKind.SCHOOL }
        assertTrue(targets.isNotEmpty())
        val t = targets.first()
        val mover = world.movers.first { m -> m.items.any { it.x == t.anchorX && it.z == t.anchorZ } }
        for (tick in 0..600) {
            val offset = TouchReaction.nearPass(mover.kind, tick / 10f)
            val cx = t.x + offset[0]
            val cz = t.z + offset[2]
            assertTrue(hypot(cx, cz - 7f) in 1.5f..2.5f)
            for (i in t.members) {
                val item = mover.items[i]
                assertTrue(hypot(item.x - t.x, item.z - t.z) <= t.radius)
            }
        }
    }

    @Test
    fun landAndSeaSubjectsSitAtTheSculptureHeight() {
        for (name in listOf("beast", "carp")) {
            val (d, world) = built(name)
            val subject = TouchWorld.targetsOf(world, d).first()
            val ys = world.batches.filter { it.layer == PaintLayer.SCULPTURE }.flatMap { b -> (1 until b.positions.size step 3).map { b.positions[it] } }
            if (ys.isNotEmpty()) assertEquals("$name subject y is the sculpture mean", ys.average().toFloat(), subject.y, 1e-2f)
        }
    }

    @Test
    fun landCuesMatchTheNearItemsAndTakeTurns() {
        val d = parsed("""{"kind":"object","parts":[{"k":"ball","c":[0,1,0],"s":[0.6,0.9,0.6]}],"world":{"ground":"grass","setting":"land"}}""")
        val world = PaintedWorld.of(FormEngine.build(d, 7, PaintLimits.FORM), d.skin, 7)
        val targets = TouchWorld.targetsOf(world, d)
        val cues = targets.drop(1).sortedBy { it.nearCue!!.atSec }
        assertEquals(listOf(WorldKind.GUQIN, WorldKind.PLUM), cues.map { it.nearCue!!.scenery })
        for (target in cues) {
            val cue = target.nearCue!!
            val item = world.worldItems.single { it.kind == cue.scenery && it.nearAnswer != null }
            val outline = checkNotNull(world.nearOutlines[item])
            assertTrue(outline.transparent && outline.triangles > 0)
            assertTrue(outline.colors[0] > outline.colors[1] && outline.colors[1] > outline.colors[2])
            assertEquals(item.x, target.x, 1e-3f)
            assertEquals(item.z, target.z, 1e-3f)
            assertTrue(cue.atSec in 0f..18.8f)
        }
        assertTrue(cues[1].nearCue!!.atSec - cues[0].nearCue!!.atSec > 1.2f)
        assertEquals(0f, TouchReaction.nearStir(0f), 0f)
        assertEquals(1f, TouchReaction.nearStir(0.3f), 0f)
        assertEquals(0f, TouchReaction.nearStir(1.3f), 0f)
    }

    @Test
    fun aSheetWithTwoCoincidentSidesDoesNotGetFilledWithGold() {
        val sheetAndShell = intArrayOf(0, 1, 2, 3, 4, 5, 1, 0, 2, 5, 6, 3)
        assertArrayEquals(intArrayOf(3, 4, 5, 5, 6, 3), NearOutline.shellFaces(sheetAndShell))
    }

    @Test
    fun theTouchBubbleBurstIsCheapAndItsRiseEnds() {
        // The seabed bubbles reuse the pearl mesh; a whole column of BubbleColumn.COUNT pearls is far under the budget.
        val (_, world) = built("carp")
        val pearl = PaintedWorld.item(WorldKind.BUBBLES, 0, WorldKit.COARSEST, palette = world.palette).maxByOrNull { it.triangles }!!
        assertTrue("one burst is cheap", pearl.triangles * BubbleColumn.COUNT < 5_000)
        assertEquals("the rise ends", 0f, TouchReaction.seabedRise(10f), 0f)
    }
}
