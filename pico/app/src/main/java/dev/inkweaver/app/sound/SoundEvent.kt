package dev.inkweaver.app.sound

/**
 * The one-shot sounds of the app, each with its file under `assets/audio/`. When something happens the app plays the
 * matching event; `docs/sound-design.md` says when each one plays and which SDK component should play it. Most short
 * sounds have several variants; [WorldSound] picks one each time, never the same twice running.
 */
enum class SoundEvent(vararg val files: String) {
    /** A brush stroke on paper. Three short variants. */
    BRUSH("audio/brush_1.wav", "audio/brush_2.wav", "audio/brush_3.wav"),

    /** Entering a drawing: ink spreading, a low swell. */
    ENTER("audio/enter_1.wav", "audio/enter_2.wav", "audio/enter_3.wav"),

    /** The world blooms: the wet edge as a wave going outward, a guqin phrase rising inside it. */
    BLOOM("audio/bloom.wav"),

    /** The sun, last of all: one low warm tone. */
    SUN("audio/sun_1.wav"),

    /** Leaving a world: the change mirrored and shorter. */
    RETURN("audio/return_1.wav", "audio/return_2.wav", "audio/return_3.wav"),

    /** A soft bubble. */
    BUBBLE("audio/bubble_1.wav", "audio/bubble_2.wav", "audio/bubble_3.wav", "audio/bubble_4.wav"),

    /** A light chime. */
    CHIME("audio/chime_1.wav", "audio/chime_2.wav", "audio/chime_3.wav"),

    /** A single guqin pluck, for when the person touches one string. */
    GUQIN_PLUCK("audio/guqin_pluck_1.wav", "audio/guqin_pluck_2.wav", "audio/guqin_pluck_3.wav"),

    /** A short guqin phrase, for when the person plays the instrument. */
    GUQIN_PHRASE("audio/guqin_1.wav", "audio/guqin_2.wav", "audio/guqin_3.wav", "audio/guqin_4.wav"),

    /** Single sounds that come now and then from somewhere in a world. */
    FAR_BIRD("audio/far_bird_1.wav", "audio/far_bird_2.wav", "audio/far_bird_3.wav"),
    DROP("audio/drop_1.wav", "audio/drop_2.wav", "audio/drop_3.wav"),
    GUST("audio/gust_1.wav", "audio/gust_2.wav", "audio/gust_3.wav"),
    FROG("audio/frog_1.wav", "audio/frog_2.wav", "audio/frog_3.wav"),
    THUNDER("audio/thunder_1.wav", "audio/thunder_2.wav"),

    /** A stone seal set down softly on paper on wood, and the little lift of the paper as it comes off. */
    SEAL_STRIKE("audio/seal_strike_1.wav", "audio/seal_strike_2.wav"),

    /** The scroll circling from slow to fast, then settling. */
    PAPER_WIND("audio/paper_wind.wav"),

    /** A seamless continuation for winding that outlasts the opening cue. */
    PAPER_WIND_TAIL("audio/paper_wind_tail.wav"),

    /**
     * The way in as the growing sheet is seen (IW-401), made by `tools/sound/way_in.py`: the seal's thud; rods and
     * paper in two ears, on the picture's own clock from the seal; the breath of the wait; one string at the first
     * colour. [SoundTuning.heard] puts them in the place of the older cues.
     */
    WAY_SEAL("audio/way_seal.wav"),
    WAY_PAPER("audio/way_paper.wav"),
    WAY_WAIT("audio/way_wait.wav"),
    WAY_NOTE("audio/way_note.wav"),

    /** The way back: the large sheet unwinds, its turns coming further apart. */
    PAPER_UNWIND("audio/paper_unwind.wav"),

    /** The scroll on the desk: rolled up, unrolled, laid down. */
    SCROLL_ROLL("audio/scroll_roll.wav"),
    SCROLL_UNROLL("audio/scroll_unroll.wav"),
    SCROLL_LAY("audio/scroll_lay.wav"),

    /** A large soft sheet that opens. */
    SHEET_OPEN("audio/sheet_open.wav"),

    /** Wet brush marks made as the world takes shape. */
    BRUSH_STROKE("audio/brush_stroke_1.wav", "audio/brush_stroke_2.wav", "audio/brush_stroke_3.wav", "audio/brush_stroke_4.wav"),

    JADE_CRACK("audio/jade_crack.wav"),
    JADE_BREAK("audio/jade_break.wav"),
    COLOUR_COMES("audio/colour_comes.wav"),

    /** One friendly creature sound, for a later touch. */
    CREATURE("audio/creature_1.wav", "audio/creature_2.wav", "audio/creature_3.wav"),

    /** Per-voice animal calls (IW-31). */
    VOICE_CAT("audio/voice_cat.wav"),
    VOICE_DOG("audio/voice_dog.wav"),
    VOICE_BIRD("audio/voice_bird.wav"),
    VOICE_HORSE("audio/voice_horse.wav"),
    VOICE_COW("audio/voice_cow.wav"),

    /** Two deep field roars, from two different recordings. */
    VOICE_ROAR("audio/voice_roar_1.wav", "audio/voice_roar_2.wav"),
    /** Calls shaped in the repo where no field recording is used. */
    VOICE_GROWL("audio/voice_growl_1.wav", "audio/voice_growl_2.wav"),
    VOICE_HISS("audio/voice_hiss_1.wav", "audio/voice_hiss_2.wav"),
    VOICE_SQUEAK("audio/voice_squeak_1.wav", "audio/voice_squeak_2.wav"),
    /** A sheep or goat, from a recording. */
    VOICE_BLEAT("audio/voice_bleat_1.wav"),
    /** A frog, from a recording. */
    VOICE_CROAK("audio/voice_croak_1.wav"),
    /** A long low call of a large being in water, from a recording. */
    VOICE_SONG("audio/voice_song_1.wav"),
    /** A short low call of a heavy four-legged body, from a recording. */
    VOICE_GRUNT("audio/voice_grunt_1.wav"),

    /** Neutral CC0 foley sounds shaped by size pitch, loudness, and material/ground (IW-40). */
    FX_SOFT("audio/fx_soft_1.wav", "audio/fx_soft_2.wav", "audio/fx_soft_3.wav"),
    FX_WOOD("audio/fx_wood_1.wav", "audio/fx_wood_2.wav", "audio/fx_wood_3.wav"),
    FX_STONE("audio/fx_stone_1.wav", "audio/fx_stone_2.wav", "audio/fx_stone_3.wav"),
    FX_METAL("audio/fx_metal_1.wav", "audio/fx_metal_2.wav", "audio/fx_metal_3.wav"),
    FX_WHOOSH("audio/fx_whoosh_1.wav", "audio/fx_whoosh_2.wav", "audio/fx_whoosh_3.wav");

    /** Tuned and timed cues keep their speed. Everyday foley may wander a little. */
    val pitched: Boolean get() = this != BRUSH && this != BUBBLE && this != CREATURE && this != DROP && this != GUST && this != FROG && this != THUNDER && !name.startsWith("FX_")

    companion object {
        /** Every file any event may play, with no repeats. Tests check each one exists. */
        fun allFiles(): List<String> = entries.flatMap { it.files.asList() }.distinct()
    }
}
