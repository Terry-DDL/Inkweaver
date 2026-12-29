package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.look.SUBJECT_FORM_LIMITS
import dev.inkweaver.app.look.SUBJECT_PAINT_LIMITS
import dev.inkweaver.app.look.SubjectStage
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
    @get:org.junit.Rule val seedSaid = TestSeed

    private val all: List<Pair<String, FormDesign>> = listOf("rough", "rough2").flatMap { dir ->
        File("src/test/resources", dir).listFiles { f -> f.extension == "json" }!!.sorted().mapNotNull { f ->
            (DesignParser.parse(f.readText()) as? DesignResult.Success)?.let { "$dir/${f.name}" to it.design }
        }
    }

    private fun life(d: FormDesign) = CreatureLife(d, 2f, emptyList(), 7L, frontAngle = BodyFront.angle(d)).also {
        it.firstSeen = true
        it.comesNearer = true
    }

    private val things = listOf(
        Obstacle(3f, -2f, 0.6f, WorldKind.PINE), Obstacle(-3f, 1f, 0.4f, WorldKind.ROCK),
        Obstacle(1f, 3f, 0.3f, WorldKind.LOTUS),
    )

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

    @Test fun whateverFloatsHangsSideOnAndWavesOnTheSpot() {
        val answers = all + File("src/test/resources/ai").listFiles { f -> f.extension == "json" }!!.sorted().mapNotNull { f ->
            (DesignParser.parse(f.readText()) as? DesignResult.Success)?.let { "ai/${f.name}" to it.design }
        }
        val bad = ArrayList<String>()
        var floating = 0
        var winged = 0
        for ((name, d) in answers) {
            val legs = PartRig.create(d, groundY = 0f, frontAngle = BodyFront.angle(d))?.legCount ?: 0
            val floats = d.effectiveLife().effectiveMotion(d).carry == MotionCarry.FLOAT
            if (!CreatureLife.isAlive(d) || !(floats || CreatureLife.flies(d, legs))) continue
            floating++
            val built = FormEngine.build(d, 7L, SUBJECT_FORM_LIMITS)
            val stage = SubjectStage(d, PaintedWorld.of(built, d.skin, 7L, SUBJECT_PAINT_LIMITS), 7L, obstacles = emptyList())
            val l = stage.life
            l.firstSeen = true
            val wings = d.parts.any { it is Limb && it.move == PartMove.FLAP } ||
                d.details.any { it is dev.inkweaver.app.form.Fan && it.move == PartMove.FLAP }
            var first: List<FloatArray>? = null
            var moved = 0f
            var turned = 0f
            var away = 0f
            var at: Pair<Float, Float>? = null
            for (i in 0..(3.9f * 30).toInt()) {
                stage.step(1f / 30f, i / 30f, head)
                if (i < 2) continue
                val toPerson = kotlin.math.atan2(head[0] - l.offsetX, head[2] - l.offsetZ)
                turned = maxOf(turned, abs(CreatureLife.wrapAngle(l.yaw - toPerson)))
                val was = at ?: (l.offsetX to l.offsetZ).also { at = it }
                away = maxOf(away, hypot(l.offsetX - was.first, l.offsetZ - was.second), if (l.flight == null) 0f else 99f)
                if (i < 30) continue
                val now = stage.mine.indices.map { stage.localPositions(it).copyOf() }
                val from = first ?: now.also { first = it }
                for (n in now.indices) for (k in now[n].indices) moved = maxOf(moved, abs(now[n][k] - from[n][k]))
            }
            val share = moved / maxOf(stage.x1 - stage.x0, stage.y1 - stage.y0, stage.z1 - stage.z0)
            if (turned > 20f * PI.toFloat() / 180f || away > 0.01f) bad += "$name turned $turned away $away"
            if (wings && !CreatureLife.rigid(d)) {
                winged++
                if (share < 0.01f) bad += "$name hangs stock still $share"
                println("floating $name $share")
            }
        }
        assertTrue("$floating $winged", floating > 3 && winged > 1)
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

    @Test fun whoComesToStandByThePersonStaysFarEnoughToBeSeenWholeAndInFront() {
        val seeds = java.util.Random(TestSeed.value)
        val bad = ArrayList<String>()
        var came = 0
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

    @Test fun madeThingsEnterFacingTheViewerAndHoldTheirHeadingAtRest() {
        val bad = ArrayList<String>()
        var quiet = 0
        for ((name, d) in all.filter { CreatureLife.rigid(it.second) }) {
            val l = life(d)
            l.advance(0f, head)
            l.advance(1f / 60f, head)
            val toPerson = kotlin.math.atan2(head[0] - l.offsetX, head[2] - l.offsetZ)
            val entry = abs(CreatureLife.wrapAngle(l.yaw - toPerson))
            if (entry > 50f * PI.toFloat() / 180f) bad += "$name enters $entry off"
            var still = 0
            var restingYaw = l.yaw
            for (i in 2..(40 * 60)) {
                l.advance(i / 60f, head)
                still = if (l.showing || l.performing || l.speedNow > 0.05f) 0 else still + 1
                if (still < 3 * 60) continue
                if (still == 3 * 60) restingYaw = l.yaw
                quiet++
                val turn = abs(CreatureLife.wrapAngle(l.yaw - restingYaw))
                if (turn > 0.01f) { bad += "$name turned $turn while resting"; break }
            }
        }
        assertTrue("no quiet rigid poses", quiet > 0)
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
            var i = 0
            // It rests: not in the middle of showing what it can.
            while (i <= 30 * 60 || l.showing || l.galloping) l.advance(i++ / 60f, head)
            repeat(8 * 60) { l.advance(i++ / 60f, head) }
            // The way its long axis points, against the line to the person.
            val heading = front - l.yaw
            val toward = kotlin.math.atan2(head[2] - l.offsetZ, head[0] - l.offsetX)
            if (abs(cos(heading - toward)) > 0.6f) bad += "$name end-on ${cos(heading - toward)}"
        }
        println("very long: $long")
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}
