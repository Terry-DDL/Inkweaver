package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.LocalDesign
import java.io.File
import kotlin.math.PI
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
 * Pictures of each drawing beside its being are written when `/tmp/iw79_preview` exists.
 */
class LocalDesignTest {
    private val preview = CreaturePreviewTest()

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

    /** The drawing as it stands on the sheet, in the same tile size as the views of its being. */
    private fun sheet(strokes: List<FloatArray>, w: Int): ByteArray {
        val rgb = ByteArray(w * w * 3) { byteArrayOf(236.toByte(), 229.toByte(), 212.toByte())[it % 3] }
        for (s in strokes) for (i in 0 until s.size / 2) {
            val j = minOf(i + 1, s.size / 2 - 1)
            for (k in 0..20) {
                val x = ((s[i * 2] + (s[j * 2] - s[i * 2]) * k / 20f) / 1000f * w).toInt()
                val y = ((s[i * 2 + 1] + (s[j * 2 + 1] - s[i * 2 + 1]) * k / 20f) / 1000f * w + w * 0.24f).toInt()
                for (dy in -1..1) for (dx in -1..1) if (x + dx in 0 until w && y + dy in 0 until w) {
                    for (c in 0..2) rgb[((y + dy) * w + x + dx) * 3 + c] = 30
                }
            }
        }
        return rgb
    }

    @Test
    fun everyDrawingBecomesABeingThatBuilds() {
        val out = File("/tmp/iw79_preview").takeIf { it.isDirectory }
        val tile = if (out != null) 320 else 64
        val rows = ArrayList<ByteArray>()
        for ((name, strokes) in drawings) {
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
            if (out != null) {
                val skin = world.skinPicture?.let { preview.skinPictureTexture(it) }
                val views = listOf(sheet(strokes, tile)) + listOf(0f, 40f).map { preview.renderView(body, skin, PI.toFloat() / 2, it, 10f, tile, tile) }
                val row = ByteArray(tile * 3 * tile * 3)
                for ((c, v) in views.withIndex()) for (y in 0 until tile) v.copyInto(row, (y * tile * 3 + c * tile) * 3, y * tile * 3, (y + 1) * tile * 3)
                rows += row
            }
        }
        if (out != null) {
            val all = ByteArray(rows.sumOf { it.size })
            rows.forEachIndexed { i, r -> r.copyInto(all, i * r.size) }
            preview.writePng(File(out, "beings.png"), tile * 3, tile * rows.size, all)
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
}
