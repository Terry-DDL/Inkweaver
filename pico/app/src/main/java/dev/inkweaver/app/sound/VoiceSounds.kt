package dev.inkweaver.app.sound

import dev.inkweaver.app.form.Voice

/**
 * The one-shot sound for each creature voice (IW-30/IW-31). A table, so a new recording is wired in one place.
 * [Voice.NONE] answers with nothing; [Voice.ROAR] still shares [SoundEvent.CREATURE].
 */
object VoiceSounds {
    /** The sound a voice plays, or null when the creature is silent. */
    fun eventFor(voice: Voice): SoundEvent? = when (voice) {
        Voice.CAT -> SoundEvent.VOICE_CAT
        Voice.DOG -> SoundEvent.VOICE_DOG
        Voice.BIRD -> SoundEvent.VOICE_BIRD
        Voice.HORSE -> SoundEvent.VOICE_HORSE
        Voice.COW -> SoundEvent.VOICE_COW
        Voice.ROAR -> SoundEvent.CREATURE
        Voice.NONE -> null
    }
}
