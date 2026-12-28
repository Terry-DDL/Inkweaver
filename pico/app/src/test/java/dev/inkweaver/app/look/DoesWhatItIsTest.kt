package dev.inkweaver.app.look

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeCan
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import dev.inkweaver.app.paint.PaintedWorld
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.touch.LifePlayer
import dev.inkweaver.app.touch.Obstacle
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the answer says a being can do is seen in what it does (IW-190). */
class DoesWhatItIsTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val dt = 1f / 30f

    private class Seen(var fast: Float = 0f, var high: Float = 0f, var low: Float = 0f, var idled: Boolean = false, var moved: Float = 0f, var jump: Float = 0f, var ran: Boolean = false, var runFast: Float = 0f)

    private fun with(
        p: LifePlan, can: LifeCan? = p.can, size: Float = p.size, idle: List<LifeStep> = p.idle,
        near: List<LifeStep> = p.near, touch: List<List<LifeStep>> = p.touch,
    ) = LifePlan(mood = p.mood, size = size, idle = idle, near = near, touch = touch, motion = p.motion, voice = p.voice, can = can)

    private fun withLife(d: FormDesign, life: LifePlan) = FormDesign(
        kind = d.kind, name = d.name, story = d.story, viewDistance = d.viewDistance, skin = d.skin, parts = d.parts, details = d.details,
        world = d.world, nature = d.nature, life = life, declaredLegs = d.declaredLegs, drawnLines = d.drawnLines,
    )

    private fun watch(p: LifePlayer, seconds: Float, headX: Float, touchAt: Float = -1f): Seen {
        val s = Seen()
        var t = 0f
        var touched = false
        while (t < seconds) {
            if (touchAt >= 0f && t >= touchAt && !touched) { p.triggerTouch(headX, 0f); touched = true }
            p.advance(dt, headX, 0f)
            s.fast = maxOf(s.fast, p.speedNow)
            s.high = maxOf(s.high, p.altitude)
            s.low = minOf(s.low, p.altitude)
            s.moved = maxOf(s.moved, hypot(p.posX, p.posZ))
            if (p.galloping) { s.ran = true; s.runFast = maxOf(s.runFast, p.speedNow); s.jump = maxOf(s.jump, p.offsetY) }
            s.idled = s.idled || p.idling && abs(p.rollRad) > 0.04f
            t += dt
        }
        return s
    }

    private fun player(seed: Long, plan: LifePlan, can: LifeCan, carry: MotionCarry = MotionCarry.GROUND, ownLife: Boolean = true): LifePlayer {
        val rng = Random(seed)
        return LifePlayer(
            with(plan, size = 0.2f + 0.6f * rng.nextFloat()), radius = 0.3f + 0.3f * rng.nextFloat(), obstacles = if (ownLife) listOf(Obstacle(30f, 30f, 0.5f, WorldKind.ROCK)) else emptyList(), seed = seed,
            motion = MotionParams(carry = carry), can = can, legs = if (carry == MotionCarry.GROUND) 2 * rng.nextInt(1, 5) else 0,
        )
    }

    private val seeds = listOf(12062L, 67710L, 24899L) + kotlin.random.Random(TestSeed.value).let { r -> List(6) { r.nextLong(1, 100_000) } }

    @Test
    fun idleGesturesPlay() {
        val sway = LifePlan(idle = listOf(LifeStep(LifeAction.SWAY, strength = 0.25f, times = 2, secs = 1.8f)))
        for (seed in seeds) assertTrue("seed $seed", watch(player(seed, sway, LifeCan()), 40f, 7f).idled)
    }

    @Test
    fun gallopIsAFasterGaitThatJumps() {
        for (seed in seeds) {
            val still = watch(player(seed, LifePlan(), LifeCan(gallop = 0f)), 150f, 7f)
            val runs = watch(player(seed, LifePlan(), LifeCan(gallop = 1f, leap = 1f)), 150f, 7f)
            assertTrue("seed $seed: without gallop it ran", !still.ran)
            assertTrue("seed $seed: ran ${runs.ran} at ${runs.runFast}", runs.ran && runs.runFast > 1.6f)
            assertTrue("seed $seed: jump ${runs.jump}", runs.jump > 0.2f)
        }
    }

    @Test
    fun aSwimmerGoesDownAndAFlyerUp() {
        fun touched(a: LifeAction) = LifePlan(touch = listOf(listOf(LifeStep(a, secs = 8f))))
        for (seed in seeds) {
            val dive = watch(player(seed, touched(LifeAction.DIVE), LifeCan(dive = 0.9f), MotionCarry.FLOAT), 12f, 4f, 1f)
            assertTrue("seed $seed: ${dive.low} ${dive.high}", dive.low < -0.15f && dive.high < 0.05f)
            val fly = watch(player(seed, touched(LifeAction.FLY), LifeCan(fly = 0.9f), MotionCarry.FLOAT), 12f, 4f, 1f)
            assertTrue("seed $seed: ${fly.high}", fly.high > 0.5f)
        }
    }

    @Test
    fun aNearStepThatTravelsIsTaken() {
        val round = LifePlan(near = listOf(LifeStep(LifeAction.CIRCLE, far = 2f, secs = 4f)))
        for (seed in seeds) assertTrue("seed $seed", watch(player(seed, round, LifeCan(gallop = 0f), ownLife = false), 12f, 2.6f).moved > 0.5f)
    }

    @Test
    fun aFlyerOnTheGroundTakesOffByItself() {
        for (seed in seeds) {
            val s = watch(player(seed, LifePlan(), LifeCan(fly = 0.78f, gallop = 0f)), 60f, 5f)
            assertTrue("seed $seed: ${s.high}", s.high > 0.5f)
        }
    }

    /** A long body with no legs, made up: thick at the front, lying along the ground. */
    private fun long(): FormDesign {
        val nodes = FloatArray(9 * 4)
        for (k in 0 until 9) { nodes[k * 4] = 1.5f - 0.35f * k; nodes[k * 4 + 1] = 0.16f; nodes[k * 4 + 3] = 0.16f - 0.01f * k }
        return FormDesign(
            "long", "", DesignKind.CREATURE, null, Skin(SkinPattern.NONE, 0x4f7a5a, 0xd0a040, 0f),
            listOf(Limb(nodes, blend = 0.1f, mirror = false, move = null)),
            listOf(Eye(P3(1.5f, 0.32f, 0f), 0.05f, P3(1f, 0f, 0f), 0, false)),
            WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
        )
    }

    /** Film strips of the app's own meshes, seen from where the person stands: each row is one being over time. */
    @Test
    fun strips() {
        fun answer(name: String) = (DesignParser.parse(File("src/test/resources/" + if ("/" in name) "$name.json" else "ai/answer-$name.json").readText()) as DesignResult.Success).design
        class Row(val name: String, val can: LifeCan, val idle: List<LifeStep>? = null, val does: LifeAction? = null, val touchAt: Float = -1f, val from: Float, val every: Float, val atRun: Boolean = false)
        val rows = listOf(
            Row("long", LifeCan(creep = 0f), from = 8f, every = 0.6f),
            Row("long", LifeCan(creep = 1f), from = 8f, every = 0.6f),
            Row("cat", LifeCan(gallop = 0f), from = 14f, every = 0.45f),
            Row("cat", LifeCan(gallop = 1f, leap = 1f), from = 8f, every = 0.45f, atRun = true),
            Row("cat", LifeCan(), idle = listOf(LifeStep(LifeAction.SWELL, secs = 3f), LifeStep(LifeAction.SWAY, times = 2, secs = 3f)), from = 6f, every = 0.5f),
            Row("fish", LifeCan(dive = 0.9f), does = LifeAction.DIVE, touchAt = 1f, from = 1f, every = 0.75f),
            Row("rough/12", LifeCan(fly = 0.78f, dive = 0.74f), from = 9f, every = 0.75f),
            Row("dragon", LifeCan(fly = 1f), does = LifeAction.FLY, touchAt = 1f, from = 1f, every = 0.75f),
        )
        val w = 240
        val h = 120
        val sheet = Picture(w * 12, h * rows.size)
        val eye = floatArrayOf(0f, 1.6f, 6f)
        val camera = floatArrayOf(0f, 2.6f, 11f)
        rows.forEachIndexed { r, row ->
            val read = if (row.name == "long") long() else answer(row.name)
            val old = read.effectiveLife()
            val life = with(old, can = row.can, idle = row.idle ?: old.idle, near = emptyList(),
                touch = row.does?.let { listOf(listOf(LifeStep(it, secs = 8f))) } ?: old.touch)
            val design = subjectOnlyDesign(withLife(read, life))
            val built = FormEngine.build(design, 7L, SUBJECT_FORM_LIMITS)
            val world = PaintedWorld.of(built, design.skin, 7L, SUBJECT_PAINT_LIMITS)
            val stage = SubjectStage(design, world, 7L, obstacles = listOf(Obstacle(30f, 30f, 0.5f, WorldKind.ROCK)))
            var t = 0f
            var shot = 0
            var touched = false
            var from = if (row.atRun) Float.NaN else row.from
            while (shot < 12) {
                if (from.isNaN() && (stage.life.speedNow > 1.2f && t > row.from || t > 90f)) { from = t }
                if (row.touchAt >= 0f && t >= row.touchAt && !touched) { stage.touch(t, eye); touched = true }
                stage.step(dt, t, eye)
                if (t >= from + shot * row.every) {
                    sheet.put(renderBeing(stage.posedBatches(away = 6f), stage.skin, camera, floatArrayOf(0f, 1.1f, 0f), 44f, w, h, 0xece5d4), shot * w, r * h)
                    shot++
                }
                t += dt
            }
        }
        val out = File("build/does-preview").apply { mkdirs() }
        writePng(File(out, "strips.png"), sheet)
    }
}
