package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Settings
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldPlan

/** The stage cannot draw water around the viewer yet, so a design under water shows on the lake. IW-11F removes this file and its one call. */
internal fun FormDesign.withoutSea(): FormDesign {
    if (world.setting != Setting.UNDERWATER) return this
    val lake = WorldPlan(world.mood, world.ground, world.ridge, SkyLight.SUN, world.scatter, world.place, Setting.WATER)
    return Settings.enforce(FormDesign(name, story, kind, viewDistance, skin, parts, details, lake))
}
