package dev.inkweaver.app.content

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.LifeParser
import dev.inkweaver.app.paint.hillHeight
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-213: what a person sees of the scroll and of the passing into a world. Made-up words and beings from random seeds. */
class SmallThingsTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val seed = TestSeed.value
    private val rad = (Math.PI / 180.0).toFloat()

    @Test
    fun aLongTextEndsAfterAWholeWord() {
        val random = Random(seed)
        repeat(300) {
            val words = List(70) { (1..random.nextInt(1, 12)).map { 'a' + random.nextInt(26) }.joinToString("") }
            val text = words.joinToString(" ")
            for (max in intArrayOf(InscriptionText.MAX_NAME_CHARS, InscriptionText.MAX_STORY_CHARS, InscriptionText.MAX_MOOD_CHARS)) {
                val shown = InscriptionText.sanitize(text, max)
                assertTrue("seed $seed", shown.length <= max && shown.length >= max - 12)
                assertEquals("seed $seed", words.take(shown.split(' ').size), shown.split(' '))
            }
        }
        assertEquals(160, LifeParser.MAX_MOOD_CHARS)
        // A text without spaces still ends after a whole character.
        assertEquals("龙".repeat(160), InscriptionText.sanitize("龙".repeat(400), 160))
    }

    @Test
    fun theOpenScrollLeavesTheHeadFree() {
        val random = Random(seed)
        fun r(from: Float, to: Float) = from + (to - from) * random.nextFloat()
        var beside = 0
        repeat(2000) {
            val h = HeadView(0f, 1.6f, 0f, 0f, 0f, -1f)
            val far = r(2f, 6f); val at = r(-35f, 35f); val up = r(0.1f, 2.4f); val wide = r(0.1f, 0.4f)
            val x = -far * kotlin.math.sin(at * rad); val z = -far * kotlin.math.cos(at * rad)
            val tall = r(0.25f, 0.55f)
            val pose = ScrollPose.inFrontOf(h, floatArrayOf(0f, -far, 1f, x, up, z, wide), tall)
            // As seen: the panel's corners in degrees round and up, and the head's disc.
            val flat = hypot(pose.x, pose.z)
            val panelAt = atan2(-pose.x, -pose.z) / rad
            val panelUp = atan2(pose.y - h.y, flat) / rad
            val halfWide = atan2(ScrollLayout.PANEL_WIDTH_M / 2f, ScrollPose.DISTANCE_M) / rad
            val halfHigh = atan2(tall / 2f, ScrollPose.DISTANCE_M) / rad
            val round = atan2(wide, far) / rad
            val over = abs(panelAt - at) < halfWide + round - 0.5f && abs(atan2(up - h.y, far) / rad - panelUp) < halfHigh + round - 0.5f
            if (!over) beside++
            if (ScrollPose.free(h, floatArrayOf(0f, -far, 1f, x, up, z, wide), tall) != null) {
                assertTrue("seed $seed: full scroll over the head at=$at up=$up far=$far", !over)
            }
            if (abs(at) > 3f) assertTrue("seed $seed: wrong side", panelAt * at < 0f)
        }
        assertTrue("seed $seed: $beside", beside > 500)
    }

    @Test
    fun aJoinedNameBreaksAtItsHyphen() {
        val random = Random(seed)
        fun part() = (1..random.nextInt(3, 8)).map { 'a' + random.nextInt(26) }.joinToString("")
        repeat(300) {
            val name = "${part()}-${part()} ${part()} ${part()}"
            val lines = ScrollLayout.wrap(name, ScrollLayout.HEADER_TEXT_WIDTH_DP, ScrollLayout.NAME_FONT_SP)
            // Put together again, a line that ends in a hyphen takes no space: nothing is torn or lost.
            assertEquals("seed $seed $lines", name, lines.joinToString(" ").replace("- ", "-"))
        }
    }

    @Test
    fun theHillsNeverJump() {
        var last = hillHeight(0f)
        assertEquals(1f, last, 0f)
        for (i in 1..200) {
            val now = hillHeight(i / 200f)
            assertTrue(abs(now - last) < 0.02f)
            // The meshes change half way: nothing of them stands then.
            if (i == 100) assertTrue(now < 0.01f)
            last = now
        }
        assertEquals(1f, last, 0f)
    }
}
