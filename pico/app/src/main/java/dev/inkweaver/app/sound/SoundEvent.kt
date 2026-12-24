package dev.inkweaver.app.sound

/**
 * The one-shot sounds of the app, each with its file under `assets/audio/`. When something happens the app plays the
 * matching event; `docs/sound-design.md` says when each one plays and which SDK component should play it. The brush has
 * three variants, meant to be played in turn or at random through an `AudioGroupResource`.
 */
enum class SoundEvent(vararg val files: String) {
    /** A brush stroke on paper. Three short variants. */
    BRUSH("audio/brush_1.wav", "audio/brush_2.wav", "audio/brush_3.wav"),

    /** Entering a drawing: ink spreading, a low swell. */
    ENTER("audio/enter.wav"),

    /** The world blooms: a rising guqin phrase that ends when the colours stand. */
    BLOOM("audio/bloom.wav"),

    /** Leaving a world. */
    RETURN("audio/return.wav"),

    /** A soft bubble. */
    BUBBLE("audio/bubble.wav"),

    /** A light chime. */
    CHIME("audio/chime.wav"),

    /** A single guqin pluck, for when the person touches one string. */
    GUQIN_PLUCK("audio/guqin_pluck.wav"),

    /** A short guqin phrase, for when the person plays the instrument. */
    GUQIN_PHRASE("audio/guqin.wav"),

    /** One friendly creature sound, for a later touch. */
    CREATURE("audio/creature.wav"),

    /** Per-voice animal calls (IW-31). */
    VOICE_CAT("audio/voice_cat.wav"),
    VOICE_DOG("audio/voice_dog.wav"),
    VOICE_BIRD("audio/voice_bird.wav"),
    VOICE_HORSE("audio/voice_horse.wav"),
    VOICE_COW("audio/voice_cow.wav"),

    /** Neutral CC0 foley sounds shaped by size pitch, loudness, and material/ground (IW-40). */
    FX_SOFT("audio/fx_soft.wav"),
    FX_WOOD("audio/fx_wood.wav"),
    FX_STONE("audio/fx_stone.wav"),
    FX_METAL("audio/fx_metal.wav"),
    FX_WHOOSH("audio/fx_whoosh.wav");

    /** The file when there is exactly one; brush callers read [files]. */
    val file: String get() = files.single()

    companion object {
        /** Every file any event may play, with no repeats. Tests check each one exists. */
        fun allFiles(): List<String> = entries.flatMap { it.files.asList() }.distinct()
    }
}
