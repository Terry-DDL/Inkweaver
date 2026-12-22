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
        val result = runWorldBuildSafely<String>("drawing", { logs += it }) {
            throw IllegalStateException("secret stroke payload")
        }
        assertNull(result)
        assertEquals(1, logs.size)
        assertEquals("world_build_failed stage=drawing error=IllegalStateException", logs[0])
        assertFalse(logs[0].contains("secret"))
    }

    @Test(expected = CancellationException::class)
    fun rethrowsCancellationExceptionWithoutLogging() {
        val logs = ArrayList<String>()
        try {
            runWorldBuildSafely<Unit>("drawing", { logs += it }) {
                throw CancellationException("cancelled")
            }
        } finally {
            assertTrue(logs.isEmpty())
        }
    }
}
