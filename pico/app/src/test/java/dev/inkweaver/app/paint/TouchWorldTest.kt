package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Placement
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
import dev.inkweaver.app.touch.TouchShape
import dev.inkweaver.app.touch.TouchTargets
import kotlin.math.hypot
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The touch targets read from real worlds built with [PaintedWorld.of], against the actual places of the things. */
class TouchWorldTest {

    private fun built(name: String) = design(name).let { d -> d to PaintedWorld.of(FormEngine.build(d, 7, PaintLimits.FORM), d.skin, 7) }

    @Test
    fun drawnMoversHaveTargetsAtTheirPaintedCopies() {
        val random = kotlin.random.Random(274)
        repeat(8) { trial ->
            val hill = if (trial % 2 == 0) """{"k":"mountain","x":0,"z":-25,"s":14},""" else ""
            val scale = 0.65f + random.nextFloat() * 0.3f
            val d = parsed("""{"kind":"landscape","parts":[],"world":{"setting":"land","ground":"grass","place":[
                ${hill}{"k":"butterfly","x":-3,"z":-2,"s":$scale},
                {"k":"lantern","x":3,"z":-3,"s":$scale}]}}""")
            val seed = random.nextLong()
            val world = PaintedWorld.of(FormEngine.build(d, seed, PaintLimits.FORM), d.skin, seed)
            val targets = TouchWorld.targetsOf(world, d)
            for (kind in listOf(WorldKind.BUTTERFLY, WorldKind.LANTERN)) {
                val mover = world.movers.single { it.kind == kind }
                val index = mover.items.indexOfFirst { it.scale == scale }
                assertTrue("$kind is painted", index >= 0)
                val item = mover.items[index]
                assertTrue("$kind is tappable", targets.any {
                    it.kind == TouchKind.ITEM && it.members.contentEquals(intArrayOf(index)) &&
                        it.x == item.x && it.y == item.y && it.z == item.z
                })
            }
            assertEquals(if (hill.isEmpty()) 0 else 1, targets.count { it.kind == TouchKind.SUBJECT })
        }
    }

    @Test
    fun bubbleColumnsUseOneTargetEachWithoutCrowdingOutCreatures() {
        val random = kotlin.random.Random(283)
        for (count in listOf(1, 4, 6, 30)) {
            val columns = List(count) { i ->
                val x = (i % 6 - 2.5f) * 1.3f + random.nextFloat() * 0.1f
                val z = -12f - i / 6 * 1.3f - random.nextFloat() * 0.1f
                """{"k":"bubbles","x":$x,"z":$z}"""
            }.joinToString(",")
            val base = parsed("""{"kind":"landscape","parts":[],"world":{"setting":"underwater","ground":"sand",
                "place":[$columns,{"k":"jellyfish","x":-10,"z":-22},{"k":"koi","x":10,"z":-22}],
                "scatter":[{"k":"small_fish","n":18}]}}""")
            val w = base.world
            val plan = WorldPlan(w.mood, w.ground, w.ridge, w.light, w.scatter,
                w.place + Placement(WorldKind.GUQIN, 8f, -24f, 1f), w.setting)
            val d = FormDesign(base.name, base.story, base.kind, base.viewDistance, base.skin, base.parts, base.details, plan)
            val seed = random.nextLong()
            val world = PaintedWorld.of(FormEngine.build(d, seed, PaintLimits.FORM), d.skin, seed)
            val targets = TouchWorld.targetsOf(world, d)
            assertTrue(targets.size <= TouchTargets.MAX)
            val pearls = world.movers.single { it.kind == WorldKind.BUBBLES }.items
            assertEquals("the fixture paints every column", count * BubbleColumn.COUNT, pearls.count { it.drawnScenery })
            val columns3d = pearls.indices.filter { pearls[it].drawnScenery }.chunked(BubbleColumn.COUNT)
            val bubbleTargets = targets.filter { TouchWorld.answersFor(it, WorldKind.BUBBLES, pearls) && it.shape == TouchShape.BOX }
            val hitColumns = bubbleTargets.map { target ->
                val column = columns3d.indexOfFirst { it == target.members.toList() }
                assertTrue("one target answers for a whole column", column >= 0)
                for (i in target.members) repeat(200) { step ->
                    val rest = pearls[i]
                    val pose = BubbleColumn.climb(InstancePose(rest.x, rest.y, rest.z, rest.yaw, rest.scale), i, step * 0.11f)
                    assertTrue("pearl $i lies inside its target",
                        abs(pose.x - target.x) <= target.radius && abs(pose.z - target.z) <= target.radius &&
                            abs(pose.y - target.y) <= target.height)
                }
                column
            }
            assertTrue("drawn bubbles are tappable", hitColumns.isNotEmpty())
            assertEquals("one target per column", hitColumns.distinct(), hitColumns)
            if (count < 10) assertEquals("all columns fit", count, hitColumns.size)
            val jellyfish = world.movers.single { it.kind == WorldKind.JELLYFISH }.items.single { it.drawnScenery }
            assertTrue("the farther jellyfish stays tappable", targets.any {
                it.kind == TouchKind.ITEM && it.x == jellyfish.x && it.y == jellyfish.y && it.z == jellyfish.z
            })
            assertTrue("far fish schools stay tappable", targets.any { it.kind == TouchKind.SCHOOL && it.nearCue == null })
            assertTrue("the guqin stays tappable", targets.any { it.kind == TouchKind.GUQIN && it.nearCue == null })
        }
    }

    @Test
    fun drawnButterfliesKeepOutOfRockAndOutOfTheFace() {
        val random = kotlin.random.Random(293)
        val path = 0.55f * kotlin.math.sqrt(2f)
        repeat(12) { trial ->
            val rock = listOf("rock", "scholar_rock", "mountain")[trial % 3]
            val x = random.nextFloat() * 8f - 4f
            val z = -9f - random.nextFloat() * 10f
            val size = if (rock == "mountain") 6f + random.nextFloat() * 8f else 0.8f + random.nextFloat()
            val atFace = """{"k":"butterfly","x":${random.nextFloat() - 0.5f},"z":${6.5f + random.nextFloat()},"s":0.8}"""
            val d = parsed("""{"kind":"landscape","parts":[],"world":{"setting":"land","ground":"grass","place":[
                {"k":"$rock","x":$x,"z":$z,"s":$size},{"k":"butterfly","x":$x,"z":$z,"s":1.1},$atFace]}}""")
            val seed = random.nextLong()
            val world = PaintedWorld.of(FormEngine.build(d, seed, PaintLimits.FORM), d.skin, seed)
            val butterflies = world.movers.single { it.kind == WorldKind.BUTTERFLY }.items.filter { it.drawnScenery }
            assertEquals(2, butterflies.size)
            val rocks = world.layout.items.filter {
                it.kind == WorldKind.ROCK || it.kind == WorldKind.SCHOLAR_ROCK || it.kind == WorldKind.MOUNTAIN
            }
            assertTrue(rocks.isNotEmpty())
            for (b in butterflies) {
                assertTrue("trial $trial face", kotlin.math.hypot(b.x, b.z - 7f) > path + 0.5f)
                for (r in rocks) assertTrue("trial $trial rock", kotlin.math.hypot(b.x - r.x, b.z - r.z) > r.core + path)
            }
        }
    }

    @Test
    fun drawingsWithoutSculpturesBeginAtTheVisitorsFeetAndShareOneTouchTarget() {
        val random = kotlin.random.Random(254)
        val ordinary = listOf("pavilion", "pine", "hut", "bamboo", "scholar_rock", "gate", "willow")
        repeat(40) { trial ->
            val grand = trial % 2 == 0
            val setting = if (trial % 5 == 0) "air" else "land"
            val ground = if (setting == "air") "cloud" else "grass"
            val center = if (grand) "mountain" else ordinary.random(random)
            val places = (-2..2).joinToString(",") { n ->
                val kind = if (n == 0) center else ordinary.random(random)
                val scale = if (grand && n == 0) 14 + random.nextFloat() * 11 else 0.8f + random.nextFloat() * 0.4f
                val x = n * (4 + random.nextFloat() * 4)
                val z = -20 - random.nextFloat() * 25
                """{"k":"$kind","x":$x,"z":$z,"s":$scale}"""
            }
            val kind = if (trial % 3 == 0) "object" else "landscape"
            val d = parsed("""{"kind":"$kind","parts":[],"world":{"setting":"$setting","ground":"$ground","place":[$places]}}""")
            val seed = random.nextLong()
            val world = PaintedWorld.of(FormEngine.build(d, seed, PaintLimits.FORM), d.skin, seed)
            val subject = world.worldItems.filter { it.drawnScenery }
            assertEquals("trial $trial named placements", d.world.place.size, subject.size)
            assertEquals(d.world.place.map { it.scale }, subject.map { it.scale })
            if (ground != "cloud") assertEquals(d.world.place.indices.sortedBy { d.world.place[it].x }, subject.indices.sortedBy { subject[it].x })
            if (ground != "cloud") assertEquals(d.world.place.indices.sortedBy { d.world.place[it].z }, subject.indices.sortedBy { subject[it].z })
            val answers = world.worldItems.mapNotNull { it.nearAnswer }.toSet()
            // Above the clouds no lantern hangs close before the person (IW-255b).
            if (ground == "cloud") assertTrue("trial $trial has no near answer", answers.isNotEmpty())
            else assertEquals("trial $trial near answers", setOf(0, 1), answers)
            // Above the clouds small things stand on the meadow and large ones rise beyond its rim; only the large ones
            // keep the places of a drawn scene.
            val cloudy = ground == "cloud"
            if (cloudy) for (item in subject) assertTrue("trial $trial $item neither on the meadow nor in the cloud",
                item.adrift || world.land.onTop(item.x, item.z, SkyPlan.foot(item)))
            val scene = subject.filter { !cloudy || it.adrift }
            val vertices = scene.flatMap { item ->
                world.itemRanges.getValue(item).filter { !it.batch.transparent && it.batch.texture == PaintTexture.GRAIN }.flatMap { range ->
                    (range.from until range.to).map { v ->
                        val p = range.batch.positions
                        floatArrayOf(p[v * 3], p[v * 3 + 1], p[v * 3 + 2])
                    }
                }
            }
            val nearest = vertices.minOf { hypot(it[0], it[2] - 7f) }
            if (cloudy) assertTrue("trial $trial rendered foot is $nearest metres away", nearest >= world.land.level)
            else assertTrue("trial $trial rendered foot is $nearest metres away", nearest in 5f..6f)
            val angles = vertices.map { Math.toDegrees(kotlin.math.atan2(it[0], 7f - it[2]).toDouble()) }
            if (!cloudy) assertTrue("trial $trial spans ${angles.min()} to ${angles.max()} degrees",
                angles.min() in -55.0..-28.0 && angles.max() in 28.0..55.0)
            if (grand) {
                val peak = vertices.maxBy { it[1] }
                val rise = Math.toDegrees(kotlin.math.atan2(peak[1] - 1.6f, hypot(peak[0], 7f - peak[2])).toDouble())
                assertTrue("trial $trial peak is $rise degrees above eye level", rise in 35.0..50.0)
            }
            val blocker = world.worldItems.firstOrNull { item ->
                !item.drawnScenery && !item.kind.airborne && item.nearAnswer == null &&
                    item.kind != WorldKind.LOW_TABLE && item.kind.height * item.scale > 0.55f &&
                    hypot(item.x, 7f - item.z) - item.core < 5f &&
                    kotlin.math.abs(kotlin.math.atan2(item.x, 7f - item.z)) < 0.7f
            }
            assertTrue("trial $trial approach blocked by $blocker", blocker == null)
            assertTrue("trial $trial reserved stone pocket", world.worldItems.none { !it.drawnScenery && !it.kind.airborne && hypot(it.x - 0.7f, it.z - 6f) < 0.6f + it.core })
            val target = TouchWorld.targetsOf(world, d).single { it.kind == TouchKind.SUBJECT }
            assertTrue("trial $trial near face within pointer range",
                target.faces.any { hypot(hypot(it.x, it.y - 1.6f), 7f - it.z) - it.radius <= 6f })
            val attention = dev.inkweaver.app.touch.NearAttention(listOf(target))
            for (face in target.faces) assertEquals(target, attention.targetAt(face.x, face.y, face.z))
            attention.touched(1f, target)
            assertTrue(attention.strength(target, 1.15f) > 0f)
            val triangles = world.triangles + world.nearOutlines.values.sumOf { it.triangles }
            assertTrue("trial $trial draws $triangles triangles", triangles <= 350_000)
        }
    }

    @Test
    fun aCloudDrawingCanBeTappedAtTheClouds() {
        val random = kotlin.random.Random(260)
        repeat(8) {
            val d = parsed("""{"kind":"landscape","parts":[],"world":{"setting":"air","place":[
                {"k":"cloud","x":${random.nextFloat() * 6 - 3},"z":-18,"s":${0.4f + random.nextFloat() * 0.4f}},
                {"k":"cloud","x":6,"z":-24,"s":0.7}]}}""")
            val seed = random.nextLong()
            val world = PaintedWorld.of(FormEngine.build(d, seed, PaintLimits.FORM), d.skin, seed)
            val clouds = world.worldItems.filter { it.drawnScenery }
            assertEquals(2, clouds.size)
            assertTrue(clouds.flatMap { world.itemRanges.getValue(it) }.all { it.batch.texture == PaintTexture.MIST })
            val target = TouchWorld.targetsOf(world, d).single { it.kind == TouchKind.SUBJECT }
            val attention = dev.inkweaver.app.touch.NearAttention(listOf(target))
            for (cloud in clouds) assertEquals(target, attention.targetAt(cloud.x, cloud.y, cloud.z))
        }
    }

    @Test
    fun theOldTreeAndPlacedGuqinHaveTargetsAlongsideTheNearAnswers() {
        val base = design("land")
        val plan = WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(),
            listOf(Placement(WorldKind.GUQIN, 3f, -12f, 1f)))
        val d = FormDesign(base.name, base.story, base.kind, base.viewDistance, base.skin, base.parts, base.details, plan)
        val world = PaintedWorld.of(FormEngine.build(d, 27, PaintLimits.FORM), d.skin, 27)
        val targets = TouchWorld.targetsOf(world, d)
        for ((kind, touch) in listOf(WorldKind.OLD_TREE to TouchKind.OLD_TREE, WorldKind.GUQIN to TouchKind.GUQIN)) {
            val items = world.worldItems.filter { it.kind == kind && it.nearAnswer == null }
            assertTrue("the fixture has a $kind", items.isNotEmpty())
            val hits = targets.filter { it.kind == touch && it.nearCue == null }
            assertEquals("$kind touch centres", items.map { it.x to it.z }, hits.map { it.x to it.z })
        }
        assertTrue(targets.any { it.nearCue != null })
    }

    @Test
    fun aSeaWorldHasTargetsOverNearAndFarSchoolsAndTheWholeSeabed() {
        val (d, world) = built("carp")
        val targets = TouchWorld.targetsOf(world, d)
        assertEquals("the carp is a creature", TouchKind.CREATURE, targets.first().kind)
        val shell = targets.single { it.kind == TouchKind.SEABED && it.nearCue != null }
        assertEquals(WorldKind.GIANT_CLAM, shell.nearCue?.scenery)
        assertTrue(shell.radius < 0.6f)
        val seabed = targets.single { it.kind == TouchKind.SEABED && it.nearCue == null }
        assertEquals(TouchShape.BOX, seabed.shape)

        val schools = targets.filter { it.kind == TouchKind.SCHOOL }
        assertEquals(1, schools.count { it.nearCue != null })
        assertTrue(schools.any { it.nearCue == null })
        val fishKinds = world.movers.filter { it.kind.schooling && it.items.isNotEmpty() }
        assertTrue("there are fish to school", fishKinds.isNotEmpty())
        // Every school target sits over the average place of its own member fish, not the middle of the world.
        for (t in schools) {
            val mover = world.movers.first { m -> m.items.any { it.x == t.anchorX && it.z == t.anchorZ } }
            val matched = MoverAnimator.schools(InstancePose.fromWorldItems(mover.items)).single { t.members.first() in it }
            assertEquals(t.members.toList(), matched)
            if (t.nearCue != null) {
                assertEquals(matched, NearOutline.members(t, mover.kind, mover.items))
                assertTrue(checkNotNull(mover.nearOutline).triangles > 0)
            }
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
        val targets = TouchWorld.targetsOf(world, d).filter { it.kind == TouchKind.SCHOOL && it.nearCue != null }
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
