package dev.inkweaver.app.form

/** Every building-block action the AI may put inside a `life` step list (IW-33). */
enum class LifeAction {
    // Place
    LOOK, TURN_AWAY, COME, PASS_BY, LEAVE, CIRCLE, HIDE, HOME,
    // Body
    CROUCH, STRETCH, HOP, SHAKE, NOD, SWAY, SPIN, SWELL, SHRINK, LIE_DOWN, RISE,
    // World
    GLOW, PETALS, INK_RIPPLE, WATER_RING, MIST, BUBBLES, SPARKS,
    // Other
    CALL, WAIT,
}

/** Kind of sound (not an animal) carried by `life.voice` (IW-33). */
enum class VoiceFamily {
    MEOW, BARK, CHIRP, NEIGH, MOO, ROAR, GROWL, HISS, SQUEAK,
    BELL, WOOD, STRING, WATER, WIND, NONE,
}

/** Optional movement hint on a `limb` or `fan`, read and kept for the legs work (IW-33). */
enum class PartMove { STEP, FLAP, WAG, SWAY, WAVE }

/** One step inside `life.idle`, `life.near`, or one of `life.touch`'s answer lists. */
data class LifeStep(
    val action: LifeAction,
    val far: Float = 0f,
    val speed: Float = 1f,
    val strength: Float = 0.6f,
    val times: Int = 1,
    val secs: Float = 0.8f,
)

/** How the thing sounds: a sound [family] plus a pitch offset in `-1f..1f`. */
data class LifeVoice(
    val family: VoiceFamily = VoiceFamily.NONE,
    val pitch: Float = 0f,
)

/**
 * The AI-authored life plan for any drawn thing (IW-33). Clamped and sanitised by `LifeParser`; when absent or unusable,
 * [LifeDefaults] supplies a gentle default from `kind` and `nature.temper`.
 */
class LifePlan(
    val mood: String = "",
    val size: Float = 0.4f,
    val idle: List<LifeStep> = emptyList(),
    val near: List<LifeStep> = emptyList(),
    val touch: List<List<LifeStep>> = emptyList(),
    val voice: LifeVoice = LifeVoice(),
) {
    /** True when any step moves the subject across the ground. */
    val moves: Boolean by lazy {
        val all = idle + near + touch.flatten()
        all.any { it.action in PLACE_MOVES }
    }

    companion object {
        val PLACE_MOVES = setOf(
            LifeAction.COME, LifeAction.PASS_BY, LifeAction.LEAVE,
            LifeAction.CIRCLE, LifeAction.HIDE, LifeAction.HOME,
        )
    }
}

/** The four former fixed tempers, kept as reusable default step lists and tests (IW-33). */
object LifeDefaults {

    fun voiceFrom(v: Voice): VoiceFamily = when (v) {
        Voice.CAT -> VoiceFamily.MEOW
        Voice.DOG -> VoiceFamily.BARK
        Voice.BIRD -> VoiceFamily.CHIRP
        Voice.HORSE -> VoiceFamily.NEIGH
        Voice.COW -> VoiceFamily.MOO
        Voice.ROAR -> VoiceFamily.ROAR
        Voice.NONE -> VoiceFamily.NONE
    }

    fun forTemper(temper: Temper, voice: Voice = Voice.NONE): LifePlan {
        val lv = LifeVoice(voiceFrom(voice))
        val idle = listOf(LifeStep(LifeAction.LOOK, secs = 1.3f))
        return when (temper) {
            Temper.SHY -> LifePlan(
                mood = "shy", size = 0.35f, idle = idle,
                touch = listOf(listOf(
                    LifeStep(LifeAction.CALL),
                    LifeStep(LifeAction.LEAVE, far = 2.5f, speed = 1.0f, secs = 2.0f),
                    LifeStep(LifeAction.LOOK, secs = 2.2f),
                    LifeStep(LifeAction.CALL),
                    LifeStep(LifeAction.HOME, speed = 0.9f, secs = 2.5f),
                )),
                voice = lv,
            )
            Temper.FRIENDLY -> LifePlan(
                mood = "friendly", size = 0.4f, idle = idle,
                touch = listOf(listOf(
                    LifeStep(LifeAction.CALL),
                    LifeStep(LifeAction.PASS_BY, far = 0.9f, speed = 0.9f, secs = 3.2f),
                    LifeStep(LifeAction.CALL),
                    LifeStep(LifeAction.WAIT, secs = 0.9f),
                    LifeStep(LifeAction.HOME, speed = 0.9f, secs = 3.0f),
                )),
                voice = lv,
            )
            Temper.FIERCE -> LifePlan(
                mood = "fierce", size = 0.78f, idle = idle,
                touch = listOf(listOf(
                    LifeStep(LifeAction.LOOK, secs = 0.3f),
                    LifeStep(LifeAction.CROUCH, strength = 0.8f, secs = 0.8f),
                    LifeStep(LifeAction.CALL),
                    LifeStep(LifeAction.COME, far = 3.2f, speed = 0.5f, secs = 2.0f),
                    LifeStep(LifeAction.CIRCLE, far = 1.6f, speed = 0.7f, secs = 2.6f),
                    LifeStep(LifeAction.HOME, speed = 0.7f, secs = 2.2f),
                )),
                voice = lv,
            )
            Temper.CALM -> LifePlan(
                mood = "calm", size = 0.5f, idle = idle,
                touch = listOf(
                    listOf(
                        LifeStep(LifeAction.CALL),
                        LifeStep(LifeAction.LOOK, secs = 1.5f),
                        LifeStep(LifeAction.NOD, strength = 0.5f, secs = 0.6f),
                    ),
                    listOf(
                        LifeStep(LifeAction.CALL),
                        LifeStep(LifeAction.PASS_BY, far = 0.9f, speed = 0.85f, secs = 3.0f),
                        LifeStep(LifeAction.WAIT, secs = 0.8f),
                        LifeStep(LifeAction.HOME, speed = 0.85f, secs = 2.8f),
                    ),
                ),
                voice = lv,
            )
        }
    }

    /** Gentle fallback for objects/landscapes/abstract drawings with no usable `life`. */
    fun forKind(kind: DesignKind, nature: Nature): LifePlan = when (kind) {
        DesignKind.CREATURE -> forTemper(nature.temper, nature.voice)
        DesignKind.OBJECT -> LifePlan(
            mood = "quiet object", size = 0.5f,
            touch = listOf(listOf(LifeStep(LifeAction.SWAY, strength = 0.4f, secs = 1.0f), LifeStep(LifeAction.INK_RIPPLE))),
            voice = LifeVoice(VoiceFamily.WOOD),
        )
        DesignKind.LANDSCAPE -> LifePlan(
            mood = "still landscape", size = 0.9f,
            touch = listOf(listOf(LifeStep(LifeAction.MIST), LifeStep(LifeAction.SWAY, strength = 0.25f, secs = 1.2f))),
            voice = LifeVoice(VoiceFamily.WIND),
        )
        DesignKind.ABSTRACT -> LifePlan(
            mood = "drifting ink", size = 0.4f,
            touch = listOf(listOf(LifeStep(LifeAction.SWAY, strength = 0.5f, secs = 1.1f), LifeStep(LifeAction.CALL))),
            voice = LifeVoice(VoiceFamily.BELL),
        )
    }
}
