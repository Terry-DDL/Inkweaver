package dev.inkweaver.app.form

import kotlin.math.abs

/** Every building-block action the AI may put inside a `life` step list (IW-33). */
enum class LifeAction {
    // Place
    LOOK, TURN_AWAY, COME, PASS_BY, LEAVE, CIRCLE, HIDE, HOME,
    // Body
    CROUCH, STRETCH, HOP, SHAKE, NOD, SWAY, SPIN, SWELL, SHRINK, LIE_DOWN, RISE,
    // Other forms of the same body, and leaving the ground (IW-50)
    REAR, COIL, FLATTEN, SPREAD, FLY, DIVE,
    // World
    GLOW, PETALS, INK_RIPPLE, WATER_RING, MIST, BUBBLES, SPARKS,
    // Other
    CALL, WAIT,
}

/** Kind of sound (not an animal) carried by `life.voice` (IW-33). */
enum class VoiceFamily {
    MEOW, BARK, CHIRP, NEIGH, MOO, ROAR, GROWL, HISS, SQUEAK,
    GRUNT, BLEAT, CROAK, SONG,
    BELL, WOOD, STRING, WATER, WIND, NONE,
}

/** Material timbre for motion and contact sounds (IW-40). */
enum class SubjectMaterial {
    SOFT, WOOD, METAL, STONE, PAPER, SHELL, WATER, AIR;

    companion object {
        fun defaultFor(kind: DesignKind, skin: SkinPattern, setting: Setting?): SubjectMaterial = when {
            setting == Setting.UNDERWATER -> WATER
            skin == SkinPattern.PLANKS -> WOOD
            skin == SkinPattern.SCALES -> SHELL
            skin == SkinPattern.FEATHERS || skin == SkinPattern.CLOUDS -> AIR
            kind == DesignKind.ABSTRACT -> PAPER
            kind == DesignKind.OBJECT -> WOOD
            kind == DesignKind.LANDSCAPE -> STONE
            else -> SOFT
        }
    }
}

/** Optional movement hint on a `limb` or `fan`, read by the procedural rig (IW-33). */
enum class PartMove { STEP, FLAP, WAG, SWAY, WAVE }

/** What bears the subject as it travels (IW-39). */
enum class MotionCarry { GROUND, FLOAT, ROLL }

/** Axis along which the body spine wave bends (IW-39). */
enum class WaveAxis { SIDE, UP }

/** How ground-reaching legs take turns around a cycle (IW-39). */
enum class LegOrder { ALTERNATE, RIPPLE, TOGETHER, PAIRS }

/**
 * Single parametric locomotion description for any drawn subject (IW-39).
 * All fields are clamped on construction and defaulted from geometry when omitted.
 */
data class MotionParams(
    val carry: MotionCarry = MotionCarry.GROUND,
    val wave: Float = 0f,
    val waveAxis: WaveAxis = WaveAxis.SIDE,
    val waveLen: Float = 1.0f,
    val spring: Float = 0.08f,
    val stride: Float = 0.45f,
    val tempo: Float = 1.0f,
    val lift: Float = 0.14f,
    val order: LegOrder = LegOrder.ALTERNATE,
    val lean: Float = 0.35f,
    val squash: Float = 0.25f,
    val headingDeg: Float = 0f,
    /** A body that pushes itself along in beats, or hangs and bobs: how strongly, 0 to 1 (IW-73). */
    val pulse: Float = 0f,
) {
    /** Returns a copy with every number guaranteed finite and inside safe limits. */
    fun clamped(): MotionParams = MotionParams(
        carry = carry,
        wave = finite(wave, 0f).coerceIn(0f, 1f),
        waveAxis = waveAxis,
        waveLen = finite(waveLen, 1.0f).coerceIn(0.25f, 4.0f),
        spring = finite(spring, 0.08f).coerceIn(0f, 1f),
        stride = finite(stride, 0.45f).coerceIn(0.05f, 2.5f),
        tempo = finite(tempo, 1.0f).coerceIn(0.2f, 3.0f),
        lift = finite(lift, 0.14f).coerceIn(0f, 1.5f),
        order = order,
        lean = finite(lean, 0.35f).coerceIn(0f, 1f),
        squash = finite(squash, 0.25f).coerceIn(0f, 1f),
        headingDeg = finite(headingDeg, 0f).coerceIn(-180f, 180f),
        pulse = finite(pulse, 0f).coerceIn(0f, 1f),
    )

    companion object {
        internal const val LONG_BODY_WAVE = 0.55f
        private const val LONG_BODY_ASPECT = 1.45f
        internal data class ShapeDefaults(val motion: MotionParams, val longLegless: Boolean)

        /** What floats and hardly swims with its spine, or pushes with all of itself at once, hangs there and beats. */
        fun hanging(carry: MotionCarry, wave: Float, order: LegOrder, squash: Float): Float =
            if (carry == MotionCarry.FLOAT && (wave < 0.35f || order == LegOrder.TOGETHER || squash >= 0.5f)) 0.6f else 0f

        private fun finite(v: Float, fallback: Float): Float = if (v.isFinite()) v else fallback

        /**
         * Derives sensible default motion numbers purely from geometry and setting, with no subject names.
         */
        fun deriveFromShape(
            parts: List<Part> = emptyList(),
            setting: Setting? = null,
            legacyGait: Gait = Gait.NONE,
            groundY: Float = 0f,
        ): MotionParams = shapeDefaults(parts, setting, legacyGait, groundY).motion

        internal fun shapeDefaults(
            parts: List<Part>,
            setting: Setting?,
            legacyGait: Gait,
            groundY: Float = 0f,
        ): ShapeDefaults {
            val anyExplicitMove = parts.any { it is Limb && it.move != null }
            val stepLimbs = parts.filterIsInstance<Limb>().filter { limb ->
                limb.move == PartMove.STEP || (!anyExplicitMove && LegGuard.isLeg(limb))
            }
            var legCount = 0
            var avgLegHeight = 0f
            for (l in stepLimbs) {
                val n = l.nodes.size / 4
                if (n < 2) continue
                val h = (l.nodes[1] - l.nodes[(n - 1) * 4 + 1]).coerceAtLeast(0.12f)
                val mult = if (l.mirror) 2 else 1
                legCount += mult
                avgLegHeight += h * mult
            }
            if (legCount > 0) avgLegHeight /= legCount else avgLegHeight = 0.7f

            var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
            for (p in parts) {
                when (p) {
                    is Limb -> {
                        var i = 0
                        while (i + 2 < p.nodes.size) {
                            val x = p.nodes[i]; val y = p.nodes[i + 1]; val z = p.nodes[i + 2]
                            if (x < minX) minX = x; if (x > maxX) maxX = x
                            if (y < minY) minY = y; if (y > maxY) maxY = y
                            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
                            i += 4
                        }
                    }
                    is Ball -> if (!p.cut) {
                        minX = minOf(minX, p.center.x - p.radii.x); maxX = maxOf(maxX, p.center.x + p.radii.x)
                        minY = minOf(minY, p.center.y - p.radii.y); maxY = maxOf(maxY, p.center.y + p.radii.y)
                        minZ = minOf(minZ, p.center.z - p.radii.z); maxZ = maxOf(maxZ, p.center.z + p.radii.z)
                    }
                    is Box -> {
                        minX = minOf(minX, p.center.x - p.half.x); maxX = maxOf(maxX, p.center.x + p.half.x)
                        minY = minOf(minY, p.center.y - p.half.y); maxY = maxOf(maxY, p.center.y + p.half.y)
                        minZ = minOf(minZ, p.center.z - p.half.z); maxZ = maxOf(maxZ, p.center.z + p.half.z)
                    }
                }
            }
            val spanX = if (minX <= maxX) (maxX - minX) else 1.0f
            val spanY = if (minY <= maxY) (maxY - minY) else 1.0f
            val spanZ = if (minZ <= maxZ) (maxZ - minZ) else 1.0f
            val clearance = if (minY <= maxY) (minY - groundY) else 0f
            val elongated = spanX > spanY * LONG_BODY_ASPECT
            val longest = maxOf(spanX, spanY, spanZ)
            val crossSpan = maxOf(minOf(spanX, spanY), minOf(spanY, spanZ), minOf(spanZ, spanX))
            val longLegless = legCount == 0 && parts.any { it is Limb } &&
                longest > crossSpan * LONG_BODY_ASPECT

            val carry = when {
                // Legs stand on any ground, also on the seabed, unless the drawing swims or flies.
                legCount > 0 && legacyGait != Gait.SWIM && legacyGait != Gait.FLY -> MotionCarry.GROUND
                setting == Setting.UNDERWATER || setting == Setting.AIR -> MotionCarry.FLOAT
                legacyGait == Gait.SWIM || legacyGait == Gait.FLY -> MotionCarry.FLOAT
                legacyGait != Gait.NONE && clearance > 0.35f && legCount == 0 -> MotionCarry.FLOAT
                else -> MotionCarry.GROUND
            }
            val wave = when {
                legacyGait == Gait.NONE && carry == MotionCarry.GROUND -> 0f
                carry == MotionCarry.FLOAT && legCount == 0 -> 0.65f
                legCount == 0 && elongated -> LONG_BODY_WAVE
                legCount >= 8 -> 0.45f
                else -> 0.08f
            }
            val waveAxis = if (carry == MotionCarry.GROUND && legCount == 0 && elongated) WaveAxis.UP else WaveAxis.SIDE
            val spring = when {
                legacyGait == Gait.HOP -> 0.85f
                carry == MotionCarry.FLOAT -> 0.18f
                legCount == 0 -> 0.25f
                else -> 0.10f
            }
            val order = when {
                legacyGait == Gait.HOP -> LegOrder.TOGETHER
                legCount >= 8 -> LegOrder.RIPPLE
                else -> LegOrder.ALTERNATE
            }
            val stride = if (legCount > 0) (avgLegHeight * 0.60f).coerceIn(0.16f, 0.90f) else (spanX * 0.45f).coerceIn(0.20f, 0.90f)
            val lift = if (legCount > 0) (avgLegHeight * 0.22f).coerceIn(0.04f, 0.28f) else 0.0f
            val squash = if (spring > 0.4f) 0.55f else 0.22f
            val lean = if (carry == MotionCarry.FLOAT) 0.55f else 0.35f
            val waveLen = if (elongated && abs(spanX) > 1.5f) 1.35f else 0.95f

            val motion = MotionParams(
                carry = carry,
                wave = wave,
                waveAxis = waveAxis,
                waveLen = waveLen,
                spring = spring,
                stride = stride,
                tempo = if (legCount >= 8) 1.25f else 1.0f,
                lift = lift,
                order = order,
                lean = lean,
                squash = squash,
                headingDeg = 0f,
                pulse = hanging(carry, wave, order, squash),
            ).clamped()
            return ShapeDefaults(motion, longLegless)
        }
    }
}

/** One step inside `life.idle`, `life.near`, or one of `life.touch`'s answer lists. */
data class LifeStep(
    val action: LifeAction,
    val far: Float = 0f,
    val speed: Float = 1f,
    val strength: Float = 0.6f,
    val times: Int = 1,
    val secs: Float = 0.8f,
)

/** A form the same body can take; the drawing is only the first of them (IW-50). */
enum class Posture { DRAWN, STRETCH, COIL, REAR, FLAT, SPREAD }

/** How much this being is able to do, each 0 to 1 (IW-50). */
data class LifeCan(
    val fly: Float = 0f,
    val dive: Float = 0f,
    val gallop: Float = 0f,
    val creep: Float = 0.3f,
    val leap: Float = 0f,
    val rear: Float = 0.7f,
    val coil: Float = 0.6f,
    val flat: Float = 0.6f,
    val spread: Float = 0.5f,
) {
    companion object {
        /** For an answer without numbers: what beats or floats may take off, what has legs may run. */
        fun derive(motion: MotionParams, wings: Boolean, legs: Boolean): LifeCan {
            val floats = motion.carry == MotionCarry.FLOAT
            return LifeCan(
                fly = if (wings) 0.8f else if (floats) 0.35f else 0f,
                dive = if (floats) 0.6f else 0f,
                gallop = if (legs) 0.6f else 0f,
                leap = if (legs) motion.spring else 0f,
                coil = if (motion.wave > 0.4f) 0.9f else 0.55f,
                spread = if (wings) 0.95f else 0.5f,
            )
        }
    }
}

/** How strongly the four inner values answer what the person does, each 0 to 1. */
data class LifeTemper(val fear: Float = 0.3f, val curiosity: Float = 0.5f, val anger: Float = 0.2f, val play: Float = 0.3f) {
    companion object {
        /** For an answer without numbers: from its mood words, its size and what its `near` and `touch` steps do. */
        fun derive(mood: String, size: Float, steps: List<LifeStep>): LifeTemper {
            val words = mood.lowercase()
            fun said(vararg stems: String) = if (stems.any { it in words }) 0.4f else 0f
            fun done(vararg actions: LifeAction) =
                if (steps.isEmpty()) 0f else steps.count { it.action in actions }.toFloat() / steps.size
            return LifeTemper(
                fear = (0.2f + said("shy", "timid", "scared", "nervous", "fear") - 0.2f * size +
                    done(LifeAction.LEAVE, LifeAction.HIDE, LifeAction.TURN_AWAY, LifeAction.SHRINK)).coerceIn(0f, 1f),
                curiosity = (0.35f + said("curious", "friend", "gentle", "kind", "loving") +
                    done(LifeAction.LOOK, LifeAction.COME)).coerceIn(0f, 1f),
                anger = (said("fierce", "angry", "proud", "wild", "guard", "grumpy") + 0.3f * size +
                    done(LifeAction.CROUCH, LifeAction.SWELL, LifeAction.STRETCH)).coerceIn(0f, 1f),
                play = (0.2f + said("play", "happy", "lively", "cheer", "joy") +
                    done(LifeAction.HOP, LifeAction.SPIN, LifeAction.CIRCLE, LifeAction.PASS_BY)).coerceIn(0f, 1f),
            )
        }
    }
}

/** How the thing sounds: a sound [family] plus a pitch offset in `-1f..1f`. */
data class LifeVoice(
    val family: VoiceFamily = VoiceFamily.NONE,
    val pitch: Float = 0f,
    /** Drawn legs, or -1 when the family is already the call. */
    val legs: Int = -1,
    val winged: Boolean = false,
    val water: Boolean = false,
)

/**
 * The AI-authored life plan for any drawn thing (IW-33/IW-39). Clamped and sanitised by `LifeParser`; when absent or
 * unusable, [LifeDefaults] supplies a gentle default from `kind` and `nature.temper`.
 */
class LifePlan(
    val mood: String = "",
    val size: Float = 0.4f,
    val idle: List<LifeStep> = emptyList(),
    val near: List<LifeStep> = emptyList(),
    val touch: List<List<LifeStep>> = emptyList(),
    val voice: LifeVoice = LifeVoice(),
    val motion: MotionParams? = null,
    val material: SubjectMaterial? = null,
    /** "When this, then that", invented for this drawing (IW-43). */
    val rules: List<ActRule> = emptyList(),
    val temper: LifeTemper? = null,
    /** What the body is able to do, or null when the answer does not say (IW-50). */
    val can: LifeCan? = null,
    /** One moment of surprise invented for this drawing, shown rarely (IW-50). */
    val trick: List<LifeStep> = emptyList(),
    /** Its relationship with the person (IW-63), or null when the answer does not say. */
    val bond: Bond? = null,
    /** The longest measure of this being as it stands there, in metres; null leaves it the size of the drawing (IW-66). */
    val stature: Float? = null,
    /** What it does by itself (IW-73); empty when the answer does not say. */
    val own: List<OwnEntry> = emptyList(),
    /** The drawing was made from the front (+z), whatever shape the body has seen from above (IW-75). */
    val front: Boolean = false,
    /** A thing that is not alive leans toward the person (above 0) or away from them (below 0) (IW-95). */
    val heed: Float = 0f,
) {
    fun effectiveOwn(): List<OwnEntry> = own.ifEmpty { OwnLives.derive(effectiveTemper()) }

    fun effectiveTemper(): LifeTemper = temper ?: LifeTemper.derive(mood, size, near + touch.flatten())

    /** True when any step translates the subject across the world. */
    val moves: Boolean by lazy {
        val all = idle + near + touch.flatten()
        all.any { it.action in PLACE_MOVES }
    }

    /** Returns explicit [material] when provided, otherwise derives a default from kind, skin, and setting. */
    fun effectiveMaterial(design: FormDesign? = null): SubjectMaterial =
        material ?: if (design != null) {
            SubjectMaterial.defaultFor(design.kind, design.skin.pattern, design.world.setting)
        } else {
            SubjectMaterial.SOFT
        }

    /** Returns explicit [motion] when provided, otherwise derives defaults from [design] shape and legacy nature. */
    fun effectiveMotion(design: FormDesign? = null): MotionParams =
        motion?.clamped() ?: if (design != null) {
            MotionParams.deriveFromShape(design.parts, design.world.setting, design.nature.gait)
        } else {
            MotionParams()
        }

    companion object {
        val PLACE_MOVES = setOf(
            LifeAction.COME, LifeAction.PASS_BY, LifeAction.LEAVE,
            LifeAction.CIRCLE, LifeAction.HIDE, LifeAction.HOME,
        )
    }
}

/** The four former fixed tempers, kept only as reusable default step lists and tests (IW-33/IW-39). */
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
            mood = "curious ink spirit", size = 0.4f,
            motion = MotionParams(
                carry = MotionCarry.FLOAT,
                wave = 0.25f,
                waveAxis = WaveAxis.SIDE,
                waveLen = 0.9f,
                spring = 0.16f,
                stride = 0.4f,
                tempo = 0.9f,
                lift = 0.08f,
                order = LegOrder.ALTERNATE,
                lean = 0.45f,
                squash = 0.2f,
            ),
            idle = listOf(
                LifeStep(LifeAction.SWELL, strength = 0.4f, secs = 1.4f),
                LifeStep(LifeAction.SWAY, strength = 0.4f, secs = 1.6f),
            ),
            touch = listOf(
                listOf(
                    LifeStep(LifeAction.CALL),
                    LifeStep(LifeAction.INK_RIPPLE),
                    LifeStep(LifeAction.COME, far = 2.6f, speed = 1.0f, secs = 1.5f),
                    LifeStep(LifeAction.SWELL, strength = 0.55f, secs = 0.9f),
                    LifeStep(LifeAction.LEAVE, far = 2.4f, speed = 1.1f, secs = 1.6f),
                    LifeStep(LifeAction.HOME, speed = 0.9f, secs = 1.8f),
                ),
            ),
            voice = LifeVoice(VoiceFamily.BELL),
        )
    }
}
