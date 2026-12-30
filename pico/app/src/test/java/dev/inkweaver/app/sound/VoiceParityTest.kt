package dev.inkweaver.app.sound

import dev.inkweaver.app.form.ChoiceStrokes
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
import dev.inkweaver.app.paint.CreatureLife
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class VoiceParityTest {
    private val seed = kotlin.random.Random.nextLong()

    /**
     * The resource holds what the trunk did (commit 6dec54cd), written by this same [row] before any change. A thing
     * must still do exactly that. A living being differs only in what was wanted: always an animal call, one call as
     * it appears, and its sign.
     */
    @Test
    fun thingsKeepTheTrunkAndLivingBeingsDifferOnlyAsWanted() {
        val trunk = javaClass.getResource("/sound/trunk-voices.txt")!!.readText().trim().lines()
            .associate { it.substringBefore(": ") to it.substringAfter(": ") }
        assertEquals(TRUNK_ROWS, trunk.size)
        val table = StringBuilder()
        val wrong = ArrayList<String>()
        for (family in VoiceFamily.entries) for (living in listOf(true, false)) for (size in listOf(0.2f, 0.5f, 0.85f)) {
            for (legs in listOf(0, 4)) {
                val key = "$family ${if (living) "living" else "thing"} $size $legs"
                val now = row(family, living, size, legs)
                table.append("$key: $now\n")
                val event = now.substringAfter("event=").substringBefore(' ')
                val old = trunk[key]
                val wanted = when {
                    living -> {
                        // An animal call the trunk already had stays the same one.
                        val kept = old?.substringAfter("event=")?.substringBefore(' ')?.takeIf { it.startsWith("VOICE_") }
                        val call = kept ?: VoiceSounds.eventFor(family)?.name?.takeIf { it.startsWith("VOICE_") } ?: event
                        if (!call.startsWith("VOICE_")) "an animal call"
                        else "event=$call opens=yes near=yes touch=yes idle=yes sign=yes"
                    }
                    // The four new animal families have no trunk row: a thing given one behaves like any sounding thing.
                    else -> old ?: "event=VOICE_${family.name} opens=yes near=yes touch=yes idle=yes sign=no"
                }
                if (now != wanted) wrong += "$key: $now, wanted $wanted"
            }
        }
        java.io.File("build/voice-parity.txt").writeText(table.toString())
        assertTrue("seed=$seed, ${wrong.size} rows differ:\n" + wrong.take(12).joinToString("\n"), wrong.isEmpty())
    }

    /**
     * The mouth at a touch, against what the trunk did (same commit, written by this same [mouth]). A thing and a
     * being with an animal voice of its own move it exactly as before. A being that was given a call by us has a
     * longer mouth where its call is longer, but never opens it less, later or shorter than the trunk did.
     */
    @Test
    fun theMouthKeepsTheTrunkAndIsNeverLessForAChosenCall() {
        val trunk = javaClass.getResource("/sound/trunk-mouths.txt")!!.readText().trim().lines()
            .associate { it.substringBefore(": ") to it.substringAfter(": ") }
        assertEquals(TRUNK_ROWS, trunk.size)
        fun numbers(row: String) = row.split(' ').map { it.substringAfter('=').toInt() }
        val plainTrunk = listOf(VoiceFamily.NONE, VoiceFamily.BELL, VoiceFamily.WOOD, VoiceFamily.STRING, VoiceFamily.WATER, VoiceFamily.WIND)
        val table = StringBuilder()
        val wrong = ArrayList<String>()
        for (family in VoiceFamily.entries) for (living in listOf(true, false)) for (size in listOf(0.2f, 0.5f, 0.85f)) {
            for (legs in listOf(0, 4)) {
                val key = "$family ${if (living) "living" else "thing"} $size $legs"
                val now = mouth(family, living, size, legs, seed)
                table.append("$key: $now\n")
                // A family the trunk did not have is held against the trunk's plain call of the same being.
                val old = trunk[key] ?: trunk.getValue("NONE ${if (living) "living" else "thing"} $size $legs")
                val (peak, opensAt, until) = numbers(now)
                val (oldPeak, oldOpensAt, oldUntil) = numbers(old)
                val holds = if (living && (family in plainTrunk || key !in trunk)) {
                    peak >= oldPeak - 1 && opensAt <= oldOpensAt && until >= oldUntil
                } else now == old || key !in trunk
                if (!holds) wrong += "$key: $now, trunk $old"
            }
        }
        java.io.File("build/mouth-parity.txt").writeText(table.toString())
        assertTrue("seed=$seed, ${wrong.size} rows differ:\n" + wrong.take(12).joinToString("\n"), wrong.isEmpty())
    }

    /** A hand on it while it still calls at the opening of the world: the mouth opens again at once. */
    @Test
    fun aTouchDuringTheOpeningCallOpensTheMouth() {
        for (family in VoiceFamily.entries) for (size in listOf(0.2f, 0.5f, 0.85f)) for (legs in listOf(0, 4)) {
            val life = CreatureLife(design(family, true, size, call = false), radius = 0.4f, obstacles = emptyList(), seed = seed, legCount = legs)
            life.firstSeen = true
            var time = 0f
            fun frame() { time += MOUTH_STEP; life.advance(time, floatArrayOf(0f, 1.6f, 6f)) }
            repeat(20) { frame() }
            life.forwardTouch(Any(), 0f, FAR)
            var peak = 0f
            repeat(15) { frame(); peak = maxOf(peak, life.mouthOpen) }
            assertTrue("seed=$seed $family $size $legs: peak=$peak", peak >= 0.4f)
        }
    }

    /** A second touch at any frame of a call must not pull the mouth under the curve that was already open. */
    @Test
    fun aTouchAtAnyFrameNeverDropsBelowTheCallThatWasAlreadyOpen() {
        val wrong = ArrayList<String>()
        for (family in VoiceFamily.entries) {
            holdsThroughATouch(family, opening = true, wrong)
            holdsThroughATouch(family, opening = false, wrong)
            if (wrong.size >= 8) break
        }
        assertTrue("seed=$seed\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** The mouth at a touch stays on or above the trunk's curve at the same elapsed time, for every family. */
    @Test
    fun everyFamilyStaysAtLeastOnTheTrunkCurve() {
        val wrong = ArrayList<String>()
        for (family in VoiceFamily.entries) for (living in listOf(true, false)) for (size in listOf(0.2f, 0.5f, 0.85f)) {
            val life = CreatureLife(design(family, living, size, call = false), radius = 0.4f, obstacles = emptyList(), seed = seed, legCount = 0)
            var time = 0f
            fun frame() { time += MOUTH_STEP; life.advance(time, FAR) }
            repeat(300) { frame() }
            life.forwardTouch(Any(), 0f, FAR)
            var elapsed = 0f
            for (i in 1..160) {
                frame()
                elapsed += MOUTH_STEP
                val floor = trunkOpen(family, size, elapsed)
                if (life.mouthOpen + 1e-4f < floor) {
                    wrong += "$family living=$living size=$size frame=$i mouth=${life.mouthOpen} trunk=$floor"
                    break
                }
            }
            if (wrong.size >= 8) break
        }
        assertTrue("seed=$seed\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test
    fun angerNeverGivesAThingAnAnimalCall() {
        for (family in listOf(VoiceFamily.WATER, VoiceFamily.WIND, VoiceFamily.BELL, VoiceFamily.WOOD, VoiceFamily.STRING)) {
            val layers = VoiceSounds.compose(LifeVoice(family), 0.5f, 1f, null, Feeling.ANGRY)
            assertTrue("$family", layers.isNotEmpty() && layers.none { it.cue.event.name.startsWith("VOICE_") })
        }
    }

    /** A sign without strokes is an empty mesh, and the headset closes the app when it is uploaded. */
    @Test
    fun everyCallSignHasAPicture() {
        for (family in VoiceFamily.entries) {
            val word = VoiceSounds.of(LifeVoice(family)).word ?: continue
            assertTrue("$family $word", !ChoiceStrokes.of(word).isNullOrEmpty())
        }
    }

    private fun row(family: VoiceFamily, living: Boolean, size: Float, legs: Int): String {
        val design = design(family, living, size, call = false)
        fun fresh() = Run(CreatureLife(design, radius = 0.4f, obstacles = emptyList(), seed = seed, legCount = legs))
        val first = fresh()
        val event = VoiceSounds.callCue(first.life.voice, first.life.size, 1f)?.event
        first.calls(FAR, 1f)
        // Worlds show a being for the first time as they open.
        val opening = fresh().apply { life.firstSeen = true; life.comesNearer = true }
        val opens = opening.calls(floatArrayOf(0f, 1.6f, 6f), 1f)
        val near = first.calls(floatArrayOf(first.life.offsetX, 1.6f, first.life.offsetZ + 1f), 1f)
        val touched = fresh().let { it.calls(FAR, 1f); it.life.forwardTouch(Any(), 0f, FAR); it.calls(FAR, 0.2f) }
        val idle = fresh().let { it.calls(FAR, 1f); it.calls(FAR, SoundTuning.IDLE_CALL_GAP_SEC * 2f) }
        val asked = design(family, living, size, call = true)
        val taken = Run(CreatureLife(asked, radius = 0.4f, obstacles = emptyList(), seed = seed, legCount = legs))
        taken.calls(FAR, 1f)
        val sign = choicesOf(asked, taken.life.canMove && CreatureLife.isAlive(asked), taken.life.call)
            .find { it.step?.action == LifeAction.CALL }
        val signSounds = if (sign == null) false else { taken.life.choose(sign.step); taken.calls(FAR, 1f) }
        fun yes(b: Boolean) = if (b) "yes" else "no"
        return "event=$event opens=${yes(opens)} near=${yes(near)} touch=${yes(touched)} idle=${yes(idle)} sign=${yes(signSounds)}"
    }

    /** How the mouth takes a touch: how far it opens, when it is half open, and how long it stays open. */
    private fun mouth(family: VoiceFamily, living: Boolean, size: Float, legs: Int, seed: Long): String {
        val life = CreatureLife(design(family, living, size, call = false), radius = 0.4f, obstacles = emptyList(), seed = seed, legCount = legs)
        var time = 0f
        fun frame() { time += MOUTH_STEP; life.advance(time, FAR) }
        repeat(300) { frame() }
        life.forwardTouch(Any(), 0f, FAR)
        var peak = 0f
        var half = -1
        var open = 0
        for (i in 1..200) {
            frame()
            if (life.mouthOpen > peak) peak = life.mouthOpen
            if (half < 0 && life.mouthOpen >= 0.4f) half = i
            if (life.mouthOpen > 0f) open = i
        }
        return "peak=${(peak * 100).toInt()} opensAt=${half * 10} until=${open * 10}"
    }

    private class Run(val life: CreatureLife) {
        private var time = 0f
        fun calls(head: FloatArray, seconds: Float): Boolean {
            var called = false
            var left = seconds
            while (left > 0f) {
                time += STEP
                left -= STEP
                if (life.advance(time, head)) called = true
            }
            return called
        }
    }

    private fun holdsThroughATouch(family: VoiceFamily, opening: Boolean, wrong: MutableList<String>) {
        fun life(): CreatureLife {
            val made = CreatureLife(design(family, true, 0.5f, call = false), radius = 0.4f, obstacles = emptyList(), seed = seed, legCount = 0)
            if (opening) made.firstSeen = true
            return made
        }
        fun settle(made: CreatureLife, time: Float): Float {
            if (opening) return time
            var t = time
            repeat(8) { t += 0.05f; made.advance(t, FAR) }
            made.forwardTouch(Any(), 0f, FAR)
            return t
        }
        val frames = 160
        val base = FloatArray(frames)
        val solo = life()
        var time = settle(solo, 0f)
        for (i in 0 until frames) {
            time += MOUTH_STEP
            solo.advance(time, FAR)
            base[i] = solo.mouthOpen
        }
        val first = base.indexOfFirst { it > 1e-4f }
        val last = base.indexOfLast { it > 1e-4f }
        if (first < 0) {
            wrong += "$family opening=$opening never opened"
            return
        }
        for (touchAt in first..last) {
            val touched = life()
            var t = settle(touched, 0f)
            for (i in 0 until frames) {
                if (i == touchAt) touched.forwardTouch(Any(), 0f, FAR)
                t += MOUTH_STEP
                touched.advance(t, FAR)
                if (i >= touchAt && touched.mouthOpen + 1e-4f < base[i]) {
                    wrong += "$family opening=$opening touch=$touchAt frame=$i mouth=${touched.mouthOpen} was=${base[i]}"
                    return
                }
            }
        }
    }

    /** The trunk's mouth (6dec54cd): family pace, plain speed where that trunk had no sound, one envelope. */
    private fun trunkOpen(family: VoiceFamily, size: Float, elapsed: Float): Float {
        val (base, pulses) = when (family) {
            VoiceFamily.CHIRP, VoiceFamily.SQUEAK -> 0.50f to 2
            VoiceFamily.BARK -> 0.46f to 2
            VoiceFamily.MEOW, VoiceFamily.HISS, VoiceFamily.NEIGH -> 0.72f to 1
            VoiceFamily.ROAR, VoiceFamily.GROWL, VoiceFamily.MOO -> 0.94f to 1
            else -> 0.58f to 1
        }
        val known = when (family) {
            VoiceFamily.GRUNT, VoiceFamily.BLEAT, VoiceFamily.CROAK, VoiceFamily.SONG -> null
            else -> VoiceSounds.callCue(LifeVoice(family), size, 1f)
        }
        val speed = (known?.speed ?: 1f).coerceIn(0.6f, 1.8f)
        val duration = (base / speed).coerceIn(0.32f, 1.35f)
        if (elapsed <= 0f || elapsed >= duration) return 0f
        val u = elapsed / duration
        val attack = ((u / 0.14f).coerceIn(0f, 1f)).let { it * it * (3f - 2f * it) }
        val release = (((1f - u) / 0.22f).coerceIn(0f, 1f)).let { it * it * (3f - 2f * it) }
        val carrier = if (pulses == 2) {
            0.52f + 0.48f * abs(sin(u * 2f * PI.toFloat()))
        } else {
            0.82f + 0.18f * sin(u * PI.toFloat())
        }
        return attack * release * carrier
    }

    private fun design(family: VoiceFamily, living: Boolean, size: Float, call: Boolean) = FormDesign(
        name = "being",
        story = "",
        kind = if (living) DesignKind.CREATURE else DesignKind.OBJECT,
        viewDistance = null,
        skin = Skin(SkinPattern.NONE, 0, 0, 0f),
        parts = emptyList(),
        details = emptyList(),
        world = WorldPlan(Mood.DAWN, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList()),
        nature = Nature(Temper.CALM, Voice.NONE, if (living) Gait.WALK else Gait.FLY),
        life = LifePlan(size = size, voice = LifeVoice(family), touch = if (call) listOf(listOf(LifeStep(LifeAction.CALL))) else emptyList()),
    )

    private companion object {
        const val STEP = 0.05f
        const val MOUTH_STEP = 0.01f
        /** Fifteen families of the trunk, living or thing, three sizes, with and without legs. */
        const val TRUNK_ROWS = 180
        val FAR = floatArrayOf(30f, 1.6f, 30f)
    }
}
