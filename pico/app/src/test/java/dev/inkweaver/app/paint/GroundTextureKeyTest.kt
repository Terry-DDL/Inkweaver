package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class GroundTextureKeyTest {

    @Test
    fun differsWhenGroundMoodSettingOrPatchSeedChanges() {
        val base = GroundTextureKey.of(Ground.GRASS, Mood.DAWN, Setting.LAND, seed = 101L, hasPatches = true)
        assertNotEquals(base, GroundTextureKey.of(Ground.SNOW, Mood.DAWN, Setting.LAND, seed = 101L, hasPatches = true))
        assertNotEquals(base, GroundTextureKey.of(Ground.GRASS, Mood.NIGHT, Setting.LAND, seed = 101L, hasPatches = true))
        assertNotEquals(base, GroundTextureKey.of(Ground.GRASS, Mood.DAWN, Setting.UNDERWATER, seed = 101L, hasPatches = true))
        assertNotEquals(base, GroundTextureKey.of(Ground.GRASS, Mood.DAWN, Setting.LAND, seed = 202L, hasPatches = true))
    }

    @Test
    fun ignoresSeedWhenPatchesAreAbsent() {
        val a = GroundTextureKey.of(Ground.WATER, Mood.DAWN, Setting.WATER, seed = 101L, hasPatches = false)
        val b = GroundTextureKey.of(Ground.WATER, Mood.DAWN, Setting.WATER, seed = 999L, hasPatches = false)
        assertEquals(a, b)
    }
}
