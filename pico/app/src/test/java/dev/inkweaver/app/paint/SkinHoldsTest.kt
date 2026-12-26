package dev.inkweaver.app.paint

import java.util.stream.Collectors
import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.DetailBuilder
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.Fan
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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-58: raw skin integrity replay BEFORE any emergency brake across all stored AI answers and 200 random bodies.
 * Verifies body vs face front angle, raw PartRig leg/wing motion (`<= 6 cm`, flap `<= 15 cm`), rigid detail root
 * anchoring (`<= 2 cm` drift), whole-subject emergency brake (`<= 1%` frames, never `< 0.8`), and coloured r2 dumps.
 */
class SkinHoldsTest {
    private data class Metrics(
        val name: String,
        val frontDeg: Float,
        val faceDeg: Float?,
        val rawBodyJump: Float,
        val rawFlapJump: Float,
        val rawBodyJumps6: Int,
        val rawBadBody: Float,
        val rawBadDetail: Float,
        val detailDrift: Float,
        val brakeFrames: Int,
        val totalFrames: Int,
        val minBrake: Float,
        val restErr: Float,
        val jerk: Float = 0f,
    )

    /** Owner's own way of walking from replay/Replay2.kt. */
    private fun walkZ(t: Float): Float {
        var z = 7f; var c = 6f
        fun go(m: Float, v: Float, pause: Float) {
            val d = abs(m) / v
            if (t > c) z += sign(m) * min(abs(m), v * (t - c))
            c += d + pause
        }
        repeat(4) { go(-1f, 1.2f, 1.5f) }; c += 8f
        repeat(3) { go(1f, 1.2f, 0.8f) }; c += 6f
        go(-2.5f, 3f, 6f); go(3f, 1.2f, 5f)
        return z
    }

    private fun maxDetailAnchorDrift(skinBind: PartRig.SkinBinding, detailBinds: List<PartRig.SkinBinding>): Float {
        var worst = 0f
        for (db in detailBinds) {
            for (a in db.detailAnchors) {
                val d0 = db.restDesignPos; val s0 = skinBind.restDesignPos
                val d1 = db.outPos; val s1 = skinBind.outPos
                val r0 = sqrt(
                    (d0[a.detailVertex * 3] - s0[a.skinVertex * 3]) * (d0[a.detailVertex * 3] - s0[a.skinVertex * 3]) +
                        (d0[a.detailVertex * 3 + 1] - s0[a.skinVertex * 3 + 1]) * (d0[a.detailVertex * 3 + 1] - s0[a.skinVertex * 3 + 1]) +
                        (d0[a.detailVertex * 3 + 2] - s0[a.skinVertex * 3 + 2]) * (d0[a.detailVertex * 3 + 2] - s0[a.skinVertex * 3 + 2]),
                )
                val r1 = sqrt(
                    (d1[a.detailVertex * 3] - s1[a.skinVertex * 3]) * (d1[a.detailVertex * 3] - s1[a.skinVertex * 3]) +
                        (d1[a.detailVertex * 3 + 1] - s1[a.skinVertex * 3 + 1]) * (d1[a.detailVertex * 3 + 1] - s1[a.skinVertex * 3 + 1]) +
                        (d1[a.detailVertex * 3 + 2] - s1[a.skinVertex * 3 + 2]) * (d1[a.detailVertex * 3 + 2] - s1[a.skinVertex * 3 + 2]),
                )
                worst = max(worst, abs(r1 - r0))
            }
        }
        return worst
    }

    private fun flapMask(rig: PartRig, bind: PartRig.SkinBinding): BooleanArray {
        val out = BooleanArray(bind.vertexCount)
        var wOff = 0
        for (v in 0 until bind.vertexCount) {
            var fw = 0f
            for (k in 0 until 4) {
                val w = bind.weights[wOff + k]
                if (w > 0f && rig.bones[bind.joints[wOff + k]].role == PartRig.Role.FLAP) fw += w
            }
            out[v] = fw >= 0.25f
            wOff += 4
        }
        return out
    }

    /** Replays raw layer-r (`PartRig` + rigid details, NO `BodyBend`/`BodyForm`/limiter) over 55 s owner walk. */
    private fun replayRawRig(name: String, d: FormDesign, limits: FormLimits = FormLimits(), seed: Long = 1L, walkMode: Int = -1): Metrics {
        val sc = Sculptor.build(d.parts, 0xffffff, limits) ?: return Metrics(name, 0f, null, 0f, 0f, 0, 0f, 0f, 0f, 0, 0, 1f, 0f)
        val groups = DetailBuilder.build(d.details, sc, limits)
        var gy = 9f
        var maxR = 0.2f
        for (i in sc.mesh.positions.indices step 3) {
            gy = min(gy, sc.mesh.positions[i + 1])
            maxR = max(maxR, hypot(sc.mesh.positions[i], sc.mesh.positions[i + 2]))
        }
        val fa = BodyFront.angle(d)
        val face = BodyFront.faceAngle(d)
        val rig = PartRig.create(d, groundY = gy, frontAngle = fa) ?: return Metrics(name, fa * 57.3f, face?.times(57.3f), 0f, 0f, 0, 0f, 0f, 0f, 0, 0, 1f, 0f)
        val skinBind = rig.bindSmooth(sc.mesh.positions, indices = sc.mesh.indices)
        val detailBinds = groups.map { g -> rig.bindDetailsByComponent(g.mesh.positions, g.mesh.indices, skinBind = skinBind) }
        val isFlap = flapMask(rig, skinBind)
        val life = CreatureLife(d, maxR * 0.85f, emptyList(), seed, legCount = rig.legCount, frontAngle = fa)

        val dt = 1f / 60f
        var t = 0f; var frames = 0
        var weight = 0f; var flapW = 0f; var smoothLift = 0f; var rigPh = 0f; var hasPh = false
        val prev = sc.mesh.positions.copyOf()
        var maxBody = 0f; var maxFlap = 0f; var j6 = 0
        var badBody = 0f; var badDet = 0f; var drift = 0f
        fun headAt(sec: Float) = when (walkMode) {
            0 -> floatArrayOf(0f, 1.65f, 7f)
            1 -> floatArrayOf(0f, 1.65f, max(3f, 7f - 1.2f * max(0f, sec - 5f)))
            2 -> floatArrayOf(0f, 1.65f, max(1.8f, 7f - 3.0f * max(0f, sec - 3f)))
            3 -> floatArrayOf(sin(max(0f, sec - 4f) * 0.45f) * 3.2f, 1.65f, cos(max(0f, sec - 4f) * 0.45f) * 3.2f)
            else -> floatArrayOf(0f, 1.65f, walkZ(sec))
        }
        while (t < 55f) {
            t += dt; frames++
            life.advance(t, headAt(t))
            val target = if (life.isActive) 1f else if (life.keepsAliveAtRest) 0.55f else 0f
            val step = dt / 0.30f
            weight = if (weight < target) min(target, weight + step) else max(target, weight - step)
            val ft = if (life.isAirborne) 1f else 0f
            flapW = if (flapW < ft) min(ft, flapW + step) else max(ft, flapW - step)
            val rawPh = life.cyclePhase
            val sp = if (!hasPh) { rigPh = rawPh; hasPh = true; rawPh } else {
                var dp = (rawPh - rigPh) % 1f
                if (dp > 0.5f) dp -= 1f; if (dp < -0.5f) dp += 1f
                rigPh = ((rigPh + dp.coerceIn(-dt, dt)) % 1f + 1f) % 1f
                rigPh
            }
            val wantLift = if (life.motion.carry == dev.inkweaver.app.form.MotionCarry.GROUND && life.altitude <= 0f) life.offsetY - life.hop else 0f
            smoothLift += (wantLift - smoothLift).coerceIn(-1.2f * dt, 1.2f * dt)
            rig.poseAt(
                sp, active = true, allowFlap = flapW > 1e-3f, blend = weight, motion = life.motion,
                effSpring = life.effSpring, duty = life.duty, stride = life.effStride,
                bodyLiftY = smoothLift, gait = 1f, flapWeight = flapW,
            )
            skinBind.deform(rig.boneDq)
            rig.frame.toDesignInPlace(skinBind.outPos)
            for (db in detailBinds) {
                db.deform(rig.boneDq)
                rig.frame.toDesignInPlace(db.outPos)
            }
            val bb = skinBind.badEdgeShare()
            if (bb > badBody) badBody = bb
            for (db in detailBinds) badDet = max(badDet, db.badEdgeShare())
            drift = max(drift, maxDetailAnchorDrift(skinBind, detailBinds))
            var stepBody = 0f; var i = 0; var v = 0
            while (i < skinBind.outPos.size) {
                val dx = skinBind.outPos[i] - prev[i]; val dy = skinBind.outPos[i + 1] - prev[i + 1]; val dz = skinBind.outPos[i + 2] - prev[i + 2]
                val j = sqrt(dx * dx + dy * dy + dz * dz)
                if (isFlap[v]) { if (j > maxFlap) maxFlap = j } else {
                    if (j > stepBody) stepBody = j
                    if (j > maxBody) maxBody = j
                }
                v++; i += 3
            }
            if (stepBody > 0.06f) j6++
            System.arraycopy(skinBind.outPos, 0, prev, 0, prev.size)
        }
        return Metrics(name, fa * 57.3f, face?.times(57.3f), maxBody, maxFlap, j6, badBody, badDet, drift, 0, frames, 1f, 0f)
    }

    /** Replays full `RigDrive` (layers r+b+f, coloured body + details) and dumps `r2` shots if `SKIN_DUMP` is set. */
    private fun replayFull(name: String, d: FormDesign, dumpDir: File? = null): Metrics {
        // Sculpted as the app does it: a walker's legs in shells of their own (IW-114).
        val way = BodyFront.angle(d)
        val sc = Sculptor.build(
            d.parts, 0xffffff, organic = true, frontX = cos(way), frontZ = sin(way),
            eyes = d.details.filterIsInstance<dev.inkweaver.app.form.Eye>(), details = d.details,
            walkingLegs = PartRig.walkingLegs(d),
        )!!
        val groups = DetailBuilder.build(d.details, sc)
        var gy = 9f
        var maxR = 0.2f
        for (i in sc.mesh.positions.indices step 3) {
            gy = min(gy, sc.mesh.positions[i + 1])
            maxR = max(maxR, hypot(sc.mesh.positions[i], sc.mesh.positions[i + 2]))
        }
        val fa = BodyFront.angle(d)
        val face = BodyFront.faceAngle(d)
        val rig = PartRig.create(d, groundY = gy, frontAngle = fa) ?: return Metrics(name, fa * 57.3f, face?.times(57.3f), 0f, 0f, 0, 0f, 0f, 0f, 0, 0, 1f, 0f)
        val meshes = listOf(sc.mesh) + groups.map { it.mesh }
        val skinBind = rig.bindSmooth(sc.mesh.positions, indices = sc.mesh.indices)
        val detailBinds = groups.map { g -> rig.bindDetailsByComponent(g.mesh.positions, g.mesh.indices, skinBind = skinBind) }
        val binds = LinkedHashMap<Int, PartRig.SkinBinding>()
        binds[0] = skinBind
        detailBinds.forEachIndexed { idx, db -> binds[idx + 1] = db }
        val isFlap = flapMask(rig, skinBind)
        val life = CreatureLife(d, maxR * 0.85f, emptyList(), 1L, legCount = rig.legCount, frontAngle = fa)
        val drive = RigDrive(PreparedPartRig(rig, binds, shells = sc.shells))
        val restOut = drive.pose[0]!!
        var restErr = 0f
        for (i in restOut.indices) restErr = max(restErr, abs(restOut[i] - sc.mesh.positions[i]))

        if (dumpDir != null) {
            dumpDir.mkdirs()
            val bodyColor = d.skin.tint
            File(dumpDir, "m_$name.txt").printWriter().use { w ->
                for ((i, m) in meshes.withIndex()) {
                    val col = if (i == 0) bodyColor else groups[i - 1].color
                    w.println("$col ${m.indices.joinToString(" ")}")
                }
            }
        }
        val shots = listOf(1f, 8f, 10.5f, 13f, 15.5f, 18f, 22f, 26f, 28f, 30f, 37.2f, 38f, 39f, 42f, 47f, 52f)
        val shotOut = dumpDir?.let { File(it, "p_$name.txt").printWriter() }

        val dt = 1f / 60f
        var t = 0f; var k = 0; var frames = 0
        val prev = sc.mesh.positions.copyOf()
        var maxBody = 0f; var maxFlap = 0f; var j6 = 0
        var badBody = 0f; var badDet = 0f; var drift = 0f
        // The farthest any place moves in a frame over what a standing or walking body may (IW-147).
        var jerk = 0f
        var swung = false
        while (t < 55f) {
            t += dt; frames++
            val h = floatArrayOf(0f, 1.65f, walkZ(t))
            life.advance(t, h)
            drive.update(dt, life)
            val bb = skinBind.badEdgeShare()
            if (bb > badBody) badBody = bb
            for (db in detailBinds) badDet = max(badDet, db.badEdgeShare())
            drift = max(drift, maxDetailAnchorDrift(skinBind, detailBinds))
            var stepBody = 0f; var i = 0; var v = 0
            while (i < skinBind.outPos.size) {
                val dx = skinBind.outPos[i] - prev[i]; val dy = skinBind.outPos[i + 1] - prev[i + 1]; val dz = skinBind.outPos[i + 2] - prev[i + 2]
                val j = sqrt(dx * dx + dy * dy + dz * dz)
                if (isFlap[v]) { if (j > maxFlap) maxFlap = j } else {
                    if (j > stepBody) stepBody = j
                    if (j > maxBody) maxBody = j
                }
                v++; i += 3
            }
            val may = WalkingStep.may(drive, life, swung, dt)
            swung = WalkingStep.swinging(drive)
            jerk = max(jerk, stepBody / may)
            if (stepBody > 0.06f) j6++
            System.arraycopy(skinBind.outPos, 0, prev, 0, prev.size)
            if (shotOut != null && k < shots.size && t >= shots[k]) {
                k++
                val off = CreatureLife.wrapAngle((fa - life.yaw) - kotlin.math.atan2(h[2] - life.offsetZ, h[0] - life.offsetX)) * 57.3f
                shotOut.println(
                    "%.1f s %.1f m %s %s off %.0f|${life.offsetX} ${life.offsetY} ${life.offsetZ} ${life.yaw} ${life.pitchDeg} ${life.rollDeg} ${life.scaleMul} ${h[2]}|".format(
                        t, h[2], life.stage, life.posture, off,
                    ) + binds.keys.sorted().joinToString(";") { drive.pose[it]!!.joinToString(" ") },
                )
            }
        }
        shotOut?.close()
        return Metrics(name, fa * 57.3f, face?.times(57.3f), maxBody, maxFlap, j6, badBody, badDet, drift, drive.brakeFrames, frames, drive.minBrakeScale, restErr, jerk)
    }

    @Test
    fun bodyFrontSeparatesLongAxisFromRestingFaceTurn() {
        val cat = (DesignParser.parse(File("src/test/resources/ai/answer-cat.json").readText()) as DesignResult.Success).design
        assertEquals("cat walks along -x body axis", 180f, abs(BodyFront.angle(cat) * 57.3f), 1f)
        val catFace = BodyFront.faceAngle(cat)!! * 57.3f
        assertEquals("cat face looks where the body goes (IW-105)", 180f, abs(catFace), 1f)

        val crab = (DesignParser.parse(File("src/test/resources/ai/answer-shelled.json").readText()) as DesignResult.Success).design
        assertEquals("crab has wide eyes-centered shell so face decides (+z = 90 deg)", 90f, BodyFront.angle(crab) * 57.3f, 1f)
    }

    @Test
    fun storedFixturesRawRigAndDetailsHoldWithoutLimiter() {
        val dump = (System.getProperty("skin.dump") ?: System.getenv("SKIN_DUMP"))?.let { File(it) }
        val errs = java.util.Collections.synchronizedList(ArrayList<String>()); val names = listOf("shelled", "cat", "bird", "fish", "winged", "long")
        names.parallelStream().forEach { name ->
            val d = (DesignParser.parse(File("src/test/resources/ai/answer-$name.json").readText()) as DesignResult.Success).design
            val raw = replayRawRig(name, d)
            println(
                "LAYER_R $name fa=${"%.0f".format(raw.frontDeg)} face=${raw.faceDeg?.let { "%.0f".format(it) }} " +
                    "j>6=${raw.rawBodyJumps6} maxBody=${"%.3f".format(raw.rawBodyJump)} maxFlap=${"%.3f".format(raw.rawFlapJump)} " +
                    "badBody=${"%.2f".format(raw.rawBadBody * 100)}% badDet=${"%.2f".format(raw.rawBadDetail * 100)}% drift=${"%.4f".format(raw.detailDrift)}",
            )
            if (raw.rawBodyJump > 0.06f) errs += "$name rawBody=${raw.rawBodyJump}"
            if (raw.rawFlapJump > 0.15f) errs += "$name rawFlap=${raw.rawFlapJump}"
            if (raw.rawBadBody > 0.005f) errs += "$name rawBadBody=${raw.rawBadBody*100}%"
            if (raw.rawBadDetail > 0.005f) errs += "$name rawBadDet=${raw.rawBadDetail*100}%"
            if (raw.detailDrift > 0.02f) errs += "$name drift=${raw.detailDrift}"

            val full = replayFull(name, d, dumpDir = dump)
            println(
                "FULL_RBF $name j>6=${full.rawBodyJumps6} maxBody=${"%.3f".format(full.rawBodyJump)} maxFlap=${"%.3f".format(full.rawFlapJump)} " +
                    "badBody=${"%.2f".format(full.rawBadBody * 100)}% badDet=${"%.2f".format(full.rawBadDetail * 100)}% drift=${"%.4f".format(full.detailDrift)} " +
                    "brake=${full.brakeFrames}/${full.totalFrames} minBrake=${"%.2f".format(full.minBrake)} restErr=${"%.4f".format(full.restErr)}",
            )
            // It walks on its legs now, it does not glide: the limit is that of a walking leg (IW-147).
            if (full.jerk > 1f) errs += "$name fullJerk=${full.jerk}"
            if (full.rawFlapJump > 0.15f) errs += "$name fullFlap=${full.rawFlapJump}"
            if (full.rawBadBody > 0.005f) errs += "$name fullBadBody=${full.rawBadBody * 100}%"
            if (full.rawBadDetail > 0.005f) errs += "$name fullBadDet=${full.rawBadDetail * 100}%"
            if (full.detailDrift > 0.02f) errs += "$name fullDrift=${full.detailDrift}"
            if (full.brakeFrames > full.totalFrames / 100) errs += "$name brake=${full.brakeFrames}/${full.totalFrames}"
            if (full.minBrake < PartRig.EMERGENCY_FLOOR) errs += "$name minBrake=${full.minBrake}"
        }
        assertTrue(errs.joinToString("; "), errs.isEmpty())
    }

    private class Body(val idx: Int, val design: FormDesign, val what: String)

    @Test
    fun twoHundredRandomBodiesRawRigAndDetailsHold() {
        val rng = Random(58L)
        val coarse = FormLimits(sculptureTriangles = 1200, sculptureStep = 0.08f, fieldCells = 12_000, fieldSamples = 500_000)
        var worstBody = 0f; var worstFlap = 0f; var worstEdge = 0f; var worstDrift = 0f
        val fails = ArrayList<String>()
        val bodies = (0 until 200).map { idx ->
            val front = rng.nextFloat() * (2f * PI.toFloat()) - PI.toFloat()
            val c = cos(front); val s = sin(front)
            fun rot(x: Float, y: Float, z: Float) = P3(x * c - z * s, y, x * s + z * c)
            val isLong = rng.nextInt(4) == 0
            val isFlat = !isLong && rng.nextInt(3) == 0
            val legs = rng.nextInt(13)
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
            val fanTip = rot(bodyLen * 0.2f, cy + bodyH + 0.5f, 0.25f)
            val details = listOf(
                Eye(headC, 0.07f, look, 0xe0b040, false),
                Fan(rot(0f, cy + bodyH * 0.6f, 0.08f), listOf(fanTip), 0.14f, 0x2f7f73, false, null, 0.8f),
            )
            val d = FormDesign(
                "rand_$idx", "", DesignKind.CREATURE, null, Skin(SkinPattern.NONE, 0x8090a0, 0xd0a040, 0f),
                parts, details,
                WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
                // Every other one at a size of its own (IW-66).
                life = (if (idx % 2 == 0) null else dev.inkweaver.app.form.randomStature(java.util.Random(66L + idx))).let { stature ->
                    dev.inkweaver.app.form.LifePlan(
                        size = stature?.let { dev.inkweaver.app.form.LifeParser.sizeOf(it) } ?: 0.4f, stature = stature,
                        motion = stature?.let { dev.inkweaver.app.form.MotionParams() },
                        bond = dev.inkweaver.app.form.randomBond(java.util.Random(idx.toLong()), own = stature != null),
                    )
                },
            )
            Body(idx, d, "legs=$legs,long=$isLong,flat=$isFlat")
        }
        // Drawn from the dice one after another above, replayed side by side here.
        val replayed = bodies.parallelStream().map { it to replayRawRig("rand_${it.idx}", it.design, limits = coarse, seed = it.idx + 1L, walkMode = it.idx % 4) }
            .collect(Collectors.toList())
        for ((body, res) in replayed) {
            worstBody = max(worstBody, res.rawBodyJump)
            worstFlap = max(worstFlap, res.rawFlapJump)
            worstEdge = max(worstEdge, max(res.rawBadBody, res.rawBadDetail))
            worstDrift = max(worstDrift, res.detailDrift)
            if (res.rawBodyJump > 0.06f || res.rawFlapJump > 0.15f || max(res.rawBadBody, res.rawBadDetail) > 0.005f || res.detailDrift > 0.02f) {
                fails += "rand_${body.idx}(${body.what}): body=${"%.3f".format(res.rawBodyJump)} flap=${"%.3f".format(res.rawFlapJump)} bad=${"%.2f".format(max(res.rawBadBody, res.rawBadDetail)*100)}% drift=${"%.4f".format(res.detailDrift)}"
            }
        }
        println("RANDOM_200_RAW fails=${fails.size}/200 worstBody=${"%.3f".format(worstBody)} worstFlap=${"%.3f".format(worstFlap)} worstEdge=${"%.2f".format(worstEdge * 100)}% worstDrift=${"%.4f".format(worstDrift)}")
        fails.forEach { println("RAND_FAIL $it") }
        assertTrue(fails.joinToString("; "), fails.isEmpty())
    }
}
