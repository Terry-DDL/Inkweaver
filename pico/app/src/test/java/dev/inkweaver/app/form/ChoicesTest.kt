package dev.inkweaver.app.form

import dev.inkweaver.app.TestSeed
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChoicesTest {
    private val ANY_BEING = listOf("Come closer", "Spin")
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

        val choices = choicesOf(withLife(plan), canMove = true)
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
        val choices = choicesOf(withLife(plan, tag = "leaf"), canMove = false)
        assertEquals(listOf("Turn", "Shed petals"), choices.map { it.word })
        assertSame(leafTurn, choices[0].rule)
        assertSame(petalRule, choices[1].rule)

        val still = LifePlan(near = listOf(LifeStep(LifeAction.BUBBLES), LifeStep(LifeAction.SPIN)))
        assertEquals(listOf("Blow bubbles"), choicesOf(withLife(still), canMove = false).map { it.word })
    }

    @Test
    fun aLivingThingThatSaysNothingOfItselfStillAnswersTheHand() {
        val quiet = LifePlan(
            idle = listOf(LifeStep(LifeAction.LOOK), LifeStep(LifeAction.WAIT), LifeStep(LifeAction.CALL), LifeStep(LifeAction.HOP, strength = 0f)),
            rules = listOf(ActRule(ActWhen.TOUCH, ActKind.STEP), ActRule(ActWhen.TOUCH, ActKind.LIGHT)),
        )
        for (life in listOf(quiet, null)) {
            assertEquals(ANY_BEING, choicesOf(withLife(life), canMove = true).map { it.word })
            assertTrue(choicesOf(withLife(life), canMove = false).isEmpty())
        }

        val emptyAnswer = madeUpHead(Random(seed.value)).dropLast(1) + ""","life":{}}"""
        val fallback = parsed(emptyAnswer)
        assertTrue(!fallback.life?.touch.isNullOrEmpty())
        assertEquals(ANY_BEING, choicesOf(fallback, canMove = true).map { it.word })
    }

    @Test
    fun flightNeedsTheAbilityToLeaveTheGroundOrDive() {
        val fly = LifeStep(LifeAction.FLY)
        val dive = LifeStep(LifeAction.DIVE)
        val plan = LifePlan(touch = listOf(listOf(fly, dive)), motion = MotionParams(), can = LifeCan())
        assertEquals(ANY_BEING, choicesOf(withLife(plan), canMove = true).map { it.word })

        val floating = LifePlan(
            touch = listOf(listOf(fly, dive)),
            motion = MotionParams(carry = MotionCarry.FLOAT),
            can = LifeCan(fly = 0.3f, dive = 0.6f),
        )
        assertSame(dive, choicesOf(withLife(floating), canMove = true).single().step)

        val flyer = LifePlan(touch = floating.touch, motion = floating.motion, can = LifeCan(fly = 0.8f))
        assertSame(fly, choicesOf(withLife(flyer), canMove = true).single().step)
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
            assertTrue(file.name, choicesOf(design, canMove = true).isNotEmpty())
            if (file.parentFile.name == "ai") {
                val canMove = design.life?.let { it.moves || it.motion != null || it.stature != null } == true
                val words = choicesOf(design, canMove).joinToString(" / ") { it.word }.ifEmpty { "none" }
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
            val design = FormDesign(base.name, base.story, base.kind, base.viewDistance, base.skin, base.parts, base.details, base.world, life = life)

            val canMove = rng.nextBoolean()
            val expected = if (canMove) primary else primary.filter { it === effect }
            val offered = choicesOf(design, canMove)
            if (canMove && expected.isEmpty()) assertEquals("Being $index", ANY_BEING, offered.map { it.word })
            else assertEquals("Being $index", expected, offered.map { it.step })
            assertChoices("Being $index", design, canMove)
        }
    }

    private fun assertChoices(name: String, design: FormDesign, canMove: Boolean) {
        val choices = choicesOf(design, canMove)
        assertEquals(name, choices, choicesOf(design, canMove))
        assertTrue(name, choices.size <= 3)
        assertEquals(name, choices.size, choices.map { it.word }.distinct().size)
        val life = design.life
        val steps = life?.let { it.touch.flatten() + it.near + it.trick + it.idle }.orEmpty()
        val rules = life?.rules.orEmpty()
        for (choice in choices) {
            assertTrue("$name: ${choice.word}", choice.word.matches(Regex("[A-Z][a-z]+( [a-z]+)?")))
            assertTrue(name, choices.map { it.word } == ANY_BEING || steps.any { it === choice.step } || rules.any { it === choice.rule })
        }
    }

    private fun withLife(life: LifePlan?, tag: String = ""): FormDesign {
        val base = parsed(madeUpHead(Random(seed.value)))
        base.parts.first().tag = tag
        return FormDesign(
            base.name, base.story, base.kind, base.viewDistance, base.skin, base.parts, base.details, base.world, life = life,
        )
    }
}
