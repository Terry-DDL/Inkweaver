package dev.inkweaver.app.form

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.sound.MountedVoice
import dev.inkweaver.app.sound.SoundEvent
import dev.inkweaver.app.sound.VoiceSounds
import java.io.File
import kotlin.random.Random
import dev.inkweaver.app.paint.CreatureLife
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChoicesTest {
    private val ANY_BEING = listOf("Come closer", "Spin")
    private val CALL_WORDS = setOf(
        "Meow", "Bark", "Sing", "Neigh", "Moo", "Roar", "Growl", "Hiss", "Squeak", "Bleat", "Croak", "Song", "Grunt",
    )
    @get:Rule val seed = TestSeed

    @Test
    fun touchRulesLeadAndLeaveRoomForDifferentEffects() {
        val lateLight = ActRule(ActWhen.NEAR, ActKind.LIGHT, amount = 0.7f)
        val turn = ActRule(ActWhen.AGAIN, ActKind.TURN, amount = 360f)
        val come = LifeStep(LifeAction.COME, far = 2f, speed = 2f)
        val glow = LifeStep(LifeAction.GLOW)
        val plan = LifePlan(
            rules = listOf(lateLight, turn),
            touch = listOf(listOf(LifeStep(LifeAction.WAIT), come, LifeStep(LifeAction.CIRCLE), LifeStep(LifeAction.SPIN), glow)),
        )

        val design = withLife(plan, kind = DesignKind.OBJECT)
        val choices = offered(design, canMove = true)
        assertEquals(listOf("Spin", "Come closer", "Shine"), choices.map { it.word })
        assertSame(turn, choices[0].rule)
        assertEquals(ActKind.TURN, choices[0].action)
        assertSame(come, choices[1].step)
        assertEquals(ActKind.STEP, choices[1].action)
        assertSame(glow, choices[2].step)
    }

    @Test
    fun stationarySubjectsKeepTheirEffectsAndExplicitPartTurn() {
        val bodyTurn = ActRule(ActWhen.TOUCH, ActKind.TURN, amount = 90f)
        val slide = ActRule(ActWhen.TOUCH, ActKind.SLIDE, target = "leaf", amount = 0.3f)
        val leafTurn = ActRule(ActWhen.TOUCH, ActKind.TURN, target = "leaf", amount = 70f)
        val petalRule = ActRule(ActWhen.AGAIN, ActKind.STEP, step = LifeAction.PETALS)
        val plan = LifePlan(
            rules = listOf(bodyTurn, slide, leafTurn, petalRule),
            touch = listOf(listOf(LifeStep(LifeAction.COME), LifeStep(LifeAction.SWAY))),
        )
        val leaf = withLife(plan, tag = "leaf", kind = DesignKind.OBJECT)
        val choices = offered(leaf, canMove = false)
        assertEquals(listOf("Turn", "Shed petals"), choices.map { it.word })
        assertSame(leafTurn, choices[0].rule)
        assertSame(petalRule, choices[1].rule)

        val still = LifePlan(near = listOf(LifeStep(LifeAction.BUBBLES), LifeStep(LifeAction.SPIN)))
        val bubbles = withLife(still, kind = DesignKind.OBJECT)
        assertEquals(listOf("Blow bubbles"), offered(bubbles, canMove = false).map { it.word })
    }

    @Test
    fun aLivingThingThatSaysNothingOfItselfStillAnswersTheHand() {
        val quiet = LifePlan(
            idle = listOf(LifeStep(LifeAction.LOOK), LifeStep(LifeAction.WAIT), LifeStep(LifeAction.CALL), LifeStep(LifeAction.HOP, strength = 0f)),
            rules = listOf(ActRule(ActWhen.TOUCH, ActKind.STEP), ActRule(ActWhen.TOUCH, ActKind.LIGHT)),
        )
        for (life in listOf(quiet, null)) {
            val moving = offered(withLife(life), canMove = true)
            assertEquals(ANY_BEING, moving.dropLast(1).map { it.word })
            assertEquals(LifeAction.CALL, moving.last().step?.action)
            assertEquals(listOf(LifeAction.CALL), offered(withLife(life), canMove = false).map { it.step?.action })
            assertTrue(offered(withLife(life, kind = DesignKind.OBJECT), canMove = false).isEmpty())
        }

        val emptyAnswer = madeUpHead(Random(seed.value)).dropLast(1) + ""","life":{}}"""
        val fallback = parsed(emptyAnswer)
        assertTrue(!fallback.life?.touch.isNullOrEmpty())
        val answered = offered(fallback, canMove = true)
        assertEquals(3, answered.size)
        assertEquals(ANY_BEING, answered.take(2).map { it.word })
        assertEquals(LifeAction.CALL, answered.last().step?.action)
        assertTrue(answered.last().word in CALL_WORDS)
    }

    @Test
    fun flightNeedsTheAbilityToLeaveTheGroundOrDive() {
        val fly = LifeStep(LifeAction.FLY)
        val dive = LifeStep(LifeAction.DIVE)
        val plan = LifePlan(touch = listOf(listOf(fly, dive)), motion = MotionParams(), can = LifeCan())
        val unanswered = offered(withLife(plan), canMove = true)
        assertEquals(3, unanswered.size)
        assertEquals(ANY_BEING, unanswered.take(2).map { it.word })
        assertEquals(LifeAction.CALL, unanswered.last().step?.action)
        assertTrue(unanswered.last().word in CALL_WORDS)

        val floating = LifePlan(
            touch = listOf(listOf(fly, dive)),
            motion = MotionParams(carry = MotionCarry.FLOAT),
            can = LifeCan(fly = 0.3f, dive = 0.6f),
        )
        val afloat = offered(withLife(floating), canMove = true)
        assertEquals(2, afloat.size)
        assertSame(dive, afloat[0].step)
        assertEquals(LifeAction.CALL, afloat[1].step?.action)

        val flyer = LifePlan(touch = floating.touch, motion = floating.motion, can = LifeCan(fly = 0.8f))
        val flying = offered(withLife(flyer), canMove = true)
        assertEquals(2, flying.size)
        assertSame(fly, flying[0].step)
        assertEquals(LifeAction.CALL, flying[1].step?.action)
    }

    @Test
    fun storedAnswersOnlyOfferTheirOwnBehavior() {
        val resources = File("src/test/resources")
        check(resources.isDirectory)
        val answers = resources.walkTopDown().filter { it.isFile && it.extension == "json" }.sortedBy { it.path }
        var count = 0
        for (file in answers) {
            val reply = file.readText()
            val raw = JsonReader(reply).read() as? Map<*, *> ?: continue
            if ("kind" !in raw) continue
            val design = parsed(reply)
            val subjects = listOf(design) + design.others
            for (subject in subjects) {
                assertChoices(file.name, subject, canMove = false)
                assertChoices(file.name, subject, canMove = true)
            }
            assertTrue(file.name, offered(design, canMove = true).isNotEmpty())
            if (file.parentFile.name == "ai") {
                val canMove = design.life?.let { it.moves || it.motion != null || it.stature != null } == true
                val words = offered(design, canMove).joinToString(" / ") { it.word }.ifEmpty { "none" }
                println("${file.nameWithoutExtension}: $words")
            }
            count++
        }
        assertTrue("Only $count stored answers found", count >= 100)
        println("Checked $count stored answers")
    }

    @Test
    fun twoHundredSeededBeingsOfferAtMostOneOfEachVisibleEffect() {
        val rng = Random(seed.value)
        repeat(200) { index ->
            val base = parsed(madeUpHead(rng))
            val travel = LifeStep(listOf(LifeAction.COME, LifeAction.HIDE, LifeAction.CIRCLE).random(rng), far = rng.nextFloat() + 1f)
            val body = LifeStep(listOf(LifeAction.SPIN, LifeAction.SWAY, LifeAction.NOD).random(rng))
            val effect = LifeStep(listOf(LifeAction.BUBBLES, LifeAction.PETALS, LifeAction.GLOW, LifeAction.MIST).random(rng))
            val primary = listOf(travel, body, effect).filter { rng.nextBoolean() }.shuffled(rng)
            val duplicates = primary.map { it.copy(secs = it.secs + 1f) }
            val life = LifePlan(touch = listOf(primary + duplicates), idle = listOf(LifeStep(LifeAction.WAIT)))
            val design = FormDesign(base.name, base.story, DesignKind.OBJECT, base.viewDistance, base.skin, base.parts, base.details, base.world, life = life)

            val canMove = rng.nextBoolean()
            val expected = if (canMove) primary else primary.filter { it === effect }
            val steps = offered(design, canMove)
            if (canMove && expected.isEmpty()) assertEquals("Being $index", ANY_BEING, steps.map { it.word })
            else assertEquals("Being $index", expected, steps.map { it.step })
            assertChoices("Being $index", design, canMove)
        }
    }

    private fun assertChoices(name: String, design: FormDesign, canMove: Boolean) {
        val choices = offered(design, canMove)
        assertEquals(name, choices, offered(design, canMove))
        assertTrue(name, choices.size <= 3)
        assertEquals(name, choices.size, choices.map { it.word }.distinct().size)
        val life = design.life
        val steps = life?.let { it.touch.flatten() + it.near + it.trick + it.idle }.orEmpty()
        val rules = life?.rules.orEmpty()
        for (choice in choices) {
            assertTrue("$name: ${choice.word}", choice.word.matches(Regex("[A-Z][a-z]+( [a-z]+)?")))
            val offered = choice.word in ANY_BEING || choice.step?.action == LifeAction.CALL ||
                steps.any { it === choice.step } || rules.any { it === choice.rule }
            assertTrue(name, offered)
        }
    }

    @Test
    fun everyLivingFamilyOffersItsCall() {
        val words = mapOf(
            VoiceFamily.MEOW to "Meow",
            VoiceFamily.BARK to "Bark",
            VoiceFamily.CHIRP to "Sing",
            VoiceFamily.NEIGH to "Neigh",
            VoiceFamily.MOO to "Moo",
            VoiceFamily.ROAR to "Roar",
            VoiceFamily.GROWL to "Growl",
            VoiceFamily.HISS to "Hiss",
            VoiceFamily.SQUEAK to "Squeak",
            VoiceFamily.GRUNT to "Grunt",
            VoiceFamily.BLEAT to "Bleat",
            VoiceFamily.CROAK to "Croak",
            VoiceFamily.SONG to "Song",
        )
        for ((family, word) in words) {
            val choices = offered(withLife(LifePlan(voice = LifeVoice(family))), canMove = false)
            assertTrue("$family", choices.size <= 3)
            assertTrue("$family $word", choices.any { it.word == word && it.step?.action == LifeAction.CALL })
        }
    }

    @Test
    fun aSelfMovingThingWithNoVoiceStillCalls() {
        val design = parsed(madeUpHead(Random(seed.value)))
        val choices = offered(design, canMove = true)
        assertTrue(choices.size <= 3)
        assertTrue(choices.any { it.step?.action == LifeAction.CALL && it.word in CALL_WORDS })

        val water = withLife(LifePlan(voice = LifeVoice(VoiceFamily.WATER), motion = MotionParams()))
        val wet = offered(water, canMove = false)
        assertTrue(wet.size <= 3)
        assertTrue(wet.any { it.word == "Croak" && it.step?.action == LifeAction.CALL })

        val still = withLife(LifePlan(voice = LifeVoice(VoiceFamily.NONE)))
        val winged = FormDesign(
            still.name, still.story, still.kind, still.viewDistance, still.skin, still.parts, still.details, still.world,
            nature = Nature(Temper.CALM, Voice.NONE, Gait.FLY),
            life = LifePlan(voice = LifeVoice(VoiceFamily.NONE)),
        )
        val song = offered(winged, canMove = false)
        assertTrue(song.size <= 3)
        assertTrue(song.any { it.word == "Sing" && it.step?.action == LifeAction.CALL })

        val still2 = withLife(LifePlan(voice = LifeVoice(VoiceFamily.WIND)))
        val chime = FormDesign(
            still2.name, still2.story, DesignKind.OBJECT, still2.viewDistance, still2.skin, still2.parts, still2.details,
            still2.world, nature = Nature(Temper.CALM, Voice.NONE, Gait.FLY), life = still2.life,
        )
        val breeze = offered(chime, canMove = true)
        assertTrue(breeze.none { it.step?.action == LifeAction.CALL })
    }

    @Test
    fun aLargeWaterBeingSingsAndASmallOneCroaksAndAHeavyBodyGrunts() {
        val big = LifeVoice(VoiceFamily.WATER)
        val song = VoiceSounds.resolve(big, 0.8f, 0, false, true, true)
        assertEquals(SoundEvent.VOICE_SONG, VoiceSounds.eventFor(song, 0.8f))
        assertEquals("Song", VoiceSounds.mount(big, 0.8f, 0, false, true, true).word)

        val small = LifeVoice(VoiceFamily.WATER)
        val croak = VoiceSounds.resolve(small, 0.4f, 0, false, true, true)
        assertEquals(SoundEvent.VOICE_CROAK, VoiceSounds.eventFor(croak, 0.4f))
        assertEquals("Croak", VoiceSounds.mount(small, 0.4f, 0, false, true, true).word)

        val heavy = LifeVoice(legs = 4)
        val grunt = VoiceSounds.resolve(heavy, 0.6f, 4, false, false, true)
        assertEquals(SoundEvent.VOICE_GRUNT, VoiceSounds.eventFor(grunt, 0.45f))
        assertEquals("Grunt", VoiceSounds.mount(heavy, 0.6f, 4, false, false, true).word)
        val bleat = VoiceSounds.resolve(LifeVoice(legs = 4), 0.45f, 4, false, false, true)
        assertEquals(SoundEvent.VOICE_BLEAT, VoiceSounds.eventFor(bleat, 0.6f))
    }

    @Test
    fun aFourLeggedBeingWithoutALegCountUsesTheCallItStandsWith() {
        val design = withLife(LifePlan(size = 0.50f, motion = MotionParams(), voice = LifeVoice()))
        assertEquals(null, design.declaredLegs)
        val heard = VoiceSounds.resolve(LifeVoice(), 0.50f, 4, false, false, true)
        // Four legs at this size bleat. Zero legs at this size growl. The sign must follow the standing body.
        assertEquals(SoundEvent.VOICE_BLEAT, VoiceSounds.eventFor(heard, 0.50f))
        assertEquals(SoundEvent.VOICE_GROWL, VoiceSounds.eventFor(VoiceSounds.resolve(LifeVoice(), 0.50f, 0, false, false, true), 0.50f))
        val sign = choicesOf(design, canMove = true, VoiceSounds.of(heard))
        assertTrue(sign.any { it.word == "Bleat" && it.step?.action == LifeAction.CALL })
        assertTrue(sign.none { it.word == "Growl" })
    }

    @Test
    fun aChoiceThatAlreadyUsesTheCallWordStillInvokesTheVoice() {
        val design = withLife(LifePlan(voice = LifeVoice(VoiceFamily.ROAR)))
        val offered = withCall(listOf(Choice("Roar", step = LifeStep(LifeAction.SPIN))), mounted(design))
        assertTrue(offered.any { it.word == "Roar" && it.step?.action == LifeAction.CALL })
        assertTrue(offered.any { it.word == "Spin" && it.step?.action == LifeAction.SPIN })
    }

    @Test
    fun theSignTheMouthAndTheSoundReadTheSameStoredCall() {
        val design = withLife(LifePlan(size = 0.70f, motion = MotionParams(), voice = LifeVoice()))
        val stored = VoiceSounds.resolve(LifeVoice(), 0.50f, 4, false, false, true)
        val sign = choicesOf(design, canMove = true, VoiceSounds.of(stored))
        assertTrue(sign.any { it.word == "Bleat" && it.step?.action == LifeAction.CALL })
        assertEquals(SoundEvent.VOICE_BLEAT, VoiceSounds.callCue(stored, 0.70f)?.event)
        assertEquals(SoundEvent.VOICE_BLEAT, VoiceSounds.eventFor(stored, 0.70f))
    }

    @Test
    fun anExistingCallTakesTheWordOfTheResolvedVoice() {
        val design = withLife(LifePlan(size = 0.70f, motion = MotionParams(), voice = LifeVoice()))
        val heard = VoiceSounds.resolve(LifeVoice(), 0.50f, 4, false, false, true)
        val offered = withCall(listOf(Choice("Growl", step = LifeStep(LifeAction.CALL))), VoiceSounds.of(heard))
        assertTrue(offered.any { it.word == "Bleat" && it.step?.action == LifeAction.CALL })
        assertTrue(offered.none { it.word == "Growl" })
    }

    @Test
    fun aStoutFourLeggedBodyGruntsAtEitherSize() {
        val small = VoiceSounds.resolve(LifeVoice(), 0.50f, 4, false, false, true, thickOverLength = 0.6f, legOverLength = 0.3f)
        val large = VoiceSounds.resolve(LifeVoice(), 0.70f, 4, false, false, true, thickOverLength = 0.6f, legOverLength = 0.3f)
        assertEquals(SoundEvent.VOICE_GRUNT, VoiceSounds.eventFor(small, 0.50f))
        assertEquals(SoundEvent.VOICE_GRUNT, VoiceSounds.eventFor(large, 0.70f))
        assertEquals("Grunt", VoiceSounds.mount(LifeVoice(), 0.50f, 4, false, false, true, 0.6f, 0.3f).word)
        assertEquals("Grunt", VoiceSounds.mount(LifeVoice(), 0.70f, 4, false, false, true, 0.6f, 0.3f).word)
        val slim = VoiceSounds.resolve(LifeVoice(), 0.50f, 4, false, false, true)
        assertEquals(SoundEvent.VOICE_BLEAT, VoiceSounds.eventFor(slim, 0.50f))
        val tall = VoiceSounds.resolve(LifeVoice(), 0.70f, 4, false, false, true)
        assertEquals(SoundEvent.VOICE_ROAR, VoiceSounds.eventFor(tall, 0.70f))
        val authored = VoiceSounds.resolve(LifeVoice(VoiceFamily.GRUNT), 0.50f, 0, false, false, true)
        assertEquals(SoundEvent.VOICE_GRUNT, VoiceSounds.eventFor(authored, 0.70f))
        val wet = VoiceSounds.resolve(LifeVoice(VoiceFamily.WATER), 0.8f, 4, false, true, true, 0.6f, 0.3f)
        assertEquals(SoundEvent.VOICE_SONG, VoiceSounds.eventFor(wet, 0.5f))
        val winged = VoiceSounds.resolve(LifeVoice(), 0.50f, 4, true, false, true, 0.6f, 0.3f)
        assertEquals(SoundEvent.VOICE_BIRD, VoiceSounds.eventFor(winged, 0.70f))
    }

    @Test
    fun legsLeftOutOfTheAnswerUseTheBodyThatWasDrawn() {
        for (size in floatArrayOf(0.50f, 0.70f)) {
            val stout = withParts(LifePlan(size = size, motion = MotionParams(), voice = LifeVoice()), stoutParts())
            val choices = offered(stout, canMove = true)
            assertTrue("$size grunts", choices.any { it.word == "Grunt" && it.step?.action == LifeAction.CALL })
        }
        val longLegs = withParts(LifePlan(size = 0.50f, motion = MotionParams(), voice = LifeVoice()), longLeggedParts())
        val bleat = offered(longLegs, canMove = true)
        assertTrue(bleat.any { it.word == "Bleat" && it.step?.action == LifeAction.CALL })
        assertTrue(bleat.none { it.word == "Grunt" })
    }

    @Test
    fun anotherActionKeepsItsPlaceWhenItSharesTheCallWord() {
        val design = withLife(LifePlan(voice = LifeVoice(VoiceFamily.ROAR)))
        val offered = withCall(
            listOf(
                Choice("Come closer", step = LifeStep(LifeAction.COME, far = 1.6f)),
                Choice("Roar", step = LifeStep(LifeAction.SPIN)),
                Choice("Shine", step = LifeStep(LifeAction.GLOW)),
            ),
            mounted(design),
        )
        assertTrue(offered.any { it.word == "Roar" && it.step?.action == LifeAction.CALL })
        assertTrue(offered.any { it.step?.action == LifeAction.SPIN })
        assertTrue(offered.size <= 3)
        assertEquals(offered.size, offered.map { it.word }.distinct().size)
        assertTrue(offered.all { it.word.matches(Regex("[A-Z][a-z]+( [a-z]+)?")) })
    }

    private fun offered(design: FormDesign, canMove: Boolean) = choicesOf(design, canMove, mounted(design))

    /** The same inputs the old design fallback used, resolved once. */
    private fun mounted(design: FormDesign): MountedVoice {
        val life = design.life
        val voice = life?.voice ?: LifeVoice()
        val winged = design.nature.gait == Gait.FLY ||
            design.parts.any { it is Limb && it.move == PartMove.FLAP } ||
            design.details.any { it is Fan && it.move == PartMove.FLAP }
        val water = voice.family == VoiceFamily.WATER ||
            design.world.setting == Setting.WATER ||
            design.world.setting == Setting.UNDERWATER
        val body = VoiceSounds.proportions(design.parts)
        val legs = design.declaredLegs ?: body.legs
        return VoiceSounds.mount(
            voice, life?.size ?: 0.4f, legs, winged, water, CreatureLife.living(design), body.thickOverLength, body.legOverLength,
        )
    }

    private fun stoutParts(): List<Part> = listOf(
        Box(P3(0f, 0.75f, 0f), P3(0.70f, 0.32f, 0.40f), 0.2f, 0f, 0.05f, false),
        leg(0.35f, 0.20f, 0.55f), leg(-0.35f, 0.20f, 0.55f), leg(0.35f, -0.20f, 0.55f), leg(-0.35f, -0.20f, 0.55f),
    )

    private fun longLeggedParts(): List<Part> = listOf(
        Box(P3(0f, 1.40f, 0f), P3(1.00f, 0.55f, 0.45f), 0.2f, 0f, 0.05f, false),
        leg(0.40f, 0.20f, 1.20f), leg(-0.40f, 0.20f, 1.20f), leg(0.40f, -0.20f, 1.20f), leg(-0.40f, -0.20f, 1.20f),
    )

    private fun leg(x: Float, z: Float, hip: Float) = Limb(
        floatArrayOf(x, hip, z, 0.06f, x, 0.05f, z, 0.05f),
        0.02f, false, PartMove.STEP,
    )

    private fun withParts(life: LifePlan, parts: List<Part>): FormDesign {
        val base = withLife(life)
        return FormDesign(
            base.name, base.story, base.kind, base.viewDistance, base.skin, parts, base.details, base.world, life = life,
        )
    }

    private fun withLife(life: LifePlan?, tag: String = "", kind: DesignKind = DesignKind.CREATURE): FormDesign {
        val base = parsed(madeUpHead(Random(seed.value)))
        base.parts.first().tag = tag
        return FormDesign(
            base.name, base.story, kind, base.viewDistance, base.skin, base.parts, base.details, base.world, life = life,
        )
    }
}
