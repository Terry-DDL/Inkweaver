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

/**
 * Runs the Enter lifecycle with the single world-ownership contract:
 * - On a real failure (snapshot, build, mount, or upload): [onFailure] frees unshown resources,
 *   releases the dynamic world immediately, and returns the user to paper with strokes intact.
 * - On Return / cancellation (during upload or the steady frame loop): [onCancel] frees only
 *   unshown bitmaps and the pending queue; `HomeStage` releases the dynamic world after
 *   `runReturn` finishes so the world stays visible while flattening and fading.
 * - When the stage closes: `HomeStage` `onDispose` releases the dynamic world and shared assets.
 */
internal inline fun runEnterWithGuard(
    stage: String,
    logFailure: (String) -> Unit,
    onFailure: () -> Unit,
    onCancel: () -> Unit,
    block: () -> Boolean,
): Boolean = try {
    val completed = runWorldBuildSafely(stage, logFailure, onFailure, block)
    if (completed == null) {
        false
    } else {
        if (!completed) onCancel()
        completed
    }
} catch (e: CancellationException) {
    onCancel()
    throw e
}

/**
 * Wraps [tasks] that the world can do without. The first failure is logged, [onFailure] frees what they made, and the rest
 * of them do nothing. The tasks around them in the queue run as usual.
 */
internal fun optionalTasks(
    stage: String,
    tasks: List<UploadTask>,
    logFailure: (String) -> Unit,
    onFailure: () -> Unit,
): List<UploadTask> {
    var failed = false
    return tasks.map { task ->
        UploadTask(task.label) {
            if (!failed) runWorldBuildSafely(stage, logFailure, onFailure = { failed = true; onFailure() }) { task.run() }
        }
    }
}

/** Pure-Kotlin queue drain step compatible with JVM tests (no Android `SystemClock`). */
internal fun drainTasksWithinBudget(
    queue: ArrayDeque<UploadTask>,
    budgetMs: Long,
    currentMaxMs: Long,
    currentSlowest: String,
    onTask: ((label: String, dtMs: Long) -> Unit)? = null,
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
        onTask?.invoke(task.label, dt)
        if (dt > maxMs) {
            maxMs = dt
            slowest = "${task.label}:$dt"
        }
        if (clockMs() - frameStart >= budgetMs) break
    }
    return maxMs to slowest
}
