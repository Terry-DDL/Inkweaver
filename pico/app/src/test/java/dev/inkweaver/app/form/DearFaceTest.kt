package dev.inkweaver.app.form

import dev.inkweaver.app.paint.madeUpHead
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The face rules of IW-107, measured on the built skin and eyes of heads from a new seed at each run. */
class DearFaceTest {
    private val seed = System.getenv("FACE_SEED")?.toLong() ?: (System.nanoTime() and 0xffffff)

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
