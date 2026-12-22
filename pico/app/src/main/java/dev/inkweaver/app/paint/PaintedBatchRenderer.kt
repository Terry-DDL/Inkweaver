package dev.inkweaver.app.paint

import android.os.SystemClock
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureParameter
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.MeshInstancesResource
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Transform
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind

/** Background-prepared `MeshModel` + bounding box ready for main-thread upload. */
class PreparedMeshData(
    val model: MeshModel,
    val bounds: BoundingBox,
)

/** Background-prepared `MeshModel` pair for one [PaintedBatch]. */
class PreparedBatchModels(
    val batch: PaintedBatch,
    val colorData: PreparedMeshData,
    val inkData: PreparedMeshData,
    val order: Int,
)

/** Background-prepared shared mover mesh + instance list. */
class PreparedMoverModels(
    val kind: WorldKind,
    val items: List<WorldItem>,
    val models: PreparedBatchModels,
)

/** Live GPU resources belonging to one mounted static batch pair (ink + colour + optional opaque colour). */
class MountedBatch(
    val layer: PaintLayer,
    val inkEntity: Entity,
    val colorEntity: Entity,
    val colorOpaqueEntity: Entity?,
    val inkMat: UnlitMaterial,
    val colorMat: UnlitMaterial,
    val colorOpaqueMat: UnlitMaterial?,
    val transparent: Boolean,
    val triangles: Int,
)

/**
 * Generic GPU-instanced entity trio sharing one [MeshInstancesResource] across any list of
 * [InstancePose]s (supports `PaintedMover`, `PaintedField` meadows, and fish schools alike).
 */
class MountedInstancedBatch(
    val label: String,
    val count: Int,
    val instances: MeshInstancesResource,
    val inkEntity: Entity,
    val colorEntity: Entity,
    val colorOpaqueEntity: Entity?,
    val inkMat: UnlitMaterial,
    val colorMat: UnlitMaterial,
    val colorOpaqueMat: UnlitMaterial?,
    val transparent: Boolean,
    val trianglesPerInstance: Int,
) {
    val totalTriangles: Int get() = trianglesPerInstance * count
}

/** Pairs a mover kind and its base poses with the generic [MountedInstancedBatch] used to draw it. */
class MountedMover(
    val kind: WorldKind,
    val basePoses: List<InstancePose>,
    val instanced: MountedInstancedBatch,
)

/** Group of mounted batches & GPU-instanced groups released together without leaking. */
class BatchGroup(val name: String) {
    val batches = ArrayList<MountedBatch>()
    val instancedBatches = ArrayList<MountedInstancedBatch>()
    val movers = ArrayList<MountedMover>()
    val entities = ArrayList<Entity>()
    val meshes = ArrayList<MeshResource>()
    val meshInstances = ArrayList<MeshInstancesResource>()
    val materials = ArrayList<UnlitMaterial>()
    val rootEntity = Entity().apply { setName("Group_$name") }

    fun release() {
        materials.forEach { it.close() }
        materials.clear()
        meshes.forEach { it.close() }
        meshes.clear()
        meshInstances.forEach { it.close() }
        meshInstances.clear()
        batches.clear()
        instancedBatches.clear()
        movers.clear()
        entities.clear()
        rootEntity.destroy(true)
    }
}

/** Single-mesh main-thread upload step. */
class UploadTask(val label: String, val run: () -> Unit)

/**
 * Single SDK renderer for [PaintedBatch] and [PaintedMover].
 *
 * - Builds boxed [MeshModel] arrays strictly OFF the main thread via [prepareModels].
 * - Uploads at most ONE [MeshResource.createWithMeshModel] per [UploadTask] so main-thread
 *   blocks stay well under 100 ms.
 * - Per `docs/paint-design.md`, `PaintTexture.SKIN` binds `GRAIN` for the ink pass (no skin
 *   pattern in ink mode) and `SKIN` for the colour pass.
 */
object PaintedBatchRenderer {

    /** Populates [MeshModel] instances and bounds off the main thread. */
    fun prepareModels(batch: PaintedBatch, order: Int): PreparedBatchModels {
        val vc = batch.positions.size / 3
        val pos = ArrayList<Vector3>(vc)
        val uv = ArrayList<Vector2>(vc)
        val col = ArrayList<Color4>(vc)
        val ink = ArrayList<Color4>(vc)
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (i in 0 until vc) {
            val x = batch.positions[i * 3]
            val y = batch.positions[i * 3 + 1]
            val z = batch.positions[i * 3 + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
            pos.add(Vector3(x, y, z))
            uv.add(Vector2(batch.uvs[i * 2], batch.uvs[i * 2 + 1]))
            col.add(
                Color4(
                    batch.colors[i * 4],
                    batch.colors[i * 4 + 1],
                    batch.colors[i * 4 + 2],
                    batch.colors[i * 4 + 3],
                ),
            )
            ink.add(
                Color4(
                    batch.inkColors[i * 4],
                    batch.inkColors[i * 4 + 1],
                    batch.inkColors[i * 4 + 2],
                    batch.inkColors[i * 4 + 3],
                ),
            )
        }
        val indices = ArrayList<Int>(batch.indices.size)
        for (idx in batch.indices) indices.add(idx)
        val bounds = makeBounds(minX, minY, minZ, maxX, maxY, maxZ)
        return PreparedBatchModels(
            batch = batch,
            colorData = PreparedMeshData(MeshModel(positions = pos, triangleIndices = indices, normals = null, uv0 = uv, colors = col), bounds),
            inkData = PreparedMeshData(MeshModel(positions = pos, triangleIndices = indices, normals = null, uv0 = uv, colors = ink), bounds),
            order = order,
        )
    }

    private fun makeBounds(
        minX: Float, minY: Float, minZ: Float,
        maxX: Float, maxY: Float, maxZ: Float,
    ): BoundingBox {
        if (minX > maxX) return BoundingBox(Vector3.ZERO, Vector3(0.05f, 0.05f, 0.05f))
        return BoundingBox(
            Vector3((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f),
            Vector3(
                ((maxX - minX) * 0.5f).coerceAtLeast(0.05f),
                ((maxY - minY) * 0.5f).coerceAtLeast(0.05f),
                ((maxZ - minZ) * 0.5f).coerceAtLeast(0.05f),
            ),
        )
    }

    fun uploadMesh(data: PreparedMeshData, name: String): MeshResource =
        MeshResource.createWithMeshModel(model = data.model, bounds = data.bounds, name = name)

    /**
     * Enqueues 1-mesh-per-task uploads for a static batch pair into [group].
     * Textures are resolved lazily inside `${label}_mount` so dynamic `SKIN` uploads finish first.
     */
    fun enqueueBatch(
        queue: MutableList<UploadTask>,
        group: BatchGroup,
        drawOrderGroup: DrawOrderGroup,
        prepared: PreparedBatchModels,
        label: String,
        parent: Entity = group.rootEntity,
        resolveTexture: (PaintTexture, Boolean) -> TextureResource?,
        resolveSampler: (PaintTexture) -> MaterialTextureSampler?,
    ) {
        val batch = prepared.batch
        val culling = if (batch.twoSided) MaterialCullingMode.NONE else MaterialCullingMode.BACK
        val inkBlending = if (batch.transparent) BlendingMode.TRANSPARENT else BlendingMode.OPAQUE
        val inkDepthWrite = !batch.transparent
        // Colour pass crossfades smoothly ON TOP of the ink pass at order + 1 with zero z-fighting.
        val colBlending = BlendingMode.TRANSPARENT
        val colDepthWrite = false

        var inkMeshRes: MeshResource? = null
        var colorMeshRes: MeshResource? = null

        queue += UploadTask("${label}_ink_t${batch.triangles}") {
            inkMeshRes = uploadMesh(prepared.inkData, "${label}_ink").also { group.meshes += it }
        }
        queue += UploadTask("${label}_col_t${batch.triangles}") {
            colorMeshRes = uploadMesh(prepared.colorData, "${label}_col").also { group.meshes += it }
        }
        queue += UploadTask("${label}_mount") {
            val im = inkMeshRes ?: return@UploadTask
            val cm = colorMeshRes ?: return@UploadTask
            val inkTex = resolveTexture(batch.texture, true)
            val colTex = resolveTexture(batch.texture, false)
            val sampler = resolveSampler(batch.texture)

            val inkMat = makeMaterial(inkTex, sampler, inkBlending, culling, inkDepthWrite, opacity = 1f).also {
                group.materials += it
            }
            val colorMat = makeMaterial(colTex, sampler, colBlending, culling, colDepthWrite, opacity = 0f).also {
                group.materials += it
            }
            val colorOpaqueMat = if (!batch.transparent) {
                makeMaterial(colTex, sampler, BlendingMode.OPAQUE, culling, depthWrite = true, opacity = 1f).also {
                    group.materials += it
                }
            } else null
            val inkEnt = ModelEntity(im, inkMat).apply {
                setName("${label}_Ink")
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, prepared.order)
            }
            val colEnt = ModelEntity(cm, colorMat).apply {
                setName("${label}_Color")
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, prepared.order + 1)
                components[ModelComponent::class.java]?.isVisible = false
            }
            val colOpaqueEnt = colorOpaqueMat?.let { opaqueMat ->
                ModelEntity(cm, opaqueMat).apply {
                    setName("${label}_ColorOpaque")
                    components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, prepared.order)
                    components[ModelComponent::class.java]?.isVisible = false
                }
            }
            parent.addChild(inkEnt)
            parent.addChild(colEnt)
            group.entities += inkEnt
            group.entities += colEnt
            if (colOpaqueEnt != null) {
                parent.addChild(colOpaqueEnt)
                group.entities += colOpaqueEnt
            }
            group.batches += MountedBatch(
                layer = batch.layer,
                inkEntity = inkEnt,
                colorEntity = colEnt,
                colorOpaqueEntity = colOpaqueEnt,
                inkMat = inkMat,
                colorMat = colorMat,
                colorOpaqueMat = colorOpaqueMat,
                transparent = batch.transparent,
                triangles = batch.triangles,
            )
        }
    }

    /** Enqueues one animated `PaintedMover` backed by the generic [enqueueInstancedBatch] path. */
    fun enqueueMover(
        queue: MutableList<UploadTask>,
        group: BatchGroup,
        drawOrderGroup: DrawOrderGroup,
        mover: PreparedMoverModels,
        label: String,
        resolveTexture: (PaintTexture, Boolean) -> TextureResource?,
        resolveSampler: (PaintTexture) -> MaterialTextureSampler?,
    ) {
        val poses = InstancePose.fromWorldItems(mover.items)
        enqueueInstancedBatch(
            queue = queue,
            group = group,
            drawOrderGroup = drawOrderGroup,
            poses = poses,
            models = mover.models,
            label = label,
            resolveTexture = resolveTexture,
            resolveSampler = resolveSampler,
        ) { mounted ->
            group.movers += MountedMover(mover.kind, poses, mounted)
        }
    }

    /**
     * Shared GPU instancing builder using [MeshInstancesResource] + `ModelComponent.meshInstances`.
     * Accepts plain [InstancePose] lists so `PaintedMover`, `PaintedField`, and fish schools share
     * one path and switch to opaque depth-writing colour when steady.
     */
    fun enqueueInstancedBatch(
        queue: MutableList<UploadTask>,
        group: BatchGroup,
        drawOrderGroup: DrawOrderGroup,
        poses: List<InstancePose>,
        models: PreparedBatchModels,
        label: String,
        resolveTexture: (PaintTexture, Boolean) -> TextureResource?,
        resolveSampler: (PaintTexture) -> MaterialTextureSampler?,
        onMounted: ((MountedInstancedBatch) -> Unit)? = null,
    ) {
        if (poses.isEmpty()) return
        val batch = models.batch
        val culling = if (batch.twoSided) MaterialCullingMode.NONE else MaterialCullingMode.BACK
        val inkBlending = if (batch.transparent) BlendingMode.TRANSPARENT else BlendingMode.OPAQUE
        val inkDepthWrite = !batch.transparent
        val colBlending = BlendingMode.TRANSPARENT
        val colDepthWrite = false
        var inkRes: MeshResource? = null
        var colRes: MeshResource? = null

        queue += UploadTask("${label}_ink") {
            inkRes = uploadMesh(models.inkData, "${label}_ink").also { group.meshes += it }
        }
        queue += UploadTask("${label}_col") {
            colRes = uploadMesh(models.colorData, "${label}_col").also { group.meshes += it }
        }
        queue += UploadTask("${label}_mount") {
            val ir = inkRes ?: return@UploadTask
            val cr = colRes ?: return@UploadTask
            val inkTex = resolveTexture(batch.texture, true)
            val colTex = resolveTexture(batch.texture, false)
            val sampler = resolveSampler(batch.texture)
            val inkMat = makeMaterial(inkTex, sampler, inkBlending, culling, inkDepthWrite, opacity = 1f).also {
                group.materials += it
            }
            val colMat = makeMaterial(colTex, sampler, colBlending, culling, colDepthWrite, opacity = 0f).also {
                group.materials += it
            }
            val colorOpaqueMat = if (!batch.transparent) {
                makeMaterial(colTex, sampler, BlendingMode.OPAQUE, culling, depthWrite = true, opacity = 1f).also {
                    group.materials += it
                }
            } else null
            val instanceList = poses.mapIndexed { idx, pose ->
                MeshInstancesResource.Instance(id = idx.toString(), transform = pose.toTransform())
            }
            val instances = MeshInstancesResource.create("${label}_inst", instanceList).also {
                group.meshInstances += it
            }
            val inkEnt = ModelEntity(ir, inkMat).apply {
                setName("${label}_InkInstanced")
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, models.order)
                components[ModelComponent::class.java]?.meshInstances = instances
            }
            val colEnt = ModelEntity(cr, colMat).apply {
                setName("${label}_ColInstanced")
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, models.order + 1)
                components[ModelComponent::class.java]?.apply {
                    meshInstances = instances
                    isVisible = false
                }
            }
            val colOpaqueEnt = colorOpaqueMat?.let { opaqueMat ->
                ModelEntity(cr, opaqueMat).apply {
                    setName("${label}_ColOpaqueInstanced")
                    components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, models.order)
                    components[ModelComponent::class.java]?.apply {
                        meshInstances = instances
                        isVisible = false
                    }
                }
            }
            group.rootEntity.addChild(inkEnt)
            group.rootEntity.addChild(colEnt)
            group.entities += inkEnt
            group.entities += colEnt
            if (colOpaqueEnt != null) {
                group.rootEntity.addChild(colOpaqueEnt)
                group.entities += colOpaqueEnt
            }
            val mounted = MountedInstancedBatch(
                label = label,
                count = poses.size,
                instances = instances,
                inkEntity = inkEnt,
                colorEntity = colEnt,
                colorOpaqueEntity = colOpaqueEnt,
                inkMat = inkMat,
                colorMat = colMat,
                colorOpaqueMat = colorOpaqueMat,
                transparent = batch.transparent,
                trianglesPerInstance = batch.triangles,
            )
            group.instancedBatches += mounted
            onMounted?.invoke(mounted)
        }
    }

    /**
     * Crossfades one batch pair between ink (`k = 0f`) and full colour (`k = 1f`),
     * multiplied by global [worldOpacity]. Uses [UnlitMaterial.setOpacity] as the single opacity
     * control (never doubled with `OpacityControllerComponent`).
     */
    fun applyBloom(batch: MountedBatch, k: Float, worldOpacity: Float) {
        applyCrossfadeBloom(
            inkEntity = batch.inkEntity,
            colorEntity = batch.colorEntity,
            colorOpaqueEntity = batch.colorOpaqueEntity,
            inkMat = batch.inkMat,
            colorMat = batch.colorMat,
            transparent = batch.transparent,
            k = k,
            worldOpacity = worldOpacity,
        )
    }

    /** Same shared crossfade + opaque steady state for GPU-instanced batches (`MountedInstancedBatch`). */
    fun applyInstancedBloom(inst: MountedInstancedBatch, k: Float, worldOpacity: Float) {
        applyCrossfadeBloom(
            inkEntity = inst.inkEntity,
            colorEntity = inst.colorEntity,
            colorOpaqueEntity = inst.colorOpaqueEntity,
            inkMat = inst.inkMat,
            colorMat = inst.colorMat,
            transparent = inst.transparent,
            k = k,
            worldOpacity = worldOpacity,
        )
    }

    private fun applyCrossfadeBloom(
        inkEntity: Entity,
        colorEntity: Entity,
        colorOpaqueEntity: Entity?,
        inkMat: UnlitMaterial,
        colorMat: UnlitMaterial,
        transparent: Boolean,
        k: Float,
        worldOpacity: Float,
    ) {
        val w = worldOpacity.coerceIn(0f, 1f)
        if (w <= 0.005f) {
            inkEntity.components[ModelComponent::class.java]?.isVisible = false
            colorEntity.components[ModelComponent::class.java]?.isVisible = false
            colorOpaqueEntity?.components?.get(ModelComponent::class.java)?.isVisible = false
            return
        }
        val c = k.coerceIn(0f, 1f)
        when {
            c <= 0.005f -> {
                inkMat.setOpacity(w)
                inkEntity.components[ModelComponent::class.java]?.isVisible = true
                colorEntity.components[ModelComponent::class.java]?.isVisible = false
                colorOpaqueEntity?.components?.get(ModelComponent::class.java)?.isVisible = false
            }
            c >= 0.995f && w >= 0.995f && colorOpaqueEntity != null -> {
                inkEntity.components[ModelComponent::class.java]?.isVisible = false
                colorEntity.components[ModelComponent::class.java]?.isVisible = false
                colorOpaqueEntity.components[ModelComponent::class.java]?.isVisible = true
            }
            c >= 0.995f && transparent -> {
                inkEntity.components[ModelComponent::class.java]?.isVisible = false
                colorOpaqueEntity?.components?.get(ModelComponent::class.java)?.isVisible = false
                colorMat.setOpacity(w)
                colorEntity.components[ModelComponent::class.java]?.isVisible = true
            }
            else -> {
                colorOpaqueEntity?.components?.get(ModelComponent::class.java)?.isVisible = false
                inkMat.setOpacity(w)
                inkEntity.components[ModelComponent::class.java]?.isVisible = true
                colorMat.setOpacity(c * w)
                colorEntity.components[ModelComponent::class.java]?.isVisible = true
            }
        }
    }

    fun makeMaterial(
        tex: TextureResource?,
        sampler: MaterialTextureSampler?,
        blending: BlendingMode,
        culling: MaterialCullingMode,
        depthWrite: Boolean,
        opacity: Float = 1f,
    ): UnlitMaterial = UnlitMaterial.create(blending).apply {
        setBaseColor(Color4(1f, 1f, 1f, 1f))
        if (tex != null && sampler != null) {
            setBaseColorTextureParameter(MaterialTextureParameter(tex, sampler))
        }
        setCullingMode(culling)
        setDepthWrite(depthWrite)
        setDepthTest(true)
        setOpacity(opacity)
        setApplyToneMapping(false)
    }

    fun setTransform(
        entity: Entity,
        pos: Vector3 = Vector3.ZERO,
        eulerDeg: EulerAngles = EulerAngles(0f, 0f, 0f),
        scale: Vector3 = Vector3.ONE,
    ) {
        entity.components[TransformComponent::class.java]?.apply {
            setPosition(pos)
            setEulerAngles(eulerDeg)
            setScaleVector(scale)
        }
    }

    /** Executes queued tasks up to [budgetMs] and returns `(maxTaskMs, slowestLabel)`. */
    fun drainQueueStep(
        queue: ArrayDeque<UploadTask>,
        budgetMs: Long,
        currentMaxMs: Long,
        currentSlowest: String,
    ): Pair<Long, String> {
        val frameStart = SystemClock.elapsedRealtime()
        var maxMs = currentMaxMs
        var slowest = currentSlowest
        while (queue.isNotEmpty()) {
            val task = queue.removeFirst()
            val t0 = SystemClock.elapsedRealtime()
            task.run()
            val dt = SystemClock.elapsedRealtime() - t0
            if (dt > maxMs) {
                maxMs = dt
                slowest = "${task.label}:$dt"
            }
            if (SystemClock.elapsedRealtime() - frameStart >= budgetMs) break
        }
        return maxMs to slowest
    }
}
