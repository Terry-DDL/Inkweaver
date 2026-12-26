package dev.inkweaver.app.paint

import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.touch.Obstacle
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every kept drawing is first seen as it was drawn, from the side it was drawn from. */
class AsDrawnTest {
    private val all: List<Pair<String, FormDesign>> = listOf("rough", "rough2").flatMap { dir ->
        File("src/test/resources", dir).listFiles { f -> f.extension == "json" }!!.sorted().mapNotNull { f ->
            (DesignParser.parse(f.readText()) as? DesignResult.Success)?.let { "$dir/${f.name}" to it.design }
        }
    }

    private fun life(d: FormDesign) = CreatureLife(d, 2f, emptyList(), 7L, frontAngle = BodyFront.angle(d)).also {
        it.firstSeen = true
        it.comesNearer = true
    }

    private val head = floatArrayOf(0f, 1.65f, 7f, 0f, -1f)

    @Test fun standsAsDrawnForTheFirstFourSeconds() {
        val bad = ArrayList<String>()
        for ((name, d) in all) {
            val l = life(d)
            var worst = 0f
            var moved = 0f
            var at: Pair<Float, Float>? = null
            for (i in 0..(3.9f * 60).toInt()) {
                l.advance(i / 60f, head)
                if (i < 2) continue
                val toPerson = kotlin.math.atan2(head[0] - l.offsetX, head[2] - l.offsetZ)
                worst = maxOf(worst, abs(CreatureLife.wrapAngle(l.yaw - toPerson)))
                val was = at ?: (l.offsetX to l.offsetZ).also { at = it }
                moved = maxOf(moved, hypot(l.offsetX - was.first, l.offsetZ - was.second))
            }
            if (worst > 20f * PI.toFloat() / 180f || moved > 0.01f) bad += "$name turned $worst moved $moved"
        }
        assertTrue(all.size.toString(), all.size > 40)
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun legsDoNotStepWhileItIsLookedAt() {
        val bad = ArrayList<String>()
        var walkers = 0
        for ((name, d) in all) {
            val front = BodyFront.angle(d)
            val skeleton = PartRig.create(d, groundY = 0f, frontAngle = front)?.skeleton ?: continue
            val spec = skeleton.spec(0f, 0f, 0f)
            if (!spec.canWalk || CreatureLife.flies(d, 4)) continue
            walkers++
            val l = life(d)
            l.walker = dev.inkweaver.app.touch.Walker(spec)
            var fastest = 0f
            for (i in 0..(3 * 60)) {
                l.advance(i / 60f, head)
                if (i > 2) fastest = maxOf(fastest, l.walker!!.speed)
            }
            if (fastest > 0.05f) bad += "$name steps at $fastest"
        }
        assertTrue(walkers > 5)
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun whoeverSetOutLooksAtThePersonOnce() {
        val bad = ArrayList<String>()
        var count = 0
        val seeds = java.util.Random()
        for ((name, d) in all) {
            if (d.kind != DesignKind.CREATURE || CreatureLife.flies(d)) continue
            val seed = seeds.nextLong()
            val l = CreatureLife(d, 2f, emptyList(), seed, frontAngle = BodyFront.angle(d)).also { it.firstSeen = true; it.comesNearer = true }
            if (l.restsAcross) continue
            count++
            var best = PI.toFloat()
            for (i in 0..(20 * 60)) {
                l.advance(i / 60f, head)
                if (i < 7 * 60) continue
                val toPerson = kotlin.math.atan2(head[0] - l.offsetX, head[2] - l.offsetZ)
                // Where the drawn front points over the ground, against the line to the person.
                val toward = kotlin.math.atan2(head[2] - l.offsetZ, head[0] - l.offsetX)
                best = minOf(best, abs(CreatureLife.wrapAngle(BodyFront.angle(d) - l.yaw - toward)))
            }
            // The front, or the face that was drawn looking another way than the body goes.
            val face = BodyFront.faceAngle(d)?.let { abs(CreatureLife.wrapAngle(it - BodyFront.angle(d))) } ?: 0f
            if (best > 0.9f + face) bad += "$name seed $seed never nearer than $best"
        }
        assertTrue("$count", count > 5)
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun whoComesToStandByThePersonStaysFarEnoughToBeSeenWholeAndInFront() {
        val seeds = java.util.Random()
        val bad = ArrayList<String>()
        var came = 0
        val things = listOf(
            Obstacle(3f, -2f, 0.6f, WorldKind.PINE), Obstacle(-3f, 1f, 0.4f, WorldKind.ROCK),
            Obstacle(1f, 3f, 0.3f, WorldKind.LOTUS),
        )
        for ((name, d) in all.filter { !CreatureLife.rigid(it.second) && !CreatureLife.flies(it.second) }) {
            val seed = seeds.nextLong()
            val l = CreatureLife(d, 1f, things, seed, frontAngle = BodyFront.angle(d)).also { it.firstSeen = true; it.comesNearer = true }
            var last = Float.NaN
            var nearest = 99f
            var gesture = -999
            var when_ = ""
            for (i in 0..(90 * 60)) {
                l.advance(i / 60f, head)
                val dist = hypot(head[0] - l.offsetX, head[2] - l.offsetZ)
                // Only its own coming nearer counts, once it has gone to its place.
                // What it does with them on purpose, sniffing or leaning, is another matter.
                if (l.bondWord != null) gesture = i
                if (i > 12 * 60 && i > gesture + 3 * 60 && dist < last - 0.002f && dist < nearest) { nearest = dist; when_ = "t=${i / 60f} person=${l.speedNow}" }
                last = dist
            }
            if (nearest < 99f) came++
            if (nearest < 2.7f) bad += "$name seed $seed came to $nearest $when_"
        }
        assertTrue(came > 5)
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun madeThingsAreNeverLeftEdgeOn() {
        val bad = ArrayList<String>()
        var things = 0
        for ((name, d) in all.filter { CreatureLife.rigid(it.second) }) {
            things++
            val l = life(d)
            var still = 0
            for (i in 0..(40 * 60)) {
                l.advance(i / 60f, head)
                still = if (l.speedNow > 0.05f) 0 else still + 1
                // Once it has stood for a while it has come round.
                if (still < 3 * 60) continue
                val toPerson = kotlin.math.atan2(head[0] - l.offsetX, head[2] - l.offsetZ)
                val off = abs(CreatureLife.wrapAngle(l.yaw - toPerson))
                if (off > 50f * PI.toFloat() / 180f) { bad += "$name rests $off off"; break }
            }
        }
        assertTrue(things > 0)
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun veryLongBodiesRestAcross() {
        val bad = ArrayList<String>()
        var long = 0
        for ((name, d) in all) {
            val front = BodyFront.angle(d)
            if (CreatureLife.rigid(d) || CreatureLife.flies(d) || abs(cos(front)) <= 0.7f || !BodyFront.long(d, front, 3f)) continue
            long++
            val l = life(d)
            for (i in 0..(30 * 60)) l.advance(i / 60f, head)
            // The way its long axis points, against the line to the person.
            val heading = front - l.yaw
            val toward = kotlin.math.atan2(head[2] - l.offsetZ, head[0] - l.offsetX)
            if (abs(cos(heading - toward)) > 0.6f) bad += "$name end-on ${cos(heading - toward)}"
        }
        println("very long: $long")
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}
