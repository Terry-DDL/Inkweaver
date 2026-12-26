package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormLimits
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LegShells
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Sculptor
import dev.inkweaver.app.form.Sculpture
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldPlan
import java.util.Random
import java.util.stream.Collectors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-114: on made-up walkers no leg's head ever leaves its trunk, and neither skin is torn. */
class LegShellsTest {
    private val limits = FormLimits(sculptureTriangles = 2400, sculptureStep = 0.06f, fieldCells = 60_000, fieldSamples = 1_500_000)

    private fun being(seed: Long): FormDesign {
        val r = Random(seed)
        fun f(a: Float, b: Float) = a + r.nextFloat() * (b - a)
        val pairs = 1 + r.nextInt(6)
        val long = f(0.45f, 1.3f); val high = f(0.22f, 0.5f); val wide = f(0.22f, 0.55f)
        val legLen = f(0.3f, 1.1f); val thick = f(0.05f, 0.14f)
        val cy = legLen + high * 0.5f
        val parts = ArrayList<Part>()
        parts += Ball(P3(0f, cy, 0f), P3(long, high, wide), cut = false, blend = 0.15f, mirror = false)
        val headX = -long * f(0.85f, 1.15f); val headY = cy + high * f(0.2f, 1.3f); val headR = f(0.15f, 0.32f)
        parts += Ball(P3(headX, headY, 0f), P3(headR, headR, headR), cut = false, blend = 0.12f, mirror = false)
        for (pair in 0 until pairs) {
            val x = if (pairs == 1) f(-0.1f, 0.1f) else long * 0.7f * (2f * pair / (pairs - 1) - 1f)
            val knee = f(-0.15f, 0.15f); val foot = f(-0.1f, 0.1f)
            for (side in floatArrayOf(1f, -1f)) {
                val z = side * wide * f(0.55f, 0.85f)
                parts += Limb(
                    floatArrayOf(
                        x, cy - high * f(0.2f, 0.5f), z, thick * f(0.9f, 1.3f),
                        x + knee, cy * 0.5f, z * f(1f, 1.2f), thick,
                        x + foot, thick * 0.7f, z * f(1f, 1.2f), thick * 0.7f,
                    ),
                    blend = 0.1f, mirror = false, move = PartMove.STEP,
                )
            }
        }
        val eyes = Eye(P3(headX - headR * 0.8f, headY, headR * 0.4f), 0.05f, P3(-1f, 0f, 0.3f), 0x202020, true)
        return FormDesign(
            "being_$seed", "", DesignKind.CREATURE, null, Skin(SkinPattern.NONE, 0x8090a0, 0xd0a040, 0f), parts, listOf(eyes),
            WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
        )
    }

    private fun sculpt(d: FormDesign, shelled: Boolean, parts: List<Part> = d.parts): Sculpture {
        val fa = BodyFront.angle(d)
        return Sculptor.build(
            parts, 0xffffff, limits, organic = true, frontX = kotlin.math.cos(fa), frontZ = sin(fa),
            eyes = d.details.filterIsInstance<Eye>(), details = d.details,
            walkingLegs = if (shelled) PartRig.walkingLegs(d) else emptyList(),
        )!!
    }

    /** Whether p is inside the closed surface, by the odd number of triangles a ray from it goes through. */
    private fun inside(pos: FloatArray, tris: IntArray, x: Float, y: Float, z: Float): Boolean {
        val dx = 0.5377f; val dy = 0.7071f; val dz = 0.4591f
        var hits = 0
        for (t in tris.indices step 3) {
            val a = tris[t] * 3; val b = tris[t + 1] * 3; val c = tris[t + 2] * 3
            val ux = pos[b] - pos[a]; val uy = pos[b + 1] - pos[a + 1]; val uz = pos[b + 2] - pos[a + 2]
            val vx = pos[c] - pos[a]; val vy = pos[c + 1] - pos[a + 1]; val vz = pos[c + 2] - pos[a + 2]
            val px = dy * vz - dz * vy; val py = dz * vx - dx * vz; val pz = dx * vy - dy * vx
            val det = ux * px + uy * py + uz * pz
            if (abs(det) < 1e-12f) continue
            val sx = x - pos[a]; val sy = y - pos[a + 1]; val sz = z - pos[a + 2]
            val u = (sx * px + sy * py + sz * pz) / det
            if (u < 0f || u > 1f) continue
            val qx = sy * uz - sz * uy; val qy = sz * ux - sx * uz; val qz = sx * uy - sy * ux
            val v = (dx * qx + dy * qy + dz * qz) / det
            if (v < 0f || u + v > 1f) continue
            if ((vx * qx + vy * qy + vz * qz) / det > 0f) hits++
        }
        return hits % 2 == 1
    }

    private class Seen(val seed: Long, val heads: Int, val out: Int, val bad: Float, val trunkBad: Float, val triangles: Int, val single: Int, val swing: Float)

    private fun walk(seed: Long): Seen? {
        val d = being(seed)
        if (PartRig.walkingLegs(d).isEmpty()) return null
        val sc = sculpt(d, true)
        val shells = sc.shells ?: return Seen(seed, 0, 0, 1f, 1f, sc.mesh.triangleCount, 0, 0f)
        val p = sc.mesh.positions
        var gy = 9f; var maxR = 0.2f
        for (i in p.indices step 3) { gy = min(gy, p[i + 1]); maxR = max(maxR, hypot(p[i], p[i + 2])) }
        val fa = BodyFront.angle(d)
        val rig = PartRig.create(d, groundY = gy, frontAngle = fa)!!
        val bind = rig.bindSmooth(p, indices = sc.mesh.indices)
        val drive = RigDrive(PreparedPartRig(rig, mapOf(0 to bind), shells = shells))
        val life = CreatureLife(d, maxR * 0.85f, emptyList(), seed, legCount = rig.legCount, frontAngle = fa)
        val tris = sc.mesh.indices
        fun of(k: Int) = tris.indices.step(3).filter { shells.ofVertex(tris[it]) == k }.flatMap { listOf(tris[it], tris[it + 1], tris[it + 2]) }.toIntArray()
        val trunk = of(LegShells.TRUNK)
        // The head of each leg: what of its skin is within the head's radius of the point it turns about.
        val heads = (0 until sc.mesh.vertexCount).filter { v ->
            val k = shells.ofVertex(v)
            k >= 0 && shells.legs[k].let { l ->
                val dx = p[v * 3] - l.hipX; val dy = p[v * 3 + 1] - l.hipY; val dz = p[v * 3 + 2] - l.hipZ
                sqrt(dx * dx + dy * dy + dz * dz) <= l.headRadius * 1.02f
            }
        }
        var t = 0f; var frame = 0; var out = 0; var seen = 0; var bad = 0f; var trunkBad = 0f; var swing = 0f
        var z = 7f
        while (t < 14f) {
            val dt = 1f / 60f
            t += dt; frame++
            if (t > 1f && t < 6f) z -= 1.2f * dt else if (t > 8f) z += 1.2f * dt
            life.advance(t, floatArrayOf(if (t > 10f) 2.5f else 0f, 1.65f, z))
            drive.update(dt, life)
            val q = drive.pose[0]!!
            for (i in q.indices) swing = max(swing, abs(q[i] - p[i]))
            if (frame % 20 != 0) continue
            for (v in heads) {
                seen++
                if (!inside(q, trunk, q[v * 3], q[v * 3 + 1], q[v * 3 + 2])) out++
            }
            // Each shell's edges by themselves.
            for (k in -1 until shells.legs.size) {
                var n = 0; var torn = 0
                for (i in tris.indices step 3) if (shells.ofVertex(tris[i]) == k) for (e in 0..2) {
                    val a = tris[i + e] * 3; val b = tris[i + (e + 1) % 3] * 3
                    fun len(s: FloatArray) = sqrt((s[a] - s[b]).let { it * it } + (s[a + 1] - s[b + 1]).let { it * it } + (s[a + 2] - s[b + 2]).let { it * it })
                    val rest = len(p)
                    if (rest < 0.01f) continue
                    n++
                    val ratio = len(q) / rest
                    if (ratio > 1.6f || ratio < 0.5f) torn++
                }
                if (k < 0) trunkBad = max(trunkBad, torn.toFloat() / max(n, 1)) else bad = max(bad, torn.toFloat() / max(n, 1))
            }
        }
        return Seen(seed, seen, out, bad, trunkBad, sc.mesh.triangleCount, sculpt(d, false).mesh.triangleCount, swing)
    }

    @Test
    fun legHeadsStayInsideTheTrunkAsFortyMadeUpWalkersWalk() {
        val first = System.getenv("HIP_SEED")?.toLong() ?: (System.nanoTime() % 1_000_000L)
        val all = (first until first + 40).toList().parallelStream().map { walk(it) }.collect(Collectors.toList()).filterNotNull()
        println("HIP seed=$first beings=${all.size} heads=${all.sumOf { it.heads }} out=${all.sumOf { it.out }} worstLeg=${"%.2f".format(all.maxOf { it.bad } * 100)}% worstTrunk=${"%.2f".format(all.maxOf { it.trunkBad } * 100)}% " +
            "meanLeg=${"%.2f".format(all.map { it.bad }.average() * 100)}% meanTrunk=${"%.2f".format(all.map { it.trunkBad }.average() * 100)}% " +
            "tris=${"%.3f".format(all.sumOf { it.triangles }.toFloat() / all.sumOf { it.single })} unshelled=${all.count { it.heads == 0 }}")
        assertTrue("seed $first: too few walk", all.size >= 30)
        val fails = all.filter { it.heads == 0 || it.out > 0 || it.bad > 0.08f || it.trunkBad > 0.045f || it.triangles > it.single * 1.1f || it.swing < 0.05f }
        assertTrue(
            "seed $first: " + fails.joinToString { "${it.seed} out=${it.out}/${it.heads} bad=${it.bad} tris=${it.triangles}/${it.single} swing=${it.swing}" },
            fails.isEmpty(),
        )
    }

    /**
     * How far the trunk's shell stands out of the same trunk without legs, in thicknesses of the nearest leg: the
     * value that only one vertex in twenty of those about the hips exceeds.
     */
    private fun haunch(seed: Long): Float {
        val d = being(seed)
        val sc = sculpt(d, true)
        val shells = sc.shells ?: return 0f
        val legs = PartRig.walkingLegs(d)
        val bare = sculpt(d, false, d.parts.filterNot { p -> legs.any { it.limb === p } })
        val p = sc.mesh.positions
        val out = ArrayList<Float>()
        for (v in 0 until sc.mesh.vertexCount) {
            if (shells.ofVertex(v) != LegShells.TRUNK) continue
            for (l in shells.legs) {
                val dx = p[v * 3] - l.hipX; val dy = p[v * 3 + 1] - l.hipY; val dz = p[v * 3 + 2] - l.hipZ
                if (sqrt(dx * dx + dy * dy + dz * dz) > 3f * l.headRadius) continue
                out.add(max(0f, bare.field.sample(p[v * 3], p[v * 3 + 1], p[v * 3 + 2])) / l.headRadius)
                break
            }
        }
        out.sort()
        return if (out.isEmpty()) 0f else out[out.size * 95 / 100]
    }

    @Test
    fun noHaunchSwellsOverTheLegs() {
        val first = System.getenv("HIP_SEED")?.toLong() ?: (System.nanoTime() % 1_000_000L)
        val all = (first until first + 40).toList().parallelStream().map { it to haunch(it) }.collect(Collectors.toList())
        println("HAUNCH seed=$first mean=${all.map { it.second }.average()} worst=${all.maxOf { it.second }}")
        val fails = all.filter { it.second > 1f }
        assertTrue("seed $first: " + fails.joinToString { "${it.first}=${it.second}" }, fails.isEmpty())
    }
}
