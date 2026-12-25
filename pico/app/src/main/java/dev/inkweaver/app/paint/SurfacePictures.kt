package dev.inkweaver.app.paint

/**
 * The two pictures of one flat surface, ink and colour, and the pair that comes next. The next pair waits on the GPU while the
 * old one is in view. In the moment when all is ink nobody sees the colour layers, so one of them carries the next ink in over
 * the old one, and while all is colour the ink layer carries the next colour under it: see [cover]. Every texture [T] is
 * closed once.
 */
internal class SurfacePictures<K : Any, T : Any>(
    private val showInk: (T) -> Unit,
    /** Binds all colour layers, the covering one too. */
    private val showColor: (T) -> Unit,
    private val showCover: (T) -> Unit,
    private val close: (T) -> Unit,
) {
    private class Shown<K, T>(val key: K, val color: T, val ink: T)

    private val slot = AtomicTextureKey<K>()
    private var shown: Shown<K, T>? = null
    private var next: Shown<K, T>? = null
    private var half: T? = null
    private var covered = false

    /** What is in view, or null when nothing complete is. */
    val key: K? get() = slot.key
    val hasNext: Boolean get() = next != null

    fun addColor(texture: T) {
        dropNext()
        half = texture
    }

    fun addInk(key: K, texture: T) {
        val color = half
        if (color == null) {
            close(texture)
            error("Ink without colour")
        }
        next = Shown(key, color, texture)
        half = null
    }

    /**
     * From now on the covering colour layer shows the next ink: fade it in while the bloom is at 0. With [inColour] the ink
     * layer shows the next colour instead: fade the old colour out over it.
     */
    fun cover(inColour: Boolean = false) {
        val n = next ?: return
        if (!covered) { if (inColour) showInk(n.color) else showCover(n.ink) }
        covered = true
    }

    /** The next pair takes over and the old one goes. If binding fails, [dropNext] brings the old one back. */
    fun settle() {
        val n = next ?: return
        slot.bindPair(n.key, bindColor = { showColor(n.color) }, bindInk = { showInk(n.ink) })
        shown?.let { close(it.color); close(it.ink) }
        shown = n
        next = null
        covered = false
    }

    fun dropNext() {
        val old = shown
        if (old != null && (covered || slot.key == null)) slot.bindPair(old.key, { showColor(old.color) }, { showInk(old.ink) })
        covered = false
        half?.let(close)
        half = null
        next?.let { close(it.color); close(it.ink) }
        next = null
    }

    fun release() {
        slot.clear()
        for (t in listOfNotNull(half, next?.color, next?.ink, shown?.color, shown?.ink)) close(t)
        half = null; next = null; shown = null
        covered = false
    }
}
