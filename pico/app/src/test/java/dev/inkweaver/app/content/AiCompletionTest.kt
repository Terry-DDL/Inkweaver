package dev.inkweaver.app.content

import dev.inkweaver.app.ai.AiResult
import dev.inkweaver.app.ai.resource
import dev.inkweaver.app.content.EnterWorldTimeline.Phase
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.parsed
import dev.inkweaver.app.paint.UploadTask
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The life of a second world, driven frame by frame like the stage does it, with a stage that only keeps count. */
class AiCompletionTest {
    private val cat = parsed(resource("answer-cat.json"))

    /** Counts what is alive, so that nothing can leak or be released twice. */
    private inner class Stage(val built: Boolean = true, val uploads: Int = 3, val faultAt: Int = -1, val commitFails: Boolean = false, val dropFails: Boolean = false) : SecondWorld<String> {
        var pictures = 0; var worlds = 0; var committed = false; var drops = 0
        val gate = CompletableDeferred<Unit>()

        override suspend fun prepare(design: FormDesign): String? { gate.await(); return if (built) "scene".also { pictures++ } else null }
        override fun mount(scene: String): ArrayDeque<UploadTask> {
            worlds++
            return ArrayDeque(List(uploads) { n -> UploadTask("$n") { if (n == faultAt) error("private words"); if (n == uploads - 1) pictures-- } })
        }
        override fun commit() { if (commitFails) error("bind"); committed = true }
        override fun drop() { drops++; if (dropFails) error("drop"); if (worlds > 0) worlds-- }
        override fun free(scene: String) { pictures-- }
    }

    private inner class Run(val stage: Stage) {
        val timeline = EnterWorldTimeline().also { it.onEnter() }
        val answer = CompletableDeferred<AiResult>()
        val log = ArrayList<String>()
        val ai = AiCompletion(timeline, stage, { answer.await() }, { it.removeFirst().run() }, log::add)

        fun frames(n: Int) = repeat(n) { timeline.tick(0.05f); ai.frame() }

        fun until(what: String, limit: Int = 400, done: () -> Boolean) {
            repeat(limit) { if (done()) return; frames(1) }
            throw AssertionError("never $what: ${timeline.phase} $log")
        }

        fun standing() { timeline.onWorldUploaded(timeline.generation); until("steady") { timeline.phase == Phase.STEADY } }
    }

    private fun run(stage: Stage = Stage(), block: suspend Run.(Job) -> Unit) = runBlocking {
        // Unconfined, so that an answer is handled at once on this thread, as on the main thread of the stage.
        val r = Run(stage)
        val asking = launch(Dispatchers.Unconfined) { r.ai.ask() }
        r.block(asking)
        asking.cancel()
    }

    @Test
    fun anAnswerBecomesTheWorldThatStands() = run { _ ->
        standing()
        assertTrue(ai.isPainting)
        answer.complete(AiResult.Designed(cat)); frames(5)
        assertTrue("still being built", ai.isPainting); assertEquals(0, stage.worlds)
        stage.gate.complete(Unit)
        until("changes") { timeline.phase == Phase.HANDING_OVER }
        assertTrue("a standing world changes in colour", timeline.inColour)
        assertEquals(1f, timeline.bloomProgress, 0f)
        assertFalse("the sign ends with the change", ai.isPainting)
        assertNull("the name waits", ai.shown); assertFalse(stage.committed)
        until("stands") { timeline.phase == Phase.STEADY }
        assertEquals("it never went back to ink", 1f, timeline.bloomProgress, 0f)
        assertTrue(stage.committed)
        assertSame(cat, ai.shown)
        standing(); frames(50)
        assertEquals(listOf(0, 1, 0), listOf(stage.pictures, stage.worlds, stage.drops))
        assertEquals(listOf("ai_answered", "ai_change_start"), log)
    }

    @Test
    fun anEarlyAnswerWaitsUntilTheFirstWorldHasAllItsColours() = run { _ ->
        answer.complete(AiResult.Designed(cat)); stage.gate.complete(Unit)
        frames(20)
        assertEquals("nothing is uploaded while the first world is", 0, stage.worlds)
        timeline.onWorldUploaded(timeline.generation)
        while (timeline.phase != Phase.STEADY) { assertEquals(0, stage.worlds); frames(1) }
        until("changes") { timeline.isChanging }
    }

    @Test
    fun everyKindOfNoAnswerBringsTheBeingOfTheDevice() {
        for (reason in AiResult.Reason.entries) runBlocking {
            val stage = Stage().also { it.gate.complete(Unit) }
            val timeline = EnterWorldTimeline().also { it.onEnter(); it.waitForAi = true }
            val ai = AiCompletion(timeline, stage, { AiResult.Unavailable(reason) }, { it.removeFirst().run() }, {}, { cat })
            ai.ask()
            timeline.onWorldUploaded(timeline.generation)
            repeat(400) { timeline.tick(0.05f); ai.frame() }
            assertSame("$reason", cat, ai.shown)
            assertEquals("$reason", Phase.STEADY, timeline.phase)
        }
    }

    @Test
    fun everyKindOfNoAnswerKeepsTheOwnWorldAndSaysWhyOnce() {
        for (reason in AiResult.Reason.entries) run { _ ->
            standing()
            answer.complete(AiResult.Unavailable(reason)); frames(200)
            assertEquals(Phase.STEADY, timeline.phase)
            assertFalse(ai.isPainting); assertNull(ai.shown); assertEquals(0, stage.worlds)
            assertEquals(listOf("ai_unavailable reason=$reason"), log)
        }
    }

    @Test
    fun aDesignThatCannotBeBuiltKeepsTheOwnWorld() = run(Stage(built = false)) { _ ->
        standing(); answer.complete(AiResult.Designed(cat)); stage.gate.complete(Unit); frames(200)
        assertEquals(Phase.STEADY, timeline.phase); assertFalse(ai.isPainting)
        assertEquals(listOf("ai_answered", "ai_unavailable reason=NOT_BUILT"), log)
    }

    @Test
    fun aFaultInAnyUploadGivesEverythingBack() {
        for (n in 0..2) run(Stage(faultAt = n)) { _ ->
            standing(); answer.complete(AiResult.Designed(cat)); stage.gate.complete(Unit); frames(200)
            assertEquals(Phase.STEADY, timeline.phase)
            assertEquals("fault at $n", listOf(0, 0, 1), listOf(stage.pictures, stage.worlds, stage.drops))
            assertEquals("no private words in the log", "world_build_failed stage=ai_change error=IllegalStateException", log.last())
            assertEquals(2, log.size); assertFalse(ai.isPainting)
        }
    }

    @Test
    fun aFaultAtTheEndOfTheChangeStaysOutOfTheFirstWorld() = run(Stage(commitFails = true, dropFails = true)) { _ ->
        standing(); answer.complete(AiResult.Designed(cat)); stage.gate.complete(Unit)
        until("fails") { log.any { "ai_change " in it } }
        assertTrue("the other fault is logged, not thrown", log.last().startsWith("world_build_failed stage=ai_drop"))
        until("steady") { timeline.phase == Phase.STEADY }
        assertNull(ai.shown); assertEquals(1, stage.drops)
    }

    @Test
    fun cancellingInAnyStepFreesTheSceneOnceAndNothingFollows() {
        // At every frame from the answer until after the change: the way of Return, Reset and a closing stage.
        for (at in 0..160 step 3) run { asking ->
            standing(); answer.complete(AiResult.Designed(cat)); if (at % 2 == 0) stage.gate.complete(Unit)
            frames(at)
            val mounted = stage.worlds; val committed = stage.committed; val lines = log.size
            ai.cancel(); asking.cancel()
            assertEquals("at $at", 0, stage.pictures)
            timeline.onReturn(); stage.gate.complete(Unit); frames(200)
            assertEquals("the stage releases what is mounted", listOf(0, mounted, 0), listOf(stage.pictures, stage.worlds, stage.drops))
            assertEquals(committed, stage.committed); assertEquals(lines, log.size)
            assertEquals(Phase.PAPER, timeline.phase); assertFalse(ai.isPainting)
        }
    }

    @Test
    fun anAnswerOrASceneThatComesTooLateDoesNothing() {
        run { _ ->
            standing(); ai.cancel(); answer.complete(AiResult.Designed(cat)); stage.gate.complete(Unit); frames(50)
            assertEquals(listOf(0, 0), listOf(stage.pictures, stage.worlds)); assertTrue(log.isEmpty())
        }
        run { _ ->
            standing(); answer.complete(AiResult.Designed(cat)); ai.cancel(); stage.gate.complete(Unit); frames(50)
            assertEquals("the late scene is freed", listOf(0, 0), listOf(stage.pictures, stage.worlds)); assertEquals(Phase.STEADY, timeline.phase)
        }
    }

    @Test
    fun aSecondWorldOfAnOlderEntryNeverStartsAChange() = run { _ ->
        standing(); answer.complete(AiResult.Designed(cat)); stage.gate.complete(Unit)
        timeline.onReturn(); while (timeline.phase != Phase.PAPER) timeline.tick(0.05f)
        timeline.onEnter(); standing(); frames(100)
        assertEquals(Phase.STEADY, timeline.phase); assertFalse(stage.committed)
    }

    private val dog = parsed(resource("answer-cat.json"))

    /** An entry that waits in ink, with a stand-in that comes when [due] is completed. */
    private inner class Late(val stage: Stage = Stage().also { it.gate.complete(Unit) }) {
        val timeline = EnterWorldTimeline().also { it.onEnter(); it.waitForAi = true }
        val answer = CompletableDeferred<AiResult>()
        val due = CompletableDeferred<Unit>()
        var playing = false
        val log = ArrayList<String>()
        val ai = AiCompletion(timeline, stage, { answer.await() }, { it.removeFirst().run() }, log::add, { cat }, { due.await() }, { playing })
        var lowest = 1f

        fun frames(n: Int) = repeat(n) { timeline.tick(0.05f); ai.frame(0.05f) }
    }

    private fun late(block: Late.() -> Unit) = runBlocking {
        val l = Late()
        val asking = launch(Dispatchers.Unconfined) { l.ai.ask() }
        l.timeline.onWorldUploaded(l.timeline.generation)
        l.block()
        asking.cancel()
    }

    @Test
    fun aLateAnswerTakesThePlaceOfTheStandInInColour() = late {
        due.complete(Unit); frames(200)
        assertSame(cat, ai.shown); assertEquals(Phase.STEADY, timeline.phase)
        assertTrue("the request goes on", ai.isPainting)
        answer.complete(AiResult.Designed(dog))
        repeat(200) { frames(1); lowest = minOf(lowest, timeline.bloomProgress) }
        assertSame(dog, ai.shown); assertEquals(1f, lowest, 0f); assertFalse(ai.isPainting)
        assertEquals(listOf("ai_stand_in", "ai_change_start", "ai_answered", "ai_change_start"), log)
        assertEquals(0, stage.pictures)
    }

    @Test
    fun aLateAnswerDuringTheFirstChangeFollowsIt() = late {
        frames(30); due.complete(Unit); frames(10)
        assertTrue(timeline.isChanging)
        answer.complete(AiResult.Designed(dog)); frames(400)
        assertSame(dog, ai.shown); assertEquals(0, stage.pictures); assertEquals(Phase.STEADY, timeline.phase)
    }

    @Test
    fun aLateAnswerBeforeTheStandInIsInViewReplacesIt() = late {
        due.complete(Unit); frames(1)
        answer.complete(AiResult.Designed(dog)); frames(300)
        assertSame(dog, ai.shown); assertEquals(0, stage.pictures)
        assertEquals(1, log.count { it == "ai_change_start" })
    }

    @Test
    fun theChangeWaitsForAQuietMomentButNotForEver() {
        late {
            due.complete(Unit); frames(200); playing = true
            answer.complete(AiResult.Designed(dog)); frames(150)
            assertSame(cat, ai.shown); assertFalse(timeline.isChanging)
            playing = false; frames(100)
            assertSame(dog, ai.shown)
        }
        late {
            due.complete(Unit); frames(200); playing = true
            answer.complete(AiResult.Designed(dog)); frames(190)
            assertSame(cat, ai.shown); frames(100)
            assertSame(dog, ai.shown)
        }
    }

    @Test
    fun aLateFailureKeepsTheStandIn() = late {
        due.complete(Unit); frames(200)
        answer.complete(AiResult.Unavailable(AiResult.Reason.TOO_SLOW)); frames(200)
        assertSame(cat, ai.shown); assertFalse(ai.isPainting)
        assertEquals(1, log.count { it == "ai_change_start" })
    }
}
