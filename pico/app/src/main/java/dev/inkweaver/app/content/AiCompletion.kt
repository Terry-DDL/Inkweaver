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
                    timeline.releaseWait(generation)
                    end("ai_unavailable reason=${answer.reason}")
                }
                is AiResult.Designed -> {
                    log("ai_answered")
                    step = Step.PREPARING
                    design = answer.design
                    val made = second.prepare(answer.design)
                    when {
                        made == null -> if (step != Step.OVER) {
                            timeline.releaseWait(generation)
                            end("ai_unavailable reason=NOT_BUILT")
                        }
                        // Too late: the stage was cancelled in the meantime.
                        step == Step.OVER -> second.free(made)
                        else -> { scene = made; step = Step.READY }
                    }
                }
            }
        }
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

    private fun end(reason: String) {
        log(reason)
        step = Step.OVER
    }

    private fun freeScene() {
        queue.clear()
        scene?.let(second::free)
        scene = null
    }
}
