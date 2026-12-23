package dev.inkweaver.app.paint

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
}
