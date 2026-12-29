package dev.inkweaver.app.paint

import dev.inkweaver.app.form.*
import dev.inkweaver.app.look.SubjectStage
import java.io.File
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BodyBendTest {
    @Test
    fun shallowArchesStayGroundedAndVisibleThroughMountedOpening() {
        for (seed in 475..477) {
            val random = Random(seed)
            val radius = 0.12f + random.nextFloat() * 0.025f
            val length = 4f + random.nextFloat()
            val nodes = FloatArray(25 * 4)
            for (j in 0..24) {
                val u = j / 24f
                val arch = 1.6f * radius * sin(Math.PI.toFloat() * u)
                val head = 0.75f * (1f - 5f * u).coerceAtLeast(0f)
                nodes[4 * j] = length * (u - 0.5f)
                nodes[4 * j + 1] = radius + arch + head
                nodes[4 * j + 2] = (0.25f + radius) * sin(9f * u)
                nodes[4 * j + 3] = radius
            }
            val drawing = design(Limb(nodes, 0.025f, false, PartMove.WAVE), stature = 1f)
            val world = PaintedWorld.of(FormEngine.build(drawing, seed.toLong(), PaintLimits.FORM), drawing.skin, seed.toLong())
            val stage = SubjectStage(drawing, world, seed.toLong())
            val life = stage.life
            life.firstSeen = true
            life.comesNearer = true
            val eye = floatArrayOf(0f, 1.65f, 6.5f)
            var queued: Runnable? = null
            var requests = 0
            val drive = RigDrive(stage.prepared, descentExecutor = Executor {
                queued = it
                requests++
            })
            var lastRig = Float.NaN
            for (frame in -30..600) {
                if (frame in -9..-1) continue // waitingInk suppresses the life and rig calls.
                val time = frame / 30f
                life.stands = frame >= 0
                val head = eye.takeIf { life.stands }
                life.advance(time, head)
                if (frame == 7) queued?.run()
                val c = cos(life.yaw)
                val s = sin(life.yaw)
                val dx = eye[0] - life.offsetX
                val dz = eye[2] - life.offsetZ
                val local = head?.let { floatArrayOf((dx * c - dz * s) / life.scale, (eye[1] - life.offsetY) / life.scale,
                    (dz * c + dx * s) / life.scale) }
                val sinceRig = time - lastRig
                if (lastRig.isNaN() || sinceRig >= 0.036f || life.placed || life.retreating || life.speedNow > 0.02f) {
                    drive.update(if (lastRig.isNaN()) 0f else sinceRig.coerceAtMost(0.05f), life, localHead = local)
                    lastRig = time
                }
                if (frame == 0) assertEquals("seed $seed requested the plan before first placement", 0, requests)
                if ((frame in 30..360 && frame % 15 == 0) || frame == 600) {
                    val squash = life.squashY.coerceIn(0.6f, 1.45f)
                    val wide = life.scaleMul / sqrt(squash)
                    val radians = Math.PI.toFloat() / 180f
                    val cp = cos(life.pitchDeg * radians); val sp = sin(life.pitchDeg * radians)
                    val cr = cos(life.rollDeg * radians); val sr = sin(life.rollDeg * radians)
                    var low = Float.POSITIVE_INFINITY
                    var belly = Float.POSITIVE_INFINITY
                    var left = Float.POSITIVE_INFINITY
                    var right = Float.NEGATIVE_INFINITY
                    for ((batch, points) in drive.pose) for (i in points.indices step 3) {
                        val x = points[i] * wide
                        val y = points[i + 1] * life.scaleMul * squash
                        val z = points[i + 2] * wide
                        val rx = x * cr - y * sr
                        val ry = x * sr + y * cr
                        val pz = ry * sp + z * cp
                        val depth = eye[2] - life.offsetZ - pz * c + rx * s
                        assertTrue("seed $seed crossed the visitor at ${time}s", depth > 0f)
                        val yWorld = life.offsetY + ry * cp - z * sp
                        low = minOf(low, yWorld)
                        if (abs(stage.mine[batch].positions[i] - stage.midX) < length / 4f) {
                            belly = minOf(belly, yWorld)
                        }
                        val side = (life.offsetX + rx * c + pz * s) / depth
                        left = minOf(left, side)
                        right = maxOf(right, side)
                    }
                    assertTrue("seed $seed ground gap $low at ${time}s", low in -0.035f..0.025f)
                    assertTrue("seed $seed belly gap $belly at ${time}s", belly <= 0.025f)
                    if (frame == 300 || frame == 600) {
                        assertTrue("seed $seed fills ${(right - left) / 2f} of the view at ${time}s", right - left >= 1f / 3f)
                    }
                }
            }
            assertEquals("seed $seed opening plan count", 1, requests)
        }
    }

    @Test
    fun storedAnswersKeepTheirGroundPoses() {
        val answers = File("src/test/resources/ai").listFiles { file -> file.name.startsWith("answer-") }.orEmpty()
        assertTrue("The stored answers must be available", answers.size >= 10)
        val settling = answers.filter { file ->
            val design = (DesignParser.parse(file.readText()) as DesignResult.Success).design
            (listOf(design) + design.others).any {
                PartRig.create(it, 0f, frontAngle = BodyFront.angle(it))?.bend?.comesDown == true
            }
        }
        assertTrue("unexpected descent: ${settling.map { it.name }}", settling.isEmpty())
    }

    private fun design(
        body: Limb,
        extra: List<Part> = emptyList(),
        details: List<Detail> = emptyList(),
        material: SubjectMaterial = SubjectMaterial.SOFT,
        carry: MotionCarry? = MotionCarry.GROUND,
        can: LifeCan? = null,
        kind: DesignKind = DesignKind.CREATURE,
        stature: Float? = null,
    ) = FormDesign(
        "Test", "", kind, null, Skin(SkinPattern.NONE, 0x134433, 0x993311, 0f), listOf(body) + extra, details,
        WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.PEAKS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
        life = LifePlan(material = material, motion = carry?.let { MotionParams(carry = it) }, can = can, stature = stature),
    )

    private fun body(seed: Int): Limb {
        val rng = Random(seed)
        val height = rng.nextFloat() * 2f + 2.2f
        val halfWidth = rng.nextFloat() * 0.5f + 0.35f
        val wobble = rng.nextFloat() * 0.25f
        val turns = rng.nextFloat() + 1.2f
        val phi = rng.nextFloat() * 6.28f
        val radius = height * (0.026f + rng.nextFloat() * 0.009f)
        val nodes = FloatArray(17 * 4)
        for (i in 0..16) {
            val u = i / 16f
            val x = halfWidth * sin(6.28f * turns * u)
            nodes[i * 4] = x * cos(phi)
            nodes[i * 4 + 1] = radius + u * height
            nodes[i * 4 + 2] = x * sin(phi) + wobble * sin(13f * u)
            nodes[i * 4 + 3] = radius * (1f + 0.18f * sin(5f * u))
        }
        return Limb(nodes, blend = 0.06f, mirror = false, move = PartMove.WAVE)
    }

    @Test
    fun supportedSwimmingFlyingAndRigidBodiesDoNotSettle() {
        val body = body(81)
        val support = Limb(floatArrayOf(0f, 1f, 0f, .1f, 0f, .1f, 0f, .08f), .05f, false, PartMove.STEP)
        val wing = Fan(P3(0f, 1f, 0f), listOf(P3(0f, 1f, 1f)), .1f, 0, true, PartMove.FLAP)
        val excluded = listOf(
            design(body, kind = DesignKind.OBJECT),
            design(body, material = SubjectMaterial.WOOD),
            design(body, carry = MotionCarry.FLOAT),
            design(body, can = LifeCan(fly = 1f)),
            design(body, extra = listOf(support)),
            design(body, details = listOf(wing)),
        )
        for (d in excluded) assertFalse(PartRig.create(d, 0f)?.bend?.comesDown == true)
    }

    @Test
    fun inferredGroundMotionKeepsTheDrawnBody() {
        val firstSeed = System.getProperty("inkweaver.settle.seed")?.toInt() ?: 3164
        for (seed in firstSeed until firstSeed + 30) {
            val limb = body(seed)
            val inferred = design(limb, carry = null)
            assertEquals(MotionCarry.GROUND, inferred.effectiveLife().effectiveMotion(inferred).carry)
            assertFalse("seed $seed settled with inferred motion", PartRig.create(inferred, 0f)?.bend?.comesDown == true)
        }
    }

    @Test
    fun settledHeadsTurnTowardEitherSide() {
        val firstSeed = System.getProperty("inkweaver.settle.seed")?.toInt() ?: 3164
        for (seed in firstSeed until firstSeed + 30) {
            val limb = body(seed)
            val last = limb.nodes.size - 4
            val eye = Eye(P3(limb.nodes[last], limb.nodes[last + 1], limb.nodes[last + 2]), .04f, P3(1f, 0f, 0f), 0, false)
            val bend = PartRig.create(design(limb, details = listOf(eye)), 0f)!!.bend!!
            assertTrue("seed $seed is a free soft chain", bend.comesDown)
            fun heading(look: Float): Float {
                repeat(180) { bend.weave(1f / 30f, .65f, 1.5f, false, 0f, 0f, 0f, look = look) }
                val c = bend.chain
                return atan2(c[5] - c[2], c[0] - c[3])
            }
            val left = heading(-.4f)
            bend.reset()
            val right = heading(.4f)
            assertTrue("seed $seed head headings $left and $right", left < -.25f && right > .25f)
        }
    }

    @Test
    fun descendingSkinKeepsItsDistanceAndFitsTheView() {
        val firstSeed = System.getProperty("inkweaver.settle.seed")?.toInt() ?: 4621
        for (seed in firstSeed until firstSeed + 32) {
            val random = Random(seed)
            val height = 2.7f + random.nextFloat()
            val span = 0.6f + 0.5f * random.nextFloat()
            val radius = 0.075f + 0.025f * random.nextFloat()
            val nodes = FloatArray(25 * 4)
            for (j in 0..24) {
                val t = j / 24f
                nodes[j * 4] = span * (t - 0.5f) + span * sin(12f * t) * 0.28f
                nodes[j * 4 + 1] = radius + height * sin(2.75f * t)
                nodes[j * 4 + 2] = span * (0.4f * sin(8f * t) + t - 0.5f)
                nodes[j * 4 + 3] = radius
            }
            val d = design(Limb(nodes, .05f, false, PartMove.WAVE))
            val range = 3.1f + random.nextFloat()
            for (eyeHeight in floatArrayOf(1.2f, 1.65f)) {
                checkDescent(d, seed, height, radius, floatArrayOf(range, eyeHeight, .3f))
            }
        }
    }

    private fun checkDescent(d: FormDesign, seed: Int, height: Float, radius: Float, eye: FloatArray) {
        val ringSize = 8
        val case = "seed $seed at eye height ${eye[1]}"
        val rig = PartRig.create(d, 0f)!!
        val bend = rig.bend!!
        assertTrue("$case must have a free ground spine", bend.comesDown)
        val rest = bend.restChain
        val rings = FloatArray(bend.joints * ringSize * 3)
        for (j in 0 until bend.joints) {
            val a = maxOf(0, j - 1) * 3
            val b = minOf(bend.joints - 1, j + 1) * 3
            val dx = rest[b] - rest[a]
            val dz = rest[b + 2] - rest[a + 2]
            val yaw = atan2(dz, dx)
            val pitch = atan2(rest[b + 1] - rest[a + 1], hypot(dx, dz))
            for (k in 0 until ringSize) {
                val angle = k * (2f * Math.PI.toFloat() / ringSize)
                val side = radius * cos(angle)
                val up = radius * sin(angle)
                val i = (j * ringSize + k) * 3
                rings[i] = rest[j * 3] - side * sin(yaw) - up * sin(pitch) * cos(yaw)
                rings[i + 1] = rest[j * 3 + 1] + up * cos(pitch)
                rings[i + 2] = rest[j * 3 + 2] + side * cos(yaw) - up * sin(pitch) * sin(yaw)
            }
        }
        val skin = rig.bindSmooth(rings)
        var previews = 0
        val drive = RigDrive(PreparedPartRig(rig, mapOf(0 to skin)), descentExecutor = Executor {
            previews++
            it.run()
        })
        val life = CreatureLife(d, height, emptyList(), seed.toLong(), legCount = 0)
        life.firstSeen = true
        life.startAt(-0.2f, 0.35f)
        life.stands = false
        repeat(65) { drive.update(0.05f, life, localHead = eye) }
        assertEquals("$case planned during entry", 0, previews)
        life.stands = true
        life.advance(0f, eye)
        drive.update(1f / 72f, life, localHead = eye)
        assertEquals("$case planned before placement", 0, previews)
        life.advance(1f / 72f, eye)
        assertTrue(life.drawnShown)
        val viewYaw = atan2(eye[2] - life.offsetZ, eye[0] - life.offsetX)
        var drawnDistance = 0f
        var greatestApproach = 0f
        var outside = 0f
        var fastest = 0f
        var fastestAt = 0f
        var speedChange = 0f
        var speedChangeAt = 0f
        val before = FloatArray(rings.size)
        val world = FloatArray(rings.size)
        val speeds = FloatArray(rings.size / 3)
        var drawnMiddle = 0f
        var openingFrames = 0
        val startX = life.offsetX
        val startZ = life.offsetZ
        for (frame in 0..1440) {
            if (frame > 0) life.advance((frame + 1) / 72f, eye)
            val yaw = life.yaw
            val c = cos(yaw)
            val s = sin(yaw)
            val eyeX = eye[0] - life.offsetX
            val eyeZ = eye[2] - life.offsetZ
            val localEye = floatArrayOf((eyeX * c - eyeZ * s) / life.scale,
                (eye[1] - life.offsetY) / life.scale, (eyeX * s + eyeZ * c) / life.scale)
            drive.update(1f / 72f, life, localHead = localEye)
            if (frame == 0) {
                assertEquals("$case ran its descent clock during placement", 0f, life.openingDescentTime, 0f)
                openingFrames = (checkNotNull(life.openingRetreat).end * 72).roundToInt()
            }
            val points = drive.pose.getValue(0)
            val squash = life.squashY.coerceIn(0.6f, 1.45f)
            val wide = life.scaleMul / kotlin.math.sqrt(squash)
            val tall = life.scaleMul * squash
            val radians = Math.PI.toFloat() / 180f
            val cp = cos(life.pitchDeg * radians)
            val sp = sin(life.pitchDeg * radians)
            val cr = cos(life.rollDeg * radians)
            val sr = sin(life.rollDeg * radians)
            val touchY = life.touchHeight(height * 0.5f)
            var nearest = Float.POSITIVE_INFINITY
            var middleX = 0f
            var middleY = 0f
            var middleZ = 0f
            for (i in points.indices step 3) {
                val x = points[i] * wide
                val y = points[i + 1] * tall
                val z = points[i + 2] * wide
                val px = x * cr - y * sr
                val ry = x * sr + y * cr
                val pz = ry * sp + z * cp
                world[i] = life.offsetX + px * c + pz * s
                world[i + 1] = life.offsetY + ry * cp - z * sp
                world[i + 2] = life.offsetZ + pz * c - px * s
                middleX += world[i] - life.offsetX
                middleY += world[i + 1] - touchY
                middleZ += world[i + 2] - life.offsetZ
                if (frame > openingFrames) continue
                val dx = world[i] - eye[0]
                val dy = world[i + 1] - eye[1]
                val dz = world[i + 2] - eye[2]
                val depth = -dx * cos(viewYaw) - dz * sin(viewYaw)
                val side = dx * sin(viewYaw) - dz * cos(viewYaw)
                if (frame >= 72) outside = maxOf(outside, maxOf(abs(dy), abs(side)) - depth)
                nearest = minOf(nearest, hypot(hypot(dx, dz), dy))
                if (frame > 0) {
                    val vertex = i / 3
                    val speed = 72f * gap(world, vertex, before, vertex)
                    if (speed > fastest) {
                        fastest = speed
                        fastestAt = frame / 72f
                    }
                    val change = abs(speed - speeds[vertex])
                    if (change > speedChange) {
                        speedChange = change
                        speedChangeAt = frame / 72f
                    }
                    speeds[vertex] = speed
                }
            }
            world.copyInto(before)
            val middle = hypot(hypot(middleX, middleZ), middleY) / speeds.size
            if (frame == 0) drawnMiddle = middle
            if (frame == 216 || frame == 432 || frame == 648 || frame == 1440) {
                assertTrue("$case skin middle is $middle m from life at ${frame / 72}s",
                    middle <= drawnMiddle + 0.15f)
            }
            if (frame == 0) drawnDistance = nearest
            if (frame <= openingFrames) greatestApproach = maxOf(greatestApproach, drawnDistance - nearest)
        }
        assertEquals("$case planned more than once", 1, previews)
        assertTrue("$case never moved the life", hypot(life.offsetX - startX, life.offsetZ - startZ) > 0.15f)
        assertTrue("$case crossed the edge of the frame by $outside m", outside <= 0f)
        assertTrue("$case approached by $greatestApproach m", greatestApproach <= .301f)
        assertTrue("$case reached $fastest m/s at ${fastestAt}s", fastest <= 3f)
        assertTrue("$case changed speed by $speedChange m/s at ${speedChangeAt}s", speedChange <= .25f)
    }

    @Test
    fun thirtyGroundBodiesSettleWithoutShrinkingCrossingOrLeavingDetails() {
        val firstSeed = System.getProperty("inkweaver.settle.seed")?.toInt() ?: 3164
        for (seed in firstSeed until firstSeed + 30) {
            val limb = body(seed)
            val head = limb.nodes.size - 4
            val eye = Eye(P3(limb.nodes[head], limb.nodes[head + 1], limb.nodes[head + 2]), .04f, P3(1f, 0f, 0f), 0, false)
            val d = design(limb, details = listOf(eye))
            val rig = PartRig.create(d, 0f)!!
            val bend = rig.bend!!
            assertTrue("seed $seed is a free soft chain", bend.comesDown)
            val rest = bend.restChain
            val length = chainLength(rest)
            val rings = FloatArray(bend.joints * 8 * 3)
            val stations = bend.joints - 1
            for (j in 0..stations) {
                val o = j * 3
                val a = maxOf(0, j - 1) * 3
                val b = minOf(stations, j + 1) * 3
                val dx = rest[b] - rest[a]; val dy = rest[b + 1] - rest[a + 1]; val dz = rest[b + 2] - rest[a + 2]
                val theta = kotlin.math.atan2(dz, dx)
                val pitch = kotlin.math.atan2(dy, hypot(dx, dz))
                val r = limb.nodes[3]
                for (k in 0..7) {
                    val p = (j * 8 + k) * 3
                    val angle = k * (2f * Math.PI.toFloat() / 8)
                    rings[p] = rest[o] - r * (sin(theta) * cos(angle) + cos(theta) * sin(pitch) * sin(angle))
                    rings[p + 1] = rest[o + 1] + r * cos(pitch) * sin(angle)
                    rings[p + 2] = rest[o + 2] + r * (cos(theta) * cos(angle) - sin(theta) * sin(pitch) * sin(angle))
                }
            }
            val skin = rig.bindSmooth(rings)
            val details = FloatArray(18)
            for (k in 0..1) {
                val p = if (k == 0) 0 else stations * 24
                rings.copyInto(details, k * 9, p, p + 3)
                rings.copyInto(details, k * 9 + 3, p, p + 3)
                rings.copyInto(details, k * 9 + 6, p, p + 3)
                details[k * 9 + 4] += 0.09f
                details[k * 9 + 8] += 0.09f
            }
            val trim = rig.bindDetailsByComponent(details, intArrayOf(0, 1, 2, 3, 4, 5), skinBind = skin)
            val last = rings.copyOf()
            val posed = rings.copyOf()
            val drawnRadii = bendRadii(rings, stations, limb.nodes[3])
            val dt = 1f / 30f
            for (frame in 1..150) {
                bend.weave(dt, .65f, 1.5f, false, 0f, 0f, 0f, canCoil = 0.8f)
                rings.copyInto(posed)
                bend.apply(skin.bend!!, posed)
                if (frame < 60) assertTrue("seed $seed changed first sight", posed.contentEquals(rings))
                val jump = (0 until posed.size / 3).maxOf { gap(posed, it, last, it) }
                assertTrue("seed $seed frame $frame skin jump $jump", jump * 2.2f / limb.nodes[head + 1] <= .12f)
                for ((joint, radius) in bendRadii(posed, stations, limb.nodes[3]).withIndex()) {
                    assertTrue(
                        "seed $seed frame $frame joint $joint bend radius $radius thicknesses",
                        radius >= 1.2f || radius >= .95f * drawnRadii[joint],
                    )
                }
                posed.copyInto(last)
            }
            val underside = (0..stations).map { j -> (0..7).minOf { posed[(j * 8 + it) * 3 + 1] } }
            val flat = underside.count { abs(it) <= .04f * length }
            assertTrue("seed $seed ground contact $flat/${bend.joints}, underside $underside", flat >= (.7f * bend.joints).roundToInt())
            assertTrue("seed $seed lost length", abs(chainLength(bend.chain) - length) <= .03f * length)
            assertTrue("seed $seed head stayed down", bend.chain[1] >= limb.nodes[head + 1] * .22f)
            val radius = limb.nodes[3] * 1.18f
            for (j in 0..stations) for (k in j + 2..stations) {
                assertTrue("seed $seed overlap at $j/$k", gap(bend.chain, j, bend.chain, k) > 2f * radius)
            }
            bend.apply(trim.bend!!, details)
            for (anchor in trim.detailAnchors) {
                assertTrue("seed $seed left a detail behind", gap(details, anchor.detailVertex, posed, anchor.skinVertex) < .1f * limb.nodes[3])
            }
        }
    }

    @Test
    fun bellySupportsSoftBodiesWithLowTrim() {
        val firstSeed = System.getProperty("inkweaver.settle.seed")?.toInt() ?: 4581
        for (seed in firstSeed until firstSeed + 24) {
            val random = Random(seed)
            val limb = body(seed)
            for (i in 1 until limb.nodes.size step 4) limb.nodes[i] += 0.25f
            val rig = PartRig.create(design(limb), groundY = -0.4f)!!
            val bend = rig.bend!!
            assertTrue("seed $seed soft spine", bend.comesDown)
            val rest = bend.restChain
            val radius = 0.85f * limb.nodes[3]
            val ringSize = 12
            val rings = FloatArray(bend.joints * ringSize * 3)
            for (j in 0 until bend.joints) {
                val a = maxOf(0, j - 1) * 3
                val b = minOf(bend.joints - 1, j + 1) * 3
                val yaw = atan2(rest[b + 2] - rest[a + 2], rest[b] - rest[a])
                val pitch = atan2(rest[b + 1] - rest[a + 1], hypot(rest[b] - rest[a], rest[b + 2] - rest[a + 2]))
                for (k in 0 until ringSize) {
                    val angle = k * (2f * Math.PI.toFloat() / ringSize)
                    val side = radius * cos(angle)
                    val up = radius * sin(angle)
                    val o = (j * ringSize + k) * 3
                    rings[o] = rest[j * 3] - side * sin(yaw) - up * sin(pitch) * cos(yaw)
                    rings[o + 1] = rest[j * 3 + 1] + up * cos(pitch)
                    rings[o + 2] = rest[j * 3 + 2] + side * cos(yaw) - up * sin(pitch) * sin(yaw)
                }
            }
            val skin = rig.bindSmooth(rings)
            val foot = (bend.joints - 2) * ringSize * 3
            val fin = rings.copyOfRange(foot, foot + 9)
            fin[4] = -0.2f - random.nextFloat() * 0.2f
            val trim = rig.bindDetailsByComponent(fin, intArrayOf(0, 1, 2), skinBind = skin)
            val batches = listOf(skin, trim)
            val scale = 0.55f + random.nextFloat() * 0.8f
            val sink = if (seed % 2 == 0) 0.025f else 0.004f
            val slopeX = (random.nextFloat() - 0.5f) * 0.3f
            val slopeZ = (random.nextFloat() - 0.5f) * 0.3f
            fun gap(points: FloatArray, o: Int): Float =
                (points[o + 1] - slopeX * points[o] - slopeZ * points[o + 2]) * scale
            fun low(j: Int): Float = (0 until ringSize).minOf { gap(skin.outPos, (j * ringSize + it) * 3) }
            repeat(300) { frame ->
                val speed = if (frame < 220) 0f else 0.7f
                val look = if (frame < 255) 0f else 0.5f
                bend.weave(1f / 30f, .65f, 1.5f, false, speed, 0f, 0f, look = look)
                for (bind in batches) {
                    bind.copyCanonRestToOut()
                    bend.apply(bind.bend!!, bind.outPos)
                }
                bend.plantBelly(batches, 0f, sink / scale, slopeX, slopeZ)
                if (frame == 45) {
                    val lowest = (0 until bend.joints).minOf(::low)
                    assertTrue("seed $seed opening belly $lowest", abs(lowest) <= 0.03f)
                }
                if (frame >= 150) {
                    for (j in (bend.joints * 2 / 3) until bend.joints) {
                        val gap = low(j)
                        assertTrue("seed $seed frame $frame station $j belly $gap", abs(gap) <= 0.03f)
                    }
                    assertTrue("seed $seed trim went through the floor", gap(trim.outPos, 3) >= -sink - 0.001f)
                }
            }
        }
    }

    @Test
    fun descendingHairpinsKeepTheirLinkLengthsAndDrawnCeiling() {
        val seed = System.getProperty("inkweaver.settle.seed")?.toInt() ?: 3164
        val random = Random(seed)
        repeat(16) {
            val height = 3f + random.nextFloat()
            val returnSide = 0.03f + random.nextFloat() * 0.2f
            val nodes = FloatArray(19 * 4)
            val corners = listOf(P3(0f, .07f, 0f), P3(0f, height, 0f),
                P3(returnSide, height * .48f, .05f), P3(height * .67f, height * .38f, .12f))
            for (j in 0..18) {
                val segment = (j / 6).coerceAtMost(2)
                val u = (j - segment * 6) / 6f
                val a = corners[segment]; val b = corners[segment + 1]
                nodes[j * 4] = a.x + u * (b.x - a.x)
                nodes[j * 4 + 1] = a.y + u * (b.y - a.y)
                nodes[j * 4 + 2] = a.z + u * (b.z - a.z)
                nodes[j * 4 + 3] = .09f
            }
            val eye = Eye(corners.last(), .03f, P3(1f, 0f, 0f), 0, false)
            val limb = Limb(nodes, .04f, false, PartMove.WAVE)
            val bend = PartRig.create(design(limb, details = listOf(eye)), 0f)!!.bend!!
            assertTrue("seed $seed hairpin must descend", bend.comesDown)
            val top = (0 until bend.joints).maxOf { bend.restChain[it * 3 + 1] }
            repeat(360) { frame ->
                bend.weave(1f / 30f, .7f, 1.5f, false, if (frame > 210) .8f else 0f, 1f, 1f)
                for (j in 1 until bend.joints) {
                    val drawn = gap(bend.restChain, j - 1, bend.restChain, j)
                    assertEquals("seed $seed frame $frame link $j", drawn, gap(bend.chain, j - 1, bend.chain, j), 0.001f)
                }
                val uppermost = (0 until bend.joints).maxOf { bend.chain[it * 3 + 1] }
                assertTrue("seed $seed frame $frame reached $uppermost above $top", uppermost <= top + 1e-4f)
            }
        }
    }

    @Test
    fun drawnHoldKeepsRigWaveAndLetsTheHeadTurn() {
        val limb = body(437)
        val end = limb.nodes.size - 4
        val center = P3(limb.nodes[end], limb.nodes[end + 1], limb.nodes[end + 2])
        val eye = Eye(center, .06f, P3(1f, 0f, 0f), 0, false)
        val head = Ball(center, P3(.24f, .21f, .22f), blend = .06f, cut = false, mirror = false)
        val rig = PartRig.create(design(limb, extra = listOf(head), details = listOf(eye)), 0f)!!
        val bend = rig.bend!!
        assertTrue(bend.comesDown)
        repeat(45) {
            bend.weave(1f / 30f, .7f, 1.5f, false, 0f, 0f, 0f, look = .4f)
            assertEquals("The rig still owns the wave during first sight", 0f, bend.taken, 0f)
        }
        assertTrue("The head can turn while the body is still drawn", bend.headYaw > .1f)
        assertTrue(bend.chain.contentEquals(bend.restChain))
        repeat(25) { bend.weave(1f / 30f, .7f, 1.5f, false, 0f, 0f, 0f, look = .4f) }
        assertTrue("The spine has taken over the wave", bend.winds && bend.taken > .9f)
        val skull = rig.bindSmooth(floatArrayOf(
            center.x + .08f, center.y, center.z, center.x - .08f, center.y, center.z,
            center.x, center.y + .08f, center.z, center.x, center.y, center.z + .08f,
        ))
        skull.copyCanonRestToOut()
        for (y in 1 until skull.outPos.size step 3) skull.outPos[y] -= center.y + .1f
        bend.hold(listOf(skull), 0f)
        assertEquals("The skull clears the ground during descent", 0f,
            (1 until skull.outPos.size step 3).minOf { skull.outPos[it] }, 0.001f)
    }

    @Test
    fun crossSectionKeepsItsSideThroughANearReversal() {
        val bend = PartRig.create(design(body(437)), 0f)!!.bend!!
        assertTrue(bend.comesDown)
        val path = FloatArray(bend.joints * 3)
        for (j in 1 until bend.joints) {
            path[j * 3] = 2f - j
            path[j * 3 + 2] = (j - 1) * .025f
        }
        val basis = FloatArray((bend.joints - 1) * 9)
        bend.frames(path, 0f, basis)
        val firstSide = basis[5]
        val secondSide = basis[14]
        assertTrue("The marked side switched across the hairpin", firstSide > .99f && secondSide > .99f)
    }

    private fun bendRadii(rings: FloatArray, stations: Int, radius: Float): FloatArray {
        val centers = FloatArray((stations + 1) * 3) { i ->
            (0..7).sumOf { k -> rings[(i / 3 * 8 + k) * 3 + i % 3].toDouble() }.toFloat() / 8f
        }
        return FloatArray(stations + 1) { j ->
            val span = 3f * radius
            var a = j
            var b = j
            while (a > 0 && gap(centers, a, centers, j) < span) a--
            while (b < stations && gap(centers, b, centers, j) < span) b++
            if (a == j || b == j) return@FloatArray Float.POSITIVE_INFINITY
            val x = gap(centers, a, centers, j)
            val y = gap(centers, b, centers, j)
            val z = gap(centers, a, centers, b)
            val s = (x + y + z) / 2f
            val area = kotlin.math.sqrt(maxOf(0f, s * (s - x) * (s - y) * (s - z)))
            if (area < 1e-7f) Float.POSITIVE_INFINITY else x * y * z / (8f * radius * area)
        }
    }

    private fun chainLength(p: FloatArray) =
        (1 until p.size / 3).sumOf { gap(p, it - 1, p, it).toDouble() }.toFloat()

    private fun gap(a: FloatArray, i: Int, b: FloatArray, j: Int): Float {
        val u = i * 3
        val v = j * 3
        return hypot(hypot(a[u] - b[v], a[u + 1] - b[v + 1]), a[u + 2] - b[v + 2])
    }
}
