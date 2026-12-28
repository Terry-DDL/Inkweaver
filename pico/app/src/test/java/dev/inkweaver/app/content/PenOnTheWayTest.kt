package dev.inkweaver.app.content

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PenOnTheWayTest {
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
        val random = Random(System.nanoTime())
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
}
