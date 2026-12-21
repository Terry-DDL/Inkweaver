package dev.inkweaver.app.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class FreeInkArtMeshTest {

    @Test
    fun brushEdgeAndEchoMeshesProduceFiniteValidGeometryAndHandleEmptyAndDots() {
        assertNull(FreeInkMeshBuilder.buildBrushEdgeRibbonMesh(emptyList()))
        assertNull(FreeInkMeshBuilder.buildInkWashEchoMesh(emptyList()))

        val dotOnly = listOf(InkStroke(1, listOf(PaperPoint(0.0f, 0.0f))))
        assertNull(FreeInkMeshBuilder.buildBrushEdgeRibbonMesh(dotOnly))
        assertNull(FreeInkMeshBuilder.buildInkWashEchoMesh(dotOnly))

        val strokes = listOf(
            InkStroke(1, listOf(PaperPoint(-0.25f, -0.05f), PaperPoint(0.0f, 0.12f), PaperPoint(0.25f, -0.04f))),
            InkStroke(2, listOf(PaperPoint(-0.15f, -0.15f), PaperPoint(0.15f, -0.15f))),
            InkStroke(3, listOf(PaperPoint(0.30f, 0.10f))),
        )
        val brush = FreeInkMeshBuilder.buildBrushEdgeRibbonMesh(strokes)
        val echo = FreeInkMeshBuilder.buildInkWashEchoMesh(strokes)
        assertNotNull(brush)
        assertNotNull(echo)

        for (mesh in listOf(brush!!, echo!!)) {
            assertTrue(mesh.positions.isNotEmpty())
            assertEquals(mesh.positions.size, mesh.uvs.size)
            assertEquals(0, mesh.indices.size % 3)
            assertTrue(mesh.positions.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
            assertTrue(mesh.uvs.all { it.first.isFinite() && it.second.isFinite() })
            assertTrue(mesh.indices.all { it in mesh.positions.indices })
        }
    }

    @Test
    fun brushEdgeAndEchoCenterlinesAlignAlongReferenceEyeRay() {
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
        val echo = FreeInkMeshBuilder.buildInkWashEchoMesh(listOf(stroke))!!
        val n = stroke.points.size
        assertEquals(n * 2, brush.positions.size)
        assertEquals(n * 2, echo.positions.size)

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

            val e0 = echo.positions[i * 2]
            val e1 = echo.positions[i * 2 + 1]
            val eMid = Vec3((e0.x + e1.x) * 0.5f, (e0.y + e1.y) * 0.5f, (e0.z + e1.z) * 0.5f)
            val eProj = ContractToWorldTransform.projectFromEyeToZ(
                eye,
                eMid,
                FreeInkSpatialMapping.ARTWORK_CENTER_Z,
            )
            assertEquals(expected.x, eProj.x, 1e-4f)
            assertEquals(expected.y, eProj.y, 1e-4f)
        }
    }

    @Test
    fun echoMeshHasNoRuledFrontToBackDepthSlabOnCornersOrSmoothCircle() {
        val zigzag = InkStroke(
            id = 1,
            points = listOf(
                PaperPoint(-0.35f, -0.05f),
                PaperPoint(-0.28f, 0.14f),
                PaperPoint(-0.21f, -0.06f),
                PaperPoint(-0.14f, 0.14f),
                PaperPoint(-0.07f, -0.06f),
            ),
        )
        val sharpV = InkStroke(
            id = 2,
            points = listOf(
                PaperPoint(0.05f, 0.16f),
                PaperPoint(0.14f, -0.10f),
                PaperPoint(0.23f, 0.16f),
            ),
        )
        val circlePts = List(33) { i ->
            val a = 2.0 * PI * i.toDouble() / 32.0
            PaperPoint(0.18f * cos(a).toFloat(), 0.14f * sin(a).toFloat())
        }
        val circle = InkStroke(id = 3, points = circlePts)

        for (stroke in listOf(zigzag, sharpV, circle)) {
            val spine = FreeInkSpatialMapping.mapStrokeTo3DSpine(stroke, 0, 1)
            val echo = FreeInkMeshBuilder.buildInkWashEchoMesh(listOf(stroke))!!
            val n = spine.size

            // Every echo ribbon vertex sits strictly detached behind its corresponding spine point.
            for (i in 0 until n) {
                val pairMidZ = (echo.positions[i * 2].z + echo.positions[i * 2 + 1].z) * 0.5f
                val gap = spine[i].z - pairMidZ
                assertTrue("Expected detached echo behind spine (gap >= 0.06 m), got $gap", gap >= 0.06f)
                assertTrue("Expected compact echo depth (gap <= 0.16 m), got $gap", gap <= 0.16f)

                // Ribbon pair stays thin across its own cross-section (no ruled slab stretching in Z).
                val pairZSpan = abs(echo.positions[i * 2].z - echo.positions[i * 2 + 1].z)
                assertTrue("Cross-section Z span must stay narrow, got $pairZSpan", pairZSpan <= 0.03f)
            }

            // No triangle connects a front spine vertex to a detached back echo vertex:
            // each segment's triangles may only span that segment's own bow delta plus ribbon width.
            for (i in 0 until n - 1) {
                val segSpineDeltaZ = abs(spine[i + 1].z - spine[i].z)
                val maxAllowed = segSpineDeltaZ + 0.035f
                for (triOffset in 0..1) {
                    val t = (i * 2 + triOffset) * 3
                    val z0 = echo.positions[echo.indices[t]].z
                    val z1 = echo.positions[echo.indices[t + 1]].z
                    val z2 = echo.positions[echo.indices[t + 2]].z
                    val triZSpan = max(z0, max(z1, z2)) - min(z0, min(z1, z2))
                    assertTrue(
                        "Echo triangle Z span ($triZSpan m) exceeds segment bow delta + margin ($maxAllowed m)",
                        triZSpan <= maxAllowed,
                    )
                }
            }
        }
    }

    @Test
    fun singleDotBeadIsReadableAndCloseDotsStaySeparated() {
        val leftDot = InkStroke(1, listOf(PaperPoint(-0.02f, 0.0f)))
        val rightDot = InkStroke(2, listOf(PaperPoint(0.02f, 0.0f)))
        val meshLeft = FreeInkMeshBuilder.buildInkStrokesMesh(listOf(leftDot))!!
        val meshRight = FreeInkMeshBuilder.buildInkStrokesMesh(listOf(rightDot))!!

        val leftSpanX = meshLeft.maxBounds.x - meshLeft.minBounds.x
        assertTrue("Single dot diameter should be >= 0.04 m, got $leftSpanX", leftSpanX >= 0.04f)
        assertTrue("Dot bead should have >= 12 vertices", meshLeft.positions.size >= 12)

        val leftCenterX = (meshLeft.minBounds.x + meshLeft.maxBounds.x) * 0.5f
        val rightCenterX = (meshRight.minBounds.x + meshRight.maxBounds.x) * 0.5f
        val separation = hypot(rightCenterX - leftCenterX, 0f)
        assertTrue(
            "Close dots 4 cm apart on paper must remain separated in 3D (gap=${separation - leftSpanX} m)",
            meshLeft.maxBounds.x < meshRight.minBounds.x,
        )
    }
}
