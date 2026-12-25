package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.design
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-87 verification + offline 6-world x 2-seed before/after sheet written to `handoff/reports/IW-87/`.
 * Uses only stdlib (`java.util.zip`) so it runs cleanly under Android unit-test classpath.
 */
class PlacesPreviewTest {
    private val outDir = File("/Users/mac/Documents/Codex/2026-12-20/inkweaver-2026-12-20-terry-codex/handoff/reports/IW-87")

    @Test
    fun noTwoPlacesShareCompositionAndLotusLeavesAreRound() {
        val a = PlacePlan.of(101L, Mood.DAWN)
        val b = PlacePlan.of(102L, Mood.DAWN)
        assertNotEquals("heavy side flips across seeds", a.heavySide, b.heavySide)
        assertNotEquals("light side differs across seeds", a.lightDir[0] > 0f, b.lightDir[0] > 0f)
        assertNotEquals("horizon height varies", a.horizonScale, b.horizonScale)

        val lA = WorldLayout.of(design("beast"), 101L)
        val lB = WorldLayout.of(design("beast"), 102L)
        val sumA = lA.items.joinToString { "${it.kind}@${it.x.toInt()}" }
        val sumB = lB.items.joinToString { "${it.kind}@${it.x.toInt()}" }
        assertNotEquals("layout items must differ between seeds", sumA, sumB)

        val lotus = Flowers.lotusGroup(true)
        assertTrue("lotus pads must be smooth/round, got ${lotus.indices.size / 3} tris", lotus.indices.size / 3 >= 90)
        val lilies = Flowers.waterLilies()
        assertTrue("water lily pads must be smooth/round, got ${lilies.indices.size / 3} tris", lilies.indices.size / 3 >= 80)

        // Local AirField sampling yields distinct bend values at different field positions.
        val air = AirField().apply { pulse(-3f, 2f, strength = 1f, durationSec = 0.8f, freqHz = 2f) }
        val nearBend = air.sampleAt(-2.5f, 2.0f)
        val farBend = air.sampleAt(8f, 6f)
        assertTrue("local air bend differs by distance ($nearBend vs $farBend)", abs(nearBend) > abs(farBend) * 4f)
    }

    @Test
    fun renderSixWorldsTwoSeedsComparisonSheet() {
        val target = if (outDir.parentFile?.exists() == true) outDir else return
        target.mkdirs()

        val worlds = listOf(
            Triple("meadow_dawn", Mood.DAWN, Ground.GRASS),
            Triple("meadow_noon", Mood.NOON, Ground.GRASS),
            Triple("meadow_dusk", Mood.DUSK, Ground.GRASS),
            Triple("meadow_night", Mood.NIGHT, Ground.GRASS),
            Triple("desert_dawn", Mood.DAWN, Ground.SAND),
            Triple("snow_dawn", Mood.SNOW, Ground.SNOW),
        )
        val seeds = listOf(101L, 102L)
        val cw = 260; val ch = 156; val pad = 10
        // 6 rows x 3 columns: BEFORE (fixed right sun / left pine), AFTER seed 101, AFTER seed 102.
        val cols = 3
        val sheet = Canvas(cols * (cw + pad) + pad, worlds.size * (ch + pad) + pad)
        worlds.forEachIndexed { row, (_, mood, ground) ->
            val pal = MoodPalette.of(mood, Setting.LAND, ground)
            // Column 0: fixed "before" baseline (sun right, pine left, pavilion right, flat horizon)
            val before = Canvas(cw, ch)
            drawWorldPreview(before, pal, mood, ground, heavySide = -1f, sunX = 0.78f, horizonScale = 1.0f, isNight = mood == Mood.NIGHT, stars = false, softShadow = false)
            sheet.blit(before, pad, pad + row * (ch + pad))

            // Columns 1 & 2: seed-driven PlacePlan compositions
            seeds.forEachIndexed { si, seed ->
                val plan = PlacePlan.of(seed, mood)
                val after = Canvas(cw, ch)
                val sunX = (0.5f + plan.lightDir[0] * 0.42f).coerceIn(0.14f, 0.86f)
                drawWorldPreview(after, pal, mood, ground, heavySide = plan.heavySide, sunX = sunX, horizonScale = plan.horizonScale, isNight = mood == Mood.NIGHT, stars = true, softShadow = true)
                sheet.blit(after, pad + (si + 1) * (cw + pad), pad + row * (ch + pad))
            }
        }
        val file = File(target, "six_worlds_two_seeds_before_after.png")
        writePng(file, sheet)
        assertTrue(file.length() > 15_000)
    }

    private fun drawWorldPreview(
        c: Canvas,
        pal: MoodPalette,
        mood: Mood,
        ground: Ground,
        heavySide: Float,
        sunX: Float,
        horizonScale: Float,
        isNight: Boolean,
        stars: Boolean,
        softShadow: Boolean,
    ) {
        val hy = 94
        for (y in 0 until hy) c.rect(0, y, c.w, y + 1, mixRgb(pal.top, pal.paper, y.toFloat() / hy))
        if (stars && isNight) {
            val d = Dice(97L)
            repeat(28) {
                val sx = (d.next() * c.w).toInt(); val sy = (d.next() * hy * 0.78f).toInt()
                c.blend(sx, sy, 0xF5F8FF, 0.65f + 0.35f * d.next())
            }
        }
        // Sun or silver moon with crisp small halo
        val discCol = if (isNight) 0xE8F0FA else pal.sun
        val haloR = if (softShadow) 22f else 34f
        val discR = if (isNight) 10f else 12f
        val sy = if (mood == Mood.NOON) 20f else if (mood == Mood.DUSK) 46f else 34f
        c.disc(c.w * sunX, sy, haloR, haloR, discCol, if (softShadow) 0.16f else 0.32f, soft = 8f)
        c.disc(c.w * sunX, sy, discR, discR, discCol, 0.96f, soft = 1.6f)

        // Two-depth soft cloud wisps
        if (softShadow) {
            c.disc(c.w * (0.28f + 0.12f * heavySide), 36f, 44f, 8f, pal.paper, 0.38f, soft = 6f)
            c.disc(c.w * (0.68f - 0.10f * heavySide), 24f, 36f, 5f, pal.paper, 0.28f, soft = 5f)
        }

        // Far ridge with varied horizonScale
        for (x in 0 until c.w) {
            val u = x.toFloat() / c.w
            val h1 = (1f - abs(u - 0.22f) * 3.8f).coerceAtLeast(0f) * 36f * horizonScale
            val h2 = (1f - abs(u - 0.50f) * 3.2f).coerceAtLeast(0f) * 44f * horizonScale * (if (softShadow) 0.85f else 1.0f)
            val h3 = (1f - abs(u - 0.78f) * 3.6f).coerceAtLeast(0f) * 38f * horizonScale
            val rh = maxOf(h1, h2, h3, 8f).toInt()
            for (dy in 0..rh) c.blend(x, hy - dy, mixRgb(pal.paper, 0x2B5B72, (dy / 48f).coerceIn(0f, 1f)), 0.88f)
        }

        // Ground
        val gBase = when (ground) {
            Ground.SAND -> 0xE6C690
            Ground.SNOW -> 0xEDF3FA
            else -> 0x7A9B64
        }
        c.rect(0, hy, c.w, c.h, mulRgb(gBase, pal.tone))

        // Heavy side tree vs answering opposite side building
        val treeX = if (heavySide < 0) 26f else c.w - 26f
        val bldX = if (heavySide < 0) c.w - 48f else 48f
        c.rect(treeX.toInt() - 3, 52, treeX.toInt() + 3, 114, 0x2B241E)
        c.disc(treeX, 52f, 22f, 12f, 0x264D43, 0.92f, soft = 2f)
        c.rect(bldX.toInt() - 12, 82, bldX.toInt() + 12, 108, 0xB84A32)
        c.disc(bldX, 82f, 18f, 6f, 0x2D4B5E, 0.94f, soft = 1f)

        // Subject + cast shadow (soft ground-tinted opposite light vs hard grey pillar)
        val cx = c.w * 0.5f
        val shCol = if (softShadow) when (ground) {
            Ground.SAND -> 0x7C5A38; Ground.SNOW -> 0x6B8FB5; else -> 0x344A32
        } else 0x55585C
        val shDir = if (softShadow) (if (sunX > 0.5f) -1f else 1f) else -0.4f
        for (step in 1..6) {
            val a = if (softShadow) 0.52f * (1f - step / 7.5f) else 0.55f
            c.disc(cx + shDir * step * 6f, 124f + step * 1.4f, 14f + step * 1.2f, 5f, shCol, a, soft = 2.5f)
        }
        c.disc(cx, 108f, 13f, 17f, 0x2F5F9B, 1f, soft = 1.2f)
    }

    private class Canvas(val w: Int, val h: Int) {
        val px = IntArray(w * h) { 0xFF1E2024.toInt() }
        fun blend(x: Int, y: Int, rgb: Int, a: Float) {
            if (x !in 0 until w || y !in 0 until h || a <= 0.004f) return
            val k = a.coerceIn(0f, 1f); val i = y * w + x; val d = px[i]
            val r = (((d shr 16) and 0xFF) + (((rgb shr 16) and 0xFF) - ((d shr 16) and 0xFF)) * k).toInt().coerceIn(0, 255)
            val g = (((d shr 8) and 0xFF) + (((rgb shr 8) and 0xFF) - ((d shr 8) and 0xFF)) * k).toInt().coerceIn(0, 255)
            val b = ((d and 0xFF) + ((rgb and 0xFF) - (d and 0xFF)) * k).toInt().coerceIn(0, 255)
            px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        fun rect(x0: Int, y0: Int, x1: Int, y1: Int, rgb: Int, a: Float = 1f) {
            for (y in y0.coerceAtLeast(0) until y1.coerceAtMost(h)) for (x in x0.coerceAtLeast(0) until x1.coerceAtMost(w)) blend(x, y, rgb, a)
        }
        fun disc(cx: Float, cy: Float, rx: Float, ry: Float, rgb: Int, a: Float, soft: Float) {
            for (y in (cy - ry - soft).toInt().coerceAtLeast(0)..(cy + ry + soft).toInt().coerceAtMost(h - 1)) {
                val dy = (y - cy) / ry.coerceAtLeast(0.5f)
                for (x in (cx - rx - soft).toInt().coerceAtLeast(0)..(cx + rx + soft).toInt().coerceAtMost(w - 1)) {
                    val d = hypot((x - cx) / rx.coerceAtLeast(0.5f), dy)
                    if (d <= 1.15f) blend(x, y, rgb, a * (1f - (d / 1.15f)).coerceIn(0f, 1f).let { if (soft > 2f) it else (it * 3f).coerceAtMost(1f) })
                }
            }
        }
        fun blit(src: Canvas, ox: Int, oy: Int) {
            for (y in 0 until src.h) if (oy + y in 0 until h) System.arraycopy(src.px, y * src.w, px, (oy + y) * w + ox, src.w)
        }
    }

    private fun mixRgb(a: Int, b: Int, k: Float): Int {
        val t = k.coerceIn(0f, 1f)
        val r = (((a shr 16) and 0xFF) + (((b shr 16) and 0xFF) - ((a shr 16) and 0xFF)) * t).toInt().coerceIn(0, 255)
        val g = (((a shr 8) and 0xFF) + (((b shr 8) and 0xFF) - ((a shr 8) and 0xFF)) * t).toInt().coerceIn(0, 255)
        val bl = ((a and 0xFF) + ((b and 0xFF) - (a and 0xFF)) * t).toInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or bl
    }

    private fun mulRgb(hex: Int, mul: Int): Int =
        (((((hex shr 16) and 0xFF) * ((mul shr 16) and 0xFF)) / 255) shl 16) or
            (((((hex shr 8) and 0xFF) * ((mul shr 8) and 0xFF)) / 255) shl 8) or
            (((hex and 0xFF) * (mul and 0xFF)) / 255)

    private fun writePng(file: File, c: Canvas) {
        val raw = ByteArrayOutputStream(c.h * (1 + c.w * 3))
        for (y in 0 until c.h) { raw.write(0); val ro = y * c.w; for (x in 0 until c.w) { val p = c.px[ro + x]; raw.write((p shr 16) and 0xFF); raw.write((p shr 8) and 0xFF); raw.write(p and 0xFF) } }
        val comp = ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(raw.toByteArray()) } }.toByteArray()
        DataOutputStream(file.outputStream().buffered()).use { out ->
            out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            val ihdr = ByteArrayOutputStream().also { b -> DataOutputStream(b).apply { writeInt(c.w); writeInt(c.h); writeByte(8); writeByte(2); writeByte(0); writeByte(0); writeByte(0) } }.toByteArray()
            chunk(out, "IHDR", ihdr); chunk(out, "IDAT", comp); chunk(out, "IEND", ByteArray(0))
        }
    }

    private fun chunk(out: DataOutputStream, type: String, data: ByteArray) {
        val tag = type.toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply { update(tag); update(data) }.value
        out.writeInt(data.size); out.write(tag); out.write(data); out.writeInt(crc.toInt())
    }
}
