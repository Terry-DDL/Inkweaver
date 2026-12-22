package dev.inkweaver.app.ai

import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.parsed
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintLimits
import dev.inkweaver.app.paint.PaintedWorld
import dev.inkweaver.app.paint.checkBatch
import dev.inkweaver.app.paint.everything
import dev.inkweaver.app.paint.writePaintObj
import java.io.File
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real answers of the AI to the drawings beside them, kept so that a change here or in the engine is noticed. */
class AnswersTest {
    private val preview = File("build/ai-preview")

    @Test
    fun everyRealAnswerBecomesAPaintedWorld() {
        for (name in ANSWERED) {
            val design = parsed(resource("answer-$name.json"))
            val world = PaintedWorld.of(FormEngine.build(design, 7, PaintLimits.FORM), design.skin, 7)
            for (b in world.batches) checkBatch("$name ${b.texture} ${b.layer}", b)
            assertTrue("$name has ${world.triangles} triangles", world.triangles <= 120_000)
            assertTrue("$name has ${world.batchCount} batches", world.batchCount <= 24)
            for (b in world.everything()) if (b.layer != PaintLayer.SCULPTURE && b.layer != PaintLayer.RIDGES) {
                for (i in b.positions.indices step 3) {
                    val r = hypot(b.positions[i], b.positions[i + 2])
                    if (r > WorldLayout.RING_INNER && r < WorldLayout.RING_OUTER) throw AssertionError("$name stands in the ring at $r")
                }
            }
            assertEquals("$name lives", if (name == "fish") Setting.UNDERWATER else Setting.LAND, design.world.setting)
            writePaintObj(File(preview, "$name.obj"), world.everything())
            val w = design.world
            val s = design.skin
            File(preview, "$name.txt").writeText(
                "mood=${w.mood} ground=${w.ground} light=${w.light} pat=${s.pattern} tint=%06x acc=%06x dist=${design.viewDistance ?: 7f}".format(s.tint, s.accent).lowercase() +
                    if (w.setting == Setting.UNDERWATER) " sea=1" else "",
            )
        }
    }
}
