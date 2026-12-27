package dev.inkweaver.app.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PreparedSceneCacheTest {

    @Test
    fun sceneBuiltForCurrentRevisionIsStoredAndUsedOnce() {
        val cache = PreparedSceneCache<String>()
        val rejected = cache.storeIfCurrent(
            builtForRevision = 3,
            currentRevision = 3,
            hasStrokes = true,
            value = "scene_v3",
        )
        assertNull(rejected)
        assertEquals(3, cache.revision)

        val (hit, stale) = cache.takeIfMatches(3)
        assertEquals("scene_v3", hit)
        assertNull(stale)
        assertNull(cache.revision)

        // Second consume on same revision must miss.
        val (hit2, stale2) = cache.takeIfMatches(3)
        assertNull(hit2)
        assertNull(stale2)
    }

    @Test
    fun afterNewStrokeUndoOrResetEarlierSceneIsNeverUsed() {
        val ink = FreeInkState()
        val cache = PreparedSceneCache<String>()

        // Draw stroke #1 and cache its scene.
        ink.beginStroke(PaperPoint(-0.1f, 0f))
        ink.appendStrokePoint(PaperPoint(0.1f, 0f))
        ink.endStroke()
        val revAfterStroke1 = ink.revision
        assertNull(cache.storeIfCurrent(revAfterStroke1, ink.revision, ink.strokes.isNotEmpty(), "scene_stroke1"))

        // 1. New stroke arrives: older cached scene must NOT be used; late build for older rev must be rejected.
        ink.beginStroke(PaperPoint(-0.1f, 0.1f))
        ink.appendStrokePoint(PaperPoint(0.1f, 0.1f))
        ink.endStroke()
        val revAfterStroke2 = ink.revision
        val (hitAfterStroke, staleAfterStroke) = cache.takeIfMatches(revAfterStroke2)
        assertNull(hitAfterStroke)
        assertEquals("scene_stroke1", staleAfterStroke)

        val lateStroke1 = "late_scene_stroke1"
        assertSame(lateStroke1, cache.storeIfCurrent(revAfterStroke1, ink.revision, ink.strokes.isNotEmpty(), lateStroke1))
        assertNull(cache.revision)

        // 2. Cache stroke2 scene, then Undo: scene for stroke2 must NOT be used.
        assertNull(cache.storeIfCurrent(revAfterStroke2, ink.revision, ink.strokes.isNotEmpty(), "scene_stroke2"))
        ink.washLast()
        val revAfterUndo = ink.revision
        val (hitAfterUndo, staleAfterUndo) = cache.takeIfMatches(revAfterUndo)
        assertNull(hitAfterUndo)
        assertEquals("scene_stroke2", staleAfterUndo)

        // 3. Cache Undo scene, then Reset: scene must NOT be used and empty paper rejects stores.
        assertNull(cache.storeIfCurrent(revAfterUndo, ink.revision, ink.strokes.isNotEmpty(), "scene_after_undo"))
        ink.reset()
        val revAfterReset = ink.revision
        val (hitAfterReset, staleAfterReset) = cache.takeIfMatches(revAfterReset)
        assertNull(hitAfterReset)
        assertEquals("scene_after_undo", staleAfterReset)

        val sceneForEmpty = "scene_empty"
        assertSame(sceneForEmpty, cache.storeIfCurrent(revAfterReset, ink.revision, ink.strokes.isNotEmpty(), sceneForEmpty))
        assertNull(cache.revision)
    }
}
