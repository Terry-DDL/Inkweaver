package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-Kotlin unit tests for IW-85 (fade semantics, true return painting, radial wave, air impulses). */
class MetamorphosisPass2Test {

    @Test
    fun solidBatchesSwitchOffOpaqueWheneverFadingAndKeepDepthWhileDominant() {
        val steady = Metamorphosis.fadePlan(transparent = false, colorK = 1f, worldOpacity = 1f)
        assertTrue(steady.inkUseOpaque)
        assertTrue(steady.inkDepthWrite)
        assertTrue(steady.colorUseOpaqueEntity)
        assertTrue(steady.colorDepthWrite)

        val midFade = Metamorphosis.fadePlan(transparent = false, colorK = 1f, worldOpacity = 0.6f)
        assertFalse("OPAQUE ignores opacity in PICO 6.3 SDK", midFade.inkUseOpaque)
        assertFalse("must not use opaque color entity while fading", midFade.colorUseOpaqueEntity)
        assertTrue("dominant fading solid keeps depthWrite to block its own inside", midFade.inkDepthWrite)
        assertTrue("dominant fading solid color keeps depthWrite", midFade.colorDepthWrite)

        val tailFade = Metamorphosis.fadePlan(transparent = false, colorK = 1f, worldOpacity = 0.2f)
        assertFalse(tailFade.inkUseOpaque)
        assertFalse(tailFade.colorUseOpaqueEntity)
        assertFalse("late tail releases depthWrite so arriving body is never occluded", tailFade.inkDepthWrite)
        assertFalse(tailFade.colorDepthWrite)
    }

    @Test
    fun returnPaintingReflectsActualWorldPaletteAndSubjectSkin() {
        val seaSkin = Skin(SkinPattern.SCALES, 0x6A4C93, 0xE6D5F7, 0.0f)
        val sea = ReturnPaintingSpec.of(MoodPalette.of(Mood.DAWN, Setting.UNDERWATER, Ground.WATER), Ground.WATER, SkyLight.SUN, seaSkin)
        assertTrue(sea.isUnderwater)
        assertEquals(seaSkin.tint, sea.bodyTint)
        assertEquals(seaSkin.accent, sea.bodyAccent)

        val nightSkin = Skin(SkinPattern.NONE, 0x2F5F9B, 0xE8D4A2, 0.0f)
        val night = ReturnPaintingSpec.of(MoodPalette.of(Mood.NIGHT, Setting.LAND, Ground.GRASS), Ground.GRASS, SkyLight.MOON, nightSkin)
        assertFalse(night.isUnderwater)
        assertEquals("moon uses cool silver instead of warm sun", 0xE8F0FA, night.sunColor)
        assertNotEquals("night ground must be darker than dawn grass",
            ReturnPaintingSpec.of(MoodPalette.of(Mood.DAWN, Setting.LAND, Ground.GRASS), Ground.GRASS, SkyLight.SUN, nightSkin).groundBase,
            night.groundBase,
        )

        val desert = ReturnPaintingSpec.of(MoodPalette.of(Mood.DUSK, Setting.LAND, Ground.SAND), Ground.SAND, SkyLight.SUN, nightSkin)
        assertNotEquals("sea, night, and desert must all paint distinct skies", sea.skyTop, night.skyTop)
        assertNotEquals("desert and sea must paint distinct grounds", desert.groundBase, sea.groundBase)
    }

    @Test
    fun splitByRadiusPreservesTrianglesAndFollowsWaveFront() {
        val pos = floatArrayOf(
            3f, 0f, 3f, 4f, 0f, 3f, 3f, 1f, 3f,       // r ~ 4.5 m (inner)
            15f, 0f, 10f, 16f, 0f, 10f, 15f, 1f, 10f, // r ~ 18 m (mid)
            26f, 0f, 22f, 27f, 0f, 22f, 26f, 1f, 22f, // r ~ 34 m (outer)
            30f, 0f, 24f, 31f, 0f, 24f, 30f, 1f, 24f, // r ~ 38 m (outer)
            5f, 0f, 2f, 6f, 0f, 2f, 5f, 1f, 2f,       // r ~ 5.7 m (inner)
            12f, 0f, 12f, 13f, 0f, 12f, 12f, 1f, 12f, // r ~ 17 m (mid)
        )
        val dummy = PaintedBatch(
            texture = PaintTexture.GRAIN,
            layer = PaintLayer.MIDDLE,
            transparent = false,
            positions = pos,
            uvs = FloatArray(pos.size / 3 * 2),
            colors = FloatArray(pos.size / 3 * 4),
            inkColors = FloatArray(pos.size / 3 * 4),
            indices = IntArray(pos.size / 3) { it },
        )
        val bands = PaintedBatchRenderer.splitByRadius(dummy)
        assertEquals("all 3 radial bands populated", 3, bands.size)
        assertEquals("total triangles preserved exactly", dummy.triangles, bands.sumOf { it.first.triangles })
        assertTrue(bands[0].second.first < bands[1].second.first)
        assertTrue(bands[1].second.first < bands[2].second.first)
    }

    @Test
    fun airFieldScalesByStrengthAndDistanceAndDecaysCleanly() {
        val field = AirField()
        assertEquals(0f, field.sampleAt(0f, 0f), 1e-5f)

        field.pulse(0f, 0f, strength = 1.0f, durationSec = 0.8f, freqHz = 2.0f, dirX = 1f)
        val near = field.sampleAt(1f, 0f)
        val far = field.sampleAt(18f, 0f)
        assertTrue("near air bends stronger than far ($near vs $far)", kotlin.math.abs(near) > kotlin.math.abs(far) * 4f)

        val loudField = AirField().apply { pulse(0f, 0f, strength = 1.0f, durationSec = 0.8f, freqHz = 2.0f) }
        val softField = AirField().apply { pulse(0f, 0f, strength = 0.3f, durationSec = 0.8f, freqHz = 2.0f) }
        assertTrue(kotlin.math.abs(loudField.sampleAt(2f, 0f)) > kotlin.math.abs(softField.sampleAt(2f, 0f)) * 2.5f)

        repeat(20) { field.advance(0.05f) }
        assertEquals(0, field.activeCount)
        assertEquals(0f, field.sampleAt(0f, 0f), 1e-5f)
    }
}
