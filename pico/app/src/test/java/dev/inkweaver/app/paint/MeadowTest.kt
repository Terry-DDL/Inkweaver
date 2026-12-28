package dev.inkweaver.app.paint

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.cos
import dev.inkweaver.app.cpuNanos
import dev.inkweaver.app.form.FIXTURES
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Placement
import dev.inkweaver.app.form.Scatter
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldPath
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.design
import dev.inkweaver.app.form.parsed
import dev.inkweaver.app.form.strokes
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeadowTest {
    /** The most a drift raises a carpet tile (CarpetLayout), and the height a standing blade stays under. */
    private val TALLEST_DRIFT = 1.14f
    private val SHIN = 0.22f

    private val dry = listOf(Ground.GRASS, Ground.SNOW, Ground.SAND)

    private fun on(name: String, ground: Ground, mood: Mood = Mood.DAWN): FormDesign {
        val d = design(name); val w = d.world
        return FormDesign(d.name, d.story, d.kind, d.viewDistance, d.skin, d.parts, d.details, WorldPlan(mood, ground, w.ridge, w.light, w.scatter, w.place, null))
    }

    @Test
    fun everyGroundAndMoodKeepsTheLimits() {
        for (ground in Ground.entries) for (mood in Mood.entries) {
            val w = paint(on("beast", ground, mood))
            checkWorld("$ground $mood", w)
            assertTrue("$ground has nothing growing", ground == Ground.WATER || w.fields.isNotEmpty())
            // On a summit every item may lie past the rim, and then there is no item shadow.
            if (ground != Ground.CLOUD) assertEquals("$ground", ground in dry, w.shadows != null)
            assertEquals("$ground", ground in dry || ground == Ground.CLOUD, w.patches != null)
        }
        for (name in FIXTURES) for (seed in 0L..2L) checkWorld("$name $seed", paint(on(name, Ground.GRASS), seed))
    }

    @Test
    fun underwaterHasFieldsButNoSunAndNoPetals() {
        val w = PaintedWorld.of(FormEngine.inflate(strokes("fish"))!!, 7, setting = Setting.UNDERWATER)
        assertTrue(w.fields.isNotEmpty())
        assertNull(w.shadows); assertNull(w.patches); assertNull(w.petals)
    }

    /** IW-30C: on dry land the subject's own shadow is split into its own batch, the item shadows stay, none on water. */
    @Test
    fun theSubjectShadowIsItsOwnBatchOnLand() {
        val land = paint(on("beast", Ground.GRASS))
        assertNotNull("item shadows stay", land.shadows)
        assertNotNull("the subject shadow is split out", land.subjectShadow)
        assertTrue("the subject shadow has triangles", land.subjectShadow!!.triangles > 0)
        val sea = PaintedWorld.of(FormEngine.inflate(strokes("fish"))!!, 7, setting = Setting.UNDERWATER)
        assertNull("no contact shadow on water", sea.subjectShadow)
    }

    @Test
    fun nothingTallerThanTheAnkleGrowsInTheRing() {
        for (ground in Ground.entries) for (name in listOf("beast", "land")) {
            var inside = 0
            val planted = paint(on(name, ground))
            for (f in planted.fields) for (copy in f.items()) {
                // Measured from its own root: a summit lifts toward its rim.
                val at = f.batch.at(copy).positions
                for (v in at.indices step 3) {
                    val y = at[v + 1] - copy.y
                    val r = hypot(at[v], at[v + 2])
                    if (r > WorldLayout.RING_INNER && r < WorldLayout.RING_OUTER) {
                        inside++
                        if (y > Meadow.ANKLE + 1e-3f) throw AssertionError("$ground ${f.name} is $y m high at $r")
                    }
                }
            }
            // On grass the ground around the person is the carpet that goes with them, not planted tufts.
            if (ground == Ground.GRASS) {
                val form = FormEngine.build(on(name, ground), 7, PaintLimits.FORM)
                shortGrassAroundThePerson(name, PaintedWorld.of(form, design(name).skin, 7), form.world.paths)
            }
        }
    }

    private fun shortGrassAroundThePerson(name: String, w: PaintedWorld, paths: List<WorldPath>) {
        val carpet = w.carpet
        assertNotNull("$name has no grass carpet", carpet)
        assertEquals("$name grass begins at the feet", 0f, carpet!!.rings.first().inner, 0f)
        for (ring in carpet.rings) assertTrue("$name grass ${ring.mesh.height} m high", ring.mesh.height * TALLEST_DRIFT <= SHIN)
        var places = 0; var grown = 0
        for (a in 0 until 72) for (step in 0..6) {
            val r = WorldLayout.RING_INNER + (WorldLayout.RING_OUTER - WorldLayout.RING_INNER) * step / 6f
            val x = r * cos(a * PI.toFloat() / 36f); val z = r * sin(a * PI.toFloat() / 36f)
            // Where a drawn mountain or drawn thing stands there is no ground. The mountain is measured on its
            // finished mesh, never toward the person; its layout circle does not count.
            if (w.worldItems.any { it.drawnScenery } && (z < 0f && rockAt(w, x, z) || standsAt(w, paths, x, z))) continue
            places++
            if (carpet.open.first()(x, z)) grown++
        }
        assertTrue("$name grass at $grown of $places places of the ring", grown > places * 0.9f)
    }

    private fun standsAt(w: PaintedWorld, paths: List<WorldPath>, x: Float, z: Float) =
        w.worldItems.any { it.kind != WorldKind.MOUNTAIN && !it.kind.airborne && hypot(it.x - x, it.z - z) < it.core + 0.45f } ||
            paths.any { p -> (p.points.indices step 2).any { hypot(p.points[it] - x, p.points[it + 1] - z) < p.width / 2 + 0.45f } }

    /** Whether a painted triangle of a drawn mountain lies over (x, z), more than an ankle up. */
    private fun rockAt(w: PaintedWorld, x: Float, z: Float): Boolean {
        if (w.worldItems.none { it.drawnScenery && it.kind == WorldKind.MOUNTAIN }) return false
        for (b in w.batches) {
            if (b.layer == PaintLayer.RIDGES || b.layer == PaintLayer.SCULPTURE) continue
            val v = b.positions
            for (n in b.indices.indices step 3) {
                val i = b.indices[n] * 3; val j = b.indices[n + 1] * 3; val k = b.indices[n + 2] * 3
                val den = (v[j + 2] - v[k + 2]) * (v[i] - v[k]) + (v[k] - v[j]) * (v[i + 2] - v[k + 2])
                if (kotlin.math.abs(den) < 1e-9f) continue
                val p = ((v[j + 2] - v[k + 2]) * (x - v[k]) + (v[k] - v[j]) * (z - v[k + 2])) / den
                val q = ((v[k + 2] - v[i + 2]) * (x - v[k]) + (v[i] - v[k]) * (z - v[k + 2])) / den
                if (p >= 0f && q >= 0f && p + q <= 1f && p * v[i + 1] + q * v[j + 1] + (1f - p - q) * v[k + 1] in 0.05f..40f) return true
            }
        }
        return false
    }

    @Test
    fun theFeetStayVisible() {
        for (name in FIXTURES.filter { design(it).parts.isNotEmpty() }) for (ground in listOf(Ground.GRASS, Ground.SNOW, Ground.SAND, Ground.WATER)) {
            val form = FormEngine.build(on(name, ground), 7, PaintLimits.FORM)
            val foot = Footprint(listOfNotNull(form.sculpture?.mesh) + form.details.map { it.mesh })
            PaintedWorld.of(form, design(name).skin, 7).eachPlant { f, x, y, z ->
                if (hypot(x, z) < WorldLayout.RING_INNER && y > foot.distance(x, z) * Meadow.SIGHT + 0.03f) throw AssertionError("$name $ground ${f.name} hides the feet: $y m high, ${foot.distance(x, z)} m away")
            }
        }
    }

    @Test
    fun grassHasFlowersOfFiveKindsInDrifts() {
        // IW-64 Step 3: each world uses at most 2 cohesive flower species clustered in drifts rather than 5 rainbow species everywhere.
        val w = paint(on("beast", Ground.GRASS))
        val flowers = w.fields.filter { it.name in setOf("daisy", "spike", "cup", "star", "ear") }
        assertTrue("expected 1..2 flower species per world, got ${flowers.map { it.name }}", flowers.size in 1..2)
        for (f in flowers) {
            val at = f.items()
            val near = at.map { a -> at.filter { it !== a }.minOf { hypot(it.x - a.x, it.z - a.z) } }.sorted()[at.size / 2]
            assertTrue("${f.name}: ${at.size} copies, neighbours $near m apart", at.size >= 15 && near < 1.1f)
        }
    }

    @Test
    fun plantsShareThePatchesOfTheGround() {
        val w = paint(on("beast", Ground.GRASS))
        val light = checkNotNull(w.patches)
        fun mean(name: String) = w.fields.first { it.name == name }.items().map { light.sun(it.x, it.z) }.average()
        for (name in listOf("sward", "tuft", "tall")) assertTrue(name, mean("$name, sun") > mean("$name, shade") + 0.3)
        val s = light.tint(0f, 0f)
        assertTrue(s.all { it > 0f && it < 1.5f })
    }

    @Test
    fun theSameSeedPlantsTheSameMeadow() {
        val form = FormEngine.build(on("beast", Ground.GRASS), 7, PaintLimits.FORM)
        val skin = design("beast").skin
        val a = PaintedWorld.of(form, skin, 7); val b = PaintedWorld.of(form, skin, 7); val c = PaintedWorld.of(form, skin, 8)
        assertEquals(a.fields.map { it.name }, b.fields.map { it.name })
        for (i in a.fields.indices) assertTrue(a.fields[i].copies.contentEquals(b.fields[i].copies) && a.fields[i].batch.colors.contentEquals(b.fields[i].batch.colors))
        assertFalse(a.fields[0].copies.contentEquals(c.fields[0].copies))
    }

    @Test
    fun plantingCanBeCancelledAtAnyCheck() {
        val form = FormEngine.build(on("beast", Ground.GRASS), 7, PaintLimits.FORM)
        val skin = design("beast").skin
        var checks = 0
        PaintedWorld.of(form, skin, 7, cancel = { checks++; false })
        for (stop in listOf(checks / 2, checks - 40, checks - 3, checks)) {
            var seen = 0
            org.junit.Assert.assertThrows(java.util.concurrent.CancellationException::class.java) { PaintedWorld.of(form, skin, 7, cancel = { ++seen >= stop }) }
            assertEquals(stop, seen)
        }
    }

    @Test
    fun theFullestDesignKeepsEveryItemAndTheLimits() {
        val d = on("beast", Ground.GRASS)
        val worlds = listOf(
            listOf(WorldKind.PAGODA to 22, WorldKind.PLUM to 22, WorldKind.HOUSE to 22, WorldKind.REED to 90, WorldKind.CRANE to 22, WorldKind.LANTERN to 22, WorldKind.CLOUD to 22),
            WorldKind.entries.filter { !it.marine && it != WorldKind.OLD_TREE }.map { it to 22 },
            listOf(WorldKind.WILLOW to 99, WorldKind.PINE to 99, WorldKind.BAMBOO to 99, WorldKind.BUTTERFLY to 99),
        )
        for ((n, kinds) in worlds.withIndex()) for (ground in dry) {
            val place = listOf(Placement(WorldKind.MOUNTAIN, 1f, 0f, 4f))
            val full = FormDesign(d.name, d.story, d.kind, null, d.skin, d.parts, d.details, WorldPlan(d.world.mood, ground, d.world.ridge, d.world.light, kinds.map { Scatter(it.first, it.second) }, place, null))
            // The sculpture at its default size, which is larger than the app asks for.
            val form = FormEngine.build(full, 7)
            val start = cpuNanos()
            val w = PaintedWorld.of(form, d.skin, 7)
            val ms = (cpuNanos() - start) / 1_000_000
            checkWorld("crowd $n $ground", w)
            assertTrue("crowd $n took $ms ms", ms < 1500)
            assertEquals(form.world.items.count { WorldKit.moves(it.kind) }, w.movers.sumOf { it.items.size })
            for (item in form.world.items) if (!WorldKit.moves(item.kind)) assertTrue("${item.kind} is missing", w.batches.any { b ->
                b.layer != PaintLayer.RIDGES && b.layer != PaintLayer.SCULPTURE && (b.positions.indices step 3).any { hypot(b.positions[it] - item.x, b.positions[it + 2] - item.z) < item.reach }
            })
        }
    }

    @Test
    fun petalsFallBesideTheRingWhereTheTreeStands() {
        // IW-54/IW-61: petals fall under OLD_TREE, which only stands in uncomposed worlds; composed worlds use near framing.
        for (ground in Ground.entries) {
            val p = paint(parsed("""{"kind":"landscape","world":{"ground":"${ground.name.lowercase()}","scatter":[{"k":"pine","n":3}]}}""")).petals
            if (ground != Ground.GRASS && ground != Ground.SNOW) { assertNull("$ground", p); continue }
            assertNotNull("$ground", p)
            assertTrue(hypot(p!!.x, p.z) - hypot(p.width, p.depth) / 2 >= WorldLayout.RING_OUTER)
            assertTrue(p.y - p.height / 2 >= -0.01f && p.colors.isNotEmpty())
            assertNull("$ground composed omits OLD_TREE petals", paint(parsed("""{"world":{"ground":"${ground.name.lowercase()}","scatter":[{"k":"pine","n":3}]}}""")).petals)
        }
    }
}
