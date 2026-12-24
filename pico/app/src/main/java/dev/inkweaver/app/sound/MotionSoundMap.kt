package dev.inkweaver.app.sound

import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SubjectMaterial
import dev.inkweaver.app.touch.MotionSoundEvent
import dev.inkweaver.app.touch.MotionSoundKind

/** Resolved playback instruction for one sound: neutral file + shaped volume + SDK playback speed/pitch. */
data class SoundCue(
    val event: SoundEvent,
    val volume: Float,
    val speed: Float,
)

/**
 * Pure-Kotlin table mapping `(material, ground, event)` to one of the neutral recordings in `assets/audio/`, shaped by
 * loudness, size-based pitch, and gentle jitter (IW-40). Zero animal or single-object cases.
 */
object MotionSoundMap {

    fun resolve(
        ev: MotionSoundEvent,
        material: SubjectMaterial,
        ground: Ground,
        setting: Setting?,
        jitter: Float = 0f,
    ): SoundCue {
        val underwater = setting == Setting.UNDERWATER
        val sound = when {
            ev.kind == MotionSoundKind.SPLASH -> SoundEvent.BUBBLE
            underwater && (ev.kind == MotionSoundKind.STROKE || ev.kind == MotionSoundKind.PUSH || ev.kind == MotionSoundKind.LAND) -> SoundEvent.BUBBLE
            ev.kind == MotionSoundKind.STROKE -> when (material) {
                SubjectMaterial.WATER -> SoundEvent.BUBBLE
                SubjectMaterial.PAPER, SubjectMaterial.AIR -> SoundEvent.FX_WHOOSH
                SubjectMaterial.WOOD, SubjectMaterial.SHELL -> SoundEvent.BRUSH
                SubjectMaterial.METAL -> SoundEvent.FX_WHOOSH
                SubjectMaterial.STONE, SubjectMaterial.SOFT -> SoundEvent.FX_WHOOSH
            }
            ev.kind == MotionSoundKind.SLIDE -> when (ground) {
                Ground.WATER -> SoundEvent.BUBBLE
                Ground.GRASS, Ground.SNOW -> SoundEvent.BRUSH
                Ground.SAND -> SoundEvent.FX_STONE
                Ground.CLOUD -> SoundEvent.FX_WHOOSH
            }
            ev.kind == MotionSoundKind.ROLL -> when (material) {
                SubjectMaterial.WOOD, SubjectMaterial.SHELL -> SoundEvent.FX_WOOD
                SubjectMaterial.METAL -> SoundEvent.FX_METAL
                SubjectMaterial.STONE -> SoundEvent.FX_STONE
                SubjectMaterial.WATER -> SoundEvent.BUBBLE
                else -> when (ground) {
                    Ground.SAND -> SoundEvent.FX_STONE
                    Ground.WATER -> SoundEvent.BUBBLE
                    else -> SoundEvent.FX_SOFT
                }
            }
            ev.kind == MotionSoundKind.BUMP -> when (material) {
                SubjectMaterial.METAL -> SoundEvent.FX_METAL
                SubjectMaterial.WOOD, SubjectMaterial.SHELL -> SoundEvent.FX_WOOD
                SubjectMaterial.STONE -> SoundEvent.FX_STONE
                SubjectMaterial.WATER -> SoundEvent.BUBBLE
                else -> SoundEvent.FX_SOFT
            }
            ev.kind == MotionSoundKind.PUSH -> when (ground) {
                Ground.WATER -> SoundEvent.BUBBLE
                Ground.CLOUD -> SoundEvent.FX_WHOOSH
                else -> when (material) {
                    SubjectMaterial.AIR, SubjectMaterial.PAPER -> SoundEvent.FX_WHOOSH
                    SubjectMaterial.WOOD, SubjectMaterial.SHELL -> SoundEvent.FX_WOOD
                    SubjectMaterial.METAL -> SoundEvent.FX_METAL
                    else -> SoundEvent.FX_SOFT
                }
            }
            else -> when (ground) { // STEP and LAND: blend material and ground timbre.
                Ground.WATER -> if (underwater) SoundEvent.FX_SOFT else SoundEvent.BUBBLE
                Ground.SNOW -> SoundEvent.BRUSH
                Ground.CLOUD -> SoundEvent.FX_WHOOSH
                Ground.SAND -> when (material) {
                    SubjectMaterial.METAL -> SoundEvent.FX_METAL
                    SubjectMaterial.WOOD, SubjectMaterial.SHELL -> SoundEvent.FX_WOOD
                    else -> SoundEvent.FX_STONE
                }
                Ground.GRASS -> when (material) {
                    SubjectMaterial.METAL -> SoundEvent.FX_METAL
                    SubjectMaterial.WOOD, SubjectMaterial.SHELL -> SoundEvent.FX_WOOD
                    SubjectMaterial.STONE -> SoundEvent.FX_STONE
                    SubjectMaterial.PAPER, SubjectMaterial.AIR -> SoundEvent.BRUSH
                    SubjectMaterial.WATER -> SoundEvent.BUBBLE
                    SubjectMaterial.SOFT -> SoundEvent.FX_SOFT
                }
            }
        }

        val kindGain = when (ev.kind) {
            MotionSoundKind.STEP -> 0.72f
            MotionSoundKind.PUSH -> 0.85f
            MotionSoundKind.LAND -> 1.05f
            MotionSoundKind.STROKE -> 0.68f
            MotionSoundKind.ROLL -> 0.65f
            MotionSoundKind.SLIDE -> 0.52f
            MotionSoundKind.SPLASH -> 0.90f
            MotionSoundKind.BUMP -> 1.00f
        }
        val size = ev.size.coerceIn(0f, 1f)
        val sizeGain = 0.72f + 0.50f * size
        val speedGain = (0.68f + 0.35f * (ev.speed / 1.4f)).coerceIn(0.6f, 1.2f)
        val vol = (SoundTuning.MOTION_MASTER_GAIN * kindGain * ev.strength.coerceIn(0.1f, 1f) * sizeGain * speedGain)
            .coerceIn(0.05f, SoundTuning.MOTION_MAX_VOLUME)

        val basePitch = SoundTuning.PITCH_SMALL + (SoundTuning.PITCH_LARGE - SoundTuning.PITCH_SMALL) * size
        val matPitch = when (material) {
            SubjectMaterial.PAPER, SubjectMaterial.AIR -> 1.12f
            SubjectMaterial.METAL -> 1.08f
            SubjectMaterial.SHELL -> 1.05f
            SubjectMaterial.STONE -> 0.88f
            SubjectMaterial.WATER -> 0.96f
            SubjectMaterial.WOOD -> 1.0f
            SubjectMaterial.SOFT -> 0.98f
        }
        val clampedJitter = jitter.coerceIn(-1f, 1f) * SoundTuning.PITCH_JITTER
        val speed = (basePitch * matPitch + clampedJitter).coerceIn(SoundTuning.PITCH_MIN, SoundTuning.PITCH_MAX)
        return SoundCue(event = sound, volume = vol, speed = speed)
    }
}
