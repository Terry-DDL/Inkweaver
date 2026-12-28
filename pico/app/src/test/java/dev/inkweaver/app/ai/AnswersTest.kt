package dev.inkweaver.app.ai

import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.parsed
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintLimits
import dev.inkweaver.app.paint.PaintedWorld
import dev.inkweaver.app.paint.at
import dev.inkweaver.app.paint.checkWorld
import dev.inkweaver.app.paint.everything
import dev.inkweaver.app.paint.writePaintObj
import java.io.File
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Test

/** Real answers of the AI to the drawings beside them, kept so that a change here or in the engine is noticed. */
class AnswersTest {
    private val preview = File("build/ai-preview")

    @Test
    fun everyRealAnswerBecomesAPaintedWorld() {
        for (name in ANSWERED) {
            val design = parsed(resource("answer-$name.json"))
            val world = PaintedWorld.of(FormEngine.build(design, 7, PaintLimits.FORM), design.skin, 7)
            checkWorld(name, world)
            // Only the visitor-side set pieces may stand in the walking ring.
            val nearPieces = world.worldItems.filter { it.nearAnswer != null }.map { it.piece }.toSet()
            val near = world.itemRanges.filterKeys { it.piece in nearPieces || it.drawnScenery }.values.flatten().groupBy { it.batch }
            val standing = world.batches + world.movers.flatMap { m -> m.items.filter { it.piece !in nearPieces }.map { m.batch.at(it) } }
            for (b in standing) if (b.layer != PaintLayer.SCULPTURE && b.layer != PaintLayer.RIDGES) {
                for (i in b.positions.indices step 3) {
                    if (near[b]?.any { i / 3 in it.from until it.to } == true) continue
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
