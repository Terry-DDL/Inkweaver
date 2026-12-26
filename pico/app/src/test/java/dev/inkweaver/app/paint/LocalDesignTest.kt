package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.FormLimits
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.LocalDesign
import dev.inkweaver.app.form.WorldPlan
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.Inflater as ZipInflater
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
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

    /** Law 5 (IW-177): rows of letters stay hollow open strokes, unbridged, facing front, with no eyes. */
    @Test
    fun lettersStayHollowUnbridgedAndFaceFront() {
        val front = (PI / 2).toFloat()
        repeat(6) { trial ->
            val rng = Random(17710 + trial)
            val h = 150 + rng.nextInt(70)
            val w = (h * 0.58f).toInt()
            val gap = (h * 0.34f).toInt()
            val y0 = 160 + rng.nextInt(40)
            val x0 = 150
            // Three baseline-aligned glyphs: open L, closed O, stemmed P (wobbled each seed).
            fun j() = rng.nextInt(-5, 6)
            val lStroke = line(x0 + j(), y0 + j(), x0 + j(), y0 + h + j(), x0 + w + j(), y0 + h + j())
            val ox = x0 + w + gap
            val oStroke = ring(ox + w / 2, y0 + h / 2, w / 2, h / 2)
            val px = ox + w + gap
            val pStroke = line(px + j(), y0 + h + j(), px + j(), y0 + j(), px + w + j(), y0 + j(), px + w + j(), y0 + h / 2 + j(), px + j(), y0 + h / 2 + j())
            val strokes = listOf(lStroke, oStroke, pStroke)
            val cols = intArrayOf(0xc83e2b, 0x2a669c, 0x2f7d57)
            val d = LocalDesign.of(strokes, 400L + trial, colors = cols)!!.design
            assertEquals("trial $trial letters must not be filled with balls", 0, d.parts.count { it is Ball })
            assertEquals("trial $trial letters must have no eyes", 0, d.details.count { it is Eye })
            assertEquals("trial $trial letters must face front", front, dev.inkweaver.app.form.BodyFront.angle(d), 0.01f)
            assertTrue("trial $trial letters must stay separate (3 islands)", solidIslands(d.parts) >= 3)
            assertNotNull("trial $trial letters build", FormEngine.build(d, 7L, PaintLimits.FORM).sculpture)
        }
    }

    /** Law 6 (IW-177): clearly separated shapes stay separate without connecting tubes or bars. */
    @Test
    fun separateThingsStaySeparateWithoutTubes() {
        val front = (PI / 2).toFloat()
        repeat(6) { trial ->
            val rng = Random(17720 + trial)
            val r1 = 80 + rng.nextInt(35)
            val r2 = 55 + rng.nextInt(35)
            // Mountain/house on bottom-left + sun far away on top-right.
            val left = line(120, 440, 220, 250 + rng.nextInt(-25, 25), 360, 440, 120, 440)
            val right = ring(680 + rng.nextInt(-30, 30), 150 + rng.nextInt(-20, 20), r2)
            val ray = line(770, 140, 825, 115)
            val cols = intArrayOf(0x2f7d57, 0xd4962a, 0xd4962a)
            val d = LocalDesign.of(listOf(left, right, ray), 500L + trial, colors = cols)!!.design
            assertTrue("trial $trial separate shapes must remain >= 2 islands", solidIslands(d.parts) >= 2)
            assertEquals("trial $trial multi-object scene faces front", front, dev.inkweaver.app.form.BodyFront.angle(d), 0.01f)
            assertNotNull("trial $trial builds", FormEngine.build(d, 7L, PaintLimits.FORM).sculpture)
            // Also verify two side-by-side filled drawings with eyes on one stay separate.
            val a = ring(220, 260, r1, (r1 * 0.85f).toInt())
            val eye1 = ring(195, 235, 10)
            val eye2 = ring(245, 235, 10)
            val b = ring(720, 260, r2, r2)
            val d2 = LocalDesign.of(listOf(a, eye1, eye2, b), 600L + trial)!!.design
            assertTrue("trial $trial two side-by-side drawings stay >= 2 islands", solidIslands(d2.parts) >= 2)
            assertNotNull("trial $trial pair builds", FormEngine.build(d2, 7L, PaintLimits.FORM).sculpture)
            // Also verify a line plus a separate standalone single-point dot stays 2 islands (dot is not dropped).
            val seg = line(120, 390 + rng.nextInt(-30, 30), 480, 220 + rng.nextInt(-30, 30))
            val dot = floatArrayOf(710f + rng.nextInt(-30, 30), 130f + rng.nextInt(-25, 25))
            val d3 = LocalDesign.of(listOf(seg, dot), 650L + trial, colors = intArrayOf(0x2a669c, 0xc83e2b))!!.design
            assertTrue("trial $trial line + standalone dot must stay >= 2 islands", solidIslands(d3.parts) >= 2)
            assertNotNull("trial $trial line + dot builds", FormEngine.build(d3, 7L, PaintLimits.FORM).sculpture)
        }
    }

    /** Law 5b (IW-177): hand-tremor jitter on curved/stemmed letters never causes a glyph to be filled. */
    @Test
    fun jitteredLettersStayHollowAndSeparate() {
        fun jitter(src: FloatArray, rng: Random, amp: Float): FloatArray =
            FloatArray(src.size) { i -> src[i] + (rng.nextFloat() * 2f - 1f) * amp }
        val front = (PI / 2).toFloat()
        repeat(8) { trial ->
            val rng = Random(27850 + trial)
            val h = 180 + rng.nextInt(40)
            val w = (h * 0.56f).toInt()
            val gap = (h * 0.35f).toInt()
            val y0 = 170
            val x0 = 140
            // Dense vertex strokes with 3.5 px hand jitter (mimics real traced strokes).
            fun denseLine(vararg pts: Int): FloatArray {
                val out = ArrayList<Float>()
                for (i in 0 until pts.size / 2 - 1) for (k in 0..24) {
                    out += pts[i * 2] + (pts[i * 2 + 2] - pts[i * 2]) * k / 24f
                    out += pts[i * 2 + 1] + (pts[i * 2 + 3] - pts[i * 2 + 1]) * k / 24f
                }
                return jitter(out.toFloatArray(), rng, 3.5f)
            }
            val lStroke = denseLine(x0, y0, x0, y0 + h, x0 + w, y0 + h)
            val ox = x0 + w + gap
            val oStroke = jitter(ring(ox + w / 2, y0 + h / 2, w / 2, h / 2), rng, 3.5f)
            val px = ox + w + gap
            val pStroke = denseLine(px, y0 + h, px, y0, px + w, y0, px + w, y0 + h / 2, px, y0 + h / 2)
            val d = LocalDesign.of(listOf(lStroke, oStroke, pStroke), 800L + trial)!!.design
            assertEquals("trial $trial jittered letters must not be filled", 0, d.parts.count { it is Ball })
            assertEquals("trial $trial jittered letters must have no eyes", 0, d.details.count { it is Eye })
            assertEquals("trial $trial jittered letters must face front", front, dev.inkweaver.app.form.BodyFront.angle(d), 0.01f)
            assertTrue("trial $trial jittered letters stay >= 3 islands", solidIslands(d.parts) >= 3)
        }
    }

    /** Law 7 (IW-177): broken, hatched, scribble-filled, tiny, oversized, single-stroke, spiral, zigzag scrawls build fast and clean. */
    @Test
    fun disturbedHandScrawlsBuildFastAndClean() {
        val rng = Random(17730)
        val cases = ArrayList<Pair<String, List<FloatArray>>>()
        // Broken outline with 4 legs chopped into ~80 short strokes.
        val bodyPts = ring(500, 240, 170, 90)
        val broken = ArrayList<FloatArray>()
        for (i in 0 until bodyPts.size - 4 step 4) {
            broken += floatArrayOf(bodyPts[i], bodyPts[i + 1], bodyPts[i + 2], bodyPts[i + 3], bodyPts[i + 4], bodyPts[i + 5])
        }
        for (lx in intArrayOf(380, 440, 560, 620)) {
            broken += line(lx, 325, lx, 385)
            broken += line(lx, 392, lx, 460)
        }
        cases += "broken" to broken
        // Tiny in corner (32 px).
        cases += "tiny" to listOf(ring(26, 26, 14), line(26, 40, 26, 52))
        // Oversized over edge (negative and >1500 coords).
        cases += "oversize" to listOf(ring(400, 300, 950, 720), line(-300, 900, 1600, -250))
        // Few points (1, 2, 3 points).
        cases += "few1" to listOf(floatArrayOf(300f, 200f))
        cases += "few3" to listOf(floatArrayOf(200f, 350f, 450f, 120f, 700f, 350f))
        // Dense scribble fill.
        val fill = ArrayList<FloatArray>()
        fill += ring(500, 260, 180, 130)
        repeat(4) { p ->
            val pts = ArrayList<Float>()
            for (r in 0..12) {
                val y = 140f + r * 20f
                val xA = if (r % 2 == 0) 320f else 680f
                val xB = if (r % 2 == 0) 680f else 320f
                pts += xA + rng.nextInt(-10, 11); pts += y + p * 3f
                pts += xB + rng.nextInt(-10, 11); pts += y + p * 3f
            }
            fill += pts.toFloatArray()
        }
        cases += "scribble_fill" to fill
        // Spiral & stacked zigzags.
        cases += "spiral" to listOf(FloatArray(160) { k ->
            val t = (k / 2) / 79f
            val a = t * 7f * PI.toFloat()
            val r = 10f + t * 180f
            if (k % 2 == 0) 500f + r * cos(a) else 260f + r * sin(a)
        })
        cases += "zigzags" to listOf(
            line(120, 180, 240, 110, 360, 180, 480, 110, 600, 180, 720, 110),
            line(120, 360, 240, 290, 360, 360, 480, 290, 600, 360, 720, 290),
        )

        val palette = intArrayOf(0x1b1714, 0xc83e2b, 0x2a669c, 0x2f7d57, 0xd4962a)
        for ((idx, pair) in cases.withIndex()) {
            val (name, strokes) = pair
            val cols = IntArray(strokes.size) { palette[(it + idx) % palette.size] }
            val t0 = System.nanoTime()
            val made = LocalDesign.of(strokes, 700L + idx, colors = cols)
            assertNotNull("$name must succeed", made)
            val built = FormEngine.build(made!!.design, 7L, PaintLimits.FORM)
            val ms = (System.nanoTime() - t0) / 1_000_000L
            assertNotNull("$name must build sculpture", built.sculpture)
            assertTrue("$name must have finite mesh", built.sculpture!!.mesh.positions.all { it.isFinite() })
            assertTrue("$name took ${ms}ms (limit 1500ms)", ms < 1500L)
        }
    }

    /** IW-185: thin legs that only meet at the body stay separate and never fuse into one interior lump. */
    @Test
    fun thinLegsStaySeparateAndUnfilled() {
        val legCounts = intArrayOf(2, 4, 4, 6, 8, 10, 12, 4, 6, 8, 4, 6)
        for (trial in legCounts.indices) {
            val rng = Random(18501 + trial * 97)
            val legs = legCounts[trial]
            val rx = 150 + rng.nextInt(70)
            val ry = 70 + rng.nextInt(45)
            val cx = 500
            val cy = 220
            val strokes = ArrayList<FloatArray>()
            // Body outline with a small hand gap on one side.
            val segs = 4 + rng.nextInt(3)
            for (k in 0 until segs) {
                val a0 = (k + 0.04f) / segs * 2f * PI.toFloat()
                val a1 = (k + 0.96f) / segs * 2f * PI.toFloat()
                strokes += FloatArray(24) { i ->
                    val a = a0 + (a1 - a0) * (i / 2) / 11f
                    if (i % 2 == 0) cx + rx * cos(a) else cy + ry * sin(a)
                }
            }
            // Add wide claws/ears/appendages to create extra boundary runs competing for limb budget.
            strokes += line(cx - rx, cy - 10, cx - rx - 130, cy - 80, cx - rx - 170, cy - 30, cx - rx - 120, cy + 10, cx - rx - 130, cy - 80)
            strokes += line(cx + rx, cy - 10, cx + rx + 130, cy - 80, cx + rx + 170, cy - 30, cx + rx + 120, cy + 10, cx + rx + 130, cy - 80)
            strokes += line(cx - 35, cy - ry, cx - 50, cy - ry - 65, cx - 15, cy - ry - 5)
            strokes += line(cx + 35, cy - ry, cx + 50, cy - ry - 65, cx + 15, cy - ry - 5)

            // Hanging thin legs under the body (evenly spaced under the belly, with slight bend/splay).
            val legLen = 155 + rng.nextInt(45)
            val span = (rx * 1.45f).toInt()
            val legXs = FloatArray(legs)
            val footYs = FloatArray(legs)
            for (k in 0 until legs) {
                val u = if (legs == 1) 0f else -1f + 2f * k / (legs - 1f)
                val xTop = cx + u * span * 0.5f
                val xMid = xTop + u * (14 + rng.nextInt(14))
                val xFoot = xMid + rng.nextInt(-8, 9)
                val yTop = cy + ry - 4f
                val yFoot = yTop + legLen + rng.nextInt(-10, 11)
                strokes += line(xTop.toInt(), yTop.toInt(), xMid.toInt(), ((yTop + yFoot) * 0.5f).toInt(), xFoot.toInt(), yFoot.toInt())
                legXs[k] = (xMid + xFoot) * 0.5f
                footYs[k] = yFoot
            }

            // Compute exact SheetTransform matching LocalDesign so we measure on the real built field.
            var rawMinX = Float.MAX_VALUE; var rawMaxX = -Float.MAX_VALUE
            var rawMinY = Float.MAX_VALUE; var rawMaxY = -Float.MAX_VALUE
            for (s in strokes) for (k in s.indices step 2) {
                if (s[k] < rawMinX) rawMinX = s[k]; if (s[k] > rawMaxX) rawMaxX = s[k]
                if (s[k + 1] < rawMinY) rawMinY = s[k + 1]; if (s[k + 1] > rawMaxY) rawMaxY = s[k + 1]
            }
            val scale = kotlin.math.min(4.4f / kotlin.math.max(rawMaxX - rawMinX, 40f), 3.6f / kotlin.math.max(rawMaxY - rawMinY, 40f))
            val midSheetX = (rawMinX + rawMaxX) * 0.5f
            fun wx(sx: Float) = (sx - midSheetX) * scale
            fun wy(sy: Float) = (rawMaxY - sy) * scale

            val made = LocalDesign.of(strokes, 1850L + trial)
            assertNotNull("trial $trial must build LocalDesign", made)
            val d = made!!.design
            val sc = FormEngine.build(d, 7L, PaintLimits.FORM).sculpture
            assertNotNull("trial $trial must build sculpture", sc)
            val field = sc!!.field
            // Align Y shift introduced by SoundBody.setDown.
            val meshMaxY = (1 until sc.mesh.positions.size step 3).maxOf { sc.mesh.positions[it] }
            val dy = meshMaxY - wy(rawMinY)

            // 1. Body interior must be filled clay.
            assertTrue("trial $trial ($legs legs) body interior must be filled", field.sample(wx(cx.toFloat()), wy(cy.toFloat()) + dy, 0f) < 0f)

            // 2. Every drawn leg must exist as solid clay in its lower half.
            val probeY = wy(cy + ry + legLen * 0.65f) + dy
            for (k in 0 until legs) {
                val lx = wx(legXs[k])
                val bestSdf = (-4..4).minOf { zi ->
                    (-2..2).minOf { xi -> field.sample(lx + xi * 0.06f, probeY, zi * 0.08f) }
                }
                assertTrue("trial $trial ($legs legs) leg $k missing at x=${"%.2f".format(lx)} y=${"%.2f".format(probeY)} (sdf=$bestSdf)", bestSdf < 0.02f)
            }

            // 3. Space between adjacent legs must stay open air whenever legs are spaced at least 0.30 world units apart.
            for (k in 0 until legs - 1) {
                val xA = wx(legXs[k]); val xB = wx(legXs[k + 1])
                if (xB - xA < 0.32f) continue
                val gapX = (xA + xB) * 0.5f
                val gapSdf = (-2..2).minOf { zi -> field.sample(gapX, probeY, zi * 0.08f) }
                assertTrue("trial $trial ($legs legs) space between legs $k and ${k + 1} filled into lump (sdf=$gapSdf)", gapSdf > 0f)
            }
        }
    }

    /** IW-185: every drawn stroke longer than a tenth of the drawing is seen in the built sculpture (48 real + 50 random). */
    @Test
    fun everyLongDrawnStrokeIsSeenInFigure() {
        val limits = FormLimits(
            sculptureTriangles = PaintLimits.FORM.sculptureTriangles,
            detailTriangles = PaintLimits.FORM.detailTriangles,
            sculptureStep = PaintLimits.FORM.sculptureStep,
            fieldCells = PaintLimits.FORM.fieldCells,
            fieldSamples = PaintLimits.FORM.fieldSamples,
            worldItems = 0,
        )
        fun subjectOnly(d: FormDesign): FormDesign {
            val w = d.world
            return FormDesign(
                d.name, d.story, d.kind, d.viewDistance, d.skin, d.parts, d.details,
                WorldPlan(w.mood, w.ground, w.ridge, w.light, emptyList(), emptyList(), w.setting),
                d.nature, d.life, declaredLegs = d.declaredLegs, others = d.others, drawnLines = d.drawnLines,
            )
        }
        fun verifyDrawing(label: String, strokes: List<FloatArray>, seed: Long, colors: IntArray? = null): List<String> {
            val failures = ArrayList<String>()
            val made = LocalDesign.of(strokes, seed, colors = colors)
            if (made == null) return listOf("$label: LocalDesign returned null")
            val sc = FormEngine.build(subjectOnly(made.design), 7L, limits).sculpture
                ?: return listOf("$label: sculpture null")
            val field = sc.field
            val pos = sc.mesh.positions
            var rawMinX = Float.MAX_VALUE; var rawMaxX = -Float.MAX_VALUE
            var rawMinY = Float.MAX_VALUE; var rawMaxY = -Float.MAX_VALUE
            for (s in strokes) for (k in s.indices step 2) {
                if (s[k] < rawMinX) rawMinX = s[k]; if (s[k] > rawMaxX) rawMaxX = s[k]
                if (s[k + 1] < rawMinY) rawMinY = s[k + 1]; if (s[k + 1] > rawMaxY) rawMaxY = s[k + 1]
            }
            val scale = min(4.4f / max(rawMaxX - rawMinX, 40f), 3.6f / max(rawMaxY - rawMinY, 40f))
            val midX = (rawMinX + rawMaxX) * 0.5f
            fun wx(sx: Float) = (sx - midX) * scale
            fun wy(sy: Float) = (rawMaxY - sy) * scale
            val drawW = (rawMaxX - rawMinX) * scale
            val drawH = (rawMaxY - rawMinY) * scale
            val tenth = max(drawW, drawH) * 0.10f
            val meshMaxY = (1 until pos.size step 3).maxOf { pos[it] }
            val meshMinY = (1 until pos.size step 3).minOf { pos[it] }
            // Top alignment catches bottom slices (like bellyLine chopping legs/branch); bottom alignment catches top shifts.
            val topShift = meshMaxY - wy(rawMinY)
            val botShift = meshMinY - wy(rawMaxY)
            val shiftY = if (abs(topShift - botShift) < 0.35f) (topShift + botShift) * 0.5f else topShift

            for ((si, s) in strokes.withIndex()) {
                if (s.size < 4) continue
                val segLens = FloatArray(s.size / 2 - 1) { k ->
                    hypot((s[(k + 1) * 2] - s[k * 2]) * scale, (s[(k + 1) * 2 + 1] - s[k * 2 + 1]) * scale)
                }
                val len = segLens.sum()
                if (len <= tenth) continue
                val samples = 9
                var hits = 0
                for (m in 0 until samples) {
                    val target = len * (m + 0.5f) / samples
                    var cur = 0f
                    var px = wx(s[0]); var py = wy(s[1])
                    for (k in segLens.indices) {
                        if (cur + segLens[k] >= target || k == segLens.lastIndex) {
                            val u = if (segLens[k] > 1e-5f) ((target - cur) / segLens[k]).coerceIn(0f, 1f) else 0f
                            px = wx(s[k * 2] + (s[(k + 1) * 2] - s[k * 2]) * u)
                            py = wy(s[k * 2 + 1] + (s[(k + 1) * 2 + 1] - s[k * 2 + 1]) * u)
                            break
                        }
                        cur += segLens[k]
                    }
                    var bestSdf = Float.MAX_VALUE
                    for (kz in -4..4) {
                        val v = field.sample(px, py + shiftY, kz * 0.08f)
                        if (v < bestSdf) bestSdf = v
                    }
                    if (bestSdf < 0.16f) hits++
                }
                if (hits < 5) {
                    failures += "$label stroke#$si (len=${"%.2f".format(len)} > tenth=${"%.2f".format(tenth)}, seen=$hits/$samples)"
                }
            }
            return failures
        }

        // 1. All 48 real drawings in rough/ and rough2/.
        val resourceDir = listOf(File("src/test/resources"), File("pico/app/src/test/resources")).first { it.isDirectory }
        val realFiles = listOf("rough", "rough2").flatMap { dir ->
            File(resourceDir, dir).listFiles { f -> f.isFile && f.name.endsWith(".png") }!!.sortedBy { it.name }
                .map { "$dir/${it.nameWithoutExtension}" to it }
        }
        assertEquals("expected 48 real drawings", 48, realFiles.size)
        val realFailures = realFiles.parallelStream().flatMap { (label, file) ->
            val (w, h, argb) = decodePng(file)
            val (strokes, colors) = traceDrawingPixels(w, h, argb)
            val hasColor = colors.any { c ->
                val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
                max(r, max(g, b)) - min(r, min(g, b)) > 45
            }
            val seed = file.nameWithoutExtension.hashCode().toLong() and 0xFFFFFFL
            verifyDrawing(label, strokes, seed, if (hasColor) colors else null).stream()
        }.toList()
        assertTrue("48 real drawings missed strokes:\n${realFailures.joinToString("\n")}", realFailures.isEmpty())

        // 2. 50 random drawings across 10 varied structural families (different seed each).
        val randomCases = (0 until 50).map { trial ->
            val rng = Random(185200 + trial * 131)
            val strokes = ArrayList<FloatArray>()
            when (trial % 10) {
                0 -> { // Creature on short legs over a long horizontal/tilted perch + optional twig (generalizes rough2/20).
                    val cx = 480 + rng.nextInt(-60, 61); val cy = 220 + rng.nextInt(-30, 31)
                    val rx = 70 + rng.nextInt(55); val ry = 50 + rng.nextInt(35)
                    strokes += ring(cx, cy, rx, ry)
                    val perchY = cy + ry + 35 + rng.nextInt(45)
                    val tilt = rng.nextInt(-30, 31)
                    strokes += line(cx - 260 - rng.nextInt(80), perchY - tilt, cx + 260 + rng.nextInt(80), perchY + tilt)
                    val nLegs = 2 + rng.nextInt(3)
                    for (k in 0 until nLegs) {
                        val lx = cx - rx / 2 + rx * k / max(1, nLegs - 1)
                        strokes += line(lx, cy + ry - 5, lx + rng.nextInt(-10, 11), perchY)
                    }
                    if (rng.nextBoolean()) strokes += line(cx - rx - 50, perchY, cx - rx - 105, perchY - 70)
                    if (rng.nextBoolean()) strokes += line(cx + rx - 5, cy - 5, cx + rx + 70, cy + rng.nextInt(-25, 25))
                }
                1 -> { // Multi-legged creature with antennae/wings/tail.
                    val cx = 500; val cy = 210; val rx = 110 + rng.nextInt(90); val ry = 55 + rng.nextInt(40)
                    strokes += ring(cx, cy, rx, ry)
                    val nLegs = 2 + rng.nextInt(7)
                    for (k in 0 until nLegs) {
                        val lx = cx - rx * 7 / 10 + (rx * 14 / 10) * k / max(1, nLegs - 1)
                        strokes += line(lx, cy + ry - 5, lx + rng.nextInt(-20, 21), cy + ry + 110 + rng.nextInt(60))
                    }
                    strokes += line(cx - rx, cy, cx - rx - 110, cy - 60 + rng.nextInt(80))
                    strokes += line(cx + rx, cy - 10, cx + rx + 90, cy - 70)
                }
                2 -> { // Gapped multi-segment body + radiating strokes.
                    val cx = 500; val cy = 250; val rx = 120 + rng.nextInt(60); val ry = 80 + rng.nextInt(50)
                    val segs = 4 + rng.nextInt(4)
                    for (k in 0 until segs) {
                        val a0 = (k + 0.06f) / segs * 2f * PI.toFloat()
                        val a1 = (k + 0.94f) / segs * 2f * PI.toFloat()
                        strokes += FloatArray(20) { i ->
                            val a = a0 + (a1 - a0) * (i / 2) / 9f
                            if (i % 2 == 0) cx + rx * cos(a) else cy + ry * sin(a)
                        }
                    }
                    repeat(3 + rng.nextInt(4)) {
                        val a = rng.nextFloat() * 2f * PI.toFloat()
                        strokes += line(
                            (cx + rx * cos(a)).toInt(), (cy + ry * sin(a)).toInt(),
                            (cx + (rx + 120) * cos(a)).toInt(), (cy + (ry + 120) * sin(a)).toInt(),
                        )
                    }
                }
                3 -> { // Open-line stick figure / tree / branching structure.
                    val bx = 480 + rng.nextInt(-40, 41)
                    strokes += line(bx, 440, bx + rng.nextInt(-25, 26), 140)
                    repeat(4 + rng.nextInt(5)) { k ->
                        val sy = 160 + k * 40
                        val dir = if (k % 2 == 0) -1 else 1
                        strokes += line(bx, sy, bx + dir * (100 + rng.nextInt(110)), sy - 50 + rng.nextInt(80))
                    }
                }
                4 -> { // Multi-object separated scene (2..3 shapes + lines).
                    strokes += ring(230, 260 + rng.nextInt(-40, 41), 80 + rng.nextInt(35))
                    strokes += line(520, 410, 640, 210, 770, 410, 520, 410)
                    strokes += line(140, 430, 420, 430 + rng.nextInt(-25, 26))
                    strokes += line(680, 120, 840, 160 + rng.nextInt(-30, 31))
                }
                5 -> { // Upright letter-like glyphs + underline bar.
                    val h = 150 + rng.nextInt(50); val w = 85; val y0 = 150
                    strokes += line(180, y0, 180, y0 + h, 180 + w, y0 + h)
                    strokes += ring(360, y0 + h / 2, w / 2, h / 2)
                    strokes += line(470, y0 + h, 470, y0, 470 + w, y0 + h, 470 + w, y0)
                    strokes += line(160, y0 + h + 55, 580, y0 + h + 55)
                }
                6 -> { // Long waving body with fins/whiskers.
                    strokes += wave(120, 860, 260, 45 + rng.nextInt(40))
                    strokes += line(240, 250, 170, 140)
                    strokes += line(480, 260, 520, 390)
                    strokes += line(720, 250, 810, 150)
                }
                7 -> { // Crossing scribble with 8..14 long strokes.
                    val n = 8 + rng.nextInt(7)
                    repeat(n) {
                        strokes += line(
                            rng.nextInt(100, 900), rng.nextInt(80, 440),
                            rng.nextInt(100, 900), rng.nextInt(80, 440),
                            rng.nextInt(100, 900), rng.nextInt(80, 440),
                        )
                    }
                }
                8 -> { // Two filled wheels/islands joined by straight 2-point chords.
                    val r1 = 65 + rng.nextInt(30); val r2 = 65 + rng.nextInt(30)
                    strokes += ring(260, 330, r1)
                    strokes += ring(700, 330, r2)
                    strokes += floatArrayOf(260f, 330f, 700f, 330f) // pure 2-point chord!
                    strokes += floatArrayOf(260f, 330f, 470f, 170f)
                    strokes += floatArrayOf(470f, 170f, 700f, 330f)
                    strokes += line(430, 165, 520, 150)
                }
                else -> { // Angular house/boat with tall mast/chimney/base.
                    val x0 = 260 + rng.nextInt(-30, 31); val x1 = 680 + rng.nextInt(-30, 31)
                    strokes += line(x0, 360, x1, 360, x1 - 40, 440, x0 + 40, 440, x0, 360)
                    strokes += line((x0 + x1) / 2, 360, (x0 + x1) / 2, 110)
                    strokes += line((x0 + x1) / 2, 120, x1 - 20, 310, (x0 + x1) / 2, 310)
                    strokes += line(x0 - 110, 455, x1 + 110, 455)
                }
            }
            "rand#$trial(fam=${trial % 10})" to strokes
        }
        val randFailures = randomCases.parallelStream().flatMap { (label, strokes) ->
            verifyDrawing(label, strokes, 185900L + label.hashCode()).stream()
        }.toList()
        assertTrue("50 random drawings missed strokes:\n${randFailures.joinToString("\n")}", randFailures.isEmpty())
    }

    /** Pure-JVM 8-bit non-interlaced PNG decoder (grayscale / RGB / GA / RGBA) without javax.imageio. */
    private fun decodePng(file: File): Triple<Int, Int, IntArray> {
        val bytes = file.readBytes()
        val buf = ByteBuffer.wrap(bytes)
        buf.position(8) // skip 8-byte PNG signature
        var w = 0; var h = 0; var colorType = 0
        val idat = ByteArrayOutputStream()
        while (buf.remaining() >= 12) {
            val len = buf.int
            val type = String(bytes, buf.position(), 4, Charsets.US_ASCII)
            buf.position(buf.position() + 4)
            when (type) {
                "IHDR" -> {
                    w = buf.int; h = buf.int
                    buf.get() // bitDepth (8)
                    colorType = buf.get().toInt() and 0xFF
                    buf.position(buf.position() + len - 10)
                }
                "IDAT" -> {
                    idat.write(bytes, buf.position(), len)
                    buf.position(buf.position() + len)
                }
                else -> buf.position(buf.position() + len)
            }
            buf.int // CRC
            if (type == "IEND") break
        }
        val bpp = when (colorType) { 0 -> 1; 2 -> 3; 4 -> 2; 6 -> 4; else -> error("unsupported PNG colorType=$colorType") }
        val stride = w * bpp
        val raw = ByteArray(h * (1 + stride))
        val inf = ZipInflater()
        inf.setInput(idat.toByteArray())
        var off = 0
        while (!inf.finished() && off < raw.size) {
            val n = inf.inflate(raw, off, raw.size - off)
            if (n <= 0) break
            off += n
        }
        inf.end()
        val prev = ByteArray(stride)
        val cur = ByteArray(stride)
        val argb = IntArray(w * h)
        fun paeth(a: Int, b: Int, c: Int): Int {
            val p = a + b - c
            val pa = abs(p - a); val pb = abs(p - b); val pc = abs(p - c)
            return when { pa <= pb && pa <= pc -> a; pb <= pc -> b; else -> c }
        }
        for (y in 0 until h) {
            val rowOff = y * (1 + stride)
            val filter = raw[rowOff].toInt() and 0xFF
            for (i in 0 until stride) {
                val x = raw[rowOff + 1 + i].toInt() and 0xFF
                val a = if (i >= bpp) cur[i - bpp].toInt() and 0xFF else 0
                val b = prev[i].toInt() and 0xFF
                val c = if (i >= bpp) prev[i - bpp].toInt() and 0xFF else 0
                cur[i] = when (filter) {
                    0 -> x
                    1 -> x + a
                    2 -> x + b
                    3 -> x + ((a + b) ushr 1)
                    4 -> x + paeth(a, b, c)
                    else -> x
                }.toByte()
            }
            for (x in 0 until w) {
                val p = x * bpp
                argb[y * w + x] = when (colorType) {
                    0 -> { val v = cur[p].toInt() and 0xFF; (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
                    2 -> (0xFF shl 24) or ((cur[p].toInt() and 0xFF) shl 16) or ((cur[p + 1].toInt() and 0xFF) shl 8) or (cur[p + 2].toInt() and 0xFF)
                    4 -> { val v = cur[p].toInt() and 0xFF; val a = cur[p + 1].toInt() and 0xFF; (a shl 24) or (v shl 16) or (v shl 8) or v }
                    else -> ((cur[p + 3].toInt() and 0xFF) shl 24) or ((cur[p].toInt() and 0xFF) shl 16) or ((cur[p + 1].toInt() and 0xFF) shl 8) or (cur[p + 2].toInt() and 0xFF)
                }
            }
            System.arraycopy(cur, 0, prev, 0, stride)
        }
        return Triple(w, h, argb)
    }

    /** Traces dark ink lines from decoded ARGB pixels into polylines, matching Jury.tracePngStrokes. */
    private fun traceDrawingPixels(imgW: Int, imgH: Int, pixels: IntArray): Pair<List<FloatArray>, IntArray> {
        val maxSide = 180
        val scale = max(1f, max(imgW, imgH).toFloat() / maxSide)
        val gw = max(4, ceil(imgW / scale).toInt())
        val gh = max(4, ceil(imgH / scale).toInt())
        val minLum = FloatArray(gw * gh) { 255f }
        val darkRgb = IntArray(gw * gh) { 0x1b1714 }
        for (py in 0 until imgH) {
            val gy = min(gh - 1, (py / scale).toInt())
            for (px in 0 until imgW) {
                val gx = min(gw - 1, (px / scale).toInt())
                val argb = pixels[py * imgW + px]
                val a = (argb ushr 24) and 0xFF
                val r = ((argb shr 16) and 0xFF) * a / 255f + 255f * (255 - a) / 255f
                val g = ((argb shr 8) and 0xFF) * a / 255f + 255f * (255 - a) / 255f
                val b = (argb and 0xFF) * a / 255f + 255f * (255 - a) / 255f
                val lum = 0.299f * r + 0.587f * g + 0.114f * b
                val cell = gy * gw + gx
                if (lum < minLum[cell]) {
                    minLum[cell] = lum
                    darkRgb[cell] = (r.roundToInt().coerceIn(0, 255) shl 16) or
                        (g.roundToInt().coerceIn(0, 255) shl 8) or b.roundToInt().coerceIn(0, 255)
                }
            }
        }
        var thresh = 200f
        var mask = BooleanArray(gw * gh) { minLum[it] < thresh }
        if (mask.count { it } < 12) {
            thresh = 235f
            mask = BooleanArray(gw * gh) { minLum[it] < thresh }
        }
        if (mask.none { it }) return emptyList<FloatArray>() to IntArray(0)
        val drop = BooleanArray(gw * gh)
        for (iter in 0 until 28) {
            var changed = false
            for (step in 0..1) {
                drop.fill(false)
                for (y in 1 until gh - 1) for (x in 1 until gw - 1) {
                    val c = y * gw + x
                    if (!mask[c]) continue
                    val p2 = if (mask[(y - 1) * gw + x]) 1 else 0
                    val p3 = if (mask[(y - 1) * gw + x + 1]) 1 else 0
                    val p4 = if (mask[y * gw + x + 1]) 1 else 0
                    val p5 = if (mask[(y + 1) * gw + x + 1]) 1 else 0
                    val p6 = if (mask[(y + 1) * gw + x]) 1 else 0
                    val p7 = if (mask[(y + 1) * gw + x - 1]) 1 else 0
                    val p8 = if (mask[y * gw + x - 1]) 1 else 0
                    val p9 = if (mask[(y - 1) * gw + x - 1]) 1 else 0
                    val b = p2 + p3 + p4 + p5 + p6 + p7 + p8 + p9
                    if (b !in 2..6) continue
                    val a = (if (p2 == 0 && p3 == 1) 1 else 0) + (if (p3 == 0 && p4 == 1) 1 else 0) +
                        (if (p4 == 0 && p5 == 1) 1 else 0) + (if (p5 == 0 && p6 == 1) 1 else 0) +
                        (if (p6 == 0 && p7 == 1) 1 else 0) + (if (p7 == 0 && p8 == 1) 1 else 0) +
                        (if (p8 == 0 && p9 == 1) 1 else 0) + (if (p9 == 0 && p2 == 1) 1 else 0)
                    if (a != 1) continue
                    val cond = if (step == 0) (p2 * p4 * p6 == 0 && p4 * p6 * p8 == 0) else (p2 * p4 * p8 == 0 && p2 * p6 * p8 == 0)
                    if (cond) drop[c] = true
                }
                for (k in mask.indices) if (drop[k]) { mask[k] = false; changed = true }
            }
            if (!changed) break
        }
        val dxs = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)
        val dys = intArrayOf(-1, -1, 0, 1, 1, 1, 0, -1)
        val deg = IntArray(gw * gh)
        for (y in 1 until gh - 1) for (x in 1 until gw - 1) {
            val c = y * gw + x
            if (!mask[c]) continue
            var n = 0
            for (k in 0 until 8) if (mask[(y + dys[k]) * gw + (x + dxs[k])]) n++
            deg[c] = n
        }
        val visitedEdge = HashSet<Long>()
        fun edgeKey(a: Int, b: Int) = if (a < b) (a.toLong() shl 32) or b.toLong() else (b.toLong() shl 32) or a.toLong()
        val rawPaths = ArrayList<IntArray>()
        fun walk(start: Int, firstNext: Int) {
            val pts = ArrayList<Int>(32)
            pts += start; pts += firstNext
            var prev = start; var cur = firstNext
            visitedEdge += edgeKey(prev, cur)
            while (true) {
                if (cur == start && pts.size > 2) break
                val cx = cur % gw; val cy = cur / gw
                val pdx = cx - (prev % gw); val pdy = cy - (prev / gw)
                var best = -1; var bestDot = -2f
                for (k in 0 until 8) {
                    val nx = cx + dxs[k]; val ny = cy + dys[k]
                    if (nx !in 1 until gw - 1 || ny !in 1 until gh - 1) continue
                    val nb = ny * gw + nx
                    if (!mask[nb] || edgeKey(cur, nb) in visitedEdge) continue
                    val dot = (dxs[k] * pdx + dys[k] * pdy) / (hypot(dxs[k].toFloat(), dys[k].toFloat()) * hypot(pdx.toFloat(), pdy.toFloat()).coerceAtLeast(1f))
                    if (dot > bestDot) { bestDot = dot; best = nb }
                }
                if (best < 0) break
                visitedEdge += edgeKey(cur, best)
                pts += best; prev = cur; cur = best
                if (deg[cur] != 2 && cur != start && pts.size > 3 && bestDot < 0.5f) break
            }
            rawPaths += pts.toIntArray()
        }
        for (pass in 0..2) {
            for (y in 1 until gh - 1) for (x in 1 until gw - 1) {
                val c = y * gw + x
                if (!mask[c]) continue
                val ok = when (pass) { 0 -> deg[c] == 1; 1 -> deg[c] >= 3; else -> deg[c] == 2 }
                if (!ok) continue
                for (k in 0 until 8) {
                    val nb = (y + dys[k]) * gw + (x + dxs[k])
                    if (mask[nb] && edgeKey(c, nb) !in visitedEdge) walk(c, nb)
                }
            }
        }
        fun rdp(path: IntArray): IntArray {
            if (path.size <= 3) return path
            val keep = BooleanArray(path.size)
            keep[0] = true; keep[path.lastIndex] = true
            val stack = ArrayDeque<Pair<Int, Int>>()
            if (path.first() == path.last() && path.size > 4) {
                val mid = path.size / 2; keep[mid] = true
                stack.add(0 to mid); stack.add(mid to path.lastIndex)
            } else stack.add(0 to path.lastIndex)
            while (stack.isNotEmpty()) {
                val (a, b) = stack.removeLast()
                val ax = (path[a] % gw).toFloat(); val ay = (path[a] / gw).toFloat()
                val bx = (path[b] % gw).toFloat(); val by = (path[b] / gw).toFloat()
                val dx = bx - ax; val dy = by - ay; val len = hypot(dx, dy)
                var bestI = -1; var bestD = 1.15f
                for (i in a + 1 until b) {
                    val px = (path[i] % gw).toFloat() - ax; val py = (path[i] / gw).toFloat() - ay
                    val d = if (len < 1e-4f) hypot(px, py) else abs(px * dy - py * dx) / len
                    if (d > bestD) { bestD = d; bestI = i }
                }
                if (bestI >= 0) { keep[bestI] = true; stack.add(a to bestI); stack.add(bestI to b) }
            }
            return (path.indices).filter { keep[it] }.map { path[it] }.toIntArray()
        }
        val strokes = ArrayList<FloatArray>()
        val colors = ArrayList<Int>()
        for (path in rawPaths) {
            if (path.size < 3) continue
            val simp = rdp(path)
            if (simp.size < 2) continue
            val arr = FloatArray(simp.size * 2)
            var rS = 0L; var gS = 0L; var bS = 0L
            for (i in simp.indices) {
                val cell = simp[i]
                arr[i * 2] = (cell % gw + 0.5f) * scale
                arr[i * 2 + 1] = (cell / gw + 0.5f) * scale
                val c = darkRgb[cell]
                rS += (c shr 16) and 0xFF; gS += (c shr 8) and 0xFF; bS += c and 0xFF
            }
            val n = simp.size
            strokes += arr
            colors += ((rS / n).toInt() shl 16) or ((gS / n).toInt() shl 8) or (bS / n).toInt()
        }
        if (strokes.isEmpty()) {
            var sx = 0f; var sy = 0f; var n = 0
            for (py in 0 until imgH) for (px in 0 until imgW) {
                val argb = pixels[py * imgW + px]
                val a = (argb ushr 24) and 0xFF
                val r = ((argb shr 16) and 0xFF) * a / 255f + 255f * (255 - a) / 255f
                val g = ((argb shr 8) and 0xFF) * a / 255f + 255f * (255 - a) / 255f
                val b = (argb and 0xFF) * a / 255f + 255f * (255 - a) / 255f
                if (0.299f * r + 0.587f * g + 0.114f * b < thresh) { sx += px; sy += py; n++ }
            }
            if (n > 0) { strokes += floatArrayOf(sx / n, sy / n); colors += 0x1b1714 }
        }
        return strokes to colors.toIntArray()
    }

    private fun solidIslands(parts: List<dev.inkweaver.app.form.Part>): Int {
        val samples = parts.mapNotNull { p ->
            when (p) {
                is Ball -> if (p.cut) null else listOf(floatArrayOf(p.center.x, p.center.y, p.center.z, maxOf(p.radii.x, p.radii.y, p.radii.z)))
                is dev.inkweaver.app.form.Box -> listOf(floatArrayOf(p.center.x, p.center.y, p.center.z, maxOf(p.half.x, p.half.y, p.half.z)))
                is Limb -> {
                    val out = ArrayList<FloatArray>()
                    val n = p.nodes
                    for (k in n.indices step 4) {
                        out += floatArrayOf(n[k], n[k + 1], n[k + 2], n[k + 3])
                        if (k + 4 < n.size) {
                            val mx = (n[k] + n[k + 4]) * 0.5f; val my = (n[k + 1] + n[k + 5]) * 0.5f; val mz = (n[k + 2] + n[k + 6]) * 0.5f
                            out += floatArrayOf(mx, my, mz, (n[k + 3] + n[k + 7]) * 0.5f)
                        }
                    }
                    out
                }
            }
        }
        if (samples.size <= 1) return samples.size
        val parent = IntArray(samples.size) { it }
        fun find(v: Int): Int { var x = v; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
        for (i in samples.indices) for (j in i + 1 until samples.size) {
            if (find(i) == find(j)) continue
            val touch = samples[i].any { a ->
                samples[j].any { b ->
                    val dx = a[0] - b[0]; val dy = a[1] - b[1]; val dz = a[2] - b[2]
                    val r = a[3] + b[3] + 0.08f
                    dx * dx + dy * dy + dz * dz <= r * r
                }
            }
            if (touch) parent[find(j)] = find(i)
        }
        return samples.indices.map { find(it) }.distinct().size
    }
}
