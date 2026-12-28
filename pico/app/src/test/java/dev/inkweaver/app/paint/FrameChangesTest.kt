package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldKind
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameChangesTest {
    @Test fun skinAndContourUploadOnlyWhenFinalVerticesChange() {
        val skin = floatArrayOf(0f, 1f, 2f, 3f, 4f, 5f)
        val contour = floatArrayOf(0.02f, 1f, 2f, 3.02f, 4f, 5f)
        val skinCache = UploadedVertices(skin)
        val contourCache = UploadedVertices(contour)
        var skinUploads = 0
        var contourUploads = 0
        fun draw() {
            skinCache.write(skin) { skinUploads++; true }
            contourCache.write(contour) { contourUploads++; true }
        }

        repeat(60) { draw() }
        assertEquals(0, skinUploads)
        assertEquals(0, contourUploads)
        skin[1] += 0.25f
        contour[1] += 0.25f
        repeat(60) { draw() }
        assertEquals(1, skinUploads)
        assertEquals(1, contourUploads)
        contour[0] += 0.01f
        repeat(60) { draw() }
        assertEquals(1, skinUploads)
        assertEquals(2, contourUploads)
        skin[1] = 1f
        draw()
        assertEquals(2, skinUploads)
    }

    @Test fun failedUploadInvalidatesPreviouslyAppliedVertices() {
        val rest = floatArrayOf(0f, 0f, 0f)
        val cache = UploadedVertices(rest)
        var attempts = 0
        cache.write(floatArrayOf(0f, 1f, 0f)) {
            attempts++
            false
        }
        repeat(2) {
            cache.write(rest) {
                attempts++
                true
            }
        }
        assertEquals(2, attempts)
    }

    @Test fun distantSchoolsWriteHalfAsOftenAndKeepTheirPoseStorage() {
        val random = Random(java.lang.Long.getLong("inkweaver.frameSeed", 412671L))
        val near = List(5) { InstancePose(random.nextFloat(), 1f, 4f, 0f, 1f) }
        val far = List(7) { InstancePose(21f + random.nextFloat(), 1f, -4f, 1f, 1f) }
        val base = near + far
        val frames = MoverFrames(base, schooling = true)
        val nearSchool = frames.schools[0]
        val farSchool = frames.schools[1]
        val poseStorage = frames.live
        var nearWrites = 0
        var farWrites = 0
        repeat(60) { frame ->
            val sec = frame / 60f
            for (school in frames.schools) {
                val nearViewer = school.near(frames.live, 0f, 1.65f, 7f)
                if (school.cadence.elapsed(sec, 1f / 60f, nearViewer) == null) continue
                for (i in school.members) {
                    frames.live[i] = MoverAnimator.computePose(WorldKind.SMALL_FISH, base[i], i, sec)
                    if (school === nearSchool) nearWrites++ else farWrites++
                }
            }
            assertSame(poseStorage, frames.live)
        }
        assertEquals(60 * near.size, nearWrites)
        assertEquals(30 * far.size, farWrites)
        assertEquals(MoverAnimator.computePose(WorldKind.SMALL_FISH, base.first(), 0, 59f / 60f), frames.live.first())
        assertEquals(MoverAnimator.computePose(WorldKind.SMALL_FISH, base.last(), base.lastIndex, 58f / 60f), frames.live.last())
        assertTrue(farSchool.near(frames.live, 21f, 1.65f, -4f))
    }

    @Test fun aNearOrTouchedSchoolCanPublishImmediatelyAndClockCanRestart() {
        val cadence = SchoolCadence()
        assertEquals(0f, cadence.elapsed(1f, 0f, fullRate = false)!!, 0f)
        assertNull(cadence.elapsed(1.01f, 0.01f, fullRate = false))
        assertEquals(0.02f, cadence.elapsed(1.02f, 0.01f, fullRate = true)!!, 1e-5f)
        assertEquals(0.01f, cadence.elapsed(1.03f, 0.01f, fullRate = true)!!, 1e-5f)
        assertEquals(0f, cadence.elapsed(0f, 0f, fullRate = false)!!, 0f)
        cadence.reset()
        assertEquals(0.01f, cadence.elapsed(0.01f, 0.01f, fullRate = false)!!, 0f)
    }

    @Test fun worldResetsOncePerExitFromStanding() {
        val state = StandingState()
        var resets = 0
        var enables = 0
        fun step(active: Boolean) {
            if (state.change(active)) {
                if (state.active) enables++ else resets++
            }
        }
        repeat(60) { step(false) }
        assertEquals(0, resets)
        repeat(60) { step(true) }
        repeat(60) { step(false) }
        assertEquals(1, resets)
        step(true)
        step(false)
        assertEquals(2, enables)
        assertEquals(2, resets)
    }

    @Test fun companionsRefreshOnlyOnBodyMovementOrReachChange() {
        val positions = AvoidancePositions(count = 3, observers = 2)
        val first = positions.bodies[1]
        var refreshes = 0
        fun frame(x: Float, reach: Float) {
            positions.update(0, 0f, 0f, 0.6f)
            positions.update(1, x, -5f, reach)
            positions.update(2, -3f, 7f, 0.9f)
            repeat(2) { if (positions.refresh(it)) refreshes++ }
        }
        repeat(60) { frame(4f, 0.8f) }
        assertEquals(2, refreshes)
        repeat(60) { frame(4.01f, 0.8f) }
        assertEquals(4, refreshes)
        repeat(60) { frame(4.01f, 1.1f) }
        assertEquals(6, refreshes)
        assertSame(first, positions.bodies[1])
        assertEquals(1.1f, positions.bodies[1][2], 0f)
    }

    @Test fun steadyPlacementDoesNotRewriteChannelsAndMovementStillDoes() {
        val placement = TransformChanges()
        var moves = 0
        var turns = 0
        var scales = 0
        fun draw(x: Float, yaw: Float, depth: Float) {
            if (placement.position(x, 0f, 0f)) moves++
            if (placement.rotation(0f, yaw, 0f)) turns++
            if (placement.scale(1f, 1f, depth)) scales++
        }
        repeat(60) { draw(0f, 0f, 0.04f) }
        repeat(60) { draw(-2f, 35f, 0.7f) }
        repeat(60) { draw(-2f, 35f, 1f) }
        assertEquals(2, moves)
        assertEquals(2, turns)
        assertEquals(3, scales)
    }

    @Test fun calmGrassAndSettledInkOnlyWriteWhenTheirTransformsChange() {
        val grass = TransformChanges()
        val ink = TransformChanges()
        assertTrue(grass.position(0f, 0f, 0f))
        assertTrue(grass.scale(1f, 1f, 1f))
        assertTrue(ink.scale(1f, 0.001f, 1f))
        repeat(60) {
            assertFalse(grass.position(0f, 0f, 0f))
            assertFalse(grass.scale(1f, 1f, 1f))
            assertFalse(ink.scale(1f, 0.001f, 1f))
        }
        assertTrue(grass.position(0.1f, 0f, 0f))
        assertTrue(grass.scale(1f, 0.9f, 1f))
        assertTrue(grass.position(0f, 0f, 0f))
        assertTrue(grass.scale(1f, 1f, 1f))
        assertTrue(ink.scale(1f, 1f, 1f))
        assertFalse(ink.scale(1f, 1f, 1f))
    }

    @Test fun ridgeStepsFollowMountedDistance() {
        assertEquals(listOf(0, 1, 2), listOf(72f, 54f, 30f).map { rangeStep(it, 30f, 72f) })
        assertEquals(0, rangeStep(72f, 72f, 72.5f))
    }
}
