package dev.inkweaver.app.touch

import dev.inkweaver.app.TestSeed
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Bodies nobody drew, from a seed: any number of legs, any build, any size. */
object MadeUpBeings {
    class Being(val name: String, val spec: BodySpec, val size: Float)

    fun being(seed: Int): Being {
        val rng = Random(seed)
        fun f(a: Float, b: Float) = a + rng.nextFloat() * (b - a)
        val count = intArrayOf(2, 2, 3, 4, 4, 4, 5, 6, 8)[rng.nextInt(9)]
        val rows = (count + 1) / 2
        val leg = f(0.35f, 1.4f)
        val half = if (count == 2) f(0f, 0.25f) else 0.5f * leg * f(0.7f, 1.6f) * max(1f, 0.55f * rows)
        val wide = f(0.08f, 0.35f) * leg
        // Unequal legs: the front ones shorter or longer than the back ones, on a level or a sloping trunk.
        val frontShare = if (rng.nextInt(3) == 0) f(0.65f, 1.2f) else 1f
        val splay = if (count > 4) f(0.1f, 0.6f) else f(0f, 0.2f)
        val single = if (count % 2 == 0) -1 else if (rng.nextBoolean()) 0 else rows - 1
        val straight = f(0.86f, 0.985f)
        val upperShare = if (rng.nextInt(3) == 0) f(0.28f, 0.7f) else f(0.4f, 0.58f)
        val bend = if (rng.nextBoolean()) 1f else -1f
        val trunkHigh = f(0f, 0.15f) * leg
        val legs = ArrayList<BodySpec.Leg>()
        val upright = count == 2 && rng.nextBoolean()
        val pieces = if (count > 4) 3 else 2
        fun hipHeight(u: Float) = leg * straight * (1f + (frontShare - 1f) * u) * 0.95f + 0.05f * leg
        for (r in 0 until rows) {
            val u = if (rows == 1) 0f else r / (rows - 1f)
            val x = if (rows == 1) 0f else -half + 2f * half * u
            val long = leg * (1f + (frontShare - 1f) * u)
            for (side in if (r == single) listOf(0f) else listOf(-1f, 1f)) {
                val hipY = hipHeight(u)
                val ankleY = 0.05f * leg
                val aside = min(splay * long, 0.98f * sqrt(max((long * 0.98f) * (long * 0.98f) - (hipY - ankleY) * (hipY - ankleY), 0f)))
                val hip = floatArrayOf(x, hipY, side * wide)
                val ankle = floatArrayOf(x + f(-0.05f, 0.05f) * long, ankleY, side * (wide + aside))
                val way = if (count > 4) floatArrayOf(0.2f * bend, 0.6f, side) else floatArrayOf(if (r == 0) bend else -bend, 0f, 0.15f * side)
                val knee = knee(hip, ankle, long * upperShare, long * (1f - upperShare), way)
                val piece = if (upright) 0 else (u * pieces).toInt().coerceAtMost(pieces - 1)
                legs += BodySpec.Leg(piece, hip, knee.first, ankle, knee.second)
            }
        }
        val trunk = FloatArray((pieces + 1) * 3)
        for (j in 0..pieces) {
            val u = j / pieces.toFloat()
            trunk[j * 3] = if (upright) 0.05f * leg * u else if (rows == 1) -0.15f * leg + 0.7f * leg * u else -half + 2f * half * u
            trunk[j * 3 + 1] = hipHeight(if (rows == 1) 0f else u) + trunkHigh + if (upright) 0.8f * leg * u else 0f
        }
        val end = trunk.size - 3
        val head = floatArrayOf(trunk[end] + f(0.05f, 0.5f) * leg, trunk[end + 1] + f(0.1f, 0.7f) * leg, 0f)
        val chains = ArrayList<BodySpec.Chain>()
        if (rng.nextBoolean()) chains += BodySpec.Chain(0, FloatArray(12) { i ->
            when (i % 3) { 0 -> trunk[0] - (i / 3) * 0.2f * leg; 1 -> trunk[1] - (i / 3) * f(0f, 0.1f) * leg; else -> 0f }
        })
        if (upright) for (side in listOf(-1f, 1f)) chains += BodySpec.Chain(pieces - 1, FloatArray(9) { i ->
            when (i % 3) { 0 -> trunk[end]; 1 -> trunk[end + 1] - (i / 3) * 0.35f * leg; else -> side * (wide + (0.1f + 0.03f * (i / 3)) * leg) }
        })
        // From the hip to the ground 0.05 m to 3 m: true bodies from about 0.1 m to 6 m.
        val size = 0.05f * Math.pow(60.0, rng.nextDouble()).toFloat() / leg
        return Being("$count legs, seed $seed, leg %.2f m".format(leg * size), BodySpec(trunk, head, legs, chains, if (rows == 1) legs[0].hip[0] else 0f, 0f), size)
    }

    private fun knee(hip: FloatArray, ankle: FloatArray, upper: Float, lower: Float, way: FloatArray): Pair<FloatArray, FloatArray> {
        val d = BodySpec.distance(hip, ankle)
        val u = FloatArray(3) { (ankle[it] - hip[it]) / d }
        val along = (upper * upper + d * d - lower * lower) / (2f * d)
        val out = sqrt(max(upper * upper - along * along, 0f))
        val dot = way[0] * u[0] + way[1] * u[1] + way[2] * u[2]
        val across = FloatArray(3) { way[it] - dot * u[it] }
        val l = sqrt(across[0] * across[0] + across[1] * across[1] + across[2] * across[2])
        for (k in 0 until 3) across[k] /= l
        return FloatArray(3) { hip[it] + u[it] * along + across[it] * out } to across
    }

    /** Where to go at a time, in leg lengths and in the natural time of the leg: x, z, heading, urgency, and how to stand. */
    class Path(val name: String, val goal: (Float) -> FloatArray)

    val paths = listOf(
        Path("straight") { t -> floatArrayOf(if (t < 3f) 0f else 7f, 0f, 0f, 0f) },
        Path("curve") { t -> val a = 0.03f * t; floatArrayOf(8f * sin(a), 8f * (1f - cos(a)), a, 0f) },
        Path("turn on the spot") { t -> floatArrayOf(0f, 0f, if (t < 3f) 0f else if (t < 40f) 2.6f else -0.5f, 0f) },
        Path("small steps") { t -> floatArrayOf(0.9f * (t / 25f).toInt(), 0f, 0f, 0f) },
        Path("faster and stop") { t -> floatArrayOf(if (t < 3f) 0f else 20f, 0f, 0f, if (t < 14f) 0f else if (t < 26f) 1f else 2f) },
        Path("flee") { t -> floatArrayOf(if (t < 3f) 0f else 24f, 0f, 0f, 2f) },
        Path("following") { t ->
            val s = (t / 20f).toInt()
            val rng = Random(s)
            floatArrayOf(6f * rng.nextFloat() - 3f, 6f * rng.nextFloat() - 3f, 2f * PI.toFloat() * rng.nextFloat() - PI.toFloat(), 0f)
        },
        Path("postures") { t ->
            val s = (t / 16f).toInt()
            floatArrayOf(3f * ((s + 1) / 2), 0f, 0f, 0f, if (s % 2 == 0) (1 + s / 2).toFloat() else 0f)
        },
    )

    /** The seed of this run: given, or a new one each time. */
    fun seed(): Int = System.getenv("INKWEAVER_GATE_SEED")?.toIntOrNull() ?: ((TestSeed.value % 1_000_000L).toInt())
}
