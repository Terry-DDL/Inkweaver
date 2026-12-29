package dev.inkweaver.app.content

import android.content.Context
import android.graphics.Typeface
import android.util.Log

/**
 * Every English sentence on screen, each shown the first time only. Besides these, the person only reads the scroll's
 * name, story, and nature (from the AI, or from `LocalDesign`). No failure has a text: something living always comes.
 */
internal object UiText {
    /** On the empty sheet, until the first stroke. */
    const val DRAW = "Draw anything"
    const val UNDO = "Touch the water to undo"
    const val SEAL = "Press the seal"
    const val HAND = "Rest your hand here"
    const val BRUSH = "Take the brush"
    const val PATH = "Draw a path on the ground"
    const val FOLLOW = "It follows your line"
    /** For what never leaves its place, or a world with no being: the line itself blooms. */
    const val BLOOM = "Flowers open along your line"
    const val PUT_BACK = "Touch to put it back"
    const val STORY = "Touch to read its story"
    const val HOME = "Hold to go home"
    const val SCROLL = "Take a new scroll"
}

/** The one typeface of everything that is read. A letter it lacks comes from the system's fonts. */
internal object AppFont {
    var face: Typeface = Typeface.SERIF
        private set
    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        try {
            face = Typeface.createFromAsset(context.assets, "fonts/Fondamento-Regular.ttf")
        } catch (failure: RuntimeException) {
            Log.w("AppFont", "Could not load the typeface", failure)
        }
    }
}
