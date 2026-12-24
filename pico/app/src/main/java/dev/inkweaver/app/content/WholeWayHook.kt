package dev.inkweaver.app.content

import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * Lightweight command hook consumed by `HomeStage` for automated whole-way testing (IW-41).
 * In release builds nothing ever emits into [commands], so runtime behaviour is completely unchanged.
 */
object WholeWayHook {
    val commands = MutableSharedFlow<String>(extraBufferCapacity = 8)
    @Volatile var headOverride: FloatArray? = null
}
