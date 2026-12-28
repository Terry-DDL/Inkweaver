package dev.inkweaver.app.content

import dev.inkweaver.app.TestSeed
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PenOnTheWayTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    @Test
    fun thePanelStandsReadyWhileASheetOpensAndComesBack() {
        for (step in DeskStep.entries) assertNotEquals("$step", SheetPanel.AWAY, sheetPanel(step, false, 0f, false, false))
        assertEquals(SheetPanel.UNSEEN, sheetPanel(DeskStep.OPENING, false, 0f, false, false))
        assertEquals(SheetPanel.UNSEEN, sheetPanel(DeskStep.OPEN, true, 0.3f, comingBack = true, drawnSince = false))
        assertEquals(SheetPanel.SHOWN, sheetPanel(DeskStep.OPEN, true, 0.3f, comingBack = true, drawnSince = true))
        assertEquals("not while the world stands", SheetPanel.AWAY, sheetPanel(DeskStep.OPEN, true, 1f, true, false))
    }

    @Test
    fun strokesAcrossTheOpeningAreWholeAndCanBeWashed() {
        val random = Random(TestSeed.value)
        val ink = FreeInkState()
        val desk = ScrollDesk()
        repeat(random.nextInt(60)) { desk.tick(1f / 60f) }
        val starts = (0 until 3).map { i ->
            val from = PaperPoint(random.nextFloat() * 0.5f - 0.25f, i * 0.05f)
            ink.beginStroke(from)
            desk.skip()
            ink.appendStrokePoint(PaperPoint(from.x + 0.1f, from.y))
            ink.endStroke()
            from
        }
        assertEquals(starts, ink.captureEntrySnapshot().strokes.map { it.points.first() })
        ink.washLast()
        assertEquals(2, ink.strokes.size)
    }

    @Test
    fun aPenDownWhileTheOldSheetRollsAwayTakesTheBlankOne() {
        val desk = ScrollDesk()
        desk.skip()
        val drawn = SheetKept(listOf(InkStroke(id = 1L, points = listOf(PaperPoint(0f, 0f), PaperPoint(0.1f, 0.1f)))))
        assertTrue(desk.take(null, drawn))
        desk.tick(0.02f)
        assertTrue(desk.blankComing)
        desk.hurry()
        assertEquals(DeskStep.OPEN, desk.step)
        assertEquals("the old one still lies on the desk", 1, desk.shelf.size)
    }
}
