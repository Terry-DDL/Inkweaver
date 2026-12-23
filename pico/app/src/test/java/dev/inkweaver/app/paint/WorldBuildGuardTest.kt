package dev.inkweaver.app.paint

import dev.inkweaver.app.form.CancelCheck
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldBuildGuardTest {

    @Test
    fun returnsValueWhenBuildSucceeds() {
        val logs = ArrayList<String>()
        val result = runWorldBuildSafely("drawing", { logs += it }) { 42 }
        assertEquals(42, result)
        assertTrue(logs.isEmpty())
    }

    @Test
    fun catchesNonCancellationExceptionAndLogsWithoutPrivateData() {
        val logs = ArrayList<String>()
        var failures = 0
        val result = runWorldBuildSafely<String>("drawing", { logs += it }, { failures++ }) {
            throw IllegalStateException("secret stroke payload")
        }
        assertNull(result)
        assertEquals(1, failures)
        assertEquals(1, logs.size)
        assertEquals("world_build_failed stage=drawing error=IllegalStateException", logs[0])
        assertFalse(logs[0].contains("secret"))
    }

    @Test
    fun enterFailureMidQueueCallsFailureOnceAndReleasesWorld() {
        val ran = ArrayList<String>()
        val logs = ArrayList<String>()
        var failures = 0
        var cancels = 0
        var released = 0
        var now = 0L
        val queue = ArrayDeque(
            listOf(
                UploadTask("first") { ran += "first" },
                UploadTask("petals_mount") { throw IllegalStateException("private path") },
                UploadTask("after") { ran += "after" },
            ),
        )

        val ok = runEnterWithGuard(
            stage = "enter",
            logFailure = { logs += it },
            onFailure = {
                failures++
                released++
                queue.clear()
            },
            onCancel = { cancels++ },
        ) {
            while (queue.isNotEmpty()) {
                drainTasksWithinBudget(queue, budgetMs = 18L, 0L, "none") { now++ }
            }
            true
        }

        assertFalse(ok)
        assertEquals(listOf("first"), ran)
        assertEquals(1, failures)
        assertEquals(1, released)
        assertEquals(0, cancels)
        assertEquals(0, queue.size)
        assertEquals(1, logs.size)
        assertEquals("world_build_failed stage=enter error=IllegalStateException", logs[0])
        assertFalse(logs[0].contains("private"))
    }

    @Test(expected = CancellationException::class)
    fun enterCancellationDuringUploadDoesNotReleaseOrFail() {
        val logs = ArrayList<String>()
        var failures = 0
        var cancels = 0
        var released = 0
        val queue = ArrayDeque(
            listOf(
                UploadTask("cancel_me") { throw CancellationException("return pressed") },
                UploadTask("after") { failures += 100 },
            ),
        )
        try {
            runEnterWithGuard(
                stage = "enter",
                logFailure = { logs += it },
                onFailure = { failures++; released++ },
                onCancel = { cancels++; queue.clear() },
            ) {
                drainTasksWithinBudget(queue, budgetMs = 18L, 0L, "none") { 0L }
                true
            }
        } finally {
            assertTrue(logs.isEmpty())
            assertEquals(0, failures)
            assertEquals(0, released)
            assertEquals(1, cancels)
            assertEquals(0, queue.size)
        }
    }

    @Test(expected = CancellationException::class)
    fun enterCancellationInSteadyLoopDoesNotReleaseOrFail() {
        val logs = ArrayList<String>()
        var failures = 0
        var cancels = 0
        var released = 0
        try {
            runEnterWithGuard(
                stage = "enter",
                logFailure = { logs += it },
                onFailure = { failures++; released++ },
                onCancel = { cancels++ },
            ) {
                // Simulates Return cancelling while the steady world frame loop is running.
                throw CancellationException("return from steady world")
            }
        } finally {
            assertTrue(logs.isEmpty())
            assertEquals(0, failures)
            assertEquals(0, released)
            assertEquals(1, cancels)
        }
    }

    @Test
    fun inactiveExitDuringEnterCallsCancelOnlyAndKeepsWorld() {
        val logs = ArrayList<String>()
        var failures = 0
        var cancels = 0
        var released = 0

        val ok = runEnterWithGuard(
            stage = "enter",
            logFailure = { logs += it },
            onFailure = { failures++; released++ },
            onCancel = { cancels++ },
        ) { false }

        assertFalse(ok)
        assertTrue(logs.isEmpty())
        assertEquals(0, failures)
        assertEquals(0, released)
        assertEquals(1, cancels)
    }

    /** What the world needs around the near ground, and an Enter that drains it all as `TransitionDriver` does. */
    private fun enterWith(ran: MutableList<String>, near: List<UploadTask>, needed: () -> Unit = {}): Pair<Boolean, Int> {
        var failures = 0
        val queue = ArrayDeque(listOf(UploadTask("before") { ran += "before" }) + near + UploadTask("after") { needed(); ran += "after" })
        val ok = runEnterWithGuard("enter", { ran += it }, onFailure = { failures++ }, onCancel = {}) {
            while (queue.isNotEmpty()) drainTasksWithinBudget(queue, budgetMs = 18L, 0L, "none") { 0L }
            true
        }
        return ok to failures
    }

    @Test
    fun aNearGroundThatCannotBePaintedLeavesTheWorldStanding() {
        val ran = ArrayList<String>()
        val picture = OneTimePicture({ _: CancelCheck -> error("private path") }) { p: String -> p }
        assertNull(runWorldBuildSafely("near_ground", { ran += it }) { picture.prepare(CancelCheck.NEVER) })
        val near = picture.take()?.let { listOf(UploadTask("tex_near_c") { ran += "near" }) }.orEmpty()
        assertEquals(true to 0, enterWith(ran, near))
        assertEquals(listOf("world_build_failed stage=near_ground error=IllegalStateException", "before", "after"), ran)
    }

    @Test
    fun aNearGroundThatCannotBeUploadedIsFreedOnceAndLeavesTheWorldStanding() {
        for (failing in 0..2) {
            val ran = ArrayList<String>()
            var freed = 0
            val tasks = List(3) { i -> UploadTask("near_$i") { if (i == failing) error("private path") else ran += "near_$i" } }
            assertEquals(true to 0, enterWith(ran, optionalTasks("near_ground_upload", tasks, { ran += it }) { freed++ }))
            assertEquals(1, freed)
            val done = List(failing) { "near_$it" }
            assertEquals(listOf("before") + done + "world_build_failed stage=near_ground_upload error=IllegalStateException" + "after", ran)
        }
    }

    @Test
    fun aFaultInWhatTheWorldNeedsStillEndsTheEnter() {
        val ran = ArrayList<String>()
        val near = optionalTasks("near_ground_upload", listOf(UploadTask("near") { error("near") }), { ran += it }) {}
        assertEquals(false to 1, enterWith(ran, near) { error("needed") })
    }

    @Test
    fun returnDuringAnOptionalTaskIsNotAFailure() {
        var freed = 0
        val task = optionalTasks("near_ground_upload", listOf(UploadTask("near") { throw CancellationException("return") }), { freed++ }) { freed++ }
        assertThrows(CancellationException::class.java) { task.single().run() }
        assertEquals(0, freed)
    }
}
