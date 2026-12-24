package dev.inkweaver.app.touch

import dev.inkweaver.app.sound.SoundEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The per-kind sound table (IW-30): each kind answers with its own sound, the rest chime. */
class TouchSoundTest {
    @Test
    fun eachKindHasItsOwnSound() {
        assertEquals(SoundEvent.CREATURE, TouchSound.soundFor(TouchKind.CREATURE))
        assertNull("moving creature lets its voice own the touch call", TouchSound.soundFor(TouchKind.CREATURE, creatureMoves = true))
        assertEquals(SoundEvent.BUBBLE, TouchSound.soundFor(TouchKind.SEABED))
        assertEquals(SoundEvent.CHIME, TouchSound.soundFor(TouchKind.GUQIN))
        assertEquals(SoundEvent.CHIME, TouchSound.soundFor(TouchKind.OLD_TREE))
        assertEquals(SoundEvent.CHIME, TouchSound.soundFor(TouchKind.SCHOOL))
        assertEquals(SoundEvent.CHIME, TouchSound.soundFor(TouchKind.SUBJECT))
    }

    @Test
    fun everyKindMapsToSomething() {
        for (k in TouchKind.entries) TouchSound.soundFor(k)
    }
}
