package dev.inkweaver.app.lookgate

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureParameter
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI

private const val TAG = "BlueGreenLookGate"

internal data class PreparedLookAssets(
    val qilin: QilinSculptureData,
    val world: BlueGreenWorldData,
    val bitmaps: PreparedBlueGreenBitmaps,
    val meshBuildMs: Long,
)

internal class UploadTask(
    val name: String,
    val run: () -> Unit,
)

/**
 * Full PICO Spatial SDK 6.3.4 scene for IW-10A R1.
 *
 * Key R1 improvements:
 * - Geometry-profiled azurite/malachite ridge rings with relative-height foot mist.
 * - Dominant-axis-projected Qilin scales (zero dependency on tube UVs).
 * - Separate 1024 px near ripple texture with thin dark teal concentric lines + faint reflection.
 * - Seamless malachite scholar rocks with narrow ochre feet & cleared 5.5..8.5 m reed ring.
 * - Frame-sliced [UploadQueue] so main-thread texture uploads & mesh builds spread cleanly across
 *   frames instead of blocking in one >1 s stall.
 */
internal class BlueGreenLookScene {
    companion object {
        /** Builds all meshes and CPU bitmaps off the main thread to avoid Android ANR. */
        fun prepareAssets(context: Context): PreparedLookAssets {
            val tMesh = SystemClock.elapsedRealtime()
            val qilin = QilinSculptureBuilder.build()
            val world = BlueGreenWorldBuilder.build()
            val meshBuildMs = SystemClock.elapsedRealtime() - tMesh
            val bitmaps = BlueGreenTextureSet.prepareBitmaps(context)
            return PreparedLookAssets(qilin, world, bitmaps, meshBuildMs)
        }
    }

    val rootEntity: Entity = Entity().apply {
        setName("BlueGreenLookRoot")
        components[TransformComponent::class.java]?.setScaleVector(Vector3(0.0001f))
    }

    private val drawOrderGroup: DrawOrderGroup = DrawOrderGroup.create()
    private val ownedMeshes = ArrayList<MeshResource>()
    private val ownedMaterials = ArrayList<UnlitMaterial>()
    private val ownedTextures = ArrayList<TextureResource>()

    private data class BloomPair(
        val mono: Entity,
        val color: Entity,
        val fadeOverlay: Entity?,
        val fadeMat: UnlitMaterial?,
        val startT: Float,
        val endT: Float,
    )

    private data class WaterRingOverlay(
        val entity: Entity,
        val mat: UnlitMaterial,
        val startT: Float,
        val endT: Float,
    )

    private val bloomPairs = ArrayList<BloomPair>()
    private val waterOverlays = ArrayList<WaterRingOverlay>()
    private var waterMonoEntity: Entity? = null
    private var waterColorEntity: Entity? = null
    private var waterColorMat: UnlitMaterial? = null
    private var waterNearMonoMat: UnlitMaterial? = null
    private var waterNearColorMat: UnlitMaterial? = null
    private var waterNearMonoEntity: Entity? = null
    private var waterNearColorEntity: Entity? = null
    private var reflMonoEntity: Entity? = null
    private var reflColorEntity: Entity? = null
    private var reflMonoMat: UnlitMaterial? = null
    private var reflColorMat: UnlitMaterial? = null
    private var mistEntity: Entity? = null

    private var sculptureTris = 0
    private var steadyWorldTris = 0
    private var totalSteadyTris = 0
    private var peakBloomTris = 0
    private var steadyDrawCalls = 0
    private var bloomPeakDrawCalls = 0
    private var lastAppliedProgress = -1f
    private var initialized = false

    /**
     * Breaks all GPU texture uploads and mesh/entity creations into small discrete tasks
     * so [BlueGreenLookStage] can execute them within a per-frame time budget.
     */
    fun buildUploadQueue(
        prepared: PreparedLookAssets,
        initialProgress: Float,
        enableBloomOverlays: Boolean,
    ): ArrayDeque<UploadTask> {
        val queue = ArrayDeque<UploadTask>()
        val qilin = prepared.qilin
        val world = prepared.world
        val bmp = prepared.bitmaps

        val repeatUV = MaterialTextureSampler().apply {
            sWrapMode = com.pico.spatial.core.ecs.resource.SamplerWrapMode.REPEAT
            tWrapMode = com.pico.spatial.core.ecs.resource.SamplerWrapMode.REPEAT
            minFilter = com.pico.spatial.core.ecs.resource.SamplerMinFilter.LINEAR_MIPMAP_LINEAR
            magFilter = com.pico.spatial.core.ecs.resource.SamplerMagFilter.LINEAR
        }
        val repeatUClampV = MaterialTextureSampler().apply {
            sWrapMode = com.pico.spatial.core.ecs.resource.SamplerWrapMode.REPEAT
            tWrapMode = com.pico.spatial.core.ecs.resource.SamplerWrapMode.CLAMP_TO_EDGE
            minFilter = com.pico.spatial.core.ecs.resource.SamplerMinFilter.LINEAR_MIPMAP_LINEAR
            magFilter = com.pico.spatial.core.ecs.resource.SamplerMagFilter.LINEAR
        }
        val clampUV = MaterialTextureSampler().apply {
            sWrapMode = com.pico.spatial.core.ecs.resource.SamplerWrapMode.CLAMP_TO_EDGE
            tWrapMode = com.pico.spatial.core.ecs.resource.SamplerWrapMode.CLAMP_TO_EDGE
            minFilter = com.pico.spatial.core.ecs.resource.SamplerMinFilter.LINEAR_MIPMAP_LINEAR
            magFilter = com.pico.spatial.core.ecs.resource.SamplerMagFilter.LINEAR
        }

        lateinit var skyColorTex: TextureResource
        lateinit var skyMonoTex: TextureResource
        val ridgeColorTex = arrayOfNulls<TextureResource>(3)
        val ridgeMonoTex = arrayOfNulls<TextureResource>(3)
        lateinit var waterColorTex: TextureResource
        lateinit var waterMonoTex: TextureResource
        lateinit var waterNearColorTex: TextureResource
        lateinit var waterNearMonoTex: TextureResource
        lateinit var qilinBodyColorTex: TextureResource
        lateinit var qilinBodyMonoTex: TextureResource
        lateinit var detailAtlasColorTex: TextureResource
        lateinit var detailAtlasMonoTex: TextureResource
        lateinit var pineNeedleColorTex: TextureResource
        lateinit var pineNeedleMonoTex: TextureResource
        lateinit var mistWispTex: TextureResource
        lateinit var mineralGrainTex: TextureResource

        fun trackTex(t: TextureResource): TextureResource = t.also { ownedTextures.add(it) }

        // Individual texture upload tasks (one GPU upload per task)
        queue += UploadTask("tex_sky_c") { skyColorTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.skyColor, "iw10_sky_c")) }
        queue += UploadTask("tex_sky_m") { skyMonoTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.skyMono, "iw10_sky_m")) }
        for (i in 0 until 3) {
            queue += UploadTask("tex_ridge_c_$i") { ridgeColorTex[i] = trackTex(BlueGreenTextureSet.uploadSingle(bmp.ridgesColor[i], "iw10_ridge_c_$i")) }
            queue += UploadTask("tex_ridge_m_$i") { ridgeMonoTex[i] = trackTex(BlueGreenTextureSet.uploadSingle(bmp.ridgesMono[i], "iw10_ridge_m_$i")) }
        }
        queue += UploadTask("tex_water_c") { waterColorTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.waterColor, "iw10_water_c")) }
        queue += UploadTask("tex_water_m") { waterMonoTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.waterMono, "iw10_water_m")) }
        queue += UploadTask("tex_water_near_c") { waterNearColorTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.waterNearColor, "iw10_wnear_c")) }
        queue += UploadTask("tex_water_near_m") { waterNearMonoTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.waterNearMono, "iw10_wnear_m")) }
        queue += UploadTask("tex_qilin_c") { qilinBodyColorTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.qilinBodyColor, "iw10_qilin_c")) }
        queue += UploadTask("tex_qilin_m") { qilinBodyMonoTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.qilinBodyMono, "iw10_qilin_m")) }
        queue += UploadTask("tex_detail_c") { detailAtlasColorTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.detailAtlasColor, "iw10_det_c")) }
        queue += UploadTask("tex_detail_m") { detailAtlasMonoTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.detailAtlasMono, "iw10_det_m")) }
        queue += UploadTask("tex_pine_c") { pineNeedleColorTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.pineNeedleColor, "iw10_pine_c")) }
        queue += UploadTask("tex_pine_m") { pineNeedleMonoTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.pineNeedleMono, "iw10_pine_m")) }
        queue += UploadTask("tex_mist") { mistWispTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.mistWisp, "iw10_mist")) }
        queue += UploadTask("tex_grain") { mineralGrainTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.mineralGrain, "iw10_grain")) }

        val qilinYawDeg = (QilinSculptureBuilder.WORLD_YAW_RAD * 180f / PI.toFloat())
        val qilinPos = Vector3(
            QilinSculptureBuilder.WORLD_POS.x,
            QilinSculptureBuilder.WORLD_POS.y,
            QilinSculptureBuilder.WORLD_POS.z,
        )

        // 0. Sky dome
        queue += UploadTask("mesh_sky") {
            val skyMesh = trackMesh(toMeshResource(world.skyDome, "iw10_sky_dome", includeColors = false))
            val skyMono = addModelEntity("SkyMono", skyMesh, makeTexMat(skyMonoTex, repeatUClampV, BlendingMode.OPAQUE, MaterialCullingMode.NONE), order = 0)
            val skyColorOpaque = addModelEntity("SkyColorOpaque", skyMesh, makeTexMat(skyColorTex, repeatUClampV, BlendingMode.OPAQUE, MaterialCullingMode.NONE), order = 1)
            val skyFadeMat = if (enableBloomOverlays) {
                makeTexMat(skyColorTex, repeatUClampV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f)
            } else null
            val skyFade = if (skyFadeMat != null) addModelEntity("SkyColorFade", skyMesh, skyFadeMat, order = 2) else null
            bloomPairs += BloomPair(skyMono, skyColorOpaque, skyFade, skyFadeMat, startT = 0.72f, endT = 1.00f)
        }

        // 1..3. Geometry-profiled mountain ridge rings
        val ridgeBloomWindows = listOf(0.46f to 0.74f, 0.56f to 0.84f, 0.64f to 0.94f)
        val ridgeOrders = intArrayOf(16, 13, 10)
        for (i in 0 until 3) {
            queue += UploadTask("mesh_ridge_$i") {
                val rMesh = trackMesh(toMeshResource(world.ridgeRings[i], "iw10_ridge_$i", includeColors = false))
                val rMono = addModelEntity("RidgeMono_$i", rMesh, makeTexMat(ridgeMonoTex[i]!!, repeatUClampV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false), order = ridgeOrders[i])
                val rColor = addModelEntity("RidgeColor_$i", rMesh, makeTexMat(ridgeColorTex[i]!!, repeatUClampV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false), order = ridgeOrders[i] + 1)
                val (sT, eT) = ridgeBloomWindows[i]
                bloomPairs += BloomPair(rMono, rColor, null, null, startT = sT, endT = eT)
            }
        }

        // 4. Far lake + separate sharp near ripple disc + faint Qilin water reflection
        queue += UploadTask("mesh_water") {
            val waterMesh = trackMesh(toMeshResource(world.waterDisc, "iw10_water_disc", includeColors = false))
            waterMonoEntity = addModelEntity("WaterMono", waterMesh, makeTexMat(waterMonoTex, clampUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false), order = 20)
            val wcMat = makeTexMat(waterColorTex, clampUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false)
            waterColorMat = wcMat
            waterColorEntity = addModelEntity("WaterColorFull", waterMesh, wcMat, order = 21)

            val nearMesh = trackMesh(toMeshResource(world.waterNearDisc, "iw10_water_near", includeColors = false))
            val wnmMat = makeTexMat(waterNearMonoTex, clampUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false)
            waterNearMonoMat = wnmMat
            waterNearMonoEntity = addModelEntity("WaterNearMono", nearMesh, wnmMat, order = 25)
            val wncMat = makeTexMat(waterNearColorTex, clampUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false)
            waterNearColorMat = wncMat
            waterNearColorEntity = addModelEntity("WaterNearColor", nearMesh, wncMat, order = 26)

            if (enableBloomOverlays) {
                val waterWindows = listOf(0.06f to 0.32f, 0.20f to 0.48f, 0.34f to 0.66f)
                for (i in world.waterBloomRings.indices) {
                    val ringMesh = trackMesh(toMeshResource(world.waterBloomRings[i], "iw10_wring_$i", includeColors = false))
                    val ringMat = makeTexMat(waterColorTex, clampUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false)
                    val ringEnt = addModelEntity("WaterBloomRing_$i", ringMesh, ringMat, order = 22 + i)
                    val (sT, eT) = waterWindows[i]
                    waterOverlays += WaterRingOverlay(ringEnt, ringMat, sT, eT)
                }
            }
        }

        queue += UploadTask("mesh_qilin_refl") {
            val rmMat = makeVertexColorMat(MaterialCullingMode.FRONT, blending = BlendingMode.TRANSPARENT, depthWrite = false)
            reflMonoMat = rmMat
            reflMonoEntity = addModelEntity(
                "QilinReflMono",
                trackMesh(toMeshResource(qilin.reflectionMono, "iw10_refl_m", includeColors = true)),
                rmMat,
                order = 27,
                pos = qilinPos,
                yawDeg = qilinYawDeg,
            )
            val rcMat = makeVertexColorMat(MaterialCullingMode.FRONT, blending = BlendingMode.TRANSPARENT, depthWrite = false)
            reflColorMat = rcMat
            reflColorEntity = addModelEntity(
                "QilinReflColor",
                trackMesh(toMeshResource(qilin.reflectionColor, "iw10_refl_c", includeColors = true)),
                rcMat,
                order = 28,
                pos = qilinPos,
                yawDeg = qilinYawDeg,
            )
        }

        // 5. Qilin body, details, and ink contours (each in its own small task)
        queue += UploadTask("mesh_qilin_body") {
            bloomPairs += addPaintedPair(
                "QilinBody", qilin.bodyMono, qilin.bodyColor, qilinBodyColorTex, qilinBodyMonoTex,
                repeatUV, MaterialCullingMode.BACK, order = 30, startT = 0.00f, endT = 0.24f,
                pos = qilinPos, yawDeg = qilinYawDeg, fadeOffset = if (enableBloomOverlays) 0.0025f else 0f,
            )
        }
        queue += UploadTask("mesh_qilin_det") {
            bloomPairs += addPaintedPair(
                "QilinDetail", qilin.detailsMono, qilin.detailsColor, detailAtlasColorTex, detailAtlasMonoTex,
                clampUV, MaterialCullingMode.NONE, order = 33, startT = 0.04f, endT = 0.28f,
                pos = qilinPos, yawDeg = qilinYawDeg, fadeOffset = if (enableBloomOverlays) 0.0025f else 0f,
            )
        }
        queue += UploadTask("mesh_qilin_con") {
            bloomPairs += addContourPair(
                "QilinContour", qilin.contourMono, qilin.contourColor,
                order = 36, startT = 0.00f, endT = 0.24f, pos = qilinPos, yawDeg = qilinYawDeg,
            )
        }

        // Rocks & contours (one pair per task to keep main-thread blocks small)
        queue += UploadTask("mesh_rocks_body") {
            bloomPairs += addPaintedPair(
                "Rocks", world.rocksMono, world.rocksColor, mineralGrainTex, mineralGrainTex,
                repeatUV, MaterialCullingMode.BACK, order = 38, startT = 0.24f, endT = 0.50f,
                fadeOffset = if (enableBloomOverlays) 0.004f else 0f,
            )
        }
        queue += UploadTask("mesh_rocks_con") {
            bloomPairs += addContourPair("RocksContour", world.rocksContourMono, world.rocksContourColor, order = 41, startT = 0.24f, endT = 0.50f)
        }

        // Pines & reeds (one pair per task)
        queue += UploadTask("mesh_pines_body") {
            bloomPairs += addPaintedPair(
                "PineTrunks", world.pineTrunksMono, world.pineTrunksColor, mineralGrainTex, mineralGrainTex,
                repeatUV, MaterialCullingMode.BACK, order = 43, startT = 0.28f, endT = 0.54f,
                fadeOffset = if (enableBloomOverlays) 0.003f else 0f,
            )
        }
        queue += UploadTask("mesh_pines_con") {
            bloomPairs += addContourPair("PineTrunksContour", world.pineTrunksContourMono, world.pineTrunksContourColor, order = 46, startT = 0.28f, endT = 0.54f)
        }
        queue += UploadTask("mesh_reeds") {
            bloomPairs += addPaintedPair(
                "Reeds", world.reedsMono, world.reedsColor, mineralGrainTex, mineralGrainTex,
                repeatUV, MaterialCullingMode.BACK, order = 48, startT = 0.22f, endT = 0.44f,
                fadeOffset = if (enableBloomOverlays) 0.002f else 0f,
            )
        }

        // Near mountain & contour (one pair per task)
        queue += UploadTask("mesh_near_mtn_body") {
            bloomPairs += addPaintedPair(
                "NearMountain", world.nearMountainMono, world.nearMountainColor, mineralGrainTex, mineralGrainTex,
                repeatUV, MaterialCullingMode.NONE, order = 51, startT = 0.34f, endT = 0.62f,
                fadeOffset = if (enableBloomOverlays) 0.015f else 0f,
            )
        }
        queue += UploadTask("mesh_near_mtn_con") {
            bloomPairs += addContourPair("NearMountainContour", world.nearMountainContourMono, world.nearMountainContourColor, order = 54, startT = 0.34f, endT = 0.62f)
        }

        // 6. Pine needle fans, mist wisps, finalize budgets & initial bloom state
        queue += UploadTask("mesh_foliage_finalize") {
            val needlesMesh = trackMesh(toMeshResource(world.pineNeedles, "iw10_pine_needles", includeColors = false))
            val needlesMono = addModelEntity("PineNeedlesMono", needlesMesh, makeTexMat(pineNeedleMonoTex, clampUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false), order = 60)
            val needlesColor = addModelEntity("PineNeedlesColor", needlesMesh, makeTexMat(pineNeedleColorTex, clampUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false), order = 61)
            bloomPairs += BloomPair(needlesMono, needlesColor, null, null, startT = 0.30f, endT = 0.56f)

            val mistMesh = trackMesh(toMeshResource(world.mistWisps, "iw10_mist_wisps", includeColors = false))
            mistEntity = addModelEntity("MistWisps", mistMesh, makeTexMat(mistWispTex, clampUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0.52f), order = 64)

            sculptureTris = qilin.totalTris
            steadyWorldTris = world.steadyWorldTris + qilin.reflectionTris
            totalSteadyTris = sculptureTris + steadyWorldTris
            peakBloomTris = if (enableBloomOverlays) totalSteadyTris * 2 + world.waterBloomOverlayTris else totalSteadyTris
            steadyDrawCalls = bloomPairs.size + 4 // far water + near water + reflection + mist
            bloomPeakDrawCalls = if (enableBloomOverlays) bloomPairs.size * 2 + 4 + waterOverlays.size else steadyDrawCalls

            initialized = true
            lastAppliedProgress = -1f
            applyBloomProgress(initialProgress)
            Log.i(
                TAG,
                "scene_initialized sculpture_tris=$sculptureTris (body=${qilin.bodyTris},details=${qilin.detailTris},contour=${qilin.contourTris},refl=${qilin.reflectionTris}) " +
                    "world_tris=$steadyWorldTris total_steady_tris=$totalSteadyTris bloom_peak_tris=$peakBloomTris " +
                    "steady_draw_calls=$steadyDrawCalls bloom_peak_draw_calls=$bloomPeakDrawCalls",
            )
        }
        return queue
    }

    /** Reveals the fully uploaded scene and sets camera orbit / close-up transform. */
    fun reveal(orbitDeg: Float, closeUp: Boolean) {
        if (closeUp) {
            // Pull Qilin flank/shoulder/neck directly to ~2.55 m in front of viewer at eye height
            rootEntity.components[TransformComponent::class.java]?.apply {
                setPosition(Vector3(0.18f, -0.18f, 4.42f))
                setEulerAngles(EulerAngles(0f, 0f, 0f))
                setScaleVector(Vector3.ONE)
            }
            return
        }
        setOrbitAroundQilinDegrees(orbitDeg)
        rootEntity.components[TransformComponent::class.java]?.setScaleVector(Vector3.ONE)
    }

    /**
     * Drives the outward colour bloom (`0f` = 100% pure ink on warm paper white, `1f` = full colour).
     */
    fun applyBloomProgress(progress: Float) {
        if (!initialized) return
        val p = progress.coerceIn(0f, 1f)
        if (kotlin.math.abs(p - lastAppliedProgress) < 0.002f && lastAppliedProgress >= 0f) return
        lastAppliedProgress = p

        for (pair in bloomPairs) {
            val k = InkPaintMath.smoothstep(pair.startT, pair.endT, p)
            when {
                k <= 0.005f -> {
                    setEntityVisible(pair.mono, true, 1f)
                    setEntityVisible(pair.color, false, 0f)
                    setEntityVisible(pair.fadeOverlay, false, 0f)
                }
                k >= 0.995f -> {
                    setEntityVisible(pair.mono, false, 0f)
                    setEntityVisible(pair.color, true, 1f)
                    setEntityVisible(pair.fadeOverlay, false, 0f)
                }
                pair.fadeOverlay != null && pair.fadeMat != null -> {
                    setEntityVisible(pair.mono, true, 1f)
                    setEntityVisible(pair.color, false, 0f)
                    pair.fadeMat.setOpacity(k)
                    setEntityVisible(pair.fadeOverlay, true, k)
                }
                else -> {
                    setEntityVisible(pair.mono, true, 1f - k * 0.85f)
                    setEntityVisible(pair.color, true, k)
                }
            }
        }

        // Near sharp ripples bloom first (0.10 -> 0.36), followed by outer water rings
        val nearK = InkPaintMath.smoothstep(0.10f, 0.36f, p)
        if (nearK <= 0.005f) {
            waterNearMonoMat?.setOpacity(1f)
            setEntityVisible(waterNearMonoEntity, true, 1f)
            setEntityVisible(waterNearColorEntity, false, 0f)
        } else if (nearK >= 0.995f) {
            setEntityVisible(waterNearMonoEntity, false, 0f)
            waterNearColorMat?.setOpacity(1f)
            setEntityVisible(waterNearColorEntity, true, 1f)
        } else {
            waterNearMonoMat?.setOpacity(1f - nearK)
            setEntityVisible(waterNearMonoEntity, true, 1f - nearK)
            waterNearColorMat?.setOpacity(nearK)
            setEntityVisible(waterNearColorEntity, true, nearK)
        }

        // Qilin reflection blooms with Qilin (0.00 -> 0.28)
        val reflK = InkPaintMath.smoothstep(0.00f, 0.28f, p)
        if (reflK <= 0.005f) {
            reflMonoMat?.setOpacity(1f)
            setEntityVisible(reflMonoEntity, true, 1f)
            setEntityVisible(reflColorEntity, false, 0f)
        } else if (reflK >= 0.995f) {
            setEntityVisible(reflMonoEntity, false, 0f)
            reflColorMat?.setOpacity(1f)
            setEntityVisible(reflColorEntity, true, 1f)
        } else {
            reflMonoMat?.setOpacity(1f - reflK)
            setEntityVisible(reflMonoEntity, true, 1f - reflK)
            reflColorMat?.setOpacity(reflK)
            setEntityVisible(reflColorEntity, true, reflK)
        }

        // Far lake crossfades via outer concentric rings during bloom
        when {
            p <= 0.05f -> {
                setEntityVisible(waterMonoEntity, true, 1f)
                setEntityVisible(waterColorEntity, false, 0f)
                waterOverlays.forEach { setEntityVisible(it.entity, false, 0f) }
            }
            p >= 0.72f -> {
                setEntityVisible(waterMonoEntity, false, 0f)
                waterColorMat?.setOpacity(1f)
                setEntityVisible(waterColorEntity, true, 1f)
                waterOverlays.forEach { setEntityVisible(it.entity, false, 0f) }
            }
            else -> {
                setEntityVisible(waterMonoEntity, true, 1f)
                setEntityVisible(waterColorEntity, false, 0f)
                for (ring in waterOverlays) {
                    val rk = InkPaintMath.smoothstep(ring.startT, ring.endT, p)
                    ring.mat.setOpacity(rk)
                    setEntityVisible(ring.entity, rk > 0.01f, rk)
                }
            }
        }
        setEntityVisible(mistEntity, true, 0.48f + 0.16f * p)
    }

    /** Orbits the entire scene around the Qilin at (0, 0, -7) so emulator views stay inside guardian bounds. */
    fun setOrbitAroundQilinDegrees(deg: Float) {
        if (deg == 0f) {
            rootEntity.components[TransformComponent::class.java]?.apply {
                setPosition(Vector3.ZERO)
                setEulerAngles(EulerAngles(0f, 0f, 0f))
            }
            return
        }
        val rad = deg * (PI.toFloat() / 180f)
        val c = kotlin.math.cos(rad)
        val s = kotlin.math.sin(rad)
        val qz = QilinSculptureBuilder.WORLD_POS.z
        val tx = -qz * s
        val tz = qz * (1f - c)
        rootEntity.components[TransformComponent::class.java]?.apply {
            setPosition(Vector3(tx, 0f, tz))
            setEulerAngles(EulerAngles(0f, deg, 0f))
        }
    }

    fun release() {
        ownedMaterials.forEach { it.close() }
        ownedMaterials.clear()
        ownedMeshes.forEach { it.close() }
        ownedMeshes.clear()
        ownedTextures.forEach { it.close() }
        ownedTextures.clear()
        bloomPairs.clear()
        waterOverlays.clear()
        rootEntity.destroy(true)
        initialized = false
    }

    private fun addPaintedPair(
        baseName: String,
        mono: PaintedMesh,
        color: PaintedMesh,
        tex: TextureResource,
        monoTex: TextureResource,
        sampler: MaterialTextureSampler,
        culling: MaterialCullingMode,
        order: Int,
        startT: Float,
        endT: Float,
        pos: Vector3 = Vector3.ZERO,
        yawDeg: Float = 0f,
        fadeOffset: Float = 0f,
    ): BloomPair {
        val mEnt = addModelEntity(
            name = "${baseName}Mono",
            mesh = trackMesh(toMeshResource(mono, "iw10_${baseName.lowercase()}_m", includeColors = true)),
            mat = makeTexMat(monoTex, sampler, BlendingMode.OPAQUE, culling),
            order = order,
            pos = pos,
            yawDeg = yawDeg,
        )
        val cEnt = addModelEntity(
            name = "${baseName}Color",
            mesh = trackMesh(toMeshResource(color, "iw10_${baseName.lowercase()}_c", includeColors = true)),
            mat = makeTexMat(tex, sampler, BlendingMode.OPAQUE, culling),
            order = order + 1,
            pos = pos,
            yawDeg = yawDeg,
        )
        var fadeEnt: Entity? = null
        var fadeMat: UnlitMaterial? = null
        if (fadeOffset > 0f) {
            val fMesh = trackMesh(toMeshResource(LookGateMeshUtils.buildOffsetShell(color, fadeOffset), "iw10_${baseName.lowercase()}_f", includeColors = true))
            val fMat = makeTexMat(tex, sampler, BlendingMode.TRANSPARENT, culling, depthWrite = false, opacity = 0f)
            fadeEnt = addModelEntity(
                name = "${baseName}Fade",
                mesh = fMesh,
                mat = fMat,
                order = order + 2,
                pos = pos,
                yawDeg = yawDeg,
            )
            fadeMat = fMat
        }
        return BloomPair(mEnt, cEnt, fadeEnt, fadeMat, startT, endT)
    }

    private fun addContourPair(
        baseName: String,
        mono: PaintedMesh,
        color: PaintedMesh,
        order: Int,
        startT: Float,
        endT: Float,
        pos: Vector3 = Vector3.ZERO,
        yawDeg: Float = 0f,
    ): BloomPair {
        val mEnt = addModelEntity(
            name = "${baseName}Mono",
            mesh = trackMesh(toMeshResource(mono, "iw10_${baseName.lowercase()}_m", includeColors = true)),
            mat = makeVertexColorMat(MaterialCullingMode.BACK),
            order = order,
            pos = pos,
            yawDeg = yawDeg,
        )
        val cEnt = addModelEntity(
            name = "${baseName}Color",
            mesh = trackMesh(toMeshResource(color, "iw10_${baseName.lowercase()}_c", includeColors = true)),
            mat = makeVertexColorMat(MaterialCullingMode.BACK),
            order = order + 1,
            pos = pos,
            yawDeg = yawDeg,
        )
        return BloomPair(mEnt, cEnt, null, null, startT, endT)
    }

    private fun addModelEntity(
        name: String,
        mesh: MeshResource,
        mat: UnlitMaterial,
        order: Int,
        pos: Vector3 = Vector3.ZERO,
        yawDeg: Float = 0f,
    ): Entity {
        val ent = ModelEntity(mesh, mat).apply {
            setName(name)
            components[OpacityControllerComponent::class.java] = OpacityControllerComponent(1f)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, order)
            components[TransformComponent::class.java]?.apply {
                setPosition(pos)
                if (yawDeg != 0f) setEulerAngles(EulerAngles(0f, yawDeg, 0f))
            }
        }
        rootEntity.addChild(ent)
        return ent
    }

    private fun setEntityVisible(entity: Entity?, visible: Boolean, opacity: Float) {
        if (entity == null) return
        entity.components[ModelComponent::class.java]?.isVisible = visible
        entity.components[OpacityControllerComponent::class.java]?.opacity = opacity
    }

    private fun makeTexMat(
        tex: TextureResource,
        sampler: MaterialTextureSampler,
        blending: BlendingMode,
        culling: MaterialCullingMode,
        depthWrite: Boolean = true,
        opacity: Float = 1f,
    ): UnlitMaterial = trackMat(
        UnlitMaterial.create(blending).apply {
            setBaseColor(Color4(1f, 1f, 1f, 1f))
            setBaseColorTextureParameter(MaterialTextureParameter(tex, sampler))
            setCullingMode(culling)
            setDepthWrite(depthWrite)
            setDepthTest(true)
            setOpacity(opacity)
            setApplyToneMapping(false)
        }
    )

    private fun makeVertexColorMat(
        culling: MaterialCullingMode,
        blending: BlendingMode = BlendingMode.OPAQUE,
        depthWrite: Boolean = true,
    ): UnlitMaterial = trackMat(
        UnlitMaterial.create(blending).apply {
            setBaseColor(Color4(1f, 1f, 1f, 1f))
            setCullingMode(culling)
            setDepthWrite(depthWrite)
            setDepthTest(true)
            setApplyToneMapping(false)
        }
    )

    private fun trackMesh(m: MeshResource): MeshResource = m.also { ownedMeshes.add(it) }
    private fun trackMat(m: UnlitMaterial): UnlitMaterial = m.also { ownedMaterials.add(it) }

    private fun toMeshResource(mesh: PaintedMesh, name: String, includeColors: Boolean): MeshResource {
        val vc = mesh.vertexCount
        val positions = ArrayList<Vector3>(vc)
        val normals = ArrayList<Vector3>(vc)
        val uvs = ArrayList<Vector2>(vc)
        val colors = if (includeColors && mesh.colors != null) ArrayList<Color4>(vc) else null

        for (i in 0 until vc) {
            positions.add(Vector3(mesh.positions[i * 3], mesh.positions[i * 3 + 1], mesh.positions[i * 3 + 2]))
            normals.add(Vector3(mesh.normals[i * 3], mesh.normals[i * 3 + 1], mesh.normals[i * 3 + 2]))
            uvs.add(Vector2(mesh.uvs[i * 2], mesh.uvs[i * 2 + 1]))
            if (colors != null && mesh.colors != null) {
                colors.add(
                    Color4(
                        mesh.colors[i * 4],
                        mesh.colors[i * 4 + 1],
                        mesh.colors[i * 4 + 2],
                        mesh.colors[i * 4 + 3],
                    )
                )
            }
        }
        val indices = ArrayList<Int>(mesh.indices.size)
        for (idx in mesh.indices) indices.add(idx)

        val (bMin, bMax) = mesh.computeBounds()
        val cx = (bMin.x + bMax.x) * 0.5f
        val cy = (bMin.y + bMax.y) * 0.5f
        val cz = (bMin.z + bMax.z) * 0.5f
        val hx = ((bMax.x - bMin.x) * 0.5f).coerceAtLeast(0.05f)
        val hy = ((bMax.y - bMin.y) * 0.5f).coerceAtLeast(0.05f)
        val hz = ((bMax.z - bMin.z) * 0.5f).coerceAtLeast(0.05f)

        val model = MeshModel(
            positions = positions,
            triangleIndices = indices,
            normals = normals,
            uv0 = uvs,
            colors = colors,
        )
        return MeshResource.createWithMeshModel(
            model = model,
            bounds = BoundingBox(Vector3(cx, cy, cz), Vector3(hx, hy, hz)),
            name = name,
        )
    }
}
