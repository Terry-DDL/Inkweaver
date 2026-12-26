package dev.inkweaver.app.paint

import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.ActWhen
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.touch.ActPlayer
import dev.inkweaver.app.touch.LifePlayer
import dev.inkweaver.app.touch.ProximityState
import dev.inkweaver.app.touch.ProximityZone
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-133: general geometric NEAR answers for drawn objects (open, light, lift/steam, turn) and approach life triggers. */
class ThingsAnswerTest {

    private fun parse(json: String): FormDesign = (DesignParser.parse(json) as DesignResult.Success).design

    private fun resource(path: String): FormDesign =
        parse(javaClass.classLoader!!.getResourceAsStream(path)!!.bufferedReader().use { it.readText() })

    private fun buildPlan(d: FormDesign): Pair<PaintedWorld, SubjectActPlan> {
        val world = PaintedWorld.of(FormEngine.build(d, 7, PaintLimits.FORM), d.skin, 7)
        val acts = PreparedActs.of(world, d, world.batches)
        return world to acts.subject!!
    }

    @Test
    fun storedHouseOpensLightsAndSteamsOnNearThenRestsOnAway() {
        val d = resource("ai/answer-house.json")
        val (world, plan) = buildPlan(d)
        assertTrue("expected NEAR TURN rule for door", plan.rules.any { it.on == ActWhen.NEAR && it.kind == ActKind.TURN })
        assertTrue("expected NEAR LIGHT rules for windows/lanterns", plan.rules.count { it.on == ActWhen.NEAR && it.kind == ActKind.LIGHT } >= 2)
        assertTrue("expected NEAR MIST rule for chimney", plan.rules.any { it.on == ActWhen.NEAR && it.kind == ActKind.STEP && it.step == LifeAction.MIST })
        assertTrue("expected light shells for house", plan.shells.isNotEmpty())

        var mistFired = 0
        val player = ActPlayer(plan.rules) { if (it.step == LifeAction.MIST) mistFired++ }
        val meshes = PreparedActs.of(world, d, world.batches).subjectBatches.map { world.batches[it].positions }

        // Far: nothing moves or lights.
        player.proximity("", ProximityZone.FAR)
        repeat(40) { player.advance(0.05f) }
        assertTrue("house moved while far", !player.visible)

        // Near: door swings outward, lights stay bright, chimney emits mist.
        player.proximity("", ProximityZone.NEAR)
        var maxMoved = 0f
        var maxLight = 0f
        repeat(80) {
            player.advance(0.05f)
            for ((m, rest) in meshes.withIndex()) {
                val pts = rest.copyOf()
                plan.deform(m, pts, player::value)
                for (i in pts.indices) {
                    assertTrue(pts[i].isFinite() && abs(pts[i]) < 40f)
                    maxMoved = maxOf(maxMoved, abs(pts[i] - rest[i]))
                }
            }
            for ((i, r) in plan.rules.withIndex()) if (r.kind == ActKind.LIGHT) maxLight = maxOf(maxLight, player.value(i))
        }
        assertTrue("door barely moved: $maxMoved", maxMoved > 0.25f)
        assertTrue("lights did not reach full brightness: $maxLight", maxLight > 0.9f)
        assertTrue("chimney mist never fired", mistFired > 0)

        // Still staying near: stay rules remain open and lit.
        assertTrue("stay rules dropped while still near", player.visible)

        // Stepping away smoothly closes the door and dims the lights back to 0.
        player.proximity("", ProximityZone.FAR)
        repeat(80) { player.advance(0.05f) }
        for (i in plan.rules.indices) assertEquals("rule $i did not rest on away", 0f, player.value(i), 1e-4f)
    }

    @Test
    fun storedTeapotLiftsLidSteamsAndTrotsOnNear() {
        val d = resource("motion/teapot.json")
        val (world, plan) = buildPlan(d)
        assertTrue("expected lid SLIDE rule", plan.rules.any { it.on == ActWhen.NEAR && it.kind == ActKind.SLIDE })
        assertTrue("expected spout MIST rule", plan.rules.any { it.on == ActWhen.NEAR && it.kind == ActKind.STEP && it.step == LifeAction.MIST })

        var steam = 0
        val actPlayer = ActPlayer(plan.rules) { if (it.step == LifeAction.MIST) steam++ }
        val meshes = PreparedActs.of(world, d, world.batches).subjectBatches.map { world.batches[it].positions }
        actPlayer.proximity("", ProximityZone.NEAR)
        var maxLiftY = 0f
        repeat(60) {
            actPlayer.advance(0.05f)
            for ((m, rest) in meshes.withIndex()) {
                val pts = rest.copyOf()
                plan.deform(m, pts, actPlayer::value)
                var i = 1
                while (i < pts.size) {
                    maxLiftY = maxOf(maxLiftY, pts[i] - rest[i])
                    i += 3
                }
            }
        }
        assertTrue("lid did not lift visibly: $maxLiftY", maxLiftY > 0.14f)
        assertTrue("spout steam did not fire", steam > 0)

        // LifePlayer triggers life.touch automatically when the person walks near (no click needed).
        val life = CreatureLife(d, radius = 0.8f, obstacles = emptyList(), seed = 7L)
        var travelled = 0f
        var t = 0f
        repeat(180) {
            t += 0.05f
            val hz = (7f - ((t - 1f).coerceAtLeast(0f)) * 1.5f).coerceAtLeast(2.2f)
            life.advance(t, floatArrayOf(0f, 1.6f, hz))
            travelled = maxOf(travelled, hypot(life.offsetX, life.offsetZ))
        }
        assertTrue("teapot did not play its touch path on approach: travelled=$travelled", travelled > 0.5f)
    }

    @Test
    fun storedWheelRollsAndTurnsOnApproach() {
        val d = resource("motion/wheel.json")
        val life = CreatureLife(d, radius = 0.8f, obstacles = emptyList(), seed = 7L)
        var maxSpin = 0f
        var travelled = 0f
        var t = 0f
        repeat(180) {
            t += 0.05f
            val hz = (7f - ((t - 1f).coerceAtLeast(0f)) * 1.5f).coerceAtLeast(2.2f)
            life.advance(t, floatArrayOf(0f, 1.6f, hz))
            maxSpin = maxOf(maxSpin, abs(life.rollSpinDeg))
            travelled = maxOf(travelled, hypot(life.offsetX, life.offsetZ))
        }
        assertTrue("wheel did not roll on approach: spin=$maxSpin travelled=$travelled", maxSpin > 90f && travelled > 0.5f)
    }

    @Test
    fun unseenRandomObjectsOpenLightTurnAndPourCleanlyAcrossSeeds() {
        val rng = Random(13301)
        fun f(lo: Float, hi: Float) = "%.2f".format(java.util.Locale.ROOT, lo + rng.nextFloat() * (hi - lo))
        var sawTurn = 0
        var sawLight = 0
        var sawSlide = 0
        var sawMist = 0
        repeat(48) { seed ->
            val kind = seed % 4
            val json = when (kind) {
                // Random enclosure with a carved door opening + upper aperture + warm orb.
                0 -> {
                    val w = 0.9f + rng.nextFloat() * 0.8f
                    val h = 0.7f + rng.nextFloat() * 0.6f
                    val d = 0.7f + rng.nextFloat() * 0.5f
                    """{"kind":"object","skin":{"pattern":"planks","tint":"#d8c8a8","accent":"#8a5a30"},"parts":[
                        {"k":"box","b":0.04,"c":[0,${f(h, h)},0],"s":[${f(w, w)},${f(h, h)},${f(d, d)}],"r":0.03},
                        {"k":"cut","c":[0,0.45,${f(d, d)}],"s":[0.26,0.42,0.18]},
                        {"k":"box","b":0.02,"c":[0,0.42,${f(d - 0.1f, d - 0.08f)}],"s":[0.24,0.38,0.05],"r":0.02},
                        {"k":"cut","c":[${f(-w * 0.5f, -w * 0.5f)},${f(h * 1.25f, h * 1.25f)},${f(d, d)}],"s":[0.22,0.20,0.16]},
                        {"k":"box","b":0.02,"c":[${f(-w * 0.5f, -w * 0.5f)},${f(h * 1.25f, h * 1.25f)},${f(d - 0.08f, d - 0.06f)}],"s":[0.20,0.18,0.04],"r":0.02}
                    ],"details":[
                        {"k":"orb","c":[${f(w * 0.4f, w * 0.6f)},${f(h * 1.1f, h * 1.3f)},${f(d + 0.08f, d + 0.14f)}],"r":${f(0.09f, 0.14f)},"color":"#f4ba42"}
                    ],"world":{"setting":"land","ground":"grass"}}"""
                }
                // Random wheeled frame (multi-part with flat radial discs + spokes).
                1 -> {
                    val wr = 0.35f + rng.nextFloat() * 0.35f
                    val span = 0.7f + rng.nextFloat() * 0.5f
                    """{"kind":"object","skin":{"pattern":"none","tint":"#2e6f78","accent":"#e0b44c"},"parts":[
                        {"k":"limb","b":0.05,"p":[[${f(-span, -span)},${f(wr, wr)},0,0.06],[0,${f(wr + 0.45f, wr + 0.65f)},0,0.06],[${f(span, span)},${f(wr, wr)},0,0.06]]},
                        {"k":"ball","b":0.04,"c":[${f(-span, -span)},${f(wr, wr)},0],"s":[${f(wr, wr)},${f(wr, wr)},${f(wr * 0.2f, wr * 0.25f)}]},
                        {"k":"ball","b":0.04,"c":[${f(span, span)},${f(wr, wr)},0],"s":[${f(wr, wr)},${f(wr, wr)},${f(wr * 0.2f, wr * 0.25f)}]}
                    ],"details":[
                        {"k":"line","r":0.03,"color":"gold","p":[[${f(-span - wr * 0.8f, -span - wr * 0.8f)},${f(wr, wr)},0.12],[${f(-span + wr * 0.8f, -span + wr * 0.8f)},${f(wr, wr)},0.12]]}
                    ],"world":{"setting":"land","ground":"grass"}}"""
                }
                // Random vessel with perched top cap + upward spout.
                2 -> {
                    val rx = 0.42f + rng.nextFloat() * 0.25f
                    val ry = 0.35f + rng.nextFloat() * 0.22f
                    val cy = ry + 0.25f
                    """{"kind":"object","skin":{"pattern":"leiwen","tint":"#5e9488","accent":"#e8dec4"},"parts":[
                        {"k":"ball","b":0.12,"c":[0,${f(cy, cy)},0],"s":[${f(rx, rx)},${f(ry, ry)},${f(rx * 0.9f, rx * 0.9f)}]},
                        {"k":"limb","b":0.06,"p":[[${f(rx * 0.85f, rx * 0.95f)},${f(cy, cy)},0,0.09],[${f(rx + 0.35f, rx + 0.55f)},${f(cy + 0.25f, cy + 0.42f)},0,0.05]]}
                    ],"details":[
                        {"k":"orb","c":[0,${f(cy + ry + 0.06f, cy + ry + 0.10f)},0],"r":${f(0.08f, 0.13f)},"color":"gold"}
                    ],"world":{"setting":"land","ground":"grass"}}"""
                }
                // Random glowing lantern globe.
                else -> {
                    val r = 0.32f + rng.nextFloat() * 0.30f
                    """{"kind":"object","skin":{"pattern":"none","tint":"#e8a838","accent":"#b5382a"},"parts":[
                        {"k":"ball","b":0.08,"c":[0,${f(1.2f, 1.8f)},0],"s":[${f(r, r)},${f(r * 1.15f, r * 1.35f)},${f(r, r)}]}
                    ],"details":[
                        {"k":"orb","c":[0,${f(1.2f, 1.8f)},${f(r * 0.8f, r * 0.9f)}],"r":${f(0.12f, 0.20f)},"color":"#ffd26a"}
                    ],"world":{"setting":"land","ground":"grass"}}"""
                }
            }
            val d = parse(json)
            val world = PaintedWorld.of(FormEngine.build(d, 7L + seed, PaintLimits.FORM), d.skin, 7L + seed)
            val acts = PreparedActs.of(world, d, world.batches)
            val plan = acts.subject
            assertNotNull("seed $seed produced no plan", plan)
            val meshes = acts.subjectBatches.map { world.batches[it].positions }
            val player = ActPlayer(plan!!.rules) { if (it.step == LifeAction.MIST) sawMist++ }
            if (plan.rules.any { it.kind == ActKind.TURN && it.on == ActWhen.NEAR }) sawTurn++
            if (plan.rules.any { it.kind == ActKind.LIGHT && it.on == ActWhen.NEAR }) sawLight++
            if (plan.rules.any { it.kind == ActKind.SLIDE && it.on == ActWhen.NEAR }) sawSlide++

            val prox = ProximityState(radius = 0.8f)
            prox.update(0.05f, floatArrayOf(0f, 1.6f, 7f))
            player.proximity("", prox.zone)
            prox.update(0.05f, floatArrayOf(0f, 1.6f, 2.0f))
            player.proximity("", prox.zone)
            var answered = false
            repeat(60) {
                player.advance(0.05f)
                if (player.visible) answered = true
                for ((m, rest) in meshes.withIndex()) {
                    val pts = rest.copyOf()
                    plan.deform(m, pts, player::value)
                    for (i in pts.indices) assertTrue("non-finite vertex seed $seed", pts[i].isFinite() && abs(pts[i]) < 40f)
                }
            }
            assertTrue("seed $seed (kind $kind) did not visibly answer on NEAR", answered)
            // Leave cleanly: every rule returns to 0.
            prox.update(0.05f, floatArrayOf(0f, 1.6f, 9f))
            player.proximity("", prox.zone)
            repeat(120) { player.advance(0.05f) }
            for (i in plan.rules.indices) assertEquals("seed $seed rule $i stuck", 0f, player.value(i), 1e-4f)
        }
        assertTrue("expected turn answers: $sawTurn", sawTurn >= 20)
        assertTrue("expected light answers: $sawLight", sawLight >= 20)
        assertTrue("expected slide answers: $sawSlide", sawSlide >= 10)
        assertTrue("expected mist answers: $sawMist", sawMist >= 10)
    }
}
