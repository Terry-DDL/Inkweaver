package dev.inkweaver.app.paint

import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.Ridge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Three far ranges around the viewer. Each range is a crowd of single painted mountains that overlap like
 * layers of paper: an ink crest, an azurite top, malachite slopes with long brush strokes, and a foot that
 * dissolves into mist. The feet are transparent, so draw the batches in order, farthest first.
 */
internal object Ridges {
    /** Upper bound for all three ranges, before [detail] lowers it. */
    const val TRIANGLES = 16_000

    private class Range(val radius: Float, val height: Float, val strength: Float, val count: Int, val strokes: Int)

    /** [spread] is half the width of a mountain relative to its height, [height] scales the range. */
    private class Look(val height: Float, val spread: Float, val crowd: Float, val ochre: Float, val fold: Float)

    /** Debug-only sample switch for IW-113 (`orig` | `a` | `b` | `c`); always `orig` in production. */
    @Volatile var sampleVariant: String = "orig"

    private val RANGES = listOf(
        Range(150f, 50f, 0.56f, 10, 12),
        Range(106f, 29f, 0.76f, 11, 16),
        Range(68f, 14f, 0.97f, 11, 18),
    )

    // Sample A: more ranges behind each other, each progressively paler, exact original colours.
    private val RANGES_A = listOf(
        Range(188f, 66f, 0.30f, 9, 10),
        Range(158f, 52f, 0.44f, 10, 12),
        Range(128f, 38f, 0.58f, 10, 14),
        Range(98f, 25f, 0.76f, 11, 16),
        Range(66f, 14f, 0.96f, 11, 18),
    )

    private fun look(style: Ridge) = when (style) {
        Ridge.PEAKS -> Look(1f, 1.95f, 1f, 0f, 0.75f)
        Ridge.HILLS -> Look(0.68f, 3.3f, 0.9f, 0.05f, 0.35f)
        Ridge.DUNES -> Look(0.5f, 5f, 0.8f, 0.8f, 0.5f)
        Ridge.KARST -> Look(1.5f, 0.66f, 1.3f, 0f, 1f)
    }

    private val AZURITE = floatArrayOf(0.09f, 0.34f, 0.55f)
    private val MALACHITE = floatArrayOf(0.34f, 0.62f, 0.46f)
    private val OCHRE = floatArrayOf(0.82f, 0.66f, 0.42f)
    private val LINE = floatArrayOf(0.07f, 0.17f, 0.25f)

    /** @param detail 1 for full density, less when the picture is over budget. */
    fun build(
        style: Ridge, palette: MoodPalette, seed: Long, detail: Float = 1f,
        cancel: CancelCheck = CancelCheck.NEVER,
        place: PlacePlan = PlacePlan.of(seed, palette.mood),
    ): List<PaintedBatch> {
        val activeRanges = if (sampleVariant == "a") RANGES_A else RANGES
        return activeRanges.mapIndexedNotNull { n, range ->
            val out = BatchBuffer(PaintTexture.GRAIN, PaintLayer.RIDGES, transparent = true)
            RangePainter(out, range, look(style), style, palette, seed, Dice(seed * 31 + n * 977 + 5), detail, cancel, place, activeRanges.size).run()
            out.build()
        }
    }

    private class Mountain(
        val at: Float, val height: Float, val half: Float, val seed: Int, val tops: List<Top>,
        val character: Int, val lean: Float,
    )

    /** One summit inside a mountain: place and width in units of the mountain's half width. */
    private class Top(val at: Float, val height: Float, val left: Float, val right: Float)

    private class RangePainter(
        val out: BatchBuffer, val range: Range, val look: Look, val style: Ridge, palette: MoodPalette,
        val seed: Long, val dice: Dice, val detail: Float, val cancel: CancelCheck, val place: PlacePlan,
        val rangeCount: Int = RANGES.size,
    ) {
        val paper = Painter.rgb(palette.paper)
        val inkPaper = Painter.rgb(palette.inkPaper)
        val tone = Painter.rgb(palette.tone)
        val full = range.height * look.height * place.horizonScale
        /** Mountains stay low toward the sun or moon, so that it is never hidden, and their rims there are warm. */
        val sunAz = place.sunAzimuth

        /** The sun warms the rims that face it; the moon only silvers them. */
        val rim = if (WorldLight.isNight(palette)) floatArrayOf(0.80f, 0.88f, 1.00f) else floatArrayOf(0.98f, 0.90f, 0.72f)

        // Under water the ranges are dim rocks, each paler than the one before it, without gold or bright crests.
        val sea = palette.water != null
        val strength = range.strength * if (sea) 0.6f else 1f
        val isB = sampleVariant == "b" && !sea
        val foot = if (sea) floatArrayOf(0.24f, 0.46f, 0.46f) else OCHRE
        val middle = if (sea) floatArrayOf(0.15f, 0.40f, 0.43f) else MALACHITE
        val peak = when {
            sea -> floatArrayOf(0.09f, 0.29f, 0.44f)
            isB -> floatArrayOf(0.04f, 0.26f, 0.50f) // deeper blue-green at the crest
            else -> AZURITE
        }
        val sparkle = if (sea) 0.4f else 1f

        val count = max(5, (range.count * look.crowd).toInt())
        val strokes = (range.strokes * detail).toInt()
        val rows = if (detail > 0.7f) ROWS else ROWS_COARSE

        /** Whatever the strokes leave of the budget goes into the width of the mountains. */
        val columns = max(8, ((TRIANGLES * detail / rangeCount / count - strokes * 5 - 10) / (2 * (rows.size - 1))).toInt())

        fun run() {
            val mountains = ArrayList<Mountain>()
            val start = dice.range(0f, 2 * PI.toFloat())
            val phase = dice.range(0f, 3f)
            for (i in 0 until count) {
                val at = start + (i + dice.range(-0.32f, 0.32f)) * 2 * PI.toFloat() / count
                // Every third mountain leads, its neighbours follow, and the rest leave a gap for the range behind.
                val rank = when (((i + phase).toInt()) % 3) { 0 -> dice.range(0.82f, 1f); 1 -> dice.range(0.46f, 0.66f); else -> dice.range(0.26f, 0.44f) }
                val sun = abs(wrap(at - sunAz))
                // The ranges part a little where the plan opens the view.
                val open = Painter.mix(0.68f, 1f, Painter.step(0.1f, 0.45f, abs(wrap(at - place.openingAngle))))
                val height = full * rank * open * Painter.mix(0.55f, 1f, Painter.step(0.12f, 0.5f, sun))
                val character = (i + (dice.next() * 4).toInt()) % 4
                val widthBias = when (character) { 0 -> 0.82f; 1 -> 1.12f; 2 -> 1.18f; else -> 0.96f }
                val half = height * look.spread * widthBias * dice.range(0.9f, 1.25f) + full * look.spread * 0.18f
                val lean = if (character == 3) dice.sign() * dice.range(0.14f, 0.24f) else dice.range(-0.04f, 0.04f)
                mountains.add(Mountain(at, height, half, (dice.next() * 10000).toInt(), tops(character), character, lean))
            }
            // Tall ones stand behind low ones.
            mountains.sortByDescending { it.height }
            mountains.forEachIndexed { i, m -> cancel.check(); paint(m, range.radius * (1.04f - 0.08f * i / count)) }
        }

        fun tops(character: Int): List<Top> {
            val side = dice.sign()
            return when (style) {
                Ridge.PEAKS -> when (character) {
                    // 0: needle spire with flanking shoulder; 1: stepped table; 2: twin-peak saddle; 3: leaning cliff.
                    0 -> listOf(
                        Top(dice.range(-0.14f, 0.14f), 1f, dice.range(0.42f, 0.56f), dice.range(0.42f, 0.56f)),
                        Top(side * dice.range(0.32f, 0.44f), dice.range(0.48f, 0.66f), 0.36f, 0.42f),
                        Top(-side * dice.range(0.44f, 0.58f), dice.range(0.26f, 0.40f), 0.34f, 0.32f),
                    )
                    1 -> listOf(
                        Top(dice.range(-0.12f, 0.12f), 0.96f, dice.range(0.58f, 0.72f), dice.range(0.58f, 0.72f)),
                        Top(side * dice.range(0.44f, 0.56f), dice.range(0.50f, 0.68f), 0.34f, 0.38f),
                        Top(-side * dice.range(0.46f, 0.60f), dice.range(0.32f, 0.46f), 0.34f, 0.36f),
                    )
                    2 -> listOf(
                        Top(-side * dice.range(0.24f, 0.36f), 1f, dice.range(0.48f, 0.60f), dice.range(0.54f, 0.66f)),
                        Top(side * dice.range(0.26f, 0.38f), dice.range(0.72f, 0.88f), dice.range(0.50f, 0.62f), dice.range(0.46f, 0.58f)),
                        Top(side * dice.range(0.54f, 0.68f), dice.range(0.30f, 0.44f), 0.32f, 0.32f),
                    )
                    else -> listOf(
                        Top(side * dice.range(0.08f, 0.22f), 1f, if (side > 0) 0.76f else 0.40f, if (side > 0) 0.40f else 0.76f),
                        Top(-side * dice.range(0.34f, 0.48f), dice.range(0.48f, 0.66f), 0.42f, 0.42f),
                        Top(side * dice.range(0.48f, 0.62f), dice.range(0.26f, 0.40f), 0.30f, 0.34f),
                    )
                }
                Ridge.HILLS -> listOf(
                    Top(side * dice.range(0f, 0.25f), 1f, 0.75f, 0.75f),
                    Top(-side * dice.range(0.35f, 0.5f), dice.range(0.5f, 0.75f), 0.5f, 0.5f),
                )
                // The wind side rises slowly and the lee side falls steeply.
                Ridge.DUNES -> listOf(
                    if (side > 0) Top(dice.range(0.2f, 0.45f), 1f, 1.2f, 0.42f) else Top(-dice.range(0.2f, 0.45f), 1f, 0.42f, 1.2f),
                )
                Ridge.KARST -> listOf(
                    Top(dice.range(-0.2f, 0.1f), 1f, dice.range(0.4f, 0.6f), dice.range(0.4f, 0.6f)),
                    Top(side * dice.range(0.36f, 0.5f), dice.range(0.55f, 0.85f), dice.range(0.24f, 0.4f), dice.range(0.24f, 0.4f)),
                    Top(-side * dice.range(0.45f, 0.62f), dice.range(0.25f, 0.6f), 0.28f, 0.28f),
                )
            }
        }

        /** Height of the skyline of [m] at [u] in -1..1, as a fraction of its height. */
        fun skyline(m: Mountain, u: Float): Float {
            var h = 0f
            for ((idx, t) in m.tops.withIndex()) {
                val d = u - t.at
                val x = min(1f, abs(d) / (if (d < 0) t.left else t.right))
                val v = when (style) {
                    Ridge.PEAKS -> when {
                        m.character == 1 && idx == 0 -> (1f - x.pow(3.4f)).pow(0.75f) // table cliff plateau
                        m.character == 0 -> (1 - x).pow(1.7f) * 0.75f + (1 - x * x) * (1 - x) * 0.25f // needle spire
                        else -> (1 - x).pow(1.45f) * 0.8f + (1 - x * x) * (1 - x) * 0.2f
                    }
                    Ridge.HILLS -> (0.5f + 0.5f * cos(x * PI.toFloat())).pow(0.9f)
                    Ridge.DUNES -> (1 - x) * (1 - x) * (1 + 1.1f * x)
                    Ridge.KARST -> (1 - x.pow(1.9f)).pow(1.15f)
                }
                h = max(h, t.height * v)
            }
            val rough = when (style) { Ridge.PEAKS -> 0.44f; Ridge.HILLS -> 0.12f; Ridge.DUNES -> 0.03f; Ridge.KARST -> 0.28f }
            val teeth = if (style == Ridge.PEAKS) 6.5f else 3.7f
            val n = Noise.ridged(u * teeth + 40, 0.5f, m.seed, 4)
            // Taper to nothing at both ends, so that a mountain has no cut side.
            return h * (1 - rough + rough * 1.25f * n) * Painter.step(1f, 0.82f, abs(u))
        }

        fun paint(m: Mountain, radius: Float) {
            val line = radius * 0.0021f
            val at = columnsOf(m)
            val crest = FloatArray(columns + 1) { skyline(m, at[it]) * m.height }
            var previous = IntArray(rows.size)
            for (i in 0..columns) {
                val u = at[i]
                val h = crest[i]
                val a = max(i - 1, 0); val b = min(i + 1, columns)
                val slope = (crest[b] - crest[a]) / ((at[b] - at[a]) * m.half)
                val press = 0.5f + 1.1f * Noise.value(u * 6 + 3, m.seed * 0.37f, 1.5f)
                val now = IntArray(rows.size) { r ->
                    val y = when (r) {
                        0 -> h
                        1 -> max(h - line * press * (1 + abs(slope) * 0.6f), h * 0.6f)
                        else -> h * (1 - rows[r])
                    }
                    val uShift = u + m.lean * (y / max(m.height, 1f)).pow(1.3f)
                    vertex(m, radius, uShift, y, h, if (r == 0) 0.85f else 0f)
                }
                if (i > 0) for (r in 0 until rows.size - 1) {
                    out.triangle(previous[r], previous[r + 1], now[r + 1])
                    out.triangle(previous[r], now[r + 1], now[r])
                }
                previous = now
            }
            repeat(strokes) { stroke(m, radius * 0.998f) }
            if (!sea && style != Ridge.DUNES && range.radius < 80f) {
                // Crisp moss dots along the nearest horizon range shoulders.
                repeat((5 * detail).toInt()) { mossDot(m, radius * 0.997f) }
            }
        }

        private fun mossDot(m: Mountain, radius: Float) {
            val u = dice.range(-0.62f, 0.62f)
            val h = skyline(m, u) * m.height
            if (h < m.height * 0.25f) return
            val y = h * dice.range(0.72f, 0.98f)
            val uShift = u + m.lean * (y / max(m.height, 1f)).pow(1.3f)
            val rw = radius * dice.range(0.0045f, 0.0085f) / m.half
            val rh = radius * dice.range(0.0030f, 0.0055f)
            val c = floatArrayOf(0.08f, 0.22f, 0.20f)
            val alpha = mist(m, uShift, y) * 0.55f
            if (alpha < 0.1f) return
            val v0 = add(m, radius, uShift - rw, y, c, 0.92f * strength, alpha)
            val v1 = add(m, radius, uShift, y + rh, c, 0.90f * strength, alpha)
            val v2 = add(m, radius, uShift + rw, y, c, 0.92f * strength, alpha)
            val v3 = add(m, radius, uShift, y - rh, c, 0.90f * strength, alpha)
            out.triangle(v0, v1, v2); out.triangle(v0, v2, v3)
        }

        /** A third of the columns are even, for the wash. The others go where the skyline bends most. */
        fun columnsOf(m: Mountain): FloatArray {
            val fine = FloatArray(FINE + 1) { skyline(m, it * 2f / FINE - 1) }
            val picked = sortedSetOf<Int>()
            for (i in 0..columns / 3) picked.add(i * FINE / (columns / 3))
            while (picked.size < columns + 1) {
                var best = -1
                var worst = -1f
                var a = 0
                for (b in picked) {
                    for (i in a + 1 until b) {
                        val straight = fine[a] + (fine[b] - fine[a]) * (i - a) / (b - a)
                        val miss = abs(fine[i] - straight)
                        if (miss > worst) { worst = miss; best = i }
                    }
                    a = b
                }
                picked.add(best)
            }
            return picked.map { it * 2f / FINE - 1 }.toFloatArray()
        }

        /** Folds that run down from the crest: which side of a fold the light reaches, -1 to 1. */
        fun fold(m: Mountain, u: Float, y: Float): Float {
            val fall = 1 - y / m.height
            // Folds fan out from the summit.
            val top = m.tops[0].at
            val x = top + (u - top) / (0.45f + 0.75f * fall)
            fun f(v: Float) = Noise.ridged(v * 2.6f + 7, fall * 0.7f, m.seed + 77, 2)
            return ((f(x + 0.05f) - f(x - 0.05f)) * 3.4f * look.fold).coerceIn(-1f, 1f)
        }

        fun vertex(m: Mountain, radius: Float, u: Float, y: Float, crest: Float, ink: Float): Int {
            val hue = FloatArray(3)
            val high = y / m.height
            val n1 = Noise.cloud(u * 3.2f + 3, high * 2.1f, m.seed * 0.71f) - 0.5f
            val n2 = Noise.cloud(u * 2.6f + 9, high * 2.6f, m.seed * 0.31f) - 0.5f
            val local = y / max(crest, m.height * 0.12f)
            val rise = Painter.mix(high, local, 0.55f)
            val green = Painter.step(0.04f, 0.34f, rise + n1 * 0.4f) * (1 - look.ochre * 0.7f)
            val blue = Painter.step(0.42f, 0.86f, rise + n2 * 0.75f) * (1 - look.ochre * 0.35f)
            val light = fold(m, u, y) + (Noise.cloud(u * 4, high * 3, m.seed + 0.5f) - 0.5f) * 0.45f
            val sunRim = Painter.step(0.25f, 0.90f, cos(m.at - sunAz)) * Painter.step(0.55f, 0.95f, rise) * 0.24f * sparkle
            for (k in 0..2) {
                val baseFoot = when {
                    sea || style == Ridge.DUNES -> foot[k]
                    isB -> Painter.mix(middle[k], foot[k], 0.52f) // warm breath of ochre at the foot
                    else -> Painter.mix(middle[k], foot[k], 0.25f)
                }
                var c = Painter.mix(Painter.mix(baseFoot, middle[k], green), peak[k], blue)
                c *= Painter.mix(1f, floatArrayOf(0.82f, 0.86f, 0.91f)[k], Painter.step(0.05f, -0.75f, light))
                c = Painter.mix(c, min(1f, c * 1.18f + 0.08f), Painter.step(0.1f, 0.9f, light) * 0.52f * sparkle)
                // A lit edge on the ridges on the side facing the light (IW-87).
                c = Painter.mix(c, max(c, rim[k]), sunRim)
                hue[k] = Painter.mix(paper[k], c * tone[k], strength)
                hue[k] = Painter.mix(hue[k], LINE[k], ink * strength * sparkle)
            }
            val shade = 0.28f + 0.30f * blue + 0.16f * Painter.step(0.1f, -0.7f, light)
            return add(m, radius, u, y, hue, Painter.mix(shade, 0.95f, ink * sparkle) * strength, mist(m, u, y))
        }

        /** Clear above, gone at the foot with a generous feathered mist edge so hills melt into the ground (IW-64 PM #4). */
        fun mist(m: Mountain, u: Float, y: Float): Float {
            val depth = if (isB) (0.28f * full + 0.54f * m.height) else (0.18f * full + 0.42f * m.height)
            val wisp = Noise.cloud(u * 2.3f + 5, y / full * 2, m.seed * 0.17f) - 0.5f
            return Painter.step(0f, 1f, y / depth + wisp * 0.55f * min(1f, y / depth))
        }

        fun add(m: Mountain, radius: Float, u: Float, y: Float, c: FloatArray, tone: Float, alpha: Float): Int {
            val a = m.at + u * m.half / radius
            val x = sin(a) * radius
            val z = -cos(a) * radius
            val color = FloatArray(4) { if (it < 3) Painter.linear(c[it]) else alpha }
            val ink = FloatArray(4) { if (it < 3) Painter.linear(Painter.mix(inkPaper[it], Painter.INK[it], tone.coerceIn(0f, 1f))) else alpha }
            return out.vertex(floatArrayOf(x, y, z), 0, a * radius, y, Paint(color, ink))
        }

        /** One long texture stroke, starting under the crest and following the slope down. */
        fun stroke(m: Mountain, radius: Float) {
            val top = m.tops[(dice.next() * dice.next() * m.tops.size).toInt()]
            var u = top.at + dice.range(-0.75f, 0.75f) * (if (dice.next() < 0.5f) top.left else top.right)
            val crest = skyline(m, u) * m.height
            var y = crest * dice.range(0.62f, 0.96f)
            val lean = (u - top.at).let { if (it < 0) -1f else 1f } * dice.range(0.3f, 1f) * look.spread * 0.75f
            val long = m.height * dice.range(0.16f, 0.42f)
            val wide = radius * dice.range(0.0007f, 0.0016f)
            val weight = dice.range(0.14f, 0.28f)
            if (crest < m.height * 0.2f) return
            var left = -1
            var right = -1
            for (i in 0..3) {
                val t = i / 3f
                val body = STROKE[i]
                val alpha = mist(m, u, y) * weight * (1 - t * t)
                if (i == 0) {
                    left = add(m, radius, u, y, tint(y / m.height), 0.8f * strength, alpha)
                    right = left
                } else {
                    val w = wide * body / m.half
                    val a = add(m, radius, u - w, y, tint(y / m.height), 0.8f * strength, alpha)
                    val b = add(m, radius, u + w, y, tint(y / m.height), 0.8f * strength, alpha)
                    out.triangle(left, a, b)
                    if (i > 1) out.triangle(left, b, right)
                    left = a; right = b
                }
                y -= long / 3
                u += lean * long / 3 / m.half * (1 + t)
                y = min(y, skyline(m, u) * m.height * 0.97f)
                if (y <= 0f) return
            }
        }

        fun tint(high: Float) = FloatArray(3) {
            val mineral = Painter.mix(MALACHITE[it], peak[it], Painter.step(0.25f, 0.75f, high)) * tone[it]
            Painter.mix(paper[it], mineral, strength * 0.75f)
        }

        fun wrap(a: Float): Float {
            val t = (a % (2 * PI.toFloat()) + 3 * PI.toFloat()) % (2 * PI.toFloat())
            return t - PI.toFloat()
        }
    }

    private const val FINE = 160
    private val ROWS = floatArrayOf(0f, 0f, 0.13f, 0.3f, 0.52f, 0.76f, 1f)
    private val ROWS_COARSE = floatArrayOf(0f, 0f, 0.25f, 0.6f, 1f)
    private val STROKE = floatArrayOf(0f, 1f, 0.8f, 0.12f)
}
