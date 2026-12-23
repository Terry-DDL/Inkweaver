package dev.inkweaver.app.paint

import android.graphics.Bitmap
import com.pico.spatial.core.ecs.resource.TextureResource
import dev.inkweaver.app.form.CancelCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

/** Paints the near ground of one world in the background, once, and hands its bitmaps or uploaded textures over once. */
class NearGroundPicture internal constructor(internal val key: NearGroundKey, paint: (CancelCheck) -> GroundPicture) {
    private val pictures = OneTimePicture(paint) { p ->
        WorldTextures.GroundBitmaps(color = bitmap(p.color, p.size), ink = bitmap(p.ink, p.size))
    }
    private val uploadedRef = AtomicReference<WorldTextures.UploadedTexPair?>(null)

    val isReady: Boolean get() = pictures.isReady || uploadedRef.get() != null

    suspend fun prepare() = withContext(Dispatchers.Default) {
        val cancel = CancelCheck { !isActive }
        pictures.prepare(cancel)
        val bitmaps = pictures.take() ?: return@withContext
        var col: TextureResource? = null
        var ink: TextureResource? = null
        try {
            cancel.check()
            col = WorldTextures.uploadBitmap(bitmaps.color, "inkweaver_near_c", premultiplied = false)
            cancel.check()
            ink = WorldTextures.uploadBitmap(bitmaps.ink, "inkweaver_near_m", premultiplied = false)
            uploadedRef.getAndSet(WorldTextures.UploadedTexPair(col, ink))?.close()
        } catch (t: Throwable) {
            col?.close()
            ink?.close()
            bitmaps.recycle()
            throw t
        }
    }

    internal fun take(): WorldTextures.GroundBitmaps? = pictures.take()
    internal fun takeTextures(): WorldTextures.UploadedTexPair? = uploadedRef.getAndSet(null)

    fun recycle() {
        pictures.take()?.recycle()
        uploadedRef.getAndSet(null)?.close()
    }

    private companion object {
        fun bitmap(pixels: IntArray, size: Int): Bitmap =
            Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).apply { isPremultiplied = false }
    }
}
