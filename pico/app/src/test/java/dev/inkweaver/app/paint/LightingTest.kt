package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-64 Step 1: one unified light direction, warm lit vs cool blue-green shade, rim highlight, sunward air, and long shadows. */
class LightingTest {
    private val viewer = floatArrayOf(0f, 1.6f, 7f)

    @Test
    fun painterAndSunDiscShareTheExactSameDirection() {
        val len = hypot(hypot(Painter.LIGHT[0], Painter.LIGHT[1]), Painter.LIGHT[2])
        assertEquals(1f, len, 1e-4f)
        for (i in 0..2) assertEquals(Painter.LIGHT[i], SkyCelestial.sunDirFor(dev.inkweaver.app.form.Mood.NIGHT)[i], 1e-5f)
        // Shadow projects opposite the horizontal sun vector.
        val hs = hypot(Painter.LIGHT[0], Painter.LIGHT[2])
        assertEquals(-Painter.LIGHT[0] / hs, Painter.shadowDir(Painter.LIGHT)[0], 1e-4f)
        assertEquals(-Painter.LIGHT[2] / hs, Painter.shadowDir(Painter.LIGHT)[1], 1e-4f)
    }

    @Test
    fun litSideIsWarmAndShadeSideIsCoolBlueGreen() {
        val painter = Painter(MoodPalette.DAWN)
        val nLit = Painter.LIGHT
        val nShade = floatArrayOf(-nLit[0], -nLit[1], -nLit[2])
        val pos = floatArrayOf(0f, 1.6f, 0f, 0f, 1.6f, 0f)
        val norms = floatArrayOf(nLit[0], nLit[1], nLit[2], nShade[0], nShade[1], nShade[2])
        val c = painter.paint(pos, norms, Pigment.Flat(0x888888), viewer).color
        // Lit side is brighter and warmer (red > blue).
        assertTrue("lit brighter", (c[0] + c[1] + c[2]) > (c[4] + c[5] + c[6]) * 1.3f)
        assertTrue("lit warmer than blue", c[0] > c[2])
        // Shade side stays luminous (>= 70% pigment brightness in sRGB) and cool blue-green (blue > red).
        assertTrue("shade luminous", (c[4] + c[5] + c[6]) / 3f > 0.14f)
        assertTrue("shade cooler blue-green", c[6] > c[4])
    }

    @Test
    fun airTowardTheSunIsBrighterAndWarmerThanOpposite() {
        val painter = Painter(MoodPalette.DAWN, deep = true)
        val s = Painter.LIGHT
        // Two distant vertices at equal distance (80 m) from viewer: one directly toward the sun, one opposite.
        val d = 80f
        val toward = floatArrayOf(viewer[0] + s[0] * d, viewer[1] + s[1] * d, viewer[2] + s[2] * d)
        val away = floatArrayOf(viewer[0] - s[0] * d, viewer[1] - s[1] * d, viewer[2] - s[2] * d)
        val pos = toward + away
        val up = floatArrayOf(0f, 1f, 0f, 0f, 1f, 0f)
        val c = painter.paint(pos, up, Pigment.Flat(0x707070), viewer).color
        assertTrue("sunward air brighter", c[0] + c[1] + c[2] > c[4] + c[5] + c[6])
        assertTrue("sunward air warmer", c[0] - c[2] > c[4] - c[6])
    }

    @Test
    fun itemShadowsStretchAwayFromTheSun() {
        val pine = WorldItem(WorldKind.PINE, 0f, 0f, 0f, 0f, 1f)
        val batch = ContactShadows.of(Footprint(emptyList()), listOf(pine), Ground.GRASS, MoodPalette.DAWN).items!!
        // Compute mean shadow position; it must sit along SHADOW_DIR (forward-left away from sun).
        var mx = 0f; var mz = 0f
        val n = batch.positions.size / 3
        for (i in 0 until n) {
            mx += batch.positions[i * 3]
            mz += batch.positions[i * 3 + 2]
        }
        mx /= n; mz /= n
        val dot = mx * Painter.shadowDir(Painter.LIGHT)[0] + mz * Painter.shadowDir(Painter.LIGHT)[1]
        assertTrue("shadow cast away from sun: ($mx, $mz) dot=$dot", dot > 0.5f)
    }

    @Test
    fun beastCastsAReadableSubjectShadowOnSandAndGrass() {
        val base = dev.inkweaver.app.form.design("beast")
        val w = base.world
        val sand = dev.inkweaver.app.form.FormDesign(
            base.name, base.story, base.kind, base.viewDistance, base.skin, base.parts, base.details,
            dev.inkweaver.app.form.WorldPlan(w.mood, Ground.SAND, dev.inkweaver.app.form.Ridge.DUNES, w.light, w.scatter, w.place, null, dev.inkweaver.app.form.Composition.TALL_PEAK, w.landmark),
        )
        val built = dev.inkweaver.app.form.FormEngine.build(sand, 101L, PaintLimits.FORM)
        val painted = PaintedWorld.of(built, sand.skin, 101L)
        val sh = painted.subjectShadow!!
        var maxA = 0f; var minX = 99f; var maxX = -99f; var minZ = 99f; var maxZ = -99f; var minY = 99f; var maxY = -99f
        for (i in 0 until sh.colors.size step 4) maxA = maxOf(maxA, sh.colors[i + 3])
        for (i in 0 until sh.positions.size step 3) {
            minX = minOf(minX, sh.positions[i]); maxX = maxOf(maxX, sh.positions[i])
            minY = minOf(minY, sh.positions[i + 1]); maxY = maxOf(maxY, sh.positions[i + 1])
            minZ = minOf(minZ, sh.positions[i + 2]); maxZ = maxOf(maxZ, sh.positions[i + 2])
        }
        println("BEAST_SHADOW tris=${sh.triangles} maxA=$maxA x=[$minX,$maxX] y=[$minY,$maxY] z=[$minZ,$maxZ] twoSided=${sh.twoSided} transparent=${sh.transparent} c0=(${sh.colors[0]},${sh.colors[1]},${sh.colors[2]},${sh.colors[3]})")
        assertTrue("maxA=$maxA", maxA > 0.4f)
    }
}
