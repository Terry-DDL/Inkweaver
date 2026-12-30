package dev.inkweaver.app.content

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

/** One stroke of the painting that goes on (IW-582): [POINTS] places in the sheet's metres, drawn [from] to [to]. */
internal class PaintStroke(
    val x: FloatArray, val y: FloatArray, val half: Float, val strength: Float, val hand: Boolean = false,
) {
    var from = 0f
    var to = 0f
    val along = FloatArray(x.size).also { for (i in 1 until x.size) it[i] = it[i - 1] + hypot(x[i] - x[i - 1], y[i] - y[i - 1]) }
    val length: Float get() = along.last()

    fun turned() = PaintStroke(x.reversedArray(), y.reversedArray(), half, strength, hand)

    /**
     * How far the brush has come at [s], 0 to 1. An answer that came [answered] seconds ago lets the stroke that was
     * in work finish quickly, and no other one begins.
     */
    fun drawn(s: Float, answered: Float): Float {
        val at = s - answered
        val p = ((at - from) / (to - from)).coerceIn(0f, 1f)
        return if (answered <= 0f || p <= 0f) p else p + (1f - p) * InkAwake.smooth(0f, FINISH, answered)
    }

    companion object {
        const val POINTS = 24
        const val FINISH = 0.4f
    }
}

/** A line that stands in the picture already: a mountain's or the near ground's, or a thread. */
internal class PaintLine(val hill: Int, val nth: Int, val x: FloatArray, val y: FloatArray, val foot: Float)

/**
 * What the brush paints after the mountains, one stroke after the other without a pause: pines on a shoulder, a
 * waterfall, calm water, the far range, clouds, and then finer things. It knows the drawing only by the room it takes,
 * and keeps a fifth of its size of free paper round it. Pure Kotlin.
 */
internal class InkPainting(
    private val start: Float,
    drawing: FloatArray,
    private val lines: List<PaintLine>,
    private val far: List<PaintLine>,
    private val dice: java.util.Random,
) {
    // And the half breadth of a painted stroke beside it.
    private val margin = maxOf(0.04f, 0.2f * maxOf(drawing[1] - drawing[0], drawing[3] - drawing[2])) + 0.01f
    private val keep = floatArrayOf(drawing[0] - margin, drawing[1] + margin, drawing[2] - margin, drawing[3] + margin)
    private val taken = ArrayList<FloatArray>()
    private val main = ArrayList<PaintStroke>()
    private val fine = ArrayList<PaintStroke>()
    private var tipX = 0f
    private var tipY = 0f

    fun plan(): List<PaintStroke> {
        for (line in lines) for (i in line.x.indices) taken += floatArrayOf(line.x[i], line.y[i])
        val side = if (dice.nextBoolean()) 1f else -1f
        val mountains = lines.filter { it.hill < 2 && it.nth == 0 }.sortedBy { if ((it.hill == 0) == (side > 0f)) 0 else 1 }
        val pined = mountains.firstOrNull { pines(it) }
        (mountains.firstOrNull { it !== pined && waterfall(it) }) ?: mountains.any { waterfall(it) }
        // Long calm lines in the empty middle ground, more of them to one side.
        chain(main, scatter(7, 900, 0.5f, 0.68f, -0.62f, keep[2], -0.25f * side, 0.6f, 0.0030f, 0.55f, 0.045f, hand = true))
        chain(main, farRange())
        // Low clouds: long lying lines in the open paper beside and over the mountains.
        chain(main, scatter(5, 900, 0.36f, 0.6f, -0.2f, TOP, 0.2f * side, 0.85f, 0.0026f, 0.42f, 0.05f, hand = true))
        // A drawing that takes nearly all the room leaves only its rim: short lines there, until the brush has enough.
        var tries = 0
        while (main.sumOf { it.length.toDouble() } < LEAST_MAIN && tries++ < 12 && main.size < MOST / 2) {
            chain(main, scatter(6, 400, 0.07f, 0.18f, BOTTOM, TOP, 0f, 1f, 0.0028f, 0.45f, 0.03f) { u, turn -> 0.005f * sin(u * 4f + turn) })
        }
        finer()
        val all = main.take(MOST - 1) + fine.take((MOST - main.size).coerceAtLeast(1))
        // The brush's time is shared out by length, so it never rests and never hurries from one stroke to the next.
        val first = main.take(MOST - 1).size
        timed(all.subList(0, first), start, if (all.size > first) MAIN_END else END)
        timed(all.subList(first, all.size), MAIN_END, END)
        return all
    }

    private fun timed(strokes: List<PaintStroke>, from: Float, to: Float) {
        val whole = strokes.sumOf { it.length.toDouble() }.toFloat()
        var run = 0f
        for (s in strokes) {
            s.from = from + (to - from) * run / whole
            run += s.length
            s.to = from + (to - from) * run / whole
        }
    }

    private fun random(from: Float, to: Float) = from + (to - from) * dice.nextFloat()

    private fun free(x: Float, y: Float): Boolean =
        abs(x) <= WIDE && y >= BOTTOM && y <= TOP && !(x > keep[0] && x < keep[1] && y > keep[2] && y < keep[3])

    /** Whether the place lies in a mountain or in the near ground. */
    private fun inBody(x: Float, y: Float): Boolean = lines.any { line ->
        val top = height(line, x)
        top != null && y < top && (line.hill == 2 || y > line.foot - 0.03f)
    }

    /** The highest place of [line] at [x], or null beside it. */
    private fun height(line: PaintLine, x: Float): Float? {
        var top: Float? = null
        for (c in 0 until line.x.size - 1) {
            val a = line.x[c]; val b = line.x[c + 1]
            if ((x - a) * (x - b) > 0f) continue
            val y = if (abs(b - a) < 1e-6f) maxOf(line.y[c], line.y[c + 1]) else InkAwake.mix(line.y[c], line.y[c + 1], (x - a) / (b - a))
            top = maxOf(top ?: y, y)
        }
        return top
    }

    private fun stroke(half: Float, strength: Float, hand: Boolean = false, at: (Float) -> Pair<Float, Float>): PaintStroke {
        val places = Array(PaintStroke.POINTS) { at(it / (PaintStroke.POINTS - 1f)) }
        return PaintStroke(
            FloatArray(places.size) { places[it].first }, FloatArray(places.size) { places[it].second }, half, strength, hand,
        )
    }

    private fun allFree(s: PaintStroke): Boolean = s.x.indices.all { free(s.x[it], s.y[it]) }

    private fun add(to: MutableList<PaintStroke>, s: PaintStroke) {
        to += s
        tipX = s.x.last(); tipY = s.y.last()
        for (i in s.x.indices) taken += floatArrayOf(s.x[i], s.y[i])
    }

    /** One stroke after the other, each the nearest to where the brush is, from its nearer end. */
    private fun chain(to: MutableList<PaintStroke>, strokes: List<PaintStroke>) {
        val left = strokes.toMutableList()
        while (left.isNotEmpty()) {
            fun off(s: PaintStroke, end: Int) = hypot(s.x[end] - tipX, s.y[end] - tipY)
            val next = left.minBy { minOf(off(it, 0), off(it, PaintStroke.POINTS - 1)) }
            left.remove(next)
            add(to, if (off(next, 0) <= off(next, PaintStroke.POINTS - 1)) next else next.turned())
        }
    }

    /** One pine or two on a shoulder of [mountain]: the trunk in one stroke, then flat needle layers from the top down. */
    private fun pines(mountain: PaintLine): Boolean {
        val summit = mountain.y.max()
        val tall = summit - mountain.foot
        val places = mountain.x.indices.filter {
            val x = mountain.x[it]; val y = mountain.y[it]
            val up = (y - mountain.foot) / tall
            up in 0.25f..0.8f && free(x, y) && free(x - 0.1f, y + 0.15f) && free(x + 0.1f, y + 0.15f) && abs(x) < 0.92f
        }
        if (places.isEmpty()) return false
        val at = places[dice.nextInt(places.size)]
        val lean = if (dice.nextBoolean()) 1f else -1f
        var planted = false
        for (tree in 0..1) {
            val c = if (tree == 0) at else places.firstOrNull { abs(mountain.x[it] - mountain.x[at]) in 0.05f..0.09f } ?: break
            val high = if (tree == 0) random(0.11f, 0.15f) else random(0.065f, 0.085f)
            val x0 = mountain.x[c]; val y0 = mountain.y[c] - 0.008f
            fun trunk(u: Float) = x0 + lean * high * (0.22f * u * u + 0.06f * sin(u * 5f)) to y0 + high * u
            val strokes = ArrayList<PaintStroke>()
            strokes += stroke(0.0058f * (0.6f + 0.4f * high / 0.13f), 0.92f, at = ::trunk)
            var turn = lean
            for (layer in 0 until if (tree == 0) 4 else 3) {
                val (x, y) = trunk(1f - 0.19f * layer)
                // Flat clouds of needles, far wider than the trunk and wider the lower they hang.
                val wide = high * (0.5f + 0.24f * layer) * random(0.85f, 1.15f)
                val shift = turn * wide * 0.18f
                val way = turn
                strokes += stroke(0.0085f * (0.6f + 0.4f * high / 0.13f), 0.8f) { u -> x + shift + way * wide * (u - 0.5f) to y + 0.16f * wide * sin(u * PI.toFloat()) }
                turn = -turn
            }
            if (!strokes.all { allFree(it) }) continue
            for (s in strokes) add(main, s)
            planted = true
        }
        return planted
    }

    /** Two or three thin lines that fall inside [mountain], and where they land a few short rings. */
    private fun waterfall(mountain: PaintLine): Boolean {
        val columns = mountain.x.indices.filter { mountain.y[it] - mountain.foot > 0.13f && free(mountain.x[it], mountain.y[it] - 0.1f) }
        repeat(30) {
            if (columns.isEmpty()) return false
            val c = columns[dice.nextInt(columns.size)]
            val x0 = mountain.x[c]
            val bend = random(-0.025f, 0.025f)
            val count = 2 + dice.nextInt(2)
            val falls = (0 until count).map { k ->
                val x = x0 + 0.017f * k
                val top = (height(mountain, x) ?: mountain.y[c]) - random(0.025f, 0.04f)
                // More than half of the mountain's height.
                val bottom = maxOf(mountain.foot - 0.02f, top - (mountain.y[c] - mountain.foot) * random(0.62f, 0.8f))
                stroke(0.0024f, 0.72f) { u -> x + bend * u * u + 0.003f * sin(u * 9f + k) to InkAwake.mix(top, bottom, u) }
            }
            if (falls.all { allFree(it) && it.length > 0.07f && it.y.first() > it.y.last() }) {
                for (s in falls) add(main, s)
                val x = x0 + bend + 0.017f
                val y = falls.minOf { it.y.last() }
                for (k in 0..2) {
                    val wide = 0.06f + 0.03f * k
                    val ring = stroke(0.0022f, 0.5f) { u -> x + wide * (u - 0.5f) + 0.012f * k to y - 0.014f * (k + 1) - 0.006f * sin(u * PI.toFloat()) }
                    if (allFree(ring)) add(main, ring)
                }
                return true
            }
        }
        return false
    }

    /** Up to [count] level lines in open paper, [gap] clear of all that stands there. */
    private fun scatter(
        count: Int, tries: Int, short: Float, long: Float, low: Float, high: Float, lean: Float, spread: Float,
        half: Float, strength: Float, gap: Float, hand: Boolean = false, shape: (Float, Float) -> Float = { _, _ -> 0f },
    ): List<PaintStroke> {
        val found = ArrayList<PaintStroke>()
        val top = high.coerceIn(low + 0.05f, TOP)
        var n = 0
        while (found.size < count && n++ < tries) {
            val wide = random(short, long)
            val x = (lean + random(-spread, spread)).coerceIn(-WIDE + wide * 0.5f, WIDE - wide * 0.5f)
            val y = random(low, top)
            val turn = random(0f, 6f)
            // A hand's stroke bows once, a little over a hundredth of its length, and only to one side.
            val bow = if (hand) wide * (0.011f + 0.008f * (turn / 6f)) * (if (turn >= 3f) 1f else -1f) else 0f
            val s = stroke(half, strength, hand) { u ->
                x + wide * (u - 0.5f) to y + if (hand) bow * sin(u * PI.toFloat()) else shape(u, turn)
            }
            val open = s.x.indices.all { i ->
                free(s.x[i], s.y[i]) && !inBody(s.x[i], s.y[i]) && taken.none { abs(it[0] - s.x[i]) < gap && abs(it[1] - s.y[i]) < gap }
            }
            if (!open) continue
            found += s
            for (i in s.x.indices) taken += floatArrayOf(s.x[i], s.y[i])
        }
        return found
    }

    /** The far ridges, each as one long stroke over the whole width of its side, above what stands nearer. */
    private fun farRange(): List<PaintStroke> {
        val found = ArrayList<PaintStroke>()
        for (ridge in far) {
            val raised = FloatArray(ridge.x.size) { c ->
                val x = ridge.x[c]
                val nearer = lines.filter { it.hill == ridge.hill || it.hill == 2 }.mapNotNull { height(it, x) }
                maxOf(ridge.y[c], (nearer.maxOrNull() ?: -1f) + 0.02f)
            }
            // Softened, so that it does not trace the outline below it.
            val clear = FloatArray(raised.size) { c ->
                val from = maxOf(0, c - 7); val to = minOf(raised.size - 1, c + 7)
                maxOf(ridge.y[c], (from..to).sumOf { raised[it].toDouble() }.toFloat() / (to - from + 1))
            }
            val run = ArrayList<Int>()
            fun end() {
                if (run.size > 1) {
                    val xs = FloatArray(run.size) { ridge.x[run[it]] }
                    val ys = FloatArray(run.size) { clear[run[it]] }
                    val s = stroke(0.0034f, 0.45f) { u ->
                        val at = u * (run.size - 1)
                        val low = at.toInt().coerceAtMost(run.size - 2)
                        InkAwake.mix(xs[low], xs[low + 1], at - low) to InkAwake.mix(ys[low], ys[low + 1], at - low)
                    }
                    if (s.length > 0.05f) found += s
                }
                run.clear()
            }
            for (c in ridge.x.indices) {
                if (free(ridge.x[c], clear[c])) run += c else end()
            }
            end()
        }
        return found
    }

    /** After the picture stands: grass on the near ground, moss on the flanks, short ripples; each small and pale. */
    private fun finer() {
        val small = ArrayList<PaintStroke>()
        for (ground in lines.filter { it.hill == 2 }) repeat(6) {
            val c = dice.nextInt(ground.x.size)
            val x = ground.x[c]; val y = ground.y[c]
            val blades = (-1..1).map { k ->
                val high = random(0.022f, 0.045f)
                stroke(0.0024f, 0.65f) { u -> x + 0.008f * k + k * 0.45f * high * u * u to y + high * u }
            }
            if (blades.all { allFree(it) }) small += blades
        }
        for (mountain in lines.filter { it.hill < 2 && it.nth == 0 }) repeat(9) {
            val c = dice.nextInt(mountain.x.size)
            val x = mountain.x[c] + random(-0.01f, 0.01f)
            val y = mountain.y[c] - random(0.012f, 0.03f)
            val dab = stroke(0.0045f, 0.6f) { u -> x + 0.018f * u to y - 0.005f * u }
            if (y > mountain.foot && allFree(dab)) small += dab
        }
        chain(fine, small)
        var tries = 0
        while (fine.sumOf { it.length.toDouble() } < LEAST_FINE && tries++ < 6) {
            chain(fine, scatter(7, 300, 0.035f, 0.1f, BOTTOM, keep[2], 0f, 0.9f, 0.0022f, 0.42f, 0.022f) { u, _ -> -0.005f * sin(u * PI.toFloat()) })
            if (fine.sumOf { it.length.toDouble() } >= LEAST_FINE) break
            chain(fine, scatter(5, 300, 0.035f, 0.1f, BOTTOM, TOP, 0f, 1f, 0.0022f, 0.4f, 0.022f) { u, _ -> 0.004f * sin(u * PI.toFloat()) })
        }
    }

    companion object {
        /**
         * By this second ridges and near ground are drawn and the painting goes on; a drawing that shows less of them
         * lets it begin sooner, but not before [EARLIEST]. Then the finished picture, and the last stroke.
         */
        const val FROM = 20f
        const val EARLIEST = 16f
        const val MAIN_END = 60f
        const val END = 75f
        const val MOST = 150
        /** Inside the eighty degrees before the visitor. */
        const val WIDE = 1.05f
        private const val BOTTOM = -0.72f
        private const val TOP = 0.56f
        private const val LEAST_MAIN = 3.0
        private const val LEAST_FINE = 1.1
    }
}
