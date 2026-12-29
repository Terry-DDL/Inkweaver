package dev.inkweaver.app.content

import dev.inkweaver.app.ai.AiResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.paint.UploadTask
import dev.inkweaver.app.paint.runWorldBuildSafely
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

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
    /** The person's own inflated drawing, for when no design can be built at all. */
    suspend fun prepareOwn(): S? = null
}

/**
 * Completes one entered drawing: asks the AI, prepares its world, and changes over when both are ready. Until the answer
 * comes, nothing stands in: the person sees the waiting world of ink. When there is no answer to show, because the AI
 * failed in whatever way or used up [patienceMs], the being made on the device comes on stage in the same way. Run [ask]
 * beside the frame loop and call [frame] once a frame, both on the main thread.
 * Every fault ends here with a log line. It never leads back to the paper.
 */
internal class AiCompletion<S : Any>(
    private val timeline: EnterWorldTimeline,
    private val second: SecondWorld<S>,
    private val designer: suspend () -> AiResult,
    private val drain: (ArrayDeque<UploadTask>) -> Unit,
    private val log: (String) -> Unit,
    /** The being made on the device, for when the AI gives none. Null leaves the person's own world. */
    private val fallback: suspend () -> FormDesign? = { null },
    /** True while the person is playing with what stands there, which a change should not interrupt. */
    private val playedWith: () -> Boolean = { false },
    /** How long to wait for the AI's answer. Building is governed by the entry's lifetime. */
    private val patienceMs: Long = patienceMs(0),
    /** How long after [ask] an answer that missed its deadline still changes the world. */
    private val lateMs: Long = 0L,
    /** True while the person reaches for Return: no standing world begins to change then, however long that lasts. */
    private val leaving: () -> Boolean = { false },
    /** Only for a build that hangs: how long an answer that arrived may take to be made before the first world shows. */
    private val buildWaitMs: Long = BUILD_WAIT_MS,
) {
    private enum class Step { IDLE, READY, MOUNTING, CHANGING }

    /** [design] is null for the person's own inflated drawing. */
    private class Made<S>(val design: FormDesign?, val scene: S)

    private val generation = timeline.generation
    private var step = Step.IDLE
    /** What is on its way into view. */
    private var coming: Made<S>? = null
    private var queue = ArrayDeque<UploadTask>()
    private var asking = true
    private var over = false
    private var waitedSec = 0f
    /** Completed by [frame]: true when the prepared world stands, false when it failed on the way. */
    private var stood = CompletableDeferred<Boolean>()

    /** The AI has not failed, and its world is not in view yet. */
    val isPainting: Boolean get() = !over && (asking || step == Step.READY || step == Step.MOUNTING)

    /** The answer whose world stands, or null while the person's own does. */
    var shown: FormDesign? = null
        private set

    suspend fun ask(): Unit = coroutineScope {
        val asked = TimeSource.Monotonic.markNow()
        var spare: Made<S>? = null
        var building = false
        // Building takes as long as a slow answer's last seconds: the own version is made beside them, ready to go up.
        val ahead = launch {
            delay(patienceMs - AHEAD_MS)
            building = true
            recovering { spare = ownBeing(); spare != null }
        }
        try {
            // The request lives past this wait. Once an answer is in hand, preparation must not use the request's clock.
            var answer: AiResult? = null
            val received = withTimeoutOrNull(patienceMs) { recovering { answer = designer(); true } }
            if (received == null) log("ai_unavailable reason=${AiResult.Reason.TOO_SLOW}")
            val readyAnswer = answer.takeIf { received == true }
            val release = if (readyAnswer is AiResult.Designed) {
                ahead.cancel()
                timeline.holdForAnswer(generation, true)
                launch {
                    delay(buildWaitMs)
                    if (!over) {
                        asking = false
                        timeline.releaseWait(generation)
                    }
                }
            } else null
            val prepared = try {
                readyAnswer != null && recovering { fromAi(readyAnswer) }
            } finally {
                release?.cancel()
            }
            if (prepared) {
                ahead.cancelAndJoin()
                spare?.let { second.free(it.scene) }
                spare = null
                if (standsAfterAll()) return@coroutineScope
            }
            timeline.holdForAnswer(generation, false)
            // Then the person's own version, by the same way. It gets no deadline: nothing comes after it.
            if (building) ahead.join() else ahead.cancel()
            val ready = spare?.also { spare = null }
            val stands = !over &&
                (ready?.let { keep(it.design, it.scene) } == true || recovering { take(fallback()) } || recovering { takeOwn() }) &&
                standsAfterAll()
            if (over) return@coroutineScope
            if (!stands) {
                asking = false
                timeline.releaseWait(generation)
            }
            // No answer and no failure in time: it may still come. A failure is final.
            if (received == null) changeLate(lateMs - asked.elapsedNow().inWholeMilliseconds)
        } finally {
            timeline.holdForAnswer(generation, false)
            ahead.cancel()
            spare?.let { second.free(it.scene) }
        }
    }

    /** The answer that missed the deadline changes what stands into the AI's world, once. */
    private suspend fun changeLate(leftMs: Long) {
        var answer: AiResult? = null
        withTimeoutOrNull(leftMs) { recovering { answer = designer(); true } }
        val late = answer ?: return
        if (over) return
        stood = CompletableDeferred()
        waitedSec = 0f
        log("ai_late")
        if (recovering { fromAi(late) }) standsAfterAll()
        asking = false
    }

    private suspend fun ownBeing(): Made<S>? {
        val design = fallback() ?: return null
        return second.prepare(design)?.let { Made(design, it) }
    }

    private suspend fun fromAi(answer: AiResult): Boolean {
        // Cancelled while the request was out.
        if (over) return true
        return when (answer) {
            is AiResult.Unavailable -> {
                log("ai_unavailable reason=${answer.reason}")
                false
            }
            is AiResult.Designed -> {
                log("ai_answered")
                take(answer.design).also { if (!it) log("ai_unavailable reason=NOT_BUILT") }
            }
        }
    }

    /** Waits until [frame] has put the prepared world on stage. False means that it failed there. */
    private suspend fun standsAfterAll(): Boolean {
        if (over) return true
        asking = false
        val done = stood.await()
        if (!done) {
            stood = CompletableDeferred()
            asking = true
        }
        return done
    }

    /** A fault of the AI's side counts as nothing to show. Cancelling goes through. */
    private suspend fun recovering(block: suspend () -> Boolean): Boolean =
        runWorldBuildSafely("ai_prepare", log) { block() } ?: false

    /** Prepares the world of [design]. False means there is nothing to show and another may be tried. */
    private suspend fun take(design: FormDesign?): Boolean {
        if (over) return true
        if (design == null) return false
        return keep(design, second.prepare(design))
    }

    private suspend fun takeOwn(): Boolean = over || keep(null, second.prepareOwn())

    private fun keep(design: FormDesign?, built: S?): Boolean {
        // Too late: the stage was cancelled in the meantime.
        if (over) {
            built?.let(second::free)
            return true
        }
        if (built == null) return false
        coming = Made(design, built)
        step = Step.READY
        return true
    }

    /** Call it after the timeline has ticked, with the time of this frame, and before the stage draws. */
    fun frame(dtSec: Float = 0.05f) {
        if (over) return
        runWorldBuildSafely("ai_change", log, onFailure = {
            freeScenes()
            step = Step.IDLE
            timeline.abandonChange()
            // A fault in here must not reach the first world either.
            runWorldBuildSafely("ai_drop", log) { second.drop() }
            // [ask] tries the next way, or ends the wait.
            stood.complete(false)
        }) {
            when (step) {
                Step.READY -> when (timeline.phase) {
                    EnterWorldTimeline.Phase.WAITING_INK -> mount()
                    EnterWorldTimeline.Phase.STEADY ->
                        if (waitedSec < MOST_WAIT_FOR_QUIET_SECONDS && playedWith()) waitedSec += dtSec else mount()
                    else -> Unit
                }
                Step.MOUNTING -> {
                    if (queue.isNotEmpty()) drain(queue)
                    val held = timeline.phase == EnterWorldTimeline.Phase.STEADY && leaving()
                    if (queue.isEmpty() && !held && timeline.onChange(generation)) {
                        step = Step.CHANGING
                        log("ai_change_start")
                    }
                }
                Step.CHANGING -> if (!timeline.isChanging) {
                    second.commit()
                    shown = coming?.design
                    coming = null
                    step = Step.IDLE
                    stood.complete(true)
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
        stood.complete(true)
    }

    private fun freeScenes() {
        queue.clear()
        // A scene that is changing over was uploaded completely and belongs to the stage.
        if (step != Step.CHANGING) coming?.let { second.free(it.scene) }
        coming = null
    }

    companion object {
        const val MOST_WAIT_FOR_QUIET_SECONDS = 10f

        /** From Enter to the AI's answer: an answer after 45 s is still in time. Below the 60 s of the bridge. */
        const val ENTRY_DEADLINE_MS = 50_000L
        /** A debug build took up to 51 s to make an answer's world. */
        const val BUILD_WAIT_MS = 120_000L
        /** This long before the patience ends the own version is built. It took up to 14 s on the emulator. */
        const val AHEAD_MS = 20_000L

        /** An answer that comes this long after Enter is still shown to a person who stayed. */
        const val LAST_ANSWER_MS = 90_000L

        fun lateMs(sinceEnterMs: Long) = (LAST_ANSWER_MS - sinceEnterMs).coerceAtLeast(0L)

        /** What is left for the AI, [sinceEnterMs] after Enter. */
        fun patienceMs(sinceEnterMs: Long) = (ENTRY_DEADLINE_MS - sinceEnterMs).coerceAtLeast(0L)
    }
}

/**
 * The requests to the AI, which live as long as the stage and not as long as one entry: an answer that comes after its
 * entry gave up is still received and remembered. Only another drawing stops the one before it.
 */
internal class LatestRequest<T>(private val scope: CoroutineScope) {
    private var key: Any? = null
    private var out: Deferred<Result<T>>? = null

    /** A fault is in the result and never reaches [scope]. */
    fun ask(key: Any, block: suspend () -> T): Deferred<Result<T>> {
        out?.takeIf { it.isActive }?.let { if (this.key == key) return it else it.cancel() }
        this.key = key
        return scope.async { runCatching { block() } }.also { out = it }
    }
}
