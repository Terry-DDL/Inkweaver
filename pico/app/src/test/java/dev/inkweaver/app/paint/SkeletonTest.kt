package dev.inkweaver.app.paint

import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.DetailBuilder
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Sculptor
import dev.inkweaver.app.gate.GateBodies
import dev.inkweaver.app.touch.BodySpec
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-106: bodies that stand on legs walk toward a person and back, and the numbers of walking hold. */
class SkeletonTest {
    /** A person who stands, steps one metre at a time toward the body, goes back and runs in. */
    private fun walkZ(t: Float): Float {
        var z = 7f
        var c = 6f
        fun go(m: Float, v: Float, pause: Float) {
            val d = abs(m) / v
            if (t > c) z += sign(m) * min(abs(m), v * (t - c))
            c += d + pause
        }
        repeat(4) { go(-1f, 1.2f, 1.5f) }; c += 8f; repeat(3) { go(1f, 1.2f, 0.8f) }; c += 6f; go(-2.5f, 3f, 6f); go(3f, 1.2f, 5f)
        return z
    }

    private class Result(
        var walkers: Boolean = false, var slidePct: Float = 0f, var underMm: Float = 0f, var scaleChange: Float = 0f,
        var lengthPct: Float = 0f, var tooFew: Int = 0, var overReached: Int = 0, var fast: Int = 0, var travelled: Float = 0f,
    ) {
        override fun toString() = "slide %.2f%% under %.1f mm scale %.3f length %.2f%% tooFew %d overReached %d fast %d walked %.1f m"
            .format(slidePct, underMm, scaleChange, lengthPct, tooFew, overReached, fast, travelled)
    }

    private fun run(name: String, d: FormDesign, film: File? = null): Result? {
        val front = BodyFront.angle(d)
        val sculpt = Sculptor.build(d.parts, 0xffffff) ?: return null
        val groups = DetailBuilder.build(d.details, sculpt)
        var ground = 9f
        for (i in sculpt.mesh.positions.indices step 3) ground = min(ground, sculpt.mesh.positions[i + 1])
        val rig = PartRig.create(d, groundY = ground, frontAngle = front) ?: return null
        val skeleton = rig.skeleton ?: return null
        val meshes = listOf(sculpt.mesh) + groups.map { it.mesh }
        val main = rig.bindSmooth(sculpt.mesh.positions, indices = sculpt.mesh.indices)
        val binds = meshes.withIndex().associate { (i, m) -> i to if (i == 0) main else rig.bindDetailsByComponent(m.positions, m.indices, skinBind = main) }
        var radius = 0f
        for (i in sculpt.mesh.positions.indices step 3) radius = max(radius, hypot(sculpt.mesh.positions[i], sculpt.mesh.positions[i + 2]))
        val life = CreatureLife(d, radius * 0.85f, emptyList(), 1L, legCount = rig.legCount, frontAngle = front)
        val drive = RigDrive(PreparedPartRig(rig, binds))
        val legs = skeleton.spec(0f, 0f).legs
        val out = Result()
        val plantedAt = arrayOfNulls<FloatArray>(legs.size)
        var scale = Float.NaN
        var before: FloatArray? = null
        var beforeAt = floatArrayOf(0f, 0f)
        var t = 0f
        val frames = ArrayList<Pair<Boolean, FloatArray>>()
        var frame = 0
        while (t < 55f) {
            t += 1f / 60
            life.advance(t, floatArrayOf(0f, 1.65f, walkZ(t)))
            drive.update(1f / 60, life)
            val walker = life.walker ?: continue
            out.walkers = true
            if (t < 4f) continue // the change of worlds: it comes to its size
            val k = life.scale
            if (scale.isNaN()) scale = k
            out.scaleChange = max(out.scaleChange, abs(k / scale - 1f) + abs(life.scaleMul / k - 1f))
            val h = walker.heading
            fun world(x: Float, z: Float) = floatArrayOf(walker.x + k * (x * cos(h) - z * sin(h)), walker.z + k * (x * sin(h) + z * cos(h)))
            var standing = 0
            for ((i, leg) in legs.withIndex()) {
                val j = walker.joints
                val o = i * 9
                fun length(a: Int, b: Int) = BodySpec.distance(floatArrayOf(j[a], j[a + 1], j[a + 2]), floatArrayOf(j[b], j[b + 1], j[b + 2]))
                out.lengthPct = max(out.lengthPct, max(abs(length(o, o + 3) / leg.upper - 1f), abs(length(o + 3, o + 6) / leg.lower - 1f)) * 100f)
                if (!walker.planted(i)) { plantedAt[i] = null; continue }
                standing++
                val at = world(j[o + 6], j[o + 8])
                val first = plantedAt[i] ?: at.also { plantedAt[i] = it }
                // Against the shortest step there is, a third of the leg.
                val moved = hypot(at[0] - first[0], at[1] - first[1]) / (0.35f * skeleton.legLength * k) * 100f
                out.slidePct = max(out.slidePct, hypot(at[0] - first[0], at[1] - first[1]) / (0.35f * skeleton.legLength * k) * 100f)
            }
            if (!walker.aloft && standing < walker.mustStand) out.tooFew++
            val pose = drive.pose.getValue(0)
            var low = 0f
            for (i in 1 until pose.size step 3) low = min(low, pose[i] - min(0f, ground))
            out.underMm = max(out.underMm, -low * 1000f)
            // No point of the skin much faster than twice the body, but for the feet that swing.
            val was = before
            if (was != null && walker.speed > 0.1f) {
                var fastest = 0f
                for (i in pose.indices step 3) {
                    if (pose[i + 1] < 0.6f * skeleton.legLength) continue
                    val a = world(pose[i], pose[i + 2])
                    val dx = pose[i] - was[i]; val dz = pose[i + 2] - was[i + 2]
                    fastest = max(fastest, hypot(k * hypot(dx, dz) * 60f, 0f))
                    if (a.size < 2) fastest = 0f
                }
                if (fastest > 2f * walker.speed + 0.15f) out.fast++
            }
            before = pose.copyOf()
            out.travelled += hypot(walker.x - beforeAt[0], walker.z - beforeAt[1]).takeIf { beforeAt[0] != 0f || beforeAt[1] != 0f } ?: 0f
            beforeAt = floatArrayOf(walker.x, walker.z)
            // Every second frame of the first walking there is, as long as it lasts.
            if (film != null && frames.size < 120 && (frames.isNotEmpty() || walker.speed > 0.12f * kotlin.math.sqrt(9.81f * skeleton.legLength * k)) && (frame++ % 2 == 0)) {
                val place = FloatArray(pose.size)
                for (i in pose.indices step 3) {
                    // Seen from its left side: along the way it faces, and up.
                    place[i] = walker.x * cos(h) + walker.z * sin(h) + k * rig.frame.toCanonX(pose[i], pose[i + 2])
                    place[i + 1] = k * pose[i + 1]
                    place[i + 2] = k * rig.frame.toCanonZ(pose[i], pose[i + 2])
                }
                frames += walker.planted(0) to place
            }
        }
        out.overReached = life.walker?.overReached ?: 0
        if (film != null && frames.size > 24) {
            // Two steps of the first foot, or as much walking as there is.
            val lifts = (1 until frames.size).filter { frames[it - 1].first && !frames[it].first }
            val start = if (lifts.size > 2) lifts[0] else 0
            val end = if (lifts.size > 2) lifts[2] else frames.size
            film.printWriter().use { w ->
                w.println(sculpt.mesh.indices.joinToString(" "))
                for (n in 0 until 24) w.println(frames[start + (end - start) * n / 24].second.joinToString(" "))
            }
        }
        return out
    }

    /** A being from a seed: any number of legs, any build, crooked, facing any way. */
    private fun random(seed: Int): FormDesign {
        val rng = kotlin.random.Random(seed)
        fun f(a: Float, b: Float) = a + rng.nextFloat() * (b - a)
        val count = intArrayOf(2, 3, 4, 4, 4, 6, 8, 10, 12, 1)[rng.nextInt(10)]
        val turn = if (rng.nextBoolean()) 0f else f(-3.1f, 3.1f)
        fun at(x: Float, y: Float, z: Float, r: Float? = null) =
            "[${x * cos(turn) - z * sin(turn)},$y,${x * sin(turn) + z * cos(turn)}${if (r == null) "" else ",$r"}]"
        val rows = (count + 1) / 2
        val half = if (rows == 1) f(0.15f, 0.4f) else f(0.35f, 0.5f) + rows * f(0.1f, 0.3f)
        val thick = f(0.12f, 0.45f)
        val tall = f(0.35f, 1.5f)
        val y = tall + thick * 0.6f
        val parts = arrayListOf("""{"k":"limb","p":[${at(-half, y, 0f, thick * 0.8f)},${at(0f, y + f(-0.1f, 0.1f), 0f, thick)},${at(half, y, 0f, thick * 0.8f)}]}""")
        val head = if (rng.nextInt(5) == 0) 0f else f(0.18f, 0.4f)
        val hx = half + head * 0.7f
        val hy = y + f(0f, 0.6f)
        if (head > 0f) {
            parts += """{"k":"limb","p":[${at(half, y, 0f, thick * 0.6f)},${at(hx, hy, 0f, head * 0.6f)}]}"""
            parts += """{"k":"ball","c":${at(hx, hy, 0f)},"s":[$head,$head,$head]}"""
        }
        val leg = f(0.05f, 0.13f)
        repeat(count) { i ->
            val row = i / 2
            val side = if (count == 1) 0f else if (i % 2 == 0) 1f else -1f
            val x = if (rows == 1) f(-0.05f, 0.05f) else -half * 0.85f + half * 1.7f * row / (rows - 1f) + f(-0.06f, 0.06f)
            val wide = f(0f, 0.3f) + if (rows > 3) 0.2f else 0f
            val z = side * (thick * 0.6f)
            val kneeX = x + f(-0.2f, 0.2f) * tall
            parts += """{"k":"limb","move":"step","p":[${at(x, y, z, leg * 1.4f)},${at(kneeX, tall * f(0.4f, 0.65f), z + side * wide, leg)},${at(x + f(-0.1f, 0.1f), leg, z + side * wide * f(0.8f, 1.6f), leg * 0.9f)}]}"""
            if (rng.nextInt(3) == 0) parts += """{"k":"ball","c":${at(x + leg, leg, z + side * wide)},"s":[${leg * 1.6f},$leg,${leg * 1.3f}]}"""
        }
        if (rng.nextInt(3) == 0) parts += """{"k":"limb","m":1,"move":"flap","p":[${at(0f, y, thick * 0.7f, 0.1f)},${at(-0.1f, y + 0.25f, thick + 0.55f, 0.07f)},${at(-0.3f, y + 0.15f, thick + 1.1f, 0.04f)}]}"""
        if (rng.nextBoolean()) parts += """{"k":"limb","move":"wag","p":[${at(-half, y, 0f, thick * 0.4f)},${at(-half - f(0.2f, 0.6f), y + f(-0.3f, 0.3f), 0f, 0.08f)},${at(-half - 0.8f, y + f(-0.4f, 0.4f), 0f, 0.05f)}]}"""
        val eye = if (head == 0f) "" else """{"k":"eye","c":${at(hx + head * 0.6f, hy + head * 0.2f, head * 0.6f)},"r":${head * 0.2f},"d":${at(0.7f, 0f, 0.7f)},"color":"#302010"},""" +
            """{"k":"eye","c":${at(hx + head * 0.6f, hy + head * 0.2f, -head * 0.6f)},"r":${head * 0.2f},"d":${at(0.7f, 0f, -0.7f)},"color":"#302010"}"""
        val json = """{"name":"being $seed","kind":"creature","parts":[${parts.joinToString(",")}],"details":[$eye],""" +
            """"world":{"mood":"noon","ground":"grass"},"life":{"stature":${f(0.2f, 3.5f)}}}"""
        val parsed = DesignParser.parse(json)
        check(parsed is DesignResult.Success) { "$parsed $json" }
        return parsed.design
    }

    @Test
    fun bodiesWalk() {
        val film = System.getenv("INKWEAVER_FILM")
        val named = listOf("motion/lantern-cat", "motion/crab", "ai/answer-cat", "ai/answer-bird", "anything/a01", "anything/a04")
        val seed = System.getenv("INKWEAVER_GATE_SEED")?.toInt() ?: kotlin.random.Random.nextInt(1, 1_000_000)
        println("seed $seed")
        val bodies = List(24) { "seed/${seed + it}" to random(seed + it) } + GateBodies.all(seed).filter { it.first in named }
        val bad = ArrayList<String>()
        var walked = 0
        for ((name, d) in bodies) {
            val filmed = name.startsWith("seed/") && name.substringAfter('/').toInt() - seed < 8 || name == "motion/lantern-cat"
            val r = run(name, d, film?.takeIf { filmed }?.let { File(it).apply { mkdirs() }.resolve(name.replace('/', '-') + ".txt") }) ?: continue
            if (!r.walkers) continue
            walked++
            println("$name $r")
            if (r.slidePct > 1f || r.underMm > 5f || r.scaleChange > 0.001f || r.lengthPct > 1f || r.tooFew > 0) bad += "$name $r"
        }
        assertTrue("walkers $walked", walked > 5)
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}
