package dev.inkweaver.app.paint

import android.os.SystemClock
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.OpacityControllerComponent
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
 * Live GPU-instanced entity pair sharing one [MeshInstancesResource] across all copies of a
 * mover or field item (ready for `PaintedMover`, `PaintedField`, and fish schools).
 */
class MountedInstancedBatch(
    val kind: WorldKind,
    val items: List<WorldItem>,
    val instances: MeshInstancesResource,
    val inkEntity: Entity,
    val colorEntity: Entity,
    val inkMat: UnlitMaterial,
    val colorMat: UnlitMaterial,
    val trianglesPerInstance: Int,
) {
    val totalTriangles: Int get() = trianglesPerInstance * items.size
}

/** Group of mounted batches & GPU-instanced groups released together without leaking. */
class BatchGroup(val name: String) {
    val batches = ArrayList<MountedBatch>()
    val instancedBatches = ArrayList<MountedInstancedBatch>()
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
                components[OpacityControllerComponent::class.java] = OpacityControllerComponent(1f)
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, prepared.order)
            }
            val colEnt = ModelEntity(cm, colorMat).apply {
                setName("${label}_Color")
                components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, prepared.order + 1)
                components[ModelComponent::class.java]?.isVisible = false
            }
            val colOpaqueEnt = colorOpaqueMat?.let { opaqueMat ->
                ModelEntity(cm, opaqueMat).apply {
                    setName("${label}_ColorOpaque")
                    components[OpacityControllerComponent::class.java] = OpacityControllerComponent(1f)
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

    /**
     * Enqueues one GPU-instanced entity pair backed by [MeshInstancesResource] for all copies of
     * [mover] (shared path for `PaintedMover`, future `PaintedField`, and fish schools).
     */
    fun enqueueMover(
        queue: MutableList<UploadTask>,
        group: BatchGroup,
        drawOrderGroup: DrawOrderGroup,
        mover: PreparedMoverModels,
        label: String,
        resolveTexture: (PaintTexture, Boolean) -> TextureResource?,
        resolveSampler: (PaintTexture) -> MaterialTextureSampler?,
    ) {
        enqueueInstancedBatch(
            queue = queue,
            group = group,
            drawOrderGroup = drawOrderGroup,
            kind = mover.kind,
            items = mover.items,
            models = mover.models,
            label = label,
            resolveTexture = resolveTexture,
            resolveSampler = resolveSampler,
        )
    }

    /** Shared GPU instancing builder using [MeshInstancesResource] + `ModelComponent.meshInstances`. */
    fun enqueueInstancedBatch(
        queue: MutableList<UploadTask>,
        group: BatchGroup,
        drawOrderGroup: DrawOrderGroup,
        kind: WorldKind,
        items: List<WorldItem>,
        models: PreparedBatchModels,
        label: String,
        resolveTexture: (PaintTexture, Boolean) -> TextureResource?,
        resolveSampler: (PaintTexture) -> MaterialTextureSampler?,
    ) {
        if (items.isEmpty()) return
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
            val instances = MeshInstancesResource.create("${label}_inst").also {
                group.meshInstances += it
            }
            for ((idx, item) in items.withIndex()) {
                val pos = Vector3(item.x, item.y, item.z)
                val yawDeg = item.yaw * 180f / Math.PI.toFloat()
                val sc = Vector3(item.scale, item.scale, item.scale)
                instances.add(
                    MeshInstancesResource.Instance(
                        id = idx.toString(),
                        transform = Transform(pos, EulerAngles(0f, yawDeg, 0f), sc),
                    ),
                )
            }
            val inkEnt = ModelEntity(ir, inkMat).apply {
                setName("${label}_InkInstanced")
                components[OpacityControllerComponent::class.java] = OpacityControllerComponent(1f)
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, models.order)
                components[ModelComponent::class.java]?.meshInstances = instances
            }
            val colEnt = ModelEntity(cr, colMat).apply {
                setName("${label}_ColInstanced")
                components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, models.order + 1)
                components[ModelComponent::class.java]?.apply {
                    meshInstances = instances
                    isVisible = false
                }
            }
            group.rootEntity.addChild(inkEnt)
            group.rootEntity.addChild(colEnt)
            group.entities += inkEnt
            group.entities += colEnt
            group.instancedBatches += MountedInstancedBatch(
                kind = kind,
                items = items,
                instances = instances,
                inkEntity = inkEnt,
                colorEntity = colEnt,
                inkMat = inkMat,
                colorMat = colMat,
                trianglesPerInstance = batch.triangles,
            )
        }
    }

    /**
     * Crossfades one batch pair between ink (`k = 0f`) and full colour (`k = 1f`),
     * multiplied by global [worldOpacity] for smooth room-to-world fade.
     */
    fun applyBloom(batch: MountedBatch, k: Float, worldOpacity: Float) {
        val w = worldOpacity.coerceIn(0f, 1f)
        val opaqueEnt = batch.colorOpaqueEntity
        if (w <= 0.005f) {
            batch.inkEntity.components[ModelComponent::class.java]?.isVisible = false
            batch.colorEntity.components[ModelComponent::class.java]?.isVisible = false
            opaqueEnt?.components?.get(ModelComponent::class.java)?.isVisible = false
            return
        }
        val c = k.coerceIn(0f, 1f)
        when {
            c <= 0.005f -> {
                batch.inkMat.setOpacity(w)
                batch.inkEntity.components[ModelComponent::class.java]?.isVisible = true
                batch.inkEntity.components[OpacityControllerComponent::class.java]?.opacity = w
                batch.colorEntity.components[ModelComponent::class.java]?.isVisible = false
                opaqueEnt?.components?.get(ModelComponent::class.java)?.isVisible = false
            }
            c >= 0.995f && w >= 0.995f && opaqueEnt != null -> {
                // Full colour & full opacity: switch to single opaque depth-writing colour mesh (1x tris/draws).
                batch.inkEntity.components[ModelComponent::class.java]?.isVisible = false
                batch.colorEntity.components[ModelComponent::class.java]?.isVisible = false
                opaqueEnt.components[ModelComponent::class.java]?.isVisible = true
            }
            c >= 0.995f && batch.transparent -> {
                batch.inkEntity.components[ModelComponent::class.java]?.isVisible = false
                opaqueEnt?.components?.get(ModelComponent::class.java)?.isVisible = false
                batch.colorMat.setOpacity(w)
                batch.colorEntity.components[ModelComponent::class.java]?.isVisible = true
                batch.colorEntity.components[OpacityControllerComponent::class.java]?.opacity = w
            }
            else -> {
                // Crossfade (or returning while fading): keep opaque ink depth-writing base under transparent colour.
                opaqueEnt?.components?.get(ModelComponent::class.java)?.isVisible = false
                batch.inkMat.setOpacity(w)
                batch.inkEntity.components[ModelComponent::class.java]?.isVisible = true
                batch.inkEntity.components[OpacityControllerComponent::class.java]?.opacity = w
                batch.colorMat.setOpacity(c * w)
                batch.colorEntity.components[ModelComponent::class.java]?.isVisible = true
                batch.colorEntity.components[OpacityControllerComponent::class.java]?.opacity = c * w
            }
        }
    }

    fun applyMoverBloom(inst: MountedInstancedBatch, k: Float, worldOpacity: Float) {
        val w = worldOpacity.coerceIn(0f, 1f)
        val c = k.coerceIn(0f, 1f)
        val showInk = w > 0.005f && c < 0.995f
        val showCol = w > 0.005f && c > 0.005f
        inst.inkMat.setOpacity(if (showInk) w else 0f)
        inst.inkEntity.components[ModelComponent::class.java]?.isVisible = showInk
        inst.inkEntity.components[OpacityControllerComponent::class.java]?.opacity = if (showInk) w else 0f
        inst.colorMat.setOpacity(if (showCol) c * w else 0f)
        inst.colorEntity.components[ModelComponent::class.java]?.isVisible = showCol
        inst.colorEntity.components[OpacityControllerComponent::class.java]?.opacity = if (showCol) c * w else 0f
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
