package dev.inkweaver.app.form

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-33: untrusted `life` JSON parsing, clamping, non-walking stripping, and `move` hints on limb/fan. */
class LifeParserTest {

    private fun parse(json: String): FormDesign = (DesignParser.parse(json) as DesignResult.Success).design

    @Test
    fun parsesValidLifeAndPartMoveHints() {
        val d = parse("""{
            "kind":"creature","name":"Mist Cat",
            "parts":[{"k":"limb","b":0.2,"move":"step","p":[[0,1,0,0.2],[0,0.1,0,0.1]]}],
            "details":[{"k":"fan","o":[0,1,0],"tips":[[0.5,1,0]],"w":0.2,"move":"wag","color":"gold"}],
            "life":{
                "mood":"curious and soft","size":0.35,
                "idle":[{"do":"look","secs":1.2}],
                "touch":[[{"do":"call"},{"do":"hop","strength":0.8,"times":2}],[{"do":"pass_by","far":1.0}]],
                "voice":{"family":"meow","pitch":0.2}
            }
        }""")
        assertNotNull(d.life)
        val life = d.life!!
        assertEquals("curious and soft", life.mood)
        assertEquals(0.35f, life.size, 1e-4f)
        assertEquals(VoiceFamily.MEOW, life.voice.family)
        assertEquals(0.2f, life.voice.pitch, 1e-4f)
        assertEquals(2, life.touch.size)
        assertEquals(PartMove.STEP, (d.parts[0] as Limb).move)
        assertEquals(PartMove.WAG, (d.details[0] as Fan).move)
    }

    @Test
    fun untrustedInputsClampAndSkipUnknownsAndStripWalkForObjects() {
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
    }
}
