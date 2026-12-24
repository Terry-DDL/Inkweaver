package dev.inkweaver.app.paint

import android.graphics.Bitmap
import com.pico.spatial.core.ecs.resource.TextureResource
import dev.inkweaver.app.form.CancelCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Holds one uploaded pair that a background upload hands over once. The hazard it closes: a cancel during the last upload
 * runs [recycle] while [store] is already building its pair, so the pair would land in the slot after the free. [store]
 * and [recycle] share one lock, and once recycled a stored pair is closed at once instead of leaking.
 */
internal class UploadHolder<P : Any>(private val close: (P) -> Unit) {
    private var held: P? = null
    private var recycled = false

    @Synchronized
    fun present(): Boolean = held != null

    /** Stores [pair], or closes it when [recycle] has already run. The check and the set share one lock. */
    @Synchronized
    fun store(pair: P) {
        if (recycled) {
            close(pair)
        } else {
            held?.let(close)
            held = pair
        }
    }

    @Synchronized
    fun take(): P? = held.also { held = null }

    @Synchronized
    fun recycle() {
        recycled = true
        held?.let(close)
        held = null
    }
}

/** Paints the near ground of one world in the background, once, and hands its bitmaps or uploaded textures over once. */
class NearGroundPicture internal constructor(internal val key: NearGroundKey, paint: (CancelCheck) -> GroundPicture) {
    private val pictures = OneTimePicture(paint) { p ->
        WorldTextures.GroundBitmaps(color = bitmap(p.color, p.size), ink = bitmap(p.ink, p.size))
    }
    private val uploaded = UploadHolder<WorldTextures.UploadedTexPair> { it.close() }

    val isReady: Boolean get() = pictures.isReady || uploaded.present()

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
            uploaded.store(WorldTextures.UploadedTexPair(col, ink))
        } catch (t: Throwable) {
            col?.close()
            ink?.close()
            bitmaps.recycle()
            throw t
        }
    }

    internal fun take(): WorldTextures.GroundBitmaps? = pictures.take()
    internal fun takeTextures(): WorldTextures.UploadedTexPair? = uploaded.take()

    fun recycle() {
        pictures.take()?.recycle()
        uploaded.recycle()
    }

    private companion object {
        fun bitmap(pixels: IntArray, size: Int): Bitmap =
            Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).apply { isPremultiplied = false }
    }
}
