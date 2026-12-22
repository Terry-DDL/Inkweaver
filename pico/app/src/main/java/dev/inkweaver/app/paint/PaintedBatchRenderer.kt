package dev.inkweaver.app.paint

import android.os.SystemClock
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
    val baseOrder: Int,
)

/** Live GPU resources belonging to one mounted batch pair (ink + full colour). */
class MountedBatch(
    val layer: PaintLayer,
    val inkEntity: Entity,
    val colorEntity: Entity,
    val inkMat: UnlitMaterial,
    val colorMat: UnlitMaterial,
    val transparent: Boolean,
    val triangles: Int,
)

/** Group of mounted batches that can be updated and released together without leaking. */
class BatchGroup(val name: String) {
    val batches = ArrayList<MountedBatch>()
    val entities = ArrayList<Entity>()
    val meshes = ArrayList<MeshResource>()
    val materials = ArrayList<UnlitMaterial>()
    val rootEntity = Entity().apply { setName("Group_$name") }

    val totalTriangles: Int get() = batches.sumOf { it.triangles }

    fun release() {
        materials.forEach { it.close() }
        materials.clear()
        meshes.forEach { it.close() }
        meshes.clear()
        batches.clear()
        entities.clear()
        rootEntity.destroy(true)
    }
}

/** Single-mesh main-thread upload step. */
class UploadTask(val label: String, val run: () -> Unit)

/**
 * Single SDK renderer for [PaintedBatch].
 *
 * - Builds boxed [MeshModel] arrays strictly OFF the main thread via [prepareModels].
 * - Uploads at most ONE [MeshResource.createWithMeshModel] per [UploadTask] so main-thread
 *   blocks stay well under 100 ms.
 * - Handles ink/colour crossfades, transparency, culling, draw ordering, and clean release.
 */
object PaintedBatchRenderer {

    /** Populates [MeshModel] instances and bounds on a background thread (never call SDK create here). */
    fun prepareModels(batch: PaintedBatch, baseOrder: Int): PreparedBatchModels {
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
        val colorModel = MeshModel(positions = pos, triangleIndices = indices, normals = null, uv0 = uv, colors = col)
        val inkModel = MeshModel(positions = pos, triangleIndices = indices, normals = null, uv0 = uv, colors = ink)
        return PreparedBatchModels(
            batch = batch,
            colorData = PreparedMeshData(colorModel, bounds),
            inkData = PreparedMeshData(inkModel, bounds),
            baseOrder = baseOrder,
        )
    }

    /** Populates a single [PreparedMeshData] from a [PaintedMesh] off the main thread. */
    fun prepareSingleMeshModel(mesh: PaintedMesh, includeColors: Boolean): PreparedMeshData {
        val vc = mesh.vertexCount
        val pos = ArrayList<Vector3>(vc)
        val uv = ArrayList<Vector2>(vc)
        val col = if (includeColors && mesh.colors != null) ArrayList<Color4>(vc) else null
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (i in 0 until vc) {
            val x = mesh.positions[i * 3]
            val y = mesh.positions[i * 3 + 1]
            val z = mesh.positions[i * 3 + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
            pos.add(Vector3(x, y, z))
            uv.add(Vector2(mesh.uvs[i * 2], mesh.uvs[i * 2 + 1]))
            if (col != null && mesh.colors != null) {
                col.add(
                    Color4(
                        mesh.colors[i * 4],
                        mesh.colors[i * 4 + 1],
                        mesh.colors[i * 4 + 2],
                        mesh.colors[i * 4 + 3],
                    ),
                )
            }
        }
        val indices = ArrayList<Int>(mesh.indices.size)
        for (idx in mesh.indices) indices.add(idx)
        val bounds = makeBounds(minX, minY, minZ, maxX, maxY, maxZ)
        return PreparedMeshData(
            model = MeshModel(positions = pos, triangleIndices = indices, normals = null, uv0 = uv, colors = col),
            bounds = bounds,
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
     * Enqueues 1-mesh-per-task uploads for [prepared] into [group].
     * Texture binding uses [resolveTexture] and [resolveSampler].
     */
    fun enqueueBatch(
        queue: MutableList<UploadTask>,
        group: BatchGroup,
        drawOrderGroup: DrawOrderGroup,
        prepared: PreparedBatchModels,
        label: String,
        resolveTexture: (PaintTexture) -> TextureResource?,
        resolveSampler: (PaintTexture) -> MaterialTextureSampler,
    ) {
        val batch = prepared.batch
        val culling = if (batch.twoSided) MaterialCullingMode.NONE else MaterialCullingMode.BACK
        val blending = if (batch.transparent) BlendingMode.TRANSPARENT else BlendingMode.OPAQUE
        val depthWrite = !batch.transparent
        val sampler = resolveSampler(batch.texture)

        var inkMeshRes: MeshResource? = null
        var colorMeshRes: MeshResource? = null

        queue += UploadTask("${label}_ink") {
            inkMeshRes = uploadMesh(prepared.inkData, "${label}_ink").also {
                group.meshes += it
            }
        }
        queue += UploadTask("${label}_col") {
            colorMeshRes = uploadMesh(prepared.colorData, "${label}_col").also {
                group.meshes += it
            }
        }
        queue += UploadTask("${label}_mount") {
            val im = inkMeshRes ?: return@UploadTask
            val cm = colorMeshRes ?: return@UploadTask
            // Resolve texture lazily at mount time so earlier upload tasks (e.g. dynamic SKIN) are live.
            val tex = resolveTexture(batch.texture)
            val inkMat = makeMaterial(tex, sampler, blending, culling, depthWrite, opacity = 1f).also {
                group.materials += it
            }
            val colorMat = makeMaterial(
                tex, sampler,
                if (batch.transparent) BlendingMode.TRANSPARENT else BlendingMode.OPAQUE,
                culling,
                depthWrite = !batch.transparent,
                opacity = 0f,
            ).also {
                group.materials += it
            }
            val inkEnt = ModelEntity(im, inkMat).apply {
                setName("${label}_Ink")
                components[OpacityControllerComponent::class.java] = OpacityControllerComponent(1f)
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, prepared.baseOrder)
            }
            val colEnt = ModelEntity(cm, colorMat).apply {
                setName("${label}_Color")
                components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, prepared.baseOrder + 1)
                components[ModelComponent::class.java]?.isVisible = false
            }
            group.rootEntity.addChild(inkEnt)
            group.rootEntity.addChild(colEnt)
            group.entities += inkEnt
            group.entities += colEnt
            group.batches += MountedBatch(
                layer = batch.layer,
                inkEntity = inkEnt,
                colorEntity = colEnt,
                inkMat = inkMat,
                colorMat = colorMat,
                transparent = batch.transparent,
                triangles = batch.triangles,
            )
        }
    }

    /**
     * Smoothly crossfades one [MountedBatch] between pure ink (`k = 0f`) and full colour (`k = 1f`).
     */
    fun applyBloom(batch: MountedBatch, k: Float) {
        // Solid opaque batches switch cleanly via an optional depthWrite=false overlay or alpha;
        // keeping colorMat OPAQUE + depthWrite=true guarantees correct depth sorting and contours behind bodies.
        val c = k.coerceIn(0f, 1f)
        when {
            c <= 0.005f -> {
                batch.inkMat.setOpacity(1f)
                batch.inkEntity.components[ModelComponent::class.java]?.isVisible = true
                batch.inkEntity.components[OpacityControllerComponent::class.java]?.opacity = 1f
                batch.colorMat.setOpacity(0f)
                batch.colorEntity.components[ModelComponent::class.java]?.isVisible = false
                batch.colorEntity.components[OpacityControllerComponent::class.java]?.opacity = 0f
            }
            c >= 0.995f -> {
                batch.inkMat.setOpacity(0f)
                batch.inkEntity.components[ModelComponent::class.java]?.isVisible = false
                batch.inkEntity.components[OpacityControllerComponent::class.java]?.opacity = 0f
                batch.colorMat.setOpacity(1f)
                batch.colorEntity.components[ModelComponent::class.java]?.isVisible = true
                batch.colorEntity.components[OpacityControllerComponent::class.java]?.opacity = 1f
            }
            else -> {
                batch.inkMat.setOpacity(1f)
                batch.inkEntity.components[ModelComponent::class.java]?.isVisible = true
                batch.inkEntity.components[OpacityControllerComponent::class.java]?.opacity = 1f
                batch.colorMat.setOpacity(c)
                batch.colorEntity.components[ModelComponent::class.java]?.isVisible = true
                batch.colorEntity.components[OpacityControllerComponent::class.java]?.opacity = c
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
