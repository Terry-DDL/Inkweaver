package dev.inkweaver.app.paint

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.SamplerMagFilter
import com.pico.spatial.core.ecs.resource.SamplerMinFilter
import com.pico.spatial.core.ecs.resource.SamplerWrapMode
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.content.InkStroke
import dev.inkweaver.app.content.StrokeToFormAdapter
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.FormLimits
import dev.inkweaver.app.form.SkinPattern
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val TAG = "InkweaverWorld"

/** Background-prepared world geometry & textures (no SDK GPU objects yet). */
internal class PreparedWorldAssets(
    val bitmaps: PreparedBlueGreenBitmaps,
    val skyModel: PreparedMeshData,
    val ridgeModels: List<PreparedMeshData>,
    val waterModel: PreparedMeshData,
    val waterNearModel: PreparedMeshData,
    val waterRingModels: List<PreparedMeshData>,
    val rocksColorModel: PreparedMeshData,
    val rocksInkModel: PreparedMeshData,
    val rocksConColorModel: PreparedMeshData,
    val rocksConInkModel: PreparedMeshData,
    val pineTrunksColorModel: PreparedMeshData,
    val pineTrunksInkModel: PreparedMeshData,
    val pineTrunksConColorModel: PreparedMeshData,
    val pineTrunksConInkModel: PreparedMeshData,
    val pineNeedlesModel: PreparedMeshData,
    val reedsColorModel: PreparedMeshData,
    val reedsInkModel: PreparedMeshData,
    val nearMtnColorModel: PreparedMeshData,
    val nearMtnInkModel: PreparedMeshData,
    val nearMtnConColorModel: PreparedMeshData,
    val nearMtnConInkModel: PreparedMeshData,
    val mistModel: PreparedMeshData,
    val steadyWorldTris: Int,
    val waterRingOverlayTris: Int,
)

/** Background-prepared sculpture ready to upload via 1-mesh-per-task queue. */
class PreparedSculptureAssets(
    val models: List<PreparedBatchModels>,
    val skinColorBitmap: Bitmap?,
    val skinInkBitmap: Bitmap?,
    val totalTris: Int,
    val buildMs: Long,
)

/**
 * Owns the pre-warmed blue-green landscape world and dynamically swapped sculpture group.
 *
 * - Keeps world textures and meshes alive across Enter/Return cycles so subsequent entries
 *   only rebuild and swap the sculpture group (zero leak, fast enter-to-solid).
 * - Spreads the 3.0 s bloom evenly outward: sculpture -> 5 contiguous water rings -> near
 *   items (rocks, reeds, pines) -> near mountain -> 3 ridges -> silk sky & cinnabar sun.
 */
class WorldSceneController {
    val rootEntity = Entity().apply {
        setName("InkweaverWorldRoot")
        // Hidden until first world mount finishes so zero empty scene or flash is shown.
        PaintedBatchRenderer.setTransform(this, scale = Vector3(0.0001f))
    }

    private val drawOrderGroup = DrawOrderGroup.create()
    private val worldMeshes = ArrayList<MeshResource>()
    private val worldTextures = ArrayList<TextureResource>()
    private val worldMaterials = ArrayList<UnlitMaterial>()

    private var sculptureGroup: BatchGroup? = null
    private var sculptureSkinColorTex: TextureResource? = null
    private var sculptureSkinInkTex: TextureResource? = null

    private var repeatUV: MaterialTextureSampler? = null
    private var repeatUClampV: MaterialTextureSampler? = null
    private var clampUV: MaterialTextureSampler? = null
    private var grainTex: TextureResource? = null
    private var pineNeedleColorTex: TextureResource? = null
    private var pineNeedleInkTex: TextureResource? = null
    private var mistTex: TextureResource? = null

    private data class WorldPair(
        val ink: Entity,
        val color: Entity,
        val colorMat: UnlitMaterial,
        val startT: Float,
        val endT: Float,
    )

    private data class WaterRing(val entity: Entity, val mat: UnlitMaterial, val startT: Float, val endT: Float)

    private val worldPairs = ArrayList<WorldPair>()
    private val waterRings = ArrayList<WaterRing>()
    private var waterInkEnt: Entity? = null
    private var waterColorEnt: Entity? = null
    private var waterColorMat: UnlitMaterial? = null
    private var waterNearInkEnt: Entity? = null
    private var waterNearColorEnt: Entity? = null
    private var waterNearInkMat: UnlitMaterial? = null
    private var waterNearColorMat: UnlitMaterial? = null
    private var mistEnt: Entity? = null

    var isWorldReady: Boolean = false
        private set
    var steadyWorldTris: Int = 0
        private set
    var waterRingOverlayTris: Int = 0
        private set
    var currentSculptureTris: Int = 0
        private set

    private var lastBloomProgress = -1f
    private var worldVisible = false

    val totalSteadyTris: Int get() = steadyWorldTris + currentSculptureTris
    // Only the active layer crossfades ink+colour simultaneously during bloom (plus 5 water rings).
    val totalPeakBloomTris: Int get() = totalSteadyTris + maxOf(currentSculptureTris, 20_000) + waterRingOverlayTris

    /** Prepares all world bitmaps and boxed [MeshModel]s completely off the main thread. */
    internal suspend fun prepareWorldAssets(context: Context): PreparedWorldAssets = withContext(Dispatchers.Default) {
        val bitmaps = BlueGreenTextureSet.prepareBitmaps(context)
        val world = BlueGreenWorldBuilder.build()
        PreparedWorldAssets(
            bitmaps = bitmaps,
            skyModel = PaintedBatchRenderer.prepareSingleMeshModel(world.skyDome, includeColors = false),
            ridgeModels = world.ridgeRings.map { PaintedBatchRenderer.prepareSingleMeshModel(it, includeColors = false) },
            waterModel = PaintedBatchRenderer.prepareSingleMeshModel(world.waterDisc, includeColors = false),
            waterNearModel = PaintedBatchRenderer.prepareSingleMeshModel(world.waterNearDisc, includeColors = false),
            waterRingModels = world.waterBloomRings.map { PaintedBatchRenderer.prepareSingleMeshModel(it, includeColors = false) },
            rocksColorModel = PaintedBatchRenderer.prepareSingleMeshModel(world.rocksColor, includeColors = true),
            rocksInkModel = PaintedBatchRenderer.prepareSingleMeshModel(world.rocksMono, includeColors = true),
            rocksConColorModel = PaintedBatchRenderer.prepareSingleMeshModel(world.rocksContourColor, includeColors = true),
            rocksConInkModel = PaintedBatchRenderer.prepareSingleMeshModel(world.rocksContourMono, includeColors = true),
            pineTrunksColorModel = PaintedBatchRenderer.prepareSingleMeshModel(world.pineTrunksColor, includeColors = true),
            pineTrunksInkModel = PaintedBatchRenderer.prepareSingleMeshModel(world.pineTrunksMono, includeColors = true),
            pineTrunksConColorModel = PaintedBatchRenderer.prepareSingleMeshModel(world.pineTrunksContourColor, includeColors = true),
            pineTrunksConInkModel = PaintedBatchRenderer.prepareSingleMeshModel(world.pineTrunksContourMono, includeColors = true),
            pineNeedlesModel = PaintedBatchRenderer.prepareSingleMeshModel(world.pineNeedles, includeColors = false),
            reedsColorModel = PaintedBatchRenderer.prepareSingleMeshModel(world.reedsColor, includeColors = true),
            reedsInkModel = PaintedBatchRenderer.prepareSingleMeshModel(world.reedsMono, includeColors = true),
            nearMtnColorModel = PaintedBatchRenderer.prepareSingleMeshModel(world.nearMountainColor, includeColors = true),
            nearMtnInkModel = PaintedBatchRenderer.prepareSingleMeshModel(world.nearMountainMono, includeColors = true),
            nearMtnConColorModel = PaintedBatchRenderer.prepareSingleMeshModel(world.nearMountainContourColor, includeColors = true),
            nearMtnConInkModel = PaintedBatchRenderer.prepareSingleMeshModel(world.nearMountainContourMono, includeColors = true),
            mistModel = PaintedBatchRenderer.prepareSingleMeshModel(world.mistWisps, includeColors = false),
            steadyWorldTris = world.steadyWorldTris,
            waterRingOverlayTris = world.waterBloomOverlayTris,
        )
    }

    /** Builds the 1-upload-per-task queue for the static world assets. */
    internal fun buildWorldUploadQueue(assets: PreparedWorldAssets): ArrayDeque<UploadTask> {
        val queue = ArrayDeque<UploadTask>(48)
        val bmp = assets.bitmaps
        repeatUV = MaterialTextureSampler().apply {
            sWrapMode = SamplerWrapMode.REPEAT
            tWrapMode = SamplerWrapMode.REPEAT
            minFilter = SamplerMinFilter.LINEAR_MIPMAP_LINEAR
            magFilter = SamplerMagFilter.LINEAR
        }
        repeatUClampV = MaterialTextureSampler().apply {
            sWrapMode = SamplerWrapMode.REPEAT
            tWrapMode = SamplerWrapMode.CLAMP_TO_EDGE
            minFilter = SamplerMinFilter.LINEAR_MIPMAP_LINEAR
            magFilter = SamplerMagFilter.LINEAR
        }
        clampUV = MaterialTextureSampler().apply {
            sWrapMode = SamplerWrapMode.CLAMP_TO_EDGE
            tWrapMode = SamplerWrapMode.CLAMP_TO_EDGE
            minFilter = SamplerMinFilter.LINEAR_MIPMAP_LINEAR
            magFilter = SamplerMagFilter.LINEAR
        }
        val rUV = repeatUV!!
        val ruCv = repeatUClampV!!
        val cUV = clampUV!!

        lateinit var skyColTex: TextureResource
        lateinit var skyInkTex: TextureResource
        val ridgeColTex = arrayOfNulls<TextureResource>(3)
        val ridgeInkTex = arrayOfNulls<TextureResource>(3)
        lateinit var waterColTex: TextureResource
        lateinit var waterInkTex: TextureResource
        lateinit var waterNearColTex: TextureResource
        lateinit var waterNearInkTex: TextureResource

        queue += UploadTask("w_tex_sky_c") { skyColTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.skyColor, "iw11_sky_c")) }
        queue += UploadTask("w_tex_sky_m") { skyInkTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.skyMono, "iw11_sky_m")) }
        for (i in 0 until 3) {
            queue += UploadTask("w_tex_ridge_c_$i") { ridgeColTex[i] = trackTex(BlueGreenTextureSet.uploadSingle(bmp.ridgesColor[i], "iw11_ridge_c_$i")) }
            queue += UploadTask("w_tex_ridge_m_$i") { ridgeInkTex[i] = trackTex(BlueGreenTextureSet.uploadSingle(bmp.ridgesMono[i], "iw11_ridge_m_$i")) }
        }
        queue += UploadTask("w_tex_water_c") { waterColTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.waterColor, "iw11_water_c")) }
        queue += UploadTask("w_tex_water_m") { waterInkTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.waterMono, "iw11_water_m")) }
        queue += UploadTask("w_tex_wnear_c") { waterNearColTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.waterNearColor, "iw11_wnear_c")) }
        queue += UploadTask("w_tex_wnear_m") { waterNearInkTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.waterNearMono, "iw11_wnear_m")) }
        queue += UploadTask("w_tex_pine_c") { pineNeedleColorTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.pineNeedleColor, "iw11_pine_c")) }
        queue += UploadTask("w_tex_pine_m") { pineNeedleInkTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.pineNeedleMono, "iw11_pine_m")) }
        queue += UploadTask("w_tex_mist") { mistTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.mistWisp, "iw11_mist")) }
        queue += UploadTask("w_tex_grain") { grainTex = trackTex(BlueGreenTextureSet.uploadSingle(bmp.mineralGrain, "iw11_grain")) }

        // Recycle unused Qilin-only bitmaps prepared by the shared helper
        bmp.qilinBodyColor.recycle()
        bmp.qilinBodyMono.recycle()
        bmp.detailAtlasColor.recycle()
        bmp.detailAtlasMono.recycle()

        // Sky (blooms last: 0.80 -> 1.00)
        queue += UploadTask("w_mesh_sky") {
            val mesh = trackMesh(PaintedBatchRenderer.uploadMesh(assets.skyModel, "iw11_sky"))
            val ink = addWorldEnt("SkyInk", mesh, trackMat(PaintedBatchRenderer.makeMaterial(skyInkTex, ruCv, BlendingMode.OPAQUE, MaterialCullingMode.NONE, depthWrite = true)), order = 0)
            val colMat = trackMat(PaintedBatchRenderer.makeMaterial(skyColTex, ruCv, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f))
            val col = addWorldEnt("SkyCol", mesh, colMat, order = 1)
            setEntVis(col, false, 0f)
            worldPairs += WorldPair(ink, col, colMat, startT = 0.80f, endT = 1.00f)
        }

        // 3 geometry-profiled ridge ranges (0.58->0.76, 0.68->0.86, 0.76->0.94)
        val ridgeWindows = listOf(0.58f to 0.76f, 0.68f to 0.86f, 0.76f to 0.94f)
        val ridgeOrders = intArrayOf(16, 13, 10)
        for (i in 0 until 3) {
            queue += UploadTask("w_mesh_ridge_$i") {
                val mesh = trackMesh(PaintedBatchRenderer.uploadMesh(assets.ridgeModels[i], "iw11_ridge_$i"))
                val ink = addWorldEnt("RidgeInk_$i", mesh, trackMat(PaintedBatchRenderer.makeMaterial(ridgeInkTex[i]!!, ruCv, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false)), order = ridgeOrders[i])
                val colMat = trackMat(PaintedBatchRenderer.makeMaterial(ridgeColTex[i]!!, ruCv, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f))
                val col = addWorldEnt("RidgeCol_$i", mesh, colMat, order = ridgeOrders[i] + 1)
                setEntVis(col, false, 0f)
                worldPairs += WorldPair(ink, col, colMat, ridgeWindows[i].first, ridgeWindows[i].second)
            }
        }

        // Far lake & near sharp ripple disc
        queue += UploadTask("w_mesh_water") {
            val wMesh = trackMesh(PaintedBatchRenderer.uploadMesh(assets.waterModel, "iw11_water"))
            waterInkEnt = addWorldEnt("WaterInk", wMesh, trackMat(PaintedBatchRenderer.makeMaterial(waterInkTex, cUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false)), order = 20)
            val wcMat = trackMat(PaintedBatchRenderer.makeMaterial(waterColTex, cUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f))
            waterColorMat = wcMat
            waterColorEnt = addWorldEnt("WaterCol", wMesh, wcMat, order = 21).also { setEntVis(it, false, 0f) }
        }
        queue += UploadTask("w_mesh_wnear") {
            val nMesh = trackMesh(PaintedBatchRenderer.uploadMesh(assets.waterNearModel, "iw11_wnear"))
            val wnm = trackMat(PaintedBatchRenderer.makeMaterial(waterNearInkTex, cUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 1f))
            waterNearInkMat = wnm
            waterNearInkEnt = addWorldEnt("WaterNearInk", nMesh, wnm, order = 28)
            val wnc = trackMat(PaintedBatchRenderer.makeMaterial(waterNearColTex, cUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f))
            waterNearColorMat = wnc
            waterNearColorEnt = addWorldEnt("WaterNearCol", nMesh, wnc, order = 29).also { setEntVis(it, false, 0f) }
        }

        // 5 contiguous outward-expanding water bloom rings (0.10 -> 0.80)
        val ringWindows = listOf(0.10f to 0.30f, 0.20f to 0.44f, 0.32f to 0.56f, 0.44f to 0.68f, 0.56f to 0.80f)
        for (i in assets.waterRingModels.indices) {
            queue += UploadTask("w_mesh_wring_$i") {
                val rMesh = trackMesh(PaintedBatchRenderer.uploadMesh(assets.waterRingModels[i], "iw11_wring_$i"))
                val rMat = trackMat(PaintedBatchRenderer.makeMaterial(waterColTex, cUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f))
                val rEnt = addWorldEnt("WaterRing_$i", rMesh, rMat, order = 22 + i).also { setEntVis(it, false, 0f) }
                waterRings += WaterRing(rEnt, rMat, ringWindows[i].first, ringWindows[i].second)
            }
        }

        // Rocks, pine trunks, reeds, near mountain (1 mesh per task!)
        enqueueWorldPair(queue, "w_rocks", assets.rocksInkModel, assets.rocksColorModel, rUV, MaterialCullingMode.BACK, order = 38, startT = 0.36f, endT = 0.58f)
        enqueueWorldPair(queue, "w_rocks_con", assets.rocksConInkModel, assets.rocksConColorModel, null, MaterialCullingMode.BACK, order = 40, startT = 0.36f, endT = 0.58f)
        enqueueWorldPair(queue, "w_pines", assets.pineTrunksInkModel, assets.pineTrunksColorModel, rUV, MaterialCullingMode.BACK, order = 42, startT = 0.40f, endT = 0.62f)
        enqueueWorldPair(queue, "w_pines_con", assets.pineTrunksConInkModel, assets.pineTrunksConColorModel, null, MaterialCullingMode.BACK, order = 44, startT = 0.40f, endT = 0.62f)
        enqueueWorldPair(queue, "w_reeds", assets.reedsInkModel, assets.reedsColorModel, rUV, MaterialCullingMode.BACK, order = 46, startT = 0.34f, endT = 0.56f)
        enqueueWorldPair(queue, "w_near_mtn", assets.nearMtnInkModel, assets.nearMtnColorModel, rUV, MaterialCullingMode.NONE, order = 50, startT = 0.50f, endT = 0.72f)
        enqueueWorldPair(queue, "w_near_mtn_con", assets.nearMtnConInkModel, assets.nearMtnConColorModel, null, MaterialCullingMode.BACK, order = 52, startT = 0.50f, endT = 0.72f)

        // Pine needle fans & horizon mist
        queue += UploadTask("w_mesh_needles") {
            val mesh = trackMesh(PaintedBatchRenderer.uploadMesh(assets.pineNeedlesModel, "iw11_needles"))
            val ink = addWorldEnt("NeedlesInk", mesh, trackMat(PaintedBatchRenderer.makeMaterial(pineNeedleInkTex, cUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false)), order = 56)
            val colMat = trackMat(PaintedBatchRenderer.makeMaterial(pineNeedleColorTex, cUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0f))
            val col = addWorldEnt("NeedlesCol", mesh, colMat, order = 57).also { setEntVis(it, false, 0f) }
            worldPairs += WorldPair(ink, col, colMat, startT = 0.42f, endT = 0.64f)
        }
        queue += UploadTask("w_mesh_mist") {
            val mesh = trackMesh(PaintedBatchRenderer.uploadMesh(assets.mistModel, "iw11_mist"))
            mistEnt = addWorldEnt("Mist", mesh, trackMat(PaintedBatchRenderer.makeMaterial(mistTex, cUV, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false, opacity = 0.48f)), order = 60)
            steadyWorldTris = assets.steadyWorldTris
            waterRingOverlayTris = assets.waterRingOverlayTris
            isWorldReady = true
            lastBloomProgress = -1f
            applyBloomProgress(0f)
            Log.i(TAG, "world_ready steady_world_tris=$steadyWorldTris water_ring_overlay_tris=$waterRingOverlayTris")
        }
        return queue
    }

    /** Inflates user paper strokes off the main thread and prepares `PaintedBatch` models. */
    suspend fun prepareInflatedDrawing(
        strokes: List<InkStroke>,
        limits: FormLimits = FormLimits(inflatedTriangles = 12_000),
    ): PreparedSculptureAssets? = withContext(Dispatchers.Default) {
        val t0 = SystemClock.elapsedRealtime()
        val formStrokes = StrokeToFormAdapter.toFormStrokes(strokes)
        if (formStrokes.isEmpty()) return@withContext null
        val drawing = FormEngine.inflate(formStrokes, limits, CancelCheck.NEVER) ?: return@withContext null
        val batches = FormPainter.paintInflated(drawing)
        val models = batches.mapIndexed { idx, batch ->
            PaintedBatchRenderer.prepareModels(batch, baseOrder = 32 + idx * 2)
        }
        val tris = batches.sumOf { it.triangles }
        val dt = SystemClock.elapsedRealtime() - t0
        PreparedSculptureAssets(models, null, null, tris, dt)
    }

    /** Builds a bundled [FormDesign] via `FormEngine.build` off the main thread. */
    suspend fun prepareDesign(
        design: FormDesign,
        seed: Long = 101L,
        limits: FormLimits = FormLimits(sculptureTriangles = 16_000, detailTriangles = 10_000),
    ): PreparedSculptureAssets = withContext(Dispatchers.Default) {
        val t0 = SystemClock.elapsedRealtime()
        val built = FormEngine.build(design, seed, limits, CancelCheck.NEVER)
        val batches = FormPainter.paintBuiltForm(design, built)
        val skinBmp = if (design.skin.pattern != SkinPattern.NONE) FormPainter.buildSkinBitmap(design.skin) else null
        val models = batches.mapIndexed { idx, batch ->
            PaintedBatchRenderer.prepareModels(batch, baseOrder = 32 + idx * 2)
        }
        val tris = batches.sumOf { it.triangles }
        val dt = SystemClock.elapsedRealtime() - t0
        PreparedSculptureAssets(models, skinBmp, null, tris, dt)
    }

    /** Releases the current sculpture group and enqueues 1-mesh-per-task uploads for the new one. */
    fun beginSwapSculpture(prepared: PreparedSculptureAssets): ArrayDeque<UploadTask> {
        releaseSculpture()
        val group = BatchGroup("Sculpture")
        val sculpturePos = Vector3(
            BlueGreenWorldBuilder.SCULPTURE_WORLD_POS.x,
            BlueGreenWorldBuilder.SCULPTURE_WORLD_POS.y,
            BlueGreenWorldBuilder.SCULPTURE_WORLD_POS.z,
        )
        PaintedBatchRenderer.setTransform(
            group.rootEntity,
            pos = sculpturePos,
            scale = Vector3(1f, 1f, 0.04f),
        )
        rootEntity.addChild(group.rootEntity)
        sculptureGroup = group
        currentSculptureTris = prepared.totalTris

        val queue = ArrayDeque<UploadTask>(prepared.models.size * 3 + 3)
        if (prepared.skinColorBitmap != null) {
            queue += UploadTask("sculp_skin_c") {
                sculptureSkinColorTex = BlueGreenTextureSet.uploadSingle(prepared.skinColorBitmap, "iw11_sculp_skin")
            }
        }
        for ((idx, pm) in prepared.models.withIndex()) {
            PaintedBatchRenderer.enqueueBatch(
                queue = queue,
                group = group,
                drawOrderGroup = drawOrderGroup,
                prepared = pm,
                label = "sculp_$idx",
                resolveTexture = { pt ->
                    when (pt) {
                        PaintTexture.GRAIN -> grainTex
                        PaintTexture.SKIN -> sculptureSkinColorTex ?: grainTex
                        PaintTexture.NEEDLES -> pineNeedleColorTex
                        PaintTexture.WILLOW -> pineNeedleColorTex
                        PaintTexture.MIST -> mistTex
                        PaintTexture.SOLID -> null
                    }
                },
                resolveSampler = { pt ->
                    when (pt) {
                        PaintTexture.GRAIN, PaintTexture.SKIN -> repeatUV!!
                        else -> clampUV!!
                    }
                },
            )
        }
        queue += UploadTask("sculp_finalize") {
            applyBloomProgress(lastBloomProgress.coerceAtLeast(0f))
        }
        return queue
    }

    fun releaseSculpture() {
        sculptureGroup?.let {
            rootEntity.removeChild(it.rootEntity)
            it.release()
        }
        sculptureGroup = null
        sculptureSkinColorTex?.close(); sculptureSkinColorTex = null
        sculptureSkinInkTex?.close(); sculptureSkinInkTex = null
        currentSculptureTris = 0
    }

    fun setWorldVisible(visible: Boolean, swellScaleZ: Float = 1f) {
        if (!isWorldReady) return
        if (visible) {
            if (!worldVisible) {
                worldVisible = true
                PaintedBatchRenderer.setTransform(rootEntity, scale = Vector3.ONE)
            }
            sculptureGroup?.rootEntity?.let {
                PaintedBatchRenderer.setTransform(
                    it,
                    pos = Vector3(
                        BlueGreenWorldBuilder.SCULPTURE_WORLD_POS.x,
                        BlueGreenWorldBuilder.SCULPTURE_WORLD_POS.y,
                        BlueGreenWorldBuilder.SCULPTURE_WORLD_POS.z,
                    ),
                    scale = Vector3(1f, 1f, swellScaleZ.coerceIn(0.04f, 1f)),
                )
            }
        } else if (worldVisible) {
            worldVisible = false
            PaintedBatchRenderer.setTransform(rootEntity, scale = Vector3(0.0001f))
        }
    }

    fun setOrbitAroundSculptureDegrees(deg: Float) {
        if (!isWorldReady) return
        if (deg == 0f) {
            PaintedBatchRenderer.setTransform(rootEntity, pos = Vector3.ZERO, eulerDeg = EulerAngles(0f, 0f, 0f), scale = Vector3.ONE)
            return
        }
        val rad = deg * (PI.toFloat() / 180f)
        val c = cos(rad)
        val s = sin(rad)
        val qz = BlueGreenWorldBuilder.SCULPTURE_WORLD_POS.z
        val tx = -qz * s
        val tz = qz * (1f - c)
        PaintedBatchRenderer.setTransform(rootEntity, pos = Vector3(tx, 0f, tz), eulerDeg = EulerAngles(0f, deg, 0f), scale = Vector3.ONE)
    }

    /**
     * Evenly spreads colour outward over `0f..1f` (`0f` = 100% pure ink on paper, `1f` = full colour).
     */
    fun applyBloomProgress(progress: Float) {
        val p = progress.coerceIn(0f, 1f)
        if (kotlin.math.abs(p - lastBloomProgress) < 0.002f && lastBloomProgress >= 0f) return
        lastBloomProgress = p

        // Sculpture (0.00 -> 0.22)
        val sculpK = InkPaintMath.smoothstep(0.00f, 0.22f, p)
        sculptureGroup?.batches?.forEach { PaintedBatchRenderer.applyBloom(it, sculpK) }

        // Near sharp ripples (0.12 -> 0.38)
        val nearK = InkPaintMath.smoothstep(0.12f, 0.38f, p)
        waterNearInkMat?.setOpacity(1f - nearK)
        setEntVis(waterNearInkEnt, nearK < 0.995f, 1f - nearK)
        waterNearColorMat?.setOpacity(nearK)
        setEntVis(waterNearColorEnt, nearK > 0.005f, nearK)

        // 5 contiguous water rings (0.10 -> 0.80)
        when {
            p <= 0.09f -> {
                setEntVis(waterInkEnt, true, 1f)
                setEntVis(waterColorEnt, false, 0f)
                waterRings.forEach { it.mat.setOpacity(0f); setEntVis(it.entity, false, 0f) }
            }
            p >= 0.81f -> {
                setEntVis(waterInkEnt, false, 0f)
                waterColorMat?.setOpacity(1f)
                setEntVis(waterColorEnt, true, 1f)
                waterRings.forEach { it.mat.setOpacity(0f); setEntVis(it.entity, false, 0f) }
            }
            else -> {
                setEntVis(waterInkEnt, true, 1f)
                setEntVis(waterColorEnt, false, 0f)
                for (ring in waterRings) {
                    val rk = InkPaintMath.smoothstep(ring.startT, ring.endT, p)
                    ring.mat.setOpacity(rk)
                    setEntVis(ring.entity, rk > 0.005f, rk)
                }
            }
        }

        // Near items, near mountain, 3 ridges, silk sky & cinnabar sun
        for (pair in worldPairs) {
            val k = InkPaintMath.smoothstep(pair.startT, pair.endT, p)
            when {
                k <= 0.005f -> {
                    setEntVis(pair.ink, true, 1f)
                    pair.colorMat.setOpacity(0f)
                    setEntVis(pair.color, false, 0f)
                }
                k >= 0.995f -> {
                    setEntVis(pair.ink, false, 0f)
                    pair.colorMat.setOpacity(1f)
                    setEntVis(pair.color, true, 1f)
                }
                else -> {
                    setEntVis(pair.ink, true, 1f)
                    pair.colorMat.setOpacity(k)
                    setEntVis(pair.color, true, k)
                }
            }
        }
        setEntVis(mistEnt, true, 0.44f + 0.16f * p)
    }

    fun release() {
        releaseSculpture()
        worldMaterials.forEach { it.close() }
        worldMaterials.clear()
        worldMeshes.forEach { it.close() }
        worldMeshes.clear()
        worldTextures.forEach { it.close() }
        worldTextures.clear()
        worldPairs.clear()
        waterRings.clear()
        isWorldReady = false
        worldVisible = false
        rootEntity.destroy(true)
    }

    private fun enqueueWorldPair(
        queue: ArrayDeque<UploadTask>,
        label: String,
        inkModel: PreparedMeshData,
        colModel: PreparedMeshData,
        sampler: MaterialTextureSampler?,
        culling: MaterialCullingMode,
        order: Int,
        startT: Float,
        endT: Float,
    ) {
        var inkRes: MeshResource? = null
        var colRes: MeshResource? = null
        queue += UploadTask("${label}_ink") { inkRes = trackMesh(PaintedBatchRenderer.uploadMesh(inkModel, "${label}_ink")) }
        queue += UploadTask("${label}_col") { colRes = trackMesh(PaintedBatchRenderer.uploadMesh(colModel, "${label}_col")) }
        queue += UploadTask("${label}_mount") {
            val ir = inkRes ?: return@UploadTask
            val cr = colRes ?: return@UploadTask
            val tex = if (sampler != null) grainTex else null
            val ink = addWorldEnt("${label}_Ink", ir, trackMat(PaintedBatchRenderer.makeMaterial(tex, sampler, BlendingMode.OPAQUE, culling, depthWrite = true)), order)
            val colMat = trackMat(PaintedBatchRenderer.makeMaterial(tex, sampler, BlendingMode.OPAQUE, culling, depthWrite = true, opacity = 0f))
            val col = addWorldEnt("${label}_Col", cr, colMat, order + 1).also { setEntVis(it, false, 0f) }
            worldPairs += WorldPair(ink, col, colMat, startT, endT)
        }
    }

    private fun addWorldEnt(name: String, mesh: MeshResource, mat: UnlitMaterial, order: Int): Entity =
        ModelEntity(mesh, mat).apply {
            setName(name)
            components[OpacityControllerComponent::class.java] = OpacityControllerComponent(1f)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, order)
        }.also { rootEntity.addChild(it) }

    private fun setEntVis(entity: Entity?, visible: Boolean, opacity: Float) {
        if (entity == null) return
        entity.components[ModelComponent::class.java]?.isVisible = visible
        entity.components[OpacityControllerComponent::class.java]?.opacity = opacity
    }

    private fun trackMesh(m: MeshResource): MeshResource = m.also { worldMeshes += it }
    private fun trackTex(t: TextureResource): TextureResource = t.also { worldTextures += it }
    private fun trackMat(m: UnlitMaterial): UnlitMaterial = m.also { worldMaterials += it }
}
