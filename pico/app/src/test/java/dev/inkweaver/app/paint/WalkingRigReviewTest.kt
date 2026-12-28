package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.Detail
import dev.inkweaver.app.form.DetailBuilder
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Gait
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.LifeCan
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Nature
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Sculptor
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.Temper
import dev.inkweaver.app.form.Voice
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.touch.BodySpec
import dev.inkweaver.app.touch.Walker
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Assume.assumeTrue
import org.junit.Test

class WalkingRigReviewTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val seed = System.getenv("INKWEAVER_GATE_SEED")?.toInt() ?: TestSeed.int
    private val dt = 1f / 60f
    private val body = Ball(P3(0f, 0.8f, 0f), P3(0.9f, 0.32f, 0.36f), false, 0.03f, false)

    private fun limb(a: P3, b: P3, move: PartMove, mirror: Boolean = false, radius: Float = 0.08f) =
        Limb(floatArrayOf(a.x, a.y, a.z, radius, b.x, b.y, b.z, radius), 0.03f, mirror, move)

    private fun leg(x: Float, z: Float, footZ: Float, mirror: Boolean = false, y: Float = 0.08f) =
        limb(P3(x, 0.78f, z), P3(x, y, footZ), PartMove.STEP, mirror)

    private fun being(parts: List<Part>, details: List<Detail> = emptyList(), life: LifePlan? = null) = FormDesign(
        "Made-up being", "", DesignKind.CREATURE, null, Skin(SkinPattern.NONE, 0x805140, 0, 0f),
        listOf(body) + parts, details, WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList()),
        Nature(Temper.FRIENDLY, Voice.NONE, Gait.WALK), life,
    )

    private fun rig(d: FormDesign) = requireNotNull(PartRig.create(d, 0f, frontAngle = 0f))

    @Test
    fun limbAndFanBeatAtTakeoffAndOtherPartsKeepTheirControls() {
        val wing = limb(P3(0.2f, 0.9f, 0.28f), P3(0.2f, 0.9f, 1.25f), PartMove.FLAP)
        val fan = Fan(P3(-0.25f, 0.9f, 0.28f), listOf(P3(-0.3f, 0.9f, 1.32f), P3(-0.6f, 0.9f, 1.2f)), 0.1f, 0x805140, false, PartMove.FLAP, 0.45f)
        val parts = listOf(
            leg(-0.4f, 0.18f, 0.22f, true), leg(0.4f, 0.18f, 0.25f, true), wing,
            limb(P3(-0.75f, 0.8f, 0f), P3(-1.5f, 0.85f, 0f), PartMove.WAG),
            limb(P3(0.35f, 1f, -0.17f), P3(0.45f, 1.7f, -0.35f), PartMove.SWAY),
            limb(P3(0.75f, 0.8f, 0f), P3(1.45f, 0.9f, -0.2f), PartMove.WAVE),
        )
        val design = being(parts, listOf(fan), LifePlan(can = LifeCan(fly = 0.4f)))
        val rig = rig(design)
        val detailGroups = DetailBuilder.build(design.details, null)
        val binds = detailGroups.map { rig.bindSmooth(it.mesh.positions, indices = it.mesh.indices) }
        val prepared = PreparedPartRig(rig, binds.withIndex().associate { it.index to it.value }, fans = detailGroups.flatMap { it.fans })
        val drive = RigDrive(prepared)
        val walker = requireNotNull(drive.walking)
        val spec = walker.spec
        assertEquals("limb and fan wings both have bones", 5, spec.chains.size)
        val life = CreatureLife(design, radius = 0.5f, obstacles = emptyList(), seed = seed.toLong())
        val viewer = floatArrayOf(3f, 1.6f, 3f)
        drive.update(dt, life)
        life.advance(0f, viewer)
        life.play(LifeStep(LifeAction.LEAVE, far = 2.5f, secs = 3f))
        val groundMotion = FloatArray(3)
        var groundedSteps = 0
        repeat(120) { i ->
            life.advance((i + 1) * dt, viewer)
            drive.update(dt, life)
            if (life.isAirborne || walker.speed < 0.05f) return@repeat
            groundedSteps++
            for (j in groundMotion.indices) {
                val chain = spec.chains[j + 1]
                val tip = chain.joints.size - 3
                val x = chain.joints[tip]; val y = chain.joints[tip + 1]; val z = chain.joints[tip + 2]
                val point = walker.move(spec.firstChainBone + j + 1, x, y, z)
                val trunk = walker.move(chain.parent, x, y, z)
                groundMotion[j] = maxOf(groundMotion[j], BodySpec.distance(point, trunk))
            }
        }
        assertTrue("the being walked on the ground", groundedSteps > 10)
        assertTrue("wag, sway and wave while walking: ${groundMotion.toList()}", groundMotion.all { it > 0.04f })

        life.reset()
        drive.rest()
        drive.update(dt, life)
        life.advance(0f, viewer)
        life.play(LifeStep(LifeAction.FLY))
        val low = FloatArray(5) { Float.POSITIVE_INFINITY }
        val high = FloatArray(5) { Float.NEGATIVE_INFINITY }
        var airborne = 0
        repeat(180) { i ->
            life.advance((i + 1) * dt, viewer)
            drive.update(dt, life)
            if (!life.isAirborne) return@repeat
            airborne++
            var bone = spec.firstChainBone
            for ((c, chain) in spec.chains.withIndex()) {
                val tip = chain.joints.size - 3
                val x = chain.joints[tip]; val y = chain.joints[tip + 1]; val z = chain.joints[tip + 2]
                val point = walker.move(bone, x, y, z)
                val trunk = walker.move(chain.parent, x, y, z)
                val axis = if (c == 1 || c == 3) 2 else 1
                low[c] = minOf(low[c], point[axis] - trunk[axis])
                high[c] = maxOf(high[c], point[axis] - trunk[axis])
                if (c == 4) for (binding in binds) {
                    val v = (0 until binding.vertexCount).maxBy { binding.basePos[it * 3 + 2] }
                    val k = v * 3
                    val expected = walker.move(bone, binding.basePos[k], binding.basePos[k + 1], binding.basePos[k + 2])
                    for (a in 0..2) assertEquals("fan skin follows its own bone", expected[a], binding.outPos[k + a], 0.001f)
                }
                bone += chain.pieces
            }
        }
        assertTrue("takeoff lasted $airborne frames", airborne > 30)
        for (c in low.indices) assertTrue("appendage $c ranged from ${low[c]} to ${high[c]}", high[c] - low[c] > 0.05f)
    }

    @Test
    fun sharedHipsKeepSeparateShellsAndMirroringIsCappedAfterExpansion() {
        val d = being(listOf(leg(0f, 0f, -0.3f), leg(0f, 0f, 0.3f)))
        val sc = requireNotNull(Sculptor.build(d.parts, d.skin.tint, organic = true, walkingLegs = PartRig.walkingLegs(d)))
        val shells = requireNotNull(sc.shells)
        val rig = rig(d)
        val binding = rig.bindSmooth(sc.mesh.positions)
        val prepared = PreparedPartRig(rig, mapOf(0 to binding), shells = shells)
        val weights = prepared.hung.getValue(binding)
        val first = requireNotNull(rig.skeleton).spec(0f, 0f).firstLegBone
        val vertices = IntArray(2)
        for (v in 0 until binding.vertexCount) {
            val shell = shells.ofVertex(v)
            if (shell < 0) continue
            vertices[shell]++
            for (slot in 0 until Skeleton.SLOTS) {
                val i = v * Skeleton.SLOTS + slot
                if (weights.share[i] > 0f) assertEquals("vertex $v belongs to shell $shell", shell, (weights.bone[i] - first) / 3)
            }
        }
        assertTrue(vertices.all { it > 0 })

        val rng = Random(seed)
        for (count in 0..12) {
            val made = ArrayList<Part>()
            var remaining = count
            while (remaining > 0) {
                val mirror = remaining > 1 && rng.nextBoolean()
                val x = rng.nextFloat() * 1.4f - 0.7f
                made += leg(x, 0.2f, 0.25f + rng.nextFloat() * 0.2f, mirror, 0.06f + rng.nextFloat() * 0.1f)
                remaining -= if (mirror) 2 else 1
            }
            val design = being(made)
            assertEquals(count, PartRig.walkingLegs(design).size)
            assertEquals(count, PartRig.create(design, 0f)?.skeleton?.legCount ?: 0)
        }

        val many = being(List(36) { i -> leg(i * 0.04f, 0.2f, 0.3f, i % 3 != 0) })
        assertEquals(PartRig.MAX_LEGS, PartRig.walkingLegs(many).size)
        assertEquals(PartRig.MAX_LEGS, rig(many).skeleton?.legCount)
    }

    @Test
    fun twoLateralFacesTurnAroundTheirOwnCentersAndAHeadlessBeingHasNoNeck() {
        val rng = Random(seed)
        val feet = listOf(leg(-0.4f, 0.18f, 0.25f, true), leg(0.4f, 0.18f, 0.25f, true))
        val centers = listOf(-1f, 1f).map { P3(0.46f + rng.nextFloat() * 0.12f, 1.02f, it * (0.45f + rng.nextFloat() * 0.1f)) }
        val heads = centers.map { Ball(it, P3(0.21f, 0.2f, 0.21f), false, 0.03f, false) }
        val eyes = centers.map { Eye(P3(it.x + 0.2f, it.y, it.z), 0.045f, P3(1f, 0f, 0f), 0x201810, false) }
        val skeleton = requireNotNull(rig(being(feet + heads, eyes)).skeleton)
        val walker = Walker(skeleton.spec(0f, 0f))
        val points = centers.flatMap { listOf(it.x, it.y, it.z, it.x + 0.16f, it.y, it.z) }.toFloatArray()
        val weights = skeleton.bind(points)
        val before = FloatArray(points.size)
        val after = FloatArray(points.size)
        repeat(90) { walker.step(dt, 0f, 0f, 0f, 1f) }
        skeleton.skin(walker, weights, points, before, 0f)
        repeat(90) { walker.step(dt, 0f, 0f, 0f, 1f, headYaw = 0.7f) }
        skeleton.skin(walker, weights, points, after, 0f)
        for (i in centers.indices) {
            val c = 6 * i
            assertEquals("head center keeps its lateral position", before[c + 2], after[c + 2], 0.025f)
            assertTrue("head $i turned around its own neck", kotlin.math.abs(after[c + 5] - before[c + 5]) > 0.07f)
        }
        val center = centers[1]
        val mirroredHead = Ball(center, P3(0.21f, 0.2f, 0.21f), false, 0.03f, true)
        val mirroredEye = Eye(P3(center.x + 0.2f, center.y, center.z), 0.045f, P3(1f, 0f, 0f), 0x201810, true)
        val mirrored = requireNotNull(rig(being(feet + mirroredHead, listOf(mirroredEye))).skeleton).spec(0f, 0f)
        assertEquals("a head and its reflection have separate necks", 4, mirrored.firstLegBone - mirrored.trunkPieces)

        val headless = requireNotNull(rig(being(feet)).skeleton).spec(0f, 0f)
        assertNull(headless.head)
        assertEquals(headless.trunkPieces, headless.firstLegBone)
    }

    @Test
    fun unusableLegsAndInvalidFramesLeaveTheFallbackAndNextGoodFrameUsable() {
        val origin = P3(0f, 0.08f, 0f)
        val invalid = listOf(limb(origin, origin, PartMove.STEP), limb(origin, P3(Float.NaN, 0f, 0f), PartMove.STEP))
        for (limb in invalid) assertNull(PartRig.create(being(listOf(limb)), 0f)?.skeleton)
        val spec = requireNotNull(rig(being(listOf(leg(0f, 0.2f, 0.3f, true)))).skeleton).spec(0f, 0f)
        val empty = Walker(BodySpec(spec.trunk, null, emptyList(), emptyList(), 0f, 0f))
        empty.step(dt, 1f, 0f, 0f, 1f)
        assertTrue(empty.spec.legLength.isFinite())
        val walker = Walker(spec)
        val control = Walker(spec)
        for ((time, heading, size) in listOf(Triple(dt, 0f, 0f), Triple(Float.NaN, 0f, 1f), Triple(dt, Float.POSITIVE_INFINITY, 1f))) {
            walker.step(time, 1f, 0f, heading, size)
            walker.step(dt, 0.6f, 0.1f, 0.2f, 1f)
            control.step(dt, 0.6f, 0.1f, 0.2f, 1f)
            assertArrayEquals(control.joints, walker.joints, 0f)
            assertArrayEquals(control.bones, walker.bones, 0f)
        }
    }

    @Test
    fun twelveLegPoseDoesNotAllocateAnkleAndTransformArraysEachFrame() {
        // Android's unit test compiler classpath omits these APIs, but the host JVM can provide them.
        val counterType: Class<*>
        val bean: Any
        try {
            counterType = Class.forName("com.sun.management.ThreadMXBean")
            val factory = Class.forName("java.lang.management.ManagementFactory")
            bean = factory.getMethod("getThreadMXBean").invoke(null)
        } catch (missing: ClassNotFoundException) {
            assumeNoException(missing)
            return
        }
        assumeTrue("host JVM provides a thread allocation counter", counterType.isInstance(bean))
        assumeTrue("thread allocation counting is enabled", counterType.getMethod("isThreadAllocatedMemoryEnabled").invoke(bean) as Boolean)
        val allocated = counterType.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        val thread = Thread.currentThread().id
        val rng = Random(seed)
        val feet = List(6) { i -> leg(-0.7f + 0.28f * i, 0.16f, 0.21f + rng.nextFloat() * 0.1f, true) }
        for (speed in listOf(0f, 0.65f)) {
            val walker = Walker(requireNotNull(rig(being(feet)).skeleton).spec(0f, 0f))
            fun frame(i: Int) = walker.step(dt, i * dt * speed, 0f, 0f, 1f)
            repeat(4000) { frame(it) }
            val before = allocated.invoke(bean, thread) as Long
            assumeTrue("host JVM reports allocation for the current thread", before >= 0L)
            repeat(1200) { frame(4000 + it) }
            val after = allocated.invoke(bean, thread) as Long
            val bytesPerFrame = (after - before) / 1200
            println("Twelve legs at $speed m/s allocate $bytesPerFrame bytes per frame")
            assertTrue("speed $speed allocated $bytesPerFrame bytes a frame", bytesPerFrame < 4000)
        }
    }
}
