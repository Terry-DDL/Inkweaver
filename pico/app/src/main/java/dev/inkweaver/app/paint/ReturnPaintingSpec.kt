package dev.inkweaver.app.paint

import dev.inkweaver.app.content.InkStroke
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkyLight

/**
 * Pure-Kotlin snapshot of the colours of the world just left, so the miniature painting resting
 * on the Xuan sheet during Return truly depicts what was (sea, night, desert, snow, or meadow)
 * with zero lists by animal/object kind (IW-85).
 */
internal data class ReturnPaintingSpec(
    val skyTop: Int,
    val skyHorizon: Int,
    val groundBase: Int,
    val groundShade: Int,
    val sunColor: Int,
    val light: SkyLight,
    val isUnderwater: Boolean,
    val bodyTint: Int,
    val bodyAccent: Int,
    val strokes: List<InkStroke> = emptyList(),
) {
    companion object {
        private const val SILVER_MOON = 0xE8F0FA
        private const val DEFAULT_INK = 0x2F5F9B

        fun of(
            palette: MoodPalette,
            ground: Ground,
            light: SkyLight,
            skin: Skin?,
            fallbackBodyRgb: Int = DEFAULT_INK,
        ): ReturnPaintingSpec {
            val water = palette.water
            val isSea = water != null
            val skyTop = if (isSea) water.above else palette.top
            val skyHorizon = if (isSea) water.level else palette.paper
            val (rawBase, rawShade) = when {
                isSea -> water.level to water.below
                ground == Ground.GRASS -> 0x7F9E66 to 0x4F7F54
                ground == Ground.SAND -> 0xF0D2A2 to 0xC9A98A
                ground == Ground.SNOW -> 0xF3F8FF to 0xB4CAE0
                ground == Ground.WATER -> 0x4A8C92 to 0x1F5666
                ground == Ground.CLOUD -> 0xF6F8FB to 0x8CA2BE
                else -> 0x7F9E66 to 0x4F7F54
            }
            val groundBase = if (isSea) rawBase else mulRgb(rawBase, palette.tone)
            val groundShade = if (isSea) rawShade else mulRgb(rawShade, palette.tone)
            val sunColor = if (light == SkyLight.MOON) SILVER_MOON else palette.sun
            val bodyTint = skin?.tint ?: fallbackBodyRgb
            val bodyAccent = skin?.accent ?: mulRgb(bodyTint, 0xD8D8D8)
            return ReturnPaintingSpec(
                skyTop = skyTop,
                skyHorizon = skyHorizon,
                groundBase = groundBase,
                groundShade = groundShade,
                sunColor = sunColor,
                light = light,
                isUnderwater = isSea,
                bodyTint = bodyTint,
                bodyAccent = bodyAccent,
            )
        }

        private fun mulRgb(hex: Int, mul: Int): Int {
            val r = (((hex shr 16) and 0xFF) * ((mul shr 16) and 0xFF) / 255).coerceIn(0, 255)
            val g = (((hex shr 8) and 0xFF) * ((mul shr 8) and 0xFF) / 255).coerceIn(0, 255)
            val b = ((hex and 0xFF) * (mul and 0xFF) / 255).coerceIn(0, 255)
            return (r shl 16) or (g shl 8) or b
        }
    }
}
