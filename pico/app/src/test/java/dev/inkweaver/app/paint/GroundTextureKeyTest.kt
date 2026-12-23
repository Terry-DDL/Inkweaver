package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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

    @Test
    fun halfFinishedGroundBindingClearsKeyAndIsNotTreatedAsFinished() {
        val slot = AtomicTextureKey<GroundTextureKey>()
        val k1 = GroundTextureKey.of(Ground.WATER, Mood.DAWN, Setting.WATER, seed = 1L, hasPatches = false)
        val k2 = GroundTextureKey.of(Ground.GRASS, Mood.DAWN, Setting.LAND, seed = 2L, hasPatches = true)

        slot.bindPair(k1, bindColor = {}, bindInk = {})
        assertEquals(k1, slot.key)

        var threw = false
        try {
            slot.bindPair(k2, bindColor = {}, bindInk = { throw IllegalStateException("ink upload failed") })
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertEquals(true, threw)
        assertNull(slot.key)
        assertNotEquals(k1, slot.key)
        assertNotEquals(k2, slot.key)
    }

    @Test
    fun halfFinishedSkyBindingClearsKeyAndIsNotTreatedAsFinished() {
        val slot = AtomicTextureKey<Pair<Mood, dev.inkweaver.app.form.SkyLight>>()
        val s1 = Mood.DAWN to dev.inkweaver.app.form.SkyLight.SUN
        val s2 = Mood.NIGHT to dev.inkweaver.app.form.SkyLight.MOON

        slot.bindPair(s1, bindColor = {}, bindInk = {})
        assertEquals(s1, slot.key)

        var threw = false
        try {
            slot.bindPair(s2, bindColor = { throw IllegalStateException("sky color failed") }, bindInk = {})
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertEquals(true, threw)
        assertNull(slot.key)
        assertNotEquals(s2, slot.key)
    }
}
