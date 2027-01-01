package dev.inkweaver.app.content

import android.content.Context
import kotlin.math.PI
import kotlin.math.cos

/** A step of the first visit and the few words that go with it. */
internal enum class Step(val words: String, /** Seen for so long, it counts as done. */ val lasts: Float? = null) {
    DRAW(UiText.DRAW),
    UNDO(UiText.UNDO, 6f),
    SEAL(UiText.SEAL),
    HAND(UiText.HAND),
    BRUSH(UiText.BRUSH),
    PATH(UiText.PATH),
    FOLLOW(UiText.FOLLOW, FOLLOW_SEC),
    BLOOM(UiText.BLOOM, FOLLOW_SEC),
    PUT_BACK(UiText.PUT_BACK),
    STORY(UiText.STORY, 6f),
    HOME(UiText.HOME),
    SCROLL(UiText.SCROLL),
}

/** The step whose words go with what glows. */
internal val Next.step: Step
    get() = when (this) {
        Next.SHEET -> Step.DRAW
        Next.BOWL -> Step.UNDO
        Next.PATH -> Step.PATH
        Next.FOLLOW -> Step.FOLLOW
        Next.BLOOM -> Step.BLOOM
        Next.PUT_BACK -> Step.PUT_BACK
        Next.STORY -> Step.STORY
        Next.RED_SEAL -> Step.SEAL
        Next.HAND -> Step.HAND
        Next.BRUSH -> Step.BRUSH
        Next.JADE_SEAL -> Step.HOME
        Next.PAPER -> Step.SCROLL
    }

/** The steps the person has done at some time: their words never come again. [save] keeps them over restarts. */
internal class Learned(saved: Set<String>, private val save: (Set<String>) -> Unit) {
    private val done = saved.toHashSet()

    fun has(step: Step) = step.name in done

    /** Done, whether or not its words were ever shown. */
    fun did(step: Step) {
        if (done.add(step.name)) save(done.toSet())
    }

    private var finishedSeen = false

    /** The sheet that lies on the desk. A blank one after a finished one is a new scroll taken. */
    fun sheet(finished: Boolean, blank: Boolean) {
        if (finished) finishedSeen = true else if (blank && finishedSeen) did(Step.SCROLL)
    }

    fun forget() {
        finishedSeen = false
        done.clear()
        save(emptySet())
    }

    /** The one line to be seen: that of what glows, unless it is learned or everything is to keep silent. */
    fun line(next: Next?, silent: Boolean): Step? = next?.step?.takeIf { !silent && !has(it) }

    companion object {
        fun of(context: Context): Learned {
            val store = context.getSharedPreferences("first_time", Context.MODE_PRIVATE)
            return Learned(store.getStringSet("done", null).orEmpty()) { store.edit().putStringSet("done", it).apply() }
        }
    }
}

/**
 * Whether a line is being drawn now. At the desk the hand has the brush wherever it points at the paper, so there only
 * the pen on the paper counts: who has just come with the hand over the sheet has to read what to do.
 */
internal fun drawsNow(inWorld: Boolean, ofBrush: Boolean, dragged: Boolean, penDown: Boolean, brushHome: Boolean): Boolean = when {
    ofBrush -> dragged
    !inWorld -> penDown
    else -> !brushHome
}

/**
 * Whether the light and the words of [next] can be seen this frame.
 * The way home is one cue: a ground stroke keeps both parts back, and an idle brush hides neither.
 * [silent] is [keptBack]. [drawing] is [drawsNow]. [stroke] is a ground drag that is drawing now.
 * Other cues stay as they were.
 */
internal fun cueVisible(next: Next?, silent: Boolean, drawing: Boolean, stroke: Boolean): Pair<Boolean, Boolean> {
    if (next == Next.JADE_SEAL) {
        val back = silent || stroke
        return !back to !back
    }
    return !silent to !(silent || drawing)
}

/** How long the line that is being seen has been there, for those that go by themselves. */
internal class Saying(private val learned: Learned) {
    private var on: Step? = null
    private var sec = 0f
    private var undoSaid = false

    /** Every frame, with the [line] that is to be seen. The next stroke after the bowl's words ends them. */
    fun hear(line: Step?, dt: Float, penDown: Boolean) {
        if (penDown && undoSaid) learned.did(Step.UNDO)
        if (line != on) {
            // Its turn ended with its time: the frame that ended it is the one that was missing.
            on?.let { if (sec >= (it.lasts ?: Float.MAX_VALUE) - LAST_FRAME_SEC) learned.did(it) }
            on = line
            sec = 0f
        } else sec += dt
        if (line == Step.UNDO) undoSaid = true
        val lasts = line?.lasts ?: return
        if (sec >= lasts) learned.did(line)
    }
}

private const val LAST_FRAME_SEC = 0.3f

internal const val PULSE_S = 1.3f
private const val DIMMEST = 0.15f

/** How bright the light of what comes next is, between 15 and 100 percent. */
internal fun pulse(seconds: Float): Float =
    DIMMEST + (1f - DIMMEST) * (0.5f - 0.5f * cos(seconds * 2f * PI.toFloat() / PULSE_S))
