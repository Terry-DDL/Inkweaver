package dev.inkweaver.app.content

import dev.inkweaver.app.ai.AiResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.paint.UploadTask
import dev.inkweaver.app.paint.runWorldBuildSafely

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
 * Completes one entered drawing: asks the AI, prepares its world, and changes over when both are ready. Run [ask] beside the
 * frame loop and call [frame] once a frame, both on the main thread. Every fault ends here with one log line, and the person's
 * own world stays. It never leads back to the paper.
 */
internal class AiCompletion<S : Any>(
    private val timeline: EnterWorldTimeline,
    private val second: SecondWorld<S>,
    private val designer: suspend () -> AiResult,
    private val drain: (ArrayDeque<UploadTask>) -> Unit,
    private val log: (String) -> Unit,
    /** The being made on the device, for when the AI gives none. Null leaves the person's own world. */
    private val fallback: suspend () -> FormDesign? = { null },
) {
    private enum class Step { ASKING, PREPARING, READY, MOUNTING, CHANGING, OVER }

    private val generation = timeline.generation
    private var step = Step.ASKING
    private var design: FormDesign? = null
    private var scene: S? = null
    private var queue = ArrayDeque<UploadTask>()

    /** The AI has not failed, and its world is not in view yet. */
    val isPainting: Boolean get() = step < Step.CHANGING

    /** The answer whose world stands, or null while the person's own does. */
    var shown: FormDesign? = null
        private set

    suspend fun ask() {
        guarded("ai_prepare") {
            val answer = designer()
            if (step == Step.OVER) return
            when (answer) {
                is AiResult.Unavailable -> {
                    log("ai_unavailable reason=${answer.reason}")
                    if (!take(fallback())) giveUp()
                }
                is AiResult.Designed -> {
                    log("ai_answered")
                    if (!take(answer.design)) {
                        log("ai_unavailable reason=NOT_BUILT")
                        if (!take(fallback())) giveUp()
                    }
                }
            }
        }
    }

    /** Prepares the world of [made]. False means there is nothing to show and another may be tried. */
    private suspend fun take(made: FormDesign?): Boolean {
        if (step == Step.OVER) return true
        if (made == null) return false
        step = Step.PREPARING
        design = made
        val built = second.prepare(made)
        when {
            // Too late: the stage was cancelled in the meantime.
            step == Step.OVER -> built?.let(second::free)
            built == null -> return false
            else -> { scene = built; step = Step.READY }
        }
        return true
    }

    private fun giveUp() {
        if (step == Step.OVER) return
        timeline.releaseWait(generation)
        step = Step.OVER
    }

    /** Call it after the timeline has ticked and before the stage draws. */
    fun frame() {
        guarded("ai_change") {
            when (step) {
                Step.READY -> if (timeline.phase == EnterWorldTimeline.Phase.WAITING_INK || timeline.phase == EnterWorldTimeline.Phase.STEADY) {
                    queue = second.mount(scene!!)
                    step = Step.MOUNTING
                }
                Step.MOUNTING -> {
                    if (queue.isNotEmpty()) drain(queue)
                    if (queue.isEmpty() && timeline.onChange(generation)) {
                        scene = null
                        step = Step.CHANGING
                        log("ai_change_start")
                    }
                }
                Step.CHANGING -> if (!timeline.isChanging) {
                    second.commit()
                    shown = design
                    step = Step.OVER
                }
                else -> Unit
            }
        }
    }

    /** On Return, Reset and when the stage closes. What is mounted stays in view until the stage releases it with the first world. */
    fun cancel() {
        freeScene()
        step = Step.OVER
    }

    private inline fun guarded(stage: String, block: () -> Unit) {
        runWorldBuildSafely(stage, log, onFailure = {
            step = Step.OVER
            freeScene()
            timeline.releaseWait(generation)
            timeline.abandonChange()
            // A fault in here must not reach the first world either.
            runWorldBuildSafely("ai_drop", log) { second.drop() }
        }, block)
    }

    private fun freeScene() {
        queue.clear()
        scene?.let(second::free)
        scene = null
    }
}
