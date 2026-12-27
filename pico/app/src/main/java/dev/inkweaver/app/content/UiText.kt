package dev.inkweaver.app.content

/**
 * Every English sentence and label on screen. Besides these, the person only reads the title and the scroll's name,
 * story, and nature (from the AI, or from `LocalDesign`). No failure has a text: something living always comes.
 */
internal object UiText {
    const val TITLE = "Inkweaver"

    /** On the empty sheet, until the first stroke. */
    const val INVITE = "Draw anything, then press Enter."
    const val EDIT_HINT = "Drag any line to move it"
    const val DRAW = "Draw"
    const val EDIT = "Edit"
    const val UNDO = "Undo"
    const val CLEAR = "Clear"
    const val ENTER = "Enter"

    /** Inside the world. */
    const val SCROLL = "Scroll"
    const val BACK = "Back to paper"
    const val NEW_DRAWING = "New drawing"
}
