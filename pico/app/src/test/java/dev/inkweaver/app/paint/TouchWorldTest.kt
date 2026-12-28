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
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.design
import dev.inkweaver.app.form.parsed
import dev.inkweaver.app.touch.TouchKind
import dev.inkweaver.app.touch.TouchReaction
import dev.inkweaver.app.touch.TouchShape
import dev.inkweaver.app.touch.TouchTargets
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.tan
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
        // Now and then the composed paths leave no room for the near answers, with or without mountains.
        var unanswered = 0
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
            // Above the clouds small things stand on the meadow and large ones rise beyond its rim; only the large ones
            // keep the places of a drawn scene. Great peaks have their own places (below).
            val cloudy = ground == "cloud"
            if (!cloudy && !grand) {
                assertEquals(d.world.place.indices.sortedBy { d.world.place[it].x }, subject.indices.sortedBy { subject[it].x })
                assertEquals(d.world.place.indices.sortedBy { d.world.place[it].z }, subject.indices.sortedBy { subject[it].z })
            }
            val answers = world.worldItems.mapNotNull { it.nearAnswer }.toSet()
            // Above the clouds no lantern hangs close before the person (IW-255b).
            if (cloudy) assertTrue("trial $trial has no near answer", answers.isNotEmpty())
            else if (answers.isEmpty()) unanswered++ else assertEquals("trial $trial near answers", setOf(0, 1), answers)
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
            if (!cloudy && grand) {
                val peak = vertices.maxBy { it[1] }
                val bearing = abs(atan2(peak[0], 7f - peak[2]))
                assertTrue("trial $trial summit is outside the central 50 degrees", bearing <= Math.toRadians(25.0))
                val rise = Math.toDegrees(atan2(peak[1] - 1.6f, hypot(peak[0], 7f - peak[2])).toDouble())
                assertTrue("trial $trial peak is $rise degrees above eye level", rise in 35.0..50.0)
            } else if (!cloudy) {
                val angles = vertices.map { Math.toDegrees(atan2(it[0], 7f - it[2]).toDouble()) }
                assertTrue("trial $trial spans ${angles.min()} to ${angles.max()} degrees",
                    angles.min() in -55.0..-28.0 && angles.max() in 28.0..55.0)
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
        assertTrue("$unanswered of 40 drawings have no near answers", unanswered <= 5)
    }

    @Test
    fun drawnRangesHaveSeparateSummitsAndKeepTheForegroundOpen() {
        val random = kotlin.random.Random(9719)
        repeat(20) { trial ->
            val count = 2 + random.nextInt(4)
            val mounts = (0 until count).map { n ->
                val x = (n - (count - 1) / 2f) * (2f + random.nextFloat() * 7f)
                val z = -18f - random.nextFloat() * 27f
                val height = 8f + random.nextFloat() * 9f
                """{"k":"mountain","x":$x,"z":$z,"s":$height}"""
            }
            val props = listOf("pine", "scholar_rock", "pavilion").map { kind ->
                val x = random.nextFloat() * 12f - 6f
                """{"k":"$kind","x":$x,"z":-13,"s":0.9}"""
            }
            val clouds = listOf("""{"k":"cloud","x":-3,"z":-10,"s":2}""", """{"k":"cloud","x":5,"z":-12,"s":2.2}""")
            // Two drawn alike, and flyers drawn anywhere, also far before the mountains.
            val twins = List(2) { """{"k":"cloud","x":1,"z":-11,"s":2}""" }
            val flyers = listOf("crane", "butterfly").map { kind ->
                val x = random.nextFloat() * 24f - 12f
                val z = -4f - random.nextFloat() * 30f
                """{"k":"$kind","x":$x,"z":$z,"s":1}"""
            }
            val places = (mounts + props + clouds + twins + flyers).joinToString(",")
            val way = listOf("peak", "valley", "shore")[trial % 3]
            val d = parsed("""{"kind":"landscape","parts":[],"world":{"setting":"land","ground":"grass","space":"$way","place":[$places]}}""")
            val seed = random.nextLong()
            val world = PaintedWorld.of(FormEngine.build(d, seed, PaintLimits.FORM), d.skin, seed)
            val subject = world.worldItems.filter { it.drawnScenery }
            assertEquals(d.world.place.map { it.scale }, subject.map { it.scale })

            fun vertices(item: WorldItem, mist: Boolean = false) = world.itemRanges.getValue(item)
                .filter { r -> if (mist) r.batch.texture == PaintTexture.MIST else !r.batch.transparent }
                .flatMap { r -> (r.from until r.to).map { v -> r.batch.positions.copyOfRange(v * 3, v * 3 + 3) } }

            val mountains = subject.filter { it.kind == WorldKind.MOUNTAIN }
            val summits = mountains.map { mountain ->
                val peak = vertices(mountain).maxBy { it[1] }
                val height = peak[1] - mountain.y
                val waist = mountain.y + height * 0.5f
                val crossSection = ArrayList<Float>()
                for (r in world.itemRanges.getValue(mountain).filter { !it.batch.transparent && !it.batch.twoSided }) {
                    val p = r.batch.positions
                    val indices = r.batch.indices
                    for (i in indices.indices) {
                        val a = indices[i]
                        val b = indices[if (i % 3 == 2) i - 2 else i + 1]
                        if (a !in r.from until r.to || b !in r.from until r.to) continue
                        val ay = p[a * 3 + 1]
                        val by = p[b * 3 + 1]
                        if ((ay < waist) == (by < waist)) continue
                        crossSection.add(p[a * 3] + (p[b * 3] - p[a * 3]) * (waist - ay) / (by - ay))
                    }
                }
                val width = crossSection.max() - crossSection.min()
                assertTrue("trial $trial: width $width at half of height $height", width >= height * 0.55f)
                peak
            }
            val bearings = summits.indices.sortedBy { d.world.place[it].x }
                .map { i -> atan2(summits[i][0], 7f - summits[i][2]) }
            assertTrue("trial $trial: separate summits $bearings", bearings.zipWithNext().all { (a, b) -> b - a > 0.09f })
            val highest = summits.maxBy { it[1] }
            val third = atan2(highest[1] - 1.6f, hypot(highest[0], 7f - highest[2])) / 3f
            // The rows end at the solid rock: the thin outer quarter of a crag's foot is open ground.
            val foot = mountains.minOf { m -> 7f - m.z - (vertices(m).maxOf { it[2] } - m.z) * 0.76f }
            for (prop in subject.filter { !it.kind.airborne && it.kind != WorldKind.MOUNTAIN }) {
                val depth = 7f - prop.z
                // A building stands clear of the rock with its whole outline (IW-299). Where the near rows have no room
                // for that, it goes to the side in a farther row: the first from which the view reaches past the rock.
                val rows = maxOf(6f, foot + 0.5f, prop.reach + 3f)
                val past = mountains.maxOf { m -> vertices(m).maxOf { abs(m.x + (it[0] - m.x) * 0.76f) } }
                val far = if (prop.kind != WorldKind.PAVILION) rows else
                    maxOf(rows, (past + 2f * prop.reach) / tan(Math.toRadians(50.0)).toFloat() + prop.reach)
                assertTrue("trial $trial: ${prop.kind} $depth m ahead, the peaks' foot is at $foot, allowed $far",
                    depth <= far + 0.01f)
                assertTrue("trial $trial: ${prop.kind} lost in the distance", hypot(prop.x, depth) <= 30f)
                val points = vertices(prop)
                for ((x, _, z) in points) {
                    assertTrue("trial $trial: ${prop.kind} in the middle", abs(atan2(x, 7f - z)) >= Math.toRadians(25.0) - 0.001)
                }
                if (points.any { (x, y, z) -> atan2(y - 1.6f, hypot(x, 7f - z)) > third + 0.01f }) {
                    // A tall prop can clear the outer summit only if its inner edge can reach it inside the staging angle.
                    val side = if (prop.x < 0f) -1f else 1f
                    val limit = Math.toRadians(50.0).toFloat()
                    val outward = depth * kotlin.math.tan(limit) - abs(prop.x)
                    val outer = bearings.maxOf { side * it }
                    assertTrue("trial $trial: ${prop.kind} outside the staging angle", outward >= -0.01f)
                    if (points.all { atan2(side * it[0] + outward, 7f - it[2]) >= outer + 0.02f }) {
                        assertTrue("trial $trial: ${prop.kind} before the peaks",
                            points.all { side * atan2(it[0], 7f - it[2]) >= outer - 0.02f })
                    }
                }
            }
            for (flyer in subject.filter { it.kind.airborne && it.kind != WorldKind.CLOUD }) {
                assertTrue("trial $trial: ${flyer.kind} ${7f - flyer.z} m ahead", 7f - flyer.z >= 3f)
            }
            val banks = subject.filter { it.kind == WorldKind.CLOUD }.map { cloud ->
                val points = vertices(cloud, mist = true)
                floatArrayOf(
                    (points.minOf { it[0] } + points.maxOf { it[0] }) / 2f,
                    (points.minOf { it[1] } + points.maxOf { it[1] }) / 2f,
                    points.maxOf { it[0] } - points.minOf { it[0] },
                    points.maxOf { it[1] } - points.minOf { it[1] },
                )
            }
            for (i in banks.indices) for (j in i + 1 until banks.size) {
                val a = banks[i]
                val b = banks[j]
                assertTrue("trial $trial: two clouds in one place",
                    abs(a[0] - b[0]) >= (a[2] + b[2]) / 5f || abs(a[1] - b[1]) >= minOf(a[3], b[3]) / 3f)
            }
            for (cloud in subject.filter { it.kind == WorldKind.CLOUD }) {
                val points = vertices(cloud, mist = true)
                val span = points.maxOf { it[0] } - points.minOf { it[0] }
                val height = points.maxOf { it[1] } - points.minOf { it[1] }
                assertTrue("trial $trial: cloud $span wide and $height high", span >= 4f * height)
                assertTrue("trial $trial: cloud lies across a waist", mountains.zip(summits).any { (m, peak) ->
                    abs(cloud.y - (m.y + peak[1]) / 2f) < 0.3f * (peak[1] - m.y)
                })
            }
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
