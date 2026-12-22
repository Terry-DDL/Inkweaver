package dev.inkweaver.app.paint

import kotlinx.coroutines.CancellationException

/**
 * Single boundary guarding world generation against unexpected exceptions while preserving
 * cooperative coroutine cancellation and keeping logs free of private drawing data.
 */
internal fun <T> runWorldBuildSafely(
    stage: String,
    logFailure: (String) -> Unit,
    block: () -> T,
): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    logFailure("world_build_failed stage=$stage error=${e::class.simpleName ?: "Exception"}")
    null
}
