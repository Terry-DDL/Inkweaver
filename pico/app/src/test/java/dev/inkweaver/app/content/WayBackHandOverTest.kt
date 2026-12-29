package dev.inkweaver.app.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The painted sheet hands over to the live panel on the way back (IW-445). */
class WayBackHandOverTest {
    private fun inWorld() = EnterWorldTimeline().apply {
        onEnter()
        onWorldUploaded(generation)
        repeat(1000) { tick(0.05f) }
    }

    @Test
    fun thePanelComesOnlyBehindAWholePaintedSheet() {
        for (silk in listOf(false, true)) for (step in listOf(DeskStep.OPEN, DeskStep.STAMPED)) {
            val timeline = inWorld()
            timeline.onReturn(silk)
            var came = false
            while (timeline.phase == EnterWorldTimeline.Phase.RETURNING) {
                timeline.tick(1f / 60f)
                val desk = timeline.paperOpacity
                val panel = sheetPanel(
                    step, true, timeline.worldOpacity,
                    comingBack = PaperProxyOverlay.sheetWhole(desk), drawnSince = false,
                )
                if (timeline.phase != EnterWorldTimeline.Phase.RETURNING || panel == SheetPanel.AWAY) continue
                came = true
                assertTrue("silk=$silk an unseen panel behind a see-through sheet: $desk", desk >= 0.999f)
            }
            assertTrue("silk=$silk the panel is in its place before the way ends", came)
        }
    }

    @Test
    fun thereIsNoMomentWithoutASheet() {
        // The last frame of the way, the frames until the panel is seen, and after.
        assertEquals("on the way", 1f, PaperProxyOverlay.paintedShare(active = true, held = false, shown = false, share = 1f), 0f)
        assertEquals("until the panel is seen", 1f, PaperProxyOverlay.paintedShare(active = false, held = true, shown = true, share = 1f), 0f)
        assertEquals("then the panel alone", 0f, PaperProxyOverlay.paintedShare(active = false, held = false, shown = true, share = 1f), 0f)
        assertEquals("no sheet where none belongs", 0f, PaperProxyOverlay.paintedShare(active = false, held = true, shown = false, share = 1f), 0f)
    }
}
