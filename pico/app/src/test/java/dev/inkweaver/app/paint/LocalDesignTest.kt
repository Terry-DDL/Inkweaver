package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.LocalDesign
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-75: the being made on the device, from drawings of very different kinds. Every one builds into a world.
 */
class LocalDesignTest {

    private fun line(vararg p: Int): FloatArray {
        val out = ArrayList<Float>()
        for (i in 0 until p.size / 2 - 1) for (k in 0..12) {
            out += p[i * 2] + (p[i * 2 + 2] - p[i * 2]) * k / 12f
            out += p[i * 2 + 1] + (p[i * 2 + 3] - p[i * 2 + 1]) * k / 12f
        }
        if (p.size == 2) { out += p[0].toFloat(); out += p[1].toFloat() }
        return out.toFloatArray()
    }

    private fun ring(cx: Int, cy: Int, rx: Int, ry: Int = rx) = FloatArray(98) {
        val a = (it / 2) / 48f * 2 * PI.toFloat()
        if (it % 2 == 0) cx + rx * cos(a) else cy + ry * sin(a)
    }

    private fun wave(x0: Int, x1: Int, y: Int, amp: Int) = FloatArray(120) {
        val t = (it / 2) / 59f
        if (it % 2 == 0) x0 + (x1 - x0) * t else y + amp * sin(t * 4 * PI.toFloat())
    }

    private fun star(cx: Int, cy: Int, out: Int, inner: Int, points: Int): FloatArray {
        val p = IntArray((points * 2 + 1) * 2) {
            val i = it / 2
            val r = if (i % 2 == 0) out else inner
            val a = i * PI / points - PI / 2
            if (it % 2 == 0) (cx + r * cos(a)).toInt() else (cy + r * sin(a)).toInt()
        }
        return line(*p)
    }

    private val scribble = Random(5).let { r -> List(40) { line(*IntArray(10) { if (it % 2 == 0) r.nextInt(20, 980) else r.nextInt(20, 500) }) } }

    internal val drawings: List<Pair<String, List<FloatArray>>> = listOf(
        "round" to listOf(ring(500, 260, 190), ring(440, 210, 18), ring(560, 210, 18), line(440, 330, 500, 360, 560, 330)),
        "beast" to listOf(
            ring(470, 250, 200, 100), ring(720, 170, 80), ring(745, 155, 12), line(330, 320, 310, 480), line(410, 345, 400, 480),
            line(540, 345, 555, 480), line(620, 315, 650, 480), line(275, 230, 170, 120),
        ),
        "star" to listOf(star(500, 260, 220, 80, 6)),
        "long" to listOf(wave(80, 920, 260, 60)),
        "small" to listOf(ring(500, 260, 55), ring(485, 250, 6), ring(515, 250, 6), line(500, 315, 500, 360)),
        "house" to listOf(line(350, 250, 650, 250, 650, 450, 350, 450, 350, 250), line(330, 250, 500, 110, 670, 250), line(470, 450, 470, 360, 530, 360, 530, 450)),
        "crown" to listOf(line(250, 400, 250, 150, 380, 300, 500, 120, 620, 300, 750, 150, 750, 400, 250, 400)),
        "loops" to listOf(ring(330, 260, 110), ring(560, 260, 110), ring(760, 260, 70), line(330, 370, 330, 470)),
        "spokes" to List(9) { val a = it * 2 * PI / 9; line(500, 260, (500 + 220 * cos(a)).toInt(), (260 + 220 * sin(a)).toInt()) },
        "bird" to listOf(ring(500, 220, 130, 90), ring(660, 130, 55), line(460, 310, 450, 440), line(540, 310, 550, 440), line(375, 210, 260, 150)),
        "apart" to listOf(ring(500, 180, 110), ring(500, 400, 60), line(700, 120, 820, 200)),
        "dot" to listOf(line(500, 260)),
        "scribble" to scribble,
    )

    @Test
    fun everyDrawingBecomesABeingThatBuilds() {
        drawings.toList().parallelStream().forEach { (name, strokes) ->
            val made = LocalDesign.of(strokes, name.hashCode().toLong() and 0xffffff)
            assertNotNull(name, made)
            val d = made!!.design
            val m = made.measure
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val world = PaintedWorld.of(built, d.skin, 7L)
            val body = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
            assertTrue("$name has no body", body.sumOf { it.triangles } > 0)
            assertTrue("$name has no world", world.triangles > body.sumOf { it.triangles } * 2)
            checkWorld(name, world)
            val life = d.effectiveLife()
            println(
                "LOCAL $name name=${d.name} stature=${life.stature} paper=${"%.2f".format(m.paper)} long=${"%.2f".format(m.long)} " +
                    "sharp=${"%.2f".format(m.sharp)} round=${"%.2f".format(m.round)} legs=${m.legs} eyes=${m.eyes} parts=${d.parts.size} tris=${world.triangles}",
            )
        }
    }

    @Test
    fun eyesOnlyWhereTheDrawingHasThem() {
        fun eyes(name: String) = LocalDesign.of(drawings.first { it.first == name }.second, 3L)!!.design.details.count { it is Eye }
        assertEquals(2, eyes("round"))
        assertEquals(1, eyes("beast"))
        assertEquals(0, eyes("star"))
        assertEquals(0, eyes("long"))
    }

    @Test
    fun theLinesDecideSizeAndCharacter() {
        fun of(name: String) = LocalDesign.of(drawings.first { it.first == name }.second, 3L)!!
        assertTrue(of("small").design.effectiveLife().stature!! < of("round").design.effectiveLife().stature!!)
        assertTrue(of("star").measure.sharp > of("round").measure.sharp + 0.3f)
        assertTrue(of("long").measure.sharp < 0.3f)
        assertTrue(of("long").measure.long > 0.5f)
        assertTrue(of("star").design.effectiveLife().effectiveTemper().fear > of("round").design.effectiveLife().effectiveTemper().fear)
        assertEquals(4, of("beast").measure.legs)
        val front = (PI / 2).toFloat()
        for (name in listOf("round", "star", "crown")) assertEquals(name, front, dev.inkweaver.app.form.BodyFront.angle(of(name).design), 0.01f)
        assertTrue("a side view keeps its profile", kotlin.math.abs(dev.inkweaver.app.form.BodyFront.angle(of("beast").design) - front) > 1f)
        for ((name, _) in drawings) assertTrue(name, of(name).design.name.length <= 12)
    }

    @Test
    fun tenInARowAndNothingAtAll() {
        assertNull(LocalDesign.of(emptyList(), 1L))
        assertNull(LocalDesign.of(listOf(FloatArray(0), floatArrayOf(Float.NaN, 2f)), 1L))
        val r = Random(11)
        repeat(10) {
            val strokes = List(1 + r.nextInt(6)) { line(*IntArray(2 * (1 + r.nextInt(5))) { i -> r.nextInt(if (i % 2 == 0) 1000 else 520) }) }
            val made = LocalDesign.of(strokes, it.toLong())!!
            assertTrue(FormEngine.build(made.design, 1L, PaintLimits.FORM).sculpture != null)
        }
    }

    /** Law 1: multi-segment gapped outlines fill into one soft body; single lines stay slim, never sausages. */
    @Test
    fun gappedOutlineFillsAndKeepsLimbsSlim() {
        val rng = Random(16601)
        repeat(8) { trial ->
            val segs = 4 + rng.nextInt(7) // 4..10 segments around an oval with small hand gaps
            val rx = 140 + rng.nextInt(90)
            val ry = 70 + rng.nextInt(60)
            val strokes = ArrayList<FloatArray>()
            val gapFrac = 0.06f + rng.nextFloat() * 0.08f
            for (k in 0 until segs) {
                val a0 = (k + gapFrac * 0.5f) / segs * 2f * PI.toFloat()
                val a1 = (k + 1f - gapFrac * 0.5f) / segs * 2f * PI.toFloat()
                strokes += FloatArray(20) { i ->
                    val t = (i / 2) / 9f
                    val a = a0 + (a1 - a0) * t
                    if (i % 2 == 0) 500f + rx * cos(a) else 240f + ry * sin(a)
                }
            }
            val legCount = 2 + rng.nextInt(5)
            for (k in 0 until legCount) {
                val lx = 500 - rx * 7 / 10 + (rx * 14 / 10) * k / maxOf(1, legCount - 1)
                strokes += line(lx, 240 + ry - 8, lx + rng.nextInt(-18, 19), 240 + ry + 130)
            }
            strokes += line(500 - rx, 230, 500 - rx - 110, 170)
            val made = LocalDesign.of(strokes, 100L + trial)!!
            val d = made.design
            val balls = d.parts.filterIsInstance<Ball>()
            val limbs = d.parts.filterIsInstance<Limb>()
            assertTrue("trial $trial should fill interior (balls=${balls.size})", balls.size >= 3)
            val maxLimbR = limbs.flatMap { l -> (3 until l.nodes.size step 4).map { l.nodes[it] } }.maxOrNull() ?: 0f
            assertTrue("trial $trial appendages must stay slim (maxLimbR=$maxLimbR)", maxLimbR <= 0.13f)
            assertTrue("trial $trial keeps drawn ink lines", d.drawnLines.isNotEmpty())
        }
    }

    /** Law 2: eyes only for small round marks in upper/head regions; none on angular cutouts or lower marks. */
    @Test
    fun eyesFollowStrictHeadAndShapeRules() {
        // Polygonal outline with square interior cutout and lower circles -> 0 eyes.
        val boxyWithCutout = listOf(
            line(300, 220, 700, 220, 700, 440, 300, 440, 300, 220),
            line(280, 220, 500, 100, 720, 220),
            line(360, 280, 420, 280, 420, 340, 360, 340, 360, 280),
            line(560, 280, 620, 280, 620, 340, 560, 340, 560, 280),
        )
        assertEquals("angular cutouts must not become eyes", 0, LocalDesign.of(boxyWithCutout, 11L)!!.design.details.count { it is Eye })

        // Rounded body with two lower circles (below mid-height) -> 0 eyes.
        val lowCircles = listOf(
            ring(500, 260, 210, 120),
            ring(390, 340, 22),
            ring(610, 340, 22),
        )
        assertEquals("lower marks must not become eyes", 0, LocalDesign.of(lowCircles, 12L)!!.design.details.count { it is Eye })

        // Smooth body with a clean upper symmetric pair -> 2 eyes of equal radius, seated on surface.
        val rng = Random(16602)
        repeat(6) { trial ->
            val r = 150 + rng.nextInt(50)
            val dx = 35 + rng.nextInt(25)
            val eR = 11 + rng.nextInt(6)
            val strokes = listOf(
                ring(500, 260, r, (r * 0.9f).toInt()),
                ring(500 - dx, 260 - r / 3, eR),
                ring(500 + dx, 260 - r / 3, eR + 2),
            )
            val d = LocalDesign.of(strokes, 200L + trial)!!.design
            val eyes = d.details.filterIsInstance<Eye>()
            assertEquals("trial $trial should have 2 eyes", 2, eyes.size)
            assertTrue("trial $trial pair must share size", abs(eyes[0].radius - eyes[1].radius) < 0.005f)
            val field = FormEngine.build(d, 7L, PaintLimits.FORM).sculpture!!.field
            for (e in eyes) {
                val v = field.sample(e.center.x, e.center.y, e.center.z)
                assertTrue("trial $trial eye must not be buried (sdf=$v)", v > -e.radius * 0.55f)
                assertTrue("trial $trial eye must sit on surface (sdf=$v)", v < e.radius * 1.1f)
            }
        }
    }

    /** Law 3: friendly, light mineral colours spread across sequential seeds, never one dark brick red. */
    @Test
    fun paletteIsLightFriendlyAndSeedVaried() {
        val base = listOf(ring(500, 260, 160))
        val tints = (1..24).map { i ->
            val stem = i.toString().padStart(2, '0')
            LocalDesign.of(base, stem.hashCode().toLong() and 0xFFFFFFL)!!.design.skin.tint
        }
        assertTrue("sequential seeds must vary across >= 5 pigments (got ${tints.toSet().size})", tints.toSet().size >= 5)
        for (c in tints) {
            val r = ((c shr 16) and 0xFF) / 255f
            val g = ((c shr 8) and 0xFF) / 255f
            val b = (c and 0xFF) / 255f
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            assertTrue("pigment #${c.toString(16)} must stay light and friendly (lum=$lum)", lum >= 0.45f)
            assertTrue("pigment #${c.toString(16)} must not be dark brick red", !(r > 0.70f && g < 0.40f && b < 0.30f))
        }
    }

    /** Law 4: random crossing scribbles become connected ribbon figures with no loose balls and no eyes. */
    @Test
    fun scribblesBecomeConnectedRibbons() {
        repeat(6) { trial ->
            val rng = Random(16640 + trial)
            val strokes = List(16 + rng.nextInt(12)) {
                line(*IntArray(10) { i -> if (i % 2 == 0) rng.nextInt(80, 920) else rng.nextInt(60, 460) })
            }
            val d = LocalDesign.of(strokes, 300L + trial)!!.design
            assertEquals("scribble $trial must have no balls", 0, d.parts.count { it is Ball })
            assertEquals("scribble $trial must have no eyes", 0, d.details.count { it is Eye })
            assertTrue("scribble $trial must have ribbon limbs", d.parts.count { it is Limb } >= 4)
            assertNotNull("scribble $trial builds", FormEngine.build(d, 7L, PaintLimits.FORM).sculpture)
        }
    }
}
