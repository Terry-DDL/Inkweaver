package dev.inkweaver.app.paint

import kotlinx.coroutines.CancellationException

/**
 * Single boundary guarding world build, mount, and upload against unexpected exceptions while
 * preserving cooperative coroutine cancellation and keeping logs free of private drawing data.
 */
internal inline fun <T> runWorldBuildSafely(
    stage: String,
    logFailure: (String) -> Unit,
    onFailure: () -> Unit = {},
    block: () -> T,
): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    logFailure("world_build_failed stage=$stage error=${e::class.simpleName ?: "Exception"}")
    onFailure()
    null
}

/** Pure-Kotlin queue drain step compatible with JVM tests (no Android `SystemClock`). */
internal fun drainTasksWithinBudget(
    queue: ArrayDeque<UploadTask>,
    budgetMs: Long,
    currentMaxMs: Long,
    currentSlowest: String,
    clockMs: () -> Long,
): Pair<Long, String> {
    val frameStart = clockMs()
    var maxMs = currentMaxMs
    var slowest = currentSlowest
    while (queue.isNotEmpty()) {
        val task = queue.removeFirst()
        val t0 = clockMs()
        task.run()
        val dt = clockMs() - t0
        if (dt > maxMs) {
            maxMs = dt
            slowest = "${task.label}:$dt"
        }
        if (clockMs() - frameStart >= budgetMs) break
    }
    return maxMs to slowest
}

/**
 * Drains [queue] through [runWorldBuildSafely] so any non-cancellation exception stops the
 * remaining tasks, logs one sanitized line, and invokes [onFailure] once.
 */
internal fun drainTasksSafely(
    queue: ArrayDeque<UploadTask>,
    budgetMs: Long,
    stage: String,
    clockMs: () -> Long,
    logFailure: (String) -> Unit,
    onFailure: () -> Unit,
): Boolean = runWorldBuildSafely(stage, logFailure, onFailure) {
    while (queue.isNotEmpty()) {
        drainTasksWithinBudget(queue, budgetMs, 0L, "none", clockMs)
    }
    true
} == true
