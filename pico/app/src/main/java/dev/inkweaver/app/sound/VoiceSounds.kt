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
    private val AUTHORED = setOf(
        VoiceFamily.MEOW, VoiceFamily.BARK, VoiceFamily.CHIRP, VoiceFamily.NEIGH, VoiceFamily.MOO,
        VoiceFamily.ROAR, VoiceFamily.GROWL, VoiceFamily.HISS, VoiceFamily.SQUEAK,
    )
    private val ASSIGNABLE = setOf(VoiceFamily.NONE, VoiceFamily.WATER, VoiceFamily.WIND)

    /** Longest variant of each living call, in seconds, from the file headers. */
    private val FILE_SECONDS = mapOf(
        SoundEvent.VOICE_CAT to 0.549833f,
        SoundEvent.VOICE_DOG to 0.650000f,
        SoundEvent.VOICE_BIRD to 1.400000f,
        SoundEvent.VOICE_HORSE to 1.235167f,
        SoundEvent.VOICE_COW to 1.610917f,
        SoundEvent.VOICE_ROAR to 2.064542f,
        SoundEvent.VOICE_GROWL to 2.199958f,
        SoundEvent.VOICE_HISS to 0.900000f,
        SoundEvent.VOICE_SQUEAK to 0.400000f,
        SoundEvent.VOICE_BLEAT to 0.709708f,
        SoundEvent.VOICE_CROAK to 1.000000f,
        SoundEvent.VOICE_SONG to 3.400000f,
        SoundEvent.VOICE_GRUNT to 0.480000f,
    )

    fun fileSeconds(event: SoundEvent): Float = FILE_SECONDS[event] ?: 0f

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

    /** A call already carrying legs uses size and kind. Otherwise the authored family. */
    fun eventFor(voice: LifeVoice, size: Float): SoundEvent? {
        if (voice.legs >= 0) return kindCall(voice, size)
        return eventFor(voice.family)
    }

    /** Shapes a [LifeVoice] call with volume scale and SDK playback speed from `size` + `voice.pitch`. */
    fun callCue(voice: LifeVoice, size: Float = 0.4f, gainScale: Float = 1f): SoundCue? {
        val ev = eventFor(voice, size) ?: return null
        val sizePitch = SoundTuning.PITCH_SMALL + (SoundTuning.PITCH_LARGE - SoundTuning.PITCH_SMALL) * size.coerceIn(0f, 1f)
        val speed = (sizePitch * (1f + voice.pitch.coerceIn(-1f, 1f) * SoundTuning.VOICE_PITCH_RANGE))
            .coerceIn(SoundTuning.PITCH_MIN, SoundTuning.PITCH_MAX)
        val vol = (SoundTuning.eventVolume(ev) * gainScale).coerceIn(0.05f, 0.85f)
        return SoundCue(event = ev, volume = vol, speed = speed)
    }

    /** The word for a living call, or null when this thing stays quiet. */
    fun livingWord(
        voice: LifeVoice,
        size: Float,
        legs: Int,
        winged: Boolean,
        water: Boolean,
        movesItself: Boolean,
    ): String? {
        if (voice.legs < 0 && voice.family in AUTHORED) return signWord(eventFor(voice.family)!!)
        if (!movesItself || voice.family !in ASSIGNABLE) return null
        val heard = heardVoice(voice, size, legs, winged, water, true)
        val event = eventFor(heard, size) ?: return null
        return signWord(event)
    }

    /**
     * Keeps an authored family. A thing that moves by itself, and whose family is none or water or wind,
     * takes a call from its size and kind.
     */
    fun heardVoice(
        voice: LifeVoice,
        size: Float,
        legs: Int,
        winged: Boolean,
        water: Boolean,
        movesItself: Boolean,
    ): LifeVoice {
        if (voice.legs < 0 && voice.family in AUTHORED) return voice
        if (!movesItself || voice.family !in ASSIGNABLE) return voice
        val carried = voice.copy(
            legs = if (voice.legs >= 0) voice.legs else legs.coerceAtLeast(0),
            winged = voice.winged || winged,
            water = voice.water || water || voice.family == VoiceFamily.WATER,
        )
        return carried.copy(family = familyOf(kindCall(carried, size)))
    }

    fun signWord(event: SoundEvent): String = when (event) {
        SoundEvent.VOICE_CAT -> "Meow"
        SoundEvent.VOICE_DOG -> "Bark"
        SoundEvent.VOICE_BIRD -> "Sing"
        SoundEvent.VOICE_HORSE -> "Neigh"
        SoundEvent.VOICE_COW -> "Moo"
        SoundEvent.VOICE_ROAR -> "Roar"
        SoundEvent.VOICE_GROWL -> "Growl"
        SoundEvent.VOICE_HISS -> "Hiss"
        SoundEvent.VOICE_SQUEAK -> "Squeak"
        SoundEvent.VOICE_BLEAT -> "Bleat"
        SoundEvent.VOICE_CROAK -> "Croak"
        SoundEvent.VOICE_SONG -> "Song"
        SoundEvent.VOICE_GRUNT -> "Grunt"
        else -> "Call"
    }

    private fun kindCall(voice: LifeVoice, size: Float): SoundEvent {
        val s = size.coerceIn(0f, 1f)
        if (voice.water) return if (s >= 0.7f) SoundEvent.VOICE_SONG else SoundEvent.VOICE_CROAK
        if (voice.winged) return SoundEvent.VOICE_BIRD
        val legs = voice.legs
        return when {
            legs >= 4 && s >= 0.7f -> SoundEvent.VOICE_ROAR
            legs >= 4 && s >= 0.55f -> SoundEvent.VOICE_GRUNT
            legs >= 4 && s >= 0.40f -> SoundEvent.VOICE_BLEAT
            legs >= 4 && s >= 0.22f -> SoundEvent.VOICE_GROWL
            legs >= 4 -> SoundEvent.VOICE_SQUEAK
            legs >= 2 && s >= 0.75f -> SoundEvent.VOICE_ROAR
            legs >= 2 && s >= 0.45f -> SoundEvent.VOICE_DOG
            legs >= 2 -> SoundEvent.VOICE_CAT
            s >= 0.7f -> SoundEvent.VOICE_ROAR
            s >= 0.4f -> SoundEvent.VOICE_GROWL
            else -> SoundEvent.VOICE_HISS
        }
    }

    private fun familyOf(event: SoundEvent): VoiceFamily = when (event) {
        SoundEvent.VOICE_CAT -> VoiceFamily.MEOW
        SoundEvent.VOICE_DOG -> VoiceFamily.BARK
        SoundEvent.VOICE_BIRD -> VoiceFamily.CHIRP
        SoundEvent.VOICE_HORSE -> VoiceFamily.NEIGH
        SoundEvent.VOICE_COW -> VoiceFamily.MOO
        SoundEvent.VOICE_ROAR, SoundEvent.VOICE_CROAK, SoundEvent.VOICE_SONG -> VoiceFamily.ROAR
        SoundEvent.VOICE_GROWL, SoundEvent.VOICE_BLEAT, SoundEvent.VOICE_GRUNT -> VoiceFamily.GROWL
        SoundEvent.VOICE_HISS -> VoiceFamily.HISS
        SoundEvent.VOICE_SQUEAK -> VoiceFamily.SQUEAK
        else -> VoiceFamily.NONE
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
