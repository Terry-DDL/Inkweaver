package dev.inkweaver.app.paint

import dev.inkweaver.app.form.SkyLight

/** What one sky picture and its sun or moon are made of. Two worlds share them only when all of it is the same. */
internal data class SkyKey(val palette: MoodPalette, val light: SkyLight, val toward: List<Float>) {
    /** A painted sea has neither sun nor moon, and one surround whatever the direction. */
    companion object {
        fun of(palette: MoodPalette, light: SkyLight, toward: FloatArray) =
            SkyKey(palette, light, if (palette.water != null || light == SkyLight.NONE) emptyList() else toward.asList())
    }
}
