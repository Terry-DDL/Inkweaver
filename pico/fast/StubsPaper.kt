package dev.inkweaver.app.paint

/** What the desktop renderer needs of the paper place, whose own file needs the engine. Only for tools/fast.sh. */
internal object PaperPlace {
    const val SEED = 201L
}

internal object PaperPlaceTones {
    fun soften(ridge: PaintedBatch, palette: MoodPalette): PaintedBatch = ridge
}
