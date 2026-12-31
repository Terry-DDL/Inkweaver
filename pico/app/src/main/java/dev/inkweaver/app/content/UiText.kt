package dev.inkweaver.app.content

/**
 * Every English sentence on screen, each shown the first time only. Besides these, the person only reads the scroll's
 * name, story, and nature (from the AI, or from `LocalDesign`). No failure has a text: something living always comes.
 */
internal object UiText {
    /** On the empty sheet, until the first stroke. */
    const val DRAW = "Draw anything"
    const val UNDO = "Touch the water to undo"
    const val SEAL = "Press the seal"
    const val HAND = "Rest your hand on what you drew"
    const val BRUSH = "Take the brush"
    const val PATH = "Draw a path on the ground"
    const val FOLLOW = "It follows your line"
    /** For what never leaves its place, or a world with no being: the line itself blooms. */
    const val BLOOM = "Flowers open along your line"
    const val PUT_BACK = "Touch to put it back"
    const val STORY = "Touch to read its story"
    const val HOME = "Touch to go home"
    const val SCROLL = "Take a new scroll"
}
