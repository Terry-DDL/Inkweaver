package dev.inkweaver.app.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class FreeInkArtMeshTest {

    @Test
    fun brushEdgeMeshProducesFiniteValidGeometryAndHandlesEmptyAndDots() {
        assertNull(FreeInkMeshBuilder.buildBrushEdgeRibbonMesh(emptyList()))

        val dotOnly = listOf(InkStroke(1, listOf(PaperPoint(0.0f, 0.0f))))
        assertNull(FreeInkMeshBuilder.buildBrushEdgeRibbonMesh(dotOnly))

        val strokes = listOf(
            InkStroke(1, listOf(PaperPoint(-0.25f, -0.05f), PaperPoint(0.0f, 0.12f), PaperPoint(0.25f, -0.04f))),
            InkStroke(2, listOf(PaperPoint(-0.15f, -0.15f), PaperPoint(0.15f, -0.15f))),
            InkStroke(3, listOf(PaperPoint(0.30f, 0.10f))),
        )
        val brush = FreeInkMeshBuilder.buildBrushEdgeRibbonMesh(strokes)
        assertNotNull(brush)
        assertTrue(brush!!.positions.isNotEmpty())
        assertEquals(brush.positions.size, brush.uvs.size)
        assertEquals(0, brush.indices.size % 3)
        assertTrue(brush.positions.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
        assertTrue(brush.uvs.all { it.first.isFinite() && it.second.isFinite() })
        assertTrue(brush.indices.all { it in brush.positions.indices })
    }

    @Test
    fun brushEdgeCenterlineAlignsAlongReferenceEyeRay() {
        val eye = FreeInkSpatialMapping.REFERENCE_EYE_WORLD
        val stroke = InkStroke(
            id = 1,
            points = listOf(
                PaperPoint(-0.30f, -0.08f),
                PaperPoint(-0.10f, 0.10f),
                PaperPoint(0.12f, -0.04f),
                PaperPoint(0.32f, 0.12f),
            ),
        )
        val brush = FreeInkMeshBuilder.buildBrushEdgeRibbonMesh(listOf(stroke))!!
        val n = stroke.points.size
        assertEquals(n * 2, brush.positions.size)

        for (i in 0 until n) {
            val expected = FreeInkSpatialMapping.nominalPlanePoint(stroke.points[i])

            val b0 = brush.positions[i * 2]
            val b1 = brush.positions[i * 2 + 1]
            val bMid = Vec3((b0.x + b1.x) * 0.5f, (b0.y + b1.y) * 0.5f, (b0.z + b1.z) * 0.5f)
            val bProj = ContractToWorldTransform.projectFromEyeToZ(
                eye,
                bMid,
                FreeInkSpatialMapping.ARTWORK_CENTER_Z,
            )
            assertEquals(expected.x, bProj.x, 1e-4f)
            assertEquals(expected.y, bProj.y, 1e-4f)
        }
    }

    @Test
    fun singleDotBeadIsReadableAndCloseDotsStaySeparated() {
        // 1.8 cm center-to-center spacing on canonical paper.
        val leftDot = InkStroke(1, listOf(PaperPoint(-0.009f, 0.0f)))
        val rightDot = InkStroke(2, listOf(PaperPoint(0.009f, 0.0f)))
        val meshLeft = FreeInkMeshBuilder.buildInkStrokesMesh(listOf(leftDot))!!
        val meshRight = FreeInkMeshBuilder.buildInkStrokesMesh(listOf(rightDot))!!

        val leftSpanX = meshLeft.maxBounds.x - meshLeft.minBounds.x
        assertTrue("Single dot diameter should be >= 0.026 m, got $leftSpanX", leftSpanX >= 0.026f)
        assertTrue("Single dot diameter should be <= 0.032 m, got $leftSpanX", leftSpanX <= 0.032f)
        assertTrue("Dot bead should have >= 12 vertices", meshLeft.positions.size >= 12)

        val gap3D = meshRight.minBounds.x - meshLeft.maxBounds.x
        assertTrue(
            "Close dots 1.8 cm apart on paper must have a positive 3D gap > 0.004 m, got $gap3D m",
            gap3D > 0.004f,
        )

        // Verify projected separation in the combined two-stroke scene from REFERENCE_EYE_WORLD.
        val combined = FreeInkMeshBuilder.buildInkStrokesMesh(listOf(leftDot, rightDot))!!
        val vertsPerDot = meshLeft.positions.size
        assertEquals(vertsPerDot * 2, combined.positions.size)
        val eye = FreeInkSpatialMapping.REFERENCE_EYE_WORLD
        val leftProjMaxX = (0 until vertsPerDot).maxOf { idx ->
            ContractToWorldTransform.projectFromEyeToZ(
                eye,
                combined.positions[idx],
                FreeInkSpatialMapping.ARTWORK_CENTER_Z,
            ).x
        }
        val rightProjMinX = (vertsPerDot until vertsPerDot * 2).minOf { idx ->
            ContractToWorldTransform.projectFromEyeToZ(
                eye,
                combined.positions[idx],
                FreeInkSpatialMapping.ARTWORK_CENTER_Z,
            ).x
        }
        val projectedGap = rightProjMinX - leftProjMaxX
        val centerDist = hypot(
            (meshRight.minBounds.x + meshRight.maxBounds.x) * 0.5f -
                (meshLeft.minBounds.x + meshLeft.maxBounds.x) * 0.5f,
            0f,
        )
        assertTrue(
            "Combined dots 1.8 cm apart (centerDist=$centerDist m) must keep projected gap > 0.003 m, got $projectedGap m",
            projectedGap > 0.003f,
        )
    }
}
