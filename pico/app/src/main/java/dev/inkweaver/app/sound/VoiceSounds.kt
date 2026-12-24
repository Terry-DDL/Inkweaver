package dev.inkweaver.app.sound

import dev.inkweaver.app.form.Voice

/**
 * The one-shot sound for each creature voice (IW-30). A table, so a new recording is wired in one place. [Voice.NONE]
 * answers with nothing. Until the per-voice recordings land (step 5 of the brief) every voice shares [SoundEvent.CREATURE].
 */
object VoiceSounds {
    /** The sound a voice plays, or null when the creature is silent. */
    fun eventFor(voice: Voice): SoundEvent? = when (voice) {
        Voice.NONE -> null
        else -> SoundEvent.CREATURE
    }
}
