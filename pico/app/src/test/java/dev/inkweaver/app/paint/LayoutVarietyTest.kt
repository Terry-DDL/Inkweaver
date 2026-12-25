package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormEngine
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test

/** Confirms two distinct drawings of the same design yield distinct world layouts (IW-78 Step 4). */
class LayoutVarietyTest {
    @Test
    fun differentSeedsGiveDifferentWorldLayouts() {
        val raw = javaClass.classLoader!!.getResource("anything/a04.json")!!.readText()
        val design = (DesignParser.parse(raw) as DesignResult.Success).design
        val w1 = FormEngine.build(design, 101L, PaintLimits.FORM).world
        val w2 = FormEngine.build(design, 907L, PaintLimits.FORM).world
        val diffs = w1.items.zip(w2.items).count { (a, b) ->
            a.kind != b.kind || abs(a.x - b.x) > 0.25f || abs(a.z - b.z) > 0.25f
        } + abs(w1.items.size - w2.items.size)
        assertTrue("expected different layouts for different seeds, diffs=$diffs", diffs >= 3)
    }
}
