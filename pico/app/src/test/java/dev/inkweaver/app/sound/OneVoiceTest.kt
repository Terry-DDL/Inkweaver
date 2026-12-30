package dev.inkweaver.app.sound

import dev.inkweaver.app.form.Choice
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Gait
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.LifeVoice
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Nature
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.Temper
import dev.inkweaver.app.form.Voice
import dev.inkweaver.app.form.VoiceFamily
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.choicesOf
import dev.inkweaver.app.form.withCall
import dev.inkweaver.app.paint.CreatureLife
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One resolved voice for every family. The sign word, the sound that plays, and the strength passed on
 * come from that voice for the first being and for the second.
 */
class OneVoiceTest {
    private enum class Label { RIGHT, WRONG, NONE }

    @Test
    fun everyFamilySmallAndLargeWithAndWithoutLegsAgreesOnWordSoundAndStrength() {
        for (family in VoiceFamily.entries) {
            for (size in floatArrayOf(0.2f, 0.85f)) {
                for (legs in intArrayOf(0, 4)) {
                    for (label in Label.entries) {
                        agree(family, size, legs, label, seed = 1L)
                        agree(family, size, legs, label, seed = 2L)
                    }
                }
            }
        }
    }

    private fun agree(family: VoiceFamily, size: Float, legs: Int, label: Label, seed: Long) {
        val design = design(family, size)
        val life = CreatureLife(design, radius = 0.4f, obstacles = emptyList(), seed = seed, legCount = legs)
        val heard = life.call
        val event = heard.event
        val word = heard.word
        val offers = heard.offersItself
        val written = when (label) {
            Label.RIGHT -> word ?: "Growl"
            Label.WRONG -> if (word == "Growl") "Bleat" else "Growl"
            Label.NONE -> null
        }
        val base = if (written == null) emptyList() else listOf(Choice(written, step = LifeStep(LifeAction.CALL)))
        val signs = withCall(base, heard)
        val onSign = signs.find { it.step?.action == LifeAction.CALL }
        val alive = CreatureLife.isAlive(design)
        val listed = choicesOf(design, life.canMove && alive, heard).find { it.step?.action == LifeAction.CALL }
        val listedAgain = choicesOf(design, life.canMove && alive, life.call).find { it.step?.action == LifeAction.CALL }
        val head = floatArrayOf(5f, 1.6f, 5f)
        life.forwardTouch(Any(), 0f, head)
        val called = life.advance(0f, head)
        val played = if (called) VoiceSounds.callCue(heard.voice, life.size, life.lastCallGainScale)?.event else null
        val passed = if (called) life.lastCallGainScale else Float.NaN
        val where = "$family size=$size legs=$legs $label seed=$seed"
        assertEquals(where, listed?.word, listedAgain?.word)
        if (event == null) {
            assertNull(where, onSign)
            assertNull(where, listed)
            assertTrue(where, !called)
            assertTrue(where, passed.isNaN())
            assertNull(where, played)
        } else {
            assertTrue(where, called)
            assertEquals(where, event, played)
            assertEquals(where, 1f, passed)
            assertEquals(where, word, VoiceSounds.signWord(played!!))
            if (written != null || offers) {
                assertEquals(where, word, onSign?.word)
            } else {
                assertNull(where, onSign)
            }
            if (offers) assertEquals(where, word, listed?.word) else assertNull(where, listed)
        }
    }

    private fun design(family: VoiceFamily, size: Float) = FormDesign(
        name = "being",
        story = "",
        kind = DesignKind.CREATURE,
        viewDistance = null,
        skin = Skin(SkinPattern.NONE, 0, 0, 0f),
        parts = emptyList(),
        details = emptyList(),
        world = WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList()),
        nature = Nature(Temper.CALM, Voice.NONE, Gait.NONE),
        life = LifePlan(size = size, voice = LifeVoice(family)),
    )
}
