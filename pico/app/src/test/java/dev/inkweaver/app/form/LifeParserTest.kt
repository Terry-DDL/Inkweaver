package dev.inkweaver.app.form

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.paint.CreatureLife
import dev.inkweaver.app.paint.PartRig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** IW-33 / IW-39: untrusted `life` & `life.motion` JSON parsing, clamping, and shape-based movement. */
class LifeParserTest {
    @get:org.junit.Rule val seedSaid = TestSeed


    private fun parse(json: String): FormDesign = (DesignParser.parse(json) as DesignResult.Success).design

    @Test
    fun aGroundPoseDoesNotGroundAnAuthoredFlight() {
        val d = parse("""{
            "kind":"creature","world":{"setting":"land","ground":"grass"},
            "parts":[{"k":"ball","c":[0,0.5,0],"s":[0.4,0.4,0.4]}],
            "life":{"motion":{"carry":"ground"},"can":{"fly":1},"trick":[{"do":"fly"}]}
        }""")
        assertTrue(CreatureLife.flies(d))
        assertEquals(MotionCarry.FLOAT, d.effectiveLife().effectiveMotion(d).carry)
    }

    @Test
    fun anExplicitSwimRetainsItsMotionInALandScene() {
        val d = parse("""{
            "kind":"creature","world":{"setting":"land","ground":"grass"},
            "parts":[{"k":"ball","c":[0,0.5,0],"s":[0.4,0.4,0.4]}],
            "life":{"motion":{"carry":"ground","wave":0.7},"can":{"dive":0},
                "touch":[[{"do":"dive"}]]}
        }""")
        val life = d.effectiveLife()
        assertEquals(MotionCarry.FLOAT, life.effectiveMotion(d).carry)
        assertEquals(Setting.LAND, d.world.setting)
        assertTrue(!CreatureLife.flies(d))
        assertTrue(life.can!!.dive > life.can.fly)
        val swimmer = CreatureLife(d, 0.5f, emptyList(), 1L)
        val visitor = floatArrayOf(0f, 1.6f, 3f)
        swimmer.advance(0f, visitor)
        swimmer.touch(0f, visitor[0], visitor[2])
        val lowest = (1..30).minOf { frame ->
            swimmer.advance(frame / 60f, visitor)
            swimmer.altitude
        }
        assertTrue("expected an initial dip, saw $lowest m", lowest < -0.03f)

        val ground = parse("""{
            "kind":"creature","world":{"setting":"land","ground":"grass"},
            "parts":[{"k":"ball","c":[0,0.5,0],"s":[0.4,0.4,0.4]}],
            "life":{"motion":{"carry":"ground"},"can":{"fly":0,"dive":0.4}}
        }""")
        assertEquals(MotionCarry.GROUND, ground.effectiveLife().effectiveMotion(ground).carry)
    }

    @Test
    fun aZeroWaveDoesNotFreezeALongLeglessSpine() {
        val random = Random(TestSeed.value)
        repeat(21) { index ->
            val span = 2f + random.nextFloat() * 2f
            val rise = 0.1f + random.nextFloat() * 0.4f
            val x = if (index % 3 == 0) span else 0f
            val y = if (index % 3 == 1) span else 0f
            val z = if (index % 3 == 2) span else 0f
            val d = parse("""{
                "kind":"creature","world":{"setting":"land","ground":"grass"},
                "parts":[{"k":"limb","p":[[0,0.6,0,0.2],[${x / 2},${0.6f + y / 2 + rise},${z / 2},0.16],[$x,${0.6f + y},$z,0.1]]}],
                "life":{"motion":{"carry":"ground","wave":0,"pulse":0}}
            }""")
            val motion = d.effectiveLife().effectiveMotion(d)
            val angles = List(8) { phase -> PartRig.spineWaveAngle(0.5f, phase / 8f, motion) }
            assertTrue("case $index, span $span, rise $rise", angles.max() - angles.min() > 0.1f)
            assertEquals(0f, motion.pulse, 0f)
        }
    }

    @Test
    fun parsesValidLifeMotionAndPartMoveHints() {
        val d = parse("""{
            "kind":"creature","name":"Mist Shape",
            "parts":[{"k":"limb","b":0.2,"move":"step","p":[[0,1,0,0.2],[0,0.1,0,0.1]]}],
            "details":[{"k":"fan","o":[0,1,0],"tips":[[0.5,1,0]],"w":0.2,"move":"wag","color":"gold"}],
            "life":{
                "mood":"curious and soft","size":0.35,
                "motion":{"carry":"ground","wave":0.4,"wave_axis":"up","wave_len":1.5,"spring":0.6,"stride":0.8,"tempo":1.4,"lift":0.2,"order":"pairs","lean":0.5,"squash":0.3,"heading":90},
                "idle":[{"do":"look","secs":1.2}],
                "touch":[[{"do":"call"},{"do":"hop","strength":0.8,"times":2}],[{"do":"pass_by","far":1.0}]],
                "voice":{"family":"meow","pitch":0.2}
            }
        }""")
        assertNotNull(d.life)
        val life = d.life!!
        assertEquals("curious and soft", life.mood)
        assertEquals(0.35f, life.size, 1e-4f)
        val m = life.motion!!
        assertEquals(MotionCarry.GROUND, m.carry)
        assertEquals(0.4f, m.wave, 1e-4f)
        assertEquals(WaveAxis.UP, m.waveAxis)
        assertEquals(1.5f, m.waveLen, 1e-4f)
        assertEquals(0.6f, m.spring, 1e-4f)
        assertEquals(0.8f, m.stride, 1e-4f)
        assertEquals(1.4f, m.tempo, 1e-4f)
        assertEquals(0.2f, m.lift, 1e-4f)
        assertEquals(LegOrder.PAIRS, m.order)
        assertEquals(0.5f, m.lean, 1e-4f)
        assertEquals(0.3f, m.squash, 1e-4f)
        assertEquals(90f, m.headingDeg, 1e-4f)
        assertEquals(VoiceFamily.MEOW, life.voice.family)
        assertEquals(0.2f, life.voice.pitch, 1e-4f)
        assertEquals(2, life.touch.size)
        assertEquals(PartMove.STEP, (d.parts[0] as Limb).move)
        assertEquals(PartMove.WAG, (d.details[0] as Fan).move)
    }

    @Test
    fun anyKindWithMotionCanMoveAndOutOfRangeValuesClamp() {
        val d = parse("""{
            "kind":"object","name":"Rolling Thing",
            "parts":[{"k":"ball","b":0.1,"c":[0,1,0],"s":[1,1,1]}],
            "life":{
                "size":999,
                "motion":{"carry":"roll","wave":9,"wave_len":99,"spring":-5,"stride":99,"tempo":0,"lift":-2,"lean":2,"squash":9,"heading":720},
                "touch":[[{"do":"come","far":3},{"do":"home"}]]
            }
        }""")
        val life = d.effectiveLife()
        assertTrue(life.moves)
        val m = life.motion!!
        assertEquals(MotionCarry.ROLL, m.carry)
        assertEquals(1f, m.wave, 1e-4f)
        assertEquals(4.0f, m.waveLen, 1e-4f)
        assertEquals(0f, m.spring, 1e-4f)
        assertEquals(2.5f, m.stride, 1e-4f)
        assertEquals(0.2f, m.tempo, 1e-4f)
        assertEquals(0f, m.lift, 1e-4f)
        assertEquals(1f, m.lean, 1e-4f)
        assertEquals(1f, m.squash, 1e-4f)
        assertEquals(180f, m.headingDeg, 1e-4f)
    }

    @Test
    fun untrustedObjectWithoutMotionDropsPlaceStepsAndClamps() {
        val d = parse("""{
            "kind":"object","name":"Lantern House",
            "parts":[{"k":"ball","b":0.1,"c":[0,1,0],"s":[1,1,1]}],
            "life":{
                "size":999,
                "touch":[[{"do":"teleport"},{"do":"come","far":99},{"do":"glow","strength":-5,"secs":99,"times":50}]],
                "voice":{"family":"laser","pitch":-99}
            }
        }""")
        val life = d.effectiveLife()
        assertEquals(1f, life.size, 1e-4f)
        assertEquals(VoiceFamily.NONE, life.voice.family)
        assertEquals(-1f, life.voice.pitch, 1e-4f)
        assertEquals(1, life.touch.size)
        assertEquals(1, life.touch[0].size)
        assertEquals(LifeAction.GLOW, life.touch[0][0].action)
        assertEquals(0f, life.touch[0][0].strength, 1e-4f)
        assertEquals(4.0f, life.touch[0][0].secs, 1e-4f)
        assertEquals(5, life.touch[0][0].times)
    }

    @Test
    fun emptyOrBrokenLifeFallsBackToKindDefault() {
        val d = parse("""{"kind":"landscape","parts":[{"k":"ball","b":0.1,"c":[0,1,0],"s":[1,1,1]}],"life":{"idle":[{"do":"nope"}]}}""")
        assertTrue(d.effectiveLife().touch.isNotEmpty())
        assertEquals(VoiceFamily.WIND, d.effectiveLife().voice.family)
        assertEquals("no word of its own on the scroll", "", d.effectiveLife().mood)
    }

    @Test
    fun abstractDefaultIsLivingSpiritThatMovesAndCalls() {
        val d = parse("""{"kind":"abstract","parts":[{"k":"limb","b":0.1,"p":[[-0.5,1,0,0.1],[0.5,1.2,0,0.1]]}]}""")
        val life = d.effectiveLife()
        assertTrue(life.moves)
        assertEquals(MotionCarry.FLOAT, life.effectiveMotion(d).carry)
        assertTrue(life.idle.isNotEmpty())
        assertTrue(life.touch.first().any { it.action == LifeAction.INK_RIPPLE })
    }
}
