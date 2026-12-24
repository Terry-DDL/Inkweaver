package dev.inkweaver.app.touch

import dev.inkweaver.app.sound.SoundEvent

/**
 * The one-shot sound a touch answers with (IW-30): a table from [TouchKind] to [SoundEvent]. The creature and seabed have
 * their own; everything else chimes. Pure, so it tests on the JVM; [dev.inkweaver.app.sound.WorldSound] does the playing.
 */
object TouchSound {
    fun soundFor(kind: TouchKind): SoundEvent = when (kind) {
        TouchKind.CREATURE -> SoundEvent.CREATURE
        TouchKind.SEABED -> SoundEvent.BUBBLE
        TouchKind.SUBJECT, TouchKind.SCHOOL, TouchKind.OLD_TREE, TouchKind.GUQIN -> SoundEvent.CHIME
    }
}
