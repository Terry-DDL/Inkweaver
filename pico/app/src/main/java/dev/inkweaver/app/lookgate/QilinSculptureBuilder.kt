package dev.inkweaver.app.lookgate

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Built Qilin test sculpture (~4.2 m long, ~3.4 m tall to antler tips, standing at local origin
 * with hooves resting at y = 0.0). Target total triangles: strictly 20,000..30,000.
 */
data class QilinSculptureData(
    val bodyColor: PaintedMesh,
    val bodyMono: PaintedMesh,
    val detailsColor: PaintedMesh,
    val detailsMono: PaintedMesh,
    val contourColor: PaintedMesh,
    val contourMono: PaintedMesh,
    val reflectionColor: PaintedMesh,
    val reflectionMono: PaintedMesh,
) {
    val bodyTris: Int get() = bodyColor.triangleCount
    val detailTris: Int get() = detailsColor.triangleCount
    val contourTris: Int get() = contourColor.triangleCount
    val reflectionTris: Int get() = reflectionColor.triangleCount
    val totalTris: Int get() = bodyTris + detailTris + contourTris
}

/**
 * Procedural standing Qilin matching the silhouette and mineral colours
 * in the approved blue-green landscape reference.
 *
 * Facing direction in local space: head at `-X`, tail at `+X`, `+Y` up, symmetric in `Z`.
 * Placed in world at [WORLD_POS] rotated by [WORLD_YAW_RAD] (`-24°`) so a viewer at `(0, 1.62, 0)`
 * sees the classic 3/4 profile.
 */
object QilinSculptureBuilder {
    val WORLD_POS = V3(0f, 0f, -7.0f)
    const val WORLD_YAW_RAD = -0.42f // matches web-reference.html home = -0.42
    val VIEWER_POS = V3(0f, 1.62f, 0f)

    // Detail atlas UV sub-rects (u0, v0, u1, v1) with v=0 bottom, v=1 top.
    val UV_FLAME = floatArrayOf(0.02f, 0.52f, 0.48f, 0.98f)
    val UV_IVORY = floatArrayOf(0.52f, 0.52f, 0.74f, 0.98f)
    val UV_GOLD_EYE = floatArrayOf(0.76f, 0.52f, 0.98f, 0.98f)
    val UV_INK_CURL = floatArrayOf(0.02f, 0.02f, 0.48f, 0.48f)
    val UV_HOOF = floatArrayOf(0.52f, 0.02f, 0.74f, 0.48f)
    val UV_WHITE_HIGHLIGHT = floatArrayOf(0.76f, 0.02f, 0.98f, 0.48f)

    fun build(): QilinSculptureData {
        val bodyParts = ArrayList<PaintedMesh>()

        // 1. Torso: smooth barrel chest tapering gently at waist and rounding sleekly into haunches.
        bodyParts += LookGateMeshUtils.buildLoftedTube(
            controlPoints = listOf(
                V3(-1.05f, 1.56f, 0f),
                V3(-0.62f, 1.51f, 0f),
                V3(-0.02f, 1.41f, 0f),
                V3(0.58f, 1.48f, 0f),
                V3(1.06f, 1.58f, 0f),
                V3(1.26f, 1.66f, 0f),
            ),
            lengthSegs = 32,
            radialSegs = 24,
            radiusProfile = { u ->
                val baseR = lerp(0.54f, 0.44f, u) - 0.055f * sin(u * PI.toFloat())
                val endTaper = sin(u.coerceIn(0.01f, 0.99f) * PI.toFloat()).toDouble().pow(0.32).toFloat()
                val r = (baseR * endTaper).coerceAtLeast(0.06f)
                (r * 0.88f) to (r * 1.05f)
            },
            uvRepeatU = 2.6f,
            uvRepeatV = 1.6f,
            bulgeNoise = 0.04f,
        )

        // 2. Arched dragon neck rising from chest to cranium.
        bodyParts += LookGateMeshUtils.buildLoftedTube(
            controlPoints = listOf(
                V3(-0.74f, 1.62f, 0f),
                V3(-0.98f, 1.98f, 0f),
                V3(-1.22f, 2.34f, 0f),
                V3(-1.42f, 2.54f, 0f),
            ),
            lengthSegs = 18,
            radialSegs = 18,
            radiusProfile = { u ->
                val r = lerp(0.45f, 0.33f, u) * (1f + 0.06f * sin(u * PI.toFloat()))
                (r * 0.90f) to (r * 1.05f)
            },
            uvRepeatU = 1.5f,
            uvRepeatV = 1.4f,
            bulgeNoise = 0.05f,
        )

        // 3. Sculpted Qilin head: cranium, brow ridges, dragon muzzle, lower jaw, ears.
        bodyParts += LookGateMeshUtils.buildEllipsoid(
            center = V3(-1.48f, 2.54f, 0f),
            radii = V3(0.46f, 0.41f, 0.37f),
            segU = 22,
            segV = 16,
            displaceFn = { p, n ->
                // Subtle brow swelling and cheek sculpt
                val brow = if (n.x < -0.15f && n.y > 0.15f) 0.035f * (-n.x) * n.y else 0f
                val g = (InkPaintMath.fb(p.x * 3.1f, p.y * 3.1f, p.z * 3.1f, 2) - 0.5f) * 0.035f
                p + n * (brow + g)
            },
        )
        // Upper muzzle / dragon snout
        bodyParts += LookGateMeshUtils.buildLoftedTube(
            controlPoints = listOf(
                V3(-1.58f, 2.46f, 0f),
                V3(-1.90f, 2.36f, 0f),
                V3(-2.14f, 2.33f, 0f),
                V3(-2.26f, 2.36f, 0f),
            ),
            lengthSegs = 14,
            radialSegs = 16,
            radiusProfile = { u ->
                val r = lerp(0.31f, 0.19f, u) * smoothEnd(u, 0.04f, 0.18f)
                val flare = if (u > 0.65f) 1f + 0.16f * sin((u - 0.65f) / 0.35f * PI.toFloat()) else 1f
                (r * 0.96f * flare) to (r * 0.78f * flare)
            },
            uvRepeatU = 1.0f,
            uvRepeatV = 1.0f,
        )
        // Lower jaw slightly open for spirited expression
        bodyParts += LookGateMeshUtils.buildLoftedTube(
            controlPoints = listOf(
                V3(-1.54f, 2.24f, 0f),
                V3(-1.82f, 2.13f, 0f),
                V3(-2.06f, 2.08f, 0f),
            ),
            lengthSegs = 10,
            radialSegs = 12,
            radiusProfile = { u ->
                val r = lerp(0.20f, 0.11f, u) * smoothEnd(u, 0.04f, 0.18f)
                (r * 1.15f) to (r * 0.62f)
            },
            uvRepeatU = 0.8f,
            uvRepeatV = 0.8f,
        )
        // Symmetric brow pads, nostrils, swept ears
        for (s in floatArrayOf(-1f, 1f)) {
            bodyParts += LookGateMeshUtils.buildEllipsoid(
                center = V3(-2.22f, 2.42f, 0.11f * s),
                radii = V3(0.085f, 0.072f, 0.072f),
                segU = 10,
                segV = 8,
            )
            // Swept ear
            bodyParts += LookGateMeshUtils.buildLoftedTube(
                controlPoints = listOf(
                    V3(-1.32f, 2.72f, 0.28f * s),
                    V3(-1.14f, 2.86f, 0.42f * s),
                    V3(-0.98f, 2.98f, 0.54f * s),
                ),
                lengthSegs = 8,
                radialSegs = 8,
                radiusProfile = { u ->
                    val r = lerp(0.11f, 0.022f, u)
                    (r * 0.65f) to r
                },
            )
            // Subtle cheek ridge / brow crest
            bodyParts += LookGateMeshUtils.buildLoftedTube(
                controlPoints = listOf(
                    V3(-1.82f, 2.66f, 0.18f * s),
                    V3(-1.58f, 2.79f, 0.30f * s),
                    V3(-1.38f, 2.85f, 0.36f * s),
                ),
                lengthSegs = 7,
                radialSegs = 8,
                radiusProfile = { u ->
                    val r = lerp(0.06f, 0.04f, u)
                    r to (r * 0.85f)
                },
            )
        }

        // 4. Four muscular legs ending cleanly with hooves resting at y = 0.0
        for (s in floatArrayOf(-1f, 1f)) {
            // Front leg
            bodyParts += LookGateMeshUtils.buildLoftedTube(
                controlPoints = listOf(
                    V3(-0.66f, 1.40f, 0.25f * s),
                    V3(-0.82f, 0.90f, 0.36f * s),
                    V3(-0.72f, 0.44f, 0.38f * s),
                    V3(-0.81f, 0.16f, 0.39f * s),
                    V3(-0.84f, 0.04f, 0.39f * s),
                ),
                lengthSegs = 18,
                radialSegs = 16,
                radiusProfile = { u ->
                    val thigh = lerp(0.28f, 0.12f, (u / 0.68f).coerceIn(0f, 1f))
                    val fetlock = if (u > 0.72f) lerp(0.11f, 0.165f, (u - 0.72f) / 0.28f) else thigh
                    (fetlock * 0.95f) to (fetlock * 1.02f)
                },
                uvRepeatU = 1.4f,
                uvRepeatV = 1.0f,
                bulgeNoise = 0.04f,
            )
            // Back leg (poised athletic curve)
            bodyParts += LookGateMeshUtils.buildLoftedTube(
                controlPoints = listOf(
                    V3(0.70f, 1.46f, 0.24f * s),
                    V3(0.60f, 0.92f, 0.36f * s),
                    V3(0.95f, 0.48f, 0.38f * s),
                    V3(0.85f, 0.16f, 0.39f * s),
                    V3(0.82f, 0.04f, 0.39f * s),
                ),
                lengthSegs = 18,
                radialSegs = 16,
                radiusProfile = { u ->
                    val thigh = lerp(0.32f, 0.125f, (u / 0.68f).coerceIn(0f, 1f))
                    val fetlock = if (u > 0.72f) lerp(0.11f, 0.17f, (u - 0.72f) / 0.28f) else thigh
                    (fetlock * 0.95f) to (fetlock * 1.03f)
                },
                uvRepeatU = 1.4f,
                uvRepeatV = 1.0f,
                bulgeNoise = 0.04f,
            )
        }

        val rawBody = LookGateMeshUtils.mergeMeshes(bodyParts)

        // 5. Crisp painted details (merged into one mesh with atlas UVs)
        val detailParts = ArrayList<PaintedMesh>()
        val detailBaseTint = ArrayList<Rgb>()

        fun addDetail(mesh: PaintedMesh, rgb: Rgb) {
            detailParts += mesh
            detailBaseTint += rgb
        }

        // Branching ivory antlers (symmetric)
        for (s in floatArrayOf(-1f, 1f)) {
            addDetail(
                LookGateMeshUtils.buildLoftedTube(
                    controlPoints = listOf(
                        V3(-1.35f, 2.84f, 0.16f * s),
                        V3(-1.15f, 3.25f, 0.30f * s),
                        V3(-1.25f, 3.70f, 0.42f * s),
                        V3(-1.05f, 4.05f, 0.36f * s),
                    ),
                    lengthSegs = 18, radialSegs = 8,
                    radiusProfile = { u -> val r = 0.056f * (1f - 0.68f * u); r to r },
                    uvRect = UV_IVORY,
                ),
                InkPaintMath.IVORY,
            )
            addDetail(
                LookGateMeshUtils.buildLoftedTube(
                    controlPoints = listOf(
                        V3(-1.18f, 3.30f, 0.30f * s),
                        V3(-0.85f, 3.50f, 0.42f * s),
                        V3(-0.75f, 3.80f, 0.40f * s),
                    ),
                    lengthSegs = 12, radialSegs = 6,
                    radiusProfile = { u -> val r = 0.042f * (1f - 0.72f * u); r to r },
                    uvRect = UV_IVORY,
                ),
                InkPaintMath.IVORY,
            )
            addDetail(
                LookGateMeshUtils.buildLoftedTube(
                    controlPoints = listOf(
                        V3(-1.24f, 3.62f, 0.40f * s),
                        V3(-1.50f, 3.82f, 0.50f * s),
                        V3(-1.52f, 4.05f, 0.46f * s),
                    ),
                    lengthSegs = 12, radialSegs = 6,
                    radiusProfile = { u -> val r = 0.036f * (1f - 0.72f * u); r to r },
                    uvRect = UV_IVORY,
                ),
                InkPaintMath.IVORY,
            )
            // Small ivory canine fangs
            addDetail(
                LookGateMeshUtils.buildLoftedTube(
                    controlPoints = listOf(
                        V3(-2.12f, 2.25f, 0.13f * s),
                        V3(-2.14f, 2.08f, 0.15f * s),
                    ),
                    lengthSegs = 5, radialSegs = 6,
                    radiusProfile = { u -> val r = 0.032f * (1f - 0.85f * u); r to r },
                    uvRect = UV_IVORY,
                ),
                InkPaintMath.IVORY,
            )
            // Golden eyes protruding slightly from cranium + dark pupil cap
            addDetail(
                LookGateMeshUtils.buildEllipsoid(
                    center = V3(-1.76f, 2.60f, 0.25f * s),
                    radii = V3(0.098f, 0.098f, 0.098f),
                    segU = 14, segV = 10,
                    uvRect = UV_GOLD_EYE,
                ),
                InkPaintMath.GOLD_EYE,
            )
            addDetail(
                LookGateMeshUtils.buildEllipsoid(
                    center = V3(-1.825f, 2.60f, 0.305f * s),
                    radii = V3(0.046f, 0.052f, 0.046f),
                    segU = 10, segV = 8,
                    uvRect = UV_INK_CURL,
                ),
                InkPaintMath.SUMI_INK,
            )
            // Curving dragon whiskers in dark sumi ink
            addDetail(
                LookGateMeshUtils.buildLoftedTube(
                    controlPoints = listOf(
                        V3(-2.15f, 2.31f, 0.16f * s),
                        V3(-2.45f, 2.15f, 0.40f * s),
                        V3(-2.50f, 2.45f, 0.65f * s),
                        V3(-2.30f, 2.60f, 0.80f * s),
                    ),
                    lengthSegs = 16, radialSegs = 6,
                    radiusProfile = { u -> val r = 0.025f * (1f - 0.72f * u); r to r },
                    uvRect = UV_INK_CURL,
                ),
                InkPaintMath.SUMI_INK,
            )
            // Hooves grounding feet visually
            addDetail(
                LookGateMeshUtils.buildEllipsoid(
                    center = V3(-0.85f, 0.06f, 0.41f * s),
                    radii = V3(0.18f, 0.08f, 0.16f),
                    segU = 12, segV = 8,
                    uvRect = UV_HOOF,
                ),
                InkPaintMath.SUMI_INK,
            )
            addDetail(
                LookGateMeshUtils.buildEllipsoid(
                    center = V3(0.82f, 0.06f, 0.41f * s),
                    radii = V3(0.18f, 0.08f, 0.16f),
                    segU = 12, segV = 8,
                    uvRect = UV_HOOF,
                ),
                InkPaintMath.SUMI_INK,
            )
            // Cloud-scroll curls on neck, shoulder, and hip (exact positions from PLAN.beast)
            val curls = listOf(
                V3(-1.20f, 2.25f, 0.37f * s) to 0.19f,
                V3(-0.88f, 1.94f, 0.43f * s) to 0.21f,
                V3(0.75f, 1.56f, 0.44f * s) to 0.21f,
            )
            for ((cc, cr) in curls) {
                addDetail(LookGateMeshUtils.buildCurl(cr, cc, s, UV_INK_CURL), InkPaintMath.SUMI_INK)
            }
            // Fetlock ankle flames (front and back)
            val frontTips = listOf(V3(-0.35f, 0.95f, 0.48f * s), V3(-0.25f, 0.72f, 0.50f * s), V3(-0.32f, 0.50f, 0.48f * s))
            frontTips.forEachIndexed { idx, tip ->
                addDetail(LookGateMeshUtils.buildFlameBlade(V3(-0.72f, 0.48f, 0.41f * s), tip, 0.14f, idx, UV_FLAME), InkPaintMath.FLAME_CINNABAR)
            }
            val backTips = listOf(V3(1.40f, 0.98f, 0.48f * s), V3(1.50f, 0.74f, 0.50f * s), V3(1.40f, 0.52f, 0.48f * s))
            backTips.forEachIndexed { idx, tip ->
                addDetail(LookGateMeshUtils.buildFlameBlade(V3(0.96f, 0.48f, 0.41f * s), tip, 0.14f, idx, UV_FLAME), InkPaintMath.FLAME_CINNABAR)
            }
        }

        // Cinnabar flame mane along neck
        val maneOrigin = V3(-1.02f, 2.45f, 0f)
        val maneTips = listOf(
            V3(-0.92f, 3.25f, 0f),
            V3(-0.62f, 3.08f, 0.12f),
            V3(-0.60f, 3.02f, -0.12f),
            V3(-0.38f, 2.78f, 0.10f),
            V3(-0.36f, 2.74f, -0.10f),
            V3(-0.22f, 2.42f, 0f),
            V3(-0.18f, 2.14f, 0.10f),
            V3(-0.18f, 2.14f, -0.10f),
        )
        maneTips.forEachIndexed { idx, tip ->
            addDetail(LookGateMeshUtils.buildFlameBlade(maneOrigin, tip, 0.21f, idx, UV_FLAME), InkPaintMath.FLAME_CINNABAR)
        }

        // Sweeping cinnabar flame tail
        val tailOrigin = V3(1.26f, 1.72f, 0f)
        val tailTips = listOf(
            V3(1.92f, 2.92f, 0f),
            V3(2.22f, 2.72f, 0.15f),
            V3(2.22f, 2.66f, -0.15f),
            V3(2.42f, 2.30f, 0.10f),
            V3(2.40f, 2.24f, -0.10f),
            V3(2.30f, 1.88f, 0f),
        )
        tailTips.forEachIndexed { idx, tip ->
            addDetail(LookGateMeshUtils.buildFlameBlade(tailOrigin, tip, 0.24f, idx, UV_FLAME), InkPaintMath.FLAME_CINNABAR)
        }

        // Bake stepped painted lighting into vertex colors for body & details!
        // Because the probe verified MeshModel.colors works AND multiplies cleanly with SRGB texture,
        // vertex colors carry pure stepped wash + warm/cool shading + mist while textures carry
        // razor-sharp scales, mineral grain, ivory/eye/flame pigments!
        val bodyColorArr = FloatArray(rawBody.vertexCount * 4)
        val bodyMonoArr = FloatArray(rawBody.vertexCount * 4)
        paintShadedLightColors(
            mesh = rawBody,
            outColor = bodyColorArr,
            outMono = bodyMonoArr,
            baseAlbedo = InkPaintMath.QILIN_MALACHITE,
            papColor = InkPaintMath.COLOR_PAPER,
            papMono = InkPaintMath.MONO_PAPER,
            darkMono = 0.05f,
            neutralTexScale = true,
        )

        val detailColorMeshes = ArrayList<PaintedMesh>(detailParts.size)
        val detailMonoMeshes = ArrayList<PaintedMesh>(detailParts.size)
        for (i in detailParts.indices) {
            val dm = detailParts[i]
            val tint = detailBaseTint[i]
            val dCol = FloatArray(dm.vertexCount * 4)
            val dMono = FloatArray(dm.vertexCount * 4)
            paintShadedLightColors(
                mesh = dm,
                outColor = dCol,
                outMono = dMono,
                baseAlbedo = tint,
                papColor = InkPaintMath.COLOR_PAPER,
                papMono = InkPaintMath.MONO_PAPER,
                darkMono = if (tint == InkPaintMath.SUMI_INK) 0.35f else -0.04f,
                neutralTexScale = true,
            )
            detailColorMeshes += dm.withColors(dCol)
            detailMonoMeshes += dm.withColors(dMono)
        }
        val mergedDetailsColor = LookGateMeshUtils.mergeMeshes(detailColorMeshes)
        val mergedDetailsMono = LookGateMeshUtils.mergeMeshes(detailMonoMeshes)

        // Generate fine back-face ink contour shells with welded smooth normals and noise-varied brush width.
        val contourColorBody = LookGateMeshUtils.buildInkContourShell(
            source = rawBody,
            baseThickness = 0.0135f,
            noiseFreq = 2.6f,
            baseInkRgb = InkPaintMath.COLOR_INK,
            baseColorRgb = InkPaintMath.QILIN_MALACHITE,
            papRgb = InkPaintMath.COLOR_PAPER,
            viewerPos = VIEWER_POS,
            worldOffset = WORLD_POS,
            flipWinding = true,
        )
        val contourMonoBody = LookGateMeshUtils.buildInkContourShell(
            source = rawBody,
            baseThickness = 0.0155f,
            noiseFreq = 2.6f,
            baseInkRgb = InkPaintMath.COLOR_INK,
            baseColorRgb = InkPaintMath.COLOR_INK,
            papRgb = InkPaintMath.MONO_PAPER,
            viewerPos = VIEWER_POS,
            worldOffset = WORLD_POS,
            flipWinding = true,
        )
        // Delicate contours for antlers & flames (indices 0..5 = antlers, 26..39 = mane & tail flames)
        val accentSources = ArrayList<PaintedMesh>()
        for (idx in detailParts.indices) {
            if (idx < 6 || idx >= detailParts.size - 14) {
                accentSources += detailParts[idx]
            }
        }
        val accentMerged = LookGateMeshUtils.mergeMeshes(accentSources)
        val contourColorAccent = LookGateMeshUtils.buildInkContourShell(
            source = accentMerged,
            baseThickness = 0.0055f,
            noiseFreq = 3.2f,
            baseInkRgb = InkPaintMath.COLOR_INK,
            baseColorRgb = InkPaintMath.QILIN_ACCENT_CINNABAR,
            papRgb = InkPaintMath.COLOR_PAPER,
            viewerPos = VIEWER_POS,
            worldOffset = WORLD_POS,
            flipWinding = true,
        )
        val contourMonoAccent = LookGateMeshUtils.buildInkContourShell(
            source = accentMerged,
            baseThickness = 0.0065f,
            noiseFreq = 3.2f,
            baseInkRgb = InkPaintMath.COLOR_INK,
            baseColorRgb = InkPaintMath.COLOR_INK,
            papRgb = InkPaintMath.MONO_PAPER,
            viewerPos = VIEWER_POS,
            worldOffset = WORLD_POS,
            flipWinding = true,
        )

        val contourColorAll = LookGateMeshUtils.mergeMeshes(listOf(contourColorBody, contourColorAccent))
        val contourMonoAll = LookGateMeshUtils.mergeMeshes(listOf(contourMonoBody, contourMonoAccent))

        // Strip tube UVs and synthesize uniform world-meter UVs purely from positions & normals
        // (matching the UV-less smooth-union shape engine).
        val uvLessBodyColor = LookGateMeshUtils.projectDominantAxisUvs(
            rawBody.withColors(bodyColorArr),
            scalePerMeter = 1.02f,
        )
        val uvLessBodyMono = LookGateMeshUtils.projectDominantAxisUvs(
            rawBody.withColors(bodyMonoArr),
            scalePerMeter = 1.02f,
        )
        val reflectionColor = LookGateMeshUtils.buildQilinReflectionMesh(uvLessBodyColor, mono = false)
        val reflectionMono = LookGateMeshUtils.buildQilinReflectionMesh(uvLessBodyMono, mono = true)

        return QilinSculptureData(
            bodyColor = uvLessBodyColor,
            bodyMono = uvLessBodyMono,
            detailsColor = mergedDetailsColor,
            detailsMono = mergedDetailsMono,
            contourColor = linearizeMeshColors(contourColorAll),
            contourMono = linearizeMeshColors(contourMonoAll),
            reflectionColor = reflectionColor,
            reflectionMono = reflectionMono,
        )
    }

    /**
     * Paints stepped light modulation (relative to texture albedo!) into linearized `MeshModel.colors`
     * so fine scale patterns and mineral grain remain sharp in SRGB textures without double-darkening.
     */
    private fun paintShadedLightColors(
        mesh: PaintedMesh,
        outColor: FloatArray,
        outMono: FloatArray,
        baseAlbedo: Rgb,
        papColor: Rgb,
        papMono: Rgb,
        darkMono: Float,
        neutralTexScale: Boolean,
    ) {
        val cCos = cos(WORLD_YAW_RAD)
        val cSin = sin(WORLD_YAW_RAD)
        for (i in 0 until mesh.vertexCount) {
            val lx = mesh.positions[i * 3]
            val ly = mesh.positions[i * 3 + 1]
            val lz = mesh.positions[i * 3 + 2]
            val wx = lx * cCos + lz * cSin + WORLD_POS.x
            val wy = ly + WORLD_POS.y
            val wz = -lx * cSin + lz * cCos + WORLD_POS.z

            val nx = mesh.normals[i * 3]
            val ny = mesh.normals[i * 3 + 1]
            val nz = mesh.normals[i * 3 + 2]
            val wnx = nx * cCos + nz * cSin
            val wny = ny
            val wnz = -nx * cSin + nz * cCos

            val localP = V3(lx, ly, lz)
            val worldP = V3(wx, wy, wz)
            val worldN = V3(wnx, wny, wnz)

            // Stepped painted lighting factor (neutral warm highlight / cool shadow) for multiplying SRGB texture
            val g = InkPaintMath.fb(lx * 2.2f + 3f, ly * 2.2f + 3f, lz * 2.2f + 3f, 4)
            val v = (VIEWER_POS - worldP).normalized()
            val nDotV = worldN.normalized().dot(v)
            val n = if (nDotV < 0f) worldN.normalized() * -1f else worldN.normalized()
            val q = n.dot(InkPaintMath.KEY_LIGHT_DIR) + (g - 0.5f) * 0.52f
            var s = InkPaintMath.smoothstep(-0.45f, 0.75f, q)
            s = InkPaintMath.mix(s, kotlin.math.floor(s * 4f + 0.5f) / 4f, 0.35f)

            val lightRgb = if (neutralTexScale) {
                val isDetailWarm = baseAlbedo.r > baseAlbedo.g + 0.12f
                val shadow = if (isDetailWarm) Rgb(0.42f, 0.38f, 0.44f) else Rgb(0.28f, 0.52f, 0.65f)
                val lit = if (isDetailWarm) Rgb(1.00f, 0.99f, 0.96f) else Rgb(1.00f, 1.00f, 0.96f)
                val gr = InkPaintMath.n3(wx * 22f, wy * 22f, wz * 22f)
                (InkPaintMath.mix(shadow, lit, s) * (0.94f + 0.10f * gr)).clamped()
            } else {
                InkPaintMath.shadeInkMatColor(localP, worldP, worldN, VIEWER_POS, baseAlbedo, pap = papColor)
            }
            val linC = lightRgb.toLinearApprox()
            outColor[i * 4] = linC.r
            outColor[i * 4 + 1] = linC.g
            outColor[i * 4 + 2] = linC.b
            outColor[i * 4 + 3] = 1f

            val monoRgb = InkPaintMath.shadeInkMatMono(localP, worldP, worldN, VIEWER_POS, dark = darkMono, pap = papMono)
            val linM = monoRgb.toLinearApprox()
            outMono[i * 4] = linM.r
            outMono[i * 4 + 1] = linM.g
            outMono[i * 4 + 2] = linM.b
            outMono[i * 4 + 3] = 1f
        }
    }

    private fun linearizeMeshColors(mesh: PaintedMesh): PaintedMesh {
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

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun expBell(x: Float, center: Float, width: Float): Float {
        val d = (x - center) / width
        return kotlin.math.exp(-d * d * 0.9f)
    }

    private fun smoothEnd(u: Float, startFade: Float, endFade: Float): Float =
        InkPaintMath.smoothstep(0f, startFade, u) * InkPaintMath.smoothstep(1f, 1f - endFade, u)
}
