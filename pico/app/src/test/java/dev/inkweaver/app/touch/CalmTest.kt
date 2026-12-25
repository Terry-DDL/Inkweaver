package dev.inkweaver.app.touch

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeCan
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-57: at rest while the person stands, and a clear answer to each stage of their coming and going. */
class CalmTest {
    private val dt = 1f / 60f

    private class Being(val name: String, val make: () -> LifePlayer)

    private fun stored(): List<Being> = File("src/test/resources/form").listFiles()!!
        .filter { it.name.endsWith(".json") && (it.name.startsWith("design-") || it.name.startsWith("owner-")) }
        .sortedBy { it.name }
        .mapNotNull { file ->
            val design: FormDesign = (DesignParser.parse(file.readText()) as? DesignResult.Success)?.design ?: return@mapNotNull null
            val plan = design.effectiveLife()
            val motion = plan.effectiveMotion(design)
            Being(file.name) { LifePlayer(plan, radius = 1.6f, obstacles = emptyList(), motion = motion, seed = 1L) }
        }

    private fun random(): List<Being> = (0 until 200).map { n ->
        val rng = Random(5700 + n)
        fun list() = List(rng.nextInt(0, 4)) { LifeStep(LifeAction.entries[rng.nextInt(LifeAction.entries.size)], secs = 0.5f + rng.nextFloat()) }
        val plan = LifePlan(
            size = rng.nextFloat(), idle = list(), near = list(), touch = listOf(list()), trick = list(),
            temper = LifeTemper(rng.nextFloat(), rng.nextFloat(), rng.nextFloat(), rng.nextFloat()),
        )
        val motion = MotionParams(
            carry = MotionCarry.entries[rng.nextInt(3)], wave = rng.nextFloat(), spring = rng.nextFloat(),
            headingDeg = if (rng.nextBoolean()) 0f else rng.nextFloat() * 360f - 180f,
        )
        val radius = 0.3f + rng.nextFloat() * 1.5f
        val front = rng.nextFloat() * 2f * PI.toFloat() - PI.toFloat()
        val can = LifeCan(fly = rng.nextFloat(), dive = rng.nextFloat(), rear = rng.nextFloat(), spread = rng.nextFloat(), flat = rng.nextFloat())
        Being("random $n") { LifePlayer(plan, radius, emptyList(), front, motion, seed = n.toLong(), can = can) }
    }

    /** The same made at random, each at a size of its own (IW-66). */
    private fun sized(): List<Being> = (0 until 200).map { n ->
        val rng = Random(6600 + n)
        val stature = 0.4f * Math.pow(9.0 / 0.4, rng.nextDouble()).toFloat()
        val plan = LifePlan(
            size = dev.inkweaver.app.form.LifeParser.sizeOf(stature), stature = stature, touch = listOf(emptyList()),
            temper = LifeTemper(rng.nextFloat(), rng.nextFloat(), rng.nextFloat(), rng.nextFloat()),
        )
        val motion = MotionParams(carry = MotionCarry.entries[rng.nextInt(3)], wave = rng.nextFloat(), spring = rng.nextFloat())
        // As drawn it is 3 to 5 m long, half that to either side of its middle.
        val drawn = 3f + 2f * rng.nextFloat()
        val radius = drawn * 0.35f
        val k = stature / drawn
        val high = drawn * (0.2f + 0.8f * rng.nextFloat())
        val front = rng.nextFloat() * 2f * PI.toFloat() - PI.toFloat()
        Being("sized $n of $stature m") {
            LifePlayer(plan, radius, emptyList(), front, motion, seed = n.toLong()).also {
                it.frame.top = high * k; it.frame.front = drawn * 0.5f * k; it.frame.across = drawn * 0.25f * k
                it.resize(k); it.span = drawn * 0.5f * k
            }
        }
    }

    /** Everything of the pose that is seen, to count how much of it changes. */
    private fun pose(p: LifePlayer) = floatArrayOf(p.posX, p.posZ, p.heading, p.pitchRad, p.rollRad, p.scaleMul, p.offsetY, p.squashY)

    private fun change(a: FloatArray, b: FloatArray) =
        a.indices.sumOf { abs(if (it == 2) LifePlayer.wrapAngle(a[it] - b[it]) else a[it] - b[it]).toDouble() }.toFloat()

    private fun off(p: LifePlayer, x: Float, z: Float) = abs(LifePlayer.wrapAngle(atan2(z - p.posZ, x - p.posX) - p.heading))

    @Test
    fun aPersonWhoOnlyStandsSeesItRest() {
        for (being in stored() + random() + sized()) {
            val p = being.make()
            var turned = 0f; var spot = 0f; var forms = 0; var rest = 0; var frames = 0; var worst = 0f
            var heading = p.heading; var form = p.posture
            // A small body is stood before at its own distance, within what it notices.
            val z = if (p.frame.real) p.noticeEdge - 0.5f else 7f
            while (frames < 3600) {
                p.advance(dt, 0f, z)
                frames++
                val d = abs(LifePlayer.wrapAngle(p.heading - heading)); heading = p.heading
                turned += d
                if (p.speedNow < 0.1f && d > 0.004f) spot += dt
                if (p.posture != form) { forms++; form = p.posture }
                if (p.speedNow < 0.05f && d < 0.002f && p.altitude == 0f) rest++
                if (frames > 600 && p.mind.stage != Stage.ALONE) worst = maxOf(worst, off(p, 0f, z))
            }
            val turnedDeg = turned * 180f / PI.toFloat()
            assertTrue("${being.name} turned $turnedDeg", turnedDeg <= 360f)
            assertTrue("${being.name} turned on the spot for $spot s", spot <= 4f)
            assertTrue("${being.name} changed form $forms times", forms <= 3)
            assertTrue("${being.name} rested only $rest frames", rest > 1800)
            assertTrue("${being.name} looks ${worst * 57.3f} degrees away", worst <= 25f / 57.3f)
        }
    }

    @Test
    fun everyStageIsSeenWithinASecond() {
        for (being in stored() + random() + sized()) {
            val p = being.make()
            // What rest looks like: the same person standing far enough off, after it has got used to them.
            var last = pose(p)
            var still = 0f
            val z0 = if (p.frame.real) p.noticeEdge - 0.5f else 7f
            repeat(60 * 20) { t -> p.advance(dt, 0f, z0); if (t >= 600) still += change(pose(p), last); last = pose(p) }
            val restPerSec = still / 10f

            p.reset(); last = pose(p)
            var x = 0f; var z = if (p.frame.real) maxOf(11f, p.noticeEdge + 2.5f) else 11f
            var t = 0f
            var stage = p.mind.stage
            val moments = LinkedHashMap<Stage, Float>()
            var since = -1f; var sum = 0f; var at = stage
            var reachedAt = -1f
            while (t < 45f) {
                t += dt
                val d = hypot(x - p.posX, z - p.posZ)
                val pace = 0.9f * dt
                if (reachedAt < 0f) {
                    if (d < p.reachEdge - 0.3f) reachedAt = t
                    else if (t > 1f) { x += (p.posX - x) / d * pace; z += (p.posZ - z) / d * pace }
                } else if (t > reachedAt + 7f && d < p.noticeEdge + 3f) {
                    x += (x - p.posX) / d * pace; z += (z - p.posZ) / d * pace
                }
                p.advance(dt, x, z)
                if (p.mind.stage != stage) {
                    stage = p.mind.stage
                    // A stage that is over within the second keeps what it showed.
                    if (since >= 0f) moments.putIfAbsent(at, sum)
                    since = -1f
                    if (stage != Stage.ALONE) { at = stage; since = 0f; sum = 0f }
                }
                if (since >= 0f) {
                    sum += change(pose(p), last); since += dt
                    if (since >= 1f) { moments.putIfAbsent(at, sum); since = -1f }
                }
                last = pose(p)
            }
            for (s in listOf(Stage.NOTICED, Stage.NEAR, Stage.REACH, Stage.LEAVING)) {
                val moved = moments[s]
                assertTrue("${being.name} never came to $s: $moments", moved != null)
                assertTrue("${being.name} at $s moves $moved, at rest $restPerSec a second", moved!! > 0.1f && moved >= 3f * restPerSec)
            }
        }
    }

    @Test
    fun rushingIsAnsweredOtherwiseThanComingSlowly() {
        for (temper in listOf(LifeTemper(1f, 0f, 0f, 0f), LifeTemper(0f, 1f, 0f, 0f), LifeTemper(0f, 0f, 1f, 0f), LifeTemper(0f, 0f, 0f, 1f))) {
            fun come(pace: Float): String {
                val p = LifePlayer(LifePlan(temper = temper), radius = 0.6f, obstacles = emptyList(), initialHeading = (PI / 2).toFloat())
                var z = 9f
                var highest = 0f
                repeat(60 * 14) {
                    if (z > 3.8f) z -= pace * dt
                    p.advance(dt, 0f, z)
                    highest = maxOf(highest, p.scaleMul)
                }
                return "%.1f %.2f".format(p.posZ, highest)
            }
            assertNotEquals("$temper", come(0.6f), come(2.5f))
        }
    }

    @Test
    fun aSchoolPartsBeforeAPersonAndClosesBehindThem() {
        val flock = Flock(12)
        fun gap(i: Int) = abs(flock.offset[i * 3]) + abs(flock.offset[i * 3 + 2])
        repeat(240) {
            flock.person(dt, 0f, 1.6f, 0f)
            for (i in 0 until 12) flock.step(i, dt, cos(i * 0.5f) * 2f, 1.6f, sin(i * 0.5f) * 2f)
        }
        assertTrue("only ${gap(0)} m", gap(0) > 0.5f)
        repeat(60 * 12) {
            flock.person(dt, 0f, 1.6f, 30f)
            for (i in 0 until 12) flock.step(i, dt, cos(i * 0.5f) * 2f, 1.6f, sin(i * 0.5f) * 2f)
        }
        assertTrue("still ${gap(0)} m", gap(0) < 0.1f)
    }

    @Test
    fun aSchoolOpensBeforeSomeoneWhoWalksInByTheMetre() {
        for (seed in 0 until 40) {
            val rng = Random(seed)
            val n = 6 + rng.nextInt(20)
            val places = Array(n) { floatArrayOf(rng.nextFloat() - 0.5f, 1.2f + rng.nextFloat() * 0.8f, rng.nextFloat() - 0.5f) }
            val flock = Flock(n)
            var x = 6f
            fun run(secs: Float, pace: Float, check: () -> Unit = {}) = repeat((secs / dt).toInt()) {
                x -= pace * dt
                flock.person(dt, x, 1.6f, 0f)
                for (i in 0 until n) flock.step(i, dt, places[i][0], places[i][1], places[i][2])
                check()
            }
            fun moved(i: Int) = hypot(flock.offset[i * 3], flock.offset[i * 3 + 2])
            run(2f, 0f)
            assertTrue("seed $seed stirs at 6 m", (0 until n).none { flock.disturbed(it) })
            var headFirst = false
            val look = { if ((0 until n).any { flock.lead[it] > 0.5f && moved(it) < 0.05f }) headFirst = true }
            // One key press: a metre at 1.2 m/s, then a stop.
            repeat(2) { run(1f / 1.2f, 1.2f, look); run(1.5f, 0f, look) }
            assertTrue("seed $seed: no head turned first by 4 m", headFirst)
            repeat(2) { run(1f / 1.2f, 1.2f); run(1.5f, 0f) }
            run(3f, 0f) {
                for (i in 0 until n) {
                    val dx = places[i][0] + flock.offset[i * 3] - x
                    val dy = places[i][1] + flock.offset[i * 3 + 1] - 1.6f
                    val dz = places[i][2] + flock.offset[i * 3 + 2]
                    val d = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
                    assertTrue("seed $seed: fish $i is $d m from the person", d >= 1.2f)
                }
            }
        }
    }

    @Test
    fun aPersonFarOffSeesItStrollAndStay() {
        for (being in stored() + random() + sized().take(40)) {
            val p = being.make()
            var walked = 0f
            var rest = 0
            var x = p.posX; var z = p.posZ
            // Just past what it notices; a very large one notices everything within its attention and never strolls.
            val away = if (p.frame.real) p.noticeEdge + 2.5f else 10f
            if (away >= LifePlayer.ATTENTION - 0.5f) continue
            repeat(60 * 90) {
                p.advance(dt, 0f, away)
                walked += hypot(p.posX - x, p.posZ - z); x = p.posX; z = p.posZ
                if (p.speedNow < 0.05f) rest++
                assertTrue("${being.name} strolled into the person's notice", p.mind.stage == Stage.ALONE)
            }
            assertTrue("${being.name} walked only $walked m", walked >= 1f)
            assertTrue("${being.name} rested only $rest frames", rest > 60 * 45)
        }
    }
}
