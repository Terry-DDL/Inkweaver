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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancel
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import dev.inkweaver.app.paint.RecyclableScene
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
    fun aTimelyAnswerCanFinishBuildingAfterTheAnswerDeadline() = runBlocking {
        val stage = Stage()
        val timeline = EnterWorldTimeline().also { it.onEnter(); it.waitForAi = true }
        val log = ArrayList<String>()
        val ai = AiCompletion(timeline, stage, { AiResult.Designed(cat) }, { it.removeFirst().run() },
            log::add, patienceMs = 50, lateMs = 5_000)
        val asking = launch(Dispatchers.Unconfined) { ai.ask() }
        timeline.onWorldUploaded(timeline.generation)
        delay(100)
        repeat(300) { timeline.tick(0.05f); ai.frame() }
        assertNull(ai.shown)
        assertTrue(ai.isPainting)
        assertEquals(0, stage.worlds)
        assertEquals(listOf("ai_answered"), log)

        stage.gate.complete(Unit)
        repeat(400) { timeline.tick(0.05f); ai.frame() }
        assertSame(cat, ai.shown)
        assertEquals(1, stage.worlds)
        assertEquals(listOf("ai_answered", "ai_change_start"), log)
        asking.join()
    }

    @Test
    fun everyKindOfNoAnswerBringsTheBeingOfTheDevice() {
        for (reason in AiResult.Reason.entries) runBlocking {
            val stage = Stage().also { it.gate.complete(Unit) }
            val timeline = EnterWorldTimeline().also { it.onEnter(); it.waitForAi = true }
            val ai = AiCompletion(timeline, stage, { AiResult.Unavailable(reason) }, { it.removeFirst().run() }, {}, { cat })
            val asking = launch(Dispatchers.Unconfined) { ai.ask() }
            timeline.onWorldUploaded(timeline.generation)
            repeat(400) { timeline.tick(0.05f); ai.frame() }
            assertSame("$reason", cat, ai.shown)
            assertEquals("$reason", Phase.STEADY, timeline.phase)
            asking.cancel()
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

    @Test
    fun aSlowAnswerShowsNothingButTheWaitingInkUntilItComes() = runBlocking {
        val stage = Stage().also { it.gate.complete(Unit) }
        val timeline = EnterWorldTimeline().also { it.onEnter(); it.waitForAi = true }
        val answer = CompletableDeferred<AiResult>()
        var made = 0
        val ai = AiCompletion(timeline, stage, { answer.await() }, { it.removeFirst().run() }, {}, { made++; cat })
        val asking = launch(Dispatchers.Unconfined) { ai.ask() }
        timeline.onWorldUploaded(timeline.generation)
        repeat(900) { timeline.tick(0.05f); ai.frame() }
        assertEquals("no being of the device, no second world", listOf(0, 0, 0), listOf(made, stage.pictures, stage.worlds))
        assertTrue(timeline.isWaitingInk)
        answer.complete(AiResult.Designed(cat))
        repeat(400) { timeline.tick(0.05f); ai.frame() }
        assertSame(cat, ai.shown); assertEquals(0, made)
        asking.cancel()
    }

    @Test
    fun theChangeWaitsForAQuietMomentButNotForEver() {
        for (quietAfter in listOf(150, Int.MAX_VALUE)) runBlocking {
            val stage = Stage().also { it.gate.complete(Unit) }
            val timeline = EnterWorldTimeline().also { it.onEnter() }
            var frame = 0
            val ai = AiCompletion(timeline, stage, { AiResult.Designed(cat) }, { it.removeFirst().run() }, {}, playedWith = { frame < quietAfter })
            timeline.onWorldUploaded(timeline.generation)
            while (timeline.phase != Phase.STEADY) timeline.tick(0.05f)
            val asking = launch(Dispatchers.Unconfined) { ai.ask() }
            fun frames(n: Int) = repeat(n) { frame++; timeline.tick(0.05f); ai.frame(0.05f) }
            frames(150)
            assertNull(ai.shown); assertFalse(timeline.isChanging)
            frames(200)
            assertSame(cat, ai.shown)
            asking.cancel()
        }
    }

    /** A stage whose person waits in ink, with every way of failing that the AI's side has. */
    private fun endsWell(
        designer: suspend () -> AiResult,
        stage: Stage = Stage().also { it.gate.complete(Unit) },
        fallback: suspend () -> FormDesign? = { cat },
        check: AiCompletion<String>.(Stage, List<String>) -> Unit = { _, _ -> assertSame(cat, shown) },
    ) = runBlocking {
        val timeline = EnterWorldTimeline().also { it.onEnter(); it.waitForAi = true }
        val log = ArrayList<String>()
        val ai = AiCompletion(timeline, stage, designer, { it.removeFirst().run() }, log::add, fallback, patienceMs = 50)
        val asking = launch(Dispatchers.Unconfined) { ai.ask() }
        timeline.onWorldUploaded(timeline.generation)
        repeat(600) { delay(1); timeline.tick(0.05f); ai.frame() }
        assertEquals(Phase.STEADY, timeline.phase); assertFalse(ai.isPainting)
        ai.check(stage, log)
        asking.cancel()
    }

    /** The own being stands at the deadline; [answer] comes afterwards. */
    private fun late(
        lateMs: Long = 60_000,
        atReturn: () -> Boolean = { false },
        check: suspend AiCompletion<String>.(Stage, CompletableDeferred<AiResult>, suspend (Int) -> Unit) -> Unit,
    ) = runBlocking {
        val stage = Stage().also { it.gate.complete(Unit) }
        val timeline = EnterWorldTimeline().also { it.onEnter(); it.waitForAi = true }
        val answer = CompletableDeferred<AiResult>()
        val own = parsed(resource("answer-cat.json"))
        val ai = AiCompletion(timeline, stage, { answer.await() }, { it.removeFirst().run() }, {}, { own }, patienceMs = 50, lateMs = lateMs, leaving = atReturn)
        val asking = launch(Dispatchers.Unconfined) { ai.ask() }
        timeline.onWorldUploaded(timeline.generation)
        val frames: suspend (Int) -> Unit = { n -> repeat(n) { delay(1); timeline.tick(0.05f); ai.frame() } }
        frames(400)
        assertSame(own, ai.shown); assertEquals(Phase.STEADY, timeline.phase); assertFalse(ai.isPainting)
        ai.check(stage, answer, frames)
        asking.cancel()
    }

    @Test
    fun aLateAnswerChangesTheOwnBeingIntoTheAiWorldOnce() = late { stage, answer, frames ->
        answer.complete(AiResult.Designed(cat)); frames(300)
        assertSame(cat, shown); assertEquals(2, stage.worlds); assertFalse(isPainting)
        frames(100)
        assertEquals("only once", 2, stage.worlds)
    }

    @Test
    fun aLateAnswerDoesNotChangeTheWorldWhileThePersonReachesForReturn() {
        var reaching = true
        late(atReturn = { reaching }) { stage, answer, frames ->
            // Longer than the change waits for a person who plays.
            answer.complete(AiResult.Designed(cat)); frames(600)
            assertFalse(stage.committed && shown === cat); assertTrue(shown !== cat)
            reaching = false; frames(300)
            assertSame(cat, shown)
        }
    }

    @Test
    fun anAnswerAfterTheLastMomentLeavesTheOwnBeing() = late(lateMs = 60) { stage, answer, frames ->
        delay(100)
        answer.complete(AiResult.Designed(cat)); frames(300)
        assertTrue(shown !== cat); assertEquals(1, stage.worlds)
    }

    @Test
    fun aFailureGivesTheOwnBeingWithoutWaitingForTheDeadline() = runBlocking {
        for (reason in AiResult.Reason.entries) {
            val stage = Stage().also { it.gate.complete(Unit) }
            val timeline = EnterWorldTimeline().also { it.onEnter(); it.waitForAi = true }
            val ai = AiCompletion(timeline, stage, { AiResult.Unavailable(reason) }, { it.removeFirst().run() }, {}, { cat }, patienceMs = 600_000)
            val asking = launch(Dispatchers.Unconfined) { ai.ask() }
            timeline.onWorldUploaded(timeline.generation)
            withTimeoutOrNull(5_000) { while (ai.shown == null) { delay(1); timeline.tick(0.05f); ai.frame() } }
            assertSame("$reason", cat, ai.shown)
            asking.cancel()
        }
    }

    @Test
    fun aSilentAiGivesWayToTheOwnBeingAtTheDeadline() = endsWell({ awaitCancellation() }) { _, log ->
        assertSame(cat, shown)
        assertEquals("ai_unavailable reason=TOO_SLOW", log.first())
    }

    @Test
    fun aLongBuildLetsTheFirstWorldBloomAndStillChangesToTheAnswer() = runBlocking {
        val stage = Stage()
        val timeline = EnterWorldTimeline().also { it.onEnter(); it.waitForAi = true }
        val log = ArrayList<String>()
        val ai = AiCompletion(timeline, stage, { AiResult.Designed(cat) }, { it.removeFirst().run() }, log::add,
            fallback = { error("a timely answer has no fallback") }, patienceMs = 500, buildWaitMs = 50)
        val asking = launch(Dispatchers.Unconfined) { ai.ask() }
        timeline.onWorldUploaded(timeline.generation)
        repeat(300) { timeline.tick(0.05f); ai.frame() }
        assertEquals(Phase.WAITING_INK, timeline.phase)
        delay(100)
        repeat(300) { timeline.tick(0.05f); ai.frame() }
        assertEquals(Phase.STEADY, timeline.phase)
        assertEquals(1f, timeline.bloomProgress, 0f)
        assertNull(ai.shown)
        assertFalse(ai.isPainting)
        assertEquals(0, stage.worlds)

        stage.gate.complete(Unit)
        repeat(300) { timeline.tick(0.05f); ai.frame() }
        assertSame(cat, ai.shown)
        assertEquals(listOf("ai_answered", "ai_change_start"), log)
        asking.join()
    }

    @Test
    fun anAnswerBeingBuiltHoldsTheTimeOutBack() = runBlocking {
        val stage = Stage()
        val timeline = EnterWorldTimeline().also { it.onEnter(); it.waitForAi = true }
        val ai = AiCompletion(timeline, stage, { AiResult.Designed(cat) }, { it.removeFirst().run() }, {})
        val asking = launch(Dispatchers.Unconfined) { ai.ask() }
        timeline.onWorldUploaded(timeline.generation)
        // Far longer than the time out of the wait, in frames.
        repeat((EnterWorldTimeline.WAIT_TIMEOUT_SECONDS * 2 / 0.05f).toInt()) { timeline.tick(0.05f); ai.frame() }
        assertEquals("nothing but the answer may open", Phase.WAITING_INK, timeline.phase)
        assertEquals(0f, timeline.bloomProgress, 0f)
        stage.gate.complete(Unit)
        repeat(400) { timeline.tick(0.05f); ai.frame() }
        assertSame(cat, ai.shown)
        asking.join()
    }

    @Test
    fun anAnswerThatCannotBeBuiltGivesTheTimeOutBack() = runBlocking {
        val stage = Stage(built = false)
        val timeline = EnterWorldTimeline().also { it.onEnter(); it.waitForAi = true }
        val ai = AiCompletion(timeline, stage, { AiResult.Designed(cat) }, { it.removeFirst().run() }, {})
        val asking = launch(Dispatchers.Unconfined) { ai.ask() }
        timeline.onWorldUploaded(timeline.generation)
        stage.gate.complete(Unit)
        repeat(400) { timeline.tick(0.05f); ai.frame() }
        assertEquals(Phase.STEADY, timeline.phase)
        asking.join()
    }

    @Test
    fun aThrownAnswerGivesTheOwnBeing() = endsWell({ error("private words") })

    @Test
    fun aFaultWhileTheAiWorldGoesUpGivesTheOwnBeing() = endsWell({ AiResult.Designed(cat) }, Stage(commitFails = true).also { it.gate.complete(Unit) }) { stage, _ ->
        // Both fail at the end here: nothing of either stays behind.
        assertNull(shown); assertEquals(listOf(0, 2), listOf(stage.worlds, stage.drops))
    }

    @Test
    fun aFaultOfTheAiWorldAloneLeavesTheOwnBeingStanding() {
        var mounts = 0
        val stage = Stage().also { it.gate.complete(Unit) }
        val faultOnce = object : SecondWorld<String> by stage {
            override fun mount(scene: String) = if (mounts++ == 0) ArrayDeque(listOf(UploadTask("x") { error("x") })) else stage.mount(scene)
        }
        runBlocking {
            val timeline = EnterWorldTimeline().also { it.onEnter(); it.waitForAi = true }
            val ai = AiCompletion(timeline, faultOnce, { AiResult.Designed(cat) }, { it.removeFirst().run() }, {}, { cat })
            val asking = launch(Dispatchers.Unconfined) { ai.ask() }
            timeline.onWorldUploaded(timeline.generation)
            repeat(400) { timeline.tick(0.05f); ai.frame() }
            assertSame(cat, ai.shown); assertEquals(2, mounts); assertTrue(stage.committed)
            asking.cancel()
        }
    }

    @Test
    fun withNoBeingAtAllTheInflatedDrawingStands() {
        val stage = Stage().also { it.gate.complete(Unit) }
        val own = object : SecondWorld<String> by stage {
            override suspend fun prepareOwn() = "own".also { stage.pictures++ }
        }
        runBlocking {
            val timeline = EnterWorldTimeline().also { it.onEnter(); it.waitForAi = true }
            val ai = AiCompletion(timeline, own, { error("x") }, { it.removeFirst().run() }, {}, { error("y") })
            val asking = launch(Dispatchers.Unconfined) { ai.ask() }
            timeline.onWorldUploaded(timeline.generation)
            repeat(400) { timeline.tick(0.05f); ai.frame() }
            assertTrue(stage.committed); assertEquals(0, stage.pictures)
            asking.cancel()
        }
    }

    @Test
    fun theOwnBeingIsBuiltBesideASlowAnswerAndFreedWhenTheAnswerComes() = runBlocking {
        for (answers in listOf(true, false)) {
            val stage = Stage().also { it.gate.complete(Unit) }
            val timeline = EnterWorldTimeline().also { it.onEnter(); it.waitForAi = true }
            val answer = CompletableDeferred<AiResult>()
            var made = 0
            val ai = AiCompletion(timeline, stage, { answer.await() }, { it.removeFirst().run() }, {}, { made++; cat }, patienceMs = 200)
            val asking = launch(Dispatchers.Unconfined) { ai.ask() }
            delay(20)
            assertEquals("built while the AI is still silent", listOf(1, 1, 0), listOf(made, stage.pictures, stage.worlds))
            if (answers) answer.complete(AiResult.Designed(cat)) else delay(250)
            timeline.onWorldUploaded(timeline.generation)
            repeat(400) { timeline.tick(0.05f); ai.frame() }
            assertSame(cat, ai.shown)
            assertEquals("nothing built twice or left over", listOf(1, 0), listOf(made, stage.pictures))
            asking.cancel()
        }
    }

    @Test
    fun cancellingFreesTheOwnBeingThatWasBuiltAhead() = runBlocking {
        val stage = Stage().also { it.gate.complete(Unit) }
        val timeline = EnterWorldTimeline().also { it.onEnter() }
        val ai = AiCompletion(timeline, stage, { awaitCancellation() }, { it.removeFirst().run() }, {}, { cat }, patienceMs = 5_000)
        val asking = launch(Dispatchers.Unconfined) { ai.ask() }
        delay(20)
        assertEquals(1, stage.pictures)
        ai.cancel(); asking.cancel(); asking.join()
        assertEquals(0, stage.pictures)
    }

    @Test
    fun anAnswerAfterFortyFiveSecondsIsStillInTime() {
        assertEquals(50_000L, AiCompletion.patienceMs(0))
        assertEquals(45_000L, AiCompletion.patienceMs(5_000))
        assertEquals(0L, AiCompletion.patienceMs(60_000))
    }

    @Test
    fun anAnswerAfterItsEntryGaveUpStillArrivesAndOnlyAnotherDrawingStopsIt() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val requests = LatestRequest<String>(scope)
        val answer = CompletableDeferred<String>()
        var asked = 0
        val first = requests.ask(1) { asked++; answer.await() }
        assertNull(withTimeoutOrNull(10) { first.await() })
        assertSame("the same drawing waits for the same request", first, requests.ask(1) { asked++; "again" })
        answer.complete("late")
        assertEquals("late", first.await().getOrThrow()); assertEquals(1, asked)
        val silent = requests.ask(2) { awaitCancellation() }
        assertTrue(silent.isActive)
        assertEquals("boom", requests.ask(3) { error("boom") }.await().exceptionOrNull()?.message)
        assertTrue(silent.isCancelled)
        scope.cancel()
    }

    @Test
    fun aSceneBuiltWhileNobodyCameForItIsStillFreed() = runBlocking {
        var freed = 0
        val scene = object : RecyclableScene { override fun recycleUnusedBitmaps() { freed++ } }
        val owned = Owned<RecyclableScene>()
        val entry = launch(Dispatchers.Unconfined) {
            try {
                with(owned) { build { scene } }
                awaitCancellation()
            } finally {
                owned.free()
            }
        }
        entry.cancel(); entry.join()
        assertEquals(1, freed)
        owned.free(); assertEquals("once", 1, freed)
    }

    @Test
    fun assetsThatFailedEndTheWait() = runBlocking {
        var frames = 0
        assertFalse(withTimeoutOrNull(1_000) { awaitShared({ false }, { frames > 3 }) { frames++; delay(1) } } ?: true)
        assertTrue(awaitShared({ true }, { false }) {})
    }
}
