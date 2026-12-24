package dev.inkweaver.app.paint

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two ways a cancelled build lost GPU resources on `592d3b8`:
 * 1. a finished scene whose handback is cancelled is freed by [deliverOrRecycle] instead of dropped;
 * 2. a near-ground pair uploaded just after [UploadHolder.recycle] is closed at once, not leaked.
 * Both tests fail if either guard is removed.
 */
class CancelledBuildLeakTest {

    /** A finished scene that still owns resources until someone receives or frees it. */
    private class CountingScene : RecyclableScene {
        var recycled = 0; private set
        override fun recycleUnusedBitmaps() { recycled++ }
    }

    @Test
    fun aFinishedSceneWhoseHandbackIsCancelledIsRecycled() {
        val scene = CountingScene()
        var built: CountingScene? = null
        // The build succeeds, the scene is captured, then the handback is cancelled (as `withContext` would on resume).
        assertThrows(CancellationException::class.java) {
            deliverOrRecycle({ built?.recycleUnusedBitmaps() }) {
                built = scene
                throw CancellationException("return pressed after build")
            }
        }
        assertEquals("the lost scene must be freed exactly once", 1, scene.recycled)
    }

    @Test
    fun aPostBuildStepThatThrowsAlsoRecyclesTheScene() {
        val scene = CountingScene()
        var built: CountingScene? = null
        assertThrows(IllegalStateException::class.java) {
            deliverOrRecycle({ built?.recycleUnusedBitmaps() }) {
                built = scene
                check(false) { "near ground failed" }
            }
        }
        assertEquals(1, scene.recycled)
    }

    @Test
    fun aDeliveredSceneIsNeverRecycled() {
        val scene = CountingScene()
        var built: CountingScene? = null
        val got = deliverOrRecycle({ built?.recycleUnusedBitmaps() }) {
            built = scene
            scene
        }
        assertSame(scene, got)
        assertEquals("a scene the caller received must not be freed", 0, scene.recycled)
    }

    @Test
    fun aBuildThatYieldsNothingRecyclesNothing() {
        var built: CountingScene? = null
        val got = deliverOrRecycle<CountingScene?>({ built?.recycleUnusedBitmaps() }) { null }
        assertNull(got)
    }

    /** A counting fake GPU resource: it knows when it has been closed, and how often. */
    private class FakeResource {
        var closes = 0; private set
        val closed: Boolean get() = closes > 0
        fun close() { closes++ }
    }

    @Test
    fun aPairUploadedAfterRecycleIsClosedNotLeaked() {
        val holder = UploadHolder<FakeResource> { it.close() }
        val late = FakeResource()
        // Cancel freed the picture first; the last upload still produces a pair afterwards.
        holder.recycle()
        holder.store(late)
        assertTrue("a pair that lands after recycle must be closed", late.closed)
        assertEquals(1, late.closes)
        assertFalse("and never kept", holder.present())
        assertNull(holder.take())
    }

    @Test
    fun recycleClosesAStoredPairExactlyOnce() {
        val holder = UploadHolder<FakeResource> { it.close() }
        val pair = FakeResource()
        holder.store(pair)
        assertTrue(holder.present())
        holder.recycle()
        assertEquals(1, pair.closes)
        assertFalse(holder.present())
    }

    @Test
    fun aStoredPairIsHandedOverOnceAndNotClosedOnTake() {
        val holder = UploadHolder<FakeResource> { it.close() }
        val pair = FakeResource()
        holder.store(pair)
        assertSame(pair, holder.take())
        assertFalse("taking hands ownership over, it must not close", pair.closed)
        assertNull(holder.take())
    }

    @Test
    fun replacingAStoredPairClosesTheOldOne() {
        val holder = UploadHolder<FakeResource> { it.close() }
        val first = FakeResource()
        val second = FakeResource()
        holder.store(first)
        holder.store(second)
        assertEquals(1, first.closes)
        assertSame(second, holder.take())
    }
}
