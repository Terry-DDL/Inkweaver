package dev.inkweaver.app.form

import dev.inkweaver.app.TestSeed
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The face rules of IW-107, measured on the built skin and eyes of heads from a new seed at each run. */
class DearFaceTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val seed = System.getenv("FACE_SEED")?.toLong() ?: (TestSeed.value and 0xffffff)

    private fun read(text: String, stand: Boolean = true) =
        (DesignParser.parse(text, stand) as DesignResult.Success).design

    /** Share of the eyeball between 52 and 62 degrees from its pole that is bright: the white of an eye. */
    private fun white(built: BuiltForm): Float {
        var bright = 0; var all = 0
        for (g in built.details) for (e in g.eyeParts) {
            val p = g.mesh.positions; val c = g.mesh.colors
            for (i in e.ballRange) {
                val x = p[i * 3] - e.center.x; val y = p[i * 3 + 1] - e.center.y; val z = p[i * 3 + 2] - e.center.z
                val d = sqrt(x * x + y * y + z * z)
                val cos = (x * e.look.x + y * e.look.y + z * e.look.z) / d
                if (d > e.radius * 1.01f || cos > 0.62f || cos < 0.47f) continue
                all++
                val n = c.size / (p.size / 3)
                if (minOf(c[i * n], c[i * n + 1], c[i * n + 2]) > 0.45f) bright++
            }
        }
        assertTrue("seed=$seed: no eyeball measured", all > 0)
        return bright.toFloat() / all
    }

    /** How far the skin reaches forward (toward -x) below the eyes, on the middle plane. */
    private fun reach(built: BuiltForm, y: Float, from: Float): Float {
        val field = built.sculpture!!.field
        var x = from - 2f
        while (x < from && field.sample(x, y, 0f) > 0f) x += 0.005f
        return from - x
    }

    @Test
    fun animalHeadsHaveNoWhiteNoBrowsAMuzzleAndANeck() {
        println("DEARFACE checks seed=$seed")
        val rng = Random(seed)
        repeat(8) { n ->
            val text = madeUpHead(rng)
            val say = "seed=$seed head $n"
            val design = read(text)
            assertFalse(say, Face.person(design))
            val built = FormEngine.build(design, 7L)
            assertTrue("$say: white in the eye ${white(built)}", white(built) < 0.1f)

            val head = design.parts.filterIsInstance<Ball>().first()
            val eyes = design.details.filterIsInstance<Eye>()
            val browed = design.details.filterIsInstance<Line>().any { l ->
                l.points.size == 3 && l.points[1].y > eyes.maxOf { it.center.y } + eyes.maxOf { it.radius }
            }
            assertFalse("$say: a brow is left", browed)

            // The neck is half as wide as the head, measured in the skin halfway along it.
            val neck = design.parts.filterIsInstance<Limb>()[1]
            val last = neck.nodes.size - 4
            val x = (neck.nodes[0] + neck.nodes[last]) / 2; val y = (neck.nodes[1] + neck.nodes[last + 1]) / 2
            var z = 0f
            while (z < 2f && built.sculpture!!.field.sample(x, y, z) < 0f) z += 0.005f
            val r = (head.radii.x + head.radii.y + head.radii.z) / 3f
            assertTrue("$say: neck $z under a head of $r", z > 0.5f * r)

            // From the side a muzzle stands where the drawing alone had a round wall.
            if (design.parts.count { it is Ball } > 1 && design.parts.any(Face::isSoftMuzzle)) {
                val muzzle = design.parts.first(Face::isSoftMuzzle) as Ball
                // The same being without it: standing may have raised the head from where it was drawn.
                val bare = design.parts.filterNot(Face::isSoftMuzzle)
                val was = FormEngine.build(
                    FormDesign(design.name, design.story, design.kind, design.viewDistance, design.skin, bare, design.details,
                        design.world, design.nature, design.life, design.declaredLegs), 7L,
                )
                val more = reach(built, muzzle.center.y, head.center.x) - reach(was, muzzle.center.y, head.center.x)
                assertTrue("$say: muzzle stands out by $more", more > 0.02f)
            }
        }
    }

    /** The brows added over the eyes of [design]: each as its four nodes, x, y, z and thickness. */
    private fun brows(design: FormDesign): List<FloatArray> {
        val eyes = design.details.filterIsInstance<Eye>()
        val top = eyes.maxOf { it.center.y + it.radius }
        // A mane's locks start far behind the eyes; these heads face -x.
        val behind = eyes.maxOf { it.center.x + 5f * it.radius }
        return design.parts.filterIsInstance<Limb>()
            .filter { l -> Face.isOrnament(l) && l.nodes.size == 16 && (0 until 4).all { l.nodes[it * 4 + 1] > top && l.nodes[it * 4] < behind } }
            .map { it.nodes }
    }

    @Test
    fun aBrowIsHeavierForAProudBeingAndNeverDivesToTheNose() {
        val rng = Random(seed)
        repeat(8) { n ->
            val say = "seed=$seed head $n"
            val text = madeUpHead(rng)
            fun of(temper: String) = brows(read(text.replace("\"kind\":\"creature\",", "\"kind\":\"creature\",\"nature\":{\"temper\":\"$temper\"},")))
            val gentle = of("friendly")
            val proud = of("fierce")
            assertTrue("$say: brows ${gentle.size} and ${proud.size}", gentle.size == 2 && proud.size == 2)
            for (brow in gentle + proud) {
                // The end at the nose is the one nearer the middle plane: it stands no lower than the whole arch.
                val inner = if (abs(brow[2]) < abs(brow[14])) 0 else 12
                val arch = maxOf(brow[5], brow[9])
                assertTrue("$say: the brow dives to the nose", arch - brow[inner + 1] < 0.5f * (arch - minOf(brow[1], brow[13])) + 0.04f)
            }
            fun thick(list: List<FloatArray>) = list.maxOf { maxOf(it[7], it[11]) }
            assertTrue("$say: ${thick(gentle)} and ${thick(proud)}", thick(proud) > 1.3f * thick(gentle))
        }
    }

    @Test
    fun aThickStrokeDrawnAcrossAnEyeGoesRoundIt() {
        val rng = Random(seed)
        repeat(8) { n ->
            val say = "seed=$seed head $n"
            val text = madeUpHead(rng)
            val eye = read(text).details.filterIsInstance<Eye>().first()
            // An upright stroke just before the eye, as long as a few eyes are high.
            val x = eye.center.x - 1.5f * eye.radius
            val far = 4f * eye.radius
            val stroke = """{"k":"line","r":0.03,"color":"#c08020","p":[[$x,${eye.center.y + far},${eye.center.z}],[$x,${eye.center.y - far},${eye.center.z}]]}"""
            val design = read(text.replace("\"details\":[", "\"details\":[$stroke,"))
            val eyes = design.details.filterIsInstance<Eye>()
            val drawn = design.details.filterIsInstance<Line>().first { it.color == 0xc08020 }
            for (e in eyes) {
                // Seen from before the face, along every stretch of the stroke and not only at its points.
                val closest = drawn.points.zipWithNext().minOf { (p, q) ->
                    (0..100).minOf { i -> hypot(p.y + (q.y - p.y) * i / 100f - e.center.y, p.z + (q.z - p.z) * i / 100f - e.center.z) }
                }
                assertTrue("$say: the stroke passes $closest from an eye of ${e.radius}", closest > e.radius)
            }
        }
    }

    @Test
    fun aPersonKeepsTheWhiteOfTheEye() {
        val person = """{"name":"Made Up","kind":"creature","parts":[
            {"k":"limb","b":0.1,"p":[[0,1.1,0,0.3],[0,2.0,0,0.34]]},
            {"k":"ball","b":0.1,"c":[0,2.65,0],"s":[0.4,0.42,0.4]},
            {"k":"limb","b":0.1,"m":1,"p":[[0,1.15,0.17,0.16],[0,0.6,0.18,0.12],[0,0.1,0.19,0.11]]},
            {"k":"limb","b":0.1,"m":1,"p":[[0,1.9,0.3,0.12],[0,1.5,0.6,0.09],[0,1.1,0.7,0.08]]}],
            "details":[{"k":"eye","m":1,"c":[-0.37,2.7,0.14],"r":0.07,"d":[-1,0,0]}]}"""
        val design = read(person)
        assertTrue(Face.person(design))
        assertFalse(design.parts.any(Face::isSoftMuzzle))
        assertTrue(white(FormEngine.build(design, 7L)) > 0.4f)
    }
}
