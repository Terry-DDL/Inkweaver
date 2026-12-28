package dev.inkweaver.app.paint

import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.strokes
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One light for each world (IW-88): the sun in the sky, the shadows on the ground and the lit sides of the ridges agree. */
class OneLightTest {
    private val seeds = (1L..40L).map { it * 7919L - 3L * (it % 2) }

    private fun each(check: (Long, Mood, PlacePlan) -> Unit) {
        for (seed in seeds) for (mood in Mood.values()) check(seed, mood, PlacePlan.of(seed, mood))
    }

    private fun turn(a: Float) = atan2(kotlin.math.sin(a), kotlin.math.cos(a))

    @Test
    fun theSunStandsAheadAndBesideTheBeingOppositeTheWeight() = each { seed, mood, plan ->
        val (x, y, z) = Triple(plan.lightDir[0], plan.lightDir[1], plan.lightDir[2])
        assertEquals("$seed $mood unit", 1f, sqrt(x * x + y * y + z * z), 1e-4f)
        assertTrue("$seed $mood above the ground", y > 0.1f)
        assertTrue("$seed $mood never behind the viewer", z < 0f)
        assertTrue("$seed $mood never behind the head", abs(plan.sunAzimuth) > 0.33f)
        assertTrue("$seed $mood opposite the weight", plan.sunAzimuth * plan.heavySide < 0f)
    }

    @Test
    fun theDiscAndTheCastShadowStandOnOppositeSides() = each { seed, mood, plan ->
        val disc = SkyCelestial.buildDisc(mood, SkyLight.SUN, MoodPalette.of(mood), inkOnly = false, dir = plan.lightDir)!!
        val c = disc.bounds.center
        val far = sqrt(c.x * c.x + c.y * c.y + c.z * c.z)
        assertEquals("$seed $mood disc x", plan.lightDir[0], c.x / far, 1e-3f)
        assertEquals("$seed $mood disc z", plan.lightDir[2], c.z / far, 1e-3f)

        val pine = WorldItem(WorldKind.PINE, 0f, 0f, 0f, 0f, 1f)
        val at = ContactShadows.of(Footprint(emptyList()), listOf(pine), Ground.GRASS, MoodPalette.of(mood), light = plan.lightDir).items!!.positions
        var x = 0f; var z = 0f
        for (i in at.indices step 3) { x += at[i]; z += at[i + 2] }
        val n = at.size / 3
        assertTrue("$seed $mood shadow away from the sun", x / n * plan.lightDir[0] + z / n * plan.lightDir[2] < -0.2f)
    }

    @Test
    fun lowLightCastsLongFixedShadowsWithoutStackingTheirOpacity() {
        val palette = MoodPalette.DUSK
        for ((seed, kind) in listOf(19L to WorldKind.WILLOW, 26L to WorldKind.HOUSE, 37L to WorldKind.PAGODA)) {
            val light = PlacePlan.of(seed, Mood.DUSK, SkyPanorama.DUSK).lightDir
            val (sx, sz) = Painter.shadowDir(light)
            val item = WorldItem(kind, 1f, 0f, -2f, 0f, 0.85f)
            fun shadow(items: List<WorldItem>) = ContactShadows.of(
                Footprint(emptyList()), items, Ground.GRASS, palette, light = light, longCast = true,
            ).items!!
            val single = shadow(listOf(item))
            val overlap = shadow(listOf(item, item))
            assertTrue(single.positions.contentEquals(overlap.positions))
            assertTrue(single.colors.contentEquals(overlap.colors))
            val cast = (0 until single.positions.size / 3).filter { single.colors[it * 4 + 3] > 0.1f }.maxOf {
                (single.positions[it * 3] - item.x) * sx + (single.positions[it * 3 + 2] - item.z) * sz
            }
            assertTrue("shadow of $kind reaches $cast m", cast > 2f * kind.height * item.scale)
        }
    }

    /**
     * The same ranges with the light on the other side. Where a mountain keeps its shape in both, the one that faces
     * the sun is the paler.
     */
    @Test
    fun theRidgesAreLitWhereTheSunStands() = each { seed, mood, plan ->
        val other = plan.copy(lightDir = floatArrayOf(-plan.lightDir[0], plan.lightDir[1], plan.lightDir[2]))
        val style = Ridge.values()[(seed % Ridge.values().size).toInt()]
        // A mountain keeps its heights to the bit, whatever radius it is drawn at, so its vertices are found by them.
        class Seen(val azimuth: Float, val bright: Float)
        fun vertices(p: PlacePlan) = HashMap<Float, Seen>().also { at ->
            for (b in Ridges.build(style, MoodPalette.of(mood), seed, place = p)) for (i in 0 until b.positions.size / 3) {
                val y = b.positions[i * 3 + 1]
                if (y > 1f) at[y] = Seen(atan2(b.positions[i * 3], -b.positions[i * 3 + 2]), b.colors[i * 4] + b.colors[i * 4 + 1] + b.colors[i * 4 + 2])
            }
        }
        val lit = vertices(plan)
        val unlit = vertices(other)
        var gain = 0.0
        for ((y, seen) in lit) {
            val without = unlit[y] ?: continue
            if (abs(turn(seen.azimuth - without.azimuth)) > 0.1f) continue
            if (abs(turn(seen.azimuth - plan.sunAzimuth)) < abs(turn(seen.azimuth - other.sunAzimuth))) gain += seen.bright - without.bright
        }
        assertTrue("$seed $mood $style $gain", gain > 0.0)
    }

    /** The first dune of a range: its two sides are told apart by where the second one starts again at the summit. */
    @Test
    fun theDunesAreLitOnTheSideOfTheSun() = each { seed, mood, plan ->
        val sheet = FarDunes.build(MoodPalette.of(mood, Setting.LAND, Ground.SAND), plan, seed, CancelCheck.NEVER).first()
        val p = sheet.positions
        val half = (3 until p.size / 3 step 3).first { i -> (0..2).all { p[i * 3 + it] == p[it] } }
        fun bright(from: Int) = (from until from + half).sumOf { i -> (0..2).sumOf { sheet.inkColors[i * 4 + it].toDouble() } }
        val summit = atan2(p[0], -p[2])
        val right = turn(plan.sunAzimuth - summit) >= 0f
        assertEquals("$seed $mood", right, bright(half) > bright(0))
    }

    /** The whole way: what a world carries to the sky and the shadows is its plan's one direction. */
    @Test
    fun aPaintedWorldCarriesItsPlansLight() {
        val drawing = FormEngine.inflate(strokes("beast"))!!
        for (seed in listOf(2L, 7L, 12L, 33L)) {
            val world = PaintedWorld.of(drawing, seed, setting = Setting.LAND)
            val sky = SkyPanorama.of(world.mood, world.light, world.setting, world.ground)
            val plan = PlacePlan.of(seed, world.mood, sky)
            assertTrue("$seed", plan.lightDir.contentEquals(world.sunDir))
            val at = world.subjectShadow!!.positions
            var x = 0f
            for (i in at.indices step 3) x += at[i]
            assertTrue("$seed subject shadow away from the sun", x / (at.size / 3) * plan.lightDir[0] < 0f)
        }
    }
}
