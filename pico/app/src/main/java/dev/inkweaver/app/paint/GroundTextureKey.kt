package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting

/**
 * Cache key for the ground disc texture. Includes [patchSeed] whenever [GroundLight] patches
 * are active so sunny/shaded ground patterns stay aligned with plants across seeds.
 */
data class GroundTextureKey(
    val ground: Ground,
    val mood: Mood,
    val setting: Setting?,
    val patchSeed: Long,
    /** Only water keeps the light in its picture, as the glint toward the sun. Empty elsewhere. */
    val glint: List<Float> = emptyList(),
    /** Debug-only air-world sample mode so cached ground/near-ground pictures distinguish today, A and B (IW-141). */
    val airSample: AirSample = AirSample.TODAY,
) {
    companion object {
        fun of(
            ground: Ground,
            mood: Mood,
            setting: Setting?,
            seed: Long,
            hasPatches: Boolean,
            light: FloatArray = Painter.LIGHT,
            airSample: AirSample = AirSample.TODAY,
        ): GroundTextureKey = GroundTextureKey(
            ground = ground,
            mood = mood,
            setting = setting,
            patchSeed = if (hasPatches) seed else 0L,
            glint = if (ground == Ground.WATER) light.asList() else emptyList(),
            airSample = if (ground == Ground.CLOUD) airSample else AirSample.TODAY,
        )
    }
}

/**
 * Tracks a two-part (colour + ink) texture binding atomically: clears [key] before binding
 * starts and records the new key only after both uploads succeed.
 */
internal class AtomicTextureKey<K> {
    var key: K? = null
        private set

    fun bindPair(newKey: K, bindColor: () -> Unit, bindInk: () -> Unit) {
        key = null
        bindColor()
        bindInk()
        key = newKey
    }

    fun clear() {
        key = null
    }
}
