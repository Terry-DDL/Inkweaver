package dev.inkweaver.app.form

import kotlin.math.abs
import kotlin.math.hypot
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

/** A head that nobody drew, on a body with 0 to 6 legs: any size, temper, eye colour, neck or none, crooked. */
internal fun madeUpHead(rng: Random): String {
    fun f(a: Float, b: Float) = a + rng.nextFloat() * (b - a)
    fun pick(vararg s: String) = s[rng.nextInt(s.size)]
    fun j() = f(-0.03f, 0.03f)
    val colour = pick("#d48a3a", "#6b7f8c", "#8c5a44", "#d9c9a5", "#5f8a5a", "#a9637f")
    val legs = intArrayOf(0, 2, 4, 4, 6)[rng.nextInt(5)]
    val r = f(0.42f, 0.68f)
    val rx = r * f(0.85f, 1.1f); val ry = r * f(0.82f, 1.05f); val rz = r * f(0.85f, 1.1f)
    val y = if (legs == 0) 0.5f else f(1.1f, 1.6f)
    val neck = f(0.1f, 0.9f)
    val hx = -1.0f - r * 0.6f; val hy = y + neck + r * 0.3f
    val parts = ArrayList<String>()
    fun limb(vararg n: Float, extra: String = "") =
        """{"k":"limb","b":0.14,$extra"p":[${n.toList().chunked(4).joinToString(",") { it.joinToString(",", "[", "]") }}]}"""
    parts += limb(-0.9f, y, 0f, 0.45f, 0f, y + j(), 0f, 0.5f, 0.9f, y, 0f, 0.42f)
    parts += limb(-0.8f, y + 0.1f, 0f, 0.14f, hx + r * 0.2f, hy - r * 0.4f, 0f, 0.13f)
    parts += """{"k":"ball","b":0.14,"c":[$hx,$hy,0],"s":[$rx,$ry,$rz]}"""
    val ears = f(0.6f, 1.5f); val spread = f(0.45f, 0.75f)
    for (side in floatArrayOf(-1f, 1f)) {
        parts += limb(hx, hy + ry * 0.6f, side * rz * spread, r * 0.28f, hx + j(), hy + ry * ears + j(), side * rz * (spread + 0.2f), r * 0.07f)
    }
    for (k in 0 until legs) {
        val x = if (legs == 2) 0f else -0.75f + 1.5f * (k / 2) / ((legs - 1) / 2).toFloat()
        val z = if (k % 2 == 0) 0.3f else -0.3f
        parts += limb(x, y, z, 0.18f, x + j(), y * 0.5f, z, 0.13f, x - 0.08f, 0.1f, z, 0.12f)
    }
    if (rng.nextInt(3) == 0) {
        parts += """{"k":"ball","b":0.12,"c":[${hx - rx * 0.85f},${hy - ry * 0.3f},0],"s":[${r * 0.42f},${r * 0.3f},${r * 0.36f}]}"""
    }
    val eyeR = f(0.06f, 0.11f); val eyeY = hy + ry * f(0.02f, 0.3f); val eyeZ = rz * f(0.28f, 0.45f)
    val eye = pick("#2f7f63", "#b98a35", "#2b5f8c", "#1b1714")
    val details = ArrayList<String>()
    for (side in floatArrayOf(-1f, 1f)) {
        details += """{"k":"eye","c":[${hx - rx * 0.85f + j()},${eyeY + j()},${side * eyeZ}],"r":$eyeR,"d":[-1,0,${side * 0.2f}],"color":"$eye"}"""
        details += """{"k":"line","r":0.02,"p":[[${hx - rx * 0.9f},${eyeY + eyeR * 2.1f},${side * eyeZ * 0.5f}],[${hx - rx * 0.92f},${eyeY + eyeR * 2.5f},${side * eyeZ}],[${hx - rx * 0.86f},${eyeY + eyeR * 2.1f},${side * eyeZ * 1.5f}]]}"""
        details += """{"k":"line","r":0.014,"p":[[${hx - rx * 0.9f},${hy - ry * 0.3f},${side * rz * 0.3f}],[${hx - rx * 0.8f},${hy - ry * 0.35f},${side * rz * 1.6f}]]}"""
    }
    val temper = pick("calm", "friendly", "shy", "fierce")
    return """{"name":"Made Up","kind":"creature","temper":"$temper","skin":{"pattern":"plain","tint":"$colour"},""" +
        """"parts":[${parts.joinToString(",")}],"details":[${details.joinToString(",")}]}"""
}
