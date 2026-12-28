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
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshInstancesResource
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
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

/** Background-prepared bounds & metadata for one [PaintedBatch], uploaded directly via `RawMesh`. */
class PreparedBatchModels(
    val batch: PaintedBatch,
    val bounds: BoundingBox,
    val order: Int,
    /** True when vertex buffer slot 0 (`POSITION`) must stay mutable for runtime [PartRig] skinning (IW-35). */
    val isDynamic: Boolean = false,
) {
    private val inkMeshRef = java.util.concurrent.atomic.AtomicReference<MeshResource?>(null)
    private val colorMeshRef = java.util.concurrent.atomic.AtomicReference<MeshResource?>(null)

    /** Uploads both ink and colour `RawMesh` buffers off the main thread and promotes them to global until mounted. */
    fun preupload(name: String, checkCancel: () -> Unit) {
        checkCancel()
        val ink = uploadGlobal(isInk = true, "${name}_ink")
        inkMeshRef.getAndSet(ink)?.close()
        checkCancel()
        val col = uploadGlobal(isInk = false, "${name}_col")
        colorMeshRef.getAndSet(col)?.close()
    }

    private fun uploadGlobal(isInk: Boolean, name: String): MeshResource {
        val mesh = PaintedBatchRenderer.uploadBatchRawMesh(this, isInk, name)
        try {
            mesh.toGlobal()
        } catch (t: Throwable) {
            mesh.close()
            throw t
        }
        return mesh
    }

    /**
     * Uploads only the colour `RawMesh` buffer and promotes it to global. For single-pass layers (the sea light) that
     * draw one colour and never an ink pass, so no second mesh is made or owned.
     */
    fun preuploadColorOnly(name: String, checkCancel: () -> Unit) {
        checkCancel()
        val col = uploadGlobal(isInk = false, "${name}_col")
        colorMeshRef.getAndSet(col)?.close()
    }

    fun takeInkMesh(): MeshResource? = inkMeshRef.getAndSet(null)
    fun takeColorMesh(): MeshResource? = colorMeshRef.getAndSet(null)

    fun closeMeshes() {
        inkMeshRef.getAndSet(null)?.close()
        colorMeshRef.getAndSet(null)?.close()
    }

    /** Converts to boxed [MeshModel] only for tiny non-batch SDK callers (`InkDrops`, `PetalEmitter`). */
    fun toMeshData(isInk: Boolean): PreparedMeshData {
        val vc = batch.positions.size / 3
        val srcColors = if (isInk) batch.inkColors else batch.colors
        val pos = ArrayList<Vector3>(vc)
        val uv = ArrayList<Vector2>(vc)
        val col = ArrayList<Color4>(vc)
        for (i in 0 until vc) {
            pos.add(Vector3(batch.positions[i * 3], batch.positions[i * 3 + 1], batch.positions[i * 3 + 2]))
            uv.add(Vector2(batch.uvs[i * 2], batch.uvs[i * 2 + 1]))
            col.add(Color4(srcColors[i * 4], srcColors[i * 4 + 1], srcColors[i * 4 + 2], srcColors[i * 4 + 3]))
        }
        val indices = ArrayList<Int>(batch.indices.size)
        for (idx in batch.indices) indices.add(idx)
        return PreparedMeshData(MeshModel(positions = pos, triangleIndices = indices, normals = null, uv0 = uv, colors = col), bounds)
    }
}

/** Background-prepared shared mover mesh + instance list. */
class PreparedMoverModels(
    val kind: WorldKind,
    val items: List<WorldItem>,
    val models: PreparedBatchModels,
    /** Set for schools under water, see [MoverAnimator.schoolTurns]. */
    val turns: FloatArray?,
    internal val nearOutline: PreparedBatchModels? = null,
)

/** Live GPU resources belonging to one mounted static batch pair (ink + colour + optional opaque colour). */
class MountedBatch(
    val layer: PaintLayer,
    val texture: PaintTexture,
    val inkEntity: Entity,
    val colorEntity: Entity,
    val colorOpaqueEntity: Entity?,
    val inkMat: UnlitMaterial,
    val colorMat: UnlitMaterial,
    val colorOpaqueMat: UnlitMaterial?,
    val transparent: Boolean,
    val triangles: Int,
    /** Optional per-batch bloom window override (e.g. top-down azurite strata on ridges, IW-82). */
    val bloomWindow: Pair<Float, Float>? = null,
)

/**
 * Generic GPU-instanced entity trio sharing one [MeshInstancesResource] across any list of
 * [InstancePose]s (supports `PaintedMover`, `PaintedField` meadows, and fish schools alike).
 */
class MountedInstancedBatch(
    val label: String,
    val layer: PaintLayer,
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
    val bloomWindow: Pair<Float, Float> = MeadowMount.MOVER_BLOOM_WINDOW,
) {
    val totalTriangles: Int get() = trianglesPerInstance * count
}

/** Pairs a mover kind and its base poses with the generic [MountedInstancedBatch] used to draw it. */
class MountedMover(
    val kind: WorldKind,
    val basePoses: List<InstancePose>,
    val instanced: MountedInstancedBatch,
    val turns: FloatArray?,
) {
    internal val frames = MoverFrames(basePoses, kind.schooling)
}

/** Last applied local transform for one entity or a trio whose transforms move together. */
internal class MountedTransform {
    private val changes = TransformChanges()

    fun apply(
        entity: Entity, color: Entity? = null, opaque: Entity? = null,
        x: Float = 0f, y: Float = 0f, z: Float = 0f,
        pitch: Float = 0f, yaw: Float = 0f, roll: Float = 0f,
        sx: Float = 1f, sy: Float = 1f, sz: Float = 1f,
    ) {
        val move = changes.position(x, y, z)
        val turn = changes.rotation(pitch, yaw, roll)
        val resize = changes.scale(sx, sy, sz)
        if (!move && !turn && !resize) return
        val position = if (move) Vector3(x, y, z) else null
        val angles = if (turn) EulerAngles(pitch, yaw, roll) else null
        val scale = if (resize) Vector3(sx, sy, sz) else null
        fun write(target: Entity) {
            target.components[TransformComponent::class.java]?.apply {
                if (position != null) setPosition(position)
                if (angles != null) setEulerAngles(angles)
                if (scale != null) setScaleVector(scale)
            }
        }
        write(entity)
        if (color != null) write(color)
        if (opaque != null) write(opaque)
    }
}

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
 * - Computes bounds off the main thread via [prepareModels] without boxing vertex arrays.
 * - Uploads at most ONE [MeshResource.createWithRawMesh] per [UploadTask], writing primitive arrays
 *   directly into native buffers (no `MeshModel` adapter copy on the calling thread).
 * - Per `docs/paint-design.md`, `PaintTexture.SKIN` binds `GRAIN` for the ink pass (no skin
 *   pattern in ink mode) and `SKIN` for the colour pass.
 */
object PaintedBatchRenderer {

    /**
     * Wraps a boxed [PreparedMeshData] as a [PreparedBatchModels] so single-pass meshes (the sea light) reuse the exact
     * `RawMesh` upload path of the batches. Colours are copied unchanged; UVs default to zero when the model has none,
     * which the sea shafts never sample. No ink colours: only [PreparedBatchModels.preuploadColorOnly] is used.
     */
    fun fromMeshData(data: PreparedMeshData, order: Int = 0): PreparedBatchModels {
        val m = data.model
        val vc = m.positions.size
        val positions = FloatArray(vc * 3)
        for (i in 0 until vc) {
            val p = m.positions[i]
            positions[i * 3] = p.x; positions[i * 3 + 1] = p.y; positions[i * 3 + 2] = p.z
        }
        val uvs = FloatArray(vc * 2)
        m.uv0?.let { uv -> for (i in 0 until vc) { uvs[i * 2] = uv[i].x; uvs[i * 2 + 1] = uv[i].y } }
        val colorList = m.colors
        val colors = FloatArray(vc * 4)
        if (colorList != null) for (i in 0 until vc) {
            val c = colorList[i]
            colors[i * 4] = c.red; colors[i * 4 + 1] = c.green; colors[i * 4 + 2] = c.blue; colors[i * 4 + 3] = c.alpha
        }
        val indices = IntArray(m.triangleIndices.size) { m.triangleIndices[it] }
        val batch = PaintedBatch(
            texture = PaintTexture.SOLID,
            layer = PaintLayer.SCULPTURE,
            positions = positions,
            uvs = uvs,
            colors = colors,
            inkColors = FloatArray(0),
            indices = indices,
            transparent = true,
        )
        return PreparedBatchModels(batch, data.bounds, order)
    }

    /** Computes bounding box off the main thread; raw arrays stay unboxed for `RawMesh` upload. */
    fun prepareModels(batch: PaintedBatch, order: Int): PreparedBatchModels {
        val vc = batch.positions.size / 3
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (i in 0 until vc) {
            val x = batch.positions[i * 3]
            val y = batch.positions[i * 3 + 1]
            val z = batch.positions[i * 3 + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }
        return PreparedBatchModels(
            batch = batch,
            bounds = makeBounds(minX, minY, minZ, maxX, maxY, maxZ),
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

    /** Uploads a static [PaintedBatch] directly from primitive arrays via `RawMesh` with zero object boxing. */
    fun uploadBatchRawMesh(prepared: PreparedBatchModels, isInk: Boolean, name: String): MeshResource {
        val batch = prepared.batch
        val vc = batch.positions.size / 3
        val ic = batch.indices.size
        val useShort = vc <= 65536
        val colors = if (isInk) batch.inkColors else batch.colors
        val desc = RawMeshDescriptorBuilder().use { builder ->
            builder
                .streamLayout(RawMeshStreamLayout(bufferSlot = 0, stride = 12))
                .streamLayout(RawMeshStreamLayout(bufferSlot = 1, stride = 8))
                .streamLayout(RawMeshStreamLayout(bufferSlot = 2, stride = 16))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, streamLayoutIndex = 0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0, MeshVertexAttributeType.FLOAT2, streamLayoutIndex = 1))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.FLOAT4, streamLayoutIndex = 2))
                .vertexCount(vc)
                .indexCount(ic)
                .indexType(if (useShort) MeshIndexSizeType.UNSIGNED_SHORT else MeshIndexSizeType.UNSIGNED_INT)
                .isDynamic(prepared.isDynamic)
                .boundingBox(prepared.bounds)
                .addSubMesh(0, ic, 0, "main", PrimitiveType.TRIANGLES)
                .build()
        }
        return desc.use { d ->
            RawMesh.create(d).use { raw ->
                check(raw.populateVertexBuffer(0) { buf -> buf.asFloatBuffer().put(batch.positions); true })
                check(raw.populateVertexBuffer(1) { buf -> buf.asFloatBuffer().put(batch.uvs); true })
                check(raw.populateVertexBuffer(2) { buf -> buf.asFloatBuffer().put(colors); true })
                check(
                    raw.populateIndicesBuffer { buf ->
                        if (useShort) {
                            val sb = buf.asShortBuffer()
                            val idx = batch.indices
                            for (i in idx.indices) sb.put(i, idx[i].toShort())
                        } else {
                            buf.asIntBuffer().put(batch.indices)
                        }
                        true
                    },
                )
                MeshResource.createWithRawMesh(raw, name)
            }
        }
    }

    private class MountedTrio(
        val inkEntity: Entity,
        val colorEntity: Entity,
        val colorOpaqueEntity: Entity?,
        val inkMat: UnlitMaterial,
        val colorMat: UnlitMaterial,
        val colorOpaqueMat: UnlitMaterial?,
        val instances: MeshInstancesResource?,
    )

    /** Shared upload + material + entity-trio mounting helper used by both static and instanced paths. */
    private fun enqueueTrio(
        queue: MutableList<UploadTask>,
        group: BatchGroup,
        drawOrderGroup: DrawOrderGroup,
        prepared: PreparedBatchModels,
        label: String,
        parent: Entity,
        poses: List<InstancePose>?,
        resolveTexture: (PaintTexture, Boolean) -> TextureResource?,
        resolveSampler: (PaintTexture) -> MaterialTextureSampler?,
        onMounted: (MountedTrio) -> Unit,
    ) {
        val batch = prepared.batch
        val culling = if (batch.twoSided) MaterialCullingMode.NONE else MaterialCullingMode.BACK
        val inkBlending = if (batch.transparent) BlendingMode.TRANSPARENT else BlendingMode.OPAQUE
        val inkDepthWrite = !batch.transparent
        // Colour pass crossfades smoothly ON TOP of the ink pass at order + 1 with zero z-fighting.
        val colBlending = BlendingMode.TRANSPARENT
        val colDepthWrite = false
        val suffix = if (poses != null) "Instanced" else ""

        var inkMeshRes: MeshResource? = null
        var colorMeshRes: MeshResource? = null

        val preInk = prepared.takeInkMesh()
        if (preInk != null) {
            inkMeshRes = preInk.also { group.meshes += it }
        } else {
            queue += UploadTask("${label}_ink_t${batch.triangles}") {
                inkMeshRes = uploadBatchRawMesh(prepared, isInk = true, "${label}_ink").also { group.meshes += it }
            }
        }
        val preCol = prepared.takeColorMesh()
        if (preCol != null) {
            colorMeshRes = preCol.also { group.meshes += it }
        } else {
            queue += UploadTask("${label}_col_t${batch.triangles}") {
                colorMeshRes = uploadBatchRawMesh(prepared, isInk = false, "${label}_col").also { group.meshes += it }
            }
        }
        var instances: MeshInstancesResource? = null
        if (!poses.isNullOrEmpty()) {
            // SDK recommends batch create over calling add() repeatedly in a loop.
            queue += UploadTask("${label}_inst_n${poses.size}") {
                val copies = List(poses.size) { i -> MeshInstancesResource.Instance(id = i.toString(), transform = poses[i].toTransform()) }
                instances = MeshInstancesResource.create("${label}_inst", copies).also { group.meshInstances += it }
            }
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
                setName("${label}_Ink$suffix")
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, prepared.order)
                if (instances != null) components[ModelComponent::class.java]?.meshInstances = instances
            }
            val colEnt = ModelEntity(cm, colorMat).apply {
                setName("${label}_Color$suffix")
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, prepared.order + 1)
                components[ModelComponent::class.java]?.apply {
                    if (instances != null) meshInstances = instances
                    isVisible = false
                }
            }
            val colOpaqueEnt = colorOpaqueMat?.let { opaqueMat ->
                ModelEntity(cm, opaqueMat).apply {
                    setName("${label}_ColorOpaque$suffix")
                    components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, prepared.order)
                    components[ModelComponent::class.java]?.apply {
                        if (instances != null) meshInstances = instances
                        isVisible = false
                    }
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
            onMounted(MountedTrio(inkEnt, colEnt, colOpaqueEnt, inkMat, colorMat, colorOpaqueMat, instances))
        }
    }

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
        bloomWindow: Pair<Float, Float>? = null,
    ) {
        val batch = prepared.batch
        enqueueTrio(queue, group, drawOrderGroup, prepared, label, parent, poses = null, resolveTexture, resolveSampler) { trio ->
            group.batches += MountedBatch(
                layer = batch.layer,
                texture = batch.texture,
                inkEntity = trio.inkEntity,
                colorEntity = trio.colorEntity,
                colorOpaqueEntity = trio.colorOpaqueEntity,
                inkMat = trio.inkMat,
                colorMat = trio.colorMat,
                colorOpaqueMat = trio.colorOpaqueMat,
                transparent = batch.transparent,
                triangles = batch.triangles,
                bloomWindow = bloomWindow,
            )
        }
    }

    /**
     * Partitions a [PaintLayer.RIDGES] batch into 3 vertical strata (`TOP`, `MID`, `FOOT`) by triangle height
     * without duplicating vertices or changing any painted colours, so azurite washes down from the crest (IW-82).
     */
    fun splitRidgeStrata(batch: PaintedBatch): List<Pair<PaintedBatch, Pair<Float, Float>>> {
        val pos = batch.positions
        val idx = batch.indices
        if (idx.size < 9) return listOf(batch to Metamorphosis.ridgeStratumWindow(Metamorphosis.RidgeStratum.MID))
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in 1 until pos.size step 3) {
            val y = pos[i]
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        val span = (maxY - minY).coerceAtLeast(0.1f)
        val buckets = Array(Metamorphosis.RidgeStratum.entries.size) { ArrayList<Int>(idx.size / 3) }
        var t = 0
        while (t + 2 < idx.size) {
            val a = idx[t]; val b = idx[t + 1]; val c = idx[t + 2]
            val avgY = (pos[a * 3 + 1] + pos[b * 3 + 1] + pos[c * 3 + 1]) / 3f
            val stratum = Metamorphosis.RidgeStratum.of((avgY - minY) / span)
            val list = buckets[stratum.ordinal]
            list += a; list += b; list += c
            t += 3
        }
        val out = ArrayList<Pair<PaintedBatch, Pair<Float, Float>>>(3)
        for (s in Metamorphosis.RidgeStratum.entries) {
            val tris = buckets[s.ordinal]
            if (tris.isEmpty()) continue
            val sliced = PaintedBatch(
                texture = batch.texture,
                layer = batch.layer,
                transparent = batch.transparent,
                positions = batch.positions,
                uvs = batch.uvs,
                colors = batch.colors,
                inkColors = batch.inkColors,
                indices = tris.toIntArray(),
                twoSided = batch.twoSided,
                subject = batch.subject,
                sways = batch.sways,
            )
            out += sliced to Metamorphosis.ridgeStratumWindow(s)
        }
        return if (out.isEmpty()) listOf(batch to Metamorphosis.ridgeStratumWindow(Metamorphosis.RidgeStratum.MID)) else out
    }

    /**
     * Partitions a static [PaintLayer.MIDDLE] or [PaintLayer.NEAR] batch into 3 radial distance bands
     * (`< 12 m`, `12..26 m`, `>= 26 m`) by index only (zero extra vertices/triangles), so trees, rocks,
     * bridges, and houses catch colour right as the wet-edge wave reaches them (IW-85).
     */
    fun splitByRadius(batch: PaintedBatch): List<Pair<PaintedBatch, Pair<Float, Float>>> {
        val pos = batch.positions
        val idx = batch.indices
        if (idx.size < 18) return listOf(batch to MeadowMount.bloomWindowFor(batch.layer))
        val buckets = Array(3) { ArrayList<Int>(idx.size / 3) }
        var t = 0
        while (t + 2 < idx.size) {
            val a = idx[t]; val b = idx[t + 1]; val c = idx[t + 2]
            val avgX = (pos[a * 3] + pos[b * 3] + pos[c * 3]) / 3f
            val avgZ = (pos[a * 3 + 2] + pos[b * 3 + 2] + pos[c * 3 + 2]) / 3f
            val r = kotlin.math.hypot(avgX, avgZ)
            val band = if (r < 12f) 0 else if (r < 26f) 1 else 2
            val list = buckets[band]
            list += a; list += b; list += c
            t += 3
        }
        val windows = arrayOf(
            Metamorphosis.waveWindowForRadius(6f),
            Metamorphosis.waveWindowForRadius(18f),
            Metamorphosis.waveWindowForRadius(38f),
        )
        val out = ArrayList<Pair<PaintedBatch, Pair<Float, Float>>>(3)
        for (band in 0..2) {
            val tris = buckets[band]
            if (tris.isEmpty()) continue
            val sliced = PaintedBatch(
                texture = batch.texture,
                layer = batch.layer,
                transparent = batch.transparent,
                positions = batch.positions,
                uvs = batch.uvs,
                colors = batch.colors,
                inkColors = batch.inkColors,
                indices = tris.toIntArray(),
                twoSided = batch.twoSided,
                subject = batch.subject,
                sways = batch.sways,
            )
            out += sliced to windows[band]
        }
        return if (out.isEmpty()) listOf(batch to MeadowMount.bloomWindowFor(batch.layer)) else out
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
            group.movers += MountedMover(mover.kind, poses, mounted, mover.turns)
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
        bloomWindow: Pair<Float, Float> = MeadowMount.MOVER_BLOOM_WINDOW,
        parent: Entity = group.rootEntity,
        onMounted: ((MountedInstancedBatch) -> Unit)? = null,
    ) {
        if (poses.isEmpty()) return
        val batch = models.batch
        enqueueTrio(queue, group, drawOrderGroup, models, label, parent, poses, resolveTexture, resolveSampler) { trio ->
            val mounted = MountedInstancedBatch(
                label = label,
                layer = batch.layer,
                count = poses.size,
                instances = trio.instances!!,
                inkEntity = trio.inkEntity,
                colorEntity = trio.colorEntity,
                colorOpaqueEntity = trio.colorOpaqueEntity,
                inkMat = trio.inkMat,
                colorMat = trio.colorMat,
                colorOpaqueMat = trio.colorOpaqueMat,
                transparent = batch.transparent,
                trianglesPerInstance = batch.triangles,
                bloomWindow = bloomWindow,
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
        val plan = Metamorphosis.fadePlan(transparent, c, w)
        // PICO 6.3 SDK ignores opacity on BlendingMode.OPAQUE, so switch solids to TRANSPARENT when fading (IW-85).
        if (!transparent) {
            inkMat.setBlendingMode(if (plan.inkUseOpaque) BlendingMode.OPAQUE else BlendingMode.TRANSPARENT)
            inkMat.setDepthWrite(plan.inkDepthWrite)
            colorMat.setDepthWrite(plan.colorDepthWrite)
        }
        when {
            c <= 0.005f -> {
                inkMat.setOpacity(w)
                inkEntity.components[ModelComponent::class.java]?.isVisible = true
                colorEntity.components[ModelComponent::class.java]?.isVisible = false
                colorOpaqueEntity?.components?.get(ModelComponent::class.java)?.isVisible = false
            }
            plan.colorUseOpaqueEntity && colorOpaqueEntity != null -> {
                inkEntity.components[ModelComponent::class.java]?.isVisible = false
                colorEntity.components[ModelComponent::class.java]?.isVisible = false
                colorOpaqueEntity.components[ModelComponent::class.java]?.isVisible = true
            }
            c >= 0.995f -> {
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
        onTask: ((label: String, dtMs: Long) -> Unit)? = null,
    ): Pair<Long, String> = drainTasksWithinBudget(
        queue = queue,
        budgetMs = budgetMs,
        currentMaxMs = currentMaxMs,
        currentSlowest = currentSlowest,
        clockMs = SystemClock::elapsedRealtime,
        onTask = onTask,
    )
}
