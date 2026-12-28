package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.SetPieces
import dev.inkweaver.app.form.Composition
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.WorldPlan
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-53: ground that rises away from a level middle, with everything standing on it. */
class LandTest {

    @Test
    fun everyGroundMeshOfASummitHasSomethingToUpload() {
        // The device refuses a mesh without triangles and the app ends.
        val random = kotlin.random.Random(TestSeed.value)
        repeat(8) {
            val data = LandData.of(Land(null, Land.RIM_AHEAD, seed = random.nextLong(), summit = true))
            for ((n, mesh) in (listOf(data.disc) + data.rings + data.near).withIndex()) {
                assertTrue("mesh $n is empty", mesh.model.triangleIndices.isNotEmpty())
            }
        }
    }
    private val names = listOf("design-beast", "design-carp", "design-bird", "design-wreck")

    private fun design(name: String): FormDesign =
        (DesignParser.parse(File("src/test/resources/form/$name.json").readText()) as DesignResult.Success).design

    private fun FormDesign.withSpace(way: Composition): FormDesign = FormDesign(
        name, story, kind, viewDistance, skin, parts, details,
        world.let { w -> WorldPlan(w.mood, w.ground, w.ridge, w.light, w.scatter, w.place, w.setting, way, w.landmark) },
        nature, life, declaredLegs, others, atX, atZ,
    )

    @Test
    fun theMiddleIsLevelAndTheEdgeHasNoStep() {
        for (way in Composition.entries) for (sea in listOf(false, true)) {
            val land = Land(way, Land.LEVEL, sea, 7L)
            var high = 0f
            var x = -70f
            while (x <= 70f) {
                var z = -70f
                while (z <= 70f) {
                    val h = land.height(x, z)
                    val r = hypot(x, z)
                    if (r <= Land.LEVEL || r >= Land.END) assertEquals(0f, h, 0f)
                    assertTrue("$way $h at $x, $z", abs(h) <= Land.LIMIT)
                    // Long lines: no cliff anywhere.
                    assertTrue("$way step at $x, $z", abs(land.height(x + 0.25f, z) - h) < 0.3f && abs(land.height(x, z + 0.25f) - h) < 0.3f)
                    high = maxOf(high, abs(h))
                    z += 0.7f
                }
                x += 0.7f
            }
            assertTrue("$way rises only $high", high > 1.5f)
            for (i in 0 until 90) {
                val a = i * 0.07f
                assertTrue(abs(land.height(cos(a) * (Land.LEVEL + 0.2f), sin(a) * (Land.LEVEL + 0.2f))) < 0.02f)
            }
        }
    }

    @Test
    fun itemsStandOnTheGroundAndNothingFloats() {
        for (name in names) for (way in Composition.entries) {
            val layout = WorldLayout.of(design(name).withSpace(way), 7L)
            val dry = layout.setting == Setting.UNDERWATER || layout.ground == Ground.GRASS || layout.ground == Ground.SAND || layout.ground == Ground.SNOW
            assertEquals("$name $way", !dry && !layout.land.summit, layout.land.flat)
            // What answers a touch beside the person is held at hand height on purpose.
            for (item in layout.items) if (!item.kind.airborne && item.nearAnswer == null) {
                // A building on a slope stands on its terrace; SmallRepairsTest checks that its plinth reaches the ground.
                val ground = if (item.kind in WorldLayout.TERRACED) WorldLayout.around(item, layout.land).max() else layout.land.height(item.x, item.z)
                // What lies on a low table, as the guqin does, is held by the table.
                val held = item.kind == WorldKind.GUQIN && layout.items.any {
                    it.kind == WorldKind.LOW_TABLE && hypot(it.x - item.x, it.z - item.z) < 0.05f && item.y <= it.y + SetPieces.TABLE * it.scale + 0.01f
                }
                assertTrue("$name $way ${item.kind} floats at ${item.x}, ${item.z}", held || item.y <= ground + 0.01f)
            }
        }
    }

    @Test
    fun plantsStandOnTheGround() {
        for (name in names) for (way in Composition.entries) {
            val design = design(name).withSpace(way)
            val world = PaintedWorld.of(FormEngine.build(design, 7, PaintLimits.FORM), design.skin, 7)
            var hills = 0
            for (field in world.fields) for (i in field.copies.indices step PaintedField.STRIDE) {
                val h = world.land.height(field.copies[i], field.copies[i + 2])
                assertEquals("$name $way ${field.name}", h, field.copies[i + 1], 0.001f)
                if (h != 0f) hills++
            }
            if (!world.land.flat) assertTrue("$name $way: nothing was sown on the hills", hills > 0)
            assertTrue("$name $way: ${world.triangles}", world.triangles <= 350_000)
        }
    }

    @Test
    fun theGroundMeshFollowsTheLandAndAgreesAtTheEdge() {
        val land = Land(Composition.DEEP_VALLEY, Land.LEVEL, false, 7L)
        for (mesh in listOf(WorldSkyGround.buildGroundDisc(land = land)) + WorldSkyGround.buildBloomRings(land)) {
            for (p in mesh.model.positions) {
                val lift = p.y - land.height(p.x, p.z)
                assertTrue("${p.x}, ${p.y}, ${p.z}", lift in -0.021f..-0.014f)
            }
        }
    }
}
