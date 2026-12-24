package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.touch.LifePlayer
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-39 proof for ONE parametric motor across twelve unprepared designs plus the no-animal-word guard.
 */
class OneMotorTest {

    private val twelveNames = listOf(
        "beetle", "centipede", "caterpillar", "snail",
        "octopus", "ostrich", "crab", "umbrella",
        "teapot", "wheel", "kite", "scrawl",
    )

    @Test
    fun allTwelveUnpreparedDesignsMoveTurnReturnWithoutJumpOrFootSlide() {
        val dt = 1f / 60f
        val headX = 5f
        val headZ = 5f
        val snapshots = StringBuilder("[\n")

        for ((di, name) in twelveNames.withIndex()) {
            val stream = javaClass.classLoader!!.getResourceAsStream("motion/$name.json")
            assertNotNull("Missing resource motion/$name.json", stream)
            val json = stream!!.bufferedReader().readText()
            val parsed = DesignParser.parse(json)
            assertTrue("Failed to parse $name: $parsed", parsed is DesignResult.Success)
            val design = (parsed as DesignResult.Success).design
            val lifePlan = design.effectiveLife()
            val motion = lifePlan.effectiveMotion(design)
            assertTrue("$name must be able to move", lifePlan.moves)

            val eyes = design.details.filterIsInstance<Eye>()
            val frontX = if (eyes.isEmpty()) 1f else if (eyes.map { it.center.x }.average() < 0) -1f else 1f
            val rig = PartRig.create(design, groundY = 0f, frontX = frontX)
            if (motion.carry != MotionCarry.ROLL) {
                assertNotNull("$name should construct a PartRig", rig)
                assertTrue("$name spine count ${rig!!.spineBoneCount} not in 5..7", rig.spineBoneCount in 5..7)
            }

            // 1. Check foot-lock (zero slide) during straight stance translation along travel direction.
            if (rig != null && rig.hasLegs) {
                val stride = motion.stride
                val duty = LifePlayer.computeDuty(motion.spring)
                val travelRad = motion.headingDeg * (PI.toFloat() / 180f)
                val tx = frontX * cos(travelRad)
                val tz = frontX * sin(travelRad)
                val stepDist = 0.015f
                val dPhase = stepDist * duty / stride
                val f0 = FloatArray(4)
                val f1 = FloatArray(4)
                var maxSlide = 0f
                for (li in 0 until rig.legCount) {
                    for (k in 0 until 60) {
                        val p0 = k / 60f
                        val p1 = (p0 + dPhase) % 1f
                        rig.footTargetAt(li, p0, motion, duty, stride, motion.lift, f0)
                        rig.footTargetAt(li, p1, motion, duty, stride, motion.lift, f1)
                        if (f0[3] > 0.5f && f1[3] > 0.5f) {
                            val w0x = f0[0]; val w0z = f0[2]
                            val w1x = stepDist * tx + f1[0]; val w1z = stepDist * tz + f1[2]
                            val slide = hypot(w1x - w0x, w1z - w0z)
                            if (slide > maxSlide) maxSlide = slide
                        }
                    }
                }
                assertTrue("$name foot slid during stance: maxSlide=$maxSlide m", maxSlide < 0.002f)
            }

            // 2. Drive the full life plan via LifePlayer: leaves home, turns, no jump, returns home.
            val player = LifePlayer(lifePlan, radius = 0.5f, obstacles = emptyList(), initialHeading = if (frontX >= 0f) 0f else PI.toFloat(), motion = motion)
            player.triggerTouch(headX, headZ)
            var maxAway = 0f
            var maxTurn = 0f
            var prevX = player.posX; var prevZ = player.posZ
            var snapPhase = 0.35f; var snapX = 0f; var snapY = 0f; var snapZ = 0f
            var snapHeading = 0f; var snapPitch = 0f; var snapRoll = 0f; var snapSpin = 0f; var snapSquash = 1f
            var snapSpring = motion.spring; var snapDuty = player.duty
            var captured = false

            for (t in 0 until 60 * 22) {
                player.advance(dt, headX, headZ)
                val step = hypot(player.posX - prevX, player.posZ - prevZ)
                assertTrue("$name jumped at frame $t: $step", step <= 0.25f)
                assertTrue("$name non-finite at frame $t", player.posX.isFinite() && player.posZ.isFinite() && player.offsetY.isFinite())
                val away = hypot(player.posX, player.posZ)
                if (away > maxAway) maxAway = away
                maxTurn = maxOf(maxTurn, abs(player.turnRateNow))
                if (!captured && t >= 75 && player.speedNow > 0.05f) {
                    captured = true
                    snapPhase = player.cyclePhase
                    snapX = player.posX; snapY = player.offsetY; snapZ = player.posZ
                    snapHeading = player.heading; snapPitch = player.pitchRad; snapRoll = player.rollRad
                    snapSpin = player.rollSpinRad; snapSquash = player.squashY
                    snapSpring = player.effSpring; snapDuty = player.duty
                }
                prevX = player.posX; prevZ = player.posZ
            }
            assertTrue("$name must move away from home (maxAway=$maxAway, touch=${lifePlan.touch}, carry=${motion.carry})", maxAway > 0.6f)
            assertTrue("$name must turn while moving (maxTurn=$maxTurn)", maxTurn > 0.05f)
            assertTrue("$name must return home (${player.posX}, ${player.posZ})", hypot(player.posX, player.posZ) < 0.35f)

            if (name == "crab") {
                assertEquals("crab heading offset must be 90 deg", 90f, motion.headingDeg, 1e-3f)
            }
            if (name == "wheel") {
                assertEquals(MotionCarry.ROLL, motion.carry)
            }

            // 3. Pose rig at the mid-movement snapshot and serialize skeleton/parts for the picture sheet.
            if (rig != null) {
                rig.poseAt(snapPhase, active = true, allowFlap = motion.carry == MotionCarry.FLOAT, blend = 1f, motion = motion, effSpring = snapSpring, duty = snapDuty, stride = motion.stride)
            }
            if (di > 0) snapshots.append(",\n")
            snapshots.append(serializeSnapshot(name, design, rig, motion, snapPhase, snapX, snapY, snapZ, snapHeading, snapPitch, snapRoll, snapSpin, snapSquash))
        }
        snapshots.append("\n]\n")
        val outFile = File("build/reports/twelve-motion-snapshots.json")
        outFile.parentFile?.mkdirs()
        outFile.writeText(snapshots.toString())
    }

    @Test
    fun noAnimalWordsInEngineCode() {
        val forbidden = Regex(
            "\\b(cat|cats|dog|dogs|horse|horses|cow|cows|tiger|lion|bear|wolf|fox|deer|rabbit|bunny|hare|frog|toad|" +
                "bird|birds|eagle|hawk|owl|duck|goose|swan|chicken|rooster|ostrich|snake|lizard|dragon|turtle|tortoise|" +
                "fish|whale|shark|dolphin|octopus|squid|crab|lobster|shrimp|insect|bug|beetle|ant|bee|wasp|spider|" +
                "tarantula|scorpion|centipede|millipede|mantis|grasshopper|moth|cricket|caterpillar|ladybug|roach|" +
                "cockroach|aphid|flea|mite|arthropod|snail|slug|worm|monkey|ape|pig|sheep|goat|mouse|rat|bat|squirrel|" +
                "elephant|giraffe|zebra|penguin|qilin)\\b",
            RegexOption.IGNORE_CASE,
        )
        val root = File("src/main/java/dev/inkweaver/app")
        val files = buildList {
            File(root, "form").listFiles { f -> f.extension == "kt" }?.let { addAll(it) }
            add(File(root, "paint/PartRig.kt"))
            File(root, "touch").listFiles { f -> f.extension == "kt" }?.let { addAll(it) }
        }.sortedBy { it.path }

        val violations = ArrayList<String>()
        for (f in files) {
            val noBlock = f.readText().replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
            noBlock.lines().forEachIndexed { idx, raw ->
                val code = raw.substringBefore("//")
                // Exclude sound names (Voice / VoiceFamily) and scenery item names (WorldKind).
                if (code.contains("Voice.") || code.contains("VoiceFamily.") ||
                    code.contains("SMALL_FISH") || code.contains("STRIPED_FISH") || code.contains("KOI") ||
                    code.contains("CRANE") || code.contains("BUTTERFLY") || code.contains("CAMEL") ||
                    code.contains("STARFISH") || code.contains("JELLYFISH") || code.contains("DRAGONFLY") ||
                    code.contains("SONGBIRD") || code.contains("enum class Voice")
                ) return@forEachIndexed
                val m = forbidden.find(code)
                if (m != null) {
                    violations += "${f.name}:${idx + 1} -> '${m.value}' in: ${code.trim()}"
                }
            }
        }
        assertTrue("Animal words found in engine code:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    private fun serializeSnapshot(
        id: String,
        design: dev.inkweaver.app.form.FormDesign,
        rig: PartRig?,
        motion: dev.inkweaver.app.form.MotionParams,
        phase: Float,
        x: Float, y: Float, z: Float,
        heading: Float, pitch: Float, roll: Float, spin: Float, squash: Float,
    ): String {
        fun arr(vals: FloatArray): String = vals.joinToString(",", "[", "]") { String.format(java.util.Locale.US, "%.4f", it) }
        val spineJson = if (rig != null) arr(rig.posedSpinePoints()) else "[]"
        val legsJson = if (rig != null) (0 until rig.legCount).joinToString(",", "[", "]") { arr(rig.posedLegPoints(it)) } else "[]"
        val chainsJson = if (rig != null) (0 until rig.motionChainCount).joinToString(",", "[", "]") { arr(rig.posedMotionChainPoints(it)) } else "[]"
        val tintHex = String.format(java.util.Locale.US, "#%06x", design.skin.tint and 0xffffff)
        val accentHex = String.format(java.util.Locale.US, "#%06x", design.skin.accent and 0xffffff)
        val balls = design.parts.filterIsInstance<dev.inkweaver.app.form.Ball>().filter { !it.cut }
            .joinToString(",", "[", "]") { b ->
                String.format(java.util.Locale.US, "[%.3f,%.3f,%.3f,%.3f,%.3f,%.3f]", b.center.x, b.center.y, b.center.z, b.radii.x, b.radii.y, b.radii.z)
            }
        val boxes = design.parts.filterIsInstance<dev.inkweaver.app.form.Box>()
            .joinToString(",", "[", "]") { b ->
                String.format(java.util.Locale.US, "[%.3f,%.3f,%.3f,%.3f,%.3f,%.3f]", b.center.x, b.center.y, b.center.z, b.half.x, b.half.y, b.half.z)
            }
        val fans = design.details.filterIsInstance<dev.inkweaver.app.form.Fan>()
            .joinToString(",", "[", "]") { f ->
                val tips = f.tips.joinToString(",", "[", "]") { t -> String.format(java.util.Locale.US, "[%.3f,%.3f,%.3f]", t.x, t.y, t.z) }
                String.format(java.util.Locale.US, "{\"o\":[%.3f,%.3f,%.3f],\"tips\":%s}", f.root.x, f.root.y, f.root.z, tips)
            }
        val lines = design.details.filterIsInstance<dev.inkweaver.app.form.Line>()
            .joinToString(",", "[", "]") { l ->
                l.points.joinToString(",", "[", "]") { pt -> String.format(java.util.Locale.US, "[%.3f,%.3f,%.3f]", pt.x, pt.y, pt.z) }
            }
        val curls = design.details.filterIsInstance<dev.inkweaver.app.form.Curl>()
            .joinToString(",", "[", "]") { c ->
                String.format(java.util.Locale.US, "[%.3f,%.3f,%.3f,%.3f]", c.center.x, c.center.y, c.center.z, c.radius)
            }
        return """{"id":"$id","name":"${design.name}","carry":"${motion.carry}","wave":${motion.wave},"axis":"${motion.waveAxis}","spring":${motion.spring},"order":"${motion.order}","headingDeg":${motion.headingDeg},"legs":${rig?.legCount ?: 0},"spineCount":${rig?.spineBoneCount ?: 0},"tint":"$tintHex","accent":"$accentHex","phase":${String.format(java.util.Locale.US, "%.3f", phase)},"pos":[${String.format(java.util.Locale.US, "%.3f,%.3f,%.3f", x, y, z)}],"yaw":${String.format(java.util.Locale.US, "%.3f", heading)},"pitch":${String.format(java.util.Locale.US, "%.3f", pitch)},"roll":${String.format(java.util.Locale.US, "%.3f", roll)},"spin":${String.format(java.util.Locale.US, "%.3f", spin)},"squash":${String.format(java.util.Locale.US, "%.3f", squash)},"spine":$spineJson,"legChains":$legsJson,"motionChains":$chainsJson,"balls":$balls,"boxes":$boxes,"fans":$fans,"lines":$lines,"curls":$curls}"""
    }
}
