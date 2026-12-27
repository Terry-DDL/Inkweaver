package dev.inkweaver.app.content

import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeCan
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import dev.inkweaver.app.form.Placement
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.look.Picture
import dev.inkweaver.app.look.writePng
import dev.inkweaver.app.touch.LifePlayer
import dev.inkweaver.app.touch.Obstacle
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.Inflater as ZipInflater
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests and 8-case before/after sheet for [StoryStrokes] and [StoryLog] (IW-208). */
class StoryStrokesTest {

    @Test
    fun drawnStrokesUnchangedAndAddedStayClearAcrossRandomSeeds() {
        val rng = Random(20261227L)
        repeat(10) { idx ->
            val seed = rng.nextLong(1, 1_000_000)
            val drawn = makeRandomDrawing(seed, shaky = idx % 2 == 0, heavy = idx % 3 == 0)
            val design = makeSyntheticDesign(seed, idx)
            val world = WorldLayout.of(design, seed)
            val log = runDesktopVisit(design, world, seed, contact = idx % 4 != 0)
            val out = StoryStrokes.of(drawn, log, world)

            assertTrue("seed $seed: expected added strokes", out.size > drawn.size)
            assertEquals("seed $seed: drawn prefix must be bit-for-bit unchanged", drawn, out.subList(0, drawn.size))

            val added = out.subList(drawn.size, out.size)
            assertTrue(
                "seed $seed: added stroke count ${added.size} outside 8..25",
                added.size in StoryStrokes.MIN_ADDED_STROKES..StoryStrokes.MAX_ADDED_STROKES,
            )
            assertNoCrossingOrTooClose("seed $seed", drawn, added, minClearance = 0.017f)
        }
    }

    @Test
    fun sameHandMatchesWobbleAndWeight() {
        val shakyDrawn = makeRandomDrawing(seed = 42L, shaky = true, heavy = true)
        val sureDrawn = makeRandomDrawing(seed = 42L, shaky = false, heavy = false)
        val design = makeSyntheticDesign(seed = 77L, variant = 0)
        val world = WorldLayout.of(design, 77L)
        val log = runDesktopVisit(design, world, 77L, contact = true)

        val shakyOut = StoryStrokes.of(shakyDrawn, log, world)
        val sureOut = StoryStrokes.of(sureDrawn, log, world)
        val shakyAdded = shakyOut.subList(shakyDrawn.size, shakyOut.size)
        val sureAdded = sureOut.subList(sureDrawn.size, sureOut.size)

        val shakyProf = StoryStrokes.measureHand(shakyAdded)
        val sureProf = StoryStrokes.measureHand(sureAdded)

        assertTrue(
            "Shaky hand added strokes should wobble more than sure hand (${shakyProf.wobbleAmp} vs ${sureProf.wobbleAmp})",
            shakyProf.wobbleAmp > sureProf.wobbleAmp * 1.45f,
        )
        assertTrue(
            "Heavy slow hand should yield slower/heavier added strokes than light fast hand (${shakyProf.meanSpeed} vs ${sureProf.meanSpeed})",
            shakyProf.meanSpeed < sureProf.meanSpeed - 0.18f,
        )
        assertTrue(
            "Heavy pressure hand should yield higher added pressure (${shakyProf.meanPressure} vs ${sureProf.meanPressure})",
            shakyProf.meanPressure > sureProf.meanPressure + 0.15f,
        )
    }

    @Test
    fun sameVisitDeterministicAndDifferentVisitsDiffer() {
        val drawn = loadResourceDrawing("rough/01.png")
        val design = loadResourceDesign("rough/01.json")
        val world = WorldLayout.of(design, 101L)

        val visitA = runDesktopVisit(design, world, seed = 11L, contact = true, walkSide = 1f)
        val visitB = runDesktopVisit(design, world, seed = 29L, contact = true, walkSide = -1f)
        val visitQuiet = runDesktopVisit(design, world, seed = 11L, contact = false, walkSide = 1f)

        val outA1 = StoryStrokes.of(drawn, visitA, world)
        val outA2 = StoryStrokes.of(drawn, visitA, world)
        val outB = StoryStrokes.of(drawn, visitB, world)
        val outQuiet = StoryStrokes.of(drawn, visitQuiet, world)

        assertEquals("Same visit must give identical strokes", outA1, outA2)
        assertNotEquals("Different visits with the same drawing must give different pictures", outA1, outB)
        assertNotEquals("Contact vs no-contact visit must differ", outA1, outQuiet)
        assertTrue("No-contact visit should report hadContact=false", !visitQuiet.hadContact)
        assertTrue("Contact visit should report hadContact=true", visitA.hadContact)
    }

    @Test
    fun travelModesAndDrawingOrderFollowRealVisit() {
        val drawn = makeRandomDrawing(seed = 88L, shaky = false, heavy = false)
        for (variant in 0 until 4) {
            val design = makeSyntheticDesign(seed = 300L + variant, variant = variant)
            val world = WorldLayout.of(design, 300L + variant)
            val log = runDesktopVisit(design, world, seed = 300L + variant, contact = true)
            val expectedMode = when (variant) {
                0 -> TravelMode.GROUND
                1 -> TravelMode.AIR
                2 -> TravelMode.WATER
                else -> TravelMode.ROLL
            }
            assertEquals("variant $variant travel mode", expectedMode, log.travelMode)
            val out = StoryStrokes.of(drawn, log, world)
            val added = out.subList(drawn.size, out.size)
            assertTrue("variant $variant added count in 8..25", added.size in StoryStrokes.MIN_ADDED_STROKES..StoryStrokes.MAX_ADDED_STROKES)
            for (i in 1 until added.size) {
                assertTrue("variant $variant added stroke ids must follow drawing order", added[i].id > added[i - 1].id)
            }
        }
    }

    @Test
    fun angularHandProducesCrisperAddedStrokesThanSmoothHand() {
        val angularDrawn = makeAngularDrawing(seed = 55L)
        val smoothDrawn = makeRandomDrawing(seed = 55L, shaky = false, heavy = false)
        val angHand = StoryStrokes.measureHand(angularDrawn)
        val smoothHand = StoryStrokes.measureHand(smoothDrawn)
        assertTrue(
            "Angular drawing should measure higher angularity (${angHand.angularity} vs ${smoothHand.angularity})",
            angHand.angularity > smoothHand.angularity + 0.15f,
        )
        val design = makeSyntheticDesign(seed = 55L, variant = 0)
        val world = WorldLayout.of(design, 55L)
        val log = runDesktopVisit(design, world, seed = 55L, contact = true)
        val angAdded = StoryStrokes.of(angularDrawn, log, world).drop(angularDrawn.size)
        val smoothAdded = StoryStrokes.of(smoothDrawn, log, world).drop(smoothDrawn.size)
        assertTrue("Angular added strokes stay in budget", angAdded.size in StoryStrokes.MIN_ADDED_STROKES..StoryStrokes.MAX_ADDED_STROKES)
        assertTrue("Smooth added strokes stay in budget", smoothAdded.size in StoryStrokes.MIN_ADDED_STROKES..StoryStrokes.MAX_ADDED_STROKES)
        assertNoCrossingOrTooClose("angular", angularDrawn, angAdded, minClearance = 0.017f)
    }

    private fun makeAngularDrawing(seed: Long): List<InkStroke> {
        val rng = Random(seed)
        val verts = listOf(
            PaperPoint(-0.18f, -0.06f),
            PaperPoint(-0.08f, 0.12f),
            PaperPoint(0.0f, -0.04f),
            PaperPoint(0.10f, 0.14f),
            PaperPoint(0.18f, -0.08f),
            PaperPoint(-0.02f, -0.10f),
        )
        val pts = ArrayList<PaperPoint>()
        for (i in 0 until verts.size - 1) {
            val a = verts[i]; val b = verts[i + 1]
            for (k in 0 until 6) {
                val f = k / 6f
                pts += PaperPoint(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f)
            }
        }
        pts += verts.last()
        return listOf(
            InkStroke(
                id = 1L,
                points = pts,
                speeds = List(pts.size) { 0.30f + (rng.nextFloat() - 0.5f) * 0.04f },
                pressures = List(pts.size) { 0.78f + (rng.nextFloat() - 0.5f) * 0.04f },
            ),
        )
    }

    @Test
    fun personPoseMultipleNearAndRecognisableWorldParts() {
        val drawn = loadResourceDrawing("rough/01.png")
        val design = loadResourceDesign("rough/01.json")
        val world = WorldLayout.of(design, 501L)

        val briefTouch = runDesktopVisit(design, world, seed = 501L, contact = true, walkSide = 1f, totalSec = 14f, touchTimes = floatArrayOf(9.5f))
        val longSit = runDesktopVisit(design, world, seed = 502L, contact = true, walkSide = -1f, totalSec = 36f, touchTimes = floatArrayOf())
        val multiNear = runDesktopVisit(design, world, seed = 503L, contact = true, walkSide = 1f, totalSec = 30f, multiApproach = 3, touchTimes = floatArrayOf(27f))
        val quiet = runDesktopVisit(design, world, seed = 504L, contact = false, walkSide = 1f)

        assertTrue("Brief touch must stay short (stayedLong=false, near=${briefTouch.nearDurationSec})", !briefTouch.stayedLong)
        assertTrue("Long stay visit must record stayedLong=true (near=${longSit.nearDurationSec})", longSit.stayedLong)
        assertTrue("Multi-approach visit must record nearCount >= 2 (got ${multiNear.nearCount})", multiNear.nearCount >= 2)
        assertTrue("Quiet visit must record hadContact=false", !quiet.hadContact)

        val outTouch = StoryStrokes.of(drawn, briefTouch, world)
        val outLong = StoryStrokes.of(drawn, longSit, world)
        val outMulti = StoryStrokes.of(drawn, multiNear, world)
        val outQuiet = StoryStrokes.of(drawn, quiet, world)

        assertNotEquals("Brief touch vs long stay must produce distinct drawings", outTouch, outLong)
        assertNotEquals("Brief touch vs multi-near must produce distinct drawings", outTouch, outMulti)
        assertNotEquals("Long stay vs quiet must produce distinct drawings", outLong, outQuiet)

        for ((tag, out) in listOf("touch" to outTouch, "long" to outLong, "multi" to outMulti, "quiet" to outQuiet)) {
            val added = out.drop(drawn.size)
            assertTrue("$tag: added=${added.size} must be in 8..25", added.size in StoryStrokes.MIN_ADDED_STROKES..StoryStrokes.MAX_ADDED_STROKES)
            assertNoCrossingOrTooClose(tag, drawn, added, minClearance = 0.017f)
        }

        // Unrecognisable world items only (e.g. JAR, WOODPILE) must still produce clean strokes without odd blobs.
        val unrecognisableWorld = WorldLayout.of(
            FormDesign(
                kind = DesignKind.CREATURE,
                name = "Unrecognisable World",
                story = "",
                viewDistance = 7f,
                skin = Skin(SkinPattern.NONE, 0x3a6a5e, 0xd4a84e, 0.1f),
                parts = emptyList(),
                details = emptyList(),
                world = WorldPlan(
                    mood = Mood.NOON,
                    ground = Ground.GRASS,
                    ridge = Ridge.HILLS,
                    light = SkyLight.SUN,
                    scatter = emptyList(),
                    place = listOf(Placement(WorldKind.JAR, -8f, -8f, 1f), Placement(WorldKind.WOODPILE, 9f, -9f, 1f)),
                    setting = Setting.LAND,
                ),
                life = LifePlan(),
                declaredLegs = 4,
            ),
            seed = 919L,
        )
        val outUnrec = StoryStrokes.of(drawn, briefTouch, unrecognisableWorld)
        val unrecAdded = outUnrec.drop(drawn.size)
        assertTrue("Unrecognisable-only world must stay in budget (${unrecAdded.size})", unrecAdded.size in StoryStrokes.MIN_ADDED_STROKES..StoryStrokes.MAX_ADDED_STROKES)
        assertNoCrossingOrTooClose("unrecognisable", drawn, unrecAdded, minClearance = 0.017f)
    }

    @Test
    fun eightCasesSheetRenderedWithSameBrush() {
        val answersDir = System.getenv("STORY_ANSWERS_DIR")?.let { File(it) }?.takeIf { it.isDirectory }
        val cases = ArrayList<SheetCase>(10)

        fun loadExternalOrFallback(
            stem: String,
            fallbackResource: String,
            label: String,
            seed: Long,
            contact: Boolean,
            side: Float,
            totalSec: Float = 24f,
            multiApproach: Int = 1,
            touchTimes: FloatArray = floatArrayOf(8.5f, 15.5f),
        ): SheetCase {
            val png = answersDir?.let { File(it, "$stem.png") }?.takeIf { it.isFile }
            val json = answersDir?.let { File(it, "$stem.json") }?.takeIf { it.isFile }
            val (drawn, design) = if (png != null && json != null) {
                tracePngBytesToStrokes(png.readBytes()) to parseDesign(json.readText())
            } else {
                loadResourceDrawing("$fallbackResource.png") to loadResourceDesign("$fallbackResource.json")
            }
            val world = WorldLayout.of(design, seed)
            val log = runDesktopVisit(
                design = design,
                world = world,
                seed = seed,
                contact = contact,
                walkSide = side,
                totalSec = totalSec,
                multiApproach = multiApproach,
                touchTimes = touchTimes,
            )
            return SheetCase(label, drawn, design, world, log, describeStorySentence(log, world))
        }

        // Same 8 cases as IW-208:
        cases += loadExternalOrFallback("20261226-234431", "rough/12", "20261226-234431 CLOUD SERPENT", seed = 2344L, contact = true, side = 1f, totalSec = 14f, touchTimes = floatArrayOf(9.5f))
        cases += loadExternalOrFallback("20261226-234813", "rough/08", "20261226-234813 THREE PEAKS", seed = 2348L, contact = true, side = -1f, totalSec = 36f, touchTimes = floatArrayOf())
        cases += loadExternalOrFallback("20261226-235154", "rough/14", "20261226-235154 THUNDER CREST", seed = 2351L, contact = true, side = 1f, totalSec = 14f, touchTimes = floatArrayOf(9.5f))
        cases += loadExternalOrFallback("20261226-114928", "rough/03", "20261226-114928 RIVER SERPENT", seed = 1149L, contact = true, side = -1f, totalSec = 14f, touchTimes = floatArrayOf(9.5f))

        val rough01Drawn = loadResourceDrawing("rough/01.png")
        val rough01Design = loadResourceDesign("rough/01.json")
        val rough01World = WorldLayout.of(rough01Design, 501L)
        run {
            val log = runDesktopVisit(rough01Design, rough01World, seed = 501L, contact = true, walkSide = 1f, totalSec = 14f, touchTimes = floatArrayOf(9.5f))
            cases += SheetCase("ROUGH 01 CAT CAME AND TOUCHED", rough01Drawn, rough01Design, rough01World, log, describeStorySentence(log, rough01World))
        }

        val rough05Drawn = loadResourceDrawing("rough/05.png")
        val rough05Design = loadResourceDesign("rough/05.json")
        val rough05World = WorldLayout.of(rough05Design, 505L)
        run {
            val log = runDesktopVisit(rough05Design, rough05World, seed = 505L, contact = true, walkSide = -1f, totalSec = 14f, touchTimes = floatArrayOf(9.5f))
            cases += SheetCase("ROUGH 05 DESERT LIZARD RAN", rough05Drawn, rough05Design, rough05World, log, describeStorySentence(log, rough05World))
        }

        val rough212Drawn = loadResourceDrawing("rough2/12.png")
        val rough212Design = loadResourceDesign("rough2/12.json")
        val rough212World = WorldLayout.of(rough212Design, 212L)
        run {
            val log = runDesktopVisit(rough212Design, rough212World, seed = 212L, contact = true, walkSide = 1f, totalSec = 14f, touchTimes = floatArrayOf(9.5f))
            cases += SheetCase("ROUGH2 12 BICYCLE BY BRIDGE", rough212Drawn, rough212Design, rough212World, log, describeStorySentence(log, rough212World))
        }

        run {
            val log = runDesktopVisit(rough01Design, rough01World, seed = 909L, contact = false, walkSide = -1f, totalSec = 18f, touchTimes = floatArrayOf())
            cases += SheetCase("ROUGH 01 CAT NO CONTACT", rough01Drawn, rough01Design, rough01World, log, describeStorySentence(log, rough01World))
        }

        // Plus two visits of the same cat (rough/01) with different stories:
        run {
            val log = runDesktopVisit(rough01Design, rough01World, seed = 611L, contact = true, walkSide = -1f, totalSec = 36f, touchTimes = floatArrayOf(12f, 24f))
            cases += SheetCase("ROUGH 01 CAT STAYED LONG LEFT", rough01Drawn, rough01Design, rough01World, log, describeStorySentence(log, rough01World))
        }
        run {
            val log = runDesktopVisit(rough01Design, rough01World, seed = 733L, contact = true, walkSide = 1f, totalSec = 28f, multiApproach = 3, touchTimes = floatArrayOf(24f))
            cases += SheetCase("ROUGH 01 CAT CAME NEAR 3 TIMES", rough01Drawn, rough01Design, rough01World, log, describeStorySentence(log, rough01World))
        }

        val results = cases.map { c ->
            val out = StoryStrokes.of(c.drawn, c.log, c.world)
            assertEquals("${c.label}: drawn strokes must be unchanged", c.drawn, out.subList(0, c.drawn.size))
            val added = out.subList(c.drawn.size, out.size)
            assertTrue(
                "${c.label}: added=${added.size} must be in 8..25",
                added.size in StoryStrokes.MIN_ADDED_STROKES..StoryStrokes.MAX_ADDED_STROKES,
            )
            assertNoCrossingOrTooClose(c.label, c.drawn, added, minClearance = 0.017f)
            c to out
        }

        assertNotEquals("Cat visit 5 and quiet visit 8 must differ", results[4].second, results[7].second)
        assertNotEquals("Cat visit 5 and stayed-long visit 9 must differ", results[4].second, results[8].second)
        assertNotEquals("Cat visit 5 and 3-near visit 10 must differ", results[4].second, results[9].second)
        assertNotEquals("Cat visit 9 and 3-near visit 10 must differ", results[8].second, results[9].second)

        val outFile = System.getenv("STORY_OUT")?.let { File(it) } ?: File("build/story-preview/story-2.png")
        outFile.parentFile?.mkdirs()
        renderSheetPng(results, outFile)
        assertTrue("Sheet PNG must be written and non-empty", outFile.isFile && outFile.length() > 10_000L)
    }

    private fun describeStorySentence(log: StoryLog, world: WorldLayout): String {
        val place = when {
            world.setting == Setting.UNDERWATER -> "UNDER WATER"
            world.ground == Ground.CLOUD || world.setting == Setting.AIR -> "AMONG CLOUDS AND PEAKS"
            world.ground == Ground.SAND || world.ridge == Ridge.DUNES -> "OVER THE DUNES"
            world.ground == Ground.WATER -> "BY THE WATER"
            else -> "IN THE HILLS"
        }
        val side = if (log.hasNearestEncounter && log.nearestPersonX < log.nearestBeingX) "LEFT" else "RIGHT"
        val stayedStill = log.pathLength < 0.25f && log.shows.isEmpty()
        val motion = when {
            StoryShow.FLEW in log.shows || log.travelMode == TravelMode.AIR -> "IT FLEW"
            StoryShow.DIVED in log.shows || log.travelMode == TravelMode.WATER -> "IT DIVED AND SWAM"
            log.travelMode == TravelMode.ROLL -> "IT ROLLED"
            StoryShow.RAN in log.shows -> "IT RAN"
            stayedStill -> "IT STOOD STILL"
            else -> "IT WALKED"
        }
        if (!log.hadContact) {
            return "$motion ALONE $place WITH NO ONE NEAR."
        }
        if (stayedStill) {
            val act = when {
                log.stayedLong && log.touches.isNotEmpty() -> "SAT LONG AND TOUCHED IT"
                log.stayedLong -> "SAT LONG WAVING TO IT"
                log.touches.isNotEmpty() -> "REACHED OUT TO TOUCH IT"
                else -> "STOOD NEAR IT"
            }
            return "I CAME TO ITS $side $place AND $act."
        }
        val nearText = if (log.nearCount >= 2) " CAME NEAR ${log.nearCount} TIMES TO MY $side" else " TO ME ON THE $side"
        val endText = when {
            log.stayedLong && log.touches.isNotEmpty() -> " AND WE SAT LONG AS I STROKED IT."
            log.stayedLong -> " AND I SAT LONG WAVING TO IT."
            log.touches.isNotEmpty() -> " AND I REACHED OUT TO STROKE IT."
            else -> " AND STOOD NEAR ME."
        }
        return "$motion $place,$nearText$endText".replace("  ", " ")
    }

    // -------------------------------------------------------------------------
    // Desktop LifePlayer Visit Runner
    // -------------------------------------------------------------------------

    private fun runDesktopVisit(
        design: FormDesign,
        world: WorldLayout,
        seed: Long,
        contact: Boolean,
        walkSide: Float = 1f,
        totalSec: Float = if (contact) 24f else 18f,
        multiApproach: Int = 1,
        touchTimes: FloatArray = if (contact) floatArrayOf(8.5f, 15.5f) else floatArrayOf(),
    ): StoryLog {
        val life = design.life ?: LifePlan()
        val alive = design.kind != DesignKind.LANDSCAPE && design.kind != DesignKind.OBJECT
        val obstacles = world.items.map { Obstacle(it.x, it.z, it.core, it.kind) }
        val player = LifePlayer(
            plan = life,
            radius = 0.65f,
            obstacles = obstacles,
            initialHeading = 0f,
            motion = life.effectiveMotion(),
            alive = alive,
            seed = seed,
            can = life.can,
            wet = world.setting == Setting.UNDERWATER || world.ground == Ground.WATER,
            meadow = world.ground == Ground.GRASS,
            answerOnNear = !alive && life.touch.isNotEmpty(),
            legs = design.declaredLegs ?: 0,
        )
        player.firstSight()

        val recorder = StoryLog.Recorder(
            underwater = world.setting == Setting.UNDERWATER,
            carry = life.effectiveMotion().carry,
        )
        val dt = 1f / 30f
        var t = 0f
        val touched = BooleanArray(touchTimes.size)
        while (t < totalSec) {
            val (headX, headZ) = when {
                !contact -> (walkSide * 18f) to 18f
                multiApproach >= 2 -> {
                    // Person steps close and backs away repeatedly so nearCount genuinely records each approach.
                    val cycleLen = totalSec / multiApproach
                    val phase = (t % cycleLen) / cycleLen
                    val nearNow = phase in 0.28f..0.68f
                    val dist = if (nearNow) 1.6f else 9.5f
                    (player.posX + walkSide * dist * 0.85f) to (player.posZ + dist * 0.52f)
                }
                else -> {
                    val progress = ((t - 3.0f) / 4.5f).coerceIn(0f, 1f)
                    val hx = player.posX + walkSide * (5.6f - 4.0f * progress + 0.35f * sin(t * 0.30f))
                    val hz = player.posZ + (6.2f - 4.7f * progress + 0.35f * cos(t * 0.35f))
                    hx to hz
                }
            }
            if (contact) {
                for (i in touchTimes.indices) {
                    if (!touched[i] && t >= touchTimes[i]) {
                        player.triggerTouch(headX, headZ)
                        recorder.recordTouch(player, headX, headZ)
                        touched[i] = true
                    }
                }
            }
            player.advance(dt, headX, headZ)
            recorder.sample(player, headX, headZ, dt)
            t += dt
        }
        return recorder.build()
    }

    // -------------------------------------------------------------------------
    // Pure-JVM PNG Decoder & InkStroke Tracer
    // -------------------------------------------------------------------------

    private fun loadResourceDrawing(relPath: String): List<InkStroke> {
        val stream = requireNotNull(javaClass.classLoader?.getResourceAsStream(relPath)) { "Missing resource $relPath" }
        val bytes = stream.use { it.readBytes() }
        return tracePngBytesToStrokes(bytes)
    }

    private fun loadResourceDesign(relPath: String): FormDesign {
        val stream = requireNotNull(javaClass.classLoader?.getResourceAsStream(relPath)) { "Missing resource $relPath" }
        return parseDesign(stream.bufferedReader().use { it.readText() })
    }

    private fun parseDesign(json: String): FormDesign {
        val res = DesignParser.parse(json)
        require(res is DesignResult.Success) { "Failed to parse design: $res" }
        return res.design
    }

    private fun decodePngBytes(bytes: ByteArray): Triple<Int, Int, IntArray> {
        val buf = ByteBuffer.wrap(bytes)
        buf.position(8)
        var w = 0
        var h = 0
        var colorType = 0
        val idat = ByteArrayOutputStream()
        while (buf.remaining() >= 12) {
            val len = buf.int
            val type = String(bytes, buf.position(), 4, Charsets.US_ASCII)
            buf.position(buf.position() + 4)
            when (type) {
                "IHDR" -> {
                    w = buf.int
                    h = buf.int
                    buf.get()
                    colorType = buf.get().toInt() and 0xFF
                    buf.position(buf.position() + len - 10)
                }
                "IDAT" -> {
                    idat.write(bytes, buf.position(), len)
                    buf.position(buf.position() + len)
                }
                else -> buf.position(buf.position() + len)
            }
            buf.int
            if (type == "IEND") break
        }
        val bpp = when (colorType) { 0 -> 1; 2 -> 3; 4 -> 2; 6 -> 4; else -> error("Unsupported PNG colorType=$colorType") }
        val stride = w * bpp
        val raw = ByteArray(h * (1 + stride))
        val inf = ZipInflater()
        inf.setInput(idat.toByteArray())
        var off = 0
        while (!inf.finished() && off < raw.size) {
            val n = inf.inflate(raw, off, raw.size - off)
            if (n <= 0) break
            off += n
        }
        inf.end()
        val prev = ByteArray(stride)
        val cur = ByteArray(stride)
        val argb = IntArray(w * h)
        fun paeth(a: Int, b: Int, c: Int): Int {
            val p = a + b - c
            val pa = abs(p - a); val pb = abs(p - b); val pc = abs(p - c)
            return when { pa <= pb && pa <= pc -> a; pb <= pc -> b; else -> c }
        }
        for (y in 0 until h) {
            val rowOff = y * (1 + stride)
            val filter = raw[rowOff].toInt() and 0xFF
            for (i in 0 until stride) {
                val x = raw[rowOff + 1 + i].toInt() and 0xFF
                val a = if (i >= bpp) cur[i - bpp].toInt() and 0xFF else 0
                val b = prev[i].toInt() and 0xFF
                val c = if (i >= bpp) prev[i - bpp].toInt() and 0xFF else 0
                cur[i] = when (filter) {
                    0 -> x
                    1 -> x + a
                    2 -> x + b
                    3 -> x + ((a + b) ushr 1)
                    4 -> x + paeth(a, b, c)
                    else -> x
                }.toByte()
            }
            for (x in 0 until w) {
                val p = x * bpp
                argb[y * w + x] = when (colorType) {
                    0 -> { val v = cur[p].toInt() and 0xFF; (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
                    2 -> (0xFF shl 24) or ((cur[p].toInt() and 0xFF) shl 16) or ((cur[p + 1].toInt() and 0xFF) shl 8) or (cur[p + 2].toInt() and 0xFF)
                    4 -> { val v = cur[p].toInt() and 0xFF; val a = cur[p + 1].toInt() and 0xFF; (a shl 24) or (v shl 16) or (v shl 8) or v }
                    else -> ((cur[p + 3].toInt() and 0xFF) shl 24) or ((cur[p].toInt() and 0xFF) shl 16) or ((cur[p + 1].toInt() and 0xFF) shl 8) or (cur[p + 2].toInt() and 0xFF)
                }
            }
            System.arraycopy(cur, 0, prev, 0, stride)
        }
        return Triple(w, h, argb)
    }

    private fun tracePngBytesToStrokes(bytes: ByteArray): List<InkStroke> {
        val (imgW, imgH, pixels) = decodePngBytes(bytes)
        val maxSide = 220
        val scale = max(1f, max(imgW, imgH).toFloat() / maxSide)
        val gw = max(8, ceil(imgW / scale).toInt())
        val gh = max(8, ceil(imgH / scale).toInt())

        val minLum = FloatArray(gw * gh) { 255f }
        for (py in 0 until imgH) {
            val gy = min(gh - 1, (py / scale).toInt())
            for (px in 0 until imgW) {
                val gx = min(gw - 1, (px / scale).toInt())
                val argb = pixels[py * imgW + px]
                val a = (argb ushr 24) and 0xFF
                val r = ((argb shr 16) and 0xFF) * a / 255f + 255f * (255 - a) / 255f
                val g = ((argb shr 8) and 0xFF) * a / 255f + 255f * (255 - a) / 255f
                val b = (argb and 0xFF) * a / 255f + 255f * (255 - a) / 255f
                val lum = 0.299f * r + 0.587f * g + 0.114f * b
                val cell = gy * gw + gx
                if (lum < minLum[cell]) minLum[cell] = lum
            }
        }
        var mask = BooleanArray(gw * gh) { minLum[it] < 195f }
        if (mask.count { it } < 16) mask = BooleanArray(gw * gh) { minLum[it] < 232f }

        // Chamfer distance transform for true local stroke half-width.
        val halfWidth = FloatArray(gw * gh) { if (mask[it]) 99f else 0f }
        for (y in 1 until gh - 1) for (x in 1 until gw - 1) {
            val c = y * gw + x
            if (!mask[c]) continue
            halfWidth[c] = minOf(
                halfWidth[c],
                halfWidth[c - 1] + 1f,
                halfWidth[c - gw] + 1f,
                halfWidth[c - gw - 1] + 1.414f,
                halfWidth[c - gw + 1] + 1.414f,
            )
        }
        for (y in gh - 2 downTo 1) for (x in gw - 2 downTo 1) {
            val c = y * gw + x
            if (!mask[c]) continue
            halfWidth[c] = minOf(
                halfWidth[c],
                halfWidth[c + 1] + 1f,
                halfWidth[c + gw] + 1f,
                halfWidth[c + gw + 1] + 1.414f,
                halfWidth[c + gw - 1] + 1.414f,
            )
        }

        // Zhang-Suen thinning.
        val skel = mask.copyOf()
        val drop = BooleanArray(gw * gh)
        for (iter in 0 until 28) {
            var changed = false
            for (step in 0..1) {
                drop.fill(false)
                for (y in 1 until gh - 1) for (x in 1 until gw - 1) {
                    val c = y * gw + x
                    if (!skel[c]) continue
                    val p2 = if (skel[(y - 1) * gw + x]) 1 else 0
                    val p3 = if (skel[(y - 1) * gw + x + 1]) 1 else 0
                    val p4 = if (skel[y * gw + x + 1]) 1 else 0
                    val p5 = if (skel[(y + 1) * gw + x + 1]) 1 else 0
                    val p6 = if (skel[(y + 1) * gw + x]) 1 else 0
                    val p7 = if (skel[(y + 1) * gw + x - 1]) 1 else 0
                    val p8 = if (skel[y * gw + x - 1]) 1 else 0
                    val p9 = if (skel[(y - 1) * gw + x - 1]) 1 else 0
                    val b = p2 + p3 + p4 + p5 + p6 + p7 + p8 + p9
                    if (b !in 2..6) continue
                    val a = (if (p2 == 0 && p3 == 1) 1 else 0) + (if (p3 == 0 && p4 == 1) 1 else 0) +
                        (if (p4 == 0 && p5 == 1) 1 else 0) + (if (p5 == 0 && p6 == 1) 1 else 0) +
                        (if (p6 == 0 && p7 == 1) 1 else 0) + (if (p7 == 0 && p8 == 1) 1 else 0) +
                        (if (p8 == 0 && p9 == 1) 1 else 0) + (if (p9 == 0 && p2 == 1) 1 else 0)
                    if (a != 1) continue
                    val cond = if (step == 0) (p2 * p4 * p6 == 0 && p4 * p6 * p8 == 0) else (p2 * p4 * p8 == 0 && p2 * p6 * p8 == 0)
                    if (cond) drop[c] = true
                }
                for (k in skel.indices) if (drop[k]) { skel[k] = false; changed = true }
            }
            if (!changed) break
        }

        // Prune tiny 1-3 cell skeleton spurs (Zhang-Suen noise on thick lines) so traced strokes stay clean and unfragmented.
        val dxs = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)
        val dys = intArrayOf(-1, -1, 0, 1, 1, 1, 0, -1)
        repeat(4) {
            val degTmp = IntArray(gw * gh)
            for (y in 1 until gh - 1) for (x in 1 until gw - 1) {
                val c = y * gw + x
                if (!skel[c]) continue
                var n = 0
                for (k in 0 until 8) if (skel[(y + dys[k]) * gw + (x + dxs[k])]) n++
                degTmp[c] = n
            }
            val prune = ArrayList<Int>()
            for (y in 1 until gh - 1) for (x in 1 until gw - 1) {
                val c = y * gw + x
                if (!skel[c] || degTmp[c] != 1) continue
                // Check if this endpoint reaches a branch (deg >= 3) within 2 steps.
                var cur = c; var prev = -1; var hitBranch = false
                for (step in 0 until 2) {
                    var next = -1
                    val cx = cur % gw; val cy = cur / gw
                    for (k in 0 until 8) {
                        val nb = (cy + dys[k]) * gw + (cx + dxs[k])
                        if (skel[nb] && nb != prev) { next = nb; break }
                    }
                    if (next < 0) break
                    if (degTmp[next] >= 3) { hitBranch = true; break }
                    prev = cur; cur = next
                }
                if (hitBranch) prune += c
            }
            for (c in prune) skel[c] = false
        }

        val deg = IntArray(gw * gh)
        for (y in 1 until gh - 1) for (x in 1 until gw - 1) {
            val c = y * gw + x
            if (!skel[c]) continue
            var n = 0
            for (k in 0 until 8) if (skel[(y + dys[k]) * gw + (x + dxs[k])]) n++
            deg[c] = n
        }

        val visitedEdge = HashSet<Long>()
        fun edgeKey(a: Int, b: Int) = if (a < b) (a.toLong() shl 32) or b.toLong() else (b.toLong() shl 32) or a.toLong()
        val rawPaths = ArrayList<IntArray>()

        fun walk(start: Int, firstNext: Int) {
            val pts = ArrayList<Int>(48)
            pts += start; pts += firstNext
            var prev = start; var cur = firstNext
            visitedEdge += edgeKey(prev, cur)
            while (true) {
                if (cur == start && pts.size > 2) break
                val cx = cur % gw; val cy = cur / gw
                val pdx = cx - (prev % gw); val pdy = cy - (prev / gw)
                var best = -1; var bestDot = -2f
                for (k in 0 until 8) {
                    val nx = cx + dxs[k]; val ny = cy + dys[k]
                    if (nx !in 1 until gw - 1 || ny !in 1 until gh - 1) continue
                    val nb = ny * gw + nx
                    if (!skel[nb] || edgeKey(cur, nb) in visitedEdge) continue
                    val dot = (dxs[k] * pdx + dys[k] * pdy) /
                        (hypot(dxs[k].toFloat(), dys[k].toFloat()) * hypot(pdx.toFloat(), pdy.toFloat()).coerceAtLeast(1f))
                    if (dot > bestDot) { bestDot = dot; best = nb }
                }
                if (best < 0) break
                visitedEdge += edgeKey(cur, best)
                pts += best; prev = cur; cur = best
                if (deg[cur] != 2 && cur != start && pts.size > 4 && bestDot < 0.20f) break
            }
            rawPaths += pts.toIntArray()
        }

        for (pass in 0..2) {
            for (y in 1 until gh - 1) for (x in 1 until gw - 1) {
                val c = y * gw + x
                if (!skel[c]) continue
                val ok = when (pass) { 0 -> deg[c] == 1; 1 -> deg[c] >= 3; else -> deg[c] == 2 }
                if (!ok) continue
                for (k in 0 until 8) {
                    val nb = (y + dys[k]) * gw + (x + dxs[k])
                    if (skel[nb] && edgeKey(c, nb) !in visitedEdge) walk(c, nb)
                }
            }
        }

        val dotCells = ArrayList<Int>()
        for (y in 1 until gh - 1) for (x in 1 until gw - 1) {
            val c = y * gw + x
            if (skel[c] && deg[c] == 0) dotCells += c
        }

        val fitScale = min(0.70f / gw, 0.38f / gh)
        fun cellToPaper(cell: Int): PaperPoint {
            val gx = cell % gw + 0.5f
            val gy = cell / gw + 0.5f
            return PaperPoint(
                x = ((gx - gw * 0.5f) * fitScale).coerceIn(-0.44f, 0.44f),
                y = ((gh * 0.5f - gy) * fitScale).coerceIn(-0.22f, 0.22f),
            )
        }

        fun strokeWeightAt(cell: Int): Pair<Float, Float> {
            val hwMeters = (halfWidth[cell].coerceIn(0.6f, 6.0f)) * fitScale
            val norm = ((hwMeters - 0.0025f) / 0.0075f).coerceIn(0f, 1f)
            val speed = (0.76f - 0.58f * norm).coerceIn(0.10f, 0.82f)
            val press = (0.36f + 0.54f * norm).coerceIn(0.32f, 0.94f)
            return speed to press
        }

        fun rdpLight(path: IntArray): IntArray {
            if (path.size <= 3) return path
            val keep = BooleanArray(path.size)
            keep[0] = true; keep[path.lastIndex] = true
            val stack = ArrayDeque<Pair<Int, Int>>()
            if (path.first() == path.last() && path.size > 4) {
                val mid = path.size / 2; keep[mid] = true
                stack.add(0 to mid); stack.add(mid to path.lastIndex)
            } else {
                stack.add(0 to path.lastIndex)
            }
            while (stack.isNotEmpty()) {
                val (a, b) = stack.removeLast()
                val ax = (path[a] % gw).toFloat(); val ay = (path[a] / gw).toFloat()
                val bx = (path[b] % gw).toFloat(); val by = (path[b] / gw).toFloat()
                val dx = bx - ax; val dy = by - ay; val len = hypot(dx, dy)
                var bestI = -1; var bestD = 0.85f
                for (i in a + 1 until b) {
                    val px = (path[i] % gw).toFloat() - ax; val py = (path[i] / gw).toFloat() - ay
                    val d = if (len < 1e-4f) hypot(px, py) else abs(px * dy - py * dx) / len
                    if (d > bestD) { bestD = d; bestI = i }
                }
                if (bestI >= 0) { keep[bestI] = true; stack.add(a to bestI); stack.add(bestI to b) }
            }
            return path.indices.filter { keep[it] }.map { path[it] }.toIntArray()
        }

        val strokes = ArrayList<InkStroke>()
        var nextId = 1L
        for (path in rawPaths) {
            if (path.size < 4) continue
            val simp = rdpLight(path)
            if (simp.size < 2) continue
            val pts = ArrayList<PaperPoint>(simp.size)
            val spds = ArrayList<Float>(simp.size)
            val prss = ArrayList<Float>(simp.size)
            for (cell in simp) {
                pts += cellToPaper(cell)
                val (sp, pr) = strokeWeightAt(cell)
                spds += sp
                prss += pr
            }
            strokes += InkStroke(id = nextId++, points = pts, speeds = spds, pressures = prss)
        }
        for (cell in dotCells) {
            val (sp, pr) = strokeWeightAt(cell)
            strokes += InkStroke(id = nextId++, points = listOf(cellToPaper(cell)), speeds = listOf(sp), pressures = listOf(pr))
        }
        return strokes
    }

    // -------------------------------------------------------------------------
    // Large 8-Case Before/After Sheet Writer (Pure Kotlin Picture + writePng)
    // -------------------------------------------------------------------------

    private data class SheetCase(
        val label: String,
        val drawn: List<InkStroke>,
        val design: FormDesign,
        val world: WorldLayout,
        val log: StoryLog,
        val sentence: String,
    )

    private fun renderSheetPng(results: List<Pair<SheetCase, List<InkStroke>>>, outFile: File) {
        val cellW = 880
        val cellH = 460
        val pad = 22
        val headerH = 30
        val captionH = 34
        val titleH = 48
        val rowH = headerH + cellH + captionH + pad
        val sheetW = pad + cellW + pad + cellW + pad
        val sheetH = titleH + pad + results.size * rowH

        val pic = Picture(sheetW, sheetH)
        fillRect(pic, 0, 0, sheetW, sheetH, 0xE2, 0xD7, 0xC3)
        drawText(pic, pad, 14, "IW-208B A STORY ONE CAN READ (BEFORE / AFTER)", 3, 0x2B, 0x24, 0x1D)

        val metrics = FreeInkCanvasMetrics(cellW.toFloat(), cellH.toFloat())
        for ((rowIdx, pair) in results.withIndex()) {
            val (c, afterStrokes) = pair
            val addedCount = afterStrokes.size - c.drawn.size
            val yTop = titleH + pad + rowIdx * rowH
            val yImg = yTop + headerH

            val showsText = if (c.log.shows.isEmpty()) "CALM" else c.log.shows.joinToString(" ") { it.name }
            val stayTag = if (c.log.stayedLong) " | LONG" else ""
            val info = "${rowIdx + 1}. ${c.label} | +$addedCount | ${c.log.travelMode.name} | $showsText | NEAR ${c.log.nearCount} | TOUCH ${c.log.touches.size}$stayTag"
            drawText(pic, pad, yTop + 8, info, 2, 0x52, 0x46, 0x38)

            val beforePx = SumiInkEngine.renderStrokesToPixels(cellW, cellH, c.drawn, metrics)
            val afterPx = SumiInkEngine.renderStrokesToPixels(cellW, cellH, afterStrokes, metrics)

            val xBefore = pad
            val xAfter = pad + cellW + pad
            blitOnXuan(pic, xBefore, yImg, cellW, cellH, beforePx)
            blitOnXuan(pic, xAfter, yImg, cellW, cellH, afterPx)
            drawBorder(pic, xBefore, yImg, cellW, cellH, 0xC6, 0xB3, 0x98)
            drawBorder(pic, xAfter, yImg, cellW, cellH, 0xC6, 0xB3, 0x98)
            drawText(pic, xBefore + 10, yImg + 10, "BEFORE ${c.drawn.size}", 2, 0x6B, 0x5F, 0x50)
            drawText(pic, xAfter + 10, yImg + 10, "AFTER ${c.drawn.size}+$addedCount", 2, 0x6B, 0x5F, 0x50)

            // True one-sentence story under each panel.
            drawText(pic, pad, yImg + cellH + 10, c.sentence, 2, 0x1F, 0x19, 0x13)
        }
        writePng(outFile, pic)
    }

    private fun blitOnXuan(dst: Picture, dx: Int, dy: Int, w: Int, h: Int, inkArgb: IntArray) {
        val pr = 0xF0; val pg = 0xE6; val pb = 0xD2
        for (y in 0 until h) {
            val srcRow = y * w
            val dstRow = ((dy + y) * dst.w + dx) * 3
            for (x in 0 until w) {
                val c = inkArgb[srcRow + x]
                val a = ((c ushr 24) and 0xFF) / 255f
                val off = dstRow + x * 3
                if (a < 0.002f) {
                    dst.rgb[off] = pr.toByte()
                    dst.rgb[off + 1] = pg.toByte()
                    dst.rgb[off + 2] = pb.toByte()
                } else {
                    val sr = (c shr 16) and 0xFF
                    val sg = (c shr 8) and 0xFF
                    val sb = c and 0xFF
                    dst.rgb[off] = (sr * a + pr * (1f - a)).roundToInt().coerceIn(0, 255).toByte()
                    dst.rgb[off + 1] = (sg * a + pg * (1f - a)).roundToInt().coerceIn(0, 255).toByte()
                    dst.rgb[off + 2] = (sb * a + pb * (1f - a)).roundToInt().coerceIn(0, 255).toByte()
                }
            }
        }
    }

    private fun fillRect(pic: Picture, x0: Int, y0: Int, w: Int, h: Int, r: Int, g: Int, b: Int) {
        val rb = r.toByte(); val gb = g.toByte(); val bb = b.toByte()
        for (y in y0.coerceAtLeast(0) until min(pic.h, y0 + h)) {
            val row = y * pic.w * 3
            for (x in x0.coerceAtLeast(0) until min(pic.w, x0 + w)) {
                val off = row + x * 3
                pic.rgb[off] = rb; pic.rgb[off + 1] = gb; pic.rgb[off + 2] = bb
            }
        }
    }

    private fun drawBorder(pic: Picture, x0: Int, y0: Int, w: Int, h: Int, r: Int, g: Int, b: Int) {
        fillRect(pic, x0, y0, w, 2, r, g, b)
        fillRect(pic, x0, y0 + h - 2, w, 2, r, g, b)
        fillRect(pic, x0, y0, 2, h, r, g, b)
        fillRect(pic, x0 + w - 2, y0, 2, h, r, g, b)
    }

    private fun drawText(pic: Picture, x: Int, y: Int, text: String, scale: Int, r: Int, g: Int, b: Int) {
        var cx = x
        for (ch in text.uppercase()) {
            val glyph = FONT_5X7[ch] ?: FONT_5X7[' ']!!
            for (row in 0 until 7) {
                val bits = glyph[row]
                for (col in 0 until 5) {
                    if ((bits shr (4 - col)) and 1 == 1) {
                        fillRect(pic, cx + col * scale, y + row * scale, scale, scale, r, g, b)
                    }
                }
            }
            cx += 6 * scale
        }
    }

    // -------------------------------------------------------------------------
    // Helpers for Synthetic Random-Seed Tests & Crossing Assertions
    // -------------------------------------------------------------------------

    private fun assertNoCrossingOrTooClose(tag: String, drawn: List<InkStroke>, added: List<InkStroke>, minClearance: Float) {
        var minDist = Float.POSITIVE_INFINITY
        for (aStroke in added) {
            val aPts = aStroke.points
            for (dStroke in drawn) {
                val dPts = dStroke.points
                for (i in aPts.indices) {
                    val ax0 = if (i == 0) aPts[0].x else aPts[i - 1].x
                    val ay0 = if (i == 0) aPts[0].y else aPts[i - 1].y
                    val ax1 = aPts[i].x
                    val ay1 = aPts[i].y
                    for (j in dPts.indices) {
                        val dx0 = if (j == 0) dPts[0].x else dPts[j - 1].x
                        val dy0 = if (j == 0) dPts[0].y else dPts[j - 1].y
                        val dx1 = dPts[j].x
                        val dy1 = dPts[j].y
                        val d = StoryStrokes.segmentToSegmentDist(ax0, ay0, ax1, ay1, dx0, dy0, dx1, dy1)
                        if (d < minDist) minDist = d
                    }
                }
            }
        }
        assertTrue("$tag: added stroke came too close or crossed drawn (minDist=$minDist < $minClearance)", minDist >= minClearance)
    }

    private fun makeRandomDrawing(seed: Long, shaky: Boolean, heavy: Boolean): List<InkStroke> {
        val rng = Random(seed)
        val cx = (rng.nextFloat() - 0.5f) * 0.22f
        val cy = (rng.nextFloat() - 0.5f) * 0.08f
        val rX = 0.08f + rng.nextFloat() * 0.08f
        val rY = 0.06f + rng.nextFloat() * 0.06f
        val wobble = if (shaky) 0.0055f else 0.0004f
        val baseSpeed = if (heavy) 0.16f else 0.72f
        val basePress = if (heavy) 0.88f else 0.36f
        val strokeCount = rng.nextInt(3, 7)

        val strokes = ArrayList<InkStroke>(strokeCount)
        for (s in 0 until strokeCount) {
            val n = 18
            val pts = ArrayList<PaperPoint>(n)
            val spds = ArrayList<Float>(n)
            val prss = ArrayList<Float>(n)
            val a0 = s * (2f * PI.toFloat() / strokeCount)
            val a1 = a0 + 1.5f + rng.nextFloat() * 0.9f
            for (i in 0 until n) {
                val u = i.toFloat() / (n - 1)
                val a = a0 + (a1 - a0) * u
                val jitX = (rng.nextFloat() - 0.5f) * 2f * wobble
                val jitY = (rng.nextFloat() - 0.5f) * 2f * wobble
                pts += PaperPoint(
                    x = (cx + cos(a) * rX + jitX).coerceIn(-0.36f, 0.36f),
                    y = (cy + sin(a) * rY + jitY).coerceIn(-0.18f, 0.18f),
                )
                spds += (baseSpeed + (rng.nextFloat() - 0.5f) * 0.08f).coerceIn(0.05f, 0.95f)
                prss += (basePress + (rng.nextFloat() - 0.5f) * 0.08f).coerceIn(0.2f, 0.96f)
            }
            strokes += InkStroke(id = (s + 1).toLong(), points = pts, speeds = spds, pressures = prss)
        }
        return strokes
    }

    private fun makeSyntheticDesign(seed: Long, variant: Int): FormDesign {
        val setting = when (variant % 4) {
            0 -> Setting.LAND
            1 -> Setting.AIR
            2 -> Setting.UNDERWATER
            else -> Setting.LAND
        }
        val ground = when (variant % 4) {
            0 -> Ground.GRASS
            1 -> Ground.CLOUD
            2 -> Ground.WATER
            else -> Ground.SAND
        }
        val ridge = Ridge.entries[variant % Ridge.entries.size]
        val carry = when (variant % 4) {
            1, 2 -> MotionCarry.FLOAT
            3 -> MotionCarry.ROLL
            else -> MotionCarry.GROUND
        }
        val places = when (variant % 4) {
            0 -> listOf(Placement(WorldKind.GATE, -9f, -8f, 1f), Placement(WorldKind.PINE, 10f, -9f, 1.1f))
            1 -> listOf(Placement(WorldKind.PAGODA, -12f, -18f, 1.1f), Placement(WorldKind.CLOUD, 11f, -14f, 1.4f))
            2 -> listOf(Placement(WorldKind.REEF_ARCH, -10f, -12f, 1f), Placement(WorldKind.CORAL, 9f, -10f, 1f))
            else -> listOf(Placement(WorldKind.BEACON, -11f, -13f, 1f), Placement(WorldKind.DUNE, 10f, -10f, 1.2f))
        }
        val world = WorldPlan(
            mood = Mood.entries[variant % Mood.entries.size],
            ground = ground,
            ridge = ridge,
            light = SkyLight.SUN,
            scatter = emptyList(),
            place = places,
            setting = setting,
        )
        val life = LifePlan(
            motion = MotionParams(carry = carry),
            can = LifeCan(
                fly = if (variant % 4 == 1) 0.9f else 0f,
                dive = if (variant % 4 == 2) 0.9f else 0f,
                leap = if (variant % 4 == 0) 0.8f else 0f,
                gallop = if (variant % 4 == 0) 0.7f else 0f,
            ),
            touch = listOf(listOf(LifeStep(LifeAction.SWAY, secs = 1.5f))),
        )
        return FormDesign(
            kind = DesignKind.CREATURE,
            name = "Synthetic $seed",
            story = "",
            viewDistance = 7f,
            skin = Skin(SkinPattern.NONE, 0x3a6a5e, 0xd4a84e, 0.1f),
            parts = emptyList(),
            details = emptyList(),
            world = world,
            life = life,
            declaredLegs = if (carry == MotionCarry.GROUND) 4 else 0,
        )
    }

    private companion object {
        val FONT_5X7: Map<Char, IntArray> = mapOf(
            ' ' to intArrayOf(0, 0, 0, 0, 0, 0, 0),
            ',' to intArrayOf(0, 0, 0, 0, 0, 4, 8),
            '.' to intArrayOf(0, 0, 0, 0, 0, 0, 4),
            '-' to intArrayOf(0, 0, 0, 14, 0, 0, 0),
            '+' to intArrayOf(0, 4, 4, 31, 4, 4, 0),
            '|' to intArrayOf(4, 4, 4, 4, 4, 4, 4),
            '/' to intArrayOf(1, 2, 2, 4, 8, 8, 16),
            '(' to intArrayOf(2, 4, 8, 8, 8, 4, 2),
            ')' to intArrayOf(8, 4, 2, 2, 2, 4, 8),
            '0' to intArrayOf(14, 17, 19, 21, 25, 17, 14),
            '1' to intArrayOf(4, 12, 4, 4, 4, 4, 14),
            '2' to intArrayOf(14, 17, 1, 6, 8, 16, 31),
            '3' to intArrayOf(30, 1, 1, 14, 1, 1, 30),
            '4' to intArrayOf(2, 6, 10, 18, 31, 2, 2),
            '5' to intArrayOf(31, 16, 30, 1, 1, 17, 14),
            '6' to intArrayOf(14, 16, 30, 17, 17, 17, 14),
            '7' to intArrayOf(31, 1, 2, 4, 8, 8, 8),
            '8' to intArrayOf(14, 17, 17, 14, 17, 17, 14),
            '9' to intArrayOf(14, 17, 17, 15, 1, 2, 12),
            'A' to intArrayOf(14, 17, 17, 31, 17, 17, 17),
            'B' to intArrayOf(30, 17, 17, 30, 17, 17, 30),
            'C' to intArrayOf(14, 17, 16, 16, 16, 17, 14),
            'D' to intArrayOf(30, 17, 17, 17, 17, 17, 30),
            'E' to intArrayOf(31, 16, 16, 30, 16, 16, 31),
            'F' to intArrayOf(31, 16, 16, 30, 16, 16, 16),
            'G' to intArrayOf(14, 17, 16, 23, 17, 17, 14),
            'H' to intArrayOf(17, 17, 17, 31, 17, 17, 17),
            'I' to intArrayOf(14, 4, 4, 4, 4, 4, 14),
            'J' to intArrayOf(7, 2, 2, 2, 18, 18, 12),
            'K' to intArrayOf(17, 18, 20, 24, 20, 18, 17),
            'L' to intArrayOf(16, 16, 16, 16, 16, 16, 31),
            'M' to intArrayOf(17, 27, 21, 21, 17, 17, 17),
            'N' to intArrayOf(17, 25, 21, 19, 17, 17, 17),
            'O' to intArrayOf(14, 17, 17, 17, 17, 17, 14),
            'P' to intArrayOf(30, 17, 17, 30, 16, 16, 16),
            'Q' to intArrayOf(14, 17, 17, 17, 21, 18, 13),
            'R' to intArrayOf(30, 17, 17, 30, 20, 18, 17),
            'S' to intArrayOf(15, 16, 16, 14, 1, 1, 30),
            'T' to intArrayOf(31, 4, 4, 4, 4, 4, 4),
            'U' to intArrayOf(17, 17, 17, 17, 17, 17, 14),
            'V' to intArrayOf(17, 17, 17, 17, 17, 10, 4),
            'W' to intArrayOf(17, 17, 17, 21, 21, 27, 17),
            'X' to intArrayOf(17, 17, 10, 4, 10, 17, 17),
            'Y' to intArrayOf(17, 17, 10, 4, 4, 4, 4),
            'Z' to intArrayOf(31, 1, 2, 4, 8, 16, 31),
        )
    }
}
