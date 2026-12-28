package dev.inkweaver.app.content

import dev.inkweaver.app.TestSeed
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollDeskTest {
    @get:org.junit.Rule val seedSaid = TestSeed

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
        assertEquals(0, desk.shelf.size)
    }

    @Test
    fun aStampedScrollJoinsTheFinishedOnesAlsoWhenHurried() {
        val desk = open()
        assertTrue(desk.stamp(drawn()))
        desk.run(DeskStep.STAMPED.seconds + DeskStep.ROLLING.seconds + DeskStep.LEAVING.seconds + 0.2f)
        assertEquals(DeskStep.OPENING, desk.step)
        assertEquals(1, desk.shelf.size)
        desk.skip()
        assertTrue(desk.stamp(drawn()))
        desk.skip()
        assertEquals(2, desk.shelf.size)
    }

    @Test
    fun aTouchedScrollTakesTwoAndAHalfSecondsAndNothingElseIsHeededMeanwhile() {
        val desk = open()
        assertTrue(desk.take(null, drawn(sealed = false)))
        var seconds = 0f
        while (desk.step != DeskStep.OPEN) {
            assertFalse(desk.take(null, drawn()))
            desk.skip()
            desk.tick(1f / 60f)
            seconds += 1f / 60f
            assertTrue(seconds < 4f)
        }
        assertEquals(2.5f, seconds, 0.2f)
        val begun = desk.shelf.single()
        assertFalse("without a seal", begun.kept.sealed)
        assertTrue(desk.take(begun.id, SheetKept()))
        desk.run(3f)
        assertEquals(begun, desk.incoming)
        assertTrue("an empty sheet goes back to the blank pile", desk.shelf.isEmpty())
        assertFalse("a blank one is open already", open().take(null, SheetKept()))
    }

    @Test
    fun onlyTheOldestFinishedOneIsEverLetGo() {
        val desk = open()
        assertTrue(desk.take(null, drawn(sealed = false)))
        desk.run(3f)
        val begun = desk.shelf.single()
        val finished = DeskLayout.FINISHED + 1 + kotlin.random.Random(TestSeed.value).nextInt(10)
        repeat(finished) { assertTrue(desk.take(null, drawn())); desk.run(3f) }
        assertEquals(DeskLayout.FINISHED, desk.shelf.count { it.kept.sealed })
        assertTrue(begun in desk.shelf)
    }

    @Test
    fun noDrawingIsLostInAnyOrderOfTouches() {
        val seed = TestSeed.value
        repeat(200) { order -> Visit(Random(seed + order), "seed=${seed + order}").run() }
    }

    /** One random order of everything a person can do at the desk, on the real flow without the room. */
    private class Visit(private val random: Random, private val name: String) {
        private val ink = FreeInkState()
        private val flow = DeskFlow(
            ink,
            object : DeskStage {
                override fun picture(sheet: SheetKept) = random.nextInt(20) != 0
                override fun show(desk: ScrollDesk) = Unit
                override fun lift(pointed: Int?, dtSec: Float) = Unit
                override fun log(line: String) = Unit
            },
        ) {}
        /** Every line drawn and not washed off, and those that carried a second seal when last seen. */
        private val drawn = HashSet<Long>()
        private val sealedLines = HashSet<Long>()
        private var inWorld = false

        fun run() {
            flow.start()
            repeat(150) {
                act()
                check()
            }
            if (inWorld) leave(ending = false)
            pass(30f)
            check()
        }

        private fun act() {
            val there = flow.sheetThere && !flow.ended && !inWorld
            when (random.nextInt(11)) {
                0, 1 -> if (!inWorld) flow.take(if (random.nextBoolean()) flow.shelf.randomOrNull(random)?.id else null)
                2, 3 -> if (there) draw()
                9 -> if (!inWorld && sheetPanel(flow.step, false, 0f, false, false, flow.swift) == SheetPanel.UNSEEN && !flow.ended) {
                    // The pen lands on a sheet that is still on its way.
                    assertTrue(name, ink.beginStroke(PaperPoint(random.nextFloat() - 0.5f, 0f)))
                    flow.penDown()
                    drawn += ink.activeStroke!!.id
                    ink.endStroke()
                    assertEquals(name, DeskStep.OPEN, flow.step)
                }
                4 -> if (!inWorld && flow.mayEnter) {
                    flow.mark(SealMark(PaperSpot(0.9f, 0.8f), SealKind.FIRST))
                    assertTrue(name, flow.depart())
                    inWorld = true
                }
                5 -> if (inWorld) leave(ending = true)
                6 -> if (inWorld) leave(ending = false)
                7 -> if (!inWorld) flow.wash().also { if (it) drawn -= flow.washed!!.id }
                8 -> if (!inWorld && flow.ended) flow.skip()
                else -> pass(random.nextFloat() * 4f)
            }
        }

        private fun draw() {
            val x = random.nextFloat() - 0.5f
            assertTrue(name, ink.beginStroke(PaperPoint(x * 0.5f, 0f)))
            ink.appendStrokePoint(PaperPoint(x * 0.5f, 0.1f))
            // Sometimes the pen is still down when the next thing is touched.
            drawn += ink.activeStroke!!.id
            if (random.nextInt(4) != 0) ink.endStroke()
        }

        private fun leave(ending: Boolean) {
            val again = flow.revisit
            val revision = ink.revision
            if (ending) flow.end()
            flow.returned()
            inWorld = false
            if (ending && !again) {
                assertFalse("not before its story is there $name", flow.take(null))
                flow.tell(emptyList(), revision)
                flow.hold(SealMark(PaperSpot(0.1f, 0.8f), SealKind.SECOND))
            }
        }

        private fun pass(seconds: Float) {
            var t = 0f
            while (t < seconds) { flow.advance(0.05f); t += 0.05f }
        }

        private fun check() {
            val open = ink.strokes + listOfNotNull(ink.activeStroke)
            val sealed = flow.shelf.filter { it.kept.sealed }
            sealed.forEach { one -> sealedLines += one.kept.strokes.map { it.id } }
            if (flow.marks.any { it.kind == SealKind.SECOND }) sealedLines += open.map { it.id }
            // While a sheet is on its way it is neither on the paper nor yet on the desk.
            if (flow.step != DeskStep.OPEN) return
            val held = (open + flow.shelf.flatMap { it.kept.strokes }).map { it.id }
            assertEquals("no line twice $name", held.size, held.toSet().size)
            val lost = drawn - held.toSet()
            assertTrue("lost $lost $name", lost.all { it in sealedLines })
            if (lost.isNotEmpty()) assertTrue("let go before the desk is full $name", sealed.size >= DeskLayout.FINISHED - 1)
        }
    }

    private var line = 0L
    private fun drawn(sealed: Boolean = true) = SheetKept(
        strokes = listOf(InkStroke(id = ++line, points = listOf(PaperPoint(0f, 0f)))),
        marks = if (sealed) listOf(SealMark(PaperSpot(0.5f, 0.5f), SealKind.SECOND)) else emptyList(),
    )

    @Test
    fun nothingLeavesWhileAnotherIsUnderWay() {
        val desk = ScrollDesk()
        assertFalse(desk.stamp(drawn()))
        assertFalse(desk.take(null, drawn()))
    }

    @Test
    fun finishedScrollsStayOnTheTableClearOfTheSheetAndTheOldestCrowd() {
        for (n in listOf(1, DeskLayout.ROOM, DeskLayout.ROOM + 1, 9 + kotlin.random.Random(TestSeed.value).nextInt(40))) {
            val xs = (0 until n).map { DeskLayout.finishedSlot(it, n).x }
            for (i in 1 until n) assertTrue("in order n=$n", xs[i] > xs[i - 1])
            assertTrue("beside the sheet n=$n", xs.first() - DeskLayout.ROLL_R > ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f)
            assertTrue("on the table n=$n", xs.last() + DeskLayout.ROLL_R < DeskLayout.TABLE_HALF_W)
            if (n > DeskLayout.ROOM) assertTrue("older closer n=$n", xs[1] - xs[0] < xs[n - 1] - xs[n - 2])
        }
    }

    @Test
    fun theSheetStaysWhenNoPictureOfItCanBeMade() {
        val desk = open()
        assertFalse(desk.stamp(drawn()) { false })
        assertFalse(desk.take(null, drawn()) { false })
        assertEquals(DeskStep.OPEN, desk.step)
        assertTrue(desk.stamp(drawn()) { true })
        desk.skip()
        assertEquals(1, desk.shelf.count { it.kept.sealed })
    }

    @Test
    fun everyScrollCanBeTouchedOnOnePanel() {
        val slots = (0 until DeskLayout.ROOM).map { DeskLayout.finishedSlot(it, DeskLayout.ROOM) }
        val pads = slots.map { DeskLayout.padOver(it) }
        for (i in 1 until pads.size) assertTrue("apart $i", pads[i].left >= pads[i - 1].right - 0.002f)
        val bottomOfPaper = -ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.5f + 0.08f
        for (pad in pads) {
            assertTrue("big enough to pinch ${pad.high}", pad.high > 0.1f)
            assertTrue("below the canvas or beside the sheet", pad.top < bottomOfPaper || pad.left > ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f)
        }
    }

    @Test
    fun theStoryDrawsItselfStrokeByStroke() {
        val random = Random(TestSeed.value)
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
