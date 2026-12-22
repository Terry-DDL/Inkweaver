package dev.inkweaver.app.content

/**
 * Pure-Kotlin freshness gate that prevents any scene built for an outdated drawing revision from
 * being stored or reused after a new stroke, Undo, or Reset.
 */
internal class PreparedSceneCache<T> {
    private var entryRevision: Int? = null
    private var entryValue: T? = null

    val revision: Int? get() = entryRevision

    /**
     * Stores [value] only when [builtForRevision] still matches [currentRevision] and the paper
     * has strokes. Returns any displaced or rejected value so the caller can release its resources.
     */
    fun storeIfCurrent(
        builtForRevision: Int,
        currentRevision: Int,
        hasStrokes: Boolean,
        value: T,
    ): T? {
        if (!hasStrokes || builtForRevision != currentRevision) {
            return value
        }
        val previous = entryValue
        entryRevision = builtForRevision
        entryValue = value
        return previous
    }

    /**
     * Consumes and returns `(hit, staleToDispose)`. A cached scene is returned ONLY when its
     * revision matches [requestedRevision]; any mismatched entry is cleared and returned for disposal.
     */
    fun takeIfMatches(requestedRevision: Int): Pair<T?, T?> {
        val current = entryValue
        val rev = entryRevision
        entryValue = null
        entryRevision = null
        return if (current != null && rev == requestedRevision) {
            current to null
        } else {
            null to current
        }
    }

    /** Clears the cache (e.g. on Reset, empty canvas, or dispose) and returns the removed value. */
    fun clear(): T? {
        val previous = entryValue
        entryValue = null
        entryRevision = null
        return previous
    }
}
