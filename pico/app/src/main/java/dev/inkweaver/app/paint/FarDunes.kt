package dev.inkweaver.app.paint

import dev.inkweaver.app.form.CancelCheck
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * The horizon of the painted desert: three ranges of great dunes instead of the blue-green mountains of [Ridges]. Each
 * dune is one sheet that a winding crest divides into a lit and a shaded side. The feet dissolve like those of the
 * mountains, so draw the batches in order, farthest first.
 */
internal object FarDunes {
    private class Range(val radius: Float, val height: Float, val strength: Float, val count: Int, val lines: Int)

    private val RANGES = listOf(Range(150f, 27f, 0.5f, 8, 0), Range(106f, 17f, 0.72f, 9, 5), Range(68f, 9.5f, 0.94f, 10, 8))
    private const val ROWS = 14

    private val SUN = Painter.rgb(0xf9eac4)
    private val SHADE = Painter.rgb(0x9b6852)
    private val FOOT = Painter.rgb(0xe6cfa0)
    private val LINE = Painter.rgb(0x553528)
    private val RIPPLE = Painter.rgb(0xc89f6e)

    fun build(palette: MoodPalette, place: PlacePlan, seed: Long, cancel: CancelCheck): List<PaintedBatch> = RANGES.mapIndexedNotNull { n, range ->
        val out = BatchBuffer(PaintTexture.GRAIN, PaintLayer.RIDGES, transparent = true, twoSided = true)
        val dice = Dice(seed * 37 + n * 853 + 3); val sheet = Sheet(out, range, palette, place.sunAzimuth); val start = dice.range(0f, TURN)
        val dunes = List(range.count) { i ->
            // A high dune, then lower ones that leave the range behind in view.
            val rank = when (i % 3) { 0 -> dice.range(0.8f, 1f); 1 -> dice.range(0.42f, 0.6f); else -> dice.range(0.55f, 0.74f) }
            Dune(start + (i + dice.range(-0.3f, 0.3f)) * TURN / range.count, range.height * place.horizonScale * rank, dice.range(2.3f, 3.1f), dice.range(1.7f, 2.6f), dice.range(0f, 6f), dice.range(0.45f, 0.72f) * dice.sign())
        }
        for (d in dunes.sortedByDescending { it.height }) { cancel.check(); sheet.paint(d, dice) }
        out.build()
    }

    /** [left] and [right] are the widths of the two sides, as multiples of the height. */
    private class Dune(val at: Float, val height: Float, val left: Float, val right: Float, val phase: Float, val sway: Float) {
        /** Outline at [t] from the rounded summit (0) to the foot (1), in units of the height (soft rolling dunes, IW-74 PM #2). */
        fun edge(t: Float, side: Float) = (if (side < 0) -left else right) * sin(t * PI.toFloat() * 0.5f).pow(0.85f) * (1 + 0.03f * sin(t * 5 + phase))

        /** Gentle central ridge strictly inside the dune silhouette so crests never overhang like fins. */
        fun crest(t: Float): Float { val k = sway * 0.30f * sin(t * 2.6f + phase * 0.2f) * t; return if (k < 0) -k * edge(t, -1f) else k * edge(t, 1f) }
    }

    private class Sheet(val out: BatchBuffer, val range: Range, palette: MoodPalette, private val sunAz: Float) {
        private val paper = Painter.rgb(palette.paper); private val inkPaper = Painter.rgb(palette.inkPaper); private val tone = Painter.rgb(palette.tone)

        /** A vertex [x] metres beside the middle of a dune. [dark] is its tone in ink. */
        private fun vertex(d: Dune, x: Float, y: Float, c: FloatArray, dark: Float, alpha: Float): Int {
            val a = d.at + x / range.radius
            val color = FloatArray(4) { if (it < 3) Painter.linear(Painter.mix(paper[it], c[it] * tone[it], range.strength)) else alpha }
            val ink = FloatArray(4) { if (it < 3) Painter.linear(Painter.mix(inkPaper[it], Painter.INK[it], dark * range.strength)) else alpha }
            return out.vertex(floatArrayOf(sin(a) * range.radius, y, -cos(a) * range.radius), 0, a * range.radius, y, Paint(color, ink))
        }

        fun paint(d: Dune, dice: Dice) {
            // Each dune is lit on the side that looks toward the sun or moon.
            val sunSide = if (sin(sunAz - d.at) >= 0f) 1f else -1f
            for (side in floatArrayOf(-1f, 1f)) {
                var last = IntArray(0)
                for (r in 0..ROWS) {
                    val t = (r / ROWS.toFloat()).pow(1.3f); val y = d.height * (1 - t); val fade = Painter.step(1f, 0.55f, t)
                    val lit = side == sunSide
                    val top = if (lit) SUN else SHADE; val low = Painter.step(0.35f, 1f, t)
                    val now = IntArray(3) { k ->
                        val x = Painter.mix(d.crest(t), d.edge(t, side), k / 2f)
                        val c = FoliageBuilder.blend(top, FOOT, low * (if (lit) 0.8f else 0.6f) + k * 0.1f)
                        vertex(d, x * d.height, y, c, if (lit) 0.03f else 0.34f * (1 - low * 0.6f), fade)
                    }
                if (r > 0) for (k in 1..2) {
                    if (side < 0) {
                        out.triangle(last[k - 1], last[k], now[k])
                        out.triangle(last[k - 1], now[k], now[k - 1])
                    } else {
                        // Keep right-side dune faces wound toward the viewer so back-face culling never slices the crest in half (IW-74 PM #2).
                        out.triangle(last[k - 1], now[k], last[k])
                        out.triangle(last[k - 1], now[k - 1], now[k])
                    }
                }
                last = now
            }
        }
        // Soft sunlit ridge suggestion instead of a hard dark outline (IW-74 PM #2).
        stroke(d, 0.06f, 0.58f, 0.0010f, RIPPLE, 0.16f, d::crest)
        // Lines that the wind has drawn over the lit side.
        repeat(range.lines) { val k = dice.range(0.2f, 0.85f); val from = dice.range(0.22f, 0.5f); stroke(d, from, from + dice.range(0.14f, 0.26f), 0.0008f, RIPPLE, 0.22f) { t -> Painter.mix(d.crest(t), d.edge(t, sunSide), k + 0.2f * (t - from)) } }
    }

    /** A line that swells and thins, [wide] as a fraction of the distance. */
    private inline fun stroke(d: Dune, from: Float, to: Float, wide: Float, col: FloatArray = LINE, dark: Float = 0.2f, at: (Float) -> Float) {
        var a = -1; var b = -1; val steps = 8
        for (i in 0..steps) {
            val s = i / steps.toFloat(); val t = Painter.mix(from, to, s); val x = at(t) * d.height; val y = d.height * (1 - t); val w = range.radius * wide * (0.25f + sin(s * PI.toFloat()).coerceAtLeast(0f)); val alpha = 0.26f * (1 - s * s)
                val p = vertex(d, x, y + w * 0.6f, col, dark, alpha); val q = vertex(d, x, y - w * 0.6f, col, dark, alpha)
                if (i > 0) { out.triangle(a, b, q); out.triangle(a, q, p) }
                a = p; b = q
            }
        }
    }

    private const val TURN = 2 * PI.toFloat()
}
