package dev.inkweaver.app.content

import android.content.Context
import android.graphics.Typeface
import android.util.Log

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
