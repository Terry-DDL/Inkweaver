package dev.inkweaver.app.paint

import dev.inkweaver.app.form.*
import java.io.File
import java.util.Random
import kotlin.math.*
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-58: the bend layer alone on the drawn body, without any limiter: no jumps and no torn skin. */
class BodyBendHoldsTest {
    private class Result(val jump: Float, val bad: Float, val badDetails: Float, val turned: Float, val pieces: Int)

    private fun run(d: FormDesign, seed: Long, limits: FormLimits = FormLimits()): Result? {
        val sculpt = Sculptor.build(d.parts, 0xffffff, limits) ?: return null
        val frame = BodyFrame(BodyFront.angle(d))
        val alone = BodyBend.createCanonical(d, frame) ?: return null
        val meshes = listOf(sculpt.mesh) + DetailBuilder.build(d.details, sculpt).map { it.mesh }
        val rest = meshes.map { m -> m.positions.copyOf().also { frame.toCanonInPlace(it) } }
        // Bound as the app does it: a drawn detail goes in one piece with the patch of skin it sits on.
        val rig = PartRig.create(d, groundY = sculpt.mesh.bounds.minY, frontAngle = BodyFront.angle(d))
        val own = rig?.bend
        val bend = own ?: alone
        val binds = if (own == null) rest.map { alone.bind(it) } else {
            val skin = rig.bindSmooth(sculpt.mesh.positions, indices = sculpt.mesh.indices)
            listOf(skin.bend!!) + meshes.drop(1).map { rig.bindDetailsByComponent(it.positions, it.indices, skinBind = skin).bend!! }
        }
        val prev = rest.map { it.copyOf() }
        val rng = Random(seed)
        var yaw = 0f; var turn = 0f; var look = 0f
        var jump = 0f; var bad = 0f; var badDetails = 0f; var turned = 0f
        val dt = 1f / 60f
        for (f in 0 until 1500) {
            // Sharp turns, sudden turns about and a head that looks to either side.
            if (f % 90 == 0) { turn = (rng.nextFloat() - 0.5f) * 5f; look = (rng.nextFloat() - 0.5f) * 3f }
            if (f % 400 == 399) yaw += 3f
            yaw += turn * dt
            bend.update(dt, 0f, 0f, yaw, 1f, look, if (f > 1300) 0f else 1f)
            turned = max(turned, abs(bend.headYaw))
            for ((k, m) in meshes.withIndex()) {
                val q = rest[k].copyOf()
                if (bend.active) bend.apply(binds[k], q)
                for (i in q.indices step 3) {
                    jump = max(jump, sqrt((q[i] - prev[k][i]).pow(2) + (q[i + 1] - prev[k][i + 1]).pow(2) + (q[i + 2] - prev[k][i + 2]).pow(2)))
                }
                q.copyInto(prev[k])
                if (f % 10 != 0) continue
                var broken = 0; var all = 0
                for (e in m.indices.indices) {
                    val u = m.indices[e] * 3; val v = m.indices[if (e % 3 == 2) e - 2 else e + 1] * 3
                    fun length(p: FloatArray) = sqrt((p[u] - p[v]).pow(2) + (p[u + 1] - p[v + 1]).pow(2) + (p[u + 2] - p[v + 2]).pow(2))
                    val was = length(rest[k]); if (was < 0.02f) continue
                    all++
                    val now = length(q)
                    if (now > was * 1.6f || now < was * 0.5f) broken++
                }
                val share = broken.toFloat() / max(1, all)
                if (k == 0) bad = max(bad, share) else badDetails = max(badDetails, share)
            }
        }
        return Result(jump, bad, badDetails, turned, bend.joints)
    }

    private fun check(name: String, r: Result) {
        assertTrue("$name: jump ${r.jump} m", r.jump <= 0.04f)
        assertTrue("$name: bad edges ${r.bad * 100}%", r.bad <= 0.005f)
        assertTrue("$name: bad detail edges ${r.badDetails * 100}%", r.badDetails <= 0.005f)
    }

    @Test
    fun storedFixturesHoldUnderTheBendAlone() {
        val results = listOf("shelled", "cat", "bird", "fish", "winged", "long").mapNotNull { name ->
            val d = (DesignParser.parse(File("src/test/resources/ai/answer-$name.json").readText()) as DesignResult.Success).design
            run(d, 1L)?.also {
                println("BEND $name jump=${it.jump} bad=${it.bad * 100}% details=${it.badDetails * 100}% head=${it.turned} joints=${it.pieces}")
            }?.let { name to it }
        }
        results.forEach { check(it.first, it.second) }
    }

    @Test
    fun twoHundredRandomBodiesHoldUnderTheBendAlone() {
        val rng = Random(56L)
        val coarse = FormLimits(sculptureTriangles = 1200, sculptureStep = 0.08f, fieldCells = 12_000, fieldSamples = 500_000)
        var jump = 0f; var bad = 0f; var details = 0f; var heads = 0; var long = 0
        for (idx in 0 until 200) {
            val front = rng.nextFloat() * (2f * PI.toFloat()) - PI.toFloat()
            val c = cos(front); val s = sin(front)
            fun rot(x: Float, y: Float, z: Float) = P3(x * c - z * s, y, x * s + z * c)
            val isLong = rng.nextInt(4) == 0
            val isFlat = !isLong && rng.nextInt(3) == 0
            val legs = rng.nextInt(13) // 0..12
            val parts = ArrayList<Part>()
            val bodyLen = if (isLong) 1.6f + rng.nextFloat() * 0.9f else 0.7f + rng.nextFloat() * 0.7f
            val bodyH = if (isFlat) 0.25f + rng.nextFloat() * 0.15f else 0.35f + rng.nextFloat() * 0.35f
            val bodyW = if (isFlat) 0.65f + rng.nextFloat() * 0.45f else 0.30f + rng.nextFloat() * 0.25f
            val cy = if (legs == 0) 0.55f else 0.85f + rng.nextFloat() * 0.45f
            if (isLong) {
                val n = 5
                val nodes = FloatArray(n * 4)
                for (k in 0 until n) {
                    val u = k.toFloat() / (n - 1)
                    val p = rot((0.5f - u) * bodyLen * 2f, cy + sin(u * 3f) * 0.12f, sin(u * 4f) * 0.15f)
                    nodes[k * 4] = p.x; nodes[k * 4 + 1] = p.y; nodes[k * 4 + 2] = p.z; nodes[k * 4 + 3] = 0.16f + 0.1f * (1f - u)
                }
                parts += Limb(nodes, blend = 0.18f, mirror = false, move = null)
            } else {
                parts += Ball(rot(0f, cy, 0f), P3(bodyLen, bodyH, bodyW), blend = 0.2f, cut = false, mirror = false)
            }
            val pairs = legs / 2
            for (pair in 0 until pairs) {
                val fx = if (pairs <= 1) 0f else (0.5f - pair.toFloat() / (pairs - 1)) * bodyLen * 1.1f
                val sideZ = bodyW * 0.65f
                val kneeOut = if (isFlat) 0.35f else 0.08f
                val segs = if (rng.nextBoolean()) 3 else 2
                for (side in floatArrayOf(1f, -1f)) {
                    val nodes = FloatArray((segs + 1) * 4)
                    for (k in 0..segs) {
                        val u = k.toFloat() / segs
                        val lx = fx + (if (k == 1) 0.12f else 0f)
                        val ly = cy * (1f - u) + 0.06f
                        val lz = side * (sideZ + kneeOut * sin(u * PI.toFloat()))
                        val p = rot(lx, ly, lz)
                        nodes[k * 4] = p.x; nodes[k * 4 + 1] = p.y; nodes[k * 4 + 2] = p.z; nodes[k * 4 + 3] = 0.1f - 0.03f * u
                    }
                    parts += Limb(nodes, blend = 0.1f, mirror = false, move = PartMove.STEP)
                }
            }
            if (rng.nextInt(4) == 0) {
                for (side in floatArrayOf(1f, -1f)) {
                    val a = rot(0f, cy + 0.15f, side * bodyW * 0.5f)
                    val b = rot(-0.2f, cy + 0.55f, side * (bodyW + 0.45f))
                    val c2 = rot(-0.35f, cy + 0.85f, side * (bodyW + 0.85f))
                    parts += Limb(floatArrayOf(a.x, a.y, a.z, 0.1f, b.x, b.y, b.z, 0.07f, c2.x, c2.y, c2.z, 0.04f), blend = 0.1f, mirror = false, move = PartMove.FLAP)
                }
            }
            val headC = rot(bodyLen * 0.7f, cy + bodyH * 0.4f, 0f)
            val look = rot(1f, 0f, 0f)
            val whiskers = Line(listOf(headC, P3(headC.x + look.x * 0.3f, headC.y + 0.1f, headC.z + look.z * 0.3f)), 0.02f, 0x101010, false)
            // Half of them have their eyes on a head of their own, on a neck of any direction.
            val apart = if (idx % 2 == 0) P3(headC.x + look.x * 0.35f, headC.y + rng.nextFloat() * 0.5f, headC.z + look.z * 0.35f) else headC
            if (idx % 2 == 0) parts += Ball(apart, P3(0.28f, 0.25f, 0.26f), blend = 0.1f, cut = false, mirror = false)
            val eye = P3(apart.x + look.x * 0.25f, apart.y + 0.05f, apart.z + look.z * 0.25f)
            val hair = Line(listOf(eye, P3(eye.x + look.x * 0.3f, eye.y - 0.1f, eye.z + look.z * 0.3f)), 0.02f, 0x101010, false)
            val d = FormDesign(
                "rand_$idx", "", DesignKind.CREATURE, null, Skin(SkinPattern.NONE, 0x8090a0, 0xd0a040, 0f),
                parts, listOf(Eye(eye, 0.07f, look, 0xe0b040, false), if (idx % 2 == 0) hair else whiskers),
                WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
            )
            val r = run(d, idx + 1L, coarse) ?: continue
            jump = max(jump, r.jump); bad = max(bad, r.bad); details = max(details, r.badDetails)
            if (r.turned > 0.1f) heads++
            if (r.pieces > 0) long++
            check("rand_$idx", r)
        }
        println("BEND_200 jump=$jump bad=${bad * 100}% details=${details * 100}% headsTurned=$heads long=$long")
    }
}
