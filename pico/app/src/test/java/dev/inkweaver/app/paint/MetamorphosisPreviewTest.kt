package dev.inkweaver.app.paint

import dev.inkweaver.app.content.smoothstep
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-Kotlin 0.5 s storyboard renderer for IW-82: The Metamorphosis.
 * Writes PNG contact sheets to `handoff/reports/IW-82/` using only stdlib (`java.util.zip`),
 * so every half-second beat can be inspected without `java.awt` or the emulator.
 */
class MetamorphosisPreviewTest {
    private val outDir = File("/Users/mac/Documents/Codex/2026-12-20/inkweaver-2026-12-20-terry-codex/handoff/reports/IW-82")

    @Test
    fun renderHalfSecondStoryboardSheets() {
        val target = if (outDir.parentFile?.exists() == true) outDir else return
        target.mkdirs()

        val grey = renderSheet(
            times = (0..17).map { it * 0.5f },
            cols = 6,
        ) { c, t ->
            val p = ((t - Metamorphosis.INK_HOLD_SECONDS) / Metamorphosis.BLOOM_SECONDS).coerceIn(0f, 1f)
            paintFrame(c, p = p, lateK = -1f, returnSec = -1f)
        }
        val greyFile = File(target, "grey_to_colour_0.5s.png")
        writePng(greyFile, grey)
        assertTrue(greyFile.length() > 10_000)

        val late = renderSheet(
            times = (0..13).map { it * 0.5f },
            cols = 5,
        ) { c, t ->
            val k = (t / Metamorphosis.COLOUR_HANDOVER_SECONDS).coerceIn(0f, 1f)
            paintFrame(c, p = 1f, lateK = k, returnSec = -1f)
        }
        val lateFile = File(target, "late_answer_colour_to_colour_0.5s.png")
        writePng(lateFile, late)
        assertTrue(lateFile.length() > 8_000)

        val back = renderSheet(
            times = (0..7).map { it * 0.5f },
            cols = 4,
        ) { c, t ->
            paintFrame(c, p = 1f, lateK = -1f, returnSec = t)
        }
        val backFile = File(target, "return_to_paper_0.5s.png")
        writePng(backFile, back)
        assertTrue(backFile.length() > 6_000)
    }

    private class Canvas(val w: Int, val h: Int) {
        val px = IntArray(w * h) { 0xFF1E2024.toInt() }

        fun blend(x: Int, y: Int, rgb: Int, a: Float) {
            if (x !in 0 until w || y !in 0 until h || a <= 0.004f) return
            val k = a.coerceIn(0f, 1f)
            val idx = y * w + x
            val dst = px[idx]
            val dr = (dst shr 16) and 0xFF; val dg = (dst shr 8) and 0xFF; val db = dst and 0xFF
            val sr = (rgb shr 16) and 0xFF; val sg = (rgb shr 8) and 0xFF; val sb = rgb and 0xFF
            val r = (dr + (sr - dr) * k).toInt().coerceIn(0, 255)
            val g = (dg + (sg - dg) * k).toInt().coerceIn(0, 255)
            val b = (db + (sb - db) * k).toInt().coerceIn(0, 255)
            px[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        fun rect(x0: Int, y0: Int, x1: Int, y1: Int, rgb: Int, a: Float = 1f) {
            for (y in y0.coerceAtLeast(0) until y1.coerceAtMost(h))
                for (x in x0.coerceAtLeast(0) until x1.coerceAtMost(w))
                    blend(x, y, rgb, a)
        }

        fun disc(cx: Float, cy: Float, rx: Float, ry: Float, rgb: Int, a: Float = 1f, soft: Float = 1.5f, minY: Int = 0) {
            val x0 = (cx - rx - soft).toInt().coerceAtLeast(0)
            val x1 = (cx + rx + soft).toInt().coerceAtMost(w - 1)
            val y0 = (cy - ry - soft).toInt().coerceAtLeast(minY.coerceAtLeast(0))
            val y1 = (cy + ry + soft).toInt().coerceAtMost(h - 1)
            for (y in y0..y1) {
                val dy = (y - cy) / ry.coerceAtLeast(0.5f)
                for (x in x0..x1) {
                    val dx = (x - cx) / rx.coerceAtLeast(0.5f)
                    val d = hypot(dx, dy)
                    if (d <= 1.08f) blend(x, y, rgb, a * smoothstep(1.06f, 0.90f, d))
                }
            }
        }

        fun ring(cx: Float, cy: Float, rx: Float, ry: Float, thick: Float, rgb: Int, a: Float, minY: Int = 0) {
            if (rx < 1f || ry < 1f || a <= 0.005f) return
            val x0 = (cx - rx - thick).toInt().coerceAtLeast(0)
            val x1 = (cx + rx + thick).toInt().coerceAtMost(w - 1)
            val y0 = (cy - ry - thick).toInt().coerceAtLeast(minY.coerceAtLeast(0))
            val y1 = (cy + ry + thick).toInt().coerceAtMost(h - 1)
            for (y in y0..y1) {
                val dy = (y - cy) / ry
                for (x in x0..x1) {
                    val dx = (x - cx) / rx
                    val distPx = abs(hypot(dx, dy) - 1f) * ((rx + ry) * 0.5f)
                    if (distPx < thick) blend(x, y, rgb, a * (1f - distPx / thick))
                }
            }
        }

        fun line(x0: Float, y0: Float, x1: Float, y1: Float, rgb: Int, a: Float = 1f) {
            val steps = (hypot(x1 - x0, y1 - y0).toInt() + 1).coerceAtLeast(1)
            for (i in 0..steps) {
                val t = i.toFloat() / steps
                val x = (x0 + (x1 - x0) * t).toInt()
                val y = (y0 + (y1 - y0) * t).toInt()
                blend(x, y, rgb, a); blend(x + 1, y, rgb, a * 0.5f)
            }
        }

        fun blit(src: Canvas, ox: Int, oy: Int) {
            for (y in 0 until src.h)
                if (oy + y in 0 until h)
                    System.arraycopy(src.px, y * src.w, px, (oy + y) * w + ox, src.w)
        }
    }

    private fun renderSheet(times: List<Float>, cols: Int, draw: (Canvas, Float) -> Unit): Canvas {
        val cw = 260; val ch = 160; val pad = 10
        val rows = (times.size + cols - 1) / cols
        val sheet = Canvas(cols * (cw + pad) + pad, rows * (ch + pad) + pad)
        times.forEachIndexed { idx, t ->
            val cell = Canvas(cw, ch)
            draw(cell, t)
            sheet.blit(cell, pad + (idx % cols) * (cw + pad), pad + (idx / cols) * (ch + pad))
        }
        return sheet
    }

    private fun ridgeHeight(x: Int, w: Int): Float {
        val u = x.toFloat() / w
        val p1 = (1f - abs(u - 0.18f) * 4.5f).coerceAtLeast(0f) * 38f
        val p2 = (1f - abs(u - 0.49f) * 3.8f).coerceAtLeast(0f) * 56f
        val p3 = (1f - abs(u - 0.80f) * 4.2f).coerceAtLeast(0f) * 42f
        return maxOf(p1, p2, p3, 8f)
    }

    private fun paintFrame(c: Canvas, p: Float, lateK: Float, returnSec: Float) {
        val isLate = lateK >= 0f
        val isReturn = returnSec >= 0f
        val effP = if (isReturn) 1f - smoothstep(0f, Metamorphosis.RETURN_DRAIN_SECONDS, returnSec) else p
        val gather = if (isReturn) Metamorphosis.returnGather(returnSec) else 0f
        val hold = if (isReturn) Metamorphosis.returnPaintingAlpha(returnSec) else 0f
        val skyK = if (isLate) Metamorphosis.colourSkyBlend(lateK) else Metamorphosis.skyWash(effP)
        val sunK = if (isLate) Metamorphosis.colourSkyBlend(lateK) else Metamorphosis.sunWarmth(effP)

        val topCol = if (isLate) mixRgb(0xA9C4BD, 0xA07F92, skyK) else mixRgb(0xCCD0D4, 0xA9C4BD, skyK)
        val horCol = if (isLate) mixRgb(0xF3DFC0, 0xF4C795, skyK) else mixRgb(0xEBEAE6, 0xF3DFC0, skyK)
        val horizonY = 98
        for (y in 0 until horizonY) c.rect(0, y, c.w, y + 1, mixRgb(topCol, horCol, y.toFloat() / horizonY))

        // Sun (comes LAST in grey -> colour)
        val sunCol = if (isLate) mixRgb(0xCF4A2C, 0xCC3F26, sunK) else mixRgb(0xB8B8B4, 0xCF4A2C, sunK)
        val sunR = 13f + 4f * sunK
        c.disc(c.w * 0.80f, 34f, sunR, sunR, sunCol, 0.45f + 0.50f * sunK, soft = 3f)

        // Mountains with TOP-DOWN azurite wash (3 strata)
        val topK = if (isLate) lateK else Metamorphosis.ridgeStratumWindow(Metamorphosis.RidgeStratum.TOP).let { smoothstep(it.first, it.second, effP) }
        val midK = if (isLate) lateK else Metamorphosis.ridgeStratumWindow(Metamorphosis.RidgeStratum.MID).let { smoothstep(it.first, it.second, effP) }
        val footK = if (isLate) lateK else Metamorphosis.ridgeStratumWindow(Metamorphosis.RidgeStratum.FOOT).let { smoothstep(it.first, it.second, effP) }
        val maxH = 56f
        for (x in 0 until c.w) {
            val rh = ridgeHeight(x, c.w).toInt()
            for (dy in 0..rh) {
                val y = horizonY - dy
                val frac = dy / maxH
                val col = when (Metamorphosis.RidgeStratum.of(frac)) {
                    Metamorphosis.RidgeStratum.TOP -> mixRgb(0x9CA0A4, 0x1C6A98, topK)
                    Metamorphosis.RidgeStratum.MID -> mixRgb(0xB2B5B8, 0x348E76, midK)
                    Metamorphosis.RidgeStratum.FOOT -> mixRgb(0xCFD1D2, 0x88B69C, footK)
                }
                c.blend(x, y, col, 0.96f)
            }
        }

        // Ground & wet-edge pigment wave
        val baseGround = if (isLate) 0x7F9E66 else 0xDCDEDF
        val newGround = if (isLate) 0xC8A978 else 0x7F9E66
        c.rect(0, horizonY, c.w, c.h, baseGround)
        val waveR = if (isLate) Metamorphosis.colourWaveRadius(lateK) else Metamorphosis.waveRadius(effP)
        val pxR = (waveR / Metamorphosis.WORLD_MAX_R) * c.w * 1.1f
        val cx = c.w * 0.5f; val cy = 124f
        if (pxR > 2f) c.disc(cx, cy, pxR, pxR * 0.25f, newGround, 1f, soft = 4f, minY = horizonY)
        val ringA = if (isLate) Metamorphosis.colourWetRingOpacity(lateK) else Metamorphosis.wetRingOpacity(effP)
        if (ringA > 0.01f) c.ring(cx, cy, pxR, pxR * 0.25f, 3.2f, 0xE8F5EC, ringA, minY = horizonY)

        // Grass rising & flowers opening sequentially along the wave
        for (i in 0 until 22) {
            val fx = 14f + i * 11f
            val dist = abs(fx - cx) / (c.w * 0.5f) * 32f + 2f
            val rise = if (isLate) 1f else Metamorphosis.grassRise(dist, effP)
            val gh = 14f * rise
            val gCol = mixRgb(0x6E7276, 0x3B784A, Metamorphosis.pigmentAt(dist, effP))
            c.line(fx, 140f, fx + sin(i.toDouble()).toFloat() * 2.5f, 140f - gh, gCol)
            if (i % 3 == 0) {
                val seed = (i * 0.37f) % 1f
                val open = if (isLate) 1f else Metamorphosis.flowerOpen(seed, dist, effP)
                val fr = 4.6f * open
                c.disc(fx, 142f, fr, fr, if (i % 6 == 0) 0xD8402A else 0xFFF6EA, 0.96f, soft = 0.8f)
            }
        }

        // Subject silhouette (constant size!) + heart/eye spark
        val bodyCol = if (isLate) mixRgb(0x2F5F9B, 0xB8422F, lateK)
        else mixRgb(0x34383E, 0x2F5F9B, smoothstep(0.02f, 0.24f, effP))
        c.disc(cx, 108f, 15f, 19f, bodyCol, 1f, soft = 1.2f)
        val glow = Metamorphosis.heartGlow(effP)
        if (glow > 0.01f) c.disc(cx, 102f, 10f + 13f * glow, 10f + 13f * glow, 0xFFF1CF, glow * 0.78f, soft = 6f)

        // Return miniature coloured painting resting on the Xuan sheet
        if (isReturn && (gather > 0.05f || hold > 0.01f)) {
            c.rect(0, 0, c.w, c.h, 0x1E2024, gather * 0.84f)
            val sx = 46; val sy = 26; val sw = 168; val sh = 104
            c.rect(sx, sy, sx + sw, sy + sh, 0xEFE7D8, 0.2f + 0.8f * gather)
            if (hold > 0.01f) {
                c.rect(sx + 8, sy + 8, sx + sw - 8, sy + 52, 0xA9C4BD, hold * 0.56f)
                c.rect(sx + 8, sy + 52, sx + sw - 8, sy + sh - 8, 0x7F9E66, hold * 0.68f)
                c.disc(sx + sw - 34f, sy + 26f, 8f, 8f, 0xCF4A2C, hold * 0.90f, soft = 1.2f)
                c.disc(sx + sw * 0.5f, sy + 56f, 12f, 14f, 0x2F5F9B, hold * 0.92f, soft = 1.0f)
            }
            c.rect(sx + sw - 18, sy + sh - 20, sx + sw - 10, sy + sh - 8, 0xB33928, gather * 0.88f)
        }
    }

    private fun mixRgb(a: Int, b: Int, k: Float): Int {
        val t = k.coerceIn(0f, 1f)
        val ar = (a shr 16) and 0xFF; val ag = (a shr 8) and 0xFF; val ab = a and 0xFF
        val br = (b shr 16) and 0xFF; val bg = (b shr 8) and 0xFF; val bb = b and 0xFF
        val r = (ar + (br - ar) * t).toInt().coerceIn(0, 255)
        val g = (ag + (bg - ag) * t).toInt().coerceIn(0, 255)
        val bl = (ab + (bb - ab) * t).toInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or bl
    }

    /** Minimal dependency-free RGB PNG writer using only `java.util.zip`. */
    private fun writePng(file: File, c: Canvas) {
        val raw = ByteArrayOutputStream(c.h * (1 + c.w * 3))
        for (y in 0 until c.h) {
            raw.write(0)
            val rowOff = y * c.w
            for (x in 0 until c.w) {
                val p = c.px[rowOff + x]
                raw.write((p shr 16) and 0xFF)
                raw.write((p shr 8) and 0xFF)
                raw.write(p and 0xFF)
            }
        }
        val compressed = ByteArrayOutputStream()
        DeflaterOutputStream(compressed).use { it.write(raw.toByteArray()) }

        DataOutputStream(file.outputStream().buffered()).use { out ->
            out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            val ihdr = ByteArrayOutputStream().also { b ->
                DataOutputStream(b).apply { writeInt(c.w); writeInt(c.h); writeByte(8); writeByte(2); writeByte(0); writeByte(0); writeByte(0) }
            }.toByteArray()
            chunk(out, "IHDR", ihdr)
            chunk(out, "IDAT", compressed.toByteArray())
            chunk(out, "IEND", ByteArray(0))
        }
    }

    private fun chunk(out: DataOutputStream, type: String, data: ByteArray) {
        val tag = type.toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply { update(tag); update(data) }.value
        out.writeInt(data.size)
        out.write(tag)
        out.write(data)
        out.writeInt(crc.toInt())
    }
}
