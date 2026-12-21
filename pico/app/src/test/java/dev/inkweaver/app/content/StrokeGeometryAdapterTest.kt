package dev.inkweaver.app.content

import dev.inkweaver.app.geometry.StrokeGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.abs

class StrokeGeometryAdapterTest {

    private fun assertRejected(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            // Expected strict rejection from StrokeGeometry.shape
        }
    }

    @Test
    fun exactFloatMaxAdaptsToExactDoubleMaxWithoutRelaxingValidation() {
        // Verify raw IEEE-754 float widening actually exceeds 0.4 before adaptation.
        assertTrue(WhaleStrokeState.MAX_DEPTH_METERS.toDouble() > StrokeGeometry.MAX_DEPTH)
        assertEquals(StrokeGeometry.MAX_DEPTH, StrokeGeometryAdapter.adaptDepthMeters(0.4f), 0.0)
        assertEquals(0.0, StrokeGeometryAdapter.adaptDepthMeters(0.0f), 0.0)
        assertEquals(0.0, StrokeGeometryAdapter.adaptDepthMeters(-0.0f), 0.0)

        // Neighboring invalid float values must still be rejected by StrokeGeometry.
        val justOver = Math.nextUp(WhaleStrokeState.MAX_DEPTH_METERS)
        val state = WhaleStrokeState()
        val baseSnapshot = state.snapshot()

        for (bad in listOf(justOver, -0.001f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val badDepths = baseSnapshot.depthsMeters.toMutableList()
            badDepths[64] = bad
            assertRejected {
                StrokeGeometryAdapter.solve(baseSnapshot.copy(depthsMeters = badDepths), revision = 1)
            }
        }
    }

    @Test
    fun solvePreserves129OrderedSamplesAndHandlesFull040Pull() {
        val state = WhaleStrokeState()
        state.beginDrag(0.5f)
        state.applyDragStep(0.40f)
        state.endDrag()

        val result = StrokeGeometryAdapter.solve(state.snapshot(), state.revision)
        assertEquals(129, result.frame.ink.size)
        assertEquals(129, result.frame.ridge.size)
        assertEquals(StrokeGeometry.PAPER_Z - StrokeGeometry.MAX_DEPTH, result.frame.ink[64].z, 1e-12)

        for (i in 1 until 129) {
            assertTrue(result.frame.ridge[i].x > result.frame.ridge[i - 1].x)
            assertTrue(result.frame.ink[i].x > result.frame.ink[i - 1].x)
        }
        // Added ridge height at exact d = 0.40 m is exactly 0.15 m.
        val addedHeight = result.frame.ridge[64].y - state.sourcePoints[64].y.toDouble()
        assertEquals(0.15, addedHeight, 1e-9)
    }

    @Test
    fun zeroDepthKeepsInkOnPaperPlaneAndRidgeOnSourceCurve() {
        val state = WhaleStrokeState()
        val result = StrokeGeometryAdapter.solve(state.snapshot(), state.revision)
        for (i in 0 until 129) {
            assertEquals(StrokeGeometry.PAPER_Z, result.frame.ink[i].z, 0.0)
            assertEquals(state.sourcePoints[i].x.toDouble(), result.frame.ridge[i].x, 0.0)
            assertEquals(state.sourcePoints[i].y.toDouble(), result.frame.ridge[i].y, 0.0)
            val worldInk = ContractToWorldTransform.inkToWorld(result.frame.ink[i])
            assertEquals(ContractToWorldTransform.PAPER_WORLD_Z, worldInk.z, 1e-6f)
        }
    }

    @Test
    fun worldTransformPreservesLeftRightSignFrontSilhouetteAndSideParallax() {
        val state = WhaleStrokeState()
        state.beginDrag(0.25f)
        state.applyDragStep(0.40f)
        state.endDrag()
        val result = StrokeGeometryAdapter.solve(state.snapshot(), state.revision)

        // No X mirroring: left samples stay negative, right samples stay positive.
        assertTrue(ContractToWorldTransform.inkToWorld(result.frame.ink[0]).x < 0f)
        assertTrue(ContractToWorldTransform.inkToWorld(result.frame.ink[128]).x > 0f)
        assertTrue(RidgeSceneMapping.mapHeroCrest(result.frame.ridge[0]).x < 0f)
        assertTrue(RidgeSceneMapping.mapHeroCrest(result.frame.ridge[128]).x > 0f)

        val eyeFront = ContractToWorldTransform.REFERENCE_EYE_WORLD
        val eyeSide = Vec3(
            eyeFront.x + 0.30f * ContractToWorldTransform.WORLD_SCALE,
            eyeFront.y,
            eyeFront.z,
        )
        var maxSideShift = 0f
        for (i in 0 until 129) {
            val paperWorld = ContractToWorldTransform.paperToWorld(state.sourcePoints[i])
            val inkWorld = ContractToWorldTransform.inkToWorld(result.frame.ink[i])
            val frontProj = ContractToWorldTransform.projectFromEyeToZ(
                eyeFront,
                inkWorld,
                ContractToWorldTransform.PAPER_WORLD_Z,
            )
            // Front silhouette invariance at fixed reference eye (declared float render tolerance 1e-4 m).
            assertEquals(paperWorld.x, frontProj.x, 1e-4f)
            assertEquals(paperWorld.y, frontProj.y, 1e-4f)

            val sideProj = ContractToWorldTransform.projectFromEyeToZ(
                eyeSide,
                inkWorld,
                ContractToWorldTransform.PAPER_WORLD_Z,
            )
            val shift = abs(sideProj.x - frontProj.x)
            if (shift > maxSideShift) maxSideShift = shift
        }
        // Real spatial separation produces visible lateral parallax from side view (~4.9 cm at d = 0.40 m).
        assertTrue("Expected noticeable side parallax shift, got $maxSideShift m", maxSideShift > 0.04f)
    }

    @Test
    fun leftVsRightPullAndReverseUpdateCorrespondingRidgeWithoutSwap() {
        val state = WhaleStrokeState()

        // Pull left (u = 0.25 -> index 32)
        state.beginDrag(0.25f)
        state.applyDragStep(0.15f)
        val shallowLeft = StrokeGeometryAdapter.solve(state.snapshot(), state.revision)
        state.applyDragStep(0.25f)
        val deepLeft = StrokeGeometryAdapter.solve(state.snapshot(), state.revision)
        state.applyDragStep(-0.20f)
        val reversedLeft = StrokeGeometryAdapter.solve(state.snapshot(), state.revision)
        state.endDrag()

        val leftIdx = 32
        val rightIdx = 96
        val baseYLeft = state.sourcePoints[leftIdx].y.toDouble()
        val baseYRight = state.sourcePoints[rightIdx].y.toDouble()

        assertTrue(deepLeft.frame.ridge[leftIdx].y > shallowLeft.frame.ridge[leftIdx].y)
        assertTrue(reversedLeft.frame.ridge[leftIdx].y < deepLeft.frame.ridge[leftIdx].y)
        assertEquals(baseYRight, deepLeft.frame.ridge[rightIdx].y, 1e-9)
        assertTrue(
            RidgeSceneMapping.mapHeroCrest(deepLeft.frame.ridge[leftIdx]).y >
                RidgeSceneMapping.mapHeroCrest(deepLeft.frame.ridge[rightIdx]).y
        )

        // Entry snapshot remains immutable even after reset and editing the opposite side.
        val leftEntry = StrokeGeometryAdapter.captureEntry(deepLeft)
        state.reset()
        val afterReset = StrokeGeometryAdapter.solve(state.snapshot(), state.revision)
        assertEquals(baseYLeft, afterReset.frame.ridge[leftIdx].y, 1e-9)
        assertEquals(baseYRight, afterReset.frame.ridge[rightIdx].y, 1e-9)
        assertTrue(afterReset.frame.ink.all { it.z == StrokeGeometry.PAPER_Z })

        state.beginDrag(0.75f)
        state.applyDragStep(0.40f)
        state.endDrag()
        val deepRight = StrokeGeometryAdapter.solve(state.snapshot(), state.revision)
        assertEquals(baseYLeft, deepRight.frame.ridge[leftIdx].y, 1e-9)
        assertTrue(deepRight.frame.ridge[rightIdx].y > baseYRight + 0.14)

        // Original left entry snapshot was NOT mutated.
        assertEquals(deepLeft.frame.ridge[leftIdx].y, leftEntry.frameSnapshot.frame.ridge[leftIdx].y, 0.0)
        assertEquals(baseYRight, leftEntry.frameSnapshot.frame.ridge[rightIdx].y, 1e-9)
    }

    @Test
    fun proceduralMeshBuildersProduceExactBufferSizesAndValidIndices() {
        val state = WhaleStrokeState()
        state.beginDrag(0.4f)
        state.applyDragStep(0.35f)
        state.endDrag()
        val solved = StrokeGeometryAdapter.solve(state.snapshot(), state.revision)
        val inkWorld = solved.frame.ink.map(ContractToWorldTransform::inkToWorld)
        val paperWorld = state.sourcePoints.map(ContractToWorldTransform::paperToWorld)

        val tubePos = FloatArray(InkMeshBuilders.tubeVertexCount(129) * 3)
        InkMeshBuilders.writeInkTubeVertices(inkWorld, tubePos)
        assertTrue(tubePos.all { it.isFinite() })
        val tubeIdx = InkMeshBuilders.buildInkTubeIndices(129)
        assertEquals(InkMeshBuilders.tubeIndexCount(129), tubeIdx.size)
        assertTrue(tubeIdx.all { it in 0 until InkMeshBuilders.tubeVertexCount(129) })

        val veilPos = FloatArray(InkMeshBuilders.veilVertexCount(129) * 3)
        InkMeshBuilders.writeDepthVeilVertices(paperWorld, inkWorld, veilPos)
        assertTrue(veilPos.all { it.isFinite() })

        val ridgePosUv = FloatArray(InkMeshBuilders.ridgeVertexCount(129) * 5)
        InkMeshBuilders.writeRidgePosUvVertices(
            ridge = solved.frame.ridge,
            baseY = RidgeSceneMapping.HERO_BASE_Y,
            zCenter = RidgeSceneMapping.HERO_Z,
            widthScale = RidgeSceneMapping.HERO_WIDTH_SCALE,
            heightScale = RidgeSceneMapping.HERO_HEIGHT_SCALE,
            frontDepth = RidgeSceneMapping.HERO_FRONT_DEPTH,
            backDepth = RidgeSceneMapping.HERO_BACK_DEPTH,
            outInterleaved = ridgePosUv,
        )
        assertTrue(ridgePosUv.all { it.isFinite() })
        val ridgeIdx = InkMeshBuilders.buildRidgeIndices(129)
        assertEquals(InkMeshBuilders.ridgeIndexCount(129), ridgeIdx.size)
        assertTrue(ridgeIdx.all { it in 0 until InkMeshBuilders.ridgeVertexCount(129) })
    }
}
