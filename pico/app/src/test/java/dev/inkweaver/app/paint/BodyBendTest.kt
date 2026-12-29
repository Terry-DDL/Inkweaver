package dev.inkweaver.app.paint

import dev.inkweaver.app.form.*
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BodyBendTest {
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
        extra: List<Limb> = emptyList(),
        details: List<Detail> = emptyList(),
        material: SubjectMaterial = SubjectMaterial.SOFT,
        carry: MotionCarry? = MotionCarry.GROUND,
        can: LifeCan? = null,
        kind: DesignKind = DesignKind.CREATURE,
    ) = FormDesign(
        "Test", "", kind, null, Skin(SkinPattern.NONE, 0x134433, 0x993311, 0f), listOf(body) + extra, details,
        WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.PEAKS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
        life = LifePlan(material = material, motion = carry?.let { MotionParams(carry = it) }, can = can),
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
