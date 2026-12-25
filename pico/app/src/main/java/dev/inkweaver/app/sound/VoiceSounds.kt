package dev.inkweaver.app.sound

import dev.inkweaver.app.form.LifeDefaults
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.form.LifeVoice
import dev.inkweaver.app.form.SubjectMaterial
import dev.inkweaver.app.form.Voice
import dev.inkweaver.app.form.VoiceFamily

/**
 * The one-shot sound for each sound family (IW-33/IW-40) and legacy [Voice]. Every non-silent family, including
 * non-living voices (`BELL`, `WOOD`, `STRING`, `WATER`, `WIND`), resolves to a gentle sound shaped by pitch and size.
 */
object VoiceSounds {
    fun eventFor(family: VoiceFamily): SoundEvent? = when (family) {
        VoiceFamily.MEOW -> SoundEvent.VOICE_CAT
        VoiceFamily.BARK -> SoundEvent.VOICE_DOG
        VoiceFamily.CHIRP -> SoundEvent.VOICE_BIRD
        VoiceFamily.NEIGH -> SoundEvent.VOICE_HORSE
        VoiceFamily.MOO -> SoundEvent.VOICE_COW
        VoiceFamily.ROAR -> SoundEvent.VOICE_ROAR
        VoiceFamily.GROWL -> SoundEvent.VOICE_GROWL
        VoiceFamily.HISS -> SoundEvent.VOICE_HISS
        VoiceFamily.SQUEAK -> SoundEvent.VOICE_SQUEAK
        VoiceFamily.BELL -> SoundEvent.CHIME
        VoiceFamily.WOOD -> SoundEvent.FX_WOOD
        VoiceFamily.STRING -> SoundEvent.GUQIN_PLUCK
        VoiceFamily.WATER -> SoundEvent.BUBBLE
        VoiceFamily.WIND -> SoundEvent.FX_WHOOSH
        VoiceFamily.NONE -> null
    }

    /** Shapes a [LifeVoice] call with volume scale and SDK playback speed from `size` + `voice.pitch`. */
    fun callCue(voice: LifeVoice, size: Float = 0.4f, gainScale: Float = 1f): SoundCue? {
        val ev = eventFor(voice.family) ?: return null
        val sizePitch = SoundTuning.PITCH_SMALL + (SoundTuning.PITCH_LARGE - SoundTuning.PITCH_SMALL) * size.coerceIn(0f, 1f)
        val speed = (sizePitch * (1f + voice.pitch.coerceIn(-1f, 1f) * SoundTuning.VOICE_PITCH_RANGE))
            .coerceIn(SoundTuning.PITCH_MIN, SoundTuning.PITCH_MAX)
        val vol = (SoundTuning.eventVolume(ev) * gainScale).coerceIn(0.05f, 0.85f)
        return SoundCue(event = ev, volume = vol, speed = speed)
    }

    /**
     * The feeling of one call, from the being's temper and how it was asked: an idle call is calm, a touch (full gain)
     * or someone coming near wakes its temper.
     */
    fun feelingFor(temper: LifeTemper?, gainScale: Float): Feeling {
        if (gainScale <= SoundTuning.IDLE_CALL_GAIN) return Feeling.CALM
        val t = temper ?: LifeTemper()
        val touched = gainScale > SoundTuning.NEAR_CALL_GAIN
        // A touch is closer than a step nearer, so less anger is enough.
        val anger = t.anger + if (touched) 0.1f else 0f
        return when {
            anger >= 0.6f && anger >= t.fear -> Feeling.ANGRY
            t.fear >= 0.55f && t.fear > t.curiosity -> Feeling.AFRAID
            t.curiosity >= 0.4f -> Feeling.CURIOUS
            else -> Feeling.CALM
        }
    }

    /**
     * A voice for anything: the family's sound at the speed of the being's size and pitch, said the way it feels, over a
     * quiet touch of what it is made of. No list of names. The first layer is the voice itself; the rest may be left out.
     */
    fun compose(
        voice: LifeVoice,
        size: Float,
        gainScale: Float,
        material: SubjectMaterial?,
        feeling: Feeling,
    ): List<VoiceLayer> {
        val body = callCue(voice, size, gainScale) ?: return emptyList()
        fun shaped(cue: SoundCue, speed: Float, volume: Float) = SoundCue(
            cue.event,
            (cue.volume * volume).coerceIn(0.03f, 0.85f),
            (cue.speed * speed).coerceIn(SoundTuning.PITCH_MIN, SoundTuning.PITCH_MAX),
        )
        val layers = ArrayList<VoiceLayer>()
        for ((delay, speed, volume) in feeling.calls) layers += VoiceLayer(shaped(body, speed, volume), delay)
        if (feeling == Feeling.ANGRY && body.event != SoundEvent.VOICE_GROWL) {
            layers.add(1, VoiceLayer(shaped(body.copy(event = SoundEvent.VOICE_GROWL), 0.85f, 0.6f), 0f))
        }
        val touch = when (material) {
            SubjectMaterial.WOOD, SubjectMaterial.SHELL -> SoundEvent.FX_WOOD
            SubjectMaterial.METAL -> SoundEvent.FX_METAL
            SubjectMaterial.STONE -> SoundEvent.FX_STONE
            SubjectMaterial.PAPER, SubjectMaterial.AIR -> SoundEvent.FX_WHOOSH
            SubjectMaterial.WATER -> SoundEvent.BUBBLE
            SubjectMaterial.SOFT, null -> null
        }
        if (touch != null && touch != body.event) {
            layers.add(1, VoiceLayer(shaped(body.copy(event = touch), 1f, 0.35f), 0f))
        }
        return layers
    }

    /** The sound a legacy [Voice] plays, or null when silent. */
    fun eventFor(voice: Voice): SoundEvent? = eventFor(LifeDefaults.voiceFrom(voice))
}

/** How a being feels as it calls: its calls as (seconds after, speed, volume) of the plain call. */
enum class Feeling(val calls: List<Triple<Float, Float, Float>>) {
    CALM(listOf(Triple(0f, 0.95f, 0.85f))),
    /** Asks twice, the second higher. */
    CURIOUS(listOf(Triple(0f, 1f, 0.8f), Triple(0.45f, 1.13f, 0.9f))),
    /** Short, high and quiet, again and again. */
    AFRAID(listOf(Triple(0f, 1.18f, 0.65f), Triple(0.2f, 1.25f, 0.5f), Triple(0.43f, 1.21f, 0.4f))),
    /** Low and strong. */
    ANGRY(listOf(Triple(0f, 0.84f, 1.2f))),
}

/** One part of a composed call. */
data class VoiceLayer(val cue: SoundCue, val delaySec: Float)

/** What the voice needs to know of the being beside its family, pitch and size. */
data class VoiceTraits(val material: SubjectMaterial? = null, val temper: LifeTemper? = null)
