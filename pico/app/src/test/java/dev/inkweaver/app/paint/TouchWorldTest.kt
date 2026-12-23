package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.design
import dev.inkweaver.app.touch.TouchKind
import dev.inkweaver.app.touch.TouchReaction
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The touch targets read from real worlds built with [PaintedWorld.of], against the actual places of the things. */
class TouchWorldTest {

    private fun built(name: String) = design(name).let { d -> d to PaintedWorld.of(FormEngine.build(d, 7, PaintLimits.FORM), d.skin, 7) }

    @Test
    fun aSeaWorldHasASchoolTargetOverEachSchoolAndASeabed() {
        val (d, world) = built("carp")
        val targets = TouchWorld.targetsOf(world, d)
        assertEquals("the carp is a creature", TouchKind.CREATURE, targets.first().kind)
        assertTrue("a seabed", targets.any { it.kind == TouchKind.SEABED })

        val schools = targets.filter { it.kind == TouchKind.SCHOOL }
        val fishKinds = world.movers.filter { it.kind.schooling && it.items.isNotEmpty() }
        assertTrue("there are fish to school", fishKinds.isNotEmpty())
        // Every school target sits over the average place of its own member fish, not the middle of the world.
        for (t in schools) {
            val mover = world.movers.first { m -> m.items.any { it.x == t.anchorX && it.z == t.anchorZ } }
            val members = t.members.map { mover.items[it] }
            val cx = members.map { it.x }.average().toFloat(); val cz = members.map { it.z }.average().toFloat()
            assertEquals("school x", cx, t.x, 1e-3f); assertEquals("school z", cz, t.z, 1e-3f)
        }
    }

    @Test
    fun aSchoolTargetFollowsItsFishAfterAMinute() {
        val (d, world) = built("carp")
        val targets = TouchWorld.targetsOf(world, d).filter { it.kind == TouchKind.SCHOOL }
        assertTrue(targets.isNotEmpty())
        val t = targets.first()
        val mover = world.movers.first { m -> m.items.any { it.x == t.anchorX && it.z == t.anchorZ } }
        val base = InstancePose.fromWorldItems(mover.items)
        val turns = MoverAnimator.schoolTurns(base)
        // Where the member fish are after 60 seconds.
        val at60 = t.members.map { MoverAnimator.computePose(mover.kind, base[it], it, 60f, turns[it]) }
        val cx = at60.map { it.x }.average().toFloat(); val cz = at60.map { it.z }.average().toFloat()
        // The target, following each frame, would sit on that live centre, far from where it started.
        val startDist = hypot(cx - t.x, cz - t.z)
        assertTrue("the school has swum away from the start by $startDist m", startDist > 1f)
        // And the live members stay close to their own live centre, so one follow point still covers them.
        for (p in at60) assertTrue("fish stays with its school", hypot(p.x - cx, p.z - cz) < 6f)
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
    fun aTreeTargetIsAThinTrunkAndAGuqinMatchesItsPlace() {
        // Check whatever land items exist: the tree collider must be far thinner than its crown reach.
        val (d, world) = built("beast")
        val targets = TouchWorld.targetsOf(world, d)
        for (item in world.worldItems) {
            if (item.kind == WorldKind.OLD_TREE) {
                val tree = targets.first { it.kind == TouchKind.OLD_TREE }
                assertEquals(item.x, tree.x, 1e-3f); assertEquals(item.z, tree.z, 1e-3f)
                assertTrue("trunk ${tree.radius} thinner than crown ${item.reach}", tree.radius < item.reach)
            }
            if (item.kind == WorldKind.GUQIN) {
                val guqin = targets.first { it.kind == TouchKind.GUQIN }
                assertEquals(item.x, guqin.x, 1e-3f); assertEquals(item.z, guqin.z, 1e-3f)
            }
        }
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
