package dev.inkweaver.app.paint

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Surrounding 360° Chinese blue-green landscape world geometry:
 * - Sky dome (inside-facing sphere, r = 82 m)
 * - 3 mountain ridge rings (r = 36, 54, 72 m)
 * - Teal water disc (r = 74 m) centered beneath the Qilin + 3 concentric bloom overlay rings
 * - 1 near azurite-malachite mountain with cunfa & ink contour
 * - 5 gnarled Chinese pines (merged trunks, contours, and needle fan quads)
 * - 6 mossy scholar rocks (merged bodies & contours)
 * - ~36 slender curved reeds
 * - 6 warm mist wisp ribbons
 */
data class BlueGreenWorldData(
    val skyDome: PaintedMesh,
    val ridgeRings: List<PaintedMesh>,
    val waterDisc: PaintedMesh,
    val waterNearDisc: PaintedMesh,
    val waterBloomRings: List<PaintedMesh>,
    val nearMountainColor: PaintedMesh,
    val nearMountainMono: PaintedMesh,
    val nearMountainContourColor: PaintedMesh,
    val nearMountainContourMono: PaintedMesh,
    val pineTrunksColor: PaintedMesh,
    val pineTrunksMono: PaintedMesh,
    val pineTrunksContourColor: PaintedMesh,
    val pineTrunksContourMono: PaintedMesh,
    val pineNeedles: PaintedMesh,
    val rocksColor: PaintedMesh,
    val rocksMono: PaintedMesh,
    val rocksContourColor: PaintedMesh,
    val rocksContourMono: PaintedMesh,
    val reedsColor: PaintedMesh,
    val reedsMono: PaintedMesh,
    val mistWisps: PaintedMesh,
) {
    val steadyWorldTris: Int
        get() = skyDome.triangleCount +
            ridgeRings.sumOf { it.triangleCount } +
            waterDisc.triangleCount +
            waterNearDisc.triangleCount +
            nearMountainColor.triangleCount + nearMountainContourColor.triangleCount +
            pineTrunksColor.triangleCount + pineTrunksContourColor.triangleCount +
            pineNeedles.triangleCount +
            rocksColor.triangleCount + rocksContourColor.triangleCount +
            reedsColor.triangleCount +
            mistWisps.triangleCount

    val waterBloomOverlayTris: Int
        get() = waterBloomRings.sumOf { it.triangleCount }
}

object BlueGreenWorldBuilder {
    const val SKY_RADIUS = 82f
    const val WATER_RADIUS = 74f
    const val WATER_NEAR_RADIUS = 12f
    val RIDGE_RADII = floatArrayOf(36f, 54f, 72f)
    val RIDGE_HEIGHTS = floatArrayOf(11.0f, 14.5f, 18.5f)
    val RIDGE_Y_BOTTOM = floatArrayOf(-0.35f, -0.42f, -0.50f)
    val RIDGE_SEEDS = floatArrayOf(13f, 7f, 2f)
    val RIDGE_MIN_H = floatArrayOf(0.22f, 0.30f, 0.38f)
    val RIDGE_MAX_H = floatArrayOf(0.92f, 0.94f, 0.96f)
    val RIDGE_FREQ = floatArrayOf(1.15f, 0.95f, 0.80f)

    val VIEWER_POS = V3(0f, 1.62f, 0f)
    val SCULPTURE_WORLD_POS = V3(0f, 0f, -7f)
    private val QILIN_CENTER = SCULPTURE_WORLD_POS

    fun build(): BlueGreenWorldData {
        val skyDome = buildSkyDome(radius = SKY_RADIUS, segU = 48, segV = 32)
        val ridgeRings = List(3) { i ->
            val seed = RIDGE_SEEDS[i]
            val minH = RIDGE_MIN_H[i]
            val maxH = RIDGE_MAX_H[i]
            val fq = RIDGE_FREQ[i]
            LookGateMeshUtils.buildRidgeRingMesh(
                radius = RIDGE_RADII[i],
                maxHeight = RIDGE_HEIGHTS[i],
                yBottom = RIDGE_Y_BOTTOM[i],
                segU = 220,
                segV = 10,
                heightFn = { u -> ridgeProfile(u, seed, minH, maxH, fq) },
            )
        }

        // Far teal lake disc + separate high-res near ripple disc centered beneath the Qilin.
        val waterDisc = buildWaterRing(innerR = 0f, outerR = WATER_RADIUS, segU = 64, segR = 10, y = -0.022f, uvRadius = WATER_RADIUS)
        val waterNearDisc = buildWaterRing(innerR = 0f, outerR = WATER_NEAR_RADIUS, segU = 64, segR = 8, y = -0.011f, uvRadius = WATER_NEAR_RADIUS)
        val waterBloomRings = listOf(
            buildWaterRing(innerR = 0f, outerR = 3.5f, segU = 64, segR = 3, y = -0.016f, uvRadius = WATER_RADIUS),
            buildWaterRing(innerR = 3.5f, outerR = 7.5f, segU = 64, segR = 3, y = -0.016f, uvRadius = WATER_RADIUS),
            buildWaterRing(innerR = 7.5f, outerR = 14.0f, segU = 64, segR = 4, y = -0.016f, uvRadius = WATER_RADIUS),
            buildWaterRing(innerR = 14.0f, outerR = 28.0f, segU = 64, segR = 4, y = -0.016f, uvRadius = WATER_RADIUS),
            buildWaterRing(innerR = 28.0f, outerR = WATER_RADIUS, segU = 64, segR = 6, y = -0.016f, uvRadius = WATER_RADIUS),
        )

        // 1 iconic near mountain placed behind/right of viewer so facing-away & side views shine
        // while keeping the front Qilin + cinnabar sun vista wide open.
        val nearMtnPos = V3(12.5f, -0.35f, 15.0f)
        val nearMtnRaw = buildNearMountain(scale = 12.2f, gridN = 46, seed = 11f)
            .transformed(offset = nearMtnPos, yawRad = 0.65f)
        val (mtnCol, mtnMono) = paintMeshPair(
            mesh = nearMtnRaw,
            colTop = InkPaintMath.MOUNT_AZURITE,
            colBottom = InkPaintMath.MOUNT_MALACHITE,
            gradHeight = 11.2f,
            mistNear = 16f,
            mistFar = 95f,
            darkMono = 0.04f,
            yBase = -0.35f,
        )
        val mtnContourCol = linearizeColors(
            LookGateMeshUtils.buildInkContourShell(
                source = nearMtnRaw,
                baseThickness = 0.055f,
                noiseFreq = 0.55f,
                baseInkRgb = InkPaintMath.RIDGE_INK,
                baseColorRgb = InkPaintMath.MOUNT_AZURITE,
                papRgb = InkPaintMath.COLOR_PAPER,
                viewerPos = VIEWER_POS,
                flipWinding = true,
                mistNear = 18f,
                mistFar = 95f,
            )
        )
        val mtnContourMono = linearizeColors(
            LookGateMeshUtils.buildInkContourShell(
                source = nearMtnRaw,
                baseThickness = 0.058f,
                noiseFreq = 0.55f,
                baseInkRgb = InkPaintMath.COLOR_INK,
                baseColorRgb = InkPaintMath.COLOR_INK,
                papRgb = InkPaintMath.MONO_PAPER,
                viewerPos = VIEWER_POS,
                flipWinding = true,
                mistNear = 18f,
                mistFar = 95f,
            )
        )

        // 5 Chinese pines arranged around 360°, strictly outside radius 5.5..8.5 m around Qilin (0, 0, -7).
        val pinePlacements = listOf(
            Triple(V3(5.2f, -0.05f, -15.8f), 1.32f, 17),   // d=10.2m behind-right of Qilin
            Triple(V3(-11.5f, -0.05f, -13.0f), 1.25f, 29), // d=13.0m left midground
            Triple(V3(14.5f, -0.05f, -3.5f), 1.15f, 43),   // d=14.9m right side
            Triple(V3(-13.8f, -0.05f, 3.2f), 1.20f, 59),   // d=17.2m left side
            Triple(V3(-6.8f, -0.05f, 9.5f), 1.30f, 71),    // d=17.8m facing-away foreground right
        )
        val trunkList = ArrayList<PaintedMesh>()
        val needleList = ArrayList<PaintedMesh>()
        for ((pos, sc, seed) in pinePlacements) {
            val (tMesh, nMesh) = buildPine(scale = sc, seed = seed)
            trunkList += tMesh.transformed(offset = pos, yawRad = seed * 0.41f)
            needleList += nMesh.transformed(offset = pos, yawRad = seed * 0.41f)
        }
        val trunksRaw = LookGateMeshUtils.mergeMeshes(trunkList)
        val (pineTrunksCol, pineTrunksMono) = paintMeshPair(
            mesh = trunksRaw,
            colTop = InkPaintMath.TRUNK_UMBER,
            colBottom = InkPaintMath.TRUNK_UMBER * 0.72f,
            gradHeight = 0f,
            mistNear = 14f,
            mistFar = 85f,
            darkMono = 0.34f,
        )
        val pineTrunksContourCol = linearizeColors(
            LookGateMeshUtils.buildInkContourShell(
                source = trunksRaw,
                baseThickness = 0.012f,
                noiseFreq = 2.0f,
                baseInkRgb = InkPaintMath.COLOR_INK,
                baseColorRgb = InkPaintMath.TRUNK_UMBER,
                papRgb = InkPaintMath.COLOR_PAPER,
                viewerPos = VIEWER_POS,
                flipWinding = true,
            )
        )
        val pineTrunksContourMono = linearizeColors(
            LookGateMeshUtils.buildInkContourShell(
                source = trunksRaw,
                baseThickness = 0.014f,
                noiseFreq = 2.0f,
                baseInkRgb = InkPaintMath.COLOR_INK,
                baseColorRgb = InkPaintMath.COLOR_INK,
                papRgb = InkPaintMath.MONO_PAPER,
                viewerPos = VIEWER_POS,
                flipWinding = true,
            )
        )
        val pineNeedles = LookGateMeshUtils.mergeMeshes(needleList)

        // 6 mossy scholar rocks placed strictly outside 5.5..8.5 m ring around Qilin (0, 0, -7).
        val rockSpecs = listOf(
            Triple(V3(6.4f, -0.10f, -13.2f), V3(1.55f, 1.15f, 1.25f), 101),  // d=8.9m right of Qilin
            Triple(V3(-6.6f, -0.12f, -13.5f), V3(1.45f, 0.95f, 1.15f), 113), // d=9.3m left of Qilin
            Triple(V3(11.2f, -0.15f, -1.0f), V3(1.75f, 1.25f, 1.40f), 127),  // d=12.7m right side
            Triple(V3(-10.8f, -0.15f, 2.5f), V3(1.50f, 1.05f, 1.25f), 139),  // d=14.4m left side
            Triple(V3(1.8f, -0.15f, 9.8f), V3(1.85f, 1.18f, 1.35f), 149),    // d=16.9m facing-away rock
            Triple(V3(-1.6f, -0.15f, -18.5f), V3(2.10f, 1.48f, 1.55f), 163), // d=11.6m distant behind Qilin
        )
        val rockList = ArrayList<PaintedMesh>()
        for ((pos, sc, seed) in rockSpecs) {
            rockList += buildRock(scale = sc, seed = seed).transformed(offset = pos, yawRad = seed * 0.27f)
        }
        val rocksRaw = LookGateMeshUtils.mergeMeshes(rockList)
        // Rich malachite rock bodies with narrow warm ochre foot (gradHeight = 0.44 m)
        val (rocksCol, rocksMono) = paintMeshPair(
            mesh = rocksRaw,
            colTop = Rgb.fromHex(0x287878),
            colBottom = Rgb.fromHex(0xCFA262),
            gradHeight = 0.44f,
            mistNear = 16f,
            mistFar = 85f,
            darkMono = 0.04f,
            yBase = -0.12f,
        )
        val rocksContourCol = linearizeColors(
            LookGateMeshUtils.buildInkContourShell(
                source = rocksRaw,
                baseThickness = 0.020f,
                noiseFreq = 1.9f,
                baseInkRgb = InkPaintMath.RIDGE_INK,
                baseColorRgb = InkPaintMath.ROCK_MALACHITE,
                papRgb = InkPaintMath.COLOR_PAPER,
                viewerPos = VIEWER_POS,
                flipWinding = true,
            )
        )
        val rocksContourMono = linearizeColors(
            LookGateMeshUtils.buildInkContourShell(
                source = rocksRaw,
                baseThickness = 0.022f,
                noiseFreq = 1.9f,
                baseInkRgb = InkPaintMath.COLOR_INK,
                baseColorRgb = InkPaintMath.COLOR_INK,
                papRgb = InkPaintMath.MONO_PAPER,
                viewerPos = VIEWER_POS,
                flipWinding = true,
            )
        )

        // Slender curved reeds clustered near rocks around the water.
        val reedsRaw = buildReedClusters(rockSpecs.map { it.first })
        val (reedsCol, reedsMono) = paintMeshPair(
            mesh = reedsRaw,
            colTop = InkPaintMath.TRUNK_UMBER * 0.72f,
            colBottom = InkPaintMath.COLOR_INK,
            gradHeight = 1.2f,
            mistNear = 12f,
            mistFar = 65f,
            darkMono = 0.35f,
            yBase = -0.05f,
        )

        // 6 soft warm-silk mist wisp ribbons near mountain foot & midground.
        val mistWisps = buildMistWisps(nearMtnPos)

        return BlueGreenWorldData(
            skyDome = skyDome,
            ridgeRings = ridgeRings,
            waterDisc = waterDisc,
            waterNearDisc = waterNearDisc,
            waterBloomRings = waterBloomRings,
            nearMountainColor = mtnCol,
            nearMountainMono = mtnMono,
            nearMountainContourColor = mtnContourCol,
            nearMountainContourMono = mtnContourMono,
            pineTrunksColor = pineTrunksCol,
            pineTrunksMono = pineTrunksMono,
            pineTrunksContourColor = pineTrunksContourCol,
            pineTrunksContourMono = pineTrunksContourMono,
            pineNeedles = pineNeedles,
            rocksColor = rocksCol,
            rocksMono = rocksMono,
            rocksContourColor = rocksContourCol,
            rocksContourMono = rocksContourMono,
            reedsColor = reedsCol,
            reedsMono = reedsMono,
            mistWisps = mistWisps,
        )
    }

    /**
     * Seamless 360-degree ridged mountain profile normalized into `[minH, maxH]` so every view
     * direction shows layered peaks with zero flat gaps.
     */
    fun ridgeProfile(u: Float, seed: Float, minH: Float, maxH: Float, freqScale: Float): Float {
        val wrapped = InkPaintMath.fract(u)
        var v = 0f
        var a = 0.5f
        var freq = 7.5f * freqScale
        for (oct in 0 until 6) {
            val s = seed + oct * 9f
            val wu = InkPaintMath.seedN(wrapped * freq, s)
            val w1 = InkPaintMath.seedN((wrapped + 1f) * freq, s)
            val b = if (wrapped < 0.08f) wu * (wrapped / 0.08f) + w1 * (1f - wrapped / 0.08f) else wu
            v += a * (1f - abs(2f * b - 1f))
            a *= 0.48f
            freq *= 2.08f
        }
        val shaped = v.coerceIn(0f, 1f).toDouble().pow(1.85).toFloat()
        return minH + (maxH - minH) * shaped.coerceIn(0f, 1f)
    }

    private fun buildSkyDome(radius: Float, segU: Int, segV: Int): PaintedMesh {
        val vc = (segU + 1) * (segV + 1)
        val pos = FloatArray(vc * 3)
        val nrm = FloatArray(vc * 3)
        val uv = FloatArray(vc * 2)
        val idx = IntArray(segU * segV * 6)
        val cy = VIEWER_POS.y

        var pIdx = 0
        var uIdx = 0
        for (v in 0..segV) {
            val tv = v.toFloat() / segV // 0 = bottom (south pole), 1 = top (north pole)
            val phi = (1f - tv) * PI.toFloat()
            val ny = cos(phi)
            val sp = sin(phi)
            for (u in 0..segU) {
                val tu = u.toFloat() / segU
                val theta = tu * (PI.toFloat() * 2f)
                val nx = sp * cos(theta)
                val nz = sp * sin(theta)
                pos[pIdx] = nx * radius
                pos[pIdx + 1] = cy + ny * radius
                pos[pIdx + 2] = nz * radius
                nrm[pIdx] = -nx
                nrm[pIdx + 1] = -ny
                nrm[pIdx + 2] = -nz
                pIdx += 3
                uv[uIdx++] = tu
                uv[uIdx++] = tv
            }
        }
        val stride = segU + 1
        var o = 0
        for (v in 0 until segV) {
            for (u in 0 until segU) {
                val i0 = v * stride + u
                val i1 = i0 + 1
                val i2 = i0 + stride
                val i3 = i2 + 1
                // Inside-facing winding
                idx[o++] = i0; idx[o++] = i1; idx[o++] = i2
                idx[o++] = i1; idx[o++] = i3; idx[o++] = i2
            }
        }
        return PaintedMesh(pos, nrm, uv, null, idx)
    }

    /** Subdivided polar ring/disc centered at [QILIN_CENTER] with UVs mapped linearly to `[-uvRadius, +uvRadius]`. */
    private fun buildWaterRing(innerR: Float, outerR: Float, segU: Int, segR: Int, y: Float, uvRadius: Float): PaintedMesh {
        val vc = (segR + 1) * (segU + 1)
        val pos = FloatArray(vc * 3)
        val nrm = FloatArray(vc * 3)
        val uv = FloatArray(vc * 2)
        val idx = IntArray(segR * segU * 6)
        var pIdx = 0
        var uIdx = 0
        for (ri in 0..segR) {
            val tr = ri.toFloat() / segR
            // Non-linear radial distribution puts more detail near the hooves.
            val r = innerR + (outerR - innerR) * (tr * tr * 0.55f + tr * 0.45f)
            for (ui in 0..segU) {
                val tu = ui.toFloat() / segU
                val a = tu * (PI.toFloat() * 2f)
                val dx = cos(a) * r
                val dz = sin(a) * r
                pos[pIdx] = QILIN_CENTER.x + dx
                pos[pIdx + 1] = y
                pos[pIdx + 2] = QILIN_CENTER.z + dz
                nrm[pIdx] = 0f; nrm[pIdx + 1] = 1f; nrm[pIdx + 2] = 0f
                pIdx += 3
                uv[uIdx++] = 0.5f + dx / (uvRadius * 2f)
                uv[uIdx++] = 0.5f - dz / (uvRadius * 2f)
            }
        }
        val stride = segU + 1
        var o = 0
        for (ri in 0 until segR) {
            for (ui in 0 until segU) {
                val a = ri * stride + ui
                val b = a + 1
                val c = a + stride
                val d = c + 1
                // Upward-facing (+Y normal) winding
                idx[o++] = a; idx[o++] = c; idx[o++] = b
                idx[o++] = b; idx[o++] = c; idx[o++] = d
            }
        }
        return PaintedMesh(pos, nrm, uv, null, idx)
    }

    /** Port of `MAKE.mountain` from `web-reference.html` line 205. */
    private fun buildNearMountain(scale: Float, gridN: Int, seed: Float): PaintedMesh {
        val peaks = listOf(
            floatArrayOf(0f, 0f, 1.0f),
            floatArrayOf(-0.46f, -0.24f, 0.66f),
            floatArrayOf(0.52f, 0.16f, 0.54f),
            floatArrayOf(-0.18f, 0.44f, 0.46f),
        )
        val stride = gridN + 1
        val pos = FloatArray(stride * stride * 3)
        val uv = FloatArray(stride * stride * 2)
        val idx = IntArray(gridN * gridN * 6)
        var pIdx = 0
        var uIdx = 0
        for (iz in 0..gridN) {
            val tz = iz.toFloat() / gridN
            val z = (tz - 0.5f) * 2.5f
            for (ix in 0..gridN) {
                val tx = ix.toFloat() / gridN
                val x = (tx - 0.5f) * 2.5f
                var h = 0f
                for (q in peaks) {
                    val d = hypot(x - q[0], z - q[1]) / (0.42f + 0.62f * q[2])
                    val peakH = q[2] * max(0f, 1f - d).toDouble().pow(1.35).toFloat()
                    if (peakH > h) h = peakH
                }
                var ridge = 0f
                var amp = 0.5f
                var freq = 3f
                for (oct in 0..3) {
                    val w = InkPaintMath.seedN(z * freq + seed, 2f) * 2f
                    ridge += amp * (1f - abs(2f * InkPaintMath.seedN(x * freq + w + seed, 1f + oct) - 1f))
                    amp *= 0.5f
                    freq *= 2.1f
                }
                h *= (0.62f + 0.52f * ridge)
                pos[pIdx++] = x * scale
                pos[pIdx++] = (h - 0.04f) * scale * 0.92f
                pos[pIdx++] = z * scale
                uv[uIdx++] = tx
                uv[uIdx++] = 1f - tz
            }
        }
        var o = 0
        for (iz in 0 until gridN) {
            for (ix in 0 until gridN) {
                val a = iz * stride + ix
                val b = a + 1
                val c = a + stride
                val d = c + 1
                idx[o++] = a; idx[o++] = c; idx[o++] = b
                idx[o++] = b; idx[o++] = c; idx[o++] = d
            }
        }
        return PaintedMesh(pos, LookGateMeshUtils.computeVertexNormals(pos, idx), uv, null, idx)
    }

    /** Port of `MAKE.pine` from `web-reference.html` line 200 with merged needle fan quads. */
    private fun buildPine(scale: Float, seed: Int): Pair<PaintedMesh, PaintedMesh> {
        val rng = java.util.Random(seed.toLong() * 2654435761L)
        fun r(): Float = rng.nextFloat()

        val trunkPts = ArrayList<V3>(7)
        var cx = 0f; var cz = 0f
        val h = 5.4f * scale
        val lean = (r() - 0.5f) * 1.8f
        for (i in 0..6) {
            trunkPts += V3(cx, h * i / 6f, cz)
            cx += lean * h * 0.06f + (r() - 0.5f) * h * 0.08f
            cz += (r() - 0.5f) * h * 0.05f
        }
        val trunkMeshes = ArrayList<PaintedMesh>()
        trunkMeshes += LookGateMeshUtils.buildLoftedTube(
            controlPoints = trunkPts,
            lengthSegs = 16,
            radialSegs = 8,
            radiusProfile = { u -> val rad = 0.16f * scale * (1f - 0.78f * u); rad to rad },
        )

        val needleQuads = ArrayList<PaintedMesh>()
        for (b in 0 until 8) {
            val u = 0.36f + 0.64f * b / 7f
            val o = LookGateMeshUtils.sampleCatmullRom(trunkPts, u.coerceIn(0f, 1f))
            val side = if (b % 2 == 1) 1f else -1f
            val bLen = ((1.9f - 1.15f * u) * (0.8f + 0.45f * r()) + 0.5f) * scale
            val ang = (r() * 1.2f - 0.6f)
            val e = V3(o.x + side * bLen * cos(ang), o.y + 0.08f * scale, o.z + bLen * sin(ang) * 1.2f)
            val mid = (o + e) * 0.5f + V3(0f, -0.14f * scale, 0f)
            trunkMeshes += LookGateMeshUtils.buildLoftedTube(
                controlPoints = listOf(o, mid, e),
                lengthSegs = 6,
                radialSegs = 5,
                radiusProfile = { bu -> val rad = 0.042f * scale * (1f - 0.6f * bu); rad to rad },
            )
            // 3 layered pine-needle fan quads per branch (slightly pitched outward for 360° volume)
            for (l in 0 until 3) {
                val frac = 0.48f + l * 0.24f
                val qp = o + (e - o) * frac + V3(0f, 0.18f * scale, 0f)
                val qw = (1.35f + 0.55f * r()) * scale
                val qh = qw * 0.64f
                val yaw = (r() - 0.5f) * 2.6f
                needleQuads += LookGateMeshUtils.buildQuad(qw, qh).transformed(offset = qp, yawRad = yaw)
                needleQuads += LookGateMeshUtils.buildQuad(qw * 0.92f, qh * 0.92f).transformed(offset = qp + V3(0f, 0.08f * scale, 0f), yawRad = yaw + 1.1f)
            }
        }
        return LookGateMeshUtils.mergeMeshes(trunkMeshes) to LookGateMeshUtils.mergeMeshes(needleQuads)
    }

    /** Port of `MAKE.rock` from `web-reference.html` line 204, with welded normals to remove seam creases. */
    private fun buildRock(scale: V3, seed: Int): PaintedMesh {
        val k = seed * 0.37f
        val raw = LookGateMeshUtils.buildEllipsoid(
            center = V3.ZERO,
            radii = V3(1f, 1f, 1f),
            segU = 28,
            segV = 18,
            displaceFn = { p, _ ->
                val x = p.x; val y = p.y; val z = p.z
                val disp = 0.48f +
                    (InkPaintMath.seedN(x * 1.6f + k, 1f) +
                        InkPaintMath.seedN(y * 2.2f + k, 2f) +
                        InkPaintMath.seedN(z * 1.6f + k, 3f)) * 0.32f +
                    (InkPaintMath.seedN(x * 5f + k, 4f) +
                        InkPaintMath.seedN(z * 5f + y * 3f + k, 5f)) * 0.12f
                val py = if (y < -0.2f) y * 0.5f else y
                V3(x * disp * scale.x, py * disp * scale.y + 0.18f * scale.y, z * disp * scale.z)
            },
        )
        val smoothNormals = LookGateMeshUtils.computeWeldedSmoothNormals(raw.positions, raw.indices)
        return PaintedMesh(raw.positions, smoothNormals, raw.uvs, raw.colors, raw.indices)
    }

    /** Delicate reeds strictly clustered near outer rocks (outside Qilin ring 5.5..8.5 m and far from viewer). */
    private fun buildReedClusters(rockPositions: List<V3>): PaintedMesh {
        val rng = java.util.Random(2026101L)
        val meshes = ArrayList<PaintedMesh>()
        for (rp in rockPositions) {
            var placed = 0
            var tries = 0
            while (placed < 5 && tries < 30) {
                tries++
                val a = rng.nextFloat() * PI.toFloat() * 2f
                val dist = 1.6f + rng.nextFloat() * 1.8f
                val bx = rp.x + cos(a) * dist
                val bz = rp.z + sin(a) * dist
                val distToQilin = hypot(bx - QILIN_CENTER.x, bz - QILIN_CENTER.z)
                val distToViewer = hypot(bx - VIEWER_POS.x, bz - VIEWER_POS.z)
                if (distToQilin < 9.0f || distToViewer < 4.5f) continue
                val h = 0.72f + rng.nextFloat() * 0.72f
                val leanX = (rng.nextFloat() - 0.5f) * 0.52f
                val leanZ = (rng.nextFloat() - 0.5f) * 0.36f
                meshes += LookGateMeshUtils.buildLoftedTube(
                    controlPoints = listOf(
                        V3(bx, -0.10f, bz),
                        V3(bx + leanX * 0.25f, h * 0.55f, bz + leanZ * 0.2f),
                        V3(bx + leanX, h, bz + leanZ),
                    ),
                    lengthSegs = 5,
                    radialSegs = 4,
                    radiusProfile = { u -> val r = 0.011f * (1f - 0.65f * u); r to r },
                    capStart = false,
                    capEnd = true,
                )
                placed++
            }
        }
        return LookGateMeshUtils.mergeMeshes(meshes)
    }

    private fun buildMistWisps(nearMtnPos: V3): PaintedMesh {
        val specs = listOf(
            Triple(V3(nearMtnPos.x - 4.5f, 1.35f, nearMtnPos.z - 5.2f), 14f to 3.4f, 0.55f),
            Triple(V3(nearMtnPos.x + 2.5f, 2.15f, nearMtnPos.z + 2.5f), 16f to 3.8f, -0.35f),
            Triple(V3(-12.5f, 2.2f, -20.0f), 18f to 4.2f, 0.28f),
            Triple(V3(16.0f, 1.9f, -18.0f), 16f to 3.6f, -0.45f),
            Triple(V3(-17.0f, 2.1f, 8.0f), 17f to 3.8f, 1.15f),
            Triple(V3(2.0f, 1.6f, -24.5f), 20f to 4.0f, 0.05f),
        )
        return LookGateMeshUtils.mergeMeshes(
            specs.map { (pos, size, yaw) ->
                LookGateMeshUtils.buildQuad(size.first, size.second).transformed(offset = pos, yawRad = yaw)
            }
        )
    }

    private fun paintMeshPair(
        mesh: PaintedMesh,
        colTop: Rgb,
        colBottom: Rgb,
        gradHeight: Float,
        mistNear: Float,
        mistFar: Float,
        darkMono: Float,
        yBase: Float = 0f,
    ): Pair<PaintedMesh, PaintedMesh> {
        val vc = mesh.vertexCount
        val outCol = FloatArray(vc * 4)
        val outMono = FloatArray(vc * 4)
        for (i in 0 until vc) {
            val wx = mesh.positions[i * 3]
            val wy = mesh.positions[i * 3 + 1]
            val wz = mesh.positions[i * 3 + 2]
            val n = V3(mesh.normals[i * 3], mesh.normals[i * 3 + 1], mesh.normals[i * 3 + 2])
            val lp = V3(wx, wy - yBase, wz)
            val wp = V3(wx, wy, wz)

            val c = InkPaintMath.shadeInkMatColor(
                localPos = lp,
                worldPos = wp,
                normal = n,
                viewerPos = VIEWER_POS,
                col = colTop,
                col2 = colBottom,
                grad = gradHeight,
                pap = InkPaintMath.COLOR_PAPER,
                mistNear = mistNear,
                mistFar = mistFar,
                mistStrength = 0.85f,
            ).toLinearApprox()
            outCol[i * 4] = c.r; outCol[i * 4 + 1] = c.g; outCol[i * 4 + 2] = c.b; outCol[i * 4 + 3] = 1f

            val m = InkPaintMath.shadeInkMatMono(
                localPos = lp,
                worldPos = wp,
                normal = n,
                viewerPos = VIEWER_POS,
                dark = darkMono,
                pap = InkPaintMath.MONO_PAPER,
                mistNear = mistNear,
                mistFar = mistFar,
            ).toLinearApprox()
            outMono[i * 4] = m.r; outMono[i * 4 + 1] = m.g; outMono[i * 4 + 2] = m.b; outMono[i * 4 + 3] = 1f
        }
        return mesh.withColors(outCol) to mesh.withColors(outMono)
    }

    private fun linearizeColors(mesh: PaintedMesh): PaintedMesh {
        val src = mesh.colors ?: return mesh
        val out = FloatArray(src.size)
        var i = 0
        while (i + 3 < src.size) {
            out[i] = Rgb.srgbToLinear(src[i].coerceIn(0f, 1f))
            out[i + 1] = Rgb.srgbToLinear(src[i + 1].coerceIn(0f, 1f))
            out[i + 2] = Rgb.srgbToLinear(src[i + 2].coerceIn(0f, 1f))
            out[i + 3] = src[i + 3]
            i += 4
        }
        return mesh.withColors(out)
    }
}
