package dev.inkweaver.app.content

import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.paint.InkPiece
import dev.inkweaver.app.paint.InkShape
import dev.inkweaver.app.paint.PaperPlaceTones
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

internal enum class Written { RANGE, PINE, PAVILION, REEDS, BOAT, GEESE, BLOSSOMS, WATER, WASH }

/**
 * One brushstroke of the world (IW-232, IW-240): it begins at [atSec] of the writing and takes [seconds]. [path] holds
 * pairs of azimuth (from straight ahead, right positive) and elevation in radians about the eye; [wide] is its greatest
 * half width there. It belongs to the thing number [thing], which draws back to [depth] times as far once it stands.
 */
internal class Brushstroke(
    val kind: Written, val thing: Int, val atSec: Float, val seconds: Float, val path: FloatArray, val wide: Float, val rgb: Int,
    val alpha: Float, val depth: Float,
) {
    val endSec: Float get() = atSec + seconds

    /** How wide it is at [u] of its way: it sets down, swells and leaves thin. */
    fun width(u: Float): Float = wide * (0.3f + 0.7f * sin(PI.toFloat() * (0.12f + 0.76f * u.coerceIn(0f, 1f)))) * (1f - 0.88f * smoothstep(0.7f, 1f, u))
}

/**
 * The landscape that is written, thing by thing: ranges with their texture strokes, pines with needles, a pavilion in
 * eight strokes, blossoms on a branch, water, a boat, reeds and geese. Where the person's lines hang nothing is written.
 * Its colour is laid in when the lines stand, as the paper draws back. Pure Kotlin.
 */
internal object BrushPlan {
    private const val FIRST_SEC = 0.4f
    /** The lines of the landscape are written in this time, and the colours from [WASH_SEC] on. */
    private const val LINES_SEC = 21f
    private const val WASH_SEC = 19f
    private const val WASH_SPAN_SEC = 9f
    private const val LATE_BIRDS = 7

    /** The writing is over when this has passed. */
    const val END_SEC = 31f

    private const val INK = 0x22201C
    private const val DEEP = 0x34342F
    private const val PALE = 0x66706C
    private const val WOOD = 0x3B3027

    /** A stroke before it has its time. */
    private class Draft(val path: FloatArray, val wide: Float, val rgb: Int, val alpha: Float)

    private class Thing(val kind: Written, val depth: Float) {
        val strokes = ArrayList<Draft>()
    }

    /** Draws in a thing's own measure about ([az], [el]); [flip] turns it left for right. */
    private class Hand(val thing: Thing, val az: Float, val el: Float, val flip: Float) {
        fun stroke(wide: Float, rgb: Int, alpha: Float, points: Int, at: (Float) -> Pair<Float, Float>) {
            val path = FloatArray(points * 2)
            for (p in 0 until points) {
                val (x, y) = at(p.toFloat() / (points - 1))
                path[p * 2] = az + flip * x
                path[p * 2 + 1] = el + y
            }
            thing.strokes += Draft(path, wide, rgb, alpha)
        }

        /** A straight stroke that sags by [bow]. */
        fun line(x0: Float, y0: Float, x1: Float, y1: Float, wide: Float, rgb: Int = INK, alpha: Float = 0.92f, bow: Float = 0f) =
            stroke(wide, rgb, alpha, 7) { u -> x0 + (x1 - x0) * u to y0 + (y1 - y0) * u - bow * sin(PI.toFloat() * u) }
    }

    /** The strokes of one way in, in the order they are written: the far land, then what stands in it, then colour. */
    fun strokes(seed: Int): List<Brushstroke> {
        val random = Random(seed * 7919L + 23L)
        fun next(from: Float, to: Float) = from + (to - from) * random.nextFloat()
        val things = ArrayList<Thing>()
        val washes = ArrayList<Thing>()
        val flip = if (random.nextBoolean()) 1f else -1f
        fun make(kind: Written, depth: Float, az: Float, el: Float, draw: Hand.() -> Unit) {
            val thing = Thing(kind, depth).also { things += it }
            Hand(thing, flip * az + next(-0.03f, 0.03f), el + next(-0.012f, 0.012f), flip).draw()
        }
        fun wash(depth: Float, az: Float, el: Float, draw: Hand.() -> Unit) {
            val thing = Thing(Written.WASH, depth).also { washes += it }
            Hand(thing, flip * az, el, flip).draw()
        }

        fun range(az: Float, el: Float, span: Float, tall: Float, depth: Float, near: Boolean) {
            val peak = next(0.3f, 0.7f)
            val second = next(0.1f, 0.9f)
            val turn = next(7f, 23f)
            fun hill(u: Float, at: Float, wide: Float) = (1f - kotlin.math.abs(u - at) / wide).coerceAtLeast(0f)
            fun crest(u: Float): Float {
                val main = hill(u, peak, maxOf(peak, 1f - peak))
                return tall * maxOf(main * main, 0.6f * hill(u, second, 0.22f)) + 0.012f * sin(u * turn) + 0.005f * sin(u * turn * 3.1f)
            }
            val rgb = if (near) DEEP else PALE
            val heavy = if (near) 0.011f else 0.007f
            make(Written.RANGE, depth, az, el) {
                stroke(heavy, rgb, 0.95f, 33) { u -> span * (u - 0.5f) to crest(u) }
                stroke(heavy * 0.6f, rgb, 0.7f, 17) { u -> span * (u * 0.55f - 0.4f) to crest(u * 0.55f + 0.1f) * 0.5f - 0.015f }
                // Texture strokes down the slopes, thickest under the summits.
                for (n in 0 until 9) {
                    val u = (n + next(0.2f, 0.8f)) / 9f
                    val top = crest(u) - 0.012f
                    val long = 0.025f + 0.5f * crest(u) * next(0.4f, 0.8f)
                    val lean = if (u < peak) -1f else 1f
                    line(span * (u - 0.5f), top, span * (u - 0.5f) + lean * long * 0.45f, top - long, heavy * 0.55f, rgb, 0.75f, bow = 0.008f * lean)
                }
                // A few dots of growth on the crest.
                for (n in 0 until 3) {
                    val u = next(0.15f, 0.85f)
                    line(span * (u - 0.5f), crest(u) + 0.012f, span * (u - 0.5f) + 0.012f, crest(u) + 0.004f, 0.006f, INK, 0.9f)
                }
            }
            wash(depth, az, el) {
                stroke(tall * 0.22f, if (near) 0x4E8A6C else 0x5F8391, 0.4f, 25) { u -> span * (u - 0.5f) to crest(u) - tall * 0.2f }
            }
        }

        fun pine(az: Float, el: Float, tall: Float, depth: Float) {
            val lean = next(-0.06f, 0.06f)
            fun trunk(u: Float) = lean * u + 0.025f * sin(u * 5f) to tall * u
            make(Written.PINE, depth, az, el) {
                stroke(0.022f, INK, 0.95f, 17) { u -> trunk(u) }
                stroke(0.006f, INK, 0.9f, 9) { u -> trunk(u * 0.6f).first + 0.025f to tall * u * 0.6f }
                for (n in 0 until 4) {
                    val u = 0.46f + 0.17f * n
                    val (x, y) = trunk(u)
                    val side = if (n % 2 == 0) 1f else -1f
                    val reach = side * (0.17f - 0.025f * n) * next(0.8f, 1.15f)
                    line(x, y, x + reach, y + 0.02f, 0.007f, WOOD, 0.95f, bow = 0.02f)
                    // Needles in fans along the branch.
                    for (f in 1..3) {
                        val fx = x + reach * f / 3f
                        val fy = y + 0.02f * f / 3f + 0.012f
                        val hairs = 7
                        stroke(0.0032f, 0x23372C, 0.95f, hairs * 2 + 1) { w ->
                            val i = (w * hairs * 2).toInt()
                            if (i % 2 == 0) fx to fy else {
                                val angle = PI.toFloat() * (0.12f + 0.76f * (i / 2) / (hairs - 1f))
                                fx + 0.055f * cos(angle) to fy + 0.05f * sin(angle)
                            }
                        }
                    }
                }
            }
            wash(depth, az, el) {
                for (n in 0 until 2) line(-0.12f, tall * (0.6f + 0.3f * n), 0.12f, tall * (0.62f + 0.3f * n), 0.035f, 0x3F7A5A, 0.34f)
            }
        }

        fun pavilion(az: Float, el: Float, size: Float, depth: Float) {
            make(Written.PAVILION, depth, az, el) {
                val w = size
                // Eight strokes: two sweeping eaves, the finial, two pillars, the floor, the rail and the footing.
                stroke(0.012f, INK, 0.95f, 13) { u -> -w * u to w * (0.95f - 0.5f * u - 0.25f * sin(PI.toFloat() * u) + 0.12f * u * u * u) }
                stroke(0.012f, INK, 0.95f, 13) { u -> w * u to w * (0.95f - 0.5f * u - 0.25f * sin(PI.toFloat() * u) + 0.12f * u * u * u) }
                line(0f, w * 1.15f, 0f, w * 0.93f, 0.011f)
                line(-w * 0.6f, w * 0.5f, -w * 0.62f, -w * 0.1f, 0.007f, WOOD)
                line(w * 0.6f, w * 0.5f, w * 0.62f, -w * 0.1f, 0.007f, WOOD)
                line(-w * 0.85f, -w * 0.1f, w * 0.85f, -w * 0.1f, 0.009f)
                line(-w * 0.62f, w * 0.14f, w * 0.62f, w * 0.14f, 0.004f, WOOD)
                line(-w * 1.05f, -w * 0.3f, w, -w * 0.26f, 0.014f, DEEP, 0.8f, bow = 0.02f)
            }
            wash(depth, az, el) { stroke(size * 0.14f, 0xA8452F, 0.55f, 13) { u -> size * 1.6f * (u - 0.5f) to size * (0.56f + 0.24f * sin(PI.toFloat() * u)) } }
        }

        fun blossoms(az: Float, el: Float, reach: Float, depth: Float) {
            val wave = next(2f, 5f)
            fun branch(u: Float) = reach * u to 0.04f * sin(u * wave) - 0.05f * u * u
            val flowers = List(6) { branch((it + next(0.5f, 0.95f)) / 6f).let { (x, y) -> x to y + next(0.012f, 0.028f) } }
            make(Written.BLOSSOMS, depth, az, el) {
                stroke(0.012f, WOOD, 0.95f, 17) { u -> branch(u) }
                for (n in 0 until 3) {
                    val (x, y) = branch(0.25f + 0.25f * n)
                    line(x, y, x + reach * 0.13f, y + if (n % 2 == 0) 0.07f else -0.05f, 0.005f, WOOD, bow = 0.01f)
                }
                // Five small petals round each bud.
                for ((x, y) in flowers) stroke(0.0065f, 0xB5402F, 0.9f, 21) { u ->
                    val a = u * 2f * PI.toFloat()
                    val r = 0.008f + 0.012f * kotlin.math.abs(sin(2.5f * a))
                    x + r * cos(a) to y + r * sin(a)
                }
            }
            wash(depth, az, el) { for ((x, y) in flowers) line(x - 0.014f, y, x + 0.014f, y + 0.003f, 0.02f, 0xD97A76, 0.6f) }
        }

        fun water(az: Float, el: Float, span: Float, depth: Float) {
            make(Written.WATER, depth, az, el) {
                for (n in 0 until 5) {
                    val x = next(-0.3f, 0.3f) * span
                    val y = -0.03f * n + next(-0.006f, 0.006f)
                    val long = span * next(0.25f, 0.55f)
                    stroke(0.004f, 0x3F6670, 0.8f, 13) { u -> x + long * (u - 0.5f) to y + 0.005f * sin(u * 12f) }
                }
            }
            wash(depth, az, el) { for (n in 0 until 2) line(-span * 0.45f, -0.03f - 0.06f * n, span * 0.45f, -0.04f - 0.06f * n, 0.028f, 0x5E95A8, 0.34f) }
        }

        fun boat(az: Float, el: Float, size: Float, depth: Float) {
            make(Written.BOAT, depth, az, el) {
                val w = size
                stroke(0.012f, INK, 0.95f, 13) { u -> w * 2f * (u - 0.5f) to -w * 0.35f * sin(PI.toFloat() * u) + w * 0.12f * u }
                line(-w, 0f, w, w * 0.12f, 0.006f, WOOD)
                stroke(0.008f, INK, 0.9f, 9) { u -> -w * 0.45f + w * 0.5f * u to w * 0.04f + w * 0.32f * sin(PI.toFloat() * u) }
                line(w * 0.3f, w * 0.1f, w * 0.34f, w * 0.55f, 0.011f)
                line(w * 0.14f, w * 0.6f, w * 0.56f, w * 0.63f, 0.006f, bow = -0.018f)
                line(w * 0.18f, w * 0.45f, w * 1.3f, -w * 0.4f, 0.004f, WOOD)
            }
        }

        fun reeds(az: Float, el: Float, tall: Float, depth: Float) {
            make(Written.REEDS, depth, az, el) {
                for (n in 0 until 8) {
                    val x = 0.028f * n + next(-0.012f, 0.012f)
                    val h = tall * next(0.55f, 1f)
                    val bend = next(-0.09f, 0.11f)
                    stroke(0.0065f, 0x4C5436, 0.92f, 9) { u -> x + bend * u * u to h * u - 0.04f * u * u * u }
                    if (n % 3 == 0) line(x + bend, h - 0.04f, x + bend + 0.035f, h - 0.07f, 0.009f, 0x6E5435, 0.9f)
                }
            }
        }

        fun geese(az: Float, el: Float, many: Int, depth: Float) {
            make(Written.GEESE, depth, az, el) {
                for (n in 0 until many) {
                    val x = 0.085f * n
                    val y = 0.025f * n + next(-0.012f, 0.012f)
                    val w = next(0.028f, 0.042f)
                    stroke(0.0065f, INK, 0.95f, 13) { u -> x + w * 2f * (u - 0.5f) to y + w * 0.55f * kotlin.math.abs(sin(u * 2f * PI.toFloat())) }
                }
            }
        }

        // Before the person, about the place of the lines.
        range(-1.0f, 0.02f, 0.95f, next(0.18f, 0.26f), 20f, near = false)
        range(1.02f, 0.05f, 0.95f, next(0.18f, 0.26f), 20f, near = false)
        range(0.05f, 0.35f, 1.0f, next(0.14f, 0.2f), 14f, near = true)
        pine(0.68f, -0.36f, next(0.58f, 0.66f), 5f)
        pavilion(-0.66f, -0.04f, next(0.12f, 0.14f), 7f)
        water(-0.18f, -0.4f, 0.8f, 3.5f)
        boat(-0.12f, -0.43f, 0.1f, 3.2f)
        reeds(-0.82f, -0.56f, next(0.24f, 0.3f), 2.6f)
        blossoms(-1.05f, 0.42f, 0.52f, 4f)
        geese(0.5f, 0.56f, 5, 12f)
        reeds(0.34f, -0.58f, next(0.2f, 0.25f), 2.6f)
        // Farther round.
        pine(-1.5f, -0.3f, next(0.5f, 0.6f), 5f)
        range(1.95f, 0.0f, 0.95f, next(0.18f, 0.28f), 16f, near = true)
        range(-2.15f, 0.04f, 1.0f, next(0.18f, 0.28f), 20f, near = false)
        water(1.45f, -0.36f, 0.6f, 3.5f)
        range(2.85f, 0.02f, 0.8f, next(0.16f, 0.24f), 18f, near = false)

        val out = ArrayList<Brushstroke>()
        fun lay(list: List<Thing>, from: Float, span: Float, seconds: ClosedFloatingPointRange<Float>) {
            val every = span / list.sumOf { it.strokes.size }
            var i = 0
            for (thing in list) {
                val id = if (out.isEmpty()) 0 else out.last().thing + 1
                for (draft in thing.strokes) {
                    out += Brushstroke(thing.kind, id, from + i * every, next(seconds.start, seconds.endInclusive), draft.path, draft.wide, draft.rgb, draft.alpha, thing.depth)
                    i++
                }
            }
        }
        lay(things, FIRST_SEC, LINES_SEC, 1f..1.5f)
        lay(washes, WASH_SEC, WASH_SPAN_SEC, 1.6f..2.4f)
        // A late answer: now and then another goose crosses.
        for (i in 0 until LATE_BIRDS) {
            val goose = Thing(Written.GEESE, 12f)
            val side = if (i % 2 == 0) 1f else -1f
            val w = next(0.028f, 0.042f)
            Hand(goose, side * next(0.45f, 1.3f), next(0.34f, 0.6f), side).stroke(0.0065f, INK, 0.95f, 13) { u -> w * 2f * (u - 0.5f) to w * 0.55f * kotlin.math.abs(sin(u * 2f * PI.toFloat())) }
            val draft = goose.strokes.single()
            out += Brushstroke(Written.GEESE, out.last().thing + 1, END_SEC + i * 4f + next(0f, 1f), 1.2f, draft.path, draft.wide, draft.rgb, draft.alpha, goose.depth)
        }
        return out
    }
}

/** The strokes as they are seen: written on the paper of the cocoon, then each thing drawing back into depth. */
internal class BrushWriting(private val order: DrawOrderGroup) {
    val holder = Entity().apply { setName("InkWriting") }
    private val eyeY = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y
    private var seed = -1
    private var plan: List<Brushstroke> = emptyList()
    private var things: List<List<Int>> = emptyList()
    /** For each stroke its parts, written one after another; for each thing that stands, the whole of it in one. */
    private val parts = ArrayList<List<InkPiece>>()
    private val wholes = ArrayList<InkPiece?>()

    /** [t] seconds of writing, [alpha] of it left; below zero and nothing is there. */
    fun show(t: Float, alpha: Float, forSeed: Int) {
        if (t <= 0f || alpha <= 0.004f) { parts.forEach { list -> list.forEach { it.show(0f) } }; wholes.forEach { it?.show(0f) }; return }
        if (forSeed != seed) {
            release(); seed = forSeed; plan = BrushPlan.strokes(seed)
            things = plan.indices.groupBy { plan[it].thing }.values.toList()
            repeat(plan.size) { parts += emptyList<InkPiece>() }
            repeat(things.size) { wholes += null }
        }
        // One new mesh set in a frame.
        var made = false
        for ((n, strokes) in things.withIndex()) {
            val end = strokes.maxOf { plan[it].endSec }
            val back = smoothstep(end + 1.5f, end + 8f, t)
            // Below the horizon it does not sink into the ground.
            var low = 0f
            for (i in strokes) for (p in 0 until plan[i].path.size / 2) low = minOf(low, plan[i].path[p * 2 + 1])
            val floor = if (low < 0f) (eyeY - 0.04f) / (RADIUS * sin(-low)) else 100f
            val k = 1f + (minOf(plan[strokes.first()].depth, floor).coerceAtLeast(1f) - 1f) * back
            val at = Vector3(0f, eyeY, 0f)
            val size = Vector3(k, k, k)
            var whole = wholes[n]
            if (whole == null && t >= end && !made) {
                made = true
                whole = piece("thing_$n", InkShape().apply { for (i in strokes) write(plan[i], 0, PARTS) })
                wholes[n] = whole
            }
            val stands = t >= end && whole != null
            whole?.show(if (stands) alpha else 0f, at, size)
            for (i in strokes) {
                val stroke = plan[i]
                if (parts[i].isEmpty()) {
                    if (stands || made || t < stroke.atSec - 1f) continue
                    made = true
                    parts[i] = List(PARTS) { piece("stroke_${i}_$it", InkShape().apply { write(stroke, it, it + 1) }) }
                }
                val done = ((t - stroke.atSec) / stroke.seconds).coerceIn(0f, 1f)
                val pen = smoothstep(0f, 1f, done * 0.6f + done * done * 0.4f) * 0.5f + done * 0.5f
                for ((p, part) in parts[i].withIndex()) part.show(if (stands) 0f else (pen * PARTS - p).coerceIn(0f, 1f) * alpha, at, size)
            }
        }
    }

    fun release() {
        parts.forEach { list -> list.forEach { it.release() } }
        wholes.forEach { it?.release() }
        parts.clear(); wholes.clear(); plan = emptyList(); things = emptyList(); seed = -1
    }

    private fun piece(name: String, shape: InkShape) = InkPiece("writing_$name", shape, order, WRITING_ORDER, holder)

    /** The stroke between its [from]th and [to]th part: sharp and wet at its core, the hairs parting dry at its end. */
    private fun InkShape.write(stroke: Brushstroke, from: Int, to: Int) {
        val ink = PaperPlaceTones.linear(stroke.rgb)
        val path = stroke.path
        val last = path.size / 2 - 1
        // Every point of the path is passed, so that no corner is cut.
        val perPart = maxOf(3, (last + PARTS - 1) / PARTS * 2)
        val steps = (to - from) * perPart
        val first = positions.size
        val wash = stroke.kind == Written.WASH
        for (s in 0..steps) {
            val u = (from + s / perPart.toFloat()) / PARTS
            val x = u * last
            val i = x.toInt().coerceAtMost(last - 1)
            val f = x - i
            val az = path[i * 2] + (path[i * 2 + 2] - path[i * 2]) * f
            val el = path[i * 2 + 1] + (path[i * 2 + 3] - path[i * 2 + 1]) * f
            val dx = path[i * 2 + 2] - path[i * 2]
            val dy = path[i * 2 + 3] - path[i * 2 + 1]
            val long = kotlin.math.hypot(dx, dy).coerceAtLeast(1e-5f)
            val half = stroke.width(u)
            val dry = if (wash) 0f else smoothstep(0.62f, 0.95f, u)
            for ((n, across) in (if (wash) SOFT else SHARP).withIndex()) {
                val (h, a) = across
                val pa = az - dy / long * half * h
                val pe = el + dx / long * half * h
                // Between the hairs that still carry ink the paper shows.
                val hairs = if (n % 2 == 0) 1f - 0.85f * dry else 1f
                point(sin(pa) * cos(pe) * RADIUS, sin(pe) * RADIUS, -cos(pa) * cos(pe) * RADIUS, ink, stroke.alpha * a * hairs)
            }
        }
        val n = SHARP.size
        for (s in 0 until steps) for (r in 0 until n - 1) {
            val k = first + s * n + r
            quad(k, k + n, k + n + 1, k + 1)
        }
    }

    private companion object {
        const val PARTS = 4
        const val WRITING_ORDER = 118
        /** Just inside the paper it is written on. */
        const val RADIUS = 1.69f
        val SHARP = listOf(-1f to 0f, -0.82f to 0.9f, -0.4f to 0.92f, 0f to 1f, 0.4f to 0.92f, 0.82f to 0.8f, 1f to 0f)
        val SOFT = listOf(-1f to 0f, -0.7f to 0.45f, -0.35f to 0.85f, 0f to 1f, 0.35f to 0.85f, 0.7f to 0.45f, 1f to 0f)
    }
}
