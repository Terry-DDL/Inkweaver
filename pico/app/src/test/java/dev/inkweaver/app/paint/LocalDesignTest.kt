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
