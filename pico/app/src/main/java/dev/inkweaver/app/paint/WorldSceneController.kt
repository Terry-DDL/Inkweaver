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
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.content.InkStroke
import dev.inkweaver.app.content.StrokeToFormAdapter
import dev.inkweaver.app.content.smoothstep
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Background-prepared world + sculpture assets ready for 1-mesh-per-task upload. */
class PreparedKitScene(
    val ground: Ground,
    val groundKey: GroundTextureKey,
    val light: SkyLight,
    val palette: MoodPalette,
    val batches: List<PreparedBatchModels>,
    val fields: List<PreparedFieldModels>,
    val movers: List<PreparedMoverModels>,
    val shadows: PreparedBatchModels?,
    val petals: PreparedPetalEmitter?,
    val skinBitmap: Bitmap?,
    val skyBitmaps: WorldTextures.SkyBitmaps?,
    val groundBitmaps: WorldTextures.GroundBitmaps?,
    val reflColorData: PreparedMeshData?,
    val reflInkData: PreparedMeshData?,
    val nearGround: NearGroundPicture,
    val totalTris: Int,
    val buildMs: Long,
) {
    fun recycleUnusedBitmaps() {
        skinBitmap?.takeIf { !it.isRecycled }?.recycle()
        skyBitmaps?.color?.takeIf { !it.isRecycled }?.recycle()
        skyBitmaps?.ink?.takeIf { !it.isRecycled }?.recycle()
        groundBitmaps?.color?.takeIf { !it.isRecycled }?.recycle()
        groundBitmaps?.ink?.takeIf { !it.isRecycled }?.recycle()
        nearGround.recycle()
    }
}

/**
 * Slim coordinator owning the active dynamic `PaintedWorld` batch group, delegating shared
 * sky/ground/ring assets to [SharedEnvironment] and mover math to [MoverAnimator].
 */
class WorldSceneController {
    val rootEntity = Entity().apply {
        setName("InkweaverWorldRoot")
        PaintedBatchRenderer.setTransform(this, scale = Vector3(0.0001f))
    }

    private val kitOriginOffset = Vector3(0f, 0f, -7f)
    private val drawOrderGroup = DrawOrderGroup.create()
    private val environment = SharedEnvironment(rootEntity, drawOrderGroup, kitOriginOffset)

    private var activeGroup: BatchGroup? = null
    private var activeGround: Ground = Ground.WATER
    private var activeSkinTex: TextureResource? = null
    private var reflInkEnt: Entity? = null
    private var reflColorEnt: Entity? = null
    private var reflInkMat: UnlitMaterial? = null
    private var reflColorMat: UnlitMaterial? = null
    private var activeReflTris: Int = 0
    private var sculptureSwellRoot: Entity? = null
    private var activePetalEmitter: PetalEmitter? = null

    val isSharedReady: Boolean get() = environment.isReady
    val waterRingOverlayTris: Int get() = environment.waterRingOverlayTris
    var activeSteadyTris: Int = 0; private set
    var activeDrawCalls: Int = 0; private set
    var activePeakBloomTris: Int = 0; private set
    var activePeakDrawCalls: Int = 0; private set

    private var lastBloomProgress = -1f
    private var lastWorldOpacity = -1f
    private var worldVisible = false

    suspend fun prepareSharedAssets(context: Context): SharedAssets = environment.prepare(context)

    fun buildSharedUploadQueue(assets: SharedAssets): ArrayDeque<UploadTask> = environment.buildUploadQueue(assets)

    suspend fun prepareDrawingScene(
        strokes: List<InkStroke>,
        cancel: CancelCheck = CancelCheck.NEVER,
    ): PreparedKitScene? = withContext(Dispatchers.Default) {
        runWorldBuildSafely("drawing", { Log.w("InkweaverWorld", it) }) {
            val t0 = SystemClock.elapsedRealtime()
            val formStrokes = StrokeToFormAdapter.toFormStrokes(strokes)
            if (formStrokes.isEmpty()) return@runWorldBuildSafely null
            val seed = StrokeToFormAdapter.computeDrawingSeed(strokes)
            cancel.check()
            val drawing = FormEngine.inflate(formStrokes, PaintLimits.FORM, cancel) ?: return@runWorldBuildSafely null
            cancel.check()
            prepareFromWorld(
                PaintedWorld.of(drawing, seed, PaintLimits(), cancel, setting = Setting.LAND),
                skin = null,
                source = strokes,
                seed = seed,
                cancel = cancel,
                startMs = t0,
            )
        }
    }

    suspend fun prepareDesignScene(
        design: FormDesign,
        seed: Long = 101L,
        cancel: CancelCheck = CancelCheck.NEVER,
    ): PreparedKitScene? = withContext(Dispatchers.Default) {
        runWorldBuildSafely("design", { Log.w("InkweaverWorld", it) }) {
            val t0 = SystemClock.elapsedRealtime()
            val built = FormEngine.build(design, seed, PaintLimits.FORM, cancel)
            cancel.check()
            prepareFromWorld(PaintedWorld.of(built, design.skin, seed, PaintLimits(), cancel), design.skin, source = design, seed = seed, cancel = cancel, startMs = t0)
        }
    }

    private fun prepareFromWorld(
        world: PaintedWorld,
        skin: Skin?,
        source: Any,
        seed: Long,
        cancel: CancelCheck,
        startMs: Long,
    ): PreparedKitScene {
        val plan = MeadowMount.assignDrawOrders(
            batches = world.batches,
            isTransparent = { it.transparent },
            fields = world.fields,
            movers = world.movers,
            hasShadows = world.shadows != null,
        )
        val preparedBatches = ArrayList<PreparedBatchModels>(world.batches.size)
        for ((b, order) in plan.opaque) {
            cancel.check(); preparedBatches += PaintedBatchRenderer.prepareModels(b, order)
        }
        val preparedFields = MeadowMount.prepareFields(plan.fields) { cancel.check() }
        for ((b, order) in plan.transparent) {
            cancel.check(); preparedBatches += PaintedBatchRenderer.prepareModels(b, order)
        }
        val preparedMovers = plan.movers.map { (m, order) ->
            cancel.check()
            PreparedMoverModels(m.kind, m.items, PaintedBatchRenderer.prepareModels(m.batch, order))
        }
        val preparedShadows = if (world.shadows != null && plan.shadowOrder != null) {
            cancel.check()
            PaintedBatchRenderer.prepareModels(world.shadows, plan.shadowOrder)
        } else null
        val skinBmp = if (skin != null && skin.pattern != SkinPattern.NONE) {
            cancel.check(); WorldTextures.buildSkinBitmap(skin)
        } else null
        val skyBmp = if (environment.skyKey != (world.palette to world.light)) {
            cancel.check()
            WorldTextures.buildSkyBitmaps(world.mood, world.light, world.palette, environment.xuanPixels, environment.xuanW, environment.xuanH)
        } else null
        val gKey = GroundTextureKey.of(world.ground, world.mood, world.setting, seed, world.patches != null)
        val groundBmp = if (environment.groundKey != gKey) {
            cancel.check(); WorldTextures.buildGroundBitmaps(world.ground, world.palette, world.patches)
        } else null
        val sculpBody = if (world.ground == Ground.WATER) {
            world.batches.firstOrNull { it.layer == PaintLayer.SCULPTURE && !it.transparent && it.texture != PaintTexture.SOLID }
        } else null
        return PreparedKitScene(
            ground = world.ground,
            groundKey = gKey,
            light = world.light,
            palette = world.palette,
            batches = preparedBatches,
            fields = preparedFields,
            movers = preparedMovers,
            shadows = preparedShadows,
            petals = world.petals?.let { PetalEmitter.prepare(it) },
            skinBitmap = skinBmp,
            skyBitmaps = skyBmp,
            groundBitmaps = groundBmp,
            reflColorData = sculpBody?.let { WorldSkyGround.buildFaintReflection(it, inkOnly = false) },
            reflInkData = sculpBody?.let { WorldSkyGround.buildFaintReflection(it, inkOnly = true) },
            nearGround = NearGroundPicture(NearGroundKey(source, seed, gKey), world::paintGround),
            totalTris = world.triangles,
            buildMs = SystemClock.elapsedRealtime() - startMs,
        )
    }

    fun beginMountScene(prepared: PreparedKitScene): ArrayDeque<UploadTask> {
        releaseDynamicWorld()
        val group = BatchGroup("KitWorld")
        PaintedBatchRenderer.setTransform(group.rootEntity, pos = kitOriginOffset)
        rootEntity.addChild(group.rootEntity)
        activeGroup = group

        val swellRoot = Entity().apply {
            setName("SculptureSwellRoot")
            PaintedBatchRenderer.setTransform(this, scale = Vector3(1f, 1f, 0.04f))
        }
        group.rootEntity.addChild(swellRoot)
        sculptureSwellRoot = swellRoot

        val queue = ArrayDeque<UploadTask>(prepared.batches.size * 3 + prepared.fields.size * 3 + prepared.movers.size * 3 + 12)
        environment.enqueueTextureUpdates(queue, prepared)
        activeGround = prepared.ground
        prepared.skinBitmap?.let { bmp ->
            queue += UploadTask("tex_skin_c") {
                activeSkinTex = WorldTextures.uploadBitmap(bmp, "inkweaver_skin_c", global = true)
            }
        }
        val resolveTex: (PaintTexture, Boolean) -> TextureResource? = { pt, isInk ->
            environment.resolveTexture(pt, isInk, activeSkinTex)
        }
        val resolveSampler: (PaintTexture) -> com.pico.spatial.core.ecs.resource.MaterialTextureSampler? = { pt ->
            environment.resolveSampler(pt)
        }
        environment.nearGround.expect(prepared.nearGround.key)
        val mounts = ArrayList<Pair<PaintLayer, () -> Unit>>()
        prepared.shadows?.let { shd ->
            mounts += PaintLayer.SCULPTURE to { PaintedBatchRenderer.enqueueBatch(queue, group, drawOrderGroup, shd, "shd", group.rootEntity, resolveTex, resolveSampler) }
        }
        mounts += PaintLayer.SCULPTURE to { enqueueNearGround(queue, prepared.nearGround) }
        for ((idx, fld) in prepared.fields.withIndex()) {
            mounts += fld.layer to { MeadowMount.enqueueField(queue, group, drawOrderGroup, fld, "fld_$idx", resolveTex, resolveSampler) }
        }
        for ((idx, pm) in prepared.batches.withIndex()) {
            val parent = if (pm.batch.layer == PaintLayer.SCULPTURE) swellRoot else group.rootEntity
            mounts += pm.batch.layer to { PaintedBatchRenderer.enqueueBatch(queue, group, drawOrderGroup, pm, "b_$idx", parent, resolveTex, resolveSampler) }
        }
        for ((idx, mv) in prepared.movers.withIndex()) {
            mounts += mv.models.batch.layer to { PaintedBatchRenderer.enqueueMover(queue, group, drawOrderGroup, mv, "mv_$idx", resolveTex, resolveSampler) }
        }
        for ((_, enqueue) in MeadowMount.nearestFirst(mounts) { it.first }) enqueue()
        prepared.petals?.let { pet ->
            PetalEmitter.enqueue(queue, group, pet) { activePetalEmitter = it }
        }
        if (prepared.reflColorData != null && prepared.reflInkData != null) {
            enqueueReflection(queue, group, swellRoot, prepared.reflInkData, prepared.reflColorData)
        }
        queue += UploadTask("world_finalize") {
            activePeakBloomTris = 0; activePeakDrawCalls = 0
            lastBloomProgress = -1f; lastWorldOpacity = -1f
            applyState(bloomProgress = 0f, worldOpacity = 0f, swellScaleZ = 0.04f)
            val (tris, draws) = computeDrawnStats()
            activeSteadyTris = tris; activeDrawCalls = draws
        }
        return queue
    }

    /** Paints the near ground of [prepared] in the background, unless its picture is still on the GPU. */
    suspend fun prepareNearGround(prepared: PreparedKitScene) {
        if (!environment.nearGround.holds(prepared.nearGround.key)) prepared.nearGround.prepare()
    }

    /** Uploads the near ground if it is painted. Call it again when [prepareNearGround] ends after the world was mounted. */
    fun enqueueNearGround(queue: ArrayDeque<UploadTask>, picture: NearGroundPicture) {
        picture.take()?.let { environment.nearGround.enqueuePictures(queue, picture.key, it) }
    }

    private fun enqueueReflection(
        queue: ArrayDeque<UploadTask>,
        group: BatchGroup,
        swellRoot: Entity,
        inkData: PreparedMeshData,
        colData: PreparedMeshData,
    ) {
        var riRes: MeshResource? = null
        var rcRes: MeshResource? = null
        queue += UploadTask("refl_ink") { riRes = PaintedBatchRenderer.uploadMesh(inkData, "inkweaver_refl_i").also { group.meshes += it } }
        queue += UploadTask("refl_col") { rcRes = PaintedBatchRenderer.uploadMesh(colData, "inkweaver_refl_c").also { group.meshes += it } }
        queue += UploadTask("refl_mount") {
            val ri = riRes ?: return@UploadTask
            val rc = rcRes ?: return@UploadTask
            val im = PaintedBatchRenderer.makeMaterial(null, null, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f).also { group.materials += it }
            val cm = PaintedBatchRenderer.makeMaterial(null, null, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f).also { group.materials += it }
            reflInkMat = im; reflColorMat = cm
            reflInkEnt = ModelEntity(ri, im).apply {
                setName("ReflInk")
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, EnvironmentOrder.REFLECTION_INK)
            }.also { swellRoot.addChild(it); group.entities += it }
            reflColorEnt = ModelEntity(rc, cm).apply {
                setName("ReflCol")
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, EnvironmentOrder.REFLECTION_COLOR)
            }.also { swellRoot.addChild(it); group.entities += it }
            activeReflTris = colData.model.triangleIndices.size / 3
        }
    }

    fun releaseDynamicWorld() {
        activePetalEmitter?.setEmitting(false)
        activePetalEmitter = null
        activeGroup?.let { rootEntity.removeChild(it.rootEntity); it.release() }
        activeGroup = null
        activeSkinTex?.close(); activeSkinTex = null
        sculptureSwellRoot = null
        reflInkEnt = null; reflColorEnt = null; reflInkMat = null; reflColorMat = null
        activeReflTris = 0; activeSteadyTris = 0; activeDrawCalls = 0
        lastBloomProgress = -1f; lastWorldOpacity = -1f
    }

    fun applyState(bloomProgress: Float, worldOpacity: Float, swellScaleZ: Float) {
        if (!environment.isReady) return
        val w = worldOpacity.coerceIn(0f, 1f)
        val p = bloomProgress.coerceIn(0f, 1f)
        val shouldShow = w > 0.005f
        if (shouldShow != worldVisible) {
            worldVisible = shouldShow
            PaintedBatchRenderer.setTransform(rootEntity, scale = if (shouldShow) Vector3.ONE else Vector3(0.0001f))
        }
        if (!shouldShow) {
            activePetalEmitter?.setEmitting(false)
            lastWorldOpacity = w; lastBloomProgress = p; return
        }

        sculptureSwellRoot?.let {
            PaintedBatchRenderer.setTransform(it, scale = Vector3(1f, 1f, swellScaleZ.coerceIn(0.04f, 1f)))
        }
        if (abs(p - lastBloomProgress) < 0.002f && abs(w - lastWorldOpacity) < 0.002f) return
        lastBloomProgress = p; lastWorldOpacity = w

        environment.apply(p, w, activeGround)
        val reflK = smoothstep(0.02f, 0.28f, p)
        reflInkEnt?.components?.get(ModelComponent::class.java)?.isVisible = reflK < 0.995f && w > 0.005f
        reflInkMat?.setOpacity(if (reflK < 0.995f) w else 0f)
        reflColorEnt?.components?.get(ModelComponent::class.java)?.isVisible = reflK > 0.005f && w > 0.005f
        reflColorMat?.setOpacity(if (reflK > 0.005f) reflK * w else 0f)

        activeGroup?.batches?.forEach { b ->
            val (a, z) = MeadowMount.bloomWindowFor(b.layer)
            PaintedBatchRenderer.applyBloom(b, smoothstep(a, z, p), w)
        }
        activeGroup?.instancedBatches?.forEach { inst ->
            val (a, z) = inst.bloomWindow
            PaintedBatchRenderer.applyInstancedBloom(inst, smoothstep(a, z, p), w)
        }

        val (drawnTris, drawnCalls) = computeDrawnStats()
        if (drawnTris > activePeakBloomTris) activePeakBloomTris = drawnTris
        if (drawnCalls > activePeakDrawCalls) activePeakDrawCalls = drawnCalls
        activePetalEmitter?.setEmitting(p >= 0.995f && w >= 0.995f)
        if (p >= 0.995f && w >= 0.995f) { activeSteadyTris = drawnTris; activeDrawCalls = drawnCalls }
    }

    fun computeDrawnStats(): Pair<Int, Int> {
        if (!worldVisible) return 0 to 0
        var tris = 0; var calls = 0
        val addIfVisible: (Entity?, Int) -> Unit = { ent, t ->
            if (ent?.components?.get(ModelComponent::class.java)?.isVisible == true) { tris += t; calls += 1 }
        }
        environment.accumulateDrawn(addIfVisible)
        addIfVisible(reflInkEnt, activeReflTris)
        addIfVisible(reflColorEnt, activeReflTris)
        activeGroup?.batches?.forEach { b ->
            addIfVisible(b.inkEntity, b.triangles)
            addIfVisible(b.colorEntity, b.triangles)
            addIfVisible(b.colorOpaqueEntity, b.triangles)
        }
        activeGroup?.instancedBatches?.forEach { inst ->
            addIfVisible(inst.inkEntity, inst.totalTriangles)
            addIfVisible(inst.colorEntity, inst.totalTriangles)
            addIfVisible(inst.colorOpaqueEntity, inst.totalTriangles)
        }
        return tris to calls
    }

    /** Everything that moves by itself while the world stands. */
    fun animate(timeSec: Float) {
        environment.nearGround.advance(timeSec)
        val group = activeGroup ?: return
        if (lastWorldOpacity <= 0.01f) return
        for (mover in group.movers) {
            for ((idx, base) in mover.basePoses.withIndex()) {
                val pose = MoverAnimator.computePose(mover.kind, base, idx, timeSec)
                mover.instanced.instances.update(idx.toString(), pose.toTransform())
            }
        }
    }

    fun setOrbitView(orbitDeg: Float, lookAway: Boolean) {
        if (lookAway) {
            PaintedBatchRenderer.setTransform(rootEntity, Vector3.ZERO, EulerAngles(0f, 180f, 0f), Vector3.ONE)
            return
        }
        if (orbitDeg == 0f) {
            PaintedBatchRenderer.setTransform(rootEntity, Vector3.ZERO, EulerAngles(0f, 0f, 0f), Vector3.ONE)
            return
        }
        val rad = orbitDeg * (PI.toFloat() / 180f)
        val qz = kitOriginOffset.z
        PaintedBatchRenderer.setTransform(rootEntity, Vector3(-qz * sin(rad), 0f, qz * (1f - cos(rad))), EulerAngles(0f, orbitDeg, 0f), Vector3.ONE)
    }

    fun release() {
        releaseDynamicWorld()
        environment.release()
        worldVisible = false
        rootEntity.destroy(true)
    }
}
