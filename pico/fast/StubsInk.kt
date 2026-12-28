package dev.inkweaver.app.content

// Paper data from FreeInkState.kt without its Compose dependencies. Only tools/fast.sh sees these.
data class PaperPoint(val x: Float, val y: Float)

data class InkStroke(
    val id: Long,
    val points: List<PaperPoint>,
    val speeds: List<Float> = emptyList(),
    val pressures: List<Float> = emptyList(),
    val releasedAtNanos: Long = 0L,
    val fine: Float = 1f,
)

object FreeInkState {
    const val PAPER_MIN_X = -0.50f
    const val PAPER_MAX_X = 0.50f
    const val PAPER_MIN_Y = -0.26f
    const val PAPER_MAX_Y = 0.26f
}

internal data class PaperSpot(val u: Float, val v: Float)

internal enum class SealKind { FIRST, SECOND }
