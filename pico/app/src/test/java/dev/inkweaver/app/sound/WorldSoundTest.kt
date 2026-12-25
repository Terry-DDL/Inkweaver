package dev.inkweaver.app.sound

import dev.inkweaver.app.content.Vec3
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.form.LifeVoice
import dev.inkweaver.app.form.SubjectMaterial
import dev.inkweaver.app.form.VoiceFamily
import kotlin.math.hypot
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

    @Test
    fun enterBloomReturnFollowsRightOrder() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake)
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
        val sound = WorldSound(originOffset, fake, kotlin.random.Random(3))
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
        val sound = WorldSound(originOffset, fake, kotlin.random.Random(5))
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
    fun brushNeverOverlapsItself() {
        val fake = FakeSoundBackend()
        val sound = WorldSound(originOffset, fake)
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
        val sound = WorldSound(originOffset, fake)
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
        val sound = WorldSound(originOffset, fake)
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
        val sound = WorldSound(originOffset, fake)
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
        val sound = WorldSound(originOffset, fake)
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
        val sound = WorldSound(originOffset, fake)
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
        val sound = WorldSound(originOffset, fake)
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
        val sound = WorldSound(originOffset, fake)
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
        val sound = WorldSound(originOffset, fake)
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
        val sound = WorldSound(originOffset, fake)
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

    // ---- Stand-in fake backend ----

    private class FakeAsset(override val label: String) : SoundAssetHandle {
        var closeCount = 0
        override fun close() {
            closeCount++
        }
    }

    private class FakeController(val label: String, val entity: FakeEntity) : SoundControllerHandle {
        override var isPlaying = false
        override val volume: Float get() = currentVolume
        var isLooping = false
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
        override fun play() { isPlaying = true; playCount++ }
        override fun pause() { isPlaying = false; pauseCount++ }
        override fun resume() { isPlaying = true; resumeCount++ }
        override fun stop() { isPlaying = false; stopCount++ }
        override fun close() { closeCount++ }
    }

    private class FakeEntity(
        val name: String,
        var pos: Vec3 = Vec3(0f, 0f, 0f),
        var volume: Float = 1f,
        private val onPrepare: (FakeController) -> Unit,
    ) : SoundEntityHandle {
        var destroyCount = 0
        override fun setPosition(pos: Vec3) { this.pos = pos }
        override fun setComponentVolume(volume: Float) { this.volume = volume }
        override fun prepare(asset: SoundAssetHandle): SoundControllerHandle {
            return FakeController(asset.label, this).also(onPrepare)
        }
        override fun destroy() { destroyCount++ }
    }

    private class FakeSoundBackend(private val failingPaths: Set<String> = emptySet()) : SoundBackend {
        val assets = ArrayList<FakeAsset>()
        val controllers = ArrayList<FakeController>()
        val entities = ArrayList<FakeEntity>()
        val warnings = ArrayList<String>()
        val infos = ArrayList<String>()
        val eventsPlayed get() = controllers.filter { it.label.startsWith("ev_") }.map { it.label.replace(Regex("_\\d+$"), "") }

        override fun loadAsset(name: String, assetPath: String): SoundAssetHandle {
            if (failingPaths.any { assetPath.endsWith(it) }) {
                throw IllegalStateException("missing $assetPath")
            }
            return FakeAsset(name).also { assets += it }
        }


        override fun createAmbientEntity(name: String): SoundEntityHandle =
            FakeEntity(name, onPrepare = { controllers += it }).also { entities += it }

        override fun createPointEntity(name: String, pos: Vec3, gain: Float): SoundEntityHandle =
            FakeEntity(name, pos, gain, onPrepare = { controllers += it }).also { entities += it }

        override fun createEventEntity(name: String): SoundEntityHandle =
            FakeEntity(name, onPrepare = { controllers += it }).also { entities += it }

        override fun logInfo(message: String) { infos += message }
        override fun logWarn(message: String) { warnings += message }

        fun controllerFor(label: String): FakeController = controllers.last { it.label == label }

        fun assertEverythingClosedOnce() {
            for (c in controllers) assertEquals("controller ${c.label} closeCount", 1, c.closeCount)
            for (a in assets) assertEquals("asset ${a.label} closeCount", 1, a.closeCount)
            for (e in entities) assertEquals("entity ${e.name} destroyCount", 1, e.destroyCount)
        }
    }
}
