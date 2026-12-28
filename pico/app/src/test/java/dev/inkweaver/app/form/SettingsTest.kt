package dev.inkweaver.app.form

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal val SEA = listOf("carp", "whale", "wreck")

class SettingsTest {
    /** The old tree and the parts of set pieces cannot be asked for. */
    private val askable = WorldKind.entries.filter { it.askable }
    private val everything = WorldKind.entries.joinToString(",") { """{"k":"${it.name.lowercase()}","x":12,"z":-9}""" }
    private val trees = listOf("pine", "plum", "willow", "bamboo", "kelp", "house", "crane").joinToString(",") { """{"k":"$it","n":3}""" }

    /** A body from 0 to 2 m with an eye, a line and a cut, in a world that asks for every kind there is. */
    private fun reply(world: String, kind: String = "creature", more: String = "", y: Float = 1f) = parsed(
        """{"kind":"$kind",$more"parts":[{"k":"ball","b":0,"c":[0,$y,0],"s":[1,1,1]},{"k":"cut","c":[0,$y,1],"s":[0.2,0.2,0.2]}],
        "details":[{"k":"eye","c":[-0.9,${y + 0.2f},0.3]},{"k":"line","p":[[0,$y,0],[1,${y + 0.5f},0]]},
          {"k":"fan","o":[1,$y,0],"tips":[[1.5,${y + 0.5f},0]]},{"k":"spike","a":[0,$y,0],"e":[0,${y + 0.9f},0]},
          {"k":"curl","c":[0,$y,0]},{"k":"orb","c":[0,$y,0]}],
        "world":{$world,"scatter":[$trees],"place":[$everything]}}""",
    )

    private fun kinds(d: FormDesign) = (d.world.scatter.map { it.kind } + d.world.place.map { it.kind }).toSet()

    private fun low(d: FormDesign) = d.parts.filterIsInstance<Ball>().first { !it.cut }.let { it.center.y - it.radii.y }

    @Test
    fun aMissingOrUnknownSettingChangesNothing() {
        for (setting in listOf("", ""","setting":"space"""", ""","setting":7""", ""","setting":null""", ""","setting":"UNDERWATER"""")) {
            val d = reply(""""ground":"grass"$setting""", more = """"rest":true,""")
            assertNull(d.world.setting)
            assertEquals(Ground.GRASS, d.world.ground)
            assertEquals(SkyLight.SUN, d.world.light)
            assertEquals(0f, low(d), 0f)
            // Kinds that were unknown before settings existed are still skipped.
            assertEquals(askable.filter { !it.marine }.toSet(), kinds(d))
        }
    }

    @Test
    fun aFishOnGrassGetsTheSea() {
        val d = reply(""""setting":"underwater","ground":"grass","light":"sun"""")
        assertEquals(Ground.SAND, d.world.ground)
        assertEquals(SkyLight.NONE, d.world.light)
        assertTrue("${kinds(d)}", kinds(d).all { it.marine || it == WorldKind.ROCK })
        assertEquals("each kind once", d.world.scatter.size, d.world.scatter.map { it.kind }.toSet().size)
        // Pine, plum, willow and bamboo became kelp and joined the kelp that was asked for.
        assertEquals(15, d.world.scatter.first { it.kind == WorldKind.KELP }.count)
        assertEquals(listOf(WorldKind.KELP, WorldKind.SMALL_FISH), d.world.scatter.map { it.kind })
        assertEquals("houses, boats and clouds are left out", askable.take(DesignParser.MAX_PLACE).count { Settings.swap(Setting.UNDERWATER, it) != null }, d.world.place.size)
    }

    @Test
    fun everySettingOverridesTheReply() {
        for (ground in Ground.entries) for (mood in listOf("noon", "snow")) {
            fun of(setting: String) = reply(""""setting":"$setting","mood":"$mood","ground":"${ground.name.lowercase()}"""", "object")
            val land = of("land")
            assertTrue(land.world.ground != Ground.WATER && land.world.ground != Ground.CLOUD)
            assertEquals(Ground.WATER, of("water").world.ground)
            assertEquals(Ground.CLOUD, of("air").world.ground)
            for (s in listOf("land", "water", "air")) assertTrue("$s ${kinds(of(s))}", kinds(of(s)).none { it.marine })
            assertTrue(WorldKind.BOAT !in kinds(land) && WorldKind.LOTUS !in kinds(land))
            assertEquals("a house stands on land", 0f, low(land), 0f)
            assertEquals("a house in the air floats", 1.2f, low(of("air")), 1e-4f)
        }
        for (setting in Setting.entries) for (kind in WorldKind.entries) {
            val once = Settings.swap(setting, kind) ?: continue
            assertEquals("$setting $kind", once, Settings.swap(setting, once))
        }
    }

    @Test
    fun creaturesFloatAndOtherThingsRest() {
        val sea = """"setting":"underwater""""
        fun middle(d: FormDesign) = low(d) + 1
        assertEquals("a horse floats at eye height", 1.6f, middle(reply(sea)), 0.06f)
        assertTrue("clear of the seabed", low(reply(sea)) >= 0.55f)
        assertEquals("high ones come down", 1.6f, middle(reply(sea, y = 6f)), 0.06f)
        assertEquals("a wreck rests", 0f, low(reply(sea, "object")), 0f)
        assertEquals("a wreck does not hover", 0f, low(reply(sea, "object", y = 3f)), 1e-4f)
        assertEquals("a crab rests when told to", 0f, low(reply(sea, more = """"rest":true,""")), 0f)
        assertTrue("a bottle floats when told to", low(reply(sea, "object", """"rest":false,""")) > 0.5f)
        assertEquals("a stray word decides nothing", 0f, low(reply(sea, "object", """"rest":"no",""")), 0f)
    }

    @Test
    fun liftingMovesEverythingTogetherAndKeepsTheLimits() {
        val before = reply(""""ground":"sand"""")
        val after = reply(""""setting":"underwater"""")
        val d = low(after) - low(before)
        assertTrue(d > 0.5f)
        fun heights(f: FormDesign) = f.parts.map { if (it is Limb) it.nodes[1] else (it as Ball).center.y } + f.details.flatMap { t ->
            when (t) {
                is Eye -> listOf(t.center.y); is Orb -> listOf(t.center.y); is Curl -> listOf(t.center.y)
                is Spike -> listOf(t.base.y, t.tip.y); is Line -> t.points.map { it.y }; is Fan -> t.tips.map { it.y } + t.root.y
            }
        }
        assertEquals(before.details.size, after.details.size)
        heights(before).zip(heights(after)).forEach { (a, b) -> assertEquals(d, b - a, 1e-4f) }

        val tall = parsed("""{"kind":"creature","parts":[{"k":"limb","p":[[0,-0.3,0,5],[1,13.8,0,5]]}],"world":{"setting":"underwater"}}""")
        val nodes = (tall.parts.single() as Limb).nodes
        assertTrue("${nodes[1]} ${nodes[5]}", nodes[1] >= -0.3f && nodes[5] <= 14f)
        assertEquals("not squashed", 14.1f, nodes[5] - nodes[1], 1e-3f)
    }

    @Test
    fun theSeaFixturesSitWhereTheyShould() {
        for (name in SEA) for (seed in 1L..6L) {
            val d = design(name)
            val built = FormEngine.build(d, seed, FormLimits(sculptureTriangles = 6000))
            val meshes = built.details.map { it.mesh } + built.sculpture!!.mesh
            val low = meshes.minOf { it.bounds.minY }
            if (name == "wreck") assertTrue("$low", low in -0.3f..0.1f) else assertTrue("$name $low", low > 0.4f)
            checkLayout("$name $seed", built.world, meshes)
            assertTrue("$name dropped ${built.world.dropped}", built.world.dropped <= 3)
        }
    }

    @Test
    fun aReefHasClumpsAndOpenWaterAllRound() {
        // IW-54/IW-61: composed reefs replace the 360-degree reef ring with a landmark, slopes/companions, and open water.
        // Keep the full 360-degree clump check on the uncomposed reef path (DesignKind.LANDSCAPE).
        for (name in SEA) for (seed in 1L..12L) {
            val base = design(name)
            val uncomposed = FormDesign(
                base.name, base.story, DesignKind.LANDSCAPE, base.viewDistance, base.skin,
                base.parts, base.details, base.world, base.nature, base.life, base.declaredLegs, base.others, base.atX, base.atZ,
            )
            val items = WorldLayout.of(uncomposed, seed).let { it.items.take(it.planned) }.filter { hypot(it.x, it.z) > WorldLayout.RING_OUTER }
            val plants = items.filter { it.kind.marine && !it.kind.airborne }
            // Fewer than half of the even share in a sector is open water, more than twice as much is a clump.
            val sectors = IntArray(36)
            for (i in plants) sectors[((atan2(i.z, i.x) / (2 * Math.PI) + 1) * 36).toInt() % 36]++
            val even = plants.size / 36f
            assertTrue("$name $seed open ${sectors.toList()}", sectors.count { it < even / 2 } >= 6)
            assertTrue("$name $seed clumps ${sectors.toList()}", sectors.count { it > even * 1.5f } >= 5)
            for (q in 0..3) assertTrue("$name $seed quarter $q ${sectors.toList()}", sectors.slice(q * 9 until q * 9 + 9).sum() >= 3)
            val composed = WorldLayout.of(base, seed)
            assertTrue("$name $seed composed has sea items", composed.items.any { it.kind.marine })
        }
    }

    @Test
    fun fishSwimInSchoolsThatNeverMeetTheViewerOrTheSubject() {
        for (name in SEA) for (seed in 1L..12L) {
            val w = WorldLayout.of(design(name), seed)
            val schools = w.items.filter { it.kind == WorldKind.SMALL_FISH }.groupBy { it.yaw }
            assertTrue("$name $seed ${schools.mapValues { it.value.size }}", schools.size >= 2 && schools.values.all { it.size >= 4 })
            for ((yaw, school) in schools) {
                if (abs(yaw - WorldLayout.NEAR_SCHOOL_YAW) < 1e-4f) {
                    // IW-37: the single near school intentionally passes 1.5..3 m in front of and beside the person.
                    for (f in school) {
                        val distToPerson = hypot(f.x, f.z - 7.0f)
                        assertTrue("$name $seed near $f d=$distToPerson", distToPerson in 1.2f..3.3f)
                        assertTrue("$f", f.y > 0.3f)
                    }
                    continue
                }
                assertTrue("different heights", school.maxOf { it.y } - school.minOf { it.y } > 0.3f)
                for (f in school) {
                    // Swimming keeps the radius, so the whole circle has to be free.
                    val r = hypot(f.x, f.z)
                    assertTrue("$name $seed $f", r - f.reach > WorldLayout.RING_OUTER && r - f.reach > w.sculptureReach)
                    assertTrue("$name $seed $f heads along its circle", abs(sin(f.yaw) * f.x + cos(f.yaw) * f.z) / r < 0.45f)
                    assertTrue("$f", f.y > 0.3f)
                }
            }
        }
        val single = parsed("""{"parts":[{"k":"ball","c":[0,1,0],"s":[2,1,1]}],"world":{"setting":"underwater","place":[{"k":"small_fish","x":0,"z":1}]}}""")
        val fish = WorldLayout.of(single, 1).items.first()
        assertTrue("$fish", hypot(fish.x, fish.z) > 2f)
    }

    private fun checkLayout(label: String, w: WorldLayout, meshes: List<FormMesh>) {
        val nearPieces = w.items.filter { it.nearAnswer != null }.map { it.piece }.toSet()
        for ((n, i) in w.items.withIndex()) {
            val r = hypot(i.x, i.z)
            if (i.piece !in nearPieces) {
                assertTrue("$label ring $i", r + i.reach <= WorldLayout.RING_INNER || r - i.reach >= WorldLayout.RING_OUTER)
            }
            for (m in w.items.drop(n + 1)) assertTrue("$label $i overlaps $m", !overlaps(i, m))
            for (m in meshes) for (v in m.positions.indices step 3) {
                assertTrue("$label $i touches the subject", hypot(m.positions[v] - i.x, m.positions[v + 2] - i.z) >= i.reach - 0.01f)
            }
        }
    }
}
