package dev.inkweaver.app.content

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollDeskTest {
    private fun ScrollDesk.run(seconds: Float) {
        var t = 0f
        while (t < seconds) { tick(1f / 60f); t += 1f / 60f }
    }

    private fun open() = ScrollDesk().also { it.run(DeskStep.OPENING.seconds + 0.1f) }

    @Test
    fun aBlankScrollRisesAndUnrollsInAboutThreeSeconds() {
        val desk = ScrollDesk()
        var before = -1f
        repeat(200) {
            val pose = desk.pose() ?: return@repeat
            assertTrue("never rolls back while opening", pose.open >= before)
            before = pose.open
            desk.tick(1f / 60f)
        }
        assertEquals(DeskStep.OPEN, desk.step)
        assertTrue(before > 0.98f)
        assertNull(desk.pose())
    }

    @Test
    fun aTouchOpensAtOnce() {
        val desk = ScrollDesk()
        desk.run(0.3f)
        desk.skip()
        assertEquals(DeskStep.OPEN, desk.step)
        assertEquals(0, desk.finished)
    }

    @Test
    fun onlyAStampedScrollJoinsTheFinishedOnesAlsoWhenHurried() {
        val desk = open()
        assertTrue(desk.stamp())
        desk.run(DeskStep.STAMPED.seconds + DeskStep.ROLLING.seconds + DeskStep.LEAVING.seconds + 0.2f)
        assertEquals(DeskStep.OPENING, desk.step)
        assertEquals(1, desk.finished)
        desk.skip()
        assertTrue(desk.stamp())
        desk.skip()
        assertEquals(2, desk.finished)
        assertTrue(desk.putAway())
        desk.skip()
        assertEquals(2, desk.finished)
    }

    @Test
    fun nothingLeavesWhileAnotherIsUnderWay() {
        val desk = ScrollDesk()
        assertFalse(desk.stamp())
        assertFalse(desk.putAway())
    }

    @Test
    fun finishedScrollsStayOnTheTableClearOfTheSheetAndTheOldestCrowd() {
        for (n in listOf(1, DeskLayout.ROOM, DeskLayout.ROOM + 1, 9 + Random.nextInt(40))) {
            val xs = (0 until n).map { DeskLayout.finishedSlot(it, n).x }
            for (i in 1 until n) assertTrue("in order n=$n", xs[i] > xs[i - 1])
            assertTrue("beside the sheet n=$n", xs.first() - DeskLayout.ROLL_R > ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f)
            assertTrue("on the table n=$n", xs.last() + DeskLayout.ROLL_R < DeskLayout.TABLE_HALF_W)
            if (n > DeskLayout.ROOM) assertTrue("older closer n=$n", xs[1] - xs[0] < xs[n - 1] - xs[n - 2])
        }
    }

    @Test
    fun onlyTheSealInHandStampsAndADoubleTapKeepsItThere() {
        assertFalse(SheetSeal().stamps)
        val taken = SheetSeal().touched(1_000)
        assertTrue(taken.stamps)
        assertTrue("double tap", taken.touched(1_200).stamps)
        assertFalse("put back", taken.touched(2_000).stamps)
        assertFalse("only once", taken.copy(at = PaperSpot(0.5f, 0.5f)).stamps)
    }

    @Test
    fun theSheetStaysWhenNoPictureOfItCanBeMade() {
        val desk = open()
        assertFalse(desk.stamp { false })
        assertFalse(desk.putAway { false })
        assertEquals(DeskStep.OPEN, desk.step)
        assertTrue(desk.stamp { true })
        desk.skip()
        assertEquals(1, desk.finished)
    }

    @Test
    fun theNextScrollComesDownAmongTheShownOnes() {
        for (finished in 0..60) {
            val n = minOf(finished + 1, DeskLayout.SHOWN)
            assertEquals(DeskLayout.finishedSlot(n - 1, n), DeskLayout.arrivalSlot(finished))
        }
    }

    @Test
    fun theStoryDrawsItselfStrokeByStroke() {
        val random = Random(System.nanoTime())
        val strokes = List(2 + random.nextInt(5)) { i ->
            InkStroke(id = i.toLong(), points = List(2 + random.nextInt(30)) { PaperPoint(it * 0.001f, 0f) })
        }
        var before = 0
        for (step in 0..20) {
            val shown = storyReveal(strokes, step / 20f)
            val count = shown.sumOf { it.points.size }
            assertTrue(count >= before)
            before = count
            for (i in 0 until shown.lastIndex) assertEquals("whole before the next begins", strokes[i], shown[i])
        }
        assertEquals(strokes, storyReveal(strokes, 1f))
        assertTrue(storyReveal(strokes, 0f).isEmpty())
    }
}
