package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Orb
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-145: what opens shows a warm dark inside, a pane glows up to its frame, wood is quiet. */
class OpeningsTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private fun f(v: Float) = "%.3f".format(Locale.ROOT, v)

    @Test
    fun anyDoorAndWindowInAnyWallOpensAndGlows() {
        val seed = TestSeed.value
        val rng = Random(seed)
        fun r(lo: Float, hi: Float) = lo + rng.nextFloat() * (hi - lo)
        repeat(12) { n ->
            val note = "seed $seed case $n"
            val wall = r(0.9f, 1.5f); val high = r(0.8f, 1.1f)
            val dw = r(0.2f, 0.4f); val dh = r(0.35f, 0.6f)
            val ww = r(0.18f, 0.3f); val wh = r(0.16f, 0.26f)
            // The same wall turned to one of four sides.
            val side = if (n % 2 == 0) 1f else -1f
            val alongX = n % 4 < 2
            fun at(u: Float, y: Float, d: Float) = if (alongX) "[${f(u)},${f(y)},${f(d * side)}]" else "[${f(d * side)},${f(y)},${f(u)}]"
            fun size(u: Float, y: Float, d: Float) = if (alongX) "[${f(u)},${f(y)},${f(d)}]" else "[${f(d)},${f(y)},${f(u)}]"
            val json = """{"kind":"object","skin":{"pattern":"planks","tint":"#e6dcc2","accent":"#b88752"},"parts":[
                {"k":"box","b":0.04,"c":[0,${f(high)},0],"s":[${f(wall)},${f(high)},${f(wall)}],"r":0.03},
                {"k":"cut","c":${at(-wall * 0.45f, dh, wall)},"s":${size(dw + 0.02f, dh + 0.05f, 0.2f)}},
                {"k":"box","b":0.02,"c":${at(-wall * 0.45f, dh, wall - 0.1f)},"s":${size(dw, dh, 0.05f)},"r":0.02},
                {"k":"cut","c":${at(wall * 0.45f, high * 1.3f, wall)},"s":${size(ww + 0.02f, wh + 0.02f, 0.16f)}},
                {"k":"box","b":0.02,"c":${at(wall * 0.45f, high * 1.3f, wall - 0.08f)},"s":${size(ww, wh, 0.04f)},"r":0.02}
            ],"world":{"setting":"land","ground":"grass"}}"""
            val d = (DesignParser.parse(json) as DesignResult.Success).design
            val world = PaintedWorld.of(FormEngine.build(d, 7L, PaintLimits.FORM), d.skin, 7L)
            val acts = PreparedActs.of(world, d, world.batches)
            val plan = acts.subject!!
            val door = plan.doorways.single()
            val open = plan.rules[door.rule]
            assertEquals(note, ActKind.TURN, open.kind)
            assertTrue("$note: opens ${open.amount}", abs(open.amount) in 70f..100f)

            // The open leaf stands out of the wall.
            val axis = if (alongX) 2 else 0
            val leaf = door.leaf.positions.copyOf()
            for (i in 0 until leaf.size / 3) plan.motions[door.rule].apply(leaf, i * 3, 1f, 1f)
            var out = 0f
            for (i in 0 until leaf.size / 3) out = maxOf(out, leaf[i * 3 + axis] * side - wall)
            assertTrue("$note: leaf stands out $out", out > dw)

            // The fused surface stays closed: nothing of it is dragged along.
            for (batch in acts.subjectBatches.indices) {
                val pts = world.batches[acts.subjectBatches[batch]].positions
                val moved = pts.copyOf()
                plan.deform(batch, moved, { if (it == door.rule) 1f else 0f })
                assertTrue("$note: the surface was stretched", moved.contentEquals(pts))
            }

            // Inside: as wide and high as the leaf, much darker than the wall, warm.
            val across = if (alongX) 0 else 2
            fun span(p: FloatArray, a: Int) = (0 until p.size / 3).maxOf { p[it * 3 + a] } - (0 until p.size / 3).minOf { p[it * 3 + a] }
            assertTrue("$note: inside narrower than the door", span(door.inside.positions, across) >= dw * 1.9f)
            assertTrue("$note: inside lower than the door", span(door.inside.positions, 1) >= dh * 1.8f)
            val c = door.inside.colors
            var light = 0f
            for (i in 0 until c.size / 4) {
                light += (c[i * 4] * 0.3f + c[i * 4 + 1] * 0.6f + c[i * 4 + 2] * 0.1f) / (c.size / 4)
                assertTrue("$note: cold inside", c[i * 4] > c[i * 4 + 2])
            }
            assertTrue("$note: inside as light as the wall: $light", light < 0.4f)

            // Light on the ground before the door.
            val spill = door.spill!!.positions
            assertTrue("$note: no light before the door", (0 until spill.size / 3).maxOf { spill[it * 3 + axis] * side } > wall + 0.8f)

            // The pane glows up to its frame.
            val pane = plan.panes.single().mesh.positions
            assertTrue("$note: pane glow narrow", span(pane, across) >= ww * 1.9f)
            assertTrue("$note: pane glow low", span(pane, 1) >= wh * 1.9f)
        }
    }

    @Test
    fun aDrawnFrameIsTheEdgeOfThePane() {
        val rng = Random(TestSeed.value)
        repeat(6) { n ->
            // A frame of any size round a small carved hole.
            val fw = 0.22f + rng.nextFloat() * 0.16f
            val fh = 0.2f + rng.nextFloat() * 0.14f
            val json = """{"kind":"object","skin":{"pattern":"planks","tint":"#e6dcc2","accent":"#b88752"},"parts":[
                {"k":"box","b":0.04,"c":[0,1,0],"s":[1.3,1,1],"r":0.03},
                {"k":"cut","c":[0,1.1,1],"s":[0.22,0.2,0.16]},
                {"k":"box","b":0.02,"c":[0,1.1,0.93],"s":[0.2,0.18,0.04],"r":0.02}
            ],"details":[{"k":"line","r":0.03,"color":"#b5382a","p":[
                [${f(-fw)},${f(1.1f - fh)},1.01],[${f(fw)},${f(1.1f - fh)},1.01],[${f(fw)},${f(1.1f + fh)},1.01],
                [${f(-fw)},${f(1.1f + fh)},1.01],[${f(-fw)},${f(1.1f - fh)},1.01]]}],"world":{"setting":"land","ground":"grass"}}"""
            val d = (DesignParser.parse(json) as DesignResult.Success).design
            val world = PaintedWorld.of(FormEngine.build(d, 7L, PaintLimits.FORM), d.skin, 7L)
            val pane = PreparedActs.of(world, d, world.batches).subject!!.panes.single().mesh.positions
            for ((axis, half) in listOf(0 to fw, 1 to fh)) {
                val values = (0 until pane.size / 3).map { pane[it * 3 + axis] }
                assertEquals("case $n: the glow stops short of the frame", 2f * half, values.max() - values.min(), 0.02f)
            }
            assertTrue("case $n: the glow is behind the wall", (0 until pane.size / 3).all { pane[it * 3 + 2] > 1f })
        }
    }

    @Test
    fun aLiftedLidHasADarkMouthAndASpoutASide() {
        val json = javaClass.classLoader!!.getResourceAsStream("motion/teapot.json")!!.bufferedReader().use { it.readText() }
        val d = (DesignParser.parse(json) as DesignResult.Success).design
        val world = PaintedWorld.of(FormEngine.build(d, 7L, PaintLimits.FORM), d.skin, 7L)
        val plan = PreparedActs.of(world, d, world.batches).subject!!
        assertEquals("no dark under the lid", 1, plan.lidGaps.size)
        assertTrue("the spout has no side", plan.spoutAngle != null)
        // Nothing of the pot is drawn up with the knob: what rises lies within the knob itself.
        val knob = d.details.filterIsInstance<Orb>().first()
        val acts = PreparedActs.of(world, d, world.batches)
        for ((m, b) in acts.subjectBatches.withIndex()) {
            val p = world.batches[b].positions
            val moved = p.copyOf()
            plan.deform(m, moved, { 1f })
            for (v in 0 until p.size / 3) {
                if (moved[v * 3 + 1] - p[v * 3 + 1] < 0.05f) continue
                val far = hypot(hypot(p[v * 3] - knob.center.x, p[v * 3 + 2] - knob.center.z), p[v * 3 + 1] - knob.center.y)
                assertTrue("the pot is dragged up: $far", far <= knob.radius * 1.3f)
                assertTrue("a ring of the pot rises with the knob", p[v * 3 + 1] > knob.center.y - knob.radius * 1.3f)
            }
        }
        assertTrue("a box part is taken for a leaf", d.parts.none { it is Box } && plan.doorways.isEmpty())
    }

    @Test
    fun woodGrainRunsAlongTheLengthWithoutDarkLines() {
        val rng = Random(TestSeed.value)
        var along = 0f
        var across = 0f
        repeat(2000) {
            val a = rng.nextFloat() * 20f; val l = rng.nextFloat() * 20f
            val here = SkinPainter.woodGrain(a, l, 0.5f)
            assertTrue("a dark line: $here", here >= -0.4f)
            along += abs(SkinPainter.woodGrain(a, l + 0.05f, 0.5f) - here)
            across += abs(SkinPainter.woodGrain(a + 0.05f, l, 0.5f) - here)
        }
        assertTrue("grain does not run along: $along against $across", along * 3f < across)
    }
}
