package dev.inkweaver.app.paint

import dev.inkweaver.app.content.smoothstep
import dev.inkweaver.app.form.CancelCheck

/** The near ground shows what stands on it, so its picture belongs to one [source] (strokes or design) and seed. */
data class NearGroundKey(val source: Any, val seed: Long, val ground: GroundTextureKey)

/** Draw order of everything flat below the world. The world itself starts at [WORLD]. */
internal object EnvironmentOrder {
    const val SKY_INK = 0
    const val SKY_COLOR = 1
    const val CELESTIAL_INK = 2
    const val CELESTIAL_COLOR = 3
    const val GROUND_INK = 4
    const val NEAR_INK = 5
    const val FIRST_RING = 6
    const val GROUND_COLOR = 11
    const val NEAR_COLOR = 12
    const val REFLECTION_INK = 13
    const val REFLECTION_COLOR = 14
    const val RIPPLE_INK = 15
    const val RIPPLE_COLOR = 16
    const val CAUSTICS = 17
    const val SEA_SURFACE = 18
    const val WORLD = 19

    /** Past every order that a world uses, so that the light lies over what is behind it. */
    const val LIGHT_SHAFTS = 236

    /** Drawn last. */
    const val INK_DROPS = 240
}

/**
 * Weights of ink, inner ring, outer ring and whole disc at [progress]. The rings run with the first two rings of the large
 * ground. The disc covers ink and rings completely before they go, and goes with them early to save fill rate.
 */
internal fun nearGroundWeights(progress: Float): FloatArray {
    val p = progress.coerceIn(0f, 1f)
    val (a, b) = GroundBloomWeights.RING_WINDOWS
    val under = 1f - smoothstep(0.60f, 0.70f, p)
    return floatArrayOf(under, smoothstep(a.first, a.second, p) * under, smoothstep(b.first, b.second, p) * under, smoothstep(0.42f, 0.60f, p))
}

/** Full at once for a picture that is there before the world shows, and a soft fade for one that comes later. */
internal class Reveal {
    var amount = 1f
        private set
    private var since: Float? = null
    private var fading = false

    fun reset() {
        amount = 1f; since = null; fading = false
    }

    fun arrived(worldVisible: Boolean) {
        fading = worldVisible
        since = null
        amount = if (worldVisible) 0f else 1f
    }

    /** True when [amount] changed. */
    fun advance(timeSec: Float): Boolean {
        if (!fading) return false
        val start = since ?: timeSec.also { since = it }
        amount = smoothstep(0f, SECONDS, timeSec - start)
        if (amount >= 1f) fading = false
        return true
    }

    companion object {
        const val SECONDS = 1.2f
    }
}

/** Runs [make] at most once and lets go of what it captured, then of the result, so that no large array outlives its use. */
internal class OneTimePicture<S, T : Any>(make: (CancelCheck) -> S, private val convert: (S) -> T) {
    private var make: ((CancelCheck) -> S)? = make
    @Volatile private var result: T? = null

    val isReady: Boolean get() = result != null

    /** After a cancelled or failed run the next call starts again. Only background callers wait for each other. */
    @Synchronized
    fun prepare(cancel: CancelCheck) {
        val paint = make ?: return
        result = convert(paint(cancel))
        make = null
    }

    fun take(): T? = result.also { result = null }
}
