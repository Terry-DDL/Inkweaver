package dev.inkweaver.app.sound

import com.pico.spatial.core.ecs.Entity
import dev.inkweaver.app.content.Vec3
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LifeVoice
import dev.inkweaver.app.form.SubjectMaterial
import dev.inkweaver.app.form.VoiceFamily
import dev.inkweaver.app.paint.CreatureLife
import dev.inkweaver.app.paint.PartRig
import dev.inkweaver.app.touch.MotionSoundEvent
import dev.inkweaver.app.touch.MotionSoundKind
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-40 proof for ONE sound engine across all twelve unprepared designs:
 * - Every emitted event finds a sound cue.
 * - Never more than 6 active players at once (even for 16 or 40 legs).
 * - Size shapes pitch (small higher, large lower).
 * - Non-living voices answer a touch promptly within 0.15 s.
 * - Nothing active remains after Return.
 */
class OneSoundTest {

    private val twelveNames = listOf(
        "beetle", "centipede", "caterpillar", "snail",
        "octopus", "ostrich", "crab", "umbrella",
        "teapot", "wheel", "kite", "scrawl",
    )

    private class FakeHandle(override val label: String) : SoundAssetHandle {
        var closed = false
        override fun close() { closed = true }
    }

    private class FakeCtrl : SoundControllerHandle {
        override var isPlaying = false
        private var vol = 0f
        override val volume: Float get() = vol
        var speed = 1f
        var closed = false
        override fun setLoop(loop: Boolean) {}
        override fun setVolume(volume: Float) { vol = volume }
        override fun setPlaybackSpeed(speed: Float) { this.speed = speed }
        override fun fade(targetVolume: Float, durationMs: Long) { vol = targetVolume }
        override fun play() { isPlaying = true }
        override fun pause() { isPlaying = false }
        override fun resume() { isPlaying = true }
        override fun stop() { isPlaying = false }
        override fun close() { closed = true; isPlaying = false }
    }

    private class FakeEnt : SoundEntityHandle {
        var destroyed = false
        val ctrls = ArrayList<FakeCtrl>()
        override fun setPosition(pos: Vec3) {}
        override fun setComponentVolume(volume: Float) {}
        override fun prepare(asset: SoundAssetHandle): SoundControllerHandle = FakeCtrl().also { ctrls += it }
        override fun destroy() { destroyed = true }
    }

    private class TestBackend : SoundBackend {
        val entities = ArrayList<FakeEnt>()
        override fun loadAsset(name: String, assetPath: String): SoundAssetHandle = FakeHandle(name)
        override fun createGroup(name: String, members: List<SoundAssetHandle>): SoundAssetHandle = FakeHandle(name)
        override fun createAmbientEntity(name: String): SoundEntityHandle = FakeEnt().also { entities += it }
        override fun createPointEntity(name: String, pos: Vec3, gain: Float): SoundEntityHandle = FakeEnt().also { entities += it }
        override fun createEventEntity(name: String): SoundEntityHandle = FakeEnt().also { entities += it }
        override fun logInfo(message: String) {}
        override fun logWarn(message: String) {}
    }

    @Test
    fun allTwelveDesignsEmitResolvedSoundsCapPlayersAtSixAndCloseOnReturn() {
        val backend = TestBackend()
        val worldSound = WorldSound(Vec3(0f, 0f, -7f), backend)
        worldSound.preloadNow()
        val table = StringBuilder("design | events_10s | event_kinds | played_sounds\n")
        val dt = 1f / 60f
        val head = floatArrayOf(5f, 1.6f, 5f)
        var peakPlayers = 0

        for (name in twelveNames) {
            val json = javaClass.classLoader!!.getResourceAsStream("motion/$name.json")!!.bufferedReader().readText()
            val design = (DesignParser.parse(json) as DesignResult.Success).design
            val rig = PartRig.create(design, groundY = 0f)
            val life = CreatureLife(design, radius = 0.5f, obstacles = emptyList(), seed = 17L, legCount = rig?.legCount ?: 0)
            val events = ArrayList<MotionSoundEvent>()
            val sounds = LinkedHashSet<SoundEvent>()
            var touchCallAtSec = Float.NaN

            life.forwardTouch(Any(), 0f, head)
            for (t in 0 until 60 * 10) {
                val sec = t * dt
                val call = life.advance(sec, head) { ev ->
                    events += ev
                    val cue = MotionSoundMap.resolve(ev, life.material, life.ground, life.setting, jitter = ((t % 7) - 3) / 3f)
                    assertNotNull("No cue for $name $ev", cue)
                    assertTrue("$name vol quiet", cue.volume in 0.05f..SoundTuning.MOTION_MAX_VOLUME + 1e-4f)
                    assertTrue("$name speed clamped", cue.speed in SoundTuning.PITCH_MIN..SoundTuning.PITCH_MAX)
                    sounds += cue.event
                    worldSound.playMotionSound(cue, Vec3(life.offsetX, life.offsetY + 0.5f, life.offsetZ))
                    peakPlayers = maxOf(peakPlayers, worldSound.activePlayerCount)
                    assertTrue("Exceeded 6 players on $name: ${worldSound.activePlayerCount}", worldSound.activePlayerCount <= SoundTuning.MAX_ACTIVE_PLAYERS)
                }
                if (call && touchCallAtSec.isNaN()) {
                    touchCallAtSec = sec
                    val vc = VoiceSounds.callCue(life.voice, life.size, life.lastCallGainScale)
                    if (life.voice.family != VoiceFamily.NONE) {
                        assertNotNull("$name voice cue missing", vc)
                        sounds += vc!!.event
                        worldSound.playSubjectVoice(life.voice, life.size, life.lastCallGainScale, Vec3(life.offsetX, life.offsetY, life.offsetZ))
                    }
                }
                worldSound.tick(dt)
            }

            assertTrue("$name emitted zero motion events", events.isNotEmpty())
            assertTrue("$name touch call took too long ($touchCallAtSec s)", touchCallAtSec <= 0.15f)
            worldSound.onReturn()
            assertEquals("$name left motion players active after Return", 0, worldSound.openMotionCount)
            val kinds = events.map { it.kind.name.lowercase() }.distinct().joinToString(",")
            val sNames = sounds.map { it.name.lowercase() }.joinToString(",")
            table.append("$name | ${events.size} | $kinds | $sNames\n")
        }

        val out = File("build/reports/iw40-sound-table.txt")
        out.parentFile?.mkdirs()
        out.writeText(table.toString())
        assertTrue("Peak active players $peakPlayers must be <= 6", peakPlayers <= SoundTuning.MAX_ACTIVE_PLAYERS)
        worldSound.release()
    }

    @Test
    fun sizeShapesPitchSmallHigherThanLargeAndAllNonLivingVoicesSound() {
        val small = MotionSoundMap.resolve(MotionSoundEvent(MotionSoundKind.STEP, 0.7f, size = 0.1f, speed = 1f), SubjectMaterial.SOFT, Ground.GRASS, null)
        val large = MotionSoundMap.resolve(MotionSoundEvent(MotionSoundKind.STEP, 0.7f, size = 0.9f, speed = 1f), SubjectMaterial.SOFT, Ground.GRASS, null)
        assertTrue("Small (${small.speed}) must pitch higher than large (${large.speed})", small.speed > large.speed)

        for (fam in listOf(VoiceFamily.BELL, VoiceFamily.WOOD, VoiceFamily.STRING, VoiceFamily.WATER, VoiceFamily.WIND)) {
            assertNotNull("Non-living voice $fam must have a cue", VoiceSounds.callCue(LifeVoice(fam, 0f), size = 0.4f))
        }
    }

    @Test
    fun fortyLegRapidEventsNeverExceedSixPlayers() {
        val backend = TestBackend()
        val worldSound = WorldSound(Vec3(0f, 0f, -7f), backend)
        worldSound.preloadNow()
        repeat(40) { i ->
            val cue = MotionSoundMap.resolve(MotionSoundEvent(MotionSoundKind.STEP, 0.7f, 0.3f, 1.5f), SubjectMaterial.SHELL, Ground.GRASS, null, (i % 5 - 2) * 0.4f)
            worldSound.playMotionSound(cue, Vec3(i * 0.05f, 0.2f, 0f))
            assertTrue("Exceeded 6 players at step $i: ${worldSound.activePlayerCount}", worldSound.activePlayerCount <= SoundTuning.MAX_ACTIVE_PLAYERS)
        }
        worldSound.onReturn()
        assertEquals(0, worldSound.openMotionCount)
        worldSound.release()
    }

    @Test
    fun everyMaterialGroundEventPairResolvesToExistingAsset() {
        val existing = SoundEvent.entries.toSet()
        for (m in SubjectMaterial.entries) for (g in Ground.entries) for (k in MotionSoundKind.entries) {
            val cue = MotionSoundMap.resolve(MotionSoundEvent(k, 0.6f, 0.5f, 1f), m, g, null)
            assertTrue("Missing event for $m/$g/$k", cue.event in existing)
            assertTrue(cue.volume in 0.05f..SoundTuning.MOTION_MAX_VOLUME + 1e-4f)
            assertTrue(cue.speed in SoundTuning.PITCH_MIN..SoundTuning.PITCH_MAX)
        }
    }
}
