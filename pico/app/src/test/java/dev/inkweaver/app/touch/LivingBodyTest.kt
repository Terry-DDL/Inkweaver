package dev.inkweaver.app.touch

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import dev.inkweaver.app.paint.BodyBend
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-45: some hundred random bodies and tempers, fixed seed. */
class LivingBodyTest {
    private val dt = 1f / 60f

    private fun wrap(a: Float) = atan2(sin(a), cos(a))

    private fun plan(rng: Random, steps: Boolean): LifePlan {
        // Every action except those that name a turn of the whole body.
        val actions = LifeAction.entries.filter { it != LifeAction.SPIN && it != LifeAction.TURN_AWAY }
        fun list() = List(1 + rng.nextInt(4)) {
            LifeStep(actions[rng.nextInt(actions.size)], far = rng.nextFloat() * 4f, speed = 0.3f + rng.nextFloat() * 2f, secs = 0.3f + rng.nextFloat() * 2f)
        }
        return LifePlan(
            size = rng.nextFloat(),
            near = if (steps && rng.nextBoolean()) list() else emptyList(),
            touch = if (steps) listOf(list()) else emptyList(),
            temper = LifeTemper(rng.nextFloat(), rng.nextFloat(), rng.nextFloat(), rng.nextFloat()),
        )
    }

    private fun player(rng: Random, plan: LifePlan, alive: Boolean, n: Int) = LifePlayer(
        plan, radius = 0.3f + rng.nextFloat(), obstacles = emptyList(),
        motion = MotionParams(headingDeg = rng.nextFloat() * 360f - 180f), alive = alive, seed = n.toLong(),
    )

    /** IW-259: whatever the body does of itself, a drawn line takes it to the place it leads to. */
    @Test
    fun aLedBodyComesToWhereItIsLed() {
        val seed = System.nanoTime()
        val rng = Random(seed)
        for (n in 0 until 200) {
            val player = player(rng, plan(rng, true), true, n)
            val way = rng.nextFloat() * 2f * PI.toFloat()
            val far = 3f + rng.nextFloat() * 4f
            val x = cos(way) * far; val z = sin(way) * far
            // The person stands behind where it starts.
            val hx = -cos(way) * 7f; val hz = -sin(way) * 7f
            repeat(60) { player.advance(dt, hx, hz) }
            var best = Float.MAX_VALUE
            repeat(60 * 30) {
                player.lead(x, z)
                player.advance(dt, hx, hz)
                best = minOf(best, hypot(player.posX - x, player.posZ - z))
            }
            assertTrue("seed $seed body $n stays $best m off", best < 0.6f)
        }
    }

    @Test
    fun itGoesWhereItsNosePointsAndTurnsGently() {
        val rng = Random(45)
        for (n in 0 until 300) {
            val player = player(rng, plan(rng, true), true, n)
            val offset = player.motion.headingDeg * (PI.toFloat() / 180f)
            var hx = rng.nextFloat() * 14f - 7f
            var hz = rng.nextFloat() * 14f - 7f
            var x = 0f; var z = 0f; var w = 0f
            repeat(60 * 15) { t ->
                if (t % 240 == 0) { hx = rng.nextFloat() * 14f - 7f; hz = rng.nextFloat() * 14f - 7f }
                if (t == 300) player.triggerTouch(hx, hz)
                player.advance(dt, hx, hz)
                val moved = hypot(player.posX - x, player.posZ - z)
                if (moved > 1e-4f && !player.givingWay) {
                    val off = abs(wrap(atan2(player.posZ - z, player.posX - x) - player.heading - offset))
                    // A few steps back keep the front on the person (IW-57).
                    assertTrue("body $n goes $off off its nose", minOf(off, PI.toFloat() - off) < 0.35f)
                }
                assertTrue("body $n turns at ${player.turnRateNow}", abs(player.turnRateNow) < 2.6f)
                assertTrue("body $n changes its turn by ${player.turnRateNow - w}", abs(player.turnRateNow - w) < 0.09f)
                x = player.posX; z = player.posZ; w = player.turnRateNow
            }
        }
    }

    @Test
    fun withoutACauseItDoesNotTurnAndAThingNeverDoes() {
        val rng = Random(46)
        for (n in 0 until 300) {
            val alive = n % 2 == 0
            val player = player(rng, plan(rng, !alive), alive, n)
            repeat(60 * 12) { t ->
                // A living body with nobody about; a thing with somebody walking round it and touching it.
                val a = t / 100f
                if (alive) player.advance(dt, 30f, 30f)
                else {
                    if (t % 200 == 0) player.triggerTouch(cos(a) * 3f, sin(a) * 3f)
                    player.advance(dt, cos(a) * 3f, sin(a) * 3f)
                }
                assertTrue("body $n turned to ${player.heading}", abs(player.heading) < if (alive) 0.52f else 1e-4f)
            }
        }
    }

    @Test
    fun someoneComingCloseIsAlwaysAnswered() {
        val rng = Random(47)
        for (n in 0 until 300) {
            val player = player(rng, plan(rng, rng.nextBoolean()), true, n)
            val a = rng.nextFloat() * 6.28f
            repeat(120) { player.advance(dt, cos(a) * 9f, sin(a) * 9f) }
            var answered = false
            for (t in 0 until 240) {
                val d = 9f - 7.5f * (t / 240f)
                player.advance(dt, cos(a) * d, sin(a) * d)
                if (t > 120 && (player.scaleMul > 1.02f || player.isMoving)) answered = true
            }
            assertTrue("body $n ignored the person", answered)
        }
    }

    @Test
    fun aLongBodyFollowsItsOwnTrackAndKeepsItsPieces() {
        val rng = Random(48)
        for (n in 0 until 100) {
            val nodes = (0..7).joinToString(",") { i ->
                "[${2.0 - i * 0.55},${0.8 + rng.nextDouble() * 0.7},${rng.nextDouble() * 0.2 - 0.1},0.1]"
            }
            val json = """{"name":"long","kind":"creature","parts":[{"k":"limb","p":[$nodes]}]}"""
            val design = (DesignParser.parse(json) as DesignResult.Success).design
            val bend = BodyBend.create(design, 1f)!!
            fun length(c: FloatArray, i: Int): Float {
                val x = c[i * 3 + 3] - c[i * 3]; val y = c[i * 3 + 4] - c[i * 3 + 1]; val z = c[i * 3 + 5] - c[i * 3 + 2]
                return sqrt(x * x + y * y + z * z)
            }
            var x = 0f; var z = 0f; var yaw = 0f
            repeat(600) { t ->
                yaw += (rng.nextFloat() - 0.5f) * 0.1f
                x += cos(yaw) * dt; z -= sin(yaw) * dt
                bend.update(dt, x, z, yaw, 1f, 0f)
                if (t % 50 == 0) for (i in 0 until bend.joints - 1) {
                    assertEquals("body $n piece $i", length(bend.restChain, i), length(bend.chain, i), 0.002f)
                }
            }
        }
    }

    @Test
    fun aTouchedSchoolBurstsAllWaysAndGathersAgain() {
        val rng = Random(49)
        for (n in 0 until 100) {
            val size = 6 + rng.nextInt(20)
            val flock = Flock(size)
            flock.burst(IntArray(size) { it })
            val ways = (0 until size).map { atan2(flock.velocity[it * 3 + 2], flock.velocity[it * 3]) }.sorted()
            var widest = ways.first() + 2f * PI.toFloat() - ways.last()
            for (i in 1 until ways.size) widest = maxOf(widest, ways[i] - ways[i - 1])
            assertTrue("school of $size covers only ${2 * PI - widest}", 2f * PI.toFloat() - widest > 4.71f)
            fun gap(i: Int) = sqrt((0..2).sumOf { (flock.offset[i * 3 + it] * flock.offset[i * 3 + it]).toDouble() }).toFloat()
            var farthest = 0f
            repeat(60 * 20) {
                for (i in 0 until size) flock.step(i, dt, 0f, 3f, 0f)
                farthest = maxOf(farthest, (0 until size).map { gap(it) }.average().toFloat())
            }
            assertTrue("school of $n bursts $farthest m", farthest in 1.8f..4.2f)
            for (i in 0 until size) assertTrue("fish $i still ${gap(i)} m away", gap(i) < 0.1f)
        }
    }

    @Test
    fun legsStandOnTheGroundOfEverySetting() {
        val rng = Random(50)
        for (n in 0 until 100) {
            val setting = listOf("underwater", "air", "land")[n % 3]
            val up = if (setting == "land") 0.0 else rng.nextDouble() * 1.5
            val hip = up + 0.9
            val json = """{"name":"walker","kind":"creature","world":{"setting":"$setting"},"parts":[
                {"k":"ball","c":[0,${hip + 0.2},0],"s":[0.7,0.35,0.5]},
                {"k":"limb","m":true,"move":"step","p":[[0.4,$hip,0.3,0.1],[0.5,${up + 0.45},0.5,0.08],[0.55,${up + 0.08},0.55,0.08]]}]}"""
            val design = (DesignParser.parse(json) as DesignResult.Success).design
            val leg = design.parts.filterIsInstance<dev.inkweaver.app.form.Limb>().single()
            val low = leg.nodes.size - 4
            assertEquals("walker $n in $setting", 0f, leg.nodes[low + 1] - leg.nodes[low + 3], 0.02f)
            assertEquals(MotionCarry.GROUND, design.effectiveLife().effectiveMotion(design).carry)
        }
    }

    @Test
    fun aPersonSevenMetresOffIsSeenWithoutATouch() {
        val rng = Random(51)
        for (n in 0 until 200) {
            // The person stands still in front and a little aside, so that only the noticing can answer.
            val player = player(rng, plan(rng, false), true, n)
            var swell = 1f
            repeat(60 * 15) { t ->
                player.advance(dt, 7f, 1f)
                if (t < 60) swell = maxOf(swell, player.scaleMul)
            }
            assertTrue("body $n only swells to $swell when it sees someone", swell > 1.07f)
        }
    }
}
