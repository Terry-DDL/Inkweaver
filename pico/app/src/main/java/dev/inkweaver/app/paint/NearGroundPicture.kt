package dev.inkweaver.app.paint

import android.graphics.Bitmap
import dev.inkweaver.app.form.CancelCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Paints the near ground of one world in the background, once, and hands its bitmaps over once. */
class NearGroundPicture internal constructor(internal val key: NearGroundKey, paint: (CancelCheck) -> GroundPicture) {
    private val pictures = OneTimePicture(paint) { p ->
        WorldTextures.GroundBitmaps(color = bitmap(p.color, p.size), ink = bitmap(p.ink, p.size))
    }

    val isReady: Boolean get() = pictures.isReady

    suspend fun prepare() = withContext(Dispatchers.Default) { pictures.prepare(CancelCheck { !isActive }) }

    internal fun take(): WorldTextures.GroundBitmaps? = pictures.take()

    fun recycle() {
        pictures.take()?.let { p -> for (b in listOf(p.color, p.ink)) if (!b.isRecycled) b.recycle() }
    }

    private companion object {
        fun bitmap(pixels: IntArray, size: Int): Bitmap =
            Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).apply { isPremultiplied = false }
    }
}
