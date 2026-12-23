package dev.inkweaver.app.paint

import dev.inkweaver.app.ai.resource
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.parsed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SeaStandInTest {
    @Test
    fun onlyADesignUnderWaterMovesToTheLake() {
        val fish = parsed(resource("answer-fish.json"))
        assertEquals(Setting.UNDERWATER, fish.world.setting)
        val lake = fish.withoutSea()
        assertEquals(Setting.WATER, lake.world.setting); assertEquals(SkyLight.SUN, lake.world.light)
        assertEquals(fish.name, lake.name); assertSame(fish.parts, lake.parts); assertSame(fish.skin, lake.skin)
        val cat = parsed(resource("answer-cat.json")); assertSame(cat, cat.withoutSea())
    }
}
