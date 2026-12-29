package dev.inkweaver.app.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnterWorldTimelineTest {

    private fun advance(t: EnterWorldTimeline, seconds: Float, step: Float = 0.02f) {
        var remaining = seconds
        while (remaining > 1e-5f) {
            val dt = minOf(step, remaining)
            t.tick(dt)
            remaining -= dt
        }
    }

    @Test
    fun theSheetStaysAndThePaperWindsUntilTheWorldIsReady() {
        for (load in listOf(0f, 1f, 7f)) {
            val tl = EnterWorldTimeline()
            tl.onEnter()
            val gen = tl.generation
            advance(tl, 0.1f)
            assertTrue("not struck", tl.waySec > 0.05f)
            advance(tl, load)
            assertEquals(0f, tl.worldOpacity, 0f)
            assertEquals(EnterWorldTimeline.deskLeft(tl.waySec), tl.paperOpacity, 1e-6f)
            assertEquals(1f, tl.windOpacity, 0f)
            assertTrue(tl.onWorldUploaded(gen))
            advance(tl, maxOf(0f, EnterWorldTimeline.OPEN_SECONDS - load) + EnterWorldTimeline.BLOOM_SECONDS + 0.2f)
            assertEquals(1f, tl.worldOpacity, 0f)
            assertEquals(0f, tl.paperOpacity, 0f)
        }
    }

    @Test
    fun anAnswerBeforeTheOwnWorldIsDrawnStillTakesItsPlace() {
        // The own world is up at once, when cached, or only after the first turns.
        for (uploaded in listOf(0f, EnterWorldTimeline.OPEN_SECONDS + 0.5f)) {
            val tl = EnterWorldTimeline()
            tl.onEnter(waitForAi = true)
            advance(tl, uploaded)
            assertTrue(tl.onWorldUploaded(tl.generation))
            advance(tl, maxOf(0f, EnterWorldTimeline.OPEN_SECONDS - uploaded) + 0.2f)
            assertTrue("drawn already", tl.worldOpacity <= EnterWorldTimeline.SEEN_OPACITY)
            assertTrue("upload=$uploaded", tl.takeBack())
            assertEquals(0f, tl.worldOpacity, 0f)
            assertEquals(0f, tl.revealSec, 0f)
        }
        // The answer comes while the own world is still going up.
        val tl = EnterWorldTimeline()
        tl.onEnter(waitForAi = true)
        advance(tl, EnterWorldTimeline.OPEN_SECONDS + 0.2f)
        assertTrue(tl.takeBack())
    }

    @Test
    fun aDrawnOwnWorldIsNotGivenUp() {
        val tl = EnterWorldTimeline()
        tl.onEnter()
        assertTrue(tl.onWorldUploaded(tl.generation))
        advance(tl, EnterWorldTimeline.OPEN_SECONDS + 0.6f)
        assertTrue(tl.worldOpacity > EnterWorldTimeline.SEEN_OPACITY)
        assertFalse(tl.takeBack())
    }

    @Test
    fun aReadyWorldOpensInItsColoursAfterTheFirstTurns() {
        val tl = EnterWorldTimeline()
        tl.onEnter()
        assertTrue(tl.onWorldUploaded(tl.generation))
        advance(tl, EnterWorldTimeline.OPEN_SECONDS - 0.2f)
        assertEquals(EnterWorldTimeline.Phase.FADING_IN, tl.phase)
        assertEquals(0f, tl.worldOpacity, 0f)
        advance(tl, 0.2f + 0.5f * EnterWorldTimeline.BLOOM_SECONDS)
        assertEquals(EnterWorldTimeline.Phase.BLOOMING, tl.phase)
        assertEquals(0.5f, tl.opening, 0.06f)
        assertEquals(tl.opening, tl.bloomProgress, 0f)
        assertEquals(0.5f, tl.worldOpacity, 0.1f)
        assertTrue(tl.windOpacity in 0.1f..0.9f)
        advance(tl, 0.5f * EnterWorldTimeline.BLOOM_SECONDS + 0.2f)
        assertEquals(EnterWorldTimeline.Phase.STEADY, tl.phase)
        assertEquals(1f, tl.opening, 0f)
        assertEquals(0f, tl.windOpacity, 0f)
    }

    @Test
    fun theWayBackFromAWorldStillOpeningFadesWhatIsOpenWithoutACut() {
        val tl = EnterWorldTimeline()
        tl.onEnter()
        assertTrue(tl.onWorldUploaded(tl.generation))
        advance(tl, EnterWorldTimeline.OPEN_SECONDS + 0.5f * EnterWorldTimeline.BLOOM_SECONDS)
        val opening = tl.opening
        tl.onReturn()
        var solid = tl.openSolid
        while (tl.phase == EnterWorldTimeline.Phase.RETURNING) {
            tl.tick(EnterWorldTimeline.MAX_RETURN_STEP_SECONDS)
            if (tl.phase != EnterWorldTimeline.Phase.RETURNING) break
            assertEquals("nothing more opens", opening, tl.opening, 0f)
            assertTrue(tl.openSolid <= solid && solid - tl.openSolid < 0.08f)
            solid = tl.openSolid
        }
        assertEquals(1f, tl.opening, 0f); assertEquals(1f, tl.openSolid, 0f)
    }

    @Test
    fun returnDuringBuildFadeOrBloomCancelsAndAllowsImmediateReenter() {
        val tl = EnterWorldTimeline()
        tl.onEnter()
        val staleGen = tl.generation
        advance(tl, 0.30f)

        // Leave during build: stale upload must be rejected, and ink wait halo must clear immediately.
        tl.onReturn()
        assertEquals(0f, tl.inkWaitProgress, 1e-4f)
        assertFalse(tl.onWorldUploaded(staleGen))
        assertEquals(EnterWorldTimeline.Phase.RETURNING, tl.phase)

        advance(tl, EnterWorldTimeline.RETURN_SECONDS + 0.1f, step = EnterWorldTimeline.MAX_RETURN_STEP_SECONDS)
        assertEquals(EnterWorldTimeline.Phase.PAPER, tl.phase)
        assertEquals(0f, tl.worldOpacity, 1e-4f)
        assertEquals(1f, tl.paperOpacity, 1e-4f)
        assertEquals(0f, tl.inkWaitProgress, 1e-4f)

        // Re-enter immediately, complete upload & fade, reach mid-bloom (~2.9 s in 7.0 s), then return early.
        tl.onEnter()
        val gen2 = tl.generation
        assertTrue(tl.onWorldUploaded(gen2))
        advance(tl, EnterWorldTimeline.WAY_IN_SECONDS + 0.4f * EnterWorldTimeline.BLOOM_SECONDS)
        assertEquals(EnterWorldTimeline.Phase.BLOOMING, tl.phase)
        assertTrue(tl.bloomProgress in 0.35f..0.45f)

        tl.onReturn()
        assertEquals(EnterWorldTimeline.Phase.RETURNING, tl.phase)
        // Simulate a 0.5 s stall during Return: animation must advance by at most one 1/60 s frame.
        tl.tick(0.5f)
        assertEquals(EnterWorldTimeline.Phase.RETURNING, tl.phase)
        assertTrue("Expected stalled Return step to stay small, got ${tl.bloomProgress}", tl.bloomProgress > 0.3f)

        advance(tl, EnterWorldTimeline.RETURN_SECONDS + 0.1f, step = EnterWorldTimeline.MAX_RETURN_STEP_SECONDS)
        assertEquals(EnterWorldTimeline.Phase.PAPER, tl.phase)
        assertEquals(0f, tl.bloomProgress, 1e-4f)
        assertEquals(0f, tl.worldOpacity, 1e-4f)
    }

    @Test
    fun enterIsDisabledOnEmptyPaperAndEnabledWithAtLeastOneStroke() {
        assertFalse(canEnterWorld(emptyList()))
        val stroke = InkStroke(id = 1L, points = listOf(PaperPoint(0f, 0f), PaperPoint(0.1f, 0.1f)))
        assertTrue(canEnterWorld(listOf(stroke)))
    }

    private fun steady() = EnterWorldTimeline().also {
        it.onEnter()
        it.onWorldUploaded(it.generation)
        advance(it, EnterWorldTimeline.WAY_IN_SECONDS + EnterWorldTimeline.BLOOM_SECONDS + 0.4f)
        assertEquals(EnterWorldTimeline.Phase.STEADY, it.phase)
    }

    @Test
    fun aChangeOfAStandingWorldStaysInAllItsColours() {
        val tl = steady()
        assertTrue(tl.onChange(tl.generation))
        var seconds = 0f; var lastHandover = 0f
        while (tl.phase != EnterWorldTimeline.Phase.STEADY) {
            tl.tick(0.02f); seconds += 0.02f
            assertEquals("the world never leaves", 1f, tl.worldOpacity, 0f); assertEquals(1f, tl.swellScaleZ, 1e-3f); assertTrue(tl.isUploaded)
            assertEquals("never back to ink", 1f, tl.bloomProgress, 0f)
            if (tl.handover > 0f) { assertTrue(tl.inColour); assertTrue(tl.handover > lastHandover); lastHandover = tl.handover }
        }
        assertTrue("took $seconds s", seconds in (EnterWorldTimeline.COLOUR_HANDOVER_SECONDS - 0.1f)..(EnterWorldTimeline.COLOUR_HANDOVER_SECONDS + 0.2f))
        assertEquals(1f, tl.bloomProgress, 0f); assertEquals(0f, tl.handover, 0f)
    }

    @Test
    fun aChangeStartsOnlyFromAStandingWorldOfTheSameEntry() {
        val tl = EnterWorldTimeline()
        assertFalse(tl.onChange(tl.generation)); tl.onEnter(); assertFalse(tl.onChange(tl.generation))
        tl.onWorldUploaded(tl.generation); advance(tl, EnterWorldTimeline.WAY_IN_SECONDS + 1.5f); assertFalse("still blooming", tl.onChange(tl.generation))
        advance(tl, EnterWorldTimeline.BLOOM_SECONDS + 1f); assertFalse("another entry", tl.onChange(tl.generation - 1))
        assertTrue(tl.onChange(tl.generation)); assertFalse("twice", tl.onChange(tl.generation))
    }

    @Test
    fun anAbandonedChangeGetsItsColoursBackFromWhereTheyAre() {
        for (at in listOf(0.1f, 0.8f, 2.2f, 4.0f, 6.2f)) {
            val tl = steady(); tl.onChange(tl.generation); advance(tl, at)
            val p = tl.bloomProgress
            tl.abandonChange()
            assertEquals(0f, tl.handover, 0f); assertFalse(tl.isChanging)
            tl.tick(0.02f); assertEquals(p, tl.bloomProgress, 0.02f)
            advance(tl, EnterWorldTimeline.BLOOM_SECONDS + 0.2f); assertEquals(EnterWorldTimeline.Phase.STEADY, tl.phase)
        }
        steady().let { it.abandonChange(); assertEquals(EnterWorldTimeline.Phase.STEADY, it.phase) }
    }

    @Test
    fun returnAtAnyMomentOfAChangeKeepsWhatIsInViewUntilThePaperIsBack() {
        for (at in listOf(0.02f, 0.7f, 1.4f, 2.1f, 2.86f, 3.5f)) {
            val tl = steady(); val gen = tl.generation; tl.onChange(gen); advance(tl, at)
            val handover = tl.handover
            tl.onReturn(); assertEquals("nothing jumps", 1f, tl.worldOpacity, 0f)
            while (tl.phase == EnterWorldTimeline.Phase.RETURNING) { if (tl.worldOpacity > 0f) assertEquals(handover, tl.handover, 0f); tl.tick(0.02f) }
            assertEquals(EnterWorldTimeline.Phase.PAPER, tl.phase); assertEquals(0f, tl.handover, 0f)
            assertFalse("the old entry is over", tl.onChange(gen))
            tl.onEnter(); assertTrue(tl.onWorldUploaded(tl.generation)); assertEquals(0f, tl.handover, 0f)
        }
    }
}
