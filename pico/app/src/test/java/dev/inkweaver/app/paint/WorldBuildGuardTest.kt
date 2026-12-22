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

    @Test(expected = CancellationException::class)
    fun rethrowsCancellationExceptionWithoutLoggingOrFailure() {
        val logs = ArrayList<String>()
        var failures = 0
        try {
            runWorldBuildSafely<Unit>("drawing", { logs += it }, { failures++ }) {
                throw CancellationException("cancelled")
            }
        } finally {
            assertTrue(logs.isEmpty())
            assertEquals(0, failures)
        }
    }

    @Test
    fun queueFailureStopsRemainingTasksAndCallsOnFailureOnce() {
        val ran = ArrayList<String>()
        val logs = ArrayList<String>()
        var failures = 0
        var now = 0L
        val queue = ArrayDeque(
            listOf(
                UploadTask("first") { ran += "first" },
                UploadTask("petals_mount") { throw IllegalStateException("private path") },
                UploadTask("after") { ran += "after" },
            ),
        )

        val ok = drainTasksSafely(
            queue = queue,
            budgetMs = 18L,
            stage = "enter",
            clockMs = { now++ },
            logFailure = { logs += it },
            onFailure = { failures++ },
        )

        assertFalse(ok)
        assertEquals(listOf("first"), ran)
        assertEquals(1, failures)
        assertEquals(1, logs.size)
        assertEquals("world_build_failed stage=enter error=IllegalStateException", logs[0])
        assertFalse(logs[0].contains("private"))
        // Remaining task was not executed.
        assertEquals(1, queue.size)
    }

    @Test(expected = CancellationException::class)
    fun queueCancellationDoesNotInvokeFailureCallback() {
        val logs = ArrayList<String>()
        var failures = 0
        val queue = ArrayDeque(
            listOf(
                UploadTask("cancel_me") { throw CancellationException("cancelled") },
                UploadTask("after") { failures += 100 },
            ),
        )
        try {
            drainTasksSafely(
                queue = queue,
                budgetMs = 18L,
                stage = "enter",
                clockMs = { 0L },
                logFailure = { logs += it },
                onFailure = { failures++ },
            )
        } finally {
            assertTrue(logs.isEmpty())
            assertEquals(0, failures)
        }
    }
}
