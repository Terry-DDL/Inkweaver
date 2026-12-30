package dev.inkweaver.app.touch

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.VoiceFamily
import dev.inkweaver.app.paint.RoarWave
import dev.inkweaver.app.paint.ActBox
import dev.inkweaver.app.sound.SoundEvent
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LifeWorldFxTest {
    @get:Rule val seed = TestSeed

    @Test
    fun allSevenEffectsStartAnimateAndFinish() {
        val fx = LifeWorldFx()
        val all = listOf(
            LifeAction.GLOW, LifeAction.PETALS, LifeAction.MIST, LifeAction.SPARKS,
            LifeAction.BUBBLES, LifeAction.INK_RIPPLE, LifeAction.WATER_RING,
        )
        for (a in all) {
            assertTrue("Expected $a to start", fx.trigger(a, 0f, 0f, 0f, 1.0f, nowSec = 1.0f))
            assertTrue(fx.isActive(a))
            val dur = LifeWorldFx.durationOf(a)!!
            fx.advance(1.0f + dur * 0.35f)
            assertTrue("Expected positive strength mid-way for $a", fx.activeOf(a)!!.strength > 0.1f)
            fx.advance(1.0f + dur + 0.05f)
            assertFalse("Expected $a to finish", fx.isActive(a))
        }
        assertFalse(fx.anyActive())
        assertFalse(fx.trigger(LifeAction.WAIT, 0f, 0f, 0f, 1f, nowSec = 2f))
    }

    @Test
    fun petalsFallEveryTimeTheyAreChosen() {
        val fx = LifeWorldFx()
        repeat(6) { n ->
            val now = n * 20f
            assertTrue(fx.trigger(LifeAction.PETALS, 0f, 0f, 0f, 1f, nowSec = now))
            fx.advance(now + LifeWorldFx.PETAL_SECONDS * 0.8f)
            assertTrue("still falling after eight seconds", fx.isActive(LifeAction.PETALS))
            fx.advance(now + LifeWorldFx.PETAL_SECONDS + 0.1f)
            assertFalse(fx.anyActive())
        }
    }

    @Test
    fun aRoarShakesByFamilyAndSizeAndASmallMeowDoesNot() {
        assertEquals(0f, RoarWave.strengthOf(VoiceFamily.MEOW, 0.4f, 1f), 0f)
        assertEquals(0f, RoarWave.strengthOf(VoiceFamily.CHIRP, 2f, 1f), 0f)
        for (family in listOf(VoiceFamily.ROAR, VoiceFamily.GROWL, VoiceFamily.NEIGH, VoiceFamily.MOO)) {
            assertTrue(RoarWave.strengthOf(family, 0.5f, 1f) > 0f)
        }
        assertTrue(RoarWave.strengthOf(VoiceFamily.MEOW, 2.5f, 1f) > 0f)
        assertTrue(RoarWave.strengthOf(VoiceFamily.ROAR, 3f, 1f) > RoarWave.strengthOf(VoiceFamily.ROAR, 0.5f, 1f))
        assertTrue(RoarWave.strengthOf(VoiceFamily.ROAR, 1f, 0.4f) < RoarWave.strengthOf(VoiceFamily.ROAR, 1f, 1f))
    }

    @Test
    fun theRoarReachesNearThingsFirstAndPassesOn() {
        val wave = RoarWave()
        wave.start(0f, 0f, 1f, nowSec = 10f)
        val there = 10f + 2f / RoarWave.SPEED + 0.1f
        assertTrue(wave.push(2f, there) > 0f)
        assertEquals(0f, wave.push(12f, there), 0f)
        assertEquals(0f, wave.push(2f, 10f + RoarWave.SECONDS + 0.1f), 0f)
        wave.clear()
        assertEquals(0f, wave.push(0f, 2f, there), 0f)
    }

    @Test
    fun shineWithAnAnchorPastTheOppositeFaceStaysInFrontOfTheEye() {
        val box = ActBox(-0.3f, 0f, -0.3f, 0.3f, 0.6f, 0.3f)
        val front = GlowFront()
        box.placeGlowFront(0f, -0.4f, front, x = 0f, z = -1.4f)
        assertEquals(0f, front.x, 1e-5f)
        assertEquals(-0.306f, front.z, 1e-5f)
        assertEquals(180f, front.yawDeg, 1e-5f)
    }

    @Test
    fun shineClearsTwoRandomSubjectFootprintsFromBothSidesAndAtContact() {
        val random = Random(TestSeed.value)
        val front = GlowFront()
        repeat(10_000) { sample ->
            val subjects = List(2) { subject ->
                val x = random.nextFloat() * 4f - 2f
                val z = subject * 10f + random.nextFloat() * 4f - 2f
                val width = if (sample % 17 == 0) 0f else random.nextFloat() * 5f
                val depth = if (sample % 19 == 0) 0f else random.nextFloat() * 5f
                ActBox(x, 0f, z, x + width, random.nextFloat() * 3f, z + depth)
            }
            for ((subject, box) in subjects.withIndex()) {
                val other = subjects[1 - subject]
                val interiorX = box.minX + random.nextFloat() * box.size(0)
                val interiorZ = box.minZ + random.nextFloat() * box.size(2)
                val sign = if (random.nextBoolean()) 1f else -1f
                val faceZ = if (sign > 0f) box.maxZ else box.minZ
                val case = sample % 9
                val gap = when (case) {
                    0 -> 0.3f + random.nextFloat() * 7.7f
                    1, 7 -> 0.06f + random.nextFloat() * 0.24f
                    2 -> 0.001f + random.nextFloat() * 0.04f
                    else -> 0f
                }
                val eyeX = when (case) {
                    6 -> box.maxX + 0.02f
                    8 -> box.maxX + 1e-5f
                    else -> interiorX
                }
                val eyeZ = when (case) {
                    in 4..6 -> interiorZ
                    8 -> box.maxZ
                    else -> faceZ + sign * gap
                }
                val anchorX = when (case) {
                    5, 6 -> eyeX
                    8 -> box.maxX
                    else -> interiorX
                }
                val anchorZ = when (case) {
                    5, 6 -> eyeZ
                    7 -> other.cz
                    8 -> box.minZ
                    else -> interiorZ
                }
                box.placeGlowFront(eyeX, eyeZ, front, anchorX, anchorZ)

                val label = "sample $sample, subject $subject"
                assertTrue(label, front.x.isFinite() && front.z.isFinite() && front.yawDeg.isFinite())
                val yaw = Math.toRadians(front.yawDeg.toDouble())
                val nx = sin(yaw).toFloat()
                val nz = cos(yaw).toFloat()
                val cornerX = if (nx > 0f) box.maxX else box.minX
                val cornerZ = if (nz > 0f) box.maxZ else box.minZ
                val clearance = (front.x - cornerX) * nx + (front.z - cornerZ) * nz
                val facingEye = (eyeX - front.x) * nx + (eyeZ - front.z) * nz
                assertTrue("$label crosses its subject: $clearance", clearance >= -1e-4f)
                if (case in 3..6 || case == 8 && box.size(2) > 0.1f) {
                    assertEquals("$label should touch the surface", 0f, clearance, 1e-4f)
                }
                if (case !in 3..5) assertTrue("$label faces away from the eye: $facingEye", facingEye > 0f)
                if (case <= 2) {
                    val dx = eyeX - anchorX
                    val dz = eyeZ - anchorZ
                    val sightDepth = ((eyeX - front.x) * dx + (eyeZ - front.z) * dz) / hypot(dx, dz)
                    if (gap >= 0.06f) assertTrue("$label clips in front of the eye", sightDepth >= 0.06f - 1e-4f)
                    if (sightDepth < 0.06f - 1e-4f) assertEquals(label, 0f, clearance, 1e-4f)
                }
            }
        }
    }

    @Test
    fun offCentreEyeCanSeeShineBesideWideHouse() {
        val house = ActBox(-1f, 0f, -1f, 1f, 2f, 1f)
        val eyeX = 1.10f
        val eyeZ = 0.40f
        val front = GlowFront()
        house.placeGlowFront(eyeX, eyeZ, front)
        val depth = ((eyeX - front.x) * eyeX + (eyeZ - front.z) * eyeZ) / hypot(eyeX, eyeZ)
        assertTrue("House halo depth was $depth m", depth >= 0.06f - 1e-5f)
        assertTrue("House halo was at x=${front.x} m", front.x >= house.maxX - 1e-5f)
    }

    @Test
    fun haloReachesTheSurfaceWhenTheGapRunsOutAndKeepsItsFarClearance() {
        val box = ActBox(-1f, 0f, -1f, 1f, 2f, 1f)
        val front = GlowFront()
        box.placeGlowFront(8f, 0f, front)
        assertEquals(1.02f, front.x, 1e-5f)
        assertEquals(90f, front.yawDeg, 1e-5f)

        box.placeGlowFront(1.02f, 0.4f, front)
        assertEquals(1f, front.x, 1e-5f)
        assertEquals(90f, front.yawDeg, 1e-5f)

        box.placeGlowFront(1f, 0.4f, front)
        assertEquals(1f, front.x, 1e-5f)
        assertEquals(0.4f, front.z, 1e-5f)
    }

    @Test
    fun choosingGlowDuringTheFadeKeepsTheLightAndRisesAgain() {
        val fx = LifeWorldFx()
        fun trigger(now: Float) = fx.trigger(LifeAction.GLOW, 0f, 0f, 0f, 1f, now)
        fun strength() = fx.activeOf(LifeAction.GLOW)!!.strength
        trigger(0f)
        fx.advance(2.2f)
        val before = strength()
        assertTrue(before in 0.1f..0.9f)
        trigger(2.2f)
        assertEquals(before, strength(), 1e-6f)
        fx.advance(2.8f)
        assertTrue(strength() > before)
        fx.advance(2.2f + LifeWorldFx.SHINE_PEAK_SEC)
        assertTrue(strength() > 0.99f)
        fx.advance(2.2f + LifeWorldFx.SHINE_SECONDS + 0.01f)
        assertNull(fx.activeOf(LifeAction.GLOW))
    }

    @Test
    fun shineGathersSwellsOnceAndSinks() {
        var last = 0f
        var turns = 0
        var rising = true
        var t = 0f
        while (t <= LifeWorldFx.SHINE_SECONDS) {
            val s = LifeWorldFx.shineStrength(t)
            if (rising && s < last - 1e-5f) { rising = false; turns++ }
            if (!rising && s > last + 1e-5f) { rising = true; turns++ }
            last = s
            t += 1f / 90f
        }
        assertEquals("one peak", 1, turns)
        assertTrue("still gathering at half a second", LifeWorldFx.shineStrength(0.45f) < 0.3f)
        assertTrue("full at its peak", LifeWorldFx.shineStrength(LifeWorldFx.SHINE_PEAK_SEC) > 0.99f)
        assertTrue("still sinking a second and a half later", LifeWorldFx.shineStrength(2.4f) > 0.15f)
        assertEquals(0f, LifeWorldFx.shineStrength(LifeWorldFx.SHINE_SECONDS), 1e-5f)
    }

    @Test
    fun shineLightsInTheBeingsColourAndReachesFartherFromALargerOne() {
        val blue = LifeWorldFx.shineColour(floatArrayOf(0.02f, 0.05f, 0.4f))
        assertTrue(blue[2] > blue[0] && blue[2] > blue[1])
        val lit = LifeWorldFx.shineTint(blue, 1f)
        assertTrue("light never darkens", lit.all { it > 1f })
        assertTrue(LifeWorldFx.shineTint(blue, 0f).all { it == 1f })
        assertTrue(LifeWorldFx.shineReach(3f) > LifeWorldFx.shineReach(0.3f))
        assertTrue(LifeWorldFx.shineFalloff(20f, 8f) < LifeWorldFx.shineFalloff(2f, 8f))
    }

    @Test
    fun resetClearsEverythingImmediately() {
        val fx = LifeWorldFx()
        fx.trigger(LifeAction.GLOW, 0f, 0f, 0f, 1f, nowSec = 0f)
        fx.trigger(LifeAction.PETALS, 0f, 0f, 0f, 1f, nowSec = 0f)
        fx.trigger(LifeAction.MIST, 0f, 0f, 0f, 1f, nowSec = 0f)
        fx.advance(0.4f)
        assertTrue(fx.anyActive())

        fx.reset()
        assertFalse(fx.anyActive())
    }

    @Test
    fun selectGlowTrianglesPicksBrightWindowOverDarkWall() {
        // Tri 0: dark charcoal wall at y=0..1. Tri 1: warm amber window at y=2..2.5.
        val positions = floatArrayOf(
            -1f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f,
            -0.3f, 2f, 0f, 0.3f, 2f, 0f, 0f, 2.5f, 0f,
        )
        val colors = floatArrayOf(
            0.05f, 0.05f, 0.06f, 1f,
            0.05f, 0.05f, 0.06f, 1f,
            0.05f, 0.05f, 0.06f, 1f,
            0.90f, 0.65f, 0.22f, 1f,
            0.90f, 0.65f, 0.22f, 1f,
            0.90f, 0.65f, 0.22f, 1f,
        )
        val indices = intArrayOf(0, 1, 2, 3, 4, 5)
        val sel = LifeWorldFx.selectGlowTriangles(positions, colors, indices, inflate = 0.01f)
        assertTrue(sel.matchedBrightFaces)
        assertEquals(3, sel.indices.size)
        assertTrue("Glow centroid should sit on the window", sel.centerY > 2.0f)
    }

    @Test
    fun soundMappingStaysGentleAndSilentWhereAppropriate() {
        assertEquals(SoundEvent.CHIME, LifeWorldFx.soundFor(LifeAction.GLOW))
        assertEquals(SoundEvent.BUBBLE, LifeWorldFx.soundFor(LifeAction.BUBBLES))
        assertEquals(SoundEvent.BUBBLE, LifeWorldFx.soundFor(LifeAction.WATER_RING))
        assertNull(LifeWorldFx.soundFor(LifeAction.MIST))
        assertNull(LifeWorldFx.soundFor(LifeAction.INK_RIPPLE))
        assertNotNull(LifeWorldFx.soundFor(LifeAction.SPARKS))
    }

    @Test fun `a great call of any caller starts the wave and a small meow does not`() {
        val random = kotlin.random.Random(System.nanoTime())
        repeat(50) {
            val wave = RoarWave()
            val x = random.nextFloat() * 8f - 4f
            val z = random.nextFloat() * 8f - 4f
            val size = 0.2f + random.nextFloat() * 1.6f
            assertTrue(!wave.call(VoiceFamily.MEOW, size, 1f, x, z, null, null, 5f))
            assertTrue(!wave.active(5.1f))
            // A companion has no head to ask for: its mouth is within its own size of its middle.
            assertTrue(wave.call(VoiceFamily.GROWL, size, 1f, x, z, null, floatArrayOf(x + 3f, 1.6f, z + 3f), 5f))
            assertTrue(wave.active(5.1f))
            assertTrue(kotlin.math.hypot(wave.x - x, wave.z - z) <= size)
        }
    }

    @Test fun `the wave starts at the head, wherever it points, and reaches far things later`() {
        val random = kotlin.random.Random(System.nanoTime())
        repeat(50) {
            val head = floatArrayOf(random.nextFloat() * 6f - 3f, 1f, random.nextFloat() * 6f - 3f, 0.3f)
            val wave = RoarWave()
            // The person stands somewhere else than where the head points.
            assertTrue(wave.call(VoiceFamily.ROAR, 2f, 1f, 0f, 0f, head, floatArrayOf(9f, 1.6f, -9f), 2f))
            // The mouth is on the person's side of the head, within the head.
            assertTrue(hypot(wave.x - head[0], wave.z - head[2]) <= head[3])
            assertTrue((wave.x - head[0]) * (9f - head[0]) + (wave.z - head[2]) * (-9f - head[2]) > 0f)
            val near = 1f + random.nextFloat() * 4f
            val far = near + 4f + random.nextFloat() * 6f
            fun firstAt(distance: Float) = (0..300).map { 2f + it * 0.01f }.first { wave.push(distance, it) > 0.02f }
            assertTrue(firstAt(far) > firstAt(near) + 0.25f)
        }
    }

    @Test fun `settled petals stay where they lay until the visit ends`() {
        val settled = SettledPetals()
        settled.fall(1f, 2f, 0.9f)
        val share = settled.share
        assertTrue(share > 0.9f)
        settled.fall(7f, -4f, 0.1f)
        assertEquals(1f, settled.x, 0f)
        assertEquals(2f, settled.z, 0f)
        assertEquals(share, settled.share, 0f)
        settled.clear()
        assertEquals(0f, settled.share, 0f)
        settled.fall(7f, -4f, 0.9f)
        assertEquals(7f, settled.x, 0f)
    }

    @Test fun `hundreds of petals are before the person at any moment of the shower`() {
        repeat(5) {
            val shower = PetalShower(2600, kotlin.random.Random.nextInt())
            val x = kotlin.random.Random.nextFloat() * 10f - 5f
            var seconds = 2.5f
            while (seconds < 7.5f) {
                shower.at(seconds, x, 3f)
                var seen = 0
                for (n in 0 until shower.count) {
                    val at = n * PetalShape.VERTICES * 3
                    val dx = shower.positions[at] - x
                    val up = shower.positions[at + 1] - 1.6f
                    val ahead = -(shower.positions[at + 2] - 3f)
                    val long = kotlin.math.abs(shower.positions[at + 3] - shower.positions[at]) +
                        kotlin.math.abs(shower.positions[at + 4] - shower.positions[at + 1]) +
                        kotlin.math.abs(shower.positions[at + 5] - shower.positions[at + 2])
                    // Ninety degrees to each side and up and down, looking level.
                    if (long > 0.01f && ahead > 0.3f && kotlin.math.abs(dx) < ahead && kotlin.math.abs(up) < ahead) seen++
                }
                assertTrue("$seen at $seconds", seen >= 300)
                seconds += 0.5f
            }
        }
    }

    /** A great call from a random place in a random direction. */
    private fun anyRoar(random: Random): RoarWave {
        val turn = random.nextFloat() * 6.2831855f
        val facing = floatArrayOf(cos(turn), sin(turn))
        val head = floatArrayOf(random.nextFloat() * 6f - 3f, 0.3f + random.nextFloat() * 3f, random.nextFloat() * 6f - 3f, 0.15f + random.nextFloat())
        return RoarWave().apply { assertTrue(call(VoiceFamily.ROAR, 0.5f + random.nextFloat() * 3f, 1f, 0f, 0f, head, null, 2f, facing)) }
    }

    @Test fun `no dust and no torn grass goes behind the mouth, and it is there within a tenth of a second`() {
        val random = Random(seed.value)
        repeat(30) {
            val wave = anyRoar(random)
            for (blade in listOf(false, true)) {
                val shreds = GustShreds(110, random.nextInt(), blade)
                for (age in floatArrayOf(0.1f, 0.4f, 0.8f, 1.2f, 2f)) {
                    shreds.at(wave, 2f + age, random.nextFloat() * 10f - 5f, 1.6f, 7f)
                    var seen = 0
                    for (n in 0 until shreds.count) {
                        val o = n * GustShreds.VERTICES * 3
                        val p = shreds.positions
                        if (p[o] == 0f && p[o + 1] == 0f && p[o + 2] == 0f) continue
                        seen++
                        for (k in 0 until GustShreds.VERTICES) {
                            val at = o + k * 3
                            val ahead = (p[at] - wave.x) * wave.dirX + (p[at + 2] - wave.z) * wave.dirZ
                            assertTrue("$ahead m at $age, seed ${seed.value}", ahead > -0.4f)
                        }
                    }
                    assertTrue("$seen shreds at $age", seen > shreds.count / 2)
                }
            }
        }
    }

    @Test fun `the roar is a fan before the mouth and not a ring`() {
        val random = Random(seed.value)
        repeat(30) {
            val wave = anyRoar(random)
            val far = 1f + random.nextFloat() * 6f
            val now = 2f + far / RoarWave.SPEED + 0.1f
            fun at(degrees: Float): Float {
                val a = degrees * 0.017453292f
                val x = wave.x + (wave.dirX * cos(a) + wave.dirZ * sin(a)) * far
                val z = wave.z + (wave.dirZ * cos(a) - wave.dirX * sin(a)) * far
                return wave.push(x, z, now)
            }
            assertTrue(at(0f) > 0f)
            assertTrue(at(70f) > 0f && at(-70f) > 0f)
            for (behind in floatArrayOf(110f, 150f, 180f, -110f, -150f)) assertEquals(0f, at(behind), 0f)
        }
    }

    @Test fun `a companion roars from its own head, whatever side the person is on`() {
        val random = Random(seed.value)
        repeat(30) {
            val turn = random.nextFloat() * 6.2831855f
            val yaw = random.nextFloat() * 6.2831855f
            val facing = RoarWave.turned(turn, yaw)
            val head = floatArrayOf(random.nextFloat() * 8f - 4f, 1f, random.nextFloat() * 8f - 4f, 0.4f)
            fun roar(person: FloatArray) = RoarWave().apply { call(VoiceFamily.ROAR, 1.5f, 1f, 9f, 9f, head, person, 0f, facing) }
            val one = roar(floatArrayOf(10f, 1.6f, 0f))
            val other = roar(floatArrayOf(-10f, 1.6f, 0f))
            assertEquals(one.x, other.x, 0f)
            assertEquals(one.z, other.z, 0f)
            assertEquals(facing[0], one.dirX, 1e-4f)
            assertTrue(hypot(one.x - head[0], one.z - head[2]) <= head[3])
        }
    }

    @Test fun `every colour the shine touched is white again when it has gone`() {
        val random = Random(seed.value)
        repeat(30) {
            val colour = LifeWorldFx.shineColour(floatArrayOf(random.nextFloat(), random.nextFloat(), random.nextFloat()))
            val gone = LifeWorldFx.shineStrength(LifeWorldFx.SHINE_SECONDS, random.nextFloat())
            assertTrue(LifeWorldFx.shineTint(colour, gone * random.nextFloat()).all { it == 1f })
        }
    }

    @Test
    fun whatIsThrownUpIsWhatLiesThere() {
        for (ground in Ground.entries) assertEquals(Litter.SEA, Litter.of(ground, underWater = true))
        assertEquals(Litter.SAND, Litter.of(Ground.SAND, false))
        assertEquals(Litter.SNOW, Litter.of(Ground.SNOW, false))
        assertEquals(Litter.WATER, Litter.of(Ground.WATER, false))
        // Blossom is pink: much more red than green. Only a meadow has it.
        for (litter in Litter.entries) {
            val pink = litter.pieces.any { it[0] > it[1] * 1.5f && it[2] > it[1] }
            assertEquals(litter.name, litter == Litter.MEADOW, pink)
        }
    }

    @Test
    fun theLightMakesTheLandLighterAndKeepsItsHue() {
        val random = kotlin.random.Random(System.nanoTime())
        repeat(200) {
            val colour = LifeWorldFx.shineColour(floatArrayOf(random.nextFloat(), random.nextFloat(), random.nextFloat()))
            val tint = LifeWorldFx.landTint(colour, random.nextFloat())
            assertTrue(tint.all { it >= 1f })
            assertTrue(tint[0] >= tint[1] && tint[1] >= tint[2])
            // No channel runs away from another, whatever the light: a green meadow stays green.
            assertTrue(tint[2] >= tint[0] * 0.75f)
        }
    }

    @Test
    fun aGlowThatWouldCoverThePictureThins() {
        assertEquals(1f, LifeWorldFx.veil(5f, hardAir = false), 1e-6f)
        assertTrue(LifeWorldFx.veil(9f, false) < 0.65f)
        assertTrue(LifeWorldFx.veil(5f, true) <= 0.5f)
    }

    @Test
    fun onlyTheShowerThatWasChosenCarriesTheWish() {
        val random = Random(seed.value)
        val shed = listOf(LifeStep(LifeAction.PETALS))
        // Of its own accord, and not first in the list, so that it happens inside a frame as in play.
        val own = listOf(LifeStep(LifeAction.NOD), LifeStep(LifeAction.PETALS))
        repeat(30) {
            val player = LifePlayer(LifePlan(), 0.15f + random.nextFloat(), emptyList(), seed = random.nextLong())
            var heard = 0
            var fell = 0
            fun run(frames: Int) = repeat(frames) {
                player.advance(0.02f, 0f, 3f)
                if (player.worldFx == LifeAction.PETALS) fell++
                if (player.showerChosen) heard++
            }
            // Another choice, then a shower of its own: nothing is left over from the choice.
            player.choose(listOf(LifeStep(LifeAction.NOD)), 0f, 3f)
            run(200)
            player.play(own, 0f, 3f)
            run(200)
            assertTrue(fell > 0)
            assertEquals(0, heard)
            // Chosen: the wish is there once, with the event itself.
            player.choose(shed, 0f, 3f)
            run(200)
            assertEquals(1, heard)
            // Cleared before it happened: discarded.
            player.choose(shed, 0f, 3f)
            player.reset()
            player.play(own, 0f, 3f)
            run(200)
            assertEquals(1, heard)
        }
    }

    @Test
    fun aLightShowerDoesNotEndTheGreatOne() {
        val fx = LifeWorldFx()
        assertTrue(fx.trigger(LifeAction.PETALS, 0f, 0f, 0f, 1f, 0f, great = true))
        assertFalse(fx.trigger(LifeAction.PETALS, 0f, 0f, 0f, 1f, 2f))
        assertTrue(fx.activeOf(LifeAction.PETALS)!!.great)
        assertTrue(fx.trigger(LifeAction.PETALS, 0f, 0f, 0f, 1f, LifeWorldFx.PETAL_SECONDS + 1f))
        assertFalse(fx.activeOf(LifeAction.PETALS)!!.great)
    }

    @Test
    fun whatFallsHasTheShapeOfTheGroundAndOnlyWhatIsShownIsWritten() {
        // Blossom shape on the meadow alone.
        for (litter in Litter.entries) {
            val blossom = litter.shapes.any { it.contentEquals(PetalShape.PETAL) }
            assertEquals(litter.name, litter == Litter.MEADOW, blossom)
        }
        val random = Random(seed.value)
        val meadow = PetalShower(60, 1)
        val shown = 10 + random.nextInt(20)
        val written = shown * PetalShape.VERTICES * 3
        for (litter in Litter.entries) {
            val shower = PetalShower(60, 1, litter)
            shower.positions.fill(123f)
            val at = 2f + random.nextFloat() * 3f
            shower.at(at, 0f, 0f, shown = shown)
            assertTrue(shower.positions.drop(written).all { it == 123f })
            meadow.at(at, 0f, 0f, shown = shown)
            val same = (0 until written).all { shower.positions[it] == meadow.positions[it] }
            assertEquals(litter.name, litter == Litter.MEADOW, same)
        }
    }

    @Test
    fun theInkRippleIsAThinStrokeWithSoftEdges() {
        val rows = LifeWorldFx.INK_STROKE
        assertEquals(0f, rows.first()[1], 0f)
        assertEquals(0f, rows.last()[1], 0f)
        // What it darkens, as a share of its radius: far below the broad band that lay like a patch.
        val ink = (1 until rows.size).sumOf { ((rows[it][0] - rows[it - 1][0]) * (rows[it][1] + rows[it - 1][1]) / 2f).toDouble() }
        assertTrue(ink < 0.05)
    }
}
