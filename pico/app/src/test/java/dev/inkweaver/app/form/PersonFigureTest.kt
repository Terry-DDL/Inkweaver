package dev.inkweaver.app.form

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Made-up stick people from random seeds (IW-170), measured on the clay a person would see. */
class PersonFigureTest {
    private fun person(seed: Int): String {
        val r = Random(seed)
        fun f(a: Float, b: Float) = a + r.nextFloat() * (b - a)
        val hip = f(0.8f, 1.5f); val neck = hip + f(0.6f, 1.1f)
        val hx = f(0.22f, 0.45f); val hy = hx * f(0.85f, 1.35f)
        val head = neck + hy * f(0.7f, 1.1f)
        val arm = f(0.6f, 1.0f); val legOut = f(0.25f, 0.55f)
        fun armOf(s: Int): String {
            val rise = f(-0.5f, 0f) // level or hanging, so that no arm lies beside the neck
            return """{"k":"limb","color":"#286899","p":[[${s * 0.2f},${neck - 0.15f},0,0.12],[${s * 0.2f + s * arm / 2},${neck - 0.15f + rise / 2},0,0.09],[${s * (0.2f + arm)},${neck - 0.15f + rise},0,0.06]]}"""
        }
        fun legOf(s: Int) = """{"k":"limb","color":"#262434","p":[[${s * 0.12f},$hip,0,0.15],[${s * legOut},0.12,0,0.08]]}"""
        val face = """{"k":"ball","color":"#cf8a61","c":[0,${head - hy * 0.5f},${hx * 0.35f}],"s":[${hx * 0.7f},${hy * 0.5f},${hx * 0.6f}]}"""
        val hair = """{"k":"ball","color":"#262434","c":[0,${head + hy * 0.2f},${-hx * 0.3f}],"s":[${hx * 1.08f},${hy * 0.9f},${hx * 0.9f}]}"""
        val parts = listOfNotNull(
            """{"k":"ball","color":"#cf8a61","c":[0,$head,0],"s":[$hx,$hy,${hx * 0.92f}]}""",
            face.takeIf { r.nextBoolean() }, hair.takeIf { r.nextBoolean() },
            """{"k":"limb","color":"#cf8a61","p":[[0,$neck,0,0.14],[0,${head - hy * 0.5f},0,0.15]]}""",
            """{"k":"limb","color":"#286899","p":[[0,$hip,0,0.2],[0,${neck - 0.1f},0,0.28]]}""",
            armOf(-1), armOf(1), legOf(-1), legOf(1),
        )
        fun eye(s: Int) = """{"k":"eye","color":"#262434","c":[${s * hx * 0.4f},${head + hy * 0.05f},${hx * 0.85f}],"r":${f(0.04f, 0.08f)},"d":[0,0,1]}"""
        val strand = """{"k":"line","color":"#262434","p":[[${-hx * 0.3f},${head + hy * 0.6f},${hx * 0.8f}],[${hx * 0.2f},${head - hy * 0.2f},${hx * 0.95f}]],"r":0.03}"""
        val mouth = """{"k":"line","color":"#b94335","p":[[${-hx * 0.4f},${head - hy * 0.4f},${hx * 0.85f}],[0,${head - hy * 0.5f},${hx * 0.9f}],[${hx * 0.4f},${head - hy * 0.4f},${hx * 0.85f}]],"r":0.015}"""
        return """{"name":"n","story":"s","kind":"creature","legs":2,"skin":{"tint":"#286899","accent":"#d29d3f"},"parts":[${parts.joinToString(",")}],"details":[${eye(-1)},${eye(1)},$strand,$mouth]}"""
    }

    private fun parsed(json: String) = (DesignParser.parse(json) as DesignResult.Success).design

    @Test
    fun madeUpPeopleGetARoundHeadOnAShortNeck() {
        val start = System.getenv("PERSON_SEED")?.toInt() ?: Random.nextInt(1_000_000)
        for (seed in start until start + 60) {
            val say = "seed $seed"
            val d = parsed(person(seed))
            val eyes = d.details.filterIsInstance<Eye>()
            assertEquals("$say: eyes", 2, eyes.size)
            assertEquals("$say: eyes alike", eyes[0].radius, eyes[1].radius, 1e-4f)
            val lines = d.details.filterIsInstance<Line>()
            assertTrue("$say: a line crosses the face", lines.all { it.tag == "mouth" })

            val p = FormEngine.build(d, 1L).sculpture!!.mesh.positions
            val low = (1 until p.size step 3).minOf { p[it] }
            val top = (1 until p.size step 3).maxOf { p[it] }
            val tall = top - low
            /** Half width of the middle of the figure in a thin level slice. */
            fun half(y: Float) = (p.indices step 3).filter { abs(p[it + 1] - y) < 0.02f && hypot(p[it], p[it + 2]) < tall / 6.5f }
                .maxOfOrNull { abs(p[it]) } ?: 0f
            val slices = (0..80).map { top - tall * 0.5f * it / 80f }
            val widest = slices.takeWhile { it > top - 0.2f * tall }.maxBy { half(it) }
            val under = slices.filter { it < widest && it > top - 0.36f * tall }
            val least = under.minOf { half(it) }
            // Where the head ends: the highest slice about as thin as the neck gets.
            val neck = under.first { half(it) <= 1.1f * least }
            assertTrue("$say: no neck, $least under a head of ${half(widest)}", least < 0.85f * half(widest))
            val share = (top - neck) / tall
            assertTrue("$say: the head is $share of the height", share in 0.19f..0.32f)
        }
    }

    @Test
    fun aHeadHeldByItsNeckStaysUnderItsAntenna() {
        val d = parsed(
            """{"name":"n","story":"s","kind":"object","parts":[
            {"k":"box","c":[0,1.5,0],"s":[0.6,0.4,0.3],"tx":0.1},
            {"k":"box","c":[0,2.65,0],"s":[0.6,0.35,0.3],"tx":0.1},
            {"k":"limb","p":[[0,1.8,0,0.1],[0,2.4,0,0.1]]},
            {"k":"box","c":[0,1.6,0.2],"s":[0.3,0.12,0.1]},
            {"k":"box","c":[-0.3,0.6,0],"s":[0.15,0.6,0.2]}],"details":[]}""",
        )
        val p = FormEngine.build(d, 1L).sculpture!!.mesh.positions
        val top = (1 until p.size step 3).maxOf { p[it] }
        assertTrue("the head dropped to $top", top > 2.9f)
    }

    @Test
    fun aFaceWithoutEyeballsLooksOut() {
        val mask = """{"name":"n","story":"s","kind":"object","parts":[{"k":"ball","c":[0,1.5,0],"s":[1.3,1.0,0.5]}],"details":[
            {"k":"line","p":[[-0.6,1.7,0.45],[-0.4,1.8,0.48],[-0.2,1.7,0.5]],"r":0.03},
            {"k":"line","p":[[0.2,1.7,0.5],[0.4,1.8,0.48],[0.6,1.7,0.45]],"r":0.03},
            {"k":"line","p":[[-0.4,1.1,0.45],[0,0.95,0.5],[0.4,1.1,0.45]],"r":0.03}]}"""
        assertEquals((Math.PI / 2).toFloat(), BodyFront.angle(parsed(mask)), 1e-4f)
    }
}
