package dev.inkweaver.app.paint

/** A finished scene that owns GPU resources until someone receives it or frees it. */
internal interface RecyclableScene {
    fun recycleUnusedBitmaps()
}

/**
 * Guards the gap between a scene being finished and the caller receiving it.
 *
 * A [PreparedKitScene] built inside `withContext(Dispatchers.Default)` already owns uploaded meshes and textures by the
 * time the block returns it. If the caller is cancelled after the last `cancel.check()` but before `withContext` resumes,
 * `withContext` throws when it hands the value back and the finished scene is lost. Because its resources are registered
 * globally, nobody else frees them. The same gap exists for any further step a caller runs on the scene before taking
 * ownership (for example painting the near ground), which can itself be cancelled.
 *
 * [capture] records the scene the moment it exists, inside the protected region. If the handback (or any later step) then
 * throws, [recycleCaptured] frees whatever was captured before the throw continues; on success the capture is cleared so a
 * delivered scene is never freed. Callers assign the scene into a holder in [capture] and recycle that holder here.
 */
internal inline fun <T> deliverOrRecycle(recycleCaptured: () -> Unit, capture: () -> T): T =
    try {
        capture()
    } catch (t: Throwable) {
        recycleCaptured()
        throw t
    }
