package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.SEA
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.design
import dev.inkweaver.app.form.strokes
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SandAndSeabedTest {
    private fun sea(name: String, mood: Mood): FormDesign {
        val d = design(name); val w = d.world
        return FormDesign(d.name, d.story, d.kind, d.viewDistance, d.skin, d.parts, d.details, WorldPlan(mood, w.ground, w.ridge, w.light, w.scatter, w.place, Setting.UNDERWATER))
    }

    private val scenes = listOf("sand" to beastOn(Ground.SAND)) + SEA.map { it to design(it) }

    @Test
    fun bothWorldsUseTheirFieldsInEveryMood() {
        for (mood in Mood.entries) for ((label, d) in listOf("sand" to beastOn(Ground.SAND, mood), "sea" to sea("carp", mood))) {
            val w = paint(d)
            checkWorld("$label $mood", w)
            // The seabed is dense. The desert stays calm without 3D plank ripple strips (IW-76 PM).
            assertTrue("$label $mood: ${w.fields.sumOf { it.triangles }} triangles", w.fields.sumOf { it.triangles } > if (label == "sea") 40_000 else 15_000)
            assertTrue("$label $mood: ${w.fields.size} fields", w.fields.size >= if (label == "sea") 12 else 6)
        }
        for ((name, d) in scenes) for (seed in 0L..4L) checkWorld("$name $seed", paint(d, seed))
        checkWorld("drawing", PaintedWorld.of(FormEngine.inflate(strokes("fish"))!!, 7, setting = Setting.UNDERWATER))
    }

    @Test
    fun theRingStaysLowAndIsNotBare() {
        for ((name, d) in scenes) for (seed in 0L..2L) {
            var inside = 0
            paint(d, seed).eachPlant { f, x, y, z ->
                val r = hypot(x, z)
                if (r > WorldLayout.RING_INNER && r < WorldLayout.RING_OUTER) {
                    inside++
                    if (y > Meadow.ANKLE + 1e-3f) throw AssertionError("$name ${f.name} is $y m high at $r")
                }
            }
            assertTrue("$name $seed: only $inside vertices in the ring", inside > if (name == "sand") 2000 else 5000)
        }
    }

    /** Also for a drawing, which the app lifts by itself. */
    @Test
    fun aFloatingSubjectStaysClearOfTheSeabed() {
        val worlds = listOf("carp", "whale").map { it to paint(design(it)) } + ("drawing" to PaintedWorld.of(FormEngine.inflate(strokes("fish"))!!, 7, setting = Setting.UNDERWATER))
        for ((name, w) in worlds) {
            val low = w.batches.filter { it.layer == PaintLayer.SCULPTURE }.minOf { b -> (1 until b.positions.size step 3).minOf { b.positions[it] } }
            assertTrue("$name hangs at $low", low > Seabed.CEILING)
            w.eachPlant { f, x, y, z -> if (hypot(x, z) < WorldLayout.RING_INNER && y > Seabed.CEILING + 1e-3f) throw AssertionError("$name ${f.name} is $y m high below the subject") }
        }
    }

    @Test
    fun theFootOfARestingSubjectStaysVisible() {
        val d = design("wreck")
        val form = FormEngine.build(d, 7, PaintLimits.FORM)
        val foot = Footprint(listOfNotNull(form.sculpture?.mesh) + form.details.map { it.mesh })
        PaintedWorld.of(form, d.skin, 7).eachPlant { f, x, y, z ->
            if (hypot(x, z) < WorldLayout.RING_INNER && y > foot.distance(x, z) * Meadow.SIGHT + 0.03f) throw AssertionError("${f.name} hides the hull: $y m high, ${foot.distance(x, z)} m away")
        }
    }

    @Test
    fun oneCurrentBendsAllWeeds() {
        val w = paint(design("carp"))
        val weeds = w.fields.filter { it.name.contains("weed") || it.name.contains("lawn") || it.name.contains("feather") }
        assertTrue(weeds.size >= 6)
        for (f in weeds) assertTrue(f.name, f.items().all { abs(it.yaw) <= Seabed.SWAY })
    }

    @Test
    fun theSeabedIsDenseNearTheViewerAndKeepsOpenSand() {
        for (name in SEA) {
            val at = paint(design(name)).fields.flatMap { it.items() }
            fun density(a: Float, b: Float) = at.count { hypot(it.x, it.z) in a..b } / (b * b - a * a)
            assertTrue(name, density(WorldLayout.RING_INNER, 12f) > 3 * density(18f, 30f))
            // Squares of 1 m without any plant between the ring and 12 m.
            val taken = at.map { Math.floor(it.x.toDouble()).toInt() to Math.floor(it.z.toDouble()).toInt() }.toSet()
            val open = (-12..11).flatMap { x -> (-12..11).map { z -> x to z } }.filter { (x, z) -> hypot(x + 0.5f, z + 0.5f) in WorldLayout.RING_INNER..12f }
            assertTrue(name, open.count { it !in taken } > open.size * 0.15f)
        }
    }

    @Test
    fun theSameSeedGivesTheSameGround() {
        for ((name, d) in scenes) {
            val form = FormEngine.build(d, 7, PaintLimits.FORM)
            val a = PaintedWorld.of(form, d.skin, 7); val b = PaintedWorld.of(form, d.skin, 7); val c = PaintedWorld.of(form, d.skin, 8)
            assertEquals(name, a.fields.map { it.name }, b.fields.map { it.name })
            for (i in a.fields.indices) assertTrue(name, a.fields[i].copies.contentEquals(b.fields[i].copies) && a.fields[i].batch.colors.contentEquals(b.fields[i].batch.colors) && a.fields[i].batch.inkColors.contentEquals(b.fields[i].batch.inkColors))
            assertFalse(name, a.fields[0].copies.contentEquals(c.fields[0].copies))
        }
    }

    @Test
    fun plantingCanBeCancelledAtAnyCheck() {
        for ((name, d) in scenes.take(2)) {
            val form = FormEngine.build(d, 7, PaintLimits.FORM)
            var checks = 0
            PaintedWorld.of(form, d.skin, 7, cancel = { checks++; false })
            for (stop in listOf(checks / 2, checks - 40, checks - 16, checks - 3, checks)) {
                var seen = 0
                assertThrows(name, CancellationException::class.java) { PaintedWorld.of(form, d.skin, 7, cancel = { ++seen >= stop }) }
                assertEquals(name, stop, seen)
            }
        }
    }
}
