package dev.inkweaver.app.form

import dev.inkweaver.app.paint.PaintLimits
import dev.inkweaver.app.paint.PaintedWorld
import kotlin.math.hypot
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldLayoutTest {
    private fun check(label: String, w: WorldLayout, meshes: List<FormMesh> = emptyList()) {
        val nearPieces = w.items.filter { it.nearAnswer != null }.map { it.piece }.toSet()
        for ((n, i) in w.items.withIndex()) {
            assertTrue("$label $i", listOf(i.x, i.y, i.z, i.yaw, i.scale).all { it.isFinite() } && i.scale > 0)
            val r = hypot(i.x, i.z)
            // What stands in the sea of cloud is past the rim of a summit, where nobody walks.
            if (!i.drawnScenery && !i.adrift && i.piece !in nearPieces) {
                assertTrue("$label ring $i", r + i.reach <= WorldLayout.RING_INNER || r - i.reach >= WorldLayout.RING_OUTER)
            }
            for (m in w.items.drop(n + 1)) {
                // The painted-surface check covers the clearance between the two front groups.
                if (i.drawnScenery && m.piece in nearPieces || i.adrift && m.adrift) continue
                assertTrue("$label $i overlaps $m", !overlaps(i, m))
            }
            for (mesh in meshes) for (v in mesh.positions.indices step 3) {
                val d = hypot(mesh.positions[v] - i.x, mesh.positions[v + 2] - i.z)
                assertTrue("$label $i touches the sculpture", d >= i.reach - 0.01f)
            }
        }
    }

    @Test fun thePlaceKeptForTheStoneIsFreeInEveryWorld() {
        val seed = System.nanoTime()
        val random = kotlin.random.Random(seed)
        val habitats = listOf("land" to "grass", "land" to "sand", "land" to "snow", "underwater" to "sand", "land" to "water")
        val kinds = listOf("rock", "pine", "plum", "bamboo", "reed", "lantern")
        repeat(120) { n ->
            val (setting, ground) = habitats[n % habitats.size]
            val kind = if (n % 2 == 0) "landscape" else "object"
            // The design asks for things right where the stone would go.
            val asked = List(3) {
                val x = STONE_ASIDE_M + random.nextFloat() * 0.6f - 0.3f
                val z = 7f - STONE_AHEAD_M + random.nextFloat() * 0.6f - 0.3f
                """{"k":"${kinds.random(random)}","x":$x,"z":$z,"s":${0.5f + random.nextFloat()}}"""
            }.joinToString(",")
            val d = parsed("""{"kind":"$kind","parts":[{"k":"ball","c":[0,1,0],"s":[1,1,1]}],"world":{"setting":"$setting","ground":"$ground","place":[$asked]}}""")
            val w = WorldLayout.of(d, random.nextLong())
            for (i in w.items) {
                if (i.drawnScenery || i.kind.airborne || i.kind in WorldLayout.TERRACED || i.kind == WorldKind.BRIDGE || i.kind == WorldKind.MOUNTAIN) continue
                val far = hypot(i.x - STONE_ASIDE_M, i.z - (7f - STONE_AHEAD_M))
                assertTrue("seed $seed world $n: $i", far >= stoneFootprint(i.kind, i.core) + STONE_ROOM_M)
            }
        }
    }

    @Test
    fun twoAnswersStayBesideTheStartAcrossTwoHundredWorlds() {
        val random = Random(238L)
        val habitats = listOf("land" to "grass", "land" to "sand", "land" to "snow", "water" to "water",
            "underwater" to "sand", "air" to "cloud")
        repeat(200) { n ->
            val (setting, ground) = habitats[n % habitats.size]
            val kind = if (n % 3 == 0) "landscape" else "object"
            val d = parsed("""{"kind":"$kind","parts":[{"k":"ball","c":[0,1,0],"s":[${0.3f + random.nextFloat() * 2.5f},1,1]}],"world":{"setting":"$setting","ground":"$ground","place":[{"k":"rock","x":${random.nextFloat() * 16f - 8f},"z":${random.nextFloat() * 13f - 3f},"s":0.55}]}}""")
            val w = WorldLayout.of(d, random.nextLong())
            val answers = w.items.filter { it.nearAnswer != null }.groupBy { it.nearAnswer }
            val label = "world $n $setting/$ground"
            // Above the clouds no lantern hangs before the person: the crane answers alone (IW-255b).
            assertEquals(label, if (w.land.summit) 1 else 2, answers.size)
            val sides = answers.values.map { group ->
                val x = group.map { it.x }.average()
                val z = group.map { it.z }.average()
                val bearing = Math.toDegrees(atan2(x, 7.0 - z))
                assertTrue("$label bearing $bearing", abs(bearing) in 24.999..75.001)
                // The guqin stands farther off, so that the stone is what is seen first (IW-259).
                val most = if (group.any { it.kind == WorldKind.GUQIN }) 2.801 else 2.201
                assertTrue("$label distance", hypot(x, z - 7.0) in 0.999..most)
                x
            }
            if (sides.size > 1) assertTrue("$label answers stand on opposite sides", sides[0] * sides[1] < 0)
            val near = w.items.filter { it.piece in answers.values.flatten().map(WorldItem::piece) }
            for (i in near) {
                if (i.kind == WorldKind.GUQIN) assertTrue("$label: the guqin is at the left hand", i.x < 0f)
                assertTrue("$label: the stone's place is free of $i", hypot(i.x - STONE_ASIDE_M, i.z - (7f - STONE_AHEAD_M)) >= i.reach)
                val distance = hypot(i.x, 7f - i.z)
                assertTrue("$label viewer clearance $i", distance - i.reach >= 0.8f)
                val innerEdge = abs(atan2(i.x, 7f - i.z)) - asin(i.reach / distance)
                assertTrue("$label subject clearance $i", innerEdge > asin(w.sculptureReach / 7f))
                for (other in w.items) if (other !== i) {
                    assertTrue("$label $i overlaps $other", !overlaps(i, other))
                }
                for (path in w.paths) for (p in path.points.indices step 2) {
                    assertTrue("$label path clearance $i", hypot(i.x - path.points[p], i.z - path.points[p + 1]) >= path.width / 2 + i.core)
                }
            }
        }
    }

    @Test
    fun fixturesKeepTheRingAndSculptureClear() {
        for (name in FIXTURES) {
            val d = design(name)
            for (seed in longArrayOf(0, 7, -5, Long.MAX_VALUE)) {
                val built = FormEngine.build(d, seed, FormLimits(sculptureTriangles = 4000))
                check("$name $seed", built.world, built.details.map { it.mesh } + listOfNotNull(built.sculpture?.mesh))
                // IW-54/IW-61: composed layouts intentionally sample scatter kinds into groups rather than placing every count.
                val asked = if (built.world.composition == null) {
                    d.world.place.size + d.world.scatter.sumOf { it.count }
                } else {
                    d.world.place.size + d.world.scatter.filter { it.kind == WorldKind.CRANE || it.kind == WorldKind.BUTTERFLY }.sumOf { it.count }
                }
                assertEquals("$name $seed", asked, built.world.items.take(built.world.planned).count { it.kind != WorldKind.OLD_TREE } + built.world.dropped)
                if (asked > 0) assertTrue("$name $seed dropped ${built.world.dropped} of $asked", built.world.dropped <= asked / 10)
            }
        }
    }

    @Test
    fun reachCoversTheBuiltSculpture() {
        val random = java.util.Random(6)
        fun r(from: Float, to: Float) = from + (to - from) * random.nextFloat()
        val world = """"world":{"place":[{"k":"rock","x":3,"z":0,"s":0.2},{"k":"rock","x":0,"z":4,"s":0.2}],""" +
            """"scatter":[{"k":"lotus","n":60},{"k":"reed","n":60},{"k":"butterfly","n":10},{"k":"pine","n":20}]}"""
        repeat(24) { n ->
            val parts = if (n % 2 == 0) {
                List(16) { """{"k":"ball","m":1,"b":0.8,"c":[${r(-2.5f, 2.5f)},1.5,${r(0f, 2.5f)}],"s":[0.8,0.6,0.8]}""" }
            } else {
                List(12) { """{"k":"limb","b":0.1,"p":[[${r(-14f, 14f)},${r(0f, 9f)},${r(-14f, 14f)},0.015],[${r(-14f, 14f)},${r(0f, 9f)},${r(-14f, 14f)},0.015]]}""" }
            }
            val fan = """{"k":"fan","m":1,"o":[0,1,1],"tips":[[3,2,2],[-3,1,2]],"w":1}"""
            val built = FormEngine.build(parsed("""{"parts":$parts,"details":[$fan],$world}"""), n.toLong())
            val meshes = built.details.map { it.mesh } + built.sculpture!!.mesh
            check("reach $n", built.world, meshes)
            for (m in meshes) for (v in m.positions.indices step 3) {
                assertTrue("reach $n", hypot(m.positions[v], m.positions[v + 2]) <= built.world.sculptureReach)
            }
        }
    }

    @Test
    fun sameInputSameLayout() {
        val d = design("land")
        assertEquals(WorldLayout.of(d, 42).items, WorldLayout.of(d, 42).items)
        assertNotEquals(WorldLayout.of(d, 42).items, WorldLayout.of(d, 43).items)
    }

    @Test
    fun placementsAroundASculptureStayNearWhereTheyWereAsked() {
        val d = design("fish")
        val w = WorldLayout.of(d, 1)
        assertTrue(w.items.size > d.world.place.size)
        d.world.place.forEachIndexed { n, p ->
            val i = w.items[n]
            assertEquals(p.kind, i.kind)
            assertTrue("$i moved from ${p.x}, ${p.z}", hypot(i.x - p.x, i.z - p.z) <= 6.5f)
            assertTrue("$i changed side", p.x * i.x > 0 || kotlin.math.abs(p.x) < 1)
        }
    }

    @Test
    fun hostileWorldsAreBounded() {
        val place = List(500) { """{"k":"mountain","x":0,"z":0,"s":1e9}""" }.joinToString(",")
        val scatter = List(50) { """{"k":"reed","n":9e9}""" }.joinToString(",")
        val w = WorldLayout.of(parsed("""{"parts":[{"k":"ball","c":[0,1,0],"s":[6,6,6]}],"world":{"place":[$place],"scatter":[$scatter]}}"""), 3)
        check("hostile", w)
        assertTrue(w.items.size <= FormLimits().worldItems)
        assertTrue(w.dropped > 0)
    }

    @Test
    fun drawnFlyersKeepTheirStartingDirection() {
        val random = Random(283L)
        repeat(24) { trial ->
            val x = (2f + random.nextFloat() * 45f) * if (trial % 2 == 0) 1f else -1f
            val z = -4f - random.nextFloat() * 8f
            val sx = (6f + random.nextFloat()) * if (trial % 2 == 0) -1f else 1f
            val sz = -2f - random.nextFloat()
            val parts = if (trial % 3 == 0) """{"k":"ball","c":[0,1,0],"s":[1,1,1]}""" else ""
            val d = parsed("""{"kind":"landscape","parts":[$parts],"world":{"place":[
                {"k":"mountain","x":$x,"z":$z,"s":10},
                {"k":"crane","x":$x,"z":$z,"s":1.2},
                {"k":"butterfly","x":$sx,"z":$sz,"s":0.75}]}}""")
            val w = WorldLayout.of(d, random.nextLong())
            val crane = w.items.take(w.planned).single { it.kind == WorldKind.CRANE }
            val bearing = atan2(z, x)
            assertEquals("trial $trial crane bearing", bearing, atan2(crane.z, crane.x), 1e-5f)
            assertEquals("trial $trial crane flight radius", hypot(x, z).coerceIn(18f, 32f), hypot(crane.x, crane.z), 1e-4f)
            assertEquals(1.2f, crane.scale, 1e-5f)
            val butterfly = w.items.take(w.planned).single { it.kind == WorldKind.BUTTERFLY }
            if (parts.isEmpty()) {
                assertEquals("trial $trial butterfly x", sx, butterfly.x, 1e-5f)
                assertEquals("trial $trial butterfly z", sz, butterfly.z, 1e-5f)
            }
        }
    }

    @Test
    fun placedSongbirdsDoNotStartAtFlightHeight() {
        val random = Random(284L)
        val skin = design("land").skin
        repeat(24) { trial ->
            val parts = if (trial % 2 == 0) emptyList() else listOf(Ball(P3(0f, 1f, 0f), P3(1f, 1f, 1f), false, 0f, false))
            val birdPlace = Placement(WorldKind.SONGBIRD, random.nextFloat() * 20f - 10f, -18f - random.nextFloat() * 9f, 0.73f)
            val plan = WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), listOf(birdPlace),
                Setting.LAND, Composition.OPEN_SHORE)
            val d = FormDesign("", "", DesignKind.LANDSCAPE, null, skin, parts, emptyList(), plan)
            val seed = random.nextLong()
            val w = WorldLayout.of(d, seed)
            val bird = w.items.take(w.planned).single { it.kind == WorldKind.SONGBIRD }
            assertEquals("trial $trial songbird height", 0f, bird.y, 1e-5f)
            if (trial < 2) {
                val painted = PaintedWorld.of(FormEngine.build(d, seed, PaintLimits.FORM), skin, seed)
                val copy = painted.movers.single { it.kind == WorldKind.SONGBIRD }.items.single { it.scale == birdPlace.scale }
                val ground = painted.layout.land.height(copy.x, copy.z)
                assertNotEquals("the fixture has uneven ground", 0f, ground, 1e-5f)
                assertEquals("the rendered songbird stands on the terrain", ground, copy.y, 1e-5f)
            }
        }
    }

    @Test
    fun butterfliesAvoidWideSculptures() {
        for (size in listOf(1, 5)) {
            val d = parsed("""{"parts":[{"k":"ball","c":[0,1,0],"s":[$size,1,1]}],"world":{"scatter":[{"k":"butterfly","n":10}]}}""")
            val w = WorldLayout.of(d, 3)
            assertEquals(10, w.planned)
            check("size $size", w)
            assertTrue(w.items.all { hypot(it.x, it.z) > w.sculptureReach })
        }
    }

    @Test
    fun placedMountainsKeepTheirFootOutOfTheRingAndTheSubject() {
        val random = java.util.Random(3)
        repeat(60) { n ->
            val x = random.nextFloat() * 40 - 20; val z = random.nextFloat() * 40 - 20; val s = 0.5f + random.nextFloat() * 11
            val d = parsed("""{"parts":[{"k":"ball","m":1,"b":0.1,"c":[0,1,0],"s":[1,1,1]}],"world":{"ground":"grass","place":[{"k":"mountain","x":$x,"z":$z,"s":$s}]}}""")
            for (i in FormEngine.build(d, n.toLong(), FormLimits(sculptureTriangles = 4000)).world.items) if (i.kind == WorldKind.MOUNTAIN) {
                assertTrue("asked for $x $z $s, got $i", hypot(i.x, i.z) - i.reach >= WorldLayout.RING_OUTER - 1e-3f)
            }
        }
        // One that stands clear stays where it was asked for.
        val far = parsed("""{"parts":[{"k":"ball","c":[0,1,0],"s":[1,1,1]}],"world":{"ground":"grass","place":[{"k":"mountain","x":20,"z":-40,"s":4}]}}""")
        val kept = FormEngine.build(far, 1).world.items.first { it.kind == WorldKind.MOUNTAIN }
        assertEquals(20f, kept.x, 0f); assertEquals(-40f, kept.z, 0f)
    }

    @Test
    fun oneOldTreeStandsBesideTheFirstViewOnGrassAndSnowOnly() {
        // IW-54/IW-61: composed worlds use the composer's near framing instead of the old ring's OLD_TREE.
        // Verify OLD_TREE remains exact on the uncomposed path (DesignKind.LANDSCAPE) and absent on composed worlds.
        for (ground in Ground.entries) for (seed in 0L..6L) {
            val uncomposed = parsed("""{"kind":"landscape","world":{"ground":"${ground.name.lowercase()}","scatter":[{"k":"pine","n":12},{"k":"rock","n":12}],"place":[{"k":"pavilion","x":-9,"z":-8}]}}""")
            val trees = FormEngine.build(uncomposed, seed).world.items.filter { it.kind == WorldKind.OLD_TREE }
            assertEquals("$ground $seed", if (ground == Ground.GRASS || ground == Ground.SNOW) 1 else 0, trees.size)
            for (t in trees) {
                assertTrue("the crown stays outside the ring", hypot(t.x, t.z) - t.reach >= WorldLayout.RING_OUTER)
                // More than 25 degrees off the first line of sight, so it frames the subject.
                assertTrue("$t", kotlin.math.abs(kotlin.math.atan2(t.x, 7f - t.z)) > 0.43f)
            }
            val composed = parsed("""{"world":{"ground":"${ground.name.lowercase()}","scatter":[{"k":"pine","n":12},{"k":"rock","n":12}],"place":[{"k":"pavilion","x":-9,"z":-8}]}}""")
            assertTrue("$ground $seed composed omits OLD_TREE", FormEngine.build(composed, seed).world.items.none { it.kind == WorldKind.OLD_TREE })
        }
    }

    @Test
    fun aDesignCannotAskForTheOldTree() {
        val d = parsed("""{"world":{"ground":"sand","scatter":[{"k":"old_tree","n":5},{"k":"pine","n":3}],"place":[{"k":"old_tree","x":12,"z":-9}]}}""")
        assertEquals(listOf(WorldKind.PINE), d.world.scatter.map { it.kind })
        assertTrue(d.world.place.isEmpty())
    }
}
