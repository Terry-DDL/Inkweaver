package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.LifeParser
import dev.inkweaver.app.form.OwnEntry
import dev.inkweaver.app.form.OwnPlace
import dev.inkweaver.app.form.OwnWord
import dev.inkweaver.app.form.OwnLives
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.touch.Obstacle
import java.io.File
import kotlin.math.hypot
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-73: every stored answer lives two minutes in its own real layout, with a person who stands for 60 s, comes, stands
 * and goes.
 */
class OwnLifeTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val dt = 1f / 30f

    @Test
    fun everyBeingHasALifeOfItsOwnAndDropsItWhenThePersonComes() {
        val files = File("src/test/resources/anything").listFiles { f -> f.extension == "json" }!!.sorted() +
            listOf("shelled", "cat", "bird", "long", "winged", "fish").map { File("src/test/resources/ai/answer-$it.json") }
        val errs = ArrayList<String>()
        var beings = 0
        for (file in files) {
            val name = file.nameWithoutExtension
            val design = (DesignParser.parse(file.readText()) as DesignResult.Success).design
            // What flies lives in the air and goes its own round there (FlightTest).
            if (!CreatureLife.flies(design) && live(name, design, errs)) beings++
        }
        assertTrue("only $beings have a life", beings >= 12)
        assertTrue(errs.joinToString("; "), errs.isEmpty())
    }

    private fun live(name: String, d: FormDesign, errs: MutableList<String>): Boolean {
        val world = PaintedWorld.of(FormEngine.build(d, 7L, PaintLimits.FORM), d.skin, 7L)
        val obstacles = world.worldItems.map { Obstacle(it.x, it.z, it.core, it.kind) }
        val front = dev.inkweaver.app.form.BodyFront.angle(d)
        val life = CreatureLife(d, world.sculptureReach, obstacles, 7L, frontAngle = front)
        if (!life.alive) return false
        var t = 0f
        var hx = 0f; var hz = 7f
        val done = ArrayList<String>()
        val atFirst = LinkedHashSet<String>(); val atLast = LinkedHashSet<String>()
        val moods = LinkedHashSet<String>()
        var last = ""
        var far = 0f
        var travelled = 0f
        var fastest = 0f
        var headNear = 9f
        var busyNear = 0f
        var alone = 0f; var walked = 0f; var acting = 0f
        var px = 0f; var pz = 0f
        var homeX = 0f; var homeZ = 0f
        var lastHx = 0f; var lastHz = 7f
        while (t < 120f) {
            t += dt
            val size = world.sculptureReach * life.scale
            val away = when { t < 60f -> null; t < 70f -> size + 1.2f; t < 90f -> null; t < 105f -> 9f; else -> null }
            if (away != null) {
                val dx = hx - life.offsetX; val dz = hz - life.offsetZ
                val k = hypot(dx, dz).coerceAtLeast(1e-3f)
                val gx = life.offsetX + dx / k * away; val gz = life.offsetZ + dz / k * away
                val g = hypot(gx - hx, gz - hz)
                val s = min(1f, 0.9f * dt / g.coerceAtLeast(1e-4f))
                hx += (gx - hx) * s; hz += (gz - hz) * s
            }
            life.advance(t, floatArrayOf(hx, 1.65f, hz))
            val x = life.offsetX; val z = life.offsetZ
            assertTrue("$name is not finite", x.isFinite() && z.isFinite() && life.offsetY.isFinite() && life.yaw.isFinite())
            val own = life.own!!
            val doing = own.word?.let { "${own.place}:$it".lowercase() }.orEmpty()
            if (doing.isNotEmpty() && doing != last) {
                done.add("%.0f %s".format(t, doing))
                if (t < 45f) atFirst.add(doing) else atLast.add(doing)
            }
            last = doing
            moods.add(own.mood.name.lowercase())
            if (own.active) { alone += dt; if (own.walking) walked += dt; if (own.word != null) acting += dt }
            // Where it stands once it has walked out of its drawing.
            if (t > 4f && t < 4.05f) { homeX = x; homeZ = z }
            if (t > 4f) {
                val step = hypot(x - px, z - pz)
                travelled += step; fastest = maxOf(fastest, step / dt)
                headNear = min(headNear, hypot(hx - x, hz - z))
                far = maxOf(far, hypot(x - homeX, z - homeZ))
            }
            // Within a second and a half of their coming, nothing of its own goes on.
            val moved = hypot(hx - lastHx, hz - lastHz) / dt
            if (t > 61f && t < 70f && own.active && moved > 0.5f && hypot(hx - x, hz - z) < life.noticeEdge + 1f) busyNear += dt
            lastHx = hx; lastHz = hz
            px = x; pz = z
        }
        val places = done.map { it.substringAfter(' ').substringBefore(':') }.toSet()
        val words = done.map { it.substringAfter(':') }.toSet()
        println("OWN $name home-far=${"%.1f".format(far)} way=${"%.1f".format(travelled)}m top=${"%.1f".format(fastest)} head=${"%.1f".format(headNear)} " +
            "mine=${alone.toInt()}s walking=${walked.toInt()}s doing=${acting.toInt()}s moods=$moods places=${places.size} words=${words.size} | ${done.joinToString(", ")}")
        if (words.size < 4) errs += "$name does only $words"
        val acts = done.map { it.substringAfter(':') }
        if (acts.zipWithNext().any { (a, b) -> a == b }) errs += "$name does one thing twice running"
        if (atLast.isEmpty()) errs += "$name has stopped living"
        if (busyNear > 0.2f) errs += "$name keeps to itself when they come"
        if (fastest > 6f) errs += "$name jumps at $fastest m/s"
        if (far > 7.6f) errs += "$name strays $far"
        return true
    }

    @Test
    fun aSmallBeingStaysByAPersonWhoStandsStill() {
        // Everything worth going to stands far from the person.
        val things = listOf(WorldKind.PINE, WorldKind.ROCK, WorldKind.PEONY).mapIndexed { i, k -> Obstacle(-6f + i, -5f, 0.5f, k) }
        for (temper in listOf(LifeTemper(0.9f, 0.2f, 0.1f, 0.2f), LifeTemper(0.1f, 0.9f, 0.1f, 0.8f))) {
            val own = dev.inkweaver.app.touch.OwnRunner(OwnLives.derive(temper), temper, things, false, false, 9L, company = 3f)
            var x = -4f; var z = -3f
            var far = 0f
            var t = 0f
            while (t < 120f) {
                own.advance(0.1f, x, z, 0.4f, 4f, 3f, 1.2f)
                if (own.walking) {
                    val d = hypot(own.goalX - x, own.goalZ - z)
                    if (d > 1e-3f) { x += (own.goalX - x) / d * minOf(d, 0.15f); z += (own.goalZ - z) / d * minOf(d, 0.15f) }
                }
                t += 0.1f
                if (t > 35f) far = maxOf(far, hypot(x - 4f, z - 3f))
            }
            assertTrue("it keeps $far m away", far < 4f)
        }
    }

    /** Made-up bodies, places and tempers: watched from afar, each does four things that fit it, and rests (IW-148). */
    @Test
    fun anyBodyLivesAVariedCalmLifeAmongAnyThings() {
        val seed = TestSeed.value
        val rng = kotlin.random.Random(seed)
        val kinds = listOf(WorldKind.PINE, WorldKind.ROCK, WorldKind.PEONY, WorldKind.REED, WorldKind.BUTTERFLY, WorldKind.FERN)
        repeat(60) { n ->
            val temper = LifeTemper(rng.nextFloat(), rng.nextFloat(), rng.nextFloat(), rng.nextFloat())
            val body = dev.inkweaver.app.touch.OwnBody(rng.nextInt(13), rng.nextInt(4) > 0, if (rng.nextBoolean()) rng.nextFloat() else 0f)
            val things = kinds.filter { rng.nextBoolean() }.map { Obstacle(rng.nextFloat() * 10f - 5f, rng.nextFloat() * 10f - 5f, 0.4f, it) }
            val entries = if (rng.nextBoolean()) OwnLives.derive(temper) else listOf(OwnEntry(OwnPlace.entries.random(rng), listOf(OwnWord.entries.random(rng))))
            val company = if (rng.nextBoolean()) 2f + rng.nextFloat() * 2f else 0f
            val own = dev.inkweaver.app.touch.OwnRunner(entries, temper, things, false, false, rng.nextLong(), company, body)
            val hx = rng.nextFloat() * 6f - 3f
            val hz = 8f
            var x = 0f
            var z = 0f
            var t = 0f
            var calm = 0f
            var last: OwnWord? = null
            val acts = ArrayList<OwnWord>()
            while (t < 120f) {
                own.advance(0.1f, x, z, 0.5f, hx, hz, 1.5f)
                if (own.walking) {
                    val d = hypot(own.goalX - x, own.goalZ - z)
                    if (d > 1e-3f) { x += (own.goalX - x) / d * min(d, 0.1f); z += (own.goalZ - z) / d * min(d, 0.1f) }
                } else if (own.word == null) calm += 0.1f
                own.word?.let { if (it != last) acts.add(it) }
                last = own.word
                t += 0.1f
            }
            val note = "seed $seed being $n $body company $company: $acts"
            assertTrue("few $note", acts.toSet().size >= 4)
            assertTrue("unfit $note", acts.all(body::can))
            assertTrue("twice $note", acts.zipWithNext().none { (a, b) -> a == b })
            assertTrue("calm ${calm / t} $note", calm / t >= 0.3f)
        }
    }

    @Test
    fun hidingIsOnTheFarSideOfTheThing() {
        val tree = Obstacle(4f, 2f, 0.5f, WorldKind.PINE)
        val entries = listOf(OwnEntry(OwnPlace.TREE, listOf(OwnWord.HIDE_BEHIND)))
        for (seed in 1L..20L) {
            val own = dev.inkweaver.app.touch.OwnRunner(entries, LifeTemper(), listOf(tree), false, false, seed)
            var x = 0f
            var z = 0f
            var fromX = 0f
            var fromZ = 0f
            var frames = 0
            while (own.word != OwnWord.HIDE_BEHIND && frames++ < 2000) {
                fromX = own.goalX
                fromZ = own.goalZ
                own.advance(0.05f, x, z, 0.5f, 40f, 40f, 1f)
                x += (own.goalX - x) * 0.2f
                z += (own.goalZ - z) * 0.2f
            }
            val dot = (own.goalX - tree.x) * (fromX - tree.x) + (own.goalZ - tree.z) * (fromZ - tree.z)
            assertTrue("seed $seed: hides on the side it came from ($dot)", dot < 0f)
        }
    }

    @Test
    fun ownIsReadAndAnyTemperGetsOne() {
        val plan = LifeParser.parse(
            mapOf("own" to listOf(mapOf("at" to "water", "do" to listOf("drink", "nuzzle", "fly_to_moon", "splash", "sit")), mapOf("at" to "moon", "do" to listOf("sit")))),
            dev.inkweaver.app.form.DesignKind.CREATURE, dev.inkweaver.app.form.Nature(dev.inkweaver.app.form.Temper.CALM, dev.inkweaver.app.form.Voice.NONE, dev.inkweaver.app.form.Gait.NONE),
        )!!
        assertEquals(listOf(OwnPlace.WATER), plan.own.map { it.at })
        assertEquals(listOf(OwnWord.DRINK, OwnWord.RUB_ON, OwnWord.SPLASH), plan.own.first().does)
        for (i in 0 until 16) {
            val t = LifeTemper((i and 1).toFloat(), (i shr 1 and 1).toFloat(), (i shr 2 and 1).toFloat(), (i shr 3 and 1).toFloat())
            assertEquals(5, OwnLives.derive(t).map { it.at }.toSet().size)
        }
    }

    @Test
    fun aHangingBodyBeatsAndRises() {
        val motion = LifeParser.parseMotion(mapOf("carry" to "float", "wave" to 0.1))!!
        assertTrue(motion.pulse > 0f)
        val bell = (DesignParser.parse(File("src/test/resources/anything/a05.json").readText()) as DesignResult.Success).design
        assertTrue(bell.effectiveLife().effectiveMotion(bell).pulse > 0f)
        assertEquals(0f, LifeParser.parseMotion(mapOf("carry" to "float", "wave" to 0.8))!!.pulse, 0f)
        val player = dev.inkweaver.app.touch.LifePlayer(dev.inkweaver.app.form.LifePlan(motion = motion), 1f, emptyList())
        var lowSquash = 9f; var highSquash = 0f; var low = 9f; var high = 0f
        var t = 0f
        while (t < 12f) {
            t += dt
            player.advance(dt, 30f, 0f)
            if (t > 2f) {
                lowSquash = min(lowSquash, player.squashY); highSquash = maxOf(highSquash, player.squashY)
                low = min(low, player.offsetY); high = maxOf(high, player.offsetY)
            }
        }
        assertTrue("shape $lowSquash..$highSquash", highSquash - lowSquash > 0.05f)
        assertTrue("height $low..$high", high - low > 0.1f)
    }

    @Test
    fun aNearRuleRepeatsWhileThePersonStaysAndNeverQuiteTheSame() {
        val rules = dev.inkweaver.app.form.ActParser.parse(
            listOf(mapOf("on" to "near", "do" to "shake", "every" to 3), mapOf("on" to "near", "do" to "turn", "amount" to 720, "every" to 4)),
            emptySet(),
        )
        var fired = 0
        val player = dev.inkweaver.app.touch.ActPlayer(rules) { fired++ }
        val peaks = ArrayList<Float>()
        var peak = 0f
        player.near(true)
        var t = 0f
        while (t < 20f) {
            t += dt
            player.advance(dt)
            val v = player.value(0)
            if (v > 0f) peak = maxOf(peak, v) else if (peak > 0f) { peaks.add(peak); peak = 0f }
        }
        assertTrue("fired $fired", fired >= 8)
        assertTrue("all alike $peaks", peaks.size >= 3 && peaks.maxOrNull()!! - peaks.minOrNull()!! > 0.05f)
        player.near(false)
        val then = fired
        repeat(300) { player.advance(dt) }
        assertEquals(then, fired)
    }
}
