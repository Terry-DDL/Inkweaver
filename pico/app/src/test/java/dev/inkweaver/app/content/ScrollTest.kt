package dev.inkweaver.app.content

import java.io.File
import kotlin.math.atan
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollTest {
    private val rad = (Math.PI / 180.0).toFloat()
    private val seed = System.nanoTime()

    private fun head(x: Float, y: Float, z: Float, yaw: Float, pitch: Float) = HeadView(
        x, y, z, -sin(yaw * rad) * cos(pitch * rad), sin(pitch * rad), -cos(yaw * rad) * cos(pitch * rad),
    )

    private fun ScrollController.advance(seconds: Float, stepSec: Float = 1f / 60f) {
        var remaining = seconds
        while (remaining > 1e-5f) {
            val dt = minOf(stepSec, remaining)
            step(dt)
            remaining -= dt
        }
    }

    @Test
    fun readingTimeScalesWithTextLengthWithinSixToFourteenSeconds() {
        val local = ScrollContent.of("Quiet Walker", "Your own lines, awake.", "calm and gentle")
        val medium = ScrollContent.of(
            "Jade Cloud Dragon",
            "A spirited sky dragon that sweeps across mountain mist and answers with a bright call.",
            "proud, swift, and playful",
        )
        val longText = ScrollContent.of(
            "Wandering Lantern Koi of Autumn Mist",
            "A serene glowing lantern fish woven from sweeping strokes that glides gently above the misty valley and turns curiously whenever you step close to its golden tail.",
            "calm, luminous, gentle, and deeply curious about visitors",
        )

        val tLocal = ScrollTiming.readSeconds(local)
        val tMedium = ScrollTiming.readSeconds(medium)
        val tLong = ScrollTiming.readSeconds(longText)

        assertEquals(6.0f, tLocal, 0.01f)
        assertTrue("medium ($tMedium) should stay longer than short ($tLocal)", tMedium > tLocal)
        assertTrue("long ($tLong) should stay longer than medium ($tMedium)", tLong > tMedium)
        assertEquals(14.0f, tLong, 0.01f)

        // Around 3 words/second in the unclamped middle range.
        val w15 = ScrollContent.of("Name", List(14) { "word" }.joinToString(" "), "")
        val w24 = ScrollContent.of("Name", List(23) { "word" }.joinToString(" "), "")
        assertEquals(3.0f, ScrollTiming.readSeconds(w24) - ScrollTiming.readSeconds(w15), 0.05f)

        // Randomized lengths (Latin and CJK) stay bounded and monotonic.
        val rng = Random(seed)
        repeat(100) { n ->
            val words = rng.nextInt(1, 65)
            val sample = ScrollContent.of("Being", List(words) { "ink" }.joinToString(" "), "curious")
            val t = ScrollTiming.readSeconds(sample)
            assertTrue("seed $seed run $n: $t", t in 6.0f..14.0f)
            val longer = ScrollContent.of("Being", List(words + 6) { "ink" }.joinToString(" "), "curious")
            assertTrue("seed $seed run $n: monotonic", ScrollTiming.readSeconds(longer) >= t)
        }
        val cjkShort = ScrollContent.of("青龙", "云间游走的墨龙。", "沉静")
        val cjkLong = ScrollContent.of("沧海云纹青龙", "一尾由几笔浓墨化成的青龙在翠色群山与云雾间自由翻涌，听见呼唤便缓缓回首。", "威严而灵动，带着几分好奇与温润")
        assertTrue(ScrollTiming.readSeconds(cjkShort) in 6.0f..14.0f)
        assertTrue(ScrollTiming.readSeconds(cjkLong) > ScrollTiming.readSeconds(cjkShort))
    }

    @Test
    fun wrappingPreservesLongestAllowedTextsAndMeetsPhysicalLetterHeights() {
        // Physical legibility at 1.5 m: >= 5 cm for name, >= 2.5 cm for story and mood.
        assertTrue(
            "name cap height ${ScrollLayout.capHeightMeters(ScrollLayout.NAME_FONT_SP)}",
            ScrollLayout.capHeightMeters(ScrollLayout.NAME_FONT_SP) >= 0.05f,
        )
        assertTrue(
            "story cap height ${ScrollLayout.capHeightMeters(ScrollLayout.STORY_FONT_SP)}",
            ScrollLayout.capHeightMeters(ScrollLayout.STORY_FONT_SP) >= 0.025f,
        )
        assertTrue(
            "mood cap height ${ScrollLayout.capHeightMeters(ScrollLayout.MOOD_FONT_SP)}",
            ScrollLayout.capHeightMeters(ScrollLayout.MOOD_FONT_SP) >= 0.025f,
        )
        // Angular width at 1.5 m stays at most a third of a 90-degree field of view (< 30 deg).
        val widthDeg = 2f * atan((ScrollLayout.PANEL_WIDTH_M * 0.5f) / ScrollLayout.DISTANCE_M) / rad
        assertTrue("angular width $widthDeg deg", widthDeg < 30.0f)

        val shortMetrics = ScrollLayout.measure(ScrollContent.of("Quiet Walker", "Your own lines, awake.", "calm and gentle"))
        val maxName = "Golden Celestial Cloud-Treading Mountain" // 40 chars
        val maxStory = "A luminous dragon born from bold sweeping brushstrokes that circles above misty green peaks, lowers its horned head to greet you, and answers every gentle touch with a warm resonant call on the winds." // 200 chars
        val maxMood = "proud, curious, swift through the clouds, yet gentle whenever someone draws near, and fond of resting by still water where the old pines lean and the mist sits." // 160 chars
        assertEquals(InscriptionText.MAX_NAME_CHARS, maxName.length)
        assertEquals(InscriptionText.MAX_STORY_CHARS, maxStory.length)
        assertEquals(InscriptionText.MAX_MOOD_CHARS, maxMood.length)

        val longest = ScrollContent.of(maxName, maxStory, maxMood)
        val longMetrics = ScrollLayout.measure(longest)
        assertEquals(maxName, longest.name)
        assertEquals(maxStory, longest.story)
        assertEquals(maxMood, longest.mood)
        assertTrue("scroll grows for long text: ${longMetrics.heightDp} vs ${shortMetrics.heightDp}", longMetrics.heightDp > shortMetrics.heightDp + 120f)
        assertEquals(maxName.filterNot(Char::isWhitespace), longMetrics.nameLines.joinToString("").filterNot(Char::isWhitespace))
        assertEquals(maxStory.filterNot(Char::isWhitespace), longMetrics.storyLines.joinToString("").filterNot(Char::isWhitespace))
        assertEquals(maxMood.filterNot(Char::isWhitespace), longMetrics.moodLines.joinToString("").filterNot(Char::isWhitespace))
        assertTrue("longest name wraps", longMetrics.nameLines.size >= 2)
        assertTrue("longest story wraps", longMetrics.storyLines.size >= 4)
        assertTrue("longest mood wraps", longMetrics.moodLines.size >= 2)
        for (line in longMetrics.nameLines) {
            assertTrue("name line fits: '$line'", ScrollLayout.tokenWidthDp(line, ScrollLayout.NAME_FONT_SP) <= ScrollLayout.HEADER_TEXT_WIDTH_DP + 1f)
        }
        for (line in longMetrics.storyLines) {
            assertTrue("story line fits: '$line'", ScrollLayout.tokenWidthDp(line, ScrollLayout.STORY_FONT_SP) <= ScrollLayout.BODY_TEXT_WIDTH_DP + 1f)
        }
        for (line in longMetrics.moodLines) {
            assertTrue("mood line fits: '$line'", ScrollLayout.tokenWidthDp(line, ScrollLayout.MOOD_FONT_SP) <= ScrollLayout.BODY_TEXT_WIDTH_DP - ScrollLayout.MOOD_DOT_GUTTER_DP + 1f)
        }

        // Unbroken 40-char single word and random-seed max-length strings never drop characters or overflow.
        val unbroken = ScrollContent.of("W".repeat(40), "M".repeat(200), "Q".repeat(80))
        val unbrokenMetrics = ScrollLayout.measure(unbroken)
        assertEquals(40, unbrokenMetrics.nameLines.sumOf { it.length })
        assertEquals(200, unbrokenMetrics.storyLines.sumOf { it.length })
        assertEquals(80, unbrokenMetrics.moodLines.sumOf { it.length })

        val rng = Random(seed)
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ   "
        repeat(40) { n ->
            fun randText(len: Int) = buildString(len) { repeat(len) { append(alphabet[rng.nextInt(alphabet.length)]) } }
            val c = ScrollContent.of(randText(60), randText(260), randText(120))
            val m = ScrollLayout.measure(c)
            assertEquals("seed $seed case $n name", c.name.filterNot(Char::isWhitespace), m.nameLines.joinToString("").filterNot(Char::isWhitespace))
            assertEquals("seed $seed case $n story", c.story.filterNot(Char::isWhitespace), m.storyLines.joinToString("").filterNot(Char::isWhitespace))
            assertEquals("seed $seed case $n mood", c.mood.filterNot(Char::isWhitespace), m.moodLines.joinToString("").filterNot(Char::isWhitespace))
        }

        // Optional dump of exact ScrollLayout metrics for desktop preview rendering.
        val dumpPath = System.getenv("INKWEAVER_SCROLL_DUMP")
        if (!dumpPath.isNullOrBlank()) {
            val normal = ScrollContent.of(
                "Jade Cloud Dragon",
                "A spirited sky dragon woven from sweeping ink lines that circles the misty peaks and answers your touch.",
                "proud, swift, and playful",
            )
            val mNorm = ScrollLayout.measure(normal)
            fun block(tag: String, m: ScrollMetrics) = buildString {
                appendLine("PANEL|$tag|${m.widthDp}|${m.heightDp}")
                m.nameLines.forEach { appendLine("NAME|$it") }
                m.storyLines.forEach { appendLine("STORY|$it") }
                m.moodLines.forEach { appendLine("MOOD|$it") }
            }
            File(dumpPath).apply { parentFile?.mkdirs(); writeText(block("normal", mNorm) + block("longest", longMetrics)) }
        }
    }

    @Test
    fun emptyFieldsOmitTheirLinesAndBlankContentStaysHidden() {
        val blank = ScrollContent.of("  \n\t ", "\u200B\u202E", null)
        assertTrue(blank.isEmpty)

        val ctrl = ScrollController()
        ctrl.onEnterWorld()
        ctrl.onContent(blank)
        assertEquals(ScrollPhase.HIDDEN, ctrl.phase)
        assertEquals(ScrollButtonState.HIDDEN, ctrl.buttonState)

        val nameOnly = ScrollContent.of("Quiet Pebble", "", "   ")
        val mNameOnly = ScrollLayout.measure(nameOnly)
        assertEquals(1, mNameOnly.nameLines.size)
        assertTrue(mNameOnly.storyLines.isEmpty())
        assertTrue(mNameOnly.moodLines.isEmpty())

        val noMood = ScrollContent.of("Quiet Pebble", "Your own lines, awake.", "")
        val mNoMood = ScrollLayout.measure(noMood)
        assertTrue(mNoMood.moodLines.isEmpty())
        assertTrue(mNoMood.storyLines.isNotEmpty())

        val full = ScrollContent.of("Quiet Pebble", "Your own lines, awake.", "calm and gentle")
        val mFull = ScrollLayout.measure(full)
        assertTrue("full height > no-mood height", mFull.heightDp > mNoMood.heightDp)
        assertTrue("no-mood height > name-only height", mNoMood.heightDp > mNameOnly.heightDp)

        val storyOnly = ScrollContent.of("", "A wandering brush stroke awake in the valley.", "")
        val mStoryOnly = ScrollLayout.measure(storyOnly)
        assertTrue(mStoryOnly.nameLines.isEmpty())
        assertTrue(mStoryOnly.storyLines.isNotEmpty())
        assertTrue(mStoryOnly.moodLines.isEmpty())
    }

    @Test
    fun statesTransitionAcrossOpenClosingRolledTouchLateAiAndReturn() {
        val ctrl = ScrollController()
        val viewer = head(0f, 1.64f, 0f, 0f, 0f)
        val local = ScrollContent.of("Quiet Walker", "Your own lines, awake.", "calm and gentle")

        // Enter -> steady content arrives -> OPENING -> OPEN.
        ctrl.onEnterWorld()
        assertEquals(ScrollPhase.HIDDEN, ctrl.phase)
        ctrl.onContent(local)
        ctrl.follow(viewer, null, true, 0.1f)
        assertEquals(ScrollPhase.OPENING, ctrl.phase)
        assertEquals(ScrollButtonState.OPEN, ctrl.buttonState)

        ctrl.advance(ScrollTiming.OPEN_SECONDS + 0.05f)
        assertEquals(ScrollPhase.OPEN, ctrl.phase)
        assertEquals(1f, ctrl.progress, 1e-4f)
        assertFalse(ctrl.openedByTouch)

        // Stays open through reading time, then closes by itself to ROLLED.
        ctrl.advance(ctrl.holdSeconds - 0.1f)
        assertEquals(ScrollPhase.OPEN, ctrl.phase)
        ctrl.advance(0.2f)
        assertEquals(ScrollPhase.CLOSING, ctrl.phase)
        assertEquals(ScrollButtonState.ROLLED, ctrl.buttonState)

        ctrl.advance(ScrollTiming.CLOSE_SECONDS + 0.05f)
        assertEquals(ScrollPhase.ROLLED, ctrl.phase)
        assertEquals(0f, ctrl.progress, 1e-4f)
        assertFalse(ctrl.transform(null, 1f).visible)

        // Touch on rolled scroll opens again; second touch closes it.
        ctrl.onTouchRolledScroll(viewer)
        assertEquals(ScrollPhase.OPENING, ctrl.phase)
        assertTrue(ctrl.openedByTouch)
        ctrl.advance(ScrollTiming.OPEN_SECONDS + 0.05f)
        assertEquals(ScrollPhase.OPEN, ctrl.phase)
        ctrl.onTouchRolledScroll(viewer)
        assertEquals(ScrollPhase.CLOSING, ctrl.phase)
        ctrl.advance(ScrollTiming.CLOSE_SECONDS + 0.05f)
        assertEquals(ScrollPhase.ROLLED, ctrl.phase)

        // Touch on open scroll closes immediately; works repeatedly.
        repeat(4) {
            ctrl.onTouchRolledScroll(viewer)
            ctrl.advance(ScrollTiming.OPEN_SECONDS * 0.5f)
            assertEquals(ScrollPhase.OPENING, ctrl.phase)
            val midProgress = ctrl.progress
            ctrl.onTouchOpenScroll()
            assertEquals(ScrollPhase.CLOSING, ctrl.phase)
            assertEquals("no pop when closing mid-unroll", midProgress, ctrl.progress, 1e-4f)
            ctrl.advance(ScrollTiming.CLOSE_SECONDS + 0.05f)
            assertEquals(ScrollPhase.ROLLED, ctrl.phase)
        }

        // Open by touch and let reading time auto-close it.
        ctrl.onTouchRolledScroll(viewer)
        ctrl.advance(ScrollTiming.OPEN_SECONDS + 0.05f)
        assertEquals(ScrollPhase.OPEN, ctrl.phase)
        ctrl.advance(ctrl.holdSeconds + ScrollTiming.CLOSE_SECONDS + 0.1f)
        assertEquals(ScrollPhase.ROLLED, ctrl.phase)

        // Late AI answer with the SAME name does not reopen from ROLLED.
        ctrl.onContent(local.copy(mood = "calm"))
        assertEquals(ScrollPhase.ROLLED, ctrl.phase)

        // Late AI answer with a NEW name opens once more with the new text.
        val ai = ScrollContent.of("Cloud Dragon", "A bright dragon that soared off the paper.", "proud and swift")
        ctrl.onContent(ai)
        ctrl.follow(viewer, null, true, 0.1f)
        assertEquals(ScrollPhase.OPENING, ctrl.phase)
        assertEquals("Cloud Dragon", ctrl.content.name)
        ctrl.advance(ScrollTiming.OPEN_SECONDS + 0.05f)
        assertEquals(ScrollPhase.OPEN, ctrl.phase)

        // Return while open rolls away cleanly and hides button immediately.
        ctrl.onExitWorld()
        assertEquals(ScrollPhase.CLOSING, ctrl.phase)
        assertEquals(ScrollButtonState.HIDDEN, ctrl.buttonState)
        ctrl.advance(ScrollTiming.RETURN_CLOSE_SECONDS + 0.05f)
        assertEquals(ScrollPhase.HIDDEN, ctrl.phase)
        assertFalse(ctrl.transform(null, 1f).visible)

        // A new Enter begins fresh even for the exact same name.
        ctrl.onEnterWorld()
        ctrl.onContent(ai)
        ctrl.follow(viewer, null, true, 0.1f)
        assertEquals(ScrollPhase.OPENING, ctrl.phase)
    }

    @Test
    fun openPoseStandsNearFacingPersonWithoutCoveringCentreAndGlidesFromBar() {
        val rng = Random(seed)
        val halfWidthDeg = atan((ScrollLayout.PANEL_WIDTH_M * 0.5f) / ScrollPose.DISTANCE_M) / rad
        repeat(200) { n ->
            val h = head(
                rng.nextFloat() * 8f - 4f,
                1.0f + rng.nextFloat() * 0.9f,
                rng.nextFloat() * 8f - 4f,
                rng.nextFloat() * 360f - 180f,
                rng.nextFloat() * 80f - 45f,
            )
            val pose = ScrollPose.inFrontOf(h)
            val dx = pose.x - h.x
            val dy = pose.y - h.y
            val dz = pose.z - h.z
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            assertEquals("seed $seed #$n dist", ScrollPose.DISTANCE_M, dist, 1e-3f)

            // Face normal points toward the person.
            val nx = sin(pose.yawDeg * rad) * cos(pose.pitchDeg * rad)
            val ny = -sin(pose.pitchDeg * rad)
            val nz = cos(pose.yawDeg * rad) * cos(pose.pitchDeg * rad)
            val facing = -(nx * dx + ny * dy + nz * dz) / dist
            assertTrue("seed $seed #$n facing $facing", facing > 0.99f)

            // Comfortable height even when head looked down at the control bar.
            assertTrue("seed $seed #$n pitch ${pose.pitchDeg}", pose.pitchDeg in -20.1f..6.1f)

            // Placed cleanly to the left of straight-ahead so the being's face at 0 deg stays visible.
            val flat = hypot(h.fx, h.fz)
            if (flat > 0.35f) {
                val heading = atan2(-h.fx, -h.fz) / rad
                val leftAngle = ScrollPose.wrapDeg(pose.yawDeg - heading)
                assertTrue("seed $seed #$n inner edge clear of centre: ${leftAngle - halfWidthDeg}", leftAngle - halfWidthDeg > 1.5f)
                assertTrue("seed $seed #$n outer edge within sight: ${leftAngle + halfWidthDeg}", leftAngle + halfWidthDeg < 40.0f)
            }
        }

        // Smooth glide from left end of control bar to open pose.
        val ctrl = ScrollController()
        val bar = BarFollow().step(head(0f, 1.64f, 0f, 0f, 0f), 0f)
        val anchor = bar.leftOf(ScrollController.ROLLED_ANCHOR_LEFT_M)
        ctrl.onEnterWorld()
        ctrl.onContent(ScrollContent.of("Mist Crane", "A graceful paper crane.", "serene"))
        ctrl.follow(head(0f, 1.64f, 0f, 0f, 0f), null, true, 0.1f)
        ctrl.advance(ScrollTiming.OPEN_SECONDS * 0.1f)
        val nearStart = ctrl.transform(bar, 1f)
        ctrl.advance(ScrollTiming.OPEN_SECONDS)
        val atOpen = ctrl.transform(bar, 1f)
        assertTrue(nearStart.visible && atOpen.visible)
        val dStart = sqrt((nearStart.x - anchor[0]).let { it * it } + (nearStart.y - anchor[1]).let { it * it } + (nearStart.z - anchor[2]).let { it * it })
        val dOpen = sqrt((atOpen.x - anchor[0]).let { it * it } + (atOpen.y - anchor[1]).let { it * it } + (atOpen.z - anchor[2]).let { it * it })
        assertTrue("starts near left end of control bar ($dStart < $dOpen)", dStart < dOpen * 0.25f)
        assertTrue("unrolls horizontally (${nearStart.scaleX} < ${atOpen.scaleX})", nearStart.scaleX < atOpen.scaleX)
    }

    @Test
    fun theScrollStandsOnTheSideTheBeingIsNot() {
        val seed = System.nanoTime()
        val rng = java.util.Random(seed)
        repeat(200) { n ->
            val h = HeadView.of(0f, 1.6f, 0f, 0f, 0f, 0f, 1f)
            // Before the person, up to 30 degrees to a side, small or large.
            val far = 2f + rng.nextFloat() * 3f
            val at = rng.nextFloat() * 60f - 30f
            val radius = 0.2f + rng.nextFloat() * 0.6f
            val r = at * (PI.toFloat() / 180f)
            val pose = ScrollPose.inFrontOf(h, floatArrayOf(-far * sin(r), -far * cos(r), radius))
            val own = atan2(ScrollLayout.PANEL_WIDTH_M * 0.5f, ScrollPose.DISTANCE_M) * (180f / PI.toFloat())
            assertTrue("seed $seed #$n being $at scroll ${pose.yawDeg}: its middle stays clear", kotlin.math.abs(pose.yawDeg - at) > own)
            assertTrue("seed $seed #$n side", at * (pose.yawDeg - at) <= 0f)
            assertTrue("seed $seed #$n in sight ${pose.yawDeg}", kotlin.math.abs(pose.yawDeg) in 25.9f..26.1f)
        }
    }
}
