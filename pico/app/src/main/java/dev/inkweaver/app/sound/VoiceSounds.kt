package dev.inkweaver.app.sound

import dev.inkweaver.app.form.LifeDefaults
import dev.inkweaver.app.form.LifeVoice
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
        VoiceFamily.ROAR, VoiceFamily.GROWL, VoiceFamily.HISS, VoiceFamily.SQUEAK -> SoundEvent.CREATURE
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

    /** The sound a legacy [Voice] plays, or null when silent. */
    fun eventFor(voice: Voice): SoundEvent? = eventFor(LifeDefaults.voiceFrom(voice))
}
