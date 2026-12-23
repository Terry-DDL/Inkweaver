package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.content.smoothstep
import dev.inkweaver.app.form.Ground

/**
 * One world on the stage with everything that belongs only to it. It is mounted, shown and released on its own. What all
 * worlds share, such as sky and ground, stays in [SharedEnvironment].
 */
internal class MountedWorld(
    private val environment: SharedEnvironment,
    private val drawOrderGroup: DrawOrderGroup,
    origin: Vector3,
    val ground: Ground,
) {
    private class Reflection(val ink: Entity, val inkMat: UnlitMaterial, val color: Entity, val colorMat: UnlitMaterial, val triangles: Int)

    private val group = BatchGroup("KitWorld").also { PaintedBatchRenderer.setTransform(it.rootEntity, pos = origin) }
    private val swellRoot = Entity().apply {
        setName("SculptureSwellRoot")
        PaintedBatchRenderer.setTransform(this, scale = Vector3(1f, 1f, FLAT))
    }.also { group.rootEntity.addChild(it) }
    private var skin: TextureResource? = null
    private var reflection: Reflection? = null
    private var petals: PetalEmitter? = null

    val root: Entity get() = group.rootEntity

    /** Adds the upload of [prepared]. [nearGround] adds that of its near ground, at the place in the order where it belongs. */
    fun enqueue(queue: ArrayDeque<UploadTask>, prepared: PreparedKitScene, nearGround: () -> Unit) {
        prepared.skinBitmap?.let { bmp ->
            queue += UploadTask("tex_skin_c") { skin = WorldTextures.uploadBitmap(bmp, "inkweaver_skin_c", global = true) }
        }
        val texture: (PaintTexture, Boolean) -> TextureResource? = { pt, isInk -> environment.resolveTexture(pt, isInk, skin) }
        val sampler: (PaintTexture) -> MaterialTextureSampler? = environment::resolveSampler
        val mounts = ArrayList<Pair<PaintLayer, () -> Unit>>()
        prepared.shadows?.let { shd ->
            mounts += PaintLayer.SCULPTURE to { PaintedBatchRenderer.enqueueBatch(queue, group, drawOrderGroup, shd, "shd", root, texture, sampler) }
        }
        mounts += PaintLayer.SCULPTURE to nearGround
        for ((idx, fld) in prepared.fields.withIndex()) {
            mounts += fld.layer to { MeadowMount.enqueueField(queue, group, drawOrderGroup, fld, "fld_$idx", texture, sampler) }
        }
        for ((idx, pm) in prepared.batches.withIndex()) {
            val parent = if (pm.batch.layer == PaintLayer.SCULPTURE) swellRoot else root
            mounts += pm.batch.layer to { PaintedBatchRenderer.enqueueBatch(queue, group, drawOrderGroup, pm, "b_$idx", parent, texture, sampler) }
        }
        for ((idx, mv) in prepared.movers.withIndex()) {
            mounts += mv.models.batch.layer to { PaintedBatchRenderer.enqueueMover(queue, group, drawOrderGroup, mv, "mv_$idx", texture, sampler) }
        }
        for ((_, enqueue) in MeadowMount.nearestFirst(mounts) { it.first }) enqueue()
        prepared.petals?.let { pet -> PetalEmitter.enqueue(queue, group, pet) { petals = it } }
        if (prepared.reflColorData != null && prepared.reflInkData != null) enqueueReflection(queue, prepared.reflInkData, prepared.reflColorData)
    }

    private fun enqueueReflection(queue: ArrayDeque<UploadTask>, inkData: PreparedMeshData, colorData: PreparedMeshData) {
        var inkMesh: MeshResource? = null
        var colorMesh: MeshResource? = null
        queue += UploadTask("refl_ink") { inkMesh = PaintedBatchRenderer.uploadMesh(inkData, "inkweaver_refl_i").also { group.meshes += it } }
        queue += UploadTask("refl_col") { colorMesh = PaintedBatchRenderer.uploadMesh(colorData, "inkweaver_refl_c").also { group.meshes += it } }
        queue += UploadTask("refl_mount") {
            val (ink, inkMat) = mirrored(inkMesh ?: return@UploadTask, "ReflInk", EnvironmentOrder.REFLECTION_INK)
            val (color, colorMat) = mirrored(colorMesh ?: return@UploadTask, "ReflCol", EnvironmentOrder.REFLECTION_COLOR)
            reflection = Reflection(ink, inkMat, color, colorMat, colorData.model.triangleIndices.size / 3)
        }
    }

    private fun mirrored(mesh: MeshResource, name: String, order: Int): Pair<Entity, UnlitMaterial> {
        val material = PaintedBatchRenderer.makeMaterial(null, null, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f).also { group.materials += it }
        val entity = ModelEntity(mesh, material).apply {
            setName(name)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, order)
        }
        swellRoot.addChild(entity)
        group.entities += entity
        return entity to material
    }

    /** [FLAT] is the drawing on its plane, 1 the full body. */
    fun swell(scaleZ: Float) = PaintedBatchRenderer.setTransform(swellRoot, scale = Vector3(1f, 1f, scaleZ.coerceIn(FLAT, 1f)))

    /** Ink at [p] = 0, all colours at 1. */
    fun apply(p: Float, w: Float) {
        reflection?.let { r ->
            val k = smoothstep(0.02f, 0.28f, p)
            r.ink.components[ModelComponent::class.java]?.isVisible = k < 0.995f && w > 0.005f
            r.inkMat.setOpacity(if (k < 0.995f) w else 0f)
            r.color.components[ModelComponent::class.java]?.isVisible = k > 0.005f && w > 0.005f
            r.colorMat.setOpacity(if (k > 0.005f) k * w else 0f)
        }
        for (b in group.batches) {
            val (a, z) = MeadowMount.bloomWindowFor(b.layer)
            PaintedBatchRenderer.applyBloom(b, smoothstep(a, z, p), w)
        }
        for (b in group.instancedBatches) {
            val (a, z) = b.bloomWindow
            PaintedBatchRenderer.applyInstancedBloom(b, smoothstep(a, z, p), w)
        }
        letPetalsFall(p >= 0.995f && w >= 0.995f)
    }

    fun letPetalsFall(fall: Boolean) {
        petals?.setEmitting(fall)
    }

    fun accumulateDrawn(addIfVisible: (Entity?, Int) -> Unit) {
        reflection?.let { r -> addIfVisible(r.ink, r.triangles); addIfVisible(r.color, r.triangles) }
        for (b in group.batches) for (e in listOf(b.inkEntity, b.colorEntity, b.colorOpaqueEntity)) addIfVisible(e, b.triangles)
        for (b in group.instancedBatches) for (e in listOf(b.inkEntity, b.colorEntity, b.colorOpaqueEntity)) addIfVisible(e, b.totalTriangles)
    }

    fun animate(timeSec: Float) {
        for (mover in group.movers) for ((idx, base) in mover.basePoses.withIndex()) {
            mover.instanced.instances.update(idx.toString(), MoverAnimator.computePose(mover.kind, base, idx, timeSec).toTransform())
        }
    }

    fun release() {
        letPetalsFall(false)
        petals = null
        reflection = null
        group.release()
        skin?.close()
        skin = null
    }

    companion object {
        /** The depth of a drawing that still lies on its plane. */
        const val FLAT = 0.04f
    }
}
