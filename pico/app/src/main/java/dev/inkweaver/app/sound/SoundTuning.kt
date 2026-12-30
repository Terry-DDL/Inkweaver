package dev.inkweaver.app.sound

/**
 * Single tuning table for every volume, fade duration, and spatial audio parameter used by [WorldSound].
 * Shape how loud and when sounds move here; playback logic stays in [WorldSound].
 */
object SoundTuning {
    /** The sounds of the way in (IW-401). Set to false and the older cues are heard again, all of them. */
    const val NEW_WAY_IN = true

    /** What is heard where the app asks for [event]: the event itself, its newer sound, or nothing. */
    fun heard(event: SoundEvent, newWayIn: Boolean): SoundEvent? = if (!newWayIn) event else when (event) {
        SoundEvent.SEAL_STRIKE -> SoundEvent.WAY_SEAL
        SoundEvent.PAPER_WIND -> SoundEvent.WAY_PAPER
        SoundEvent.PAPER_WIND_TAIL -> SoundEvent.WAY_WAIT
        // One blow and one string say it: no swell, no wave, no tone on top.
        SoundEvent.ENTER, SoundEvent.BLOOM, SoundEvent.COLOUR_COMES, SoundEvent.SUN -> null
        else -> event
    }

    /** At the first colour the paper and the breath give way to the string. */
    const val WAY_PAPER_FADE_MS = 1500L
    const val WAY_WAIT_FADE_MS = 2500L

    /** The world is heard from near to far: what grows close by, then a voice out there, then the wide bed. */
    const val WORLD_NEAR_SEC = 0.9f
    const val WORLD_VOICE_SEC = 3.0f
    const val WORLD_FAR_SEC = 3.8f

    /** While the string rings no other string is plucked. */
    const val WAY_NOTE_RINGS_SEC = 9.0f

    /** Steady volume of the surrounding ambient loop (`AmbientAudioComponent`, `ORIENTATION_ONLY`). */
    const val AMBIENT_VOLUME = 0.28f

    /** Fade-in time of the ambient loop as colours spread across the world (`BLOOM_SECONDS = 7.0s`). */
    const val AMBIENT_FADE_IN_MS = 5500L

    /** Fade-out time of the ambient loop on Return (`RETURN_SECONDS = 1.6s`). */
    const val AMBIENT_FADE_OUT_MS = 1900L

    /** Cross-fade duration when the AI's world replaces the first world with a different loop. */
    const val CROSSFADE_MS = 1600L

    /** The layer over the bed: quieter, a little later to come and quicker to go. */
    const val MIDDLE_VOLUME = 0.20f
    const val MIDDLE_DELAY_SEC = 1.6f
    const val MIDDLE_FADE_IN_MS = 3500L
    const val MIDDLE_FADE_OUT_MS = 900L

    /** Single sounds of a place: the first after a while, then far apart. */
    const val RARE_FIRST_SEC = 11.0f
    const val RARE_GAP_SEC = 8.0f
    const val RARE_SPREAD_SEC = 11.0f
    const val RARE_LONGEST_SEC = 7.0f

    /** Music (IW-222). Levels are the volume of the player: the desk is soft, the world a little more present. */
    const val MUSIC_DESK_LEVEL = 0.20f
    const val MUSIC_WORLD_LEVEL = 0.26f

    /** While the ink world waits the same piece goes on, thinner and farther. */
    const val MUSIC_WAIT_FACTOR = 0.55f

    /** While a stroke is drawn the desk piece gives way. */
    const val MUSIC_STROKE_FACTOR = 0.45f

    /** At a call of the being or a touch the world's music steps back for a few seconds. */
    const val MUSIC_STEP_BACK_FACTOR = 0.6f
    const val MUSIC_STEP_BACK_SEC = 4.0f

    /** The desk piece begins this long after the paper has opened. */
    const val MUSIC_DESK_DELAY_SEC = 2.0f

    /** Silence before the colour: the world's music comes in after it. */
    const val MUSIC_BLOOM_SILENCE_SEC = 0.8f

    /** Fades of the music: in, out, a change of level (down is quick, up is slow), and the joint of a loop. */
    const val MUSIC_FADE_IN_MS = 3000L
    const val MUSIC_FADE_OUT_MS = 2000L
    const val MUSIC_SEAL_FADE_MS = 1800L
    const val MUSIC_LEVEL_DOWN_MS = 600L
    const val MUSIC_LEVEL_UP_MS = 2500L
    const val MUSIC_CROSSFADE_MS = 3500L
    /** A piece that stops with no more than this left has come to its end; before that a player was lost. */
    const val MUSIC_END_MS = 1500L
    const val MUSIC_RETRY_SEC = 0.5f

    const val STRIKE_CUE_MAX_DELAY_NS = 300_000_000L

    /** STAND-IN for the world's music: a guqin phrase, far apart (first after a while, then gap + spread seconds). */
    val MUSIC_STAND_IN_FIRST_SEC = if (NEW_WAY_IN) 14.0f else 6.0f
    const val MUSIC_STAND_IN_GAP_SEC = 28.0f
    const val MUSIC_STAND_IN_SPREAD_SEC = 20.0f
    const val MUSIC_STAND_IN_PHRASE = 0.30f
    const val MUSIC_STAND_IN_PHRASE_SEC = 6.0f

    /** Master multiplier applied via controller volume on point sounds; never raises `PointSound.gain`. */
    const val POINT_MASTER_GAIN = 0.50f

    /** Fade-in time of point sounds as colours spread. */
    const val POINT_FADE_IN_MS = 4000L

    /** Fade-out time of point sounds on Return. */
    const val POINT_FADE_OUT_MS = 1400L

    /** Reverb contribution for `ObjectAudioComponent` point sources (0..1). */
    const val POINT_REVERB_VOLUME = 0.35f

    /** Omnidirectional directivity pattern (0 = equal in all directions). */
    const val POINT_DIRECTIVITY_PATTERN = 0f

    /** Directivity sharpness (0 = widest radiation). */
    const val POINT_DIRECTIVITY_SHARPNESS = 0f

    /** Maximum simultaneous active audio controllers across ambient, points, music (two while a loop cross-fades), calls, and motion foley (IW-40). */
    const val MAX_ACTIVE_PLAYERS = 8

    /** Motion foley base level — kept subtle under ambient music and never cartoonish (IW-40). */
    const val MOTION_MASTER_GAIN = 0.28f

    /** Maximum allowed volume for any single motion foley event. */
    const val MOTION_MAX_VOLUME = 0.42f

    /** Playback speed / pitch mapping from subject `size` (0 = small/high, 1 = large/low). */
    const val PITCH_SMALL = 1.38f
    const val PITCH_LARGE = 0.68f
    const val PITCH_MIN = 0.55f
    const val PITCH_MAX = 1.65f
    const val PITCH_JITTER = 0.08f

    /** Call tuning: rare idle, soft near, full prompt touch (IW-40). */
    const val IDLE_CALL_GAP_SEC = 14.0f
    const val IDLE_CALL_GAIN = 0.50f
    const val NEAR_CALL_GAIN = 0.62f
    const val VOICE_PITCH_RANGE = 0.28f

    /** How far a sound without a note may wander in speed each time, so no two strokes are alike. */
    const val EVENT_SPEED_WANDER = 0.05f

    /**
     * A living call is counted once at this level. The meadow bed is the meadow file's RMS times [AMBIENT_VOLUME]
     * (0.08254 × 0.28 = 0.02311). Eight decibels above that bed, as amplitude, is about 0.058. Calm then multiplies
     * by 0.85, and that product stays under the compose clamp, so a file whose loudest 100 ms sits near 0.11 clears
     * the bed. The SDK prints no numeric curve: full volume inside [CALL_SOUND_RADIUS] (the farther named distance)
     * and (radius / distance)² past it.
     */
    const val VOICE_CALL_VOLUME = 0.82f
    const val CALL_SOUND_RADIUS = 7f

    fun callAttenuation(distanceM: Float): Float {
        val d = distanceM.coerceAtLeast(0.01f)
        if (d <= CALL_SOUND_RADIUS) return 1f
        val ratio = CALL_SOUND_RADIUS / d
        return ratio * ratio
    }

    /** One-shot volume for each [SoundEvent] played through `ChannelAudioComponent`. */
    val EVENT_VOLUMES: Map<SoundEvent, Float> = mapOf(
        SoundEvent.BRUSH to 0.35f,
        SoundEvent.ENTER to 0.55f,
        SoundEvent.BLOOM to 0.50f,
        SoundEvent.SUN to 0.38f,
        SoundEvent.RETURN to 0.45f,
        SoundEvent.BUBBLE to 0.35f,
        SoundEvent.CHIME to 0.40f,
        SoundEvent.GUQIN_PLUCK to 0.60f,
        SoundEvent.GUQIN_PHRASE to 0.55f,
        SoundEvent.CREATURE to 0.45f,
        SoundEvent.FAR_BIRD to 0.34f,
        SoundEvent.DROP to 0.30f,
        SoundEvent.GUST to 0.34f,
        SoundEvent.FROG to 0.28f,
        SoundEvent.THUNDER to 0.50f,
        SoundEvent.SEAL_STRIKE to 0.38f,
        SoundEvent.WAY_SEAL to 0.38f,
        SoundEvent.WAY_PAPER to 0.44f,
        SoundEvent.WAY_WAIT to 0.42f,
        SoundEvent.WAY_NOTE to 0.50f,
        SoundEvent.PAPER_WIND to 0.44f,
        SoundEvent.PAPER_WIND_TAIL to 0.42f,
        SoundEvent.PAPER_UNWIND to 0.42f,
        SoundEvent.SCROLL_ROLL to 0.40f,
        SoundEvent.SCROLL_UNROLL to 0.40f,
        SoundEvent.SCROLL_LAY to 0.38f,
        SoundEvent.SHEET_OPEN to 0.40f,
        SoundEvent.BRUSH_STROKE to 0.40f,
        SoundEvent.JADE_CRACK to 0.30f,
        SoundEvent.JADE_BREAK to 0.32f,
        SoundEvent.COLOUR_COMES to 0.34f,
        SoundEvent.FX_SOFT to 0.30f,
        SoundEvent.FX_WOOD to 0.32f,
        SoundEvent.FX_STONE to 0.28f,
        SoundEvent.FX_METAL to 0.26f,
        SoundEvent.FX_WHOOSH to 0.26f,
    )

    fun eventVolume(event: SoundEvent): Float =
        if (event.name.startsWith("VOICE_")) VOICE_CALL_VOLUME else EVENT_VOLUMES[event] ?: 0.5f
}
