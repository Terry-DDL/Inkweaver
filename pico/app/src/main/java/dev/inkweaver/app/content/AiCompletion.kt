package dev.inkweaver.app.content

import dev.inkweaver.app.ai.AiResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.paint.UploadTask
import dev.inkweaver.app.paint.runWorldBuildSafely
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/** What [AiCompletion] needs from the stage. [S] is a prepared scene. */
internal interface SecondWorld<S : Any> {
    /** Builds the whole world in the background, or returns null when it cannot be built. */
    suspend fun prepare(design: FormDesign): S?
    /** Uploads it out of view, beside the world that stands. */
    fun mount(scene: S): ArrayDeque<UploadTask>
    /** It stands alone from now on. */
    fun commit()
    /** Forgets whatever was mounted. The first world is whole again. */
    fun drop()
    /** Frees a scene that was not uploaded completely. */
    fun free(scene: S)
}

/**
 * Completes one entered drawing: asks the AI, prepares its world, and changes over when both are ready. If the answer is
 * not there after [standInDue], the being made on the device comes on stage and the request goes on; an answer that still
 * arrives takes its place, in colour, at a quiet moment. Run [ask] beside the frame loop and call [frame] once a frame, both
 * on the main thread. Every fault ends here with one log line, and the person's own world stays. It never leads back to the paper.
 */
internal class AiCompletion<S : Any>(
    private val timeline: EnterWorldTimeline,
    private val second: SecondWorld<S>,
    private val designer: suspend () -> AiResult,
    private val drain: (ArrayDeque<UploadTask>) -> Unit,
    private val log: (String) -> Unit,
    /** The being made on the device, for when the AI gives none. Null leaves the person's own world. */
    private val fallback: suspend () -> FormDesign? = { null },
    private val standInDue: suspend () -> Unit = { delay(STAND_IN_MS) },
    /** True while the person is playing with what stands there, which a change should not interrupt. */
    private val playedWith: () -> Boolean = { false },
) {
    private enum class Step { IDLE, READY, MOUNTING, CHANGING }

    private class Made<S>(val design: FormDesign, val scene: S)

    private val generation = timeline.generation
    private var step = Step.IDLE
    /** What is on its way into view. */
    private var coming: Made<S>? = null
    /** An answer that arrived while the change to the stand-in was running. */
    private var later: Made<S>? = null
    private var queue = ArrayDeque<UploadTask>()
    private var asking = true
    private var over = false
    private var waitedSec = 0f

    /** The AI has not failed, and its world is not in view yet. */
    val isPainting: Boolean get() = !over && (asking || step == Step.READY || step == Step.MOUNTING)

    /** The answer whose world stands, or null while the person's own does. */
    var shown: FormDesign? = null
        private set

    suspend fun ask() {
        guarded("ai_prepare") {
            coroutineScope {
                val request = async { designer() }
                val due = launch { standInDue() }
                val early = select<AiResult?> {
                    request.onAwait { it }
                    due.onJoin { null }
                }
                due.cancel()
                var stoodIn = false
                if (early == null) {
                    log("ai_stand_in")
                    stoodIn = take(fallback())
                }
                val answer = early ?: request.await()
                if (over) return@coroutineScope
                when (answer) {
                    is AiResult.Unavailable -> {
                        log("ai_unavailable reason=${answer.reason}")
                        if (!stoodIn) stoodIn = take(fallback())
                    }
                    is AiResult.Designed -> {
                        log("ai_answered")
                        if (!take(answer.design)) {
                            log("ai_unavailable reason=NOT_BUILT")
                            if (!stoodIn) stoodIn = take(fallback())
                        } else {
                            stoodIn = true
                        }
                    }
                }
                asking = false
                if (!stoodIn && !over) {
                    timeline.releaseWait(generation)
                    over = true
                }
            }
        }
    }

    /** Prepares the world of [design]. False means there is nothing to show and another may be tried. */
    private suspend fun take(design: FormDesign?): Boolean {
        if (over) return true
        if (design == null) return false
        val built = second.prepare(design)
        // Too late: the stage was cancelled in the meantime.
        if (over) {
            built?.let(second::free)
            return true
        }
        if (built == null) return false
        val made = Made(design, built)
        when (step) {
            Step.CHANGING -> later = made
            else -> {
                // It takes the place of a stand-in that is not in view yet.
                if (step == Step.MOUNTING) second.drop()
                queue.clear()
                coming?.let { second.free(it.scene) }
                coming = made
                step = Step.READY
            }
        }
        return true
    }

    /** Call it after the timeline has ticked, with the time of this frame, and before the stage draws. */
    fun frame(dtSec: Float = 0.05f) {
        if (over) return
        guarded("ai_change") {
            when (step) {
                Step.READY -> when (timeline.phase) {
                    EnterWorldTimeline.Phase.WAITING_INK -> mount()
                    EnterWorldTimeline.Phase.STEADY ->
                        if (waitedSec < MOST_WAIT_FOR_QUIET_SECONDS && playedWith()) waitedSec += dtSec else mount()
                    else -> Unit
                }
                Step.MOUNTING -> {
                    if (queue.isNotEmpty()) drain(queue)
                    if (queue.isEmpty() && timeline.onChange(generation)) {
                        step = Step.CHANGING
                        log("ai_change_start")
                    }
                }
                Step.CHANGING -> if (!timeline.isChanging) {
                    second.commit()
                    shown = coming?.design
                    coming = later
                    later = null
                    waitedSec = 0f
                    step = if (coming != null) Step.READY else Step.IDLE
                }
                Step.IDLE -> Unit
            }
        }
    }

    private fun mount() {
        queue = second.mount(coming!!.scene)
        step = Step.MOUNTING
    }

    /** On Return, Reset and when the stage closes. What is mounted stays in view until the stage releases it with the first world. */
    fun cancel() {
        freeScenes()
        over = true
    }

    private inline fun guarded(stage: String, block: () -> Unit) {
        runWorldBuildSafely(stage, log, onFailure = {
            over = true
            freeScenes()
            timeline.releaseWait(generation)
            timeline.abandonChange()
            // A fault in here must not reach the first world either.
            runWorldBuildSafely("ai_drop", log) { second.drop() }
        }, block)
    }

    private fun freeScenes() {
        queue.clear()
        // A scene that is changing over was uploaded completely and belongs to the stage.
        if (step != Step.CHANGING) coming?.let { second.free(it.scene) }
        coming = null
        later?.let { second.free(it.scene) }
        later = null
    }

    companion object {
        /** A usual answer takes 8 to 30 seconds. After this the person gets the being made on the device meanwhile. */
        const val STAND_IN_MS = 25_000L
        const val MOST_WAIT_FOR_QUIET_SECONDS = 10f
    }
}
