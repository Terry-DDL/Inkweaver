package dev.inkweaver.app.lookgate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class BlueGreenLookGateTest {

    @Test
    fun qilinSculptureStaysWithinTriangleBudget() {
        val qilin = QilinSculptureBuilder.build()
        assertTrue(
            "Expected Qilin sculpture in 20,000..30,000 tris, got ${qilin.totalTris} " +
                "(body=${qilin.bodyTris}, details=${qilin.detailTris}, contour=${qilin.contourTris})",
            qilin.totalTris in 20_000..30_000,
        )
        validateMesh(qilin.bodyColor, "qilin.bodyColor")
        validateMesh(qilin.bodyMono, "qilin.bodyMono")
        validateMesh(qilin.detailsColor, "qilin.detailsColor")
        validateMesh(qilin.detailsMono, "qilin.detailsMono")
        validateMesh(qilin.contourColor, "qilin.contourColor")
        validateMesh(qilin.contourMono, "qilin.contourMono")
    }

    @Test
    fun wholeSceneStaysUnder120kSteadyTriangleBudget() {
        val qilin = QilinSculptureBuilder.build()
        val world = BlueGreenWorldBuilder.build()
        val steadyTotal = qilin.totalTris + world.steadyWorldTris + qilin.reflectionTris
        val peakTotal = steadyTotal * 2 + world.waterBloomOverlayTris
        assertTrue("Expected steady world + Qilin + reflection <= 120,000 tris, got $steadyTotal", steadyTotal <= 120_000)
        assertTrue("Expected peak bloom <= 175,000 tris, got $peakTotal", peakTotal <= 175_000)

        validateMesh(world.skyDome, "world.skyDome")
        world.ridgeRings.forEachIndexed { idx, r -> validateMesh(r, "world.ridge[$idx]") }
        validateMesh(world.waterDisc, "world.waterDisc")
        validateMesh(world.waterNearDisc, "world.waterNearDisc")
        validateMesh(world.nearMountainColor, "world.nearMountainColor")
        validateMesh(world.nearMountainContourColor, "world.nearMountainContourColor")
        validateMesh(world.pineTrunksColor, "world.pineTrunksColor")
        validateMesh(world.pineTrunksContourColor, "world.pineTrunksContourColor")
        validateMesh(world.pineNeedles, "world.pineNeedles")
        validateMesh(world.rocksColor, "world.rocksColor")
        validateMesh(world.rocksContourColor, "world.rocksContourColor")
        validateMesh(world.reedsColor, "world.reedsColor")
        validateMesh(world.mistWisps, "world.mistWisps")
        validateMesh(qilin.reflectionColor, "qilin.reflectionColor")

        // Verify viewer/Qilin 5.5..8.5 m clearance ring has zero reed vertices
        val qx = QilinSculptureBuilder.WORLD_POS.x
        val qz = QilinSculptureBuilder.WORLD_POS.z
        for (i in 0 until world.reedsColor.vertexCount) {
            val rx = world.reedsColor.positions[i * 3] - qx
            val rz = world.reedsColor.positions[i * 3 + 2] - qz
            val d = kotlin.math.hypot(rx, rz)
            assertTrue("Reed vertex $i violates clear ring (d=$d from Qilin)", d < 5.5f || d > 8.5f)
        }
    }

    @Test
    fun dominantAxisUvProjectionIgnoresInputUvsAndPreservesTriangles() {
        val sphere = LookGateMeshUtils.buildEllipsoid(V3(0f, 1.5f, 0f), V3(1f, 0.8f, 0.6f), 16, 12)
        val scrambled = PaintedMesh(
            sphere.positions,
            sphere.normals,
            FloatArray(sphere.uvs.size) { 0f },
            sphere.colors,
            sphere.indices,
        )
        val projected = LookGateMeshUtils.projectDominantAxisUvs(scrambled, scalePerMeter = 1.0f)
        assertEquals(sphere.triangleCount, projected.triangleCount)
        var nonZero = 0
        for (u in projected.uvs) if (abs(u) > 0.05f) nonZero++
        assertTrue("Expected projected UVs to span mesh surface even with zeroed input UVs", nonZero > projected.vertexCount)
    }

    @Test
    fun inkPaintMathProducesMineralColorsWithoutGreyOrNeon() {
        val qilinCol = InkPaintMath.shadeInkMatColor(
            localPos = V3(0f, 1.5f, 0f),
            worldPos = V3(0f, 1.5f, -7f),
            normal = V3(-0.3f, 0.8f, 0.5f),
            viewerPos = V3(0f, 1.62f, 0f),
            col = InkPaintMath.QILIN_MALACHITE,
        )
        assertTrue("Malachite should remain blue-green, not grey", qilinCol.g > qilinCol.r + 0.08f)
        assertTrue("Malachite should not be neon green", qilinCol.g < 0.85f)

        val peak = InkPaintMath.shadeInkMatColor(
            localPos = V3(0f, 10f, 0f),
            worldPos = V3(0f, 10f, -15f),
            normal = V3(0f, 0.6f, 0.8f),
            viewerPos = V3(0f, 1.62f, 0f),
            col = InkPaintMath.MOUNT_AZURITE,
            col2 = InkPaintMath.MOUNT_MALACHITE,
            grad = 10f,
        )
        val foot = InkPaintMath.shadeInkMatColor(
            localPos = V3(0f, 0.1f, 0f),
            worldPos = V3(0f, 0.1f, -15f),
            normal = V3(0f, 0.6f, 0.8f),
            viewerPos = V3(0f, 1.62f, 0f),
            col = InkPaintMath.MOUNT_AZURITE,
            col2 = InkPaintMath.MOUNT_MALACHITE,
            grad = 10f,
        )
        assertTrue("Azurite peak should be bluer than malachite foot", peak.b > foot.b || peak.b - peak.r > foot.b - foot.r)

        // Mist fade pushes far objects toward warm silk paper
        val farMist = InkPaintMath.shadeInkMatColor(
            localPos = V3(0f, 1f, 0f),
            worldPos = V3(0f, 1f, -120f),
            normal = V3(0f, 1f, 0f),
            viewerPos = V3(0f, 1.62f, 0f),
            col = InkPaintMath.MOUNT_AZURITE,
        )
        assertTrue("Far object should fade close to warm silk paper", abs(farMist.r - InkPaintMath.COLOR_PAPER.r) < 0.16f)
    }

    @Test
    fun loftedTubeNormalsPointOutwardAndCylinderVIsBottomUp() {
        val tube = LookGateMeshUtils.buildLoftedTube(
            controlPoints = listOf(V3(0f, 0f, 0f), V3(0f, 1f, 0f), V3(0f, 2f, 0f)),
            lengthSegs = 8,
            radialSegs = 12,
            radiusProfile = { 0.5f to 0.5f },
            capStart = false,
            capEnd = false,
        )
        for (i in 0 until tube.vertexCount) {
            val px = tube.positions[i * 3]
            val pz = tube.positions[i * 3 + 2]
            val nx = tube.normals[i * 3]
            val nz = tube.normals[i * 3 + 2]
            val dot = px * nx + pz * nz
            assertTrue("Expected outward radial normal at $i, got dot=$dot", dot > 0.4f)
        }

        val cyl = LookGateMeshUtils.buildOpenCylinder(radius = 10f, height = 5f, segU = 16, yBottom = -1f)
        assertEquals("Expected bottom vertex v=0", 0f, cyl.uvs[1], 1e-4f)
        assertEquals("Expected top vertex v=1", 1f, cyl.uvs[3], 1e-4f)
    }

    @Test
    fun weldedContourNormalsAreUnitLength() {
        val sphere = LookGateMeshUtils.buildEllipsoid(V3.ZERO, V3(1f, 1f, 1f), 12, 8)
        val welded = LookGateMeshUtils.computeWeldedSmoothNormals(sphere.positions, sphere.indices)
        assertEquals(sphere.vertexCount * 3, welded.size)
        for (i in 0 until sphere.vertexCount) {
            val len = sqrt(
                welded[i * 3] * welded[i * 3] +
                    welded[i * 3 + 1] * welded[i * 3 + 1] +
                    welded[i * 3 + 2] * welded[i * 3 + 2],
            )
            assertTrue("Expected unit normal at $i, got $len", abs(len - 1f) < 1e-3f)
        }
    }

    private fun validateMesh(mesh: PaintedMesh, label: String) {
        assertTrue("$label has no triangles", mesh.triangleCount > 0)
        assertEquals("$label normals size mismatch", mesh.vertexCount * 3, mesh.normals.size)
        assertEquals("$label uvs size mismatch", mesh.vertexCount * 2, mesh.uvs.size)
        if (mesh.colors != null) {
            assertEquals("$label colors size mismatch", mesh.vertexCount * 4, mesh.colors.size)
        }
        for (v in mesh.positions) assertTrue("$label position NaN/Inf", v.isFinite())
        for (n in mesh.normals) assertTrue("$label normal NaN/Inf", n.isFinite())
        for (i in mesh.indices) {
            assertTrue("$label index $i out of bounds 0..${mesh.vertexCount - 1}", i in 0 until mesh.vertexCount)
        }
    }
}
