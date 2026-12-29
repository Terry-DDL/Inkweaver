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

    @Test fun theFloatingLinesAreHomeBeforeTheSheetShowsItsOwn() {
        // Over the whole way back: wherever both can be seen, they lie on each other.
        val timeline = inWorld()
        timeline.onReturn(false)
        var both = 0
        repeat(400) {
            timeline.tick(1f / 90f)
            val fade = timeline.returnFade
            if (timeline.phase != EnterWorldTimeline.Phase.RETURNING || fade < 0.05f || timeline.paperOpacity < 0.05f) return@repeat
            both++
            for (s in listOf(5f, 6f, 7.3f, 20f, 61f)) {
                val home = PaperProxyOverlay.settled(fade)
                assertTrue("rise, sheet ${timeline.paperOpacity}", HeartLines.risen(s, home) < 0.002f)
                assertTrue("size, sheet ${timeline.paperOpacity}", HeartLines.grown(s, home) < 0.004f)
            }
        }
        assertTrue("both are seen at some time", both > 0)
        // At the start of the way they still float where they hung.
        assertEquals(HeartLines.risen(20f, 0f), HeartLines.risen(20f, PaperProxyOverlay.settled(1f)), 0f)
    }

    @Test fun aFaintDeskCutsNothingOfTheWorldAway() {
        for (silk in listOf(false, true)) {
            val timeline = inWorld()
            timeline.onReturn(silk)
            var faint = 0
            repeat(600) {
                timeline.tick(1f / 90f)
                if (timeline.worldOpacity > 0.005f) {
                    faint++
                    assertTrue("desk ${timeline.paperOpacity} over world ${timeline.worldOpacity}", !PaperDeskProp.writesDepth(timeline.paperOpacity))
                }
            }
            assertTrue("the world is seen for a while", faint > 0)
            assertTrue("the desk is solid in the end", PaperDeskProp.writesDepth(timeline.paperOpacity))
        }
    }
}
