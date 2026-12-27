package dev.inkweaver.app.content

/**
 * Every English sentence on screen, each shown the first time only. Besides these, the person only reads the scroll's
 * name, story, and nature (from the AI, or from `LocalDesign`). No failure has a text: something living always comes.
 */
internal object UiText {
    /** Faint on the empty sheet, until the first stroke. */
    const val INVITE = "Draw anything. Then press the red seal."

    /** Beside the second seal in the world. */
    const val END_HINT = "Press to end this world."
}
