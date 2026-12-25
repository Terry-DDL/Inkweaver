package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormLimits
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Sculptor
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldPlan
import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-56: offline skin integrity replay across all stored AI answers and 200 random bodies.
 * Verifies per-frame vertex jumps (`<= 6 cm` body, `<= 15 cm` flapping wing tips), edge stretch/compression
 * (`<= 0.5%` outside `[0.5x, 1.6x]`), rest symmetry, and connected body parts.
 * Set `SKIN_DUMP=DIR` to dump 10-shot sequences for `tools/replay_render.py`.
 */
class SkinHoldsTest {
    private data class Metrics(
        val name: String,
        val jumpFrames6: Int,
        val jumpFrames12: Int,
        val maxBodyJump: Float,
        val maxFlapJump: Float,
        val worstBadEdgeShare: Float,
        val restErr: Float,
        val worstRadiusRatio: Float,
    )

    private fun replayOne(
        name: String,
        d: FormDesign,
        seconds: Float = 60f,
        dumpDir: File? = null,
        seed: Long = 1L,
        walkMode: Int = 1,
        limits: FormLimits = FormLimits(),
    ): Metrics {
        val m = Sculptor.build(d.parts, 0xffffff, limits) ?: return Metrics(name, 0, 0, 0f, 0f, 0f, 0f, 1f)
        val mesh = m.mesh
        var gy = 9f
        var maxRestR = 0.2f
        for (i in mesh.positions.indices step 3) {
            val x = mesh.positions[i]; val y = mesh.positions[i + 1]; val z = mesh.positions[i + 2]
            gy = min(gy, y)
            val r = sqrt(x * x + y * y + z * z)
            if (r > maxRestR) maxRestR = r
        }
        val nIdx = mesh.indices.size
        val restLen = FloatArray(nIdx)
        for (e in 0 until nIdx) {
            val u = mesh.indices[e] * 3
            val v = mesh.indices[if (e % 3 == 2) e - 2 else e + 1] * 3
            val dx = mesh.positions[u] - mesh.positions[v]
            val dy = mesh.positions[u + 1] - mesh.positions[v + 1]
            val dz = mesh.positions[u + 2] - mesh.positions[v + 2]
            restLen[e] = sqrt(dx * dx + dy * dy + dz * dz)
        }
        val fa = BodyFront.angle(d)
        val rig = PartRig.create(d, groundY = gy, frontAngle = fa) ?: return Metrics(name, 0, 0, 0f, 0f, 0f, 0f, 1f)
        val bind = rig.bindSmooth(mesh.positions, indices = mesh.indices)
        val isFlap = BooleanArray(bind.vertexCount)
        var wOff = 0
        for (v in 0 until bind.vertexCount) {
            var fw = 0f
            for (k in 0 until 4) {
                val w = bind.weights[wOff + k]
                if (w > 0f && rig.bones[bind.joints[wOff + k]].role == PartRig.Role.FLAP) fw += w
            }
            isFlap[v] = fw >= 0.25f
            wOff += 4
        }
        val life = CreatureLife(d, maxRestR, emptyList(), seed, frontAngle = fa, legCount = rig.legCount)
        val drive = RigDrive(PreparedPartRig(rig, mapOf(0 to bind)))
        val restOut = drive.pose[0]!!
        var restErr = 0f
        for (i in restOut.indices) restErr = max(restErr, abs(restOut[i] - mesh.positions[i]))

        fun headAt(t: Float): FloatArray = when (walkMode) {
            0 -> floatArrayOf(0f, 1.6f, 7f)
            1 -> floatArrayOf(0f, 1.6f, max(3f, 7f - 1.2f * max(0f, t - 5f)))
            2 -> floatArrayOf(0f, 1.6f, max(1.8f, 7f - 3.0f * max(0f, t - 3f)))
            else -> {
                val a = max(0f, t - 4f) * 0.45f
                val r = 3.2f
                floatArrayOf(sin(a) * r, 1.6f, cos(a) * r)
            }
        }

        val shots = floatArrayOf(0.05f, 3f, 8f, 12f, 16f, 20f, 26f, 32f, 40f, 55f)
        var shotIdx = 0
        if (dumpDir != null) {
            val dir = File(dumpDir, name).apply { mkdirs() }
            File(dir, "mesh.idx").writeText(mesh.indices.joinToString(" "))
        }

        val dt = 1f / 60f
        var t = 0f
        val prev = mesh.positions.copyOf()
        var jump6 = 0
        var jump12 = 0
        var maxBody = 0f
        var maxFlap = 0f
        var worstBad = 0f
        var worstR = 1f
        while (t < seconds) {
            t += dt
            val h = headAt(t)
            life.advance(t, h)
            drive.update(dt, life)
            val q = drive.pose[0]!!
            var bad = 0
            for (e in 0 until nIdx) {
                val r = restLen[e]
                if (r < 0.02f) continue
                val u = mesh.indices[e] * 3
                val v = mesh.indices[if (e % 3 == 2) e - 2 else e + 1] * 3
                val dx = q[u] - q[v]; val dy = q[u + 1] - q[v + 1]; val dz = q[u + 2] - q[v + 2]
                val dNow = sqrt(dx * dx + dy * dy + dz * dz)
                if (dNow > r * 1.6f || dNow < r * 0.5f) bad++
            }
            val badShare = bad.toFloat() / max(1, nIdx)
            if (badShare > worstBad) worstBad = badShare

            var stepBody = 0f
            var stepMaxAll = 0f
            var v = 0
            var i = 0
            while (i < q.size) {
                val dx = q[i] - prev[i]; val dy = q[i + 1] - prev[i + 1]; val dz = q[i + 2] - prev[i + 2]
                val j = sqrt(dx * dx + dy * dy + dz * dz)
                if (isFlap[v]) {
                    if (j > maxFlap) maxFlap = j
                } else {
                    if (j > stepBody) stepBody = j
                    if (j > maxBody) maxBody = j
                }
                if (j > stepMaxAll) stepMaxAll = j
                val rr = sqrt(q[i] * q[i] + q[i + 1] * q[i + 1] + q[i + 2] * q[i + 2]) / maxRestR
                if (rr > worstR) worstR = rr
                v++; i += 3
            }
            if (stepBody > 0.06f) jump6++
            if (stepMaxAll > 0.12f) jump12++
            System.arraycopy(q, 0, prev, 0, q.size)

            if (dumpDir != null && shotIdx < shots.size && t >= shots[shotIdx]) {
                val dir = File(dumpDir, name)
                File(dir, "shot$shotIdx.txt").printWriter().use { w ->
                    w.println("${life.offsetX} ${life.offsetY} ${life.offsetZ} ${life.yaw} ${h[2]} ${life.posture} ${"%.2f".format(t)}")
                    w.println(q.joinToString(" "))
                }
                shotIdx++
            }
        }
        return Metrics(name, jump6, jump12, maxBody, maxFlap, worstBad, restErr, worstR)
    }

    @Test
    fun storedFixturesHoldTogetherUnderReplay() {
        val dump = (System.getProperty("skin.dump") ?: System.getenv("SKIN_DUMP"))?.let { File(it) }
        val names = listOf("shelled", "cat", "bird", "fish", "winged", "long")
        for (name in names) {
            val d = (DesignParser.parse(File("src/test/resources/ai/answer-$name.json").readText()) as DesignResult.Success).design
            val res = replayOne(name, d, seconds = 60f, dumpDir = dump, seed = 1L, walkMode = 1)
            println(
                "REPLAY name=${res.name} jump>6cm=${res.jumpFrames6} jump>12cm=${res.jumpFrames12} " +
                    "maxBody=${"%.3f".format(res.maxBodyJump)} maxFlap=${"%.3f".format(res.maxFlapJump)} " +
                    "badEdge=${"%.2f".format(res.worstBadEdgeShare * 100f)}% restErr=${"%.4f".format(res.restErr)} rRatio=${"%.2f".format(res.worstRadiusRatio)}",
            )
            assertTrue("${res.name}: rest pose shifted (${res.restErr})", res.restErr < 1e-4f)
            assertTrue("${res.name}: body jump ${res.maxBodyJump} > 0.06 m", res.maxBodyJump <= 0.06f)
            assertTrue("${res.name}: flap jump ${res.maxFlapJump} > 0.15 m", res.maxFlapJump <= 0.15f)
            assertTrue("${res.name}: bad edges ${res.worstBadEdgeShare * 100f}% > 0.5%", res.worstBadEdgeShare <= 0.005f)
            assertTrue("${res.name}: part exploded (rRatio=${res.worstRadiusRatio})", res.worstRadiusRatio <= 2.6f)
        }
    }

    @Test
    fun twoHundredRandomBodiesHoldTogether() {
        val rng = Random(56L)
        val coarse = FormLimits(sculptureTriangles = 1200, sculptureStep = 0.08f, fieldCells = 12_000, fieldSamples = 500_000)
        var worstBody = 0f
        var worstFlap = 0f
        var worstEdge = 0f
        var tested = 0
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
            val d = FormDesign(
                "rand_$idx", "", DesignKind.CREATURE, null, Skin(SkinPattern.NONE, 0x8090a0, 0xd0a040, 0f),
                parts, listOf(Eye(headC, 0.07f, look, 0xe0b040, false)),
                WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
            )
            val walkMode = idx % 4
            val res = replayOne("rand_$idx", d, seconds = 60f, dumpDir = null, seed = idx + 1L, walkMode = walkMode, limits = coarse)
            worstBody = max(worstBody, res.maxBodyJump)
            worstFlap = max(worstFlap, res.maxFlapJump)
            worstEdge = max(worstEdge, res.worstBadEdgeShare)
            tested++
            assertTrue("rand_$idx (legs=$legs long=$isLong flat=$isFlat walk=$walkMode): bodyJump=${res.maxBodyJump}", res.maxBodyJump <= 0.06f)
            assertTrue("rand_$idx (legs=$legs): flapJump=${res.maxFlapJump}", res.maxFlapJump <= 0.15f)
            assertTrue("rand_$idx (legs=$legs): badEdge=${res.worstBadEdgeShare * 100f}%", res.worstBadEdgeShare <= 0.005f)
            assertTrue("rand_$idx: restErr=${res.restErr}", res.restErr < 1e-4f)
        }
        println("RANDOM_200 tested=$tested worstBody=${"%.3f".format(worstBody)} worstFlap=${"%.3f".format(worstFlap)} worstEdge=${"%.2f".format(worstEdge * 100f)}%")
    }
}
