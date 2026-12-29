package dev.inkweaver.app.content

import android.content.Context
import kotlin.math.PI
import kotlin.math.cos

/** A step of the first visit and the few words that go with it. */
internal enum class Step(val words: String) {
    DRAW(UiText.DRAW),
    SEAL(UiText.SEAL),
    HAND(UiText.HAND),
    BRUSH(UiText.BRUSH),
    HOME(UiText.HOME),
    SCROLL(UiText.SCROLL),
}

/** The step whose words go with what glows. */
internal val Next.step: Step
    get() = when (this) {
        Next.SHEET -> Step.DRAW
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

internal const val PULSE_S = 1.3f
private const val DIMMEST = 0.15f

/** How bright the light of what comes next is, between 15 and 100 percent. */
internal fun pulse(seconds: Float): Float =
    DIMMEST + (1f - DIMMEST) * (0.5f - 0.5f * cos(seconds * 2f * PI.toFloat() / PULSE_S))
