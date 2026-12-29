package dev.inkweaver.app.form

import dev.inkweaver.app.form.DesignResult.Reason
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesignParserTest {
    private fun reason(reply: String) = (DesignParser.parse(reply) as DesignResult.Failure).reason

    private fun ball(extra: String = "") = """{"k":"ball","c":[0,1,0],"s":[0.4,0.4,0.4]$extra}"""

    @Test
    fun readsTheBeastFixture() {
        val d = design("beast")
        assertEquals("Fire-Treading Qilin", d.name)
        assertEquals(DesignKind.CREATURE, d.kind)
        assertNull(d.viewDistance)
        assertEquals(SkinPattern.SCALES, d.skin.pattern)
        assertEquals(0x2f7f73, d.skin.tint)
        assertEquals(11, d.parts.count { !Face.isOrnament(it) })
        assertEquals(13, d.details.count { !Face.isOrnament(it) })
        assertArrayEquals(floatArrayOf(-0.75f, 1.55f, 0f, 0.55f), (d.parts[0] as Limb).nodes.copyOf(4), 0f)
        assertTrue((d.parts[5] as Ball).cut)
        assertTrue(d.parts[6].mirror)
        assertEquals(0xe9dfc6, d.details[1].color)
        assertEquals(Mood.DAWN, d.world.mood)
        assertEquals(5, d.world.scatter.size)
        assertEquals(9f, design("fish").viewDistance)
        assertEquals(10, design("land").world.place.size)
    }

    @Test
    fun theDocumentedExampleBuilds() {
        // The same example as in docs/form-design.md.
        val d = parsed(
            """{"name": "Moon Gate", "kind": "object",
            "skin": {"pattern": "clouds", "tint": "#d8cbb0", "accent": "#2b5f8c"},
            "parts": [{"k": "ball", "b": 0.1, "c": [0, 1.6, 0], "s": [1.5, 1.6, 0.4]},
                      {"k": "cut", "c": [0, 1.5, 0], "s": [0.9, 1.1, 1]}],
            "details": [{"k": "orb", "c": [0, 3.3, 0], "r": 0.12, "color": "gold"}],
            "world": {"mood": "night", "ground": "water", "light": "moon", "scatter": [{"k": "lotus", "n": 20}]}}""",
        )
        val built = FormEngine.build(d, 1)
        checkClosed("gate", built.sculpture!!.mesh)
        assertEquals(1, built.details.size)
        assertTrue(built.world.items.isNotEmpty())
    }

    @Test
    fun ignoresTextAroundTheObject() {
        val json = resource("design-bird.json")
        assertEquals(5, parsed("Here is {the design}:\n```json\n$json\n```\nEnjoy {it}!").parts.size)
        assertEquals(1, parsed("""Notes {"a":1} then {"parts":[${ball()}]}""").parts.size)
    }

    @Test
    fun reportsWhyAReplyIsUnusable() {
        val json = resource("design-beast.json")
        assertEquals(Reason.NO_JSON, reason(""))
        assertEquals(Reason.NO_JSON, reason("I cannot help with that."))
        assertEquals(Reason.NOT_A_DESIGN, reason("{}"))
        assertEquals(Reason.NOT_A_DESIGN, reason("""{"parts":7,"world":"none"}"""))
        assertEquals(Reason.EMPTY, reason("""{"parts":[],"details":[]}"""))
        assertEquals(Reason.EMPTY, reason("""{"parts":[{"k":"cut","c":[0,0,0]}],"world":{"mood":"night"}}"""))
        assertEquals(Reason.MALFORMED, reason("""{"parts":[{"k":"ball","c":[0,NaN,0]}]}"""))
        assertEquals(Reason.MALFORMED, reason("""{"parts":[Infinity]}"""))
        assertEquals(Reason.MALFORMED, reason("""{"parts":[1,]}"""))
        assertEquals(Reason.MALFORMED, reason("""{'parts':[]}"""))
        assertEquals(Reason.MALFORMED, reason("""{"parts":[01]}"""))
        assertEquals(Reason.TOO_DEEP, reason("{\"parts\":" + "[".repeat(200_000)))
        assertEquals(Reason.TOO_LARGE, reason("{\"name\":\"" + "a".repeat(5_000_000) + "\"}"))
    }

    @Test
    fun aCutAnswerKeepsEveryWholePartAndDerivesTheRest() {
        val ball = """{"k":"ball","c":[0,1,0],"s":[0.5,0.5,0.5]}"""
        val cut = """{"name":"Cut Off","kind":"creature","parts":[$ball,{"k":"limb","p":[[0,1,0,0.2],[1,1,0,0.2]"""
        val made = (DesignParser.parse(cut) as DesignResult.Success).design
        assertEquals("Cut Off", made.name)
        assertEquals("no half limb", 1, made.parts.size)
        assertNull("the motor derives the life from the shape", made.life)
        val inDetails = """{"parts":[$ball],"details":[{"k":"orb","c":[0,2,0],"r":0.1},{"k":"line","p":[[0,0,0],"""
        assertEquals(1, (DesignParser.parse(inDetails) as DesignResult.Success).design.details.size)
    }

    @Test
    fun everyTruncationEndsInWholePartsOrFailsCleanly() {
        val json = resource("design-fish.json").trimEnd()
        val whole = (DesignParser.parse(json) as DesignResult.Success).design
        for (n in 1 until json.length) when (val cut = DesignParser.parse(json.take(n))) {
            is DesignResult.Success -> assertTrue("cut at $n", cut.design.parts.size <= whole.parts.size && cut.design.details.size <= whole.details.size)
            is DesignResult.Failure -> assertTrue("cut at $n ${cut.reason}", cut.reason == Reason.TRUNCATED)
        }
    }

    @Test
    fun corruptedRepliesNeverThrow() {
        val json = resource("design-bird.json")
        val random = java.util.Random(5)
        val junk = "{}[]\",:-+.eE019ntf\\u \u0000\uD83D"
        repeat(3000) {
            val text = StringBuilder(json)
            repeat(1 + random.nextInt(6)) { text.setCharAt(random.nextInt(text.length), junk[random.nextInt(junk.length)]) }
            DesignParser.parse(text.toString())
        }
    }

    @Test
    fun wrongTypesFallBackOrAreSkipped() {
        val d = parsed(
            """{"name":5,"story":["x"],"kind":"robot","dist":"far","skin":[1],
            "parts":[null,3,"limb",[],{"k":7},{"k":"torus","c":[0,0,0]},{"k":"ball"},{"k":"ball","c":[0,1]},
              {"k":"limb","p":"none"},{"k":"limb","p":[[0,1,"NaN",1],[0,"1.5",0,"0.25"],null]},
              {"k":"ball","c":[0,1,0],"s":"big","b":{},"m":"1"}],
            "details":[{"k":"line","p":[[0,0,0]]},{"k":"fan","o":[0,0,0],"tips":[]},{"k":"laser"},
              {"k":"orb","c":[0,1,0],"color":"purple"}],
            "world":{"mood":3,"scatter":{"k":"pine"},"place":[{"k":"pine","x":"left","z":0},{"k":"castle","x":1,"z":1}]}}""",
        )
        assertEquals("", d.name)
        assertEquals("", d.story)
        assertEquals(DesignKind.ABSTRACT, d.kind)
        assertNull(d.viewDistance)
        assertEquals(0x7a4a30, d.skin.tint)
        assertEquals(2, d.parts.size)
        assertArrayEquals(floatArrayOf(0f, 1.5f, 0f, 0.25f), (d.parts[0] as Limb).nodes, 0f)
        assertEquals(0.3f, (d.parts[1] as Ball).radii.x)
        assertTrue(d.parts[1].mirror)
        assertEquals(1, d.details.size)
        assertEquals(0x1b1714, d.details[0].color)
        assertEquals(Mood.DAWN, d.world.mood)
        assertTrue(d.world.scatter.isEmpty() && d.world.place.isEmpty())
    }

    @Test
    fun clampsNumbersAndCapsLists() {
        val many = List(10_000) { ball() }.joinToString(",")
        val nodes = List(500) { "[1e300,-1e300,-99999999999999999999,1e30]" }.joinToString(",")
        val d = parsed("""{"parts":[{"k":"limb","b":1e9,"p":[$nodes]},$many],"world":{"scatter":[{"k":"pine","n":1e12}]}}""")
        assertEquals(DesignParser.MAX_PARTS, d.parts.size)
        val limb = d.parts[0] as Limb
        assertEquals(DesignParser.MAX_LIMB_NODES * 4, limb.nodes.size)
        assertArrayEquals(floatArrayOf(14f, -0.3f, -14f, 5f), limb.nodes.copyOf(4), 0f)
        assertEquals(0.8f, limb.blend)
        assertEquals(22, d.world.scatter[0].count)
        // A number that overflows is not a point.
        assertEquals(1, parsed("""{"parts":[{"k":"ball","c":[1e999,0,0]},${ball()}]}""").parts.size)
    }

    @Test
    fun lastDuplicateKeyWins() {
        val d = parsed("""{"parts":[],"name":"a","parts":[${ball(",\"b\":0.1,\"b\":0.3")}],"name":"b"}""")
        assertEquals("b", d.name)
        assertEquals(0.3f, d.parts.single().blend)
    }

    @Test
    fun textIsShortAndPrintable() {
        val d = parsed("""{"name":" A\u0000\n\u202e\ud83d\ude00\ud83d ","story":"${"\\ud83d\\ude00".repeat(300)}","parts":[${ball()}]}""")
        assertEquals("A  \uD83D\uDE00", d.name)
        assertTrue(d.story.length <= 200)
        assertFalse(d.story.last().isHighSurrogate())
    }

    @Test
    fun natureIsReadWhenGiven() {
        val d = parsed("""{"kind":"creature","parts":[${ball()}],"nature":{"temper":"shy","voice":"cat","gait":"hop"}}""")
        assertEquals(Temper.SHY, d.nature.temper)
        assertEquals(Voice.CAT, d.nature.voice)
        assertEquals(Gait.HOP, d.nature.gait)
        assertTrue(d.nature.moves)
    }

    @Test
    fun unknownNatureWordsFallBackToTheDefaults() {
        val d = parsed("""{"kind":"creature","parts":[${ball()}],"nature":{"temper":"grumpy","voice":"dragon","gait":"teleport"}}""")
        assertEquals(Temper.CALM, d.nature.temper)
        assertEquals(Voice.NONE, d.nature.voice)
        // An unknown gait on a land creature falls back to walk, not none.
        assertEquals(Gait.WALK, d.nature.gait)
    }

    @Test
    fun aCreatureWithoutNatureSwimsUnderWaterAndWalksOnLand() {
        val land = parsed("""{"kind":"creature","parts":[${ball()}]}""")
        assertEquals(Gait.WALK, land.nature.gait)
        assertEquals(Temper.CALM, land.nature.temper)
        assertEquals(Voice.NONE, land.nature.voice)
        val sea = parsed("""{"kind":"creature","parts":[${ball()}],"world":{"setting":"underwater"}}""")
        assertEquals(Gait.SWIM, sea.nature.gait)
    }

    @Test
    fun fierceTemperParsesAndRoars() {
        val d = parsed("""{"kind":"creature","parts":[${ball()}],"nature":{"temper":"fierce","voice":"roar","gait":"walk"}}""")
        assertEquals(Temper.FIERCE, d.nature.temper)
        assertEquals(Voice.ROAR, d.nature.voice)
        assertEquals(Gait.WALK, d.nature.gait)
    }

    @Test
    fun anythingThatIsNotACreatureStaysStillByDefault() {
        for (kind in listOf("object", "landscape", "abstract")) {
            val d = parsed("""{"kind":"$kind","parts":[${ball()}]}""")
            assertEquals(kind, Gait.NONE, d.nature.gait)
            assertFalse(d.nature.moves)
        }
    }

    @Test
    fun theLightBelongsToTheHour() {
        fun light(mood: String, asked: String) =
            parsed("""{"kind":"creature","parts":[${ball()}],"world":{"mood":"$mood","light":"$asked"}}""").world.light
        for (asked in listOf("sun", "moon", "none")) {
            for (mood in listOf("dawn", "noon", "dusk")) assertEquals("$mood $asked", SkyLight.SUN, light(mood, asked))
            assertEquals("night $asked", SkyLight.MOON, light("night", asked))
        }
        assertEquals(SkyLight.NONE, light("storm", "none"))
        assertEquals(SkyLight.MOON, light("snow", "moon"))
    }
}
