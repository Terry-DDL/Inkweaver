package dev.inkweaver.app.sound

import dev.inkweaver.app.content.Vec3
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.form.LifeVoice
import dev.inkweaver.app.form.SubjectMaterial
import dev.inkweaver.app.form.VoiceFamily
import dev.inkweaver.app.paint.CreatureLife
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.hypot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldSoundTest {

    private val originOffset = Vec3(0f, 0f, -7f)

    @Test
    fun planPointConvertsFromKitOriginToStageOrigin() {
        val point = PointSound(PointFile.WATER, x = 2f, y = 1.5f, z = 5f, gain = 0.5f)
        val stage = planPointToStage(point, originOffset)
        assertEquals(Vec3(2f, 1.5f, -2f), stage)
        // Distance from listener at (0, 0, HOME_Z = 7) in PaintedWorld matches distance from (0, 0, 0) in stage.
        val distInKit = hypot(hypot(point.x, 7f - point.z), point.y)
        val distInStage = hypot(hypot(stage.x, stage.z), stage.y)
        assertEquals(distInKit, distInStage, 1e-5f)
    }

    /** The calls of HomeStage and TransitionDriver as they stand, at 20 frames a second. */
    private class Way(val fake: FakeSoundBackend = FakeSoundBackend(), newWayIn: Boolean = true) {
        val sound = WorldSound(Vec3(0f, 0f, -7f), fake, kotlin.random.Random(5), newWayIn = newWayIn).also { it.preloadNow() }
        var sec = 0f
        private var tail = false
        private var bloomedAt: Float? = null
        private var sun = false
        val plan = SoundPlan(
            AmbientLoop.LAKE, listOf(PointSound(PointFile.WATER, 1f, 0f, 4f, 0.45f)),
            MiddleLoop.REEDS, listOf(SoundEvent.GUQIN_PHRASE, SoundEvent.FAR_BIRD),
        )

        fun seal() {
            sound.play(SoundEvent.SEAL_STRIKE)
            sound.onEnter()
            sound.play(SoundEvent.PAPER_WIND)
        }

        /** Runs until [until] seconds after the seal; the answer comes at [answer]. */
        fun run(until: Float, answer: Float, each: () -> Unit = {}) {
            while (sec < until - 1e-4f) {
                sec += 0.05f
                if (sec >= 2f) sound.setPlan(plan)
                if (!tail && bloomedAt == null && sec >= 6.2f) { tail = true; sound.play(SoundEvent.PAPER_WIND_TAIL) }
                if (bloomedAt == null && sec >= answer - 1e-4f) {
                    bloomedAt = sec
                    sound.onBloom()
                    sound.play(SoundEvent.COLOUR_COMES)
                }
                if (!sun && bloomedAt?.let { sec - it >= 2.46f } == true) { sun = true; sound.play(SoundEvent.SUN) }
                sound.tick(0.05f)
                each()
            }
        }

        /** Players of [name] that sound now; an event's player is labelled with the number of its variant. */
        fun sounding(name: String) = fake.controllers.count { it.label.removeSuffix("_0") == name && it.isPlaying }
    }

    @Test
    fun theWayInIsHeardInOrderWheneverTheAnswerComes() {
        for (answer in listOf(3f, 12f, 45f)) {
            val way = Way()
            way.seal()
            val first = HashMap<String, Float>()
            way.run(answer + 8f, answer) {
                for (c in way.fake.controllers) if (c.isPlaying) first.putIfAbsent(c.label.removeSuffix("_0"), way.sec)
                for (c in way.fake.controllers.groupBy { it.label }) assertTrue("${c.key} doubled", c.value.count { it.isPlaying } <= 1)
            }
            // Apart from the voice out there, nothing but the four sounds of the way.
            val events = way.fake.eventsPlayed - "ev_far_bird"
            val wait = if (answer > 6.2f) listOf("ev_way_wait") else emptyList()
            assertEquals("answer at $answer", listOf("ev_way_seal", "ev_way_paper") + wait + "ev_way_note", events)
            assertEquals(answer, first.getValue("ev_way_note"), 0.1f)
            // The paper and the breath have given way; the string rings on.
            assertEquals(0, way.sounding("ev_way_paper"))
            assertEquals(0, way.sounding("ev_way_wait"))
            // Near, then a voice out there, then the wide bed.
            val near = first.getValue("mid_reeds")
            val voice = first.keys.filter { it.startsWith("rare") || it.contains("far_bird") }.minOf { first.getValue(it) }
            val far = first.getValue("amb_lake")
            assertTrue("near $near voice $voice far $far", near - answer >= 0.8f && near < voice && voice < far)
            assertTrue("a second string over the first", first.keys.none { "guqin" in it })
            way.sound.release()
            way.fake.assertEverythingClosedOnce()
        }
    }

    @Test
    fun returnMidwayLeavesNothingOfTheWayIn() {
        for (at in listOf(0.4f, 3f, 6.5f, 12f, 13f, 15.5f)) {
            val way = Way()
            way.seal()
            way.run(at, answer = 12f)
            way.sound.onReturn()
            way.sound.play(SoundEvent.PAPER_UNWIND)
            way.run(at + 4f, answer = 999f)
            for (label in listOf("ev_way_paper", "ev_way_wait", "ev_way_note", "amb_lake", "mid_reeds", "pt_water")) {
                // The breath is asked for by the driver only while the way goes on; a test past that time asks too.
                if (label == "ev_way_wait" && at < 6.2f) continue
                assertEquals("$label after return at $at", 0, way.sounding(label))
            }
            way.sound.release()
            way.fake.assertEverythingClosedOnce()
        }
    }

    @Test
    fun aWayInThatFailsTakesItsPaperWithIt() {
        val way = Way()
        way.seal()
        way.run(3f, answer = 999f)
        way.sound.silenceWorld()
        assertEquals(0, way.sounding("ev_way_paper"))
    }

    @Test
    fun theOldSoundsComeBackWithTheSwitch() {
        val way = Way(newWayIn = false)
        way.seal()
        way.run(3.5f, answer = 3f)
        assertEquals(
            listOf("ev_seal_strike", "ev_enter", "ev_paper_wind", "ev_guqin_pluck", "ev_bloom", "ev_colour_comes"),
            way.fake.eventsPlayed,
        )
    }

    @Test
    fun enterBloomReturnFollowsRightOrder() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, newWayIn = false)
        sound.preloadNow()
        assertTrue(sound.isLoaded)
        val initialResources = sound.openResourceCount
        assertTrue(initialResources > 0)

        val plan = SoundPlan(
            ambient = AmbientLoop.MEADOW,
            points = listOf(PointSound(PointFile.WATER, 1f, 0f, 4f, 0.45f)),
        )

        // Enter plays only ENTER event; world loops wait for bloom.
        sound.onEnter()
        sound.setPlan(plan)
        assertEquals(listOf("ev_enter"), fake.eventsPlayed)
        assertEquals(null, sound.activeAmbientLoop)
        assertTrue(sound.activePointFiles.isEmpty())

        // Bloom starts ambient + points fading in and plays BLOOM.
        sound.onBloom()
        assertEquals(AmbientLoop.MEADOW, sound.activeAmbientLoop)
        assertEquals(setOf(PointFile.WATER), sound.activePointFiles)
        assertEquals(listOf("ev_enter", "ev_guqin_pluck", "ev_bloom"), fake.eventsPlayed)

        val amb = fake.controllerFor("amb_meadow")
        assertTrue(amb.isLooping)
        assertEquals(0f, amb.initialVolume, 1e-6f)
        assertEquals(listOf(SoundTuning.AMBIENT_VOLUME to SoundTuning.AMBIENT_FADE_IN_MS), amb.fades)

        val pt = fake.controllerFor("pt_water")
        assertTrue(pt.isLooping)
        assertEquals(Vec3(1f, 0f, -3f), pt.entity.pos)
        assertEquals(0.45f, pt.entity.volume, 1e-6f)
        assertEquals(listOf(SoundTuning.POINT_MASTER_GAIN to SoundTuning.POINT_FADE_IN_MS), pt.fades)

        // Return fades world loops out and plays RETURN.
        sound.onReturn()
        assertEquals(listOf("ev_enter", "ev_guqin_pluck", "ev_bloom", "ev_return"), fake.eventsPlayed)
        assertEquals(0f, amb.fades.last().first, 1e-6f)
        assertEquals(0f, pt.fades.last().first, 1e-6f)

        // Ticking past fade-out closes world controllers cleanly.
        sound.tick(2.0f)
        assertEquals(1, amb.stopCount)
        assertEquals(1, amb.closeCount)
        assertEquals(1, pt.stopCount)
        assertEquals(1, pt.closeCount)
        assertEquals(null, sound.activeAmbientLoop)
        assertTrue(sound.activePointFiles.isEmpty())

        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun theMiddleLayerFollowsAndSingleSoundsComeAndGo() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, kotlin.random.Random(3), newWayIn = false)
        sound.preloadNow()
        val plan = SoundPlan(
            AmbientLoop.STORM, listOf(PointSound(PointFile.WATER, 1f, 0f, 4f, 0.4f)),
            MiddleLoop.RAIN, listOf(SoundEvent.THUNDER, SoundEvent.GUST),
        )
        sound.onEnter()
        sound.setPlan(plan)
        sound.onBloom()
        assertEquals(null, sound.activeMiddleLoop)
        // The fake never finishes a sound by itself: end the one-shots of the change.
        fake.controllers.filter { it.label.startsWith("ev_") }.forEach { it.isPlaying = false }
        var most = 0
        var single = 0
        repeat(1200) {
            sound.tick(0.05f)
            most = maxOf(most, sound.activePlayerCount)
            single = maxOf(single, sound.openMotionCount)
        }
        assertEquals(MiddleLoop.RAIN, sound.activeMiddleLoop)
        assertTrue("no single sound came", single > 0)
        assertTrue("players $most", most <= SoundTuning.MAX_ACTIVE_PLAYERS)

        sound.setForeground(false)
        assertEquals(0, sound.openMotionCount)
        sound.setForeground(true)
        sound.onReturn()
        sound.tick(5f)
        assertEquals(null, sound.activeMiddleLoop)
        repeat(1200) { sound.tick(0.05f) }
        assertEquals(0, sound.openMotionCount)
        sound.release()
        fake.assertEverythingClosedOnce()
    }

    /**
     * The crab of 20261224-231638 over one minute: opening, coming near, a double tap and a stroke.
     * Each of those calls, and every other call in the minute, starts one living voice.
     */
    @Test
    fun oneBeingSoundsOnceForOpeningNearDoubleTapAndStroke() {
        val text = javaClass.classLoader!!.getResourceAsStream("form/owner-crab.json")!!.bufferedReader().readText()
        val design = (DesignParser.parse(text) as DesignResult.Success).design
        val life = CreatureLife(design, radius = 0.5f, obstacles = emptyList(), seed = 17L, legCount = 6).also { it.firstSeen = true }
        val temper = design.effectiveLife().effectiveTemper()
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, kotlin.random.Random(5), newWayIn = false)
        sound.preloadNow()
        sound.setPlan(SoundPlan(AmbientLoop.MEADOW, emptyList(), traits = VoiceTraits(life.material, temper)))

        data class Call(val sec: Float, val gain: Float)
        val calls = ArrayList<Call>()
        val dt = 1f / 60f
        var sec = 0f
        var tapped = 0
        var stroked = false
        val tapAt = floatArrayOf(10f, 10.25f)
        val strokeAt = 20f
        while (sec < 60f - 1e-4f) {
            val head = if (sec < 4f) floatArrayOf(30f, 1.6f, 0f) else floatArrayOf(life.offsetX + 0.4f, 1.6f, life.offsetZ)
            if (tapped < tapAt.size && sec >= tapAt[tapped]) {
                life.touch(sec, life.offsetX, life.offsetZ)
                tapped++
            }
            if (!stroked && sec >= strokeAt) {
                assertTrue(life.stroke(life.offsetX, life.offsetZ))
                assertTrue(life.stroke(life.offsetX, life.offsetZ))
                stroked = true
            }
            val mark = fake.infos.size
            val called = life.advance(sec, head)
            if (called) {
                sound.playSubjectVoice(life.voice, life.size, life.lastCallGainScale, Vec3(life.offsetX, life.offsetY, life.offsetZ))
            }
            sound.tick(dt)
            val voices = fake.infos.drop(mark).filter { it.startsWith("sound_motion ") && "label=mot_voice_" in it }
            if (called) {
                assertEquals("one voice at $sec $voices", 1, voices.size)
                assertTrue("croak at $sec ${voices.single()}", "label=mot_voice_croak" in voices.single())
                calls += Call(sec, life.lastCallGainScale)
            } else {
                assertTrue("voice without a call at $sec $voices", voices.isEmpty())
            }
            sec += dt
        }
        sound.release()

        assertEquals("opening", 1, calls.count { it.sec < 1f && it.gain > 0.9f })
        assertTrue("near ${calls.map { it.gain }}", calls.any { it.gain in 0.60f..0.64f })
        assertEquals("double tap", 2, calls.count { c -> tapAt.any { t -> c.sec >= t && c.sec < t + 0.05f } && c.gain > 0.9f })
        assertEquals("after stroke", 1, calls.count { it.sec in (strokeAt + 1.5f)..(strokeAt + 2.4f) && it.gain > 0.9f })
    }

    @Test
    fun everyFamilyHasFourFeelingsAndAnyMaterial() {
        for (family in VoiceFamily.entries) for (material in SubjectMaterial.entries + null) {
            val calls = Feeling.entries.map { VoiceSounds.compose(LifeVoice(family, 0.3f), 0.6f, 1f, material, it) }
            if (family == VoiceFamily.NONE) {
                assertTrue(calls.all { it.isEmpty() })
                continue
            }
            assertEquals("$family $material feelings sound alike", Feeling.entries.size, calls.toSet().size)
            for (layer in calls.flatten()) {
                assertTrue(layer.cue.speed in SoundTuning.PITCH_MIN..SoundTuning.PITCH_MAX)
                assertTrue(layer.cue.volume in 0f..0.85f)
            }
        }
        assertEquals(Feeling.CALM, VoiceSounds.feelingFor(LifeTemper(anger = 1f), SoundTuning.IDLE_CALL_GAIN))
        assertEquals(Feeling.ANGRY, VoiceSounds.feelingFor(LifeTemper(anger = 0.8f), 1f))
        assertEquals(Feeling.AFRAID, VoiceSounds.feelingFor(LifeTemper(fear = 0.9f, curiosity = 0.1f), 1f))
        assertEquals(Feeling.CURIOUS, VoiceSounds.feelingFor(LifeTemper(), 1f))
    }

    @Test
    fun aCallOfSeveralPartsStaysWithinThePlayersAndEndsOnReturn() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, kotlin.random.Random(5), newWayIn = false)
        sound.preloadNow()
        sound.setPlan(SoundPlan(AmbientLoop.MEADOW, emptyList(), traits = VoiceTraits(SubjectMaterial.WOOD, LifeTemper(fear = 0.9f, curiosity = 0.1f))))
        sound.onBloom()
        fake.controllers.filter { it.label.startsWith("ev_") }.forEach { it.isPlaying = false }

        sound.playSubjectVoice(LifeVoice(VoiceFamily.SQUEAK), 0.2f, 1f, Vec3(0f, 0f, 0f))
        assertEquals("voice and material", 2, sound.openMotionCount)
        repeat(12) { sound.tick(0.05f) }
        assertEquals("two more calls", 4, sound.openMotionCount)
        assertTrue(sound.activePlayerCount <= SoundTuning.MAX_ACTIVE_PLAYERS)

        sound.playSubjectVoice(LifeVoice(VoiceFamily.SQUEAK), 0.2f, 1f, Vec3(0f, 0f, 0f))
        sound.onReturn()
        repeat(40) { sound.tick(0.05f) }
        assertEquals(0, sound.openMotionCount)
        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun aLivingCallIsCountedOnceInsideSevenMetres() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, kotlin.random.Random(5), newWayIn = false)
        sound.preloadNow()
        sound.setPlan(SoundPlan(AmbientLoop.MEADOW, emptyList()))
        sound.onBloom()
        fake.controllers.filter { it.label.startsWith("ev_") }.forEach { it.isPlaying = false }

        sound.playSubjectVoice(LifeVoice(VoiceFamily.ROAR), 1f, 1f, Vec3(1f, 0f, 0f))
        val entity = fake.entities.last { it.name.contains("voice_roar") }
        assertEquals(1f, entity.volume, 0.001f)
        assertEquals(SoundTuning.CALL_SOUND_RADIUS, entity.radius, 0.001f)
        val ctrl = fake.controllers.last { it.label.startsWith("ev_voice_roar") }
        val line = fake.infos.last { it.contains("voice_roar") }
        val logged = Regex("vol=([0-9.]+)").find(line)!!.groupValues[1].toFloat()
        assertEquals(ctrl.volume, logged, 0.02f)

        sound.playMotionSound(SoundCue(SoundEvent.CHIME, 0.4f, 1f), Vec3(0f, 0f, 0f))
        val chime = fake.entities.last { it.name.contains("chime") }
        assertEquals(0.4f, chime.volume, 0.001f)
        assertEquals(0f, chime.radius, 0.001f)
        sound.release()
    }

    @Test
    fun aCallIsNotCutBeforeItsEndAtTheSlowestSpeed() {
        val events = SoundEvent.entries.filter { it.name.startsWith("VOICE_") }
            .sortedByDescending { longestVoiceSeconds(it) }
        for (event in events) {
            val file = longestVoiceSeconds(event)
            val speed = SoundTuning.PITCH_MIN
            val fake = FakeSoundBackend()
            val sound = WorldSound(originOffset, fake, kotlin.random.Random(5), newWayIn = false)
            sound.preloadNow()
            sound.setPlan(SoundPlan(AmbientLoop.MEADOW, emptyList()))
            sound.onBloom()
            fake.controllers.filter { it.label.startsWith("ev_") }.forEach { it.isPlaying = false }
            sound.playMotionSound(SoundCue(event, 0.5f, speed), Vec3(0f, 0f, 0f), voice = true)
            val openAt = file / speed - 0.05f
            var t = 0f
            while (t + 0.05f < openAt) {
                sound.tick(0.05f)
                t += 0.05f
            }
            sound.tick(openAt - t)
            assertTrue("$event still open at $openAt (file $file)", sound.openMotionCount > 0)
            if (file / speed + 0.15f > 1.2f) {
                sound.tick(0.25f)
                assertEquals("$event closed after its end", 0, sound.openMotionCount)
            }
            sound.release()
        }
    }

    @Test
    fun aLongerReportedDurationHoldsTheVoicePastTheTable() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, kotlin.random.Random(5), newWayIn = false)
        sound.preloadNow()
        sound.setPlan(SoundPlan(AmbientLoop.MEADOW, emptyList()))
        sound.onBloom()
        fake.controllers.filter { it.label.startsWith("ev_") }.forEach { it.isPlaying = false }
        fake.voiceDurationMs = 2_000L
        sound.playMotionSound(SoundCue(SoundEvent.VOICE_GRUNT, 0.5f, 1f), Vec3(0f, 0f, 0f), voice = true)
        sound.tick(1.4f)
        assertTrue(sound.openMotionCount > 0)
        sound.tick(0.9f)
        assertEquals(0, sound.openMotionCount)
        sound.release()
    }

    @Test
    fun aSlowGrowlStaysWhenEveryPlayerIsTaken() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, kotlin.random.Random(5), newWayIn = false)
        sound.preloadNow()
        sound.setPlan(SoundPlan(AmbientLoop.MEADOW, emptyList()))
        sound.onBloom()
        fake.controllers.filter { it.label.startsWith("ev_") }.forEach { it.isPlaying = false }

        sound.playMotionSound(SoundCue(SoundEvent.VOICE_GROWL, 0.5f, SoundTuning.PITCH_MIN), Vec3(0f, 0f, 0f), voice = true)
        val growl = fake.controllers.last { it.label.contains("voice_growl") }
        growl.isPlaying = false
        var added = 0
        while (sound.activePlayerCount < SoundTuning.MAX_ACTIVE_PLAYERS && added < 16) {
            sound.playMotionSound(SoundCue(SoundEvent.CHIME, 0.3f, 1f), Vec3(1f, 0f, 0f))
            added++
        }
        assertTrue("players ${sound.activePlayerCount}", sound.activePlayerCount >= SoundTuning.MAX_ACTIVE_PLAYERS)
        sound.playMotionSound(SoundCue(SoundEvent.CHIME, 0.3f, 1f), Vec3(2f, 0f, 0f))
        assertEquals(0, growl.stopCount)
        sound.tick(0.05f)
        assertEquals(0, growl.stopCount)
        assertTrue(sound.openMotionCount > 0)
        sound.release()
    }

    /** Longest variant of [event], from the file header. Not from the player under test. */
    private fun longestVoiceSeconds(event: SoundEvent): Float {
        var best = 0f
        for (path in event.files) {
            val bytes = File("src/main/assets/$path").readBytes()
            fun u16(o: Int) = (bytes[o].toInt() and 0xff) or ((bytes[o + 1].toInt() and 0xff) shl 8)
            fun u32(o: Int) = u16(o).toLong() or (u16(o + 2).toLong() shl 16)
            var p = 12
            var rate = 24000
            var data = 0
            while (p + 8 <= bytes.size) {
                val id = String(bytes, p, 4)
                val size = u32(p + 4).toInt()
                val body = p + 8
                when (id) {
                    "fmt " -> rate = u32(body + 4).toInt()
                    "data" -> data = size
                }
                p = body + size + (size and 1)
            }
            val seconds = (data / 2f) / rate
            if (seconds > best) best = seconds
        }
        return best
    }

    @Test
    fun brushNeverOverlapsItself() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, newWayIn = false)
        sound.preloadNow()

        sound.play(SoundEvent.BRUSH)
        val first = fake.controllers.single()
        assertTrue(first.isPlaying)

        // The next stroke takes another variant and ends the first one.
        sound.play(SoundEvent.BRUSH)
        val second = fake.controllers.last()
        assertFalse(first.isPlaying)
        assertEquals(1, first.closeCount)
        assertTrue(second.isPlaying)
        assertTrue(first.label != second.label)
        assertEquals(1, sound.openControllerCount)

        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun handoverWithSameLoopContinuesWithoutBreak() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, newWayIn = false)
        sound.preloadNow()

        val first = SoundPlan(AmbientLoop.MEADOW, listOf(PointSound(PointFile.RUSTLE, 1f, 0f, 3f, 0.3f)))
        val second = SoundPlan(AmbientLoop.MEADOW, listOf(PointSound(PointFile.RUSTLE, -2f, 0.5f, 2f, 0.35f)))

        sound.onEnter()
        sound.setPlan(first)
        sound.onBloom()
        val amb = fake.controllerFor("amb_meadow")
        val pt = fake.controllerFor("pt_rustle")

        sound.onWorldCommitted(second)
        // Same ambient loop: no stop, no restart, no extra fade.
        assertEquals(1, amb.playCount)
        assertEquals(0, amb.stopCount)
        assertEquals(0, amb.closeCount)
        assertEquals(1, amb.fades.size)
        // Same point file: repositioned and gain updated in place, still 1 controller.
        assertEquals(Vec3(-2f, 0.5f, -5f), pt.entity.pos)
        assertEquals(0.35f, pt.entity.volume, 1e-6f)
        assertEquals(1, pt.playCount)
        assertEquals(0, pt.closeCount)

        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun handoverLandToSeaCrossFadesLoopsAndPoints() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, newWayIn = false)
        sound.preloadNow()

        val land = SoundPlan(AmbientLoop.MEADOW, listOf(PointSound(PointFile.RUSTLE, 0f, 0f, 2f, 0.3f)))
        val sea = SoundPlan(AmbientLoop.DEEP_WATER, listOf(PointSound(PointFile.DEEP, 1f, 0f, 1f, 0.5f)))

        sound.onEnter()
        sound.setPlan(land)
        sound.onBloom()
        val meadow = fake.controllerFor("amb_meadow")
        val rustle = fake.controllerFor("pt_rustle")

        sound.onWorldCommitted(sea)
        assertEquals(AmbientLoop.DEEP_WATER, sound.activeAmbientLoop)
        assertEquals(setOf(PointFile.DEEP), sound.activePointFiles)

        val deep = fake.controllerFor("amb_deep_water")
        val deepPt = fake.controllerFor("pt_deep")
        assertEquals(0f to SoundTuning.CROSSFADE_MS, meadow.fades.last())
        assertEquals(SoundTuning.AMBIENT_VOLUME to SoundTuning.CROSSFADE_MS, deep.fades.last())
        assertEquals(0f to SoundTuning.CROSSFADE_MS, rustle.fades.last())
        assertEquals(SoundTuning.POINT_MASTER_GAIN to SoundTuning.CROSSFADE_MS, deepPt.fades.last())

        // After cross-fade ends, old controllers are closed; new stay open.
        sound.tick(SoundTuning.CROSSFADE_MS / 1000f + 0.1f)
        assertEquals(1, meadow.closeCount)
        assertEquals(1, rustle.closeCount)
        assertEquals(0, deep.closeCount)
        assertEquals(0, deepPt.closeCount)

        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun handoverToSilenceFadesOutOldLoop() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, newWayIn = false)
        sound.preloadNow()

        sound.onEnter()
        sound.setPlan(SoundPlan(AmbientLoop.MEADOW, emptyList()))
        sound.onBloom()
        val meadow = fake.controllerFor("amb_meadow")

        sound.onWorldCommitted(SoundPlan(AmbientLoop.SILENCE, emptyList()))
        assertEquals(null, sound.activeAmbientLoop)
        sound.tick(SoundTuning.CROSSFADE_MS / 1000f + 0.1f)
        assertEquals(1, meadow.closeCount)

        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun rapidBackToBackHandoverKeepsOneControllerPerResource() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, newWayIn = false)
        sound.preloadNow()

        val meadowPlan = SoundPlan(AmbientLoop.MEADOW, emptyList())
        val seaPlan = SoundPlan(AmbientLoop.DEEP_WATER, emptyList())

        sound.onEnter()
        sound.setPlan(meadowPlan)
        sound.onBloom()
        val firstMeadow = fake.controllerFor("amb_meadow")

        sound.onWorldCommitted(seaPlan)
        // Before CROSSFADE_MS completes, switch back to MEADOW.
        sound.onWorldCommitted(meadowPlan)

        // First meadow controller must be closed before the new one starts.
        assertEquals(1, firstMeadow.closeCount)
        assertEquals(AmbientLoop.MEADOW, sound.activeAmbientLoop)

        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun returnAndResetInEveryPhaseLeaveNothingBehind() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, newWayIn = false)
        sound.preloadNow()
        val plan = SoundPlan(AmbientLoop.LAKE, listOf(PointSound(PointFile.WATER, 0f, 0f, 3f, 0.4f)))

        // Return during ENTERING_BUILD (before bloom).
        sound.onEnter()
        sound.setPlan(plan)
        sound.onReturn()
        sound.silenceWorld()
        assertEquals(null, sound.activeAmbientLoop)
        assertTrue(sound.activePointFiles.isEmpty())

        // Reset during BLOOMING follows the same return path (fades out, plays RETURN, then cleans up).
        sound.onEnter()
        sound.setPlan(plan)
        sound.onBloom()
        sound.onReturn()
        sound.silenceWorld()
        assertEquals(null, sound.activeAmbientLoop)
        assertTrue(sound.activePointFiles.isEmpty())

        // Second Enter right after Return leaves no lingering loop.
        sound.onEnter()
        sound.setPlan(plan)
        sound.onBloom()
        sound.onReturn()
        sound.onEnter()
        sound.setPlan(SoundPlan(AmbientLoop.SAND, emptyList()))
        sound.onBloom()
        assertEquals(AmbientLoop.SAND, sound.activeAmbientLoop)
        assertTrue(sound.activePointFiles.isEmpty())

        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun missingOrBrokenFileLogsOnceAndDoesNotBreakOtherSounds() {
        val fake = FakeSoundBackend(failingPaths = setOf("audio/meadow.wav", "audio/brush_1.wav"))
        val sound = WorldSound(originOffset, fake, newWayIn = false)
        sound.preloadNow()

        // Should have warning lines for the failed meadow ambient, meadow point, and brush_1.
        assertTrue(fake.warnings.any { "audio/meadow.wav" in it })
        assertTrue(fake.warnings.any { "audio/brush_1.wav" in it })

        // Playing missing ambient is silent; lake still works; brush still works via remaining 2 files.
        sound.onEnter()
        sound.setPlan(SoundPlan(AmbientLoop.MEADOW, emptyList()))
        sound.onBloom()
        assertEquals(null, sound.activeAmbientLoop)

        sound.onEnter()
        sound.setPlan(SoundPlan(AmbientLoop.LAKE, emptyList()))
        sound.onBloom()
        assertEquals(AmbientLoop.LAKE, sound.activeAmbientLoop)

        sound.play(SoundEvent.BRUSH)
        assertTrue(fake.eventsPlayed.contains("ev_brush"))

        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun backgroundSilencesAndForegroundResumes() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, newWayIn = false)
        sound.preloadNow()

        sound.onEnter()
        sound.setPlan(SoundPlan(AmbientLoop.SNOW, listOf(PointSound(PointFile.CHIME, 1f, 1f, 4f, 0.3f))))
        sound.onBloom()
        val amb = fake.controllerFor("amb_snow")
        val pt = fake.controllerFor("pt_chime")

        sound.setForeground(false)
        assertEquals(1, amb.pauseCount)
        assertEquals(1, pt.pauseCount)
        // Events are ignored while in background.
        val beforeCount = fake.eventsPlayed.size
        sound.play(SoundEvent.CHIME)
        assertEquals(beforeCount, fake.eventsPlayed.size)

        sound.setForeground(true)
        assertEquals(1, amb.resumeCount)
        assertEquals(1, pt.resumeCount)

        // Committing a new world while backgrounded retires the old loop and starts the new one on resume.
        sound.setForeground(false)
        sound.onWorldCommitted(SoundPlan(AmbientLoop.DEEP_WATER, emptyList()))
        assertEquals(1, amb.closeCount)
        assertEquals(1, pt.closeCount)
        sound.setForeground(true)
        assertEquals(AmbientLoop.DEEP_WATER, sound.activeAmbientLoop)
        assertTrue(sound.activePointFiles.isEmpty())

        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun fiveCyclesStayFlatAndReleaseClosesEverythingExactlyOnce() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, newWayIn = false)
        sound.preloadNow()
        val resCount = sound.openResourceCount

        val plan = SoundPlan(AmbientLoop.MEADOW, listOf(PointSound(PointFile.WATER, 0f, 0f, 3f, 0.4f)))
        repeat(5) {
            sound.onEnter()
            sound.setPlan(plan)
            sound.onBloom()
            sound.onReturn()
            sound.silenceWorld()
            assertEquals(resCount, sound.openResourceCount)
            assertEquals(null, sound.activeAmbientLoop)
            assertTrue(sound.activePointFiles.isEmpty())
        }

        // Idempotent double release closes every resource, controller, and entity exactly once.
        sound.release()
        sound.release()
        assertEquals(0, sound.openControllerCount)
        assertEquals(0, sound.openResourceCount)
        fake.assertEverythingClosedOnce()
        // Calls after release are safe no-ops.
        sound.onEnter()
        sound.setPlan(plan)
        sound.onBloom()
        sound.play(SoundEvent.BRUSH)
        assertEquals(0, sound.openControllerCount)
    }

    @Test
    fun lateLoadAfterBloomStartsActiveWorldLoops() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, newWayIn = false)
        val plan = SoundPlan(AmbientLoop.MEADOW, listOf(PointSound(PointFile.WATER, 1f, 0f, 4f, 0.45f)))

        // World blooms before files finish loading.
        sound.onEnter()
        sound.setPlan(plan)
        sound.onBloom()
        assertEquals(null, sound.activeAmbientLoop)
        assertTrue(sound.activePointFiles.isEmpty())

        // Once loading completes while still in front, loops start automatically.
        sound.preloadNow()
        assertEquals(AmbientLoop.MEADOW, sound.activeAmbientLoop)
        assertEquals(setOf(PointFile.WATER), sound.activePointFiles)
        assertEquals(listOf(SoundTuning.AMBIENT_VOLUME to SoundTuning.AMBIENT_FADE_IN_MS), fake.controllerFor("amb_meadow").fades)
        assertEquals(listOf(SoundTuning.POINT_MASTER_GAIN to SoundTuning.POINT_FADE_IN_MS), fake.controllerFor("pt_water").fades)

        sound.release()
        fake.assertEverythingClosedOnce()
    }

    // ---- Music (IW-222) ----

    private fun musicSound(
        fake: FakeSoundBackend,
        table: Map<MusicPlace, MusicPiece> = CROSS_FADED,
        seed: Int = 1,
    ) = WorldSound(originOffset, fake, kotlin.random.Random(seed), table, newWayIn = false).also { it.preloadNow() }

    private fun musicPlan(mood: dev.inkweaver.app.form.Mood = dev.inkweaver.app.form.Mood.NOON, rare: List<SoundEvent> = emptyList()) =
        SoundPlan(AmbientLoop.MEADOW, emptyList(), MiddleLoop.NONE, rare, mood = mood)

    private fun ticks(sound: WorldSound, fake: FakeSoundBackend, seconds: Float, each: (WorldSound) -> Unit = {}) {
        repeat((seconds / 0.05f).toInt()) {
            fake.controllers.forEach { it.advance(50) }
            sound.tick(0.05f)
            each(sound)
        }
    }

    @Test
    fun theDeskPieceBeginsTwoSecondsAfterThePaperOpensAndGivesWayToAStroke() {
        val fake = FakeSoundBackend()
        val sound = musicSound(fake)
        ticks(sound, fake, 5f)
        assertEquals("nothing before the paper has opened", 0, sound.musicPlayerCount)
        sound.setPaperOpen(true)
        ticks(sound, fake, 1.8f)
        assertEquals(0, sound.musicPlayerCount)
        ticks(sound, fake, 0.4f)
        assertEquals(MusicPiece.LOTUS_POND, sound.activeMusicPiece)
        assertEquals(1, sound.musicPlayerCount)
        val c = fake.controllerFor("mus_lotus_pond_0")
        assertEquals(0f, c.initialVolume, 1e-6f)
        assertEquals(SoundTuning.MUSIC_DESK_LEVEL to SoundTuning.MUSIC_FADE_IN_MS, c.fades.last())
        assertFalse("never loud", SoundTuning.MUSIC_DESK_LEVEL > 0.3f)
        sound.setStroking(true)
        assertEquals(SoundTuning.MUSIC_DESK_LEVEL * SoundTuning.MUSIC_STROKE_FACTOR, c.fades.last().first, 1e-6f)
        sound.setStroking(false)
        assertEquals(SoundTuning.MUSIC_DESK_LEVEL, c.fades.last().first, 1e-6f)
        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun theWholeWayKeepsOnePieceInTheAirAndTheDeskPieceResumesWhereItWas() {
        val fake = FakeSoundBackend()
        val sound = musicSound(fake)
        sound.setPaperOpen(true)
        ticks(sound, fake, 12f)
        val desk = fake.controllerFor("mus_lotus_pond_0")
        assertEquals(1, desk.playCount)
        // Enter: the desk's piece sinks away and is paused; the wait has no music.
        sound.onEnter()
        sound.setPaperOpen(false)
        sound.setPlan(musicPlan(dev.inkweaver.app.form.Mood.STORM, listOf(SoundEvent.GUQIN_PHRASE)))
        ticks(sound, fake, 3f)
        assertEquals(1, desk.playCount)
        // Gone with the thud, so that nothing fills the silence after it.
        assertEquals(0f to SoundTuning.MUSIC_SEAL_FADE_MS, desk.fades.last())
        assertFalse(desk.isPlaying)
        assertEquals(null, sound.activeMusicPiece)
        // Colour: the desk piece goes out first, then silence, then the world's piece (here the stand-in).
        sound.onBloom()
        // The fake never finishes a sound by itself: end the one-shots of the change.
        fake.controllers.filter { it.label.startsWith("ev_") }.forEach { it.isPlaying = false }
        var most = 0
        var standIn = 0
        var phrases = 0
        ticks(sound, fake, 150f) { sound ->
            most = maxOf(most, sound.musicPieceCount)
            if (sound.activeMusicPiece == MusicPiece.STAND_IN) standIn++
            phrases = fake.infos.count { it.startsWith("sound_motion label=music_guqin_phrase") }
        }
        assertTrue("never two pieces at once", most <= 1)
        assertTrue("the stand-in never sounded", standIn > 0)
        assertTrue("the stand-in made $phrases phrases in 150 s", phrases in 2..8)
        assertEquals("the rare phrases keep quiet over the music", 0, fake.infos.count { it.startsWith("sound_motion label=rare_guqin_phrase") })
        assertEquals("the desk piece was paused, not closed", 1, desk.pauseCount)
        assertEquals(0, desk.closeCount)
        // Return: the desk piece continues, not from the beginning.
        sound.onReturn()
        ticks(sound, fake, 4f)
        assertEquals("not yet: the paper is not back", 0, sound.musicPlayerCount)
        sound.setPaperOpen(true)
        ticks(sound, fake, 2.5f)
        assertEquals(1, sound.musicPlayerCount)
        assertEquals(1, desk.resumeCount)
        assertEquals("not started again", 1, desk.playCount)
        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun aSharedPieceSwellsIntoTheWorldWithoutARestartAndLevelsFollowTheMoodAndACall() {
        val fake = FakeSoundBackend()
        val table = MusicPlace.entries.associateWith { MusicPiece.LOTUS_POND }
        val sound = musicSound(fake, table)
        sound.setPaperOpen(true)
        ticks(sound, fake, 3f)
        val c = fake.controllerFor("mus_lotus_pond_0")
        sound.onEnter()
        sound.setPlan(musicPlan(dev.inkweaver.app.form.Mood.STORM))
        sound.onBloom()
        ticks(sound, fake, 3f)
        assertEquals(1, c.playCount)
        val storm = SoundTuning.MUSIC_WORLD_LEVEL * MusicPlan.moodFactor(dev.inkweaver.app.form.Mood.STORM)
        assertEquals(storm, c.fades.last().first, 1e-6f)
        sound.playMotionSound(SoundCue(SoundEvent.CHIME, 0.3f, 1f), Vec3(1f, 0f, 1f))
        assertEquals(storm * SoundTuning.MUSIC_STEP_BACK_FACTOR, c.fades.last().first, 1e-6f)
        ticks(sound, fake, SoundTuning.MUSIC_STEP_BACK_SEC + 0.5f)
        assertEquals("the music comes back", storm, c.fades.last().first, 1e-6f)
        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun aLoopCrossFadesAtTheJointWithTwoPlayersAndNeverGoesQuiet() {
        val fake = FakeSoundBackend()
        val sound = musicSound(fake)
        sound.setPaperOpen(true)
        var gap = false
        var longest = 0f
        var both = 0f
        ticks(sound, fake, 2.2f)
        ticks(sound, fake, 400f) {
            if (it.musicPlayerCount == 0) gap = true
            if (it.musicPlayerCount == 2) both += 0.05f else { longest = maxOf(longest, both); both = 0f }
            assertTrue("players ${it.musicPlayerCount}", it.musicPlayerCount in 1..2)
        }
        assertFalse("a gap at the joint", gap)
        val a = fake.controllerFor("mus_lotus_pond_0")
        val b = fake.controllerFor("mus_lotus_pond_1")
        assertTrue("the second player never came", b.playCount >= 1 && a.playCount >= 2)
        assertTrue("cross-fade $longest s", longest in 3.0f..4.2f)
        assertTrue(a.fades.any { it.first == 0f && it.second == SoundTuning.MUSIC_CROSSFADE_MS })
        assertTrue(b.fades.any { it.first > 0f && it.second == SoundTuning.MUSIC_CROSSFADE_MS })
        assertFalse(a.isLooping)
        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun aPieceWithARestIsPlayedToItsEndAndComesAgainAfterTheRest() {
        val fake = FakeSoundBackend()
        val sound = musicSound(fake, MusicPlan.PIECES)
        val piece = MusicPiece.GOLD_THREAD
        sound.setPaperOpen(true)
        ticks(sound, fake, 2.2f)
        val states = ArrayList<Int>()
        ticks(sound, fake, 3 * (piece.lengthSec + piece.restSec)) { states += it.musicPlayerCount }
        assertTrue("never two at once", states.all { it <= 1 })
        val runs = ArrayList<Pair<Int, Int>>()
        for (s in states) if (runs.lastOrNull()?.first == s) runs[runs.size - 1] = s to runs.last().second + 1 else runs += s to 1
        val rests = runs.filter { it.first == 0 }.map { it.second * 0.05f }
        val plays = runs.dropLast(1).filter { it.first == 1 }.map { it.second * 0.05f }
        assertTrue("rests $rests", rests.size >= 2 && rests.dropLast(1).all { it in piece.restSec - 1f..piece.restSec + 1f })
        assertTrue("plays $plays", plays.all { it in piece.lengthSec - 4f..piece.lengthSec + 1f })
        assertTrue("never faded out at its end", fake.controllers.filter { it.label.startsWith("mus_") }.flatMap { it.fades }.none { it.first == 0f })
        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun aLostPlayerOfAPieceWithARestComesBackAtOnce() {
        val fake = FakeSoundBackend()
        val sound = musicSound(fake, MusicPlan.PIECES)
        sound.setPaperOpen(true)
        ticks(sound, fake, 10f)
        fake.controllerFor("mus_gold_thread_0").lost = true
        ticks(sound, fake, 0.3f)
        assertEquals(1, sound.musicPlayerCount)
        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun theWorldHasNoMusicAndTheDeskGoesOnWhereItWas() {
        val fake = FakeSoundBackend()
        val sound = musicSound(fake, MusicPlan.PIECES)
        sound.setPaperOpen(true)
        ticks(sound, fake, 10f)
        val desk = fake.controllerFor("mus_gold_thread_0")
        sound.onEnter()
        sound.setPaperOpen(false)
        sound.setPlan(musicPlan())
        ticks(sound, fake, 5f)
        sound.onBloom()
        ticks(sound, fake, 90f) { assertEquals("music in the world", 0, it.musicPlayerCount) }
        sound.onReturn()
        sound.setPaperOpen(true)
        ticks(sound, fake, 3f)
        assertEquals(1, sound.musicPlayerCount)
        assertEquals(1, desk.playCount)
        assertEquals(1, desk.resumeCount)
        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun theMusicGoesQuietInTheBackgroundAndComesBack() {
        val fake = FakeSoundBackend()
        val sound = musicSound(fake)
        sound.setPaperOpen(true)
        ticks(sound, fake, 4f)
        sound.setForeground(false)
        assertEquals(0, sound.musicPlayerCount)
        ticks(sound, fake, 5f)
        sound.setForeground(true)
        assertEquals(1, sound.musicPlayerCount)
        assertEquals(1, fake.controllerFor("mus_lotus_pond_0").playCount)
        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun levelsAreSoftEverywhereAndOrderedAsTheBriefSays() {
        val moods = dev.inkweaver.app.form.Mood.entries + null
        for (place in MusicPlace.entries) for (m in moods) for (stroke in listOf(false, true)) for (back in listOf(false, true)) {
            val l = MusicPlan.level(place, m, stroke, back)
            assertTrue("$place $m $l", l in 0.05f..0.3f)
        }
        val desk = MusicPlan.level(MusicPlace.DESK, null, false, false)
        assertTrue(MusicPlan.level(MusicPlace.DESK, null, true, false) < desk)
        assertTrue(MusicPlan.level(MusicPlace.WAIT, null, false, false) < desk)
        val noon = MusicPlan.level(MusicPlace.WORLD, dev.inkweaver.app.form.Mood.NOON, false, false)
        assertTrue(MusicPlan.level(MusicPlace.WORLD, dev.inkweaver.app.form.Mood.STORM, false, false) < noon)
        assertTrue(MusicPlan.level(MusicPlace.WORLD, dev.inkweaver.app.form.Mood.NIGHT, false, false) < noon)
        assertTrue(MusicPlan.level(MusicPlace.WORLD, dev.inkweaver.app.form.Mood.NOON, false, true) < noon)
    }

    @Test
    fun essentialCuesPlayBeforeMusicLoadsAndAnExpiredCueIsDropped() = runBlocking {
        val musicLoading = CompletableDeferred<Unit>()
        val finishMusic = CountDownLatch(1)
        val fake = FakeSoundBackend(beforeLoad = { name ->
            if (name == "mus_gold_thread_0") {
                musicLoading.complete(Unit)
                check(finishMusic.await(5, TimeUnit.SECONDS))
            }
        })
        var now = 0L
        val sound = WorldSound(originOffset, fake, nanoTime = { now }, newWayIn = false)
        sound.play(SoundEvent.SEAL_STRIKE)
        val preload = async { sound.preload() }
        try {
            withTimeout(5000) { musicLoading.await() }
            assertFalse(sound.isLoaded)
            assertEquals(1, fake.eventsPlayed.count { it == "ev_seal_strike" })

            sound.setForeground(false)
            sound.play(SoundEvent.SEAL_STRIKE)
            now += 300_000_000L
            sound.setForeground(true)
            assertEquals(2, fake.eventsPlayed.count { it == "ev_seal_strike" })
            sound.onReturn()
            assertTrue(fake.controllers.any { it.label.startsWith("ev_seal_strike_") && it.isPlaying })

            sound.setForeground(false)
            sound.play(SoundEvent.SEAL_STRIKE)
            now += 301_000_000L
            sound.setForeground(true)
            assertEquals(2, fake.eventsPlayed.count { it == "ev_seal_strike" })
        } finally {
            preload.cancel()
            finishMusic.countDown()
            preload.cancelAndJoin()
            sound.release()
        }
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun cancellingPreloadClosesUnadoptedHandles() = runBlocking {
        val finishing = CompletableDeferred<Unit>()
        val finishLoad = CountDownLatch(1)
        val fake = FakeSoundBackend(beforeLoad = { name ->
            if (name == "mus_gold_thread_1") {
                finishing.complete(Unit)
                check(finishLoad.await(5, TimeUnit.SECONDS))
            }
        })
        val sound = WorldSound(originOffset, fake, newWayIn = false)
        val preload = async { sound.preload() }
        try {
            withTimeout(5000) { finishing.await() }
            preload.cancel()
        } finally {
            finishLoad.countDown()
            preload.cancelAndJoin()
        }
        assertFalse(sound.isLoaded)
        val musicAssets = fake.assets.filter { it.label.startsWith("mus_") }
        assertEquals(2, musicAssets.size)
        assertTrue(musicAssets.all { it.closeCount == 1 })
        sound.preload()
        assertTrue(sound.isLoaded)
        assertEquals(1, fake.assets.count { it.label == "ev_seal_strike_0" })
        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun aPartialMusicPairIsClosedBeforeRelease() {
        val fake = FakeSoundBackend(beforeLoad = { name -> check(name != "mus_lotus_pond_1") })
        val sound = musicSound(fake)
        assertEquals(1, fake.assets.single { it.label.startsWith("mus_") }.closeCount)
        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun lostLeadRecoversAndAFailedAlternateIsNotPreparedEveryFrame() {
        val fake = FakeSoundBackend()
        val sound = musicSound(fake)
        sound.setPaperOpen(true)
        ticks(sound, fake, 3f)
        val lost = fake.controllerFor("mus_lotus_pond_0")
        lost.lost = true
        ticks(sound, fake, 0.2f)
        assertEquals(1, lost.closeCount)
        assertEquals(1, sound.musicPlayerCount)

        val lead = fake.controllers.single { it.label.startsWith("mus_") && it.isPlaying }
        fake.rejectedLabel = if (lead.label.endsWith("_0")) "mus_lotus_pond_1" else "mus_lotus_pond_0"
        lead.positionMs = 61_000
        ticks(sound, fake, 1.25f)
        assertTrue("prepare attempts ${fake.rejectedPrepares}", fake.rejectedPrepares in 1..4)
        assertEquals(1, sound.musicPlayerCount)
        fake.rejectedLabel = null
        ticks(sound, fake, 1f)
        assertEquals(2, sound.musicPlayerCount)
        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun aLostPlayerWhilePausedMidCrossfadeResumesTheHealthyPlayer() {
        val fake = FakeSoundBackend()
        val sound = musicSound(fake)
        sound.setPaperOpen(true)
        ticks(sound, fake, 63f)
        assertEquals(2, sound.musicPlayerCount)
        val outgoing = fake.controllerFor("mus_lotus_pond_0")
        val incoming = fake.controllerFor("mus_lotus_pond_1")
        sound.setForeground(false)
        incoming.lost = true
        sound.setForeground(true)
        assertEquals(1, incoming.closeCount)
        assertTrue(outgoing.isPlaying)
        assertEquals(1, sound.musicPlayerCount)
        ticks(sound, fake, 5f) { assertTrue(it.musicPlayerCount > 0) }
        sound.release()
        fake.assertEverythingClosedOnce()
    }

    @Test
    fun tenVisitsPreserveTheDeskLevelAndCrossfadeBeforeTheRealEnd() {
        val fake = FakeSoundBackend()
        val sound = musicSound(fake)
        sound.setPaperOpen(true)
        ticks(sound, fake, 4f)
        repeat(10) { visit ->
            // The last visit starts the fade out while the two loop players overlap.
            if (visit == 9) {
                val lead = fake.controllers.single { it.label.startsWith("mus_") && it.isPlaying }
                lead.positionMs = 60_000
                ticks(sound, fake, 1f)
                assertEquals(2, sound.musicPlayerCount)
            }
            sound.onEnter()
            sound.setPaperOpen(false)
            // Both players are still on their short way out.
            ticks(sound, fake, 0.1f)
            if (visit == 9) assertEquals(2, sound.musicPlayerCount)
            ticks(sound, fake, 0.5f)
            sound.setPlan(musicPlan())
            sound.onBloom()
            ticks(sound, fake, 0.4f)
            sound.onReturn()
            ticks(sound, fake, 2.5f)
            sound.setPaperOpen(true)
            ticks(sound, fake, 3.3f)
            val lead = fake.controllers.single { it.label.startsWith("mus_") && it.isPlaying }
            assertEquals(0.20f, lead.fades.last().first, 1e-6f)
        }
        var overlaps = 0
        var wasOverlapping = false
        ticks(sound, fake, 135f) {
            assertTrue("the desk loop went silent at EOF", it.musicPlayerCount in 1..2)
            val overlapping = it.musicPlayerCount == 2
            if (overlapping && !wasOverlapping) {
                val outgoing = fake.controllers.filter { c -> c.label.startsWith("mus_") && c.isPlaying }
                    .maxOf { c -> c.positionMs }
                assertTrue("outgoing position ${outgoing}ms", outgoing in 60_500..60_600)
                overlaps++
            }
            wasOverlapping = overlapping
        }
        assertTrue("real seams reached", overlaps >= 2)
        sound.release()
        fake.assertEverythingClosedOnce()
    }

    // ---- Stand-in fake backend ----

    /** Who closes a sound: not the short-lived entity that played it; [WorldSound.release] does, once. */
    @Test
    fun aSoundPlayedByAShortLivedEntityStaysOpenUntilRelease() {
        val seed = System.nanoTime().toInt()
        val random = kotlin.random.Random(seed)
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake, random, newWayIn = false)
        sound.preloadNow()
        repeat(2) { world ->
            sound.onEnter()
            sound.setPlan(SoundPlan(AmbientLoop.MEADOW, emptyList()))
            sound.onBloom()
            repeat(200) {
                val event = SoundEvent.entries.random(random)
                if (random.nextBoolean()) sound.playMotionSound(SoundCue(event, 0.3f, 1f), Vec3(1f, 0f, 0f))
                else sound.play(event)
                // Some players end by themselves, some are still sounding.
                fake.controllers.filter { !it.isLooping && random.nextInt(3) == 0 }.forEach { it.stop() }
                sound.tick(random.nextFloat())
            }
            sound.onReturn()
            fake.controllers.filter { !it.isLooping }.forEach { it.stop() }
            repeat(40) { sound.tick(0.25f) }
            assertEquals("seed $seed world $world: left open after Return", 0, sound.openControllerCount)
        }
        assertEquals("seed $seed", emptyList<String>(), fake.warnings.filter { "prepare_failed" in it })
        assertEquals("seed $seed", emptyList<String>(), fake.assets.filter { it.closeCount > 0 }.map { it.label })
        sound.release()
        for (a in fake.assets) assertEquals("seed $seed: asset ${a.label}", 1, a.closeCount)
    }

    private class FakeAsset(override val label: String) : SoundAssetHandle {
        var closeCount = 0
        var global = false
        /** Set when the SDK released it under the app: the entity that prepared it was destroyed. */
        var released = false
        override fun toGlobal() { global = true }
        override fun close() {
            closeCount++
        }
    }

    private class FakeController(val label: String, val entity: FakeEntity) : SoundControllerHandle {
        override var isPlaying = false
        override val volume: Float get() = currentVolume
        var isLooping = false
        var lost = false
            set(value) {
                field = value
                if (value) isPlaying = false
            }
        var positionMs = 0L
        override val playbackPositionMs: Long get() = positionMs
        /** Set from the backend before play when a test needs a finite file length. */
        var reportedDurationMs: Long = -1
        /** As long as the file it stands for. */
        override val durationMs: Long get() = when {
            reportedDurationMs >= 0 -> reportedDurationMs
            "gold_thread" in label -> 120_200L
            else -> 64_000L
        }

        fun advance(ms: Long) {
            if (!isPlaying || !label.startsWith("mus_")) return
            positionMs += ms
            if (positionMs >= durationMs) isPlaying = false
        }
        var initialVolume = -1f
        var currentVolume = 1f
        var playCount = 0
        var pauseCount = 0
        var resumeCount = 0
        var stopCount = 0
        var closeCount = 0
        val fades = ArrayList<Pair<Float, Long>>()

        override fun setLoop(loop: Boolean) { isLooping = loop }
        override fun setVolume(volume: Float) {
            if (initialVolume < 0f) initialVolume = volume
            currentVolume = volume
        }
        override fun fade(targetVolume: Float, durationMs: Long) { fades += targetVolume to durationMs }
        override fun play() { isPlaying = !lost; positionMs = 0; playCount++ }
        override fun pause() { isPlaying = false; pauseCount++ }
        override fun resume() { isPlaying = !lost && positionMs < durationMs; resumeCount++ }
        override fun stop() { isPlaying = false; stopCount++ }
        override fun close() { closeCount++ }
    }

    private class FakeEntity(
        val name: String,
        var pos: Vec3 = Vec3(0f, 0f, 0f),
        var volume: Float = 1f,
        private val onPrepare: (SoundAssetHandle, FakeEntity) -> FakeController?,
    ) : SoundEntityHandle {
        var destroyCount = 0
        var radius = 0f
        override fun setPosition(pos: Vec3) { this.pos = pos }
        override fun setComponentVolume(volume: Float) { this.volume = volume }
        override fun setSoundRadius(metres: Float) { radius = metres }
        override fun prepare(asset: SoundAssetHandle): SoundControllerHandle? = onPrepare(asset, this)
        val prepared = ArrayList<FakeAsset>()
        override fun destroy() {
            destroyCount++
            // What the SDK does: the entity takes what it has prepared with it, unless that is global.
            prepared.filterNot { it.global }.forEach { it.released = true }
        }
    }

    private class FakeSoundBackend(
        private val failingPaths: Set<String> = emptySet(),
        private val beforeLoad: (String) -> Unit = {},
    ) : SoundBackend {
        var rejectedLabel: String? = null
        var rejectedPrepares = 0
        /** Copied onto each controller as it is prepared. Below zero keeps the stand-in length. */
        var voiceDurationMs: Long = -1
        val assets = ArrayList<FakeAsset>()
        val controllers = ArrayList<FakeController>()
        val entities = ArrayList<FakeEntity>()
        val warnings = ArrayList<String>()
        val infos = ArrayList<String>()
        val eventsPlayed get() = controllers.filter { it.label.startsWith("ev_") }.map { it.label.replace(Regex("_\\d+$"), "") }

        override fun loadAsset(name: String, assetPath: String): SoundAssetHandle {
            beforeLoad(name)
            if (failingPaths.any { assetPath.endsWith(it) }) {
                throw IllegalStateException("missing $assetPath")
            }
            return FakeAsset(name).also { assets += it }
        }


        override fun createAmbientEntity(name: String): SoundEntityHandle =
            FakeEntity(name, onPrepare = ::prepare).also { entities += it }

        override fun createPointEntity(name: String, pos: Vec3, gain: Float): SoundEntityHandle =
            FakeEntity(name, pos, gain, onPrepare = ::prepare).also { entities += it }

        override fun createEventEntity(name: String): SoundEntityHandle =
            FakeEntity(name, onPrepare = ::prepare).also { entities += it }

        private fun prepare(asset: SoundAssetHandle, entity: FakeEntity): FakeController? {
            if (asset.label == rejectedLabel) {
                rejectedPrepares++
                return null
            }
            val file = asset as FakeAsset
            if (file.released || file.closeCount > 0) return null
            entity.prepared += file
            return FakeController(asset.label, entity).also {
                it.reportedDurationMs = voiceDurationMs
                controllers += it
            }
        }

        override fun logInfo(message: String) { infos += message }
        override fun logWarn(message: String) { warnings += message }

        fun controllerFor(label: String): FakeController = controllers.last { it.label == label }

        fun assertEverythingClosedOnce() {
            for (c in controllers) assertEquals("controller ${c.label} closeCount", 1, c.closeCount)
            for (a in assets) assertEquals("asset ${a.label} closeCount", 1, a.closeCount)
            for (e in entities) assertEquals("entity ${e.name} destroyCount", 1, e.destroyCount)
        }
    }

    private companion object {
        /** A piece that cross-fades at its joint, at the desk only: what the layer has to be able to do whatever is chosen. */
        val CROSS_FADED = mapOf(MusicPlace.DESK to MusicPiece.LOTUS_POND, MusicPlace.WAIT to MusicPiece.STAND_IN, MusicPlace.WORLD to MusicPiece.STAND_IN)
    }
}
