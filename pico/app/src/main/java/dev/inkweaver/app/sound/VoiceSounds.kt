package dev.inkweaver.app.sound

import dev.inkweaver.app.form.LifeDefaults
import dev.inkweaver.app.form.Voice
import dev.inkweaver.app.form.VoiceFamily

/**
 * The one-shot sound for each sound family (IW-33) and legacy [Voice]. A table, so new recordings drop in at one place.
 * Families without their own recording use the nearest existing file.
 */
object VoiceSounds {
    fun eventFor(family: VoiceFamily): SoundEvent? = when (family) {
        VoiceFamily.MEOW -> SoundEvent.VOICE_CAT
        VoiceFamily.BARK -> SoundEvent.VOICE_DOG
        VoiceFamily.CHIRP -> SoundEvent.VOICE_BIRD
        VoiceFamily.NEIGH -> SoundEvent.VOICE_HORSE
        VoiceFamily.MOO -> SoundEvent.VOICE_COW
        VoiceFamily.ROAR, VoiceFamily.GROWL, VoiceFamily.HISS, VoiceFamily.SQUEAK -> SoundEvent.CREATURE
        VoiceFamily.BELL, VoiceFamily.WOOD -> SoundEvent.CHIME
        VoiceFamily.STRING -> SoundEvent.GUQIN_PLUCK
        VoiceFamily.WATER -> SoundEvent.BUBBLE
        VoiceFamily.WIND, VoiceFamily.NONE -> null
    }

    /** The sound a legacy [Voice] plays, or null when silent. */
    fun eventFor(voice: Voice): SoundEvent? = eventFor(LifeDefaults.voiceFrom(voice))
}
