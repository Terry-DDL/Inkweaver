package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.design
import dev.inkweaver.app.form.parsed
import dev.inkweaver.app.form.strokes
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The beast on another ground or in another mood. */
internal fun beastOn(ground: Ground, mood: Mood = Mood.DAWN): FormDesign {
    val d = design("beast"); val w = d.world
    return FormDesign(d.name, d.story, d.kind, d.viewDistance, d.skin, d.parts, d.details, WorldPlan(mood, ground, w.ridge, w.light, w.scatter, w.place, null))
}

/** A landscape without a subject. */
internal val EMPTY_LAND = """{"kind":"landscape","world":{"mood":"dawn","ground":"grass","ridge":"peaks","light":"sun",
    "scatter":[{"k":"plum","n":6},{"k":"pine","n":5},{"k":"rock","n":7},{"k":"cloud","n":6},{"k":"butterfly","n":6}],
    "place":[{"k":"mountain","x":14,"z":-24,"s":11},{"k":"pavilion","x":10,"z":-13,"s":1.1}]}}"""

internal fun paint(d: FormDesign, seed: Long = 7) = PaintedWorld.of(FormEngine.build(d, seed, PaintLimits.FORM), d.skin, seed)

/** Writes the scenes that the product owner judges. The files are not committed. */
class MeadowPreviewTest {
    private val preview = File("build/paint-preview/meadow")

    /** Several hundred megabytes, so only on request: INKWEAVER_PREVIEW=1. */
    @Test
    fun writesTheScenes() {
        assumeTrue(System.getenv("INKWEAVER_PREVIEW") != null)
        val scenes = linkedMapOf<String, () -> PaintedWorld>(
            "beast" to { paint(beastOn(Ground.GRASS)) },
            "drawing" to { PaintedWorld.of(FormEngine.inflate(strokes("beast"))!!, 7, setting = Setting.LAND) },
            "empty" to { paint(parsed(EMPTY_LAND)) },
        )
        for (ground in listOf(Ground.SNOW, Ground.SAND, Ground.WATER)) scenes["beast-${ground.name.lowercase()}"] = { paint(beastOn(ground, if (ground == Ground.SNOW) Mood.SNOW else Mood.DAWN)) }
        for (mood in Mood.entries.drop(1)) scenes["beast-${mood.name.lowercase()}-mood"] = { paint(beastOn(Ground.GRASS, mood)) }
        repeat(3) { for (s in scenes.values) s() }
        val report = StringBuilder("Median times in a warm JVM on this computer, with the form engine. These are not headset times.\n")
        for ((name, build) in scenes) {
            val ms = List(5) { val t = System.nanoTime(); build(); (System.nanoTime() - t) / 1e6 }.sorted()[2]
            val w = build()
            write(name, w)
            report.append("%-18s %6d triangles, %5d of them in %2d fields, %2d batches, shadows %4d, %.0f ms\n".format(name, w.triangles, w.fields.sumOf { it.triangles }, w.fields.size, w.batchCount, w.shadows?.triangles ?: 0, ms))
        }
        File(preview, "report.txt").writeText(report.toString())
    }

    private fun write(name: String, w: PaintedWorld) {
        val skin = design("beast").skin
        for (ink in listOf(false, true)) writePaintObj(File(preview, if (ink) "$name-ink.obj" else "$name.obj"), w.everything(), ink)
        val side = 240
        val shade = StringBuilder()
        for (r in 0 until side) for (c in 0 until side) {
            val x = (c + 0.5f - side / 2) * 0.5f; val z = (r + 0.5f - side / 2) * 0.5f
            val t = w.patches?.tint(x, z) ?: floatArrayOf(1f, 1f, 1f)
            shade.append("%.3f,%.3f,%.3f,%.3f,".format(t[0], t[1], t[2], w.patches?.ink(x, z) ?: 1f))
        }
        val p = w.palette
        File(preview, "$name.json").writeText(
            """{"ground":"${w.ground}","light":"${w.light}","paper":${p.paper},"top":${p.top},"sun":${p.sun},"inkPaper":${p.inkPaper},"tint":${skin.tint},"accent":${skin.accent},""" +
                """"fields":[${w.fields.joinToString(",") { """["${it.name}",${it.batch.triangles},${it.count}]""" }}],"triangles":${w.triangles},"batches":${w.batchCount},"shade":[${shade.dropLast(1)}]}""",
        )
    }
}
