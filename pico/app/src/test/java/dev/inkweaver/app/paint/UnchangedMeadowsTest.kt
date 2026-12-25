package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.SEA
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Settings
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.design
import dev.inkweaver.app.form.strokes
import java.nio.ByteBuffer
import java.util.zip.CRC32
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Checksums of worlds with a setting, with their fields and shadows, taken after set pieces, plants and
 * animals filled every world, which changed all of them. [UnchangedWorldsTest] does the same for worlds without a setting, and leaves the fields out.
 * A change that is meant to repaint these worlds must update them.
 */
class UnchangedMeadowsTest {
    // IW-30C split the subject's foot shadow into its own batch so a living subject can carry it. The dry-land sums
    // changed only because that batch re-bases its indices from 0; the vertices, colours and UVs are the same picture.
    // Updated for IW-72 (per-part pigments, cinnabar/dark shading, curved limbs, thin lines, after IW-67/IW-71 merge).
    private val before = mapOf(
        "beast grass" to "49f30dfe", "beast snow" to "bfbdfcf8", "beast water" to "d9556514", "beast air" to "72ef29ec",
        "land grass" to "22ff3441", "land snow" to "ab3fd646", "land water" to "7b08495a", "land air" to "94855f84",
        "drawing LAND" to "5623317c", "drawing WATER" to "a164dd0d", "drawing AIR" to "7f32a913",
    )

    /** Updated for IW-72 (per-part pigments, cinnabar/dark shading, curved limbs, thin lines, after IW-67/IW-71 merge). */
    private val besideTheDesert = mapOf(
        "carp" to "afef6f30", "carp near" to "b0227347", "grass dunes" to "93a80387", "grass dunes near" to "82688168",
        "snow dunes" to "5385a2f0", "snow dunes near" to "bb42a6ce", "water dunes" to "de38a6f5", "water dunes near" to "09affabf",
        "whale" to "efca7df8", "wreck" to "c46cb72c",
    )

    @Test
    fun grassSnowWaterAndAirAreTheSameToTheBit() {
        val now = HashMap<String, String>()
        for (name in listOf("beast", "land")) {
            now["$name grass"] = sum(world(name, Setting.LAND, Ground.GRASS, Mood.DAWN))
            now["$name snow"] = sum(world(name, Setting.LAND, Ground.SNOW, Mood.SNOW))
            now["$name water"] = sum(world(name, Setting.WATER, Ground.WATER, Mood.DUSK))
            now["$name air"] = sum(world(name, Setting.AIR, Ground.CLOUD, Mood.NOON))
        }
        val drawing = FormEngine.inflate(strokes("beast"))!!
        for (setting in listOf(Setting.LAND, Setting.WATER, Setting.AIR)) now["drawing $setting"] = sum(PaintedWorld.of(drawing, 7, setting = setting))
        assertEquals(before.toSortedMap(), now.toSortedMap())
    }

    /** What the painted desert must not touch: the seabed, dunes on the horizon of other grounds, and their near ground. */
    @Test
    fun theDesertLeavesTheOtherWorldsAlone() {
        val worlds = SEA.associateWith { paint(design(it)) } + mapOf(
            "grass dunes" to world("beast", Setting.LAND, Ground.GRASS, Mood.DUSK, Ridge.DUNES), "snow dunes" to world("beast", Setting.LAND, Ground.SNOW, Mood.NIGHT, Ridge.DUNES),
            "water dunes" to world("land", Setting.WATER, Ground.WATER, Mood.STORM, Ridge.DUNES),
        )
        val now = worlds.mapValues { sum(it.value) } + worlds.filterKeys { it in NEAR }.map { (name, w) -> "$name near" to picture(w.paintGround()) }
        assertEquals(besideTheDesert.toSortedMap(), now.toSortedMap())
    }

    private fun picture(g: GroundPicture): String {
        val crc = CRC32()
        for (a in listOf(g.color, g.ink)) crc.update(ByteBuffer.allocate(a.size * 4).also { it.asIntBuffer().put(a) }.array())
        return "%08x".format(crc.value)
    }

    private fun world(name: String, setting: Setting, ground: Ground, mood: Mood, ridge: Ridge? = null): PaintedWorld {
        val d = design(name); val w = d.world
        val plan = WorldPlan(mood, ground, ridge ?: w.ridge, w.light, w.scatter, w.place, setting)
        return paint(Settings.enforce(FormDesign(d.name, d.story, d.kind, d.viewDistance, d.skin, d.parts, d.details, plan)))
    }

    private fun sum(w: PaintedWorld): String {
        val crc = CRC32()
        fun floats(a: FloatArray) = crc.update(ByteBuffer.allocate(a.size * 4).also { it.asFloatBuffer().put(a) }.array())
        for (b in w.batches + w.movers.map { it.batch } + w.fields.map { it.batch } + listOfNotNull(w.shadows, w.subjectShadow, w.petals?.petal)) {
            floats(b.positions); floats(b.uvs); floats(b.colors); floats(b.inkColors)
            crc.update(ByteBuffer.allocate(b.indices.size * 4).also { it.asIntBuffer().put(b.indices) }.array())
        }
        for (m in w.movers) for (i in m.items) floats(floatArrayOf(i.x, i.y, i.z, i.yaw, i.scale))
        for (f in w.fields) floats(f.copies)
        w.patches?.let { for (n in 0 until 40) floats(it.tint(n * 0.7f - 14, n * 0.4f - 8)) }
        return "%08x".format(crc.value)
    }

    private companion object {
        val NEAR = setOf("carp", "grass dunes", "snow dunes", "water dunes")
    }
}
