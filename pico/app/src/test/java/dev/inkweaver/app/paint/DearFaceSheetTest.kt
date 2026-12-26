package dev.inkweaver.app.paint

import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import java.io.File
import kotlin.random.Random
import org.junit.Test

/**
 * Made-up heads from a new seed at each run, seen from the front, three-quarter and the side (IW-107).
 * Renders only when the folder `/tmp/iw107a_out` exists; a `cat.json` in it comes last, `seed.txt` repeats a run.
 */
class DearFaceSheetTest {
    private val renderer = LivingThingsTest()

    @Test
    fun sheet() {
        val dir = File("/tmp/iw107a_out").takeIf { it.isDirectory } ?: return
        val seed = File(dir, "seed.txt").takeIf { it.isFile }?.readText()?.trim()?.toLong() ?: (System.nanoTime() and 0xffffff)
        File(dir, "seed.txt").writeText("$seed")
        println("DEARFACE seed=$seed")
        val rng = Random(seed)
        val texts = List(6) { madeUpHead(rng) } + listOfNotNull(File(dir, "cat.json").takeIf { it.isFile }?.readText())
        val tile = 260
        val rows = texts.map { text ->
            val d = (DesignParser.parse(text) as DesignResult.Success).design
            listOf(0f, 35f, 90f).map { snap(d, it, tile) }
        }
        renderer.stitchGrid(rows, tile, tile, File(dir, "sheet.png"))
    }

    private fun snap(d: FormDesign, yaw: Float, tile: Int): ByteArray {
        val built = FormEngine.build(d, 7L, PaintLimits.FORM)
        val world = PaintedWorld.of(built, d.skin, 7L)
        val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
        val skin = world.skinPicture?.let { renderer.skinTexLinear(it) }
        val eyes = d.details.filterIsInstance<Eye>()
        val focus = renderer.headCenterOf(d)?.also { if (eyes.any { it.mirror }) it[2] = 0f }
        return renderer.renderSubject(
            batches, skin, world.palette, world.ground, BodyFront.angle(d), renderer.worldScaleOf(d, batches),
            yaw, 4f, 1.7f, focus, tile, tile,
        )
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
