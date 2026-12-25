package dev.inkweaver.app.touch

import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/** The laws of walking, over beings and ways nobody chose. */
class WalkLawsTest {
    private class Numbers {
        var slip = 0f; var under = 0f; var bone = 0f; var tooFew = 0; var jerkTrunk = 0f; var jerkFoot = 0f; var jerkKnee = 0f
        var restless = 0f; var over = 0; var left = 0f; var beat = 0f; var way = 0f
        override fun toString() = "slip %.2f%% under %.2f%% bone %.2f%% tooFew %d accel trunk %.1fg foot %.1fg knee %.1fg restless %.2f%% over %d left %.2f beat %.1f/s way %.1f"
            .format(slip * 100, under * 100, bone * 100, tooFew, jerkTrunk, jerkFoot, jerkKnee, restless * 100, over, left, beat, way)
    }

    private fun walk(b: MadeUpBeings.Being, path: MadeUpBeings.Path, film: File?): Numbers {
        val walker = Walker(b.spec)
        val leg = b.spec.legLength * b.size
        val natural = sqrt(leg / 9.81f)
        val out = Numbers()
        val legs = b.spec.legs
        val n = legs.size
        val plant = arrayOfNulls<FloatArray>(n)
        val lifts = IntArray(n)
        var was: FloatArray? = null
        var speedWas: FloatArray? = null
        var still: FloatArray? = null
        var dtWas = 0f
        var x = 0f
        var z = 0f
        val rng = kotlin.random.Random(b.name.hashCode())
        val end = 210f * natural + 30f
        val lines = ArrayList<String>()
        var t = 0f
        while (t < end) {
            // 72 pictures a second, never quite even, and now and then one is dropped.
            val dt = (1f / 72) * (0.8f + 0.4f * rng.nextFloat()) * if (rng.nextInt(90) == 0) 2f else 1f
            t += dt
            val g = path.goal(min(t / natural, 80f))
            walker.step(dt, g[0] * leg, g[1] * leg, g[2], b.size, g[3].toInt(), Stand.entries[g.getOrElse(4) { 0f }.toInt()])
            val c = cos(walker.heading)
            val s = sin(walker.heading)
            fun world(p: FloatArray, o: Int, to: FloatArray, at: Int) {
                val px = (p[o] - b.spec.pivotX) * b.size
                val pz = (p[o + 2] - b.spec.pivotZ) * b.size
                to[at] = walker.x + px * c - pz * s; to[at + 1] = p[o + 1] * b.size; to[at + 2] = walker.z + px * s + pz * c
            }
            val trunk = walker.spine.size / 3
            val now = FloatArray(n * 9 + trunk * 3)
            for (k in 0 until n * 3) world(walker.joints, k * 3, now, k * 3)
            for (k in 0 until trunk) world(walker.spine, k * 3, now, n * 9 + k * 3)
            fun length(a: Int, d: Int) = sqrt((now[a] - now[d]).let { it * it } + (now[a + 1] - now[d + 1]).let { it * it } + (now[a + 2] - now[d + 2]).let { it * it }) / b.size
            var standing = 0
            for ((i, l) in legs.withIndex()) {
                val o = i * 9
                out.bone = max(out.bone, max(abs(length(o, o + 3) / l.upper - 1f), abs(length(o + 3, o + 6) / l.lower - 1f)))
                out.under = max(out.under, max(l.ankle[1] * b.size - now[o + 7], -now[o + 4]) / leg)
                if (!walker.planted(i)) { if (plant[i] != null) lifts[i]++; plant[i] = null; continue }
                standing++
                val first = plant[i] ?: floatArrayOf(now[o + 6], now[o + 8]).also { plant[i] = it }
                out.slip = max(out.slip, hypot(now[o + 6] - first[0], now[o + 8] - first[1]) / (0.35f * leg))
            }
            if (standing < walker.mustStand) out.tooFew++
            val before = was
            if (before != null && t > 0.5f) {
                val speed = FloatArray(now.size) { (now[it] - before[it]) / dt }
                val old = speedWas
                if (old != null) for (k in now.indices step 3) {
                    val a = sqrt((0..2).sumOf { ((speed[k + it] - old[k + it]) / (0.5f * (dt + dtWas))).toDouble().let { v -> v * v } }).toFloat() / 9.81f
                    if (k >= n * 9) out.jerkTrunk = max(out.jerkTrunk, a)
                    else if (k % 9 == 6) out.jerkFoot = max(out.jerkFoot, a) else if (k % 9 == 3) out.jerkKnee = max(out.jerkKnee, a)
                }
                speedWas = speed
                out.way += hypot(walker.x - x, walker.z - z) / leg
            }
            was = now; dtWas = dt; x = walker.x; z = walker.z
            // The goal rests from here on: in the last ten seconds there is no step and nothing but breath.
            if (t > end - 9f) {
                val first = still ?: now.also { still = it }
                for (k in now.indices) out.restless = max(out.restless, abs(now[k] - first[k]) / leg)
                if (standing < n) out.restless = max(out.restless, 1f)
            }
            if (film != null) lines += "$t $dt " + (0 until n).joinToString("") { if (walker.planted(it)) "1" else "0" } + " " + drawn(b, walker, ::world).joinToString(" ")
        }
        val g = path.goal(80f)
        out.over = walker.overReached
        out.left = hypot(walker.x - g[0] * leg, walker.z - g[1] * leg) / leg
        out.beat = lifts.max() / t
        film?.writeText("${b.name}, ${path.name}\n$n ${walker.spine.size / 3} $leg\n${b.spec.chains.joinToString(" ") { it.pieces.toString() }}\n" + lines.joinToString("\n"))
        return out
    }

    /** Legs, trunk, head and what hangs, in the world. */
    private fun drawn(b: MadeUpBeings.Being, w: Walker, world: (FloatArray, Int, FloatArray, Int) -> Unit): FloatArray {
        val points = ArrayList<FloatArray>()
        for (k in w.joints.indices step 3) points += w.joints.copyOfRange(k, k + 3)
        for (k in w.spine.indices step 3) points += w.spine.copyOfRange(k, k + 3)
        points += b.spec.head!!.let { w.move(b.spec.headBone, it[0], it[1], it[2]) }
        var bone = b.spec.firstChainBone
        for (c in b.spec.chains) for (p in 0 until c.pieces) {
            for (e in 0..1) points += w.move(bone, c.joints[(p + e) * 3], c.joints[(p + e) * 3 + 1], c.joints[(p + e) * 3 + 2])
            bone++
        }
        for (l in b.spec.legs.indices) {
            val a = b.spec.legs[l].ankle
            points += w.move(b.spec.firstLegBone + l * 3 + 2, a[0] + 0.18f * b.spec.legLength, 0.3f * a[1], a[2])
        }
        return FloatArray(points.size * 3).also { for ((i, p) in points.withIndex()) world(p, 0, it, i * 3) }
    }

    @Test
    fun anyBeingWalks() {
        val seed = MadeUpBeings.seed()
        val count = System.getenv("INKWEAVER_BEINGS")?.toIntOrNull() ?: 60
        val film = System.getenv("INKWEAVER_FILM")?.let { File(it).apply { mkdirs() } }
        println("seed $seed")
        val bad = ArrayList<String>()
        for (i in 0 until count) {
            val b = MadeUpBeings.being(seed + i)
            for ((p, path) in MadeUpBeings.paths.withIndex()) {
                val r = walk(b, path, film?.takeIf { i < 12 }?.resolve("$i-$p.txt"))
                val faults = listOfNotNull(
                    "slip".takeIf { r.slip > 0.01f }, "under".takeIf { r.under > 0.005f }, "bone".takeIf { r.bone > 0.01f },
                    "few".takeIf { r.tooFew > 0 }, "jolt".takeIf { r.jerkTrunk > 7f || r.jerkFoot > 60f || r.jerkKnee > 90f }, "restless".takeIf { r.restless > 0.02f },
                    "over".takeIf { r.over > 0 }, "left".takeIf { r.left > 0.35f },
                )
                println("${b.name}, ${path.name}: $r $faults")
                if (faults.isNotEmpty()) bad += "${b.name}, ${path.name}: $faults $r"
            }
        }
        assertTrue("${bad.size} of ${count * MadeUpBeings.paths.size}\n" + bad.take(20).joinToString("\n"), bad.isEmpty())
    }
}
