package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.ActParser
import dev.inkweaver.app.form.ActRule
import dev.inkweaver.app.form.ActWhen
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeVoice
import dev.inkweaver.app.form.VoiceFamily
import dev.inkweaver.app.sound.VoiceSounds
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.choicesOf
import dev.inkweaver.app.form.choicesOfRules
import dev.inkweaver.app.touch.ActPlayer
import dev.inkweaver.app.touch.GlowFront
import dev.inkweaver.app.touch.LifeWorldFx
import dev.inkweaver.app.touch.TouchKind
import dev.inkweaver.app.touch.placeGlowFront
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-43: rules that the design invents, on things that nobody has named. */
class ActsTest {
    private val names = listOf(
        "seesaw", "weathervane", "accordion", "gramophone", "well-bucket", "nameless-horns", "nameless-cup", "nameless-spiral",
    )

    private fun design(json: String): FormDesign = (DesignParser.parse(json) as DesignResult.Success).design

    private fun stored(name: String) = javaClass.classLoader!!.getResourceAsStream("interact/$name.json")!!.bufferedReader().use { it.readText() }

    private fun run(player: ActPlayer, seconds: Float, each: () -> Unit = {}) {
        var t = 0f
        while (t < seconds) { player.advance(0.05f); each(); t += 0.05f }
    }

    @Test
    fun choosingShineKeepsAnAlreadyLitRuleOn() {
        val light = ActRule(ActWhen.NEAR, ActKind.LIGHT, amount = 0.8f, stay = true)
        val otherLight = light.copy(on = ActWhen.TOUCH, amount = 0.5f)
        val player = ActPlayer(listOf(light, otherLight))
        player.near(true)
        run(player, 1f)
        val before = player.value(0)
        assertEquals(1f, before, 0f)

        for (chosen in listOf(0, 1)) {
            player.choose(chosen)
            run(player, 3f) { assertEquals("choice $chosen dimmed the light", before, player.value(0), 0f) }
        }
    }

    @Test
    fun shineClearsPaintedMeshesByDayAndNight() {
        val random = Random(TestSeed.value)
        for (mood in listOf(Mood.NOON, Mood.NIGHT)) {
            val sky = if (mood == Mood.NOON) "sun" else "moon"
            val d = design("""
                {"kind":"creature","parts":[
                  {"k":"ball","c":[0,0.8,0.15],"s":[0.9,0.45,0.55]},
                  {"k":"ball","c":[0.7,1.1,-0.2],"s":[0.4,0.42,0.36]}],
                 "life":{"touch":[[{"do":"glow"}]]},
                 "world":{"mood":"${mood.name.lowercase()}","light":"$sky","ground":"sand","ridge":"dunes",
                   "place":[{"k":"house","x":-8,"z":-7,"s":1,"rules":[{"on":"near","do":"light","stay":true}]},
                            {"k":"pine","x":8,"z":-7,"s":1,"rules":[{"on":"near","do":"light","stay":true}]}]}}
            """.trimIndent())
            val world = PaintedWorld.of(FormEngine.build(d, TestSeed.value, PaintLimits.FORM), d.skin, TestSeed.value)
            assertEquals(mood, world.mood)
            val acts = PreparedActs.of(world, d, world.batches)
            val body = acts.subjectBatches.map { world.batches[it].positions }
            val being = CreatureLife(d, world.sculptureReach, emptyList(), TestSeed.value)
            val head = floatArrayOf(0f, 1.65f, 4f)
            being.advance(0f, head)
            being.choose(choicesOf(d, canMove = true, VoiceSounds.of(LifeVoice(VoiceFamily.NONE))).single { it.word == "Shine" }.step!!)
            being.advance(0.02f, head)
            assertEquals(LifeAction.GLOW, being.worldFx)
            val fx = LifeWorldFx()
            assertTrue(fx.trigger(being.worldFx!!, being.offsetX, being.offsetY, being.offsetZ, world.sculptureReach, 0.02f))
            fx.advance(0.02f + LifeWorldFx.SHINE_PEAK_SEC)
            assertTrue(fx.activeOf(LifeAction.GLOW)!!.strength >= 0.95f)
            fx.advance(0.1f + LifeWorldFx.SHINE_SECONDS)
            assertEquals(null, fx.activeOf(LifeAction.GLOW))
            checkGlowPlane(body, random, "$mood being")

            for (kind in listOf(WorldKind.HOUSE, WorldKind.PINE)) {
                val item = acts.items.first { it.item.kind == kind }
                val meshes = item.spans.map { world.batches[it.batch].positions.copyOfRange(it.from * 3, it.to * 3) }
                checkGlowPlane(meshes, random, "$mood $kind")
                val rules = acts.kindRules.getValue(kind)
                val shine = choicesOfRules(rules).single { it.word == "Shine" }.rule!!
                val player = ActPlayer(rules)
                player.near(true)
                run(player, 1f)
                val index = rules.indexOf(shine)
                val before = player.value(index) * shine.amount * 0.70f
                fun opacity() = LifeWorldFx.glowOpacity(player.value(index) * shine.amount * 0.70f, player.shine(index), 0.95f)
                player.choose(index)
                assertEquals(before, opacity(), 0f)
                repeat(6) {
                    player.advance(0.05f)
                    assertTrue("$mood $kind dimmed during the rise", opacity() >= before)
                }
                assertTrue("$mood $kind did not brighten within 0.3 s", opacity() >= before + 0.15f)
                run(player, 3f) { assertTrue("$mood $kind dimmed during the fade", opacity() >= before) }
                assertEquals(before, opacity(), 0f)
            }
        }
    }

    private fun checkGlowPlane(meshes: List<FloatArray>, random: Random, name: String) {
        val front = GlowFront()
        for (size in listOf(0.45f, 1f, 2.1f)) {
            val scaleX = size * (0.75f + random.nextFloat() * 0.5f)
            val scaleZ = size * (0.75f + random.nextFloat() * 0.5f)
            val sized = meshes.map { mesh ->
                FloatArray(mesh.size) { i -> mesh[i] * when (i % 3) { 0 -> scaleX; 2 -> scaleZ; else -> size } }
            }
            val bounds = ActBox.around(sized.mapNotNull { ActBox.of(it) })!!
            val viewers = listOf(0f to 1f, 1f to 0f, 0.65f to -0.75f)
            for ((dx, dz) in viewers) {
                bounds.placeGlowFront(bounds.cx + 15f * dx, bounds.cz + 15f * dz, front)
                val yaw = Math.toRadians(front.yawDeg.toDouble())
                val nx = sin(yaw).toFloat()
                val nz = cos(yaw).toFloat()
                assertTrue("$name halo faces away", nx * dx + nz * dz > 0.9f)
                var nearest = Float.POSITIVE_INFINITY
                for (vertices in sized) for (i in vertices.indices step 3) {
                    val clearance = (front.x - vertices[i]) * nx + (front.z - vertices[i + 2]) * nz
                    nearest = minOf(nearest, clearance)
                }
                assertTrue("$name at scale $size has a vertex in front of its halo ($nearest m)", nearest > 0f)
            }
            checkCloseApproaches(bounds, random, "$name at scale $size")
        }
    }

    private fun checkCloseApproaches(bounds: ActBox, random: Random, name: String) {
        val front = GlowFront()
        val previous = GlowFront()
        repeat(20) {
            val x = bounds.minX + bounds.size(0) * (0.2f + 0.6f * random.nextFloat())
            val z = bounds.minZ + bounds.size(2) * (0.2f + 0.6f * random.nextFloat())
            val yaw = (it + random.nextDouble()) * 2.0 * Math.PI / 20.0
            val dx = sin(yaw).toFloat()
            val dz = cos(yaw).toFloat()
            val exitX = (if (dx > 0f) bounds.maxX - x else bounds.minX - x) / dx
            val exitZ = (if (dz > 0f) bounds.maxZ - z else bounds.minZ - z) / dz
            val exit = minOf(exitX, exitZ)

            fun check(gap: Float) {
                val eyeX = x + (exit + gap) * dx
                val eyeZ = z + (exit + gap) * dz
                bounds.placeGlowFront(eyeX, eyeZ, front, x, z)
                val angle = Math.toRadians(front.yawDeg.toDouble())
                val nx = sin(angle).toFloat()
                val nz = cos(angle).toFloat()
                val edgeX = if (nx > 0f) bounds.maxX else bounds.minX
                val edgeZ = if (nz > 0f) bounds.maxZ else bounds.minZ
                val clearance = (front.x - edgeX) * nx + (front.z - edgeZ) * nz
                val depth = (eyeX - front.x) * dx + (eyeZ - front.z) * dz
                val eyeGap = hypot(eyeX - eyeX.coerceIn(bounds.minX, bounds.maxX), eyeZ - eyeZ.coerceIn(bounds.minZ, bounds.maxZ))
                assertTrue("$name halo crosses the footprint at $gap m", clearance >= -1e-4f)
                assertTrue("$name halo is behind the eye at $gap m", depth > 0f)
                if (eyeGap >= 0.06f) assertTrue("$name halo is too close at $gap m", depth >= 0.06f - 1e-4f)
                if (depth < 0.06f - 1e-4f) assertEquals("$name halo must lie on the surface", 0f, clearance, 1e-4f)
                if (gap == 8f && eyeGap >= 1f) assertTrue("$name distant halo turned away", dx * nx + dz * nz > 0.99f)
            }

            for (gap in listOf(0.3f, 0.6f, 1f, 2f, 4f, 8f)) check(gap)
            check(0.01f)
            for (step in 1..160) {
                previous.x = front.x
                previous.z = front.z
                previous.yawDeg = front.yawDeg
                check(0.01f + step * 0.005f)
                assertTrue("$name halo jumped on approach", hypot(front.x - previous.x, front.z - previous.z) < 0.12f)
                val turn = Math.toRadians((front.yawDeg - previous.yawDeg).toDouble())
                assertTrue("$name halo snapped around a corner at step $step", cos(turn) > 0.8)
            }
        }
    }

    @Test
    fun eightStoredAnswersMoveOrLightOnTouchAndKeepEveryRule() {
        for (name in names) {
            val json = stored(name)
            val d = design(json)
            val world = PaintedWorld.of(FormEngine.build(d, 7, PaintLimits.FORM), d.skin, 7)
            val acts = PreparedActs.of(world, d, world.batches)
            val plan = acts.subject
            assertNotNull(name, plan)
            val written = Regex("\"on\":").findAll(json.substringBefore("\"world\"")).count()
            assertEquals("$name lost a rule", written, plan!!.rules.size)

            var fired = 0
            val player = ActPlayer(plan.rules) { fired++ }
            val meshes = acts.subjectBatches.map { world.batches[it].positions }
            var moved = 0f
            var lit = 0f
            player.near(true)
            assertTrue(name, player.touch(plan.rules.first { it.on == ActWhen.TOUCH }.part))
            run(player, 4f) {
                for ((m, rest) in meshes.withIndex()) {
                    val points = rest.copyOf()
                    plan.deform(m, points, player::value)
                    for (i in points.indices) {
                        assertTrue(name, points[i].isFinite() && abs(points[i]) < 40f)
                        moved = maxOf(moved, abs(points[i] - rest[i]))
                    }
                }
                for ((i, r) in plan.rules.withIndex()) if (r.kind == ActKind.LIGHT || r.kind == ActKind.COLOR) lit = maxOf(lit, player.value(i))
            }
            assertTrue("$name shows nothing: moved $moved lit $lit fired $fired", moved > 0.05f || lit > 0.5f || fired > 1)
            player.reset()
            assertTrue(name, !player.visible && !player.busy)
        }
    }

    private fun Random.of(vararg words: String) = words[nextInt(words.size)]

    private fun randomDesign(r: Random): String {
        fun at(lo: Float, hi: Float) = "%.2f".format(java.util.Locale.ROOT, lo + r.nextFloat() * (hi - lo))
        val tags = List(1 + r.nextInt(3)) { "t$it" }
        val parts = tags.joinToString(",") { tag ->
            when (r.nextInt(3)) {
                0 -> """{"k":"limb","tag":"$tag","p":[[${at(-1.5f, 1.5f)},${at(0.2f, 2.5f)},0,${at(0.05f, 0.3f)}],[${at(-1.5f, 1.5f)},${at(0.2f, 2.5f)},0,${at(0.05f, 0.3f)}]]}"""
                1 -> """{"k":"ball","tag":"$tag","c":[${at(-1.5f, 1.5f)},${at(0.4f, 2.5f)},0],"s":[${at(0.1f, 0.7f)},${at(0.1f, 0.7f)},${at(0.1f, 0.5f)}]}"""
                else -> """{"k":"box","tag":"$tag","c":[${at(-1.5f, 1.5f)},${at(0.4f, 2.5f)},0],"s":[${at(0.05f, 0.7f)},${at(0.05f, 0.7f)},${at(0.05f, 0.5f)}],"yaw":${at(-90f, 90f)}}"""
            }
        }
        fun rule() = buildString {
            val on = r.of("touch", "touch", "again", "near", "away", "time", "after", "sometimes")
            val does = r.of("turn", "slide", "bend", "swell", "shake", "light", "color", "drops", "dust", "petals", "sparks", "call", "hop", "explode")
            append("""{"on":"$on","do":"$does","color":"#3060c0","stay":${r.nextBoolean()}""")
            if (r.nextBoolean()) append(""","at":"${tags.random(r)}"""")
            if (r.nextInt(3) == 0) append(""","part":"${tags.random(r)}"""")
            if (r.nextBoolean()) append(""","amount":${at(-2000f, 2000f)},"speed":${at(-3f, 9f)},"delay":${at(-5f, 9f)}""")
            if (r.nextInt(4) == 0) append(""","amount":"much","after":${r.nextInt(-3, 9)},"axis":"${r.of("x", "y", "z", "w")}","hinge":"${r.of("start", "top", "left", "nowhere")}"""")
            append("}")
        }
        val rules = (0 until 1 + r.nextInt(6)).joinToString(",") { rule() }
        return """{"kind":"object","parts":[$parts],"life":{"rules":[$rules]},"world":{"setting":"land","ground":"grass"}}"""
    }

    @Test
    fun hundredsOfRandomRulesOnRandomShapesAnswerATouchAndComeBack() {
        val r = Random(4343)
        repeat(400) { n ->
            val json = randomDesign(r)
            val d = design(json)
            // Points on a coarse net around the parts stand in for the surface.
            val mesh = FloatArray(12 * 12 * 3) { i ->
                val v = i / 3
                when (i % 3) { 0 -> -1.8f + (v % 12) * 0.33f; 1 -> 0.05f + (v / 12) * 0.24f; else -> 0f }
            }
            val plan = SubjectActPlan.of(d, listOf(mesh), listOf(intArrayOf(0, 1, 12)), booleanArrayOf(false)) ?: return@repeat
            val player = ActPlayer(plan.rules)
            val touches = plan.rules.filter { it.on == ActWhen.TOUCH }
            var seen = false
            fun check() {
                val points = mesh.copyOf()
                plan.deform(0, points, player::value)
                for (i in points.indices) assertTrue("$n $json", points[i].isFinite() && abs(points[i]) < 40f)
                for (i in plan.rules.indices) assertTrue("$n $json", player.value(i) in 0f..1f)
            }
            player.near(true)
            if (touches.isNotEmpty()) assertTrue("$n dead touch $json", player.touch(touches.first().part))
            run(player, 12f) { check(); seen = seen || player.visible }
            if (touches.isNotEmpty()) assertTrue("$n nothing seen $json", seen)
            // Once they are gone, whatever does not stay is back at rest; while they stay a thing may go on (IW-73).
            player.near(false)
            run(player, 60f)
            for ((i, rule) in plan.rules.withIndex()) if (!rule.stay) assertEquals("$n $json", 0f, player.value(i), 0f)
            repeat(20) { player.touch(touches.firstOrNull()?.part.orEmpty()); run(player, 0.2f) { check() } }
            player.near(false)
            run(player, 2f) { check() }
            player.reset()
            assertTrue("$n $json", !player.visible && !player.busy)
        }
    }

    @Test
    fun rulesThatMakeNoSenseAreDroppedOneByOne() {
        val raw = listOf(
            mapOf("on" to "touch", "do" to "turn", "at" to "nothing"), mapOf("on" to "never", "do" to "turn"),
            mapOf("on" to "touch", "do" to "explode"), mapOf("on" to "touch", "do" to "turn", "amount" to 0.0),
            mapOf("on" to "touch", "do" to "color"), "words", mapOf("on" to "after", "do" to "turn", "after" to 0.0),
            mapOf("on" to "touch", "do" to "turn"),
        )
        assertEquals(1, ActParser.parse(raw, emptySet()).size)
    }

    @Test
    fun aDesignWithoutRulesAnswersByItsShape() {
        val thin = design("""{"kind":"object","parts":[{"k":"limb","tag":"rod","p":[[0,0.1,0,0.05],[0,2.5,0,0.04]]}]}""")
        val mesh = floatArrayOf(0f, 0.1f, 0f, 0f, 1.2f, 0f, 0f, 2.5f, 0f)
        val plan = SubjectActPlan.of(thin, listOf(mesh), listOf(intArrayOf(0, 1, 2)), booleanArrayOf(false))!!
        assertTrue(plan.rules.any { it.kind == ActKind.BEND && it.target == "rod" })
    }

    @Test
    fun theSceneryCanBeTouchedAndCarriesItsRules() {
        val d = design(stored("nameless-spiral"))
        val world = PaintedWorld.of(FormEngine.build(d, 7, PaintLimits.FORM), d.skin, 7)
        val acts = PreparedActs.of(world, d, world.batches)
        assertEquals(2, acts.kindRules[WorldKind.HUT]?.size)
        val hut = acts.items.first { it.item.kind == WorldKind.HUT }
        for (s in hut.spans) assertTrue(s.from < s.to && s.to <= world.batches[s.batch].positions.size / 3)
        val targets = PreparedActs.targets(acts, world.setting)
        assertEquals(1, targets.count { it.kind == TouchKind.GROUND })
        assertTrue(targets.size <= 21)
    }

    /** IW-44: seen on the screen. A round heavy thing that twists about its upright looks dead. */
    @Test
    fun aHeavyThingRocksSidewaysOnItsFoot() {
        val rule = ShapeActs.forBox(ActBox(-1.5f, 0f, -1.5f, 1.5f, 2f, 1.5f)).single()
        val motion = ActMotion(rule, ActBox(-1.5f, 0f, -1.5f, 1.5f, 2f, 1.5f), 0f, 1f, 0f)
        val top = floatArrayOf(0f, 2f, 0f)
        val foot = floatArrayOf(0f, 0f, 0f)
        motion.apply(top, 0, 0.9f, 1f)
        motion.apply(foot, 0, 0.9f, 1f)
        assertTrue("the top stays at ${top[0]}", abs(top[0]) > 0.15f)
        assertEquals(0f, abs(foot[0]) + abs(foot[1]), 1e-3f)
    }

    /** IW-44: two touching parts that spin about their own pivots would pull the surface apart. */
    @Test
    fun touchingPartsThatSpinAlikeTurnAsOne() {
        val d = design(stored("weathervane"))
        val world = PaintedWorld.of(FormEngine.build(d, 7, PaintLimits.FORM), d.skin, 7)
        val acts = PreparedActs.of(world, d, world.batches)
        val plan = acts.subject!!
        val spins = plan.rules.indices.filter { ActPlayer.isSpin(plan.rules[it]) }
        assertEquals(2, spins.size)
        val moved = spins.map { i ->
            acts.subjectBatches.indices.sumOf { m ->
                val rest = world.batches[acts.subjectBatches[m]].positions
                val points = rest.copyOf()
                plan.deform(m, points, { if (it == i) 0.25f else 0f })
                points.indices.count { abs(points[it] - rest[it]) > 0.01f }
            }
        }
        assertTrue("one rule turns both parts: $moved", moved[0] > 0 && moved[1] == 0)
    }

    /** IW-44: a further subject has no skin picture, so its pattern is painted on its vertices. */
    @Test
    fun aSkinPatternIsPaintedOnTheVertices() {
        val random = Random(3)
        val positions = FloatArray(600) { random.nextFloat() * 3f - 1.5f }
        val normals = FloatArray(600) { if (it % 3 == 1) 1f else 0f }
        for (pattern in SkinPattern.entries) {
            val colors = WorldTextures.skinColors(Skin(pattern, 0x204060, 0xe0c080, 0f), positions, normals)
            assertEquals(positions.size, colors.size)
            assertTrue(colors.all { it in 0f..1f })
            val shades = (colors.indices step 3).map { colors[it] }.distinct().size
            assertTrue("$pattern $shades", if (pattern == SkinPattern.NONE) shades == 1 else shades > 1)
        }
    }
}
