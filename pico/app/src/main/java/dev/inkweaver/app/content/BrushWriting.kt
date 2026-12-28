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

internal enum class Written { GREEN, BLOSSOM, FAR_RIDGE, NEAR_RIDGE, TREE, REEDS, WATER, BRIDGE, BIRD }

/**
 * One brushstroke of the world (IW-232): it begins at [atSec] of the writing and takes [seconds]. [path] holds pairs of
 * azimuth (from straight ahead, right positive) and elevation in radians about the eye; [wide] is its greatest half
 * width there. Once written it draws back to [depth] times as far.
 */
internal class Brushstroke(
    val kind: Written, val atSec: Float, val seconds: Float, val path: FloatArray, val wide: Float, val rgb: Int, val alpha: Float, val depth: Float,
) {
    val endSec: Float get() = atSec + seconds

    /** How wide it is at [u] of its way: it sets down, swells and leaves thin. */
    fun width(u: Float): Float = wide * (0.3f + 0.7f * sin(PI.toFloat() * (0.12f + 0.76f * u.coerceIn(0f, 1f)))) * (1f - 0.88f * smoothstep(0.7f, 1f, u))
}

/** What is written, in its order. Pure Kotlin. */
internal object BrushPlan {
    private const val LATE_BIRDS = 7

    /** A new stroke begins before the last has ended. */
    private const val EVERY_SEC = 0.85f

    private val KINDS = listOf(
        Written.FAR_RIDGE, Written.NEAR_RIDGE, Written.GREEN, Written.TREE, Written.BLOSSOM, Written.FAR_RIDGE, Written.REEDS, Written.WATER,
        Written.NEAR_RIDGE, Written.WATER, Written.BRIDGE, Written.BIRD, Written.TREE, Written.FAR_RIDGE, Written.REEDS, Written.GREEN,
        Written.NEAR_RIDGE, Written.BIRD, Written.BLOSSOM, Written.WATER, Written.TREE, Written.FAR_RIDGE, Written.REEDS, Written.NEAR_RIDGE,
        Written.BIRD, Written.GREEN, Written.WATER, Written.FAR_RIDGE, Written.TREE, Written.NEAR_RIDGE, Written.REEDS, Written.BIRD,
        Written.FAR_RIDGE, Written.BLOSSOM,
    )

    /** The strokes of one way in: the first before the person, each later one farther round. */
    fun strokes(seed: Int): List<Brushstroke> {
        val random = Random(seed * 7919L + 23L)
        fun next(from: Float, to: Float) = from + (to - from) * random.nextFloat()
        // A late answer: now and then a few more birds cross.
        return (KINDS + List(LATE_BIRDS) { Written.BIRD }).mapIndexed { i, kind ->
            val side = if (i % 2 == 0) 1f else -1f
            val round = side * next(0.1f, 0.35f) + side * ((i % KINDS.size).toFloat() / KINDS.size) * 2.7f
            val at = if (i < KINDS.size) 0.4f + i * EVERY_SEC + next(0f, 0.2f) else END_SEC + (i - KINDS.size) * 4f + next(0f, 1f)
            val seconds = next(1.2f, 2.3f)
            fun line(points: Int, f: (Float) -> Pair<Float, Float>) = FloatArray(points * 2).also {
                for (p in 0 until points) {
                    val (az, el) = f(p.toFloat() / (points - 1))
                    it[p * 2] = az; it[p * 2 + 1] = el
                }
            }
            fun stroke(path: FloatArray, wide: Float, rgb: Int, alpha: Float, depth: Float) = Brushstroke(kind, at, seconds, path, wide, rgb, alpha, depth)
            val lean = next(-1f, 1f)
            val bend = next(0.6f, 1.4f)
            when (kind) {
                Written.FAR_RIDGE, Written.NEAR_RIDGE -> {
                    val far = kind == Written.FAR_RIDGE
                    val base = if (far) next(0.07f, 0.13f) else next(0.01f, 0.06f)
                    val span = next(0.55f, 1f)
                    val tall = next(0.07f, 0.17f)
                    val peak = next(0.3f, 0.7f)
                    stroke(
                        line(25) { u ->
                            val hill = (1f - kotlin.math.abs(u - peak) / maxOf(peak, 1f - peak)).coerceAtLeast(0f)
                            round + span * (u - 0.5f) to base + tall * hill * hill + 0.012f * sin(u * 17f * bend)
                        },
                        if (far) 0.016f else 0.026f, if (far) 0x66706C else 0x34342F, if (far) 0.6f else 0.82f, if (far) 22f else 13f,
                    )
                }
                Written.GREEN -> stroke(line(17) { u -> round + 0.55f * (u - 0.5f) to -0.02f + 0.06f * sin(u * 3f * bend) * lean + 0.03f * u }, 0.05f, 0x4E8A6C, 0.62f, 8f)
                Written.TREE -> {
                    val tall = next(0.28f, 0.48f)
                    stroke(line(19) { u -> round + 0.07f * lean * u + 0.035f * sin(u * 6f * bend) to -0.2f + tall * u }, 0.022f, 0x2A2723, 0.9f, 5f)
                }
                Written.BLOSSOM -> {
                    val y = next(0.02f, 0.14f)
                    // Five petals in one stroke.
                    stroke(
                        line(61) { u ->
                            val a = u * 2f * PI.toFloat() + lean
                            val r = 0.012f + 0.05f * kotlin.math.abs(sin(2.5f * a))
                            round + r * cos(a) to y + r * sin(a)
                        },
                        0.017f, 0xB5402F, 0.88f, 4f,
                    )
                }
                Written.REEDS -> {
                    val tall = next(0.14f, 0.24f)
                    stroke(line(13) { u -> round + 0.11f * lean * u * u to -0.27f + tall * u }, 0.012f, 0x4C5436, 0.85f, 3f)
                }
                Written.WATER -> {
                    val low = next(-0.24f, -0.1f)
                    val span = next(0.35f, 0.75f)
                    stroke(line(17) { u -> round + span * (u - 0.5f) to low + 0.008f * sin(u * 9f * bend) }, 0.01f, 0x55808A, 0.6f, 3.5f)
                }
                Written.BRIDGE -> stroke(line(19) { u -> round + 0.4f * (u - 0.5f) to -0.09f + 0.08f * sin(u * PI.toFloat()) }, 0.015f, 0x3B3027, 0.9f, 5f)
                Written.BIRD -> {
                    val y = next(0.22f, 0.42f)
                    val w = next(0.04f, 0.07f)
                    stroke(line(13) { u -> round + w * 2f * (u - 0.5f) to y + w * 0.5f * sin(u * 2f * PI.toFloat()).let { kotlin.math.abs(it) } }, 0.007f, 0x26231F, 0.95f, 15f)
                }
            }
        }
    }

    /** The writing is over when this has passed. */
    val END_SEC: Float = 0.4f + KINDS.size * EVERY_SEC + 2.5f
}

/** The strokes as they are seen: written on the paper of the cocoon, then drawing back into depth one by one. */
internal class BrushWriting(private val order: DrawOrderGroup) {
    val holder = Entity().apply { setName("InkWriting") }
    private val eyeY = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y
    private var seed = -1
    private var plan: List<Brushstroke> = emptyList()
    /** For each stroke its parts, written one after another, and then the whole in one. */
    private val parts = ArrayList<List<InkPiece>>()
    private val whole = ArrayList<InkPiece?>()

    /** [t] seconds of writing, [alpha] of it left; below zero and nothing is there. */
    fun show(t: Float, alpha: Float, forSeed: Int) {
        if (t <= 0f || alpha <= 0.004f) { parts.forEach { list -> list.forEach { it.show(0f) } }; whole.forEach { it?.show(0f) }; return }
        if (forSeed != seed) { release(); seed = forSeed; plan = BrushPlan.strokes(seed); repeat(plan.size) { parts += emptyList<InkPiece>(); whole += null } }
        var made = false
        for ((i, stroke) in plan.withIndex()) {
            val done = ((t - stroke.atSec) / stroke.seconds).coerceIn(0f, 1f)
            // One new stroke's meshes in a frame.
            if (parts[i].isEmpty()) {
                if (made || t < stroke.atSec - 1f) continue
                made = true
                parts[i] = List(PARTS) { piece("stroke_${i}_$it", shape(stroke, it, it + 1)) }
                whole[i] = piece("stroke_$i", shape(stroke, 0, PARTS))
            }
            val back = smoothstep(stroke.endSec + 2f, stroke.endSec + 9f, t)
            // Below the horizon it does not sink into the ground.
            var low = 0f
            for (p in 0 until stroke.path.size / 2) low = minOf(low, stroke.path[p * 2 + 1])
            val floor = if (low < 0f) (eyeY - 0.04f) / (RADIUS * sin(-low)) else 100f
            val k = 1f + (minOf(stroke.depth, floor).coerceAtLeast(1f) - 1f) * back
            val at = Vector3(0f, eyeY, 0f)
            val size = Vector3(k, k, k)
            val pen = smoothstep(0f, 1f, done * 0.6f + done * done * 0.4f) * 0.5f + done * 0.5f
            whole[i]?.show(if (done >= 1f) alpha else 0f, at, size)
            for ((n, part) in parts[i].withIndex()) part.show(if (done >= 1f) 0f else (pen * PARTS - n).coerceIn(0f, 1f) * alpha, at, size)
        }
    }

    fun release() {
        parts.forEach { list -> list.forEach { it.release() } }
        whole.forEach { it?.release() }
        parts.clear(); whole.clear(); plan = emptyList(); seed = -1
    }

    private fun piece(name: String, shape: InkShape) = InkPiece("writing_$name", shape, order, 114, holder)

    /** The stroke between its [from]th and [to]th part: a wet middle and soft edges. */
    private fun shape(stroke: Brushstroke, from: Int, to: Int): InkShape = InkShape().apply {
        val ink = PaperPlaceTones.linear(stroke.rgb)
        val path = stroke.path
        val last = path.size / 2 - 1
        val steps = (to - from) * 6
        for (s in 0..steps) {
            val u = (from + s / 6f) / PARTS
            val x = u * last
            val i = x.toInt().coerceAtMost(last - 1)
            val f = x - i
            val az = path[i * 2] + (path[i * 2 + 2] - path[i * 2]) * f
            val el = path[i * 2 + 1] + (path[i * 2 + 3] - path[i * 2 + 1]) * f
            val dx = path[i * 2 + 2] - path[i * 2]
            val dy = path[i * 2 + 3] - path[i * 2 + 1]
            val long = kotlin.math.hypot(dx, dy).coerceAtLeast(1e-5f)
            val half = stroke.width(u)
            // Dry here and wet there.
            val wet = stroke.alpha * (0.82f + 0.18f * sin(u * 23f + stroke.atSec * 5f))
            for ((h, a) in ACROSS) {
                val pa = az - dy / long * half * h
                val pe = el + dx / long * half * h
                point(sin(pa) * cos(pe) * RADIUS, sin(pe) * RADIUS, -cos(pa) * cos(pe) * RADIUS, ink, wet * a)
            }
        }
        val n = ACROSS.size
        for (s in 0 until steps) for (r in 0 until n - 1) quad(s * n + r, (s + 1) * n + r, (s + 1) * n + r + 1, s * n + r + 1)
    }

    private companion object {
        const val PARTS = 8
        /** Just inside the paper it is written on. */
        const val RADIUS = 1.7f
        val ACROSS = listOf(-1f to 0f, -0.55f to 0.85f, 0.15f to 1f, 0.7f to 0.7f, 1f to 0f)
    }
}
