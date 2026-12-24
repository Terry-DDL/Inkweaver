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
import kotlin.math.sin

/**
 * One world on the stage with everything that belongs only to it. It is mounted, shown and released on its own. What all
 * worlds share, such as sky and ground, stays in [SharedEnvironment].
 */
internal class MountedWorld(
    private val environment: SharedEnvironment,
    private val drawOrderGroup: DrawOrderGroup,
    private val origin: Vector3,
    prepared: PreparedKitScene,
) {
    val ground: Ground = prepared.ground
    val nearGround: NearGroundKey = prepared.nearGround.key

    /** A see-through twin of one solid ink part of the sculpture, for the moment when the drawing dissolves. */
    private class FadingInk(val of: MountedBatch, val entity: Entity, val material: UnlitMaterial)
    private class Reflection(val ink: Entity, val inkMat: UnlitMaterial, val color: Entity, val colorMat: UnlitMaterial, val triangles: Int)

    private val group = BatchGroup("KitWorld").also { PaintedBatchRenderer.setTransform(it.rootEntity, pos = origin) }
    private val swellRoot = Entity().apply {
        setName("SculptureSwellRoot")
        PaintedBatchRenderer.setTransform(this, scale = Vector3(1f, 1f, FLAT))
    }.also { group.rootEntity.addChild(it) }
    /** Each layer of the scenery stands on a root of its own, so that it can sink and rise. */
    private val sceneryRoots = PaintLayer.entries.filter { it != PaintLayer.SCULPTURE }.associateWith { layer ->
        Entity().apply { setName("Scenery_$layer") }.also { group.rootEntity.addChild(it) }
    }
    private val lines = ArrayList<FadingInk>()
    private var moverScale = 1f
    private var skin: TextureResource? = null
    private var reflection: Reflection? = null
    private var petals: PetalEmitter? = null
    private var seaLight: SeaLight? = null
    private val floats = prepared.sea?.floats == true
    private val currents = HashMap<PaintLayer, Current>()

    /** Where the sculpture is: pushed back while it dissolves, and a little up or down while it floats. */
    private var behind = 0f
    private var lift = 0f
    private var sculptureScale = Vector3(1f, 1f, FLAT)

    val root: Entity get() = group.rootEntity

    /** Adds the upload of [prepared]. [nearGround] adds that of its near ground, at the place in the order where it belongs. */
    fun enqueue(queue: ArrayDeque<UploadTask>, prepared: PreparedKitScene, nearGround: () -> Unit) {
        val preSkin = prepared.takeSkinTexture()
        if (preSkin != null) {
            skin = preSkin
        } else {
            prepared.skinBitmap?.let { bmp ->
                queue += UploadTask("tex_skin_c") { skin = WorldTextures.uploadBitmap(bmp, "inkweaver_skin_c") }
            }
        }
        val texture: (PaintTexture, Boolean) -> TextureResource? = { pt, isInk -> environment.resolveTexture(pt, isInk, skin) }
        val sampler: (PaintTexture) -> MaterialTextureSampler? = environment::resolveSampler
        val mounts = ArrayList<Pair<PaintLayer, () -> Unit>>()
        prepared.shadows?.let { shd ->
            mounts += PaintLayer.SCULPTURE to { PaintedBatchRenderer.enqueueBatch(queue, group, drawOrderGroup, shd, "shd", root, texture, sampler) }
        }
        mounts += PaintLayer.SCULPTURE to nearGround
        for ((idx, fld) in prepared.fields.withIndex()) {
            mounts += fld.layer to { MeadowMount.enqueueField(queue, group, drawOrderGroup, fld, "fld_$idx", parentOf(fld.layer), texture, sampler) }
        }
        for ((idx, pm) in prepared.batches.withIndex()) {
            val parent = if (pm.batch.sways) inCurrent(pm.batch.layer) else parentOf(pm.batch.layer)
            mounts += pm.batch.layer to { PaintedBatchRenderer.enqueueBatch(queue, group, drawOrderGroup, pm, "b_$idx", parent, texture, sampler) }
        }
        for ((idx, mv) in prepared.movers.withIndex()) {
            mounts += mv.models.batch.layer to { PaintedBatchRenderer.enqueueMover(queue, group, drawOrderGroup, mv, "mv_$idx", texture, sampler) }
        }
        for ((_, enqueue) in MeadowMount.nearestFirst(mounts) { it.first }) enqueue()
        prepared.sea?.let { seaLight = SeaLight.enqueue(queue, group, drawOrderGroup, it.light, environment.resolveSampler(PaintTexture.GRAIN)!!, prepared.takeSeaNetTexture()) }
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

    private fun parentOf(layer: PaintLayer): Entity = sceneryRoots[layer] ?: swellRoot

    /** Contours and leaves of a layer hang together, so they share one current. */
    private fun inCurrent(layer: PaintLayer): Entity = currents.getOrPut(layer) { Current(parentOf(layer), phase = layer.ordinal * 1.7f) }.inner

    /** Not drawn at all, whatever the parts say. New parts would be visible as soon as they are mounted. */
    fun hide() {
        root.enabled = false
    }

    /** [FLAT] is the drawing on its plane, 1 the full body. */
    fun swell(scaleZ: Float) = placeSculpture(Vector3(1f, 1f, scaleZ.coerceIn(FLAT, 1f)), behind = 0f)

    private fun placeSculpture(scale: Vector3 = sculptureScale, behind: Float = this.behind) {
        sculptureScale = scale
        this.behind = behind
        PaintedBatchRenderer.setTransform(swellRoot, pos = Vector3(0f, lift, -behind), scale = scale)
    }

    /** Ink at [p] = 0, all colours at 1. */
    fun apply(p: Float, w: Float) = show(p, w, height = { 1f }, lines = 1f)

    /** One moment of the handover, in ink. [swell] is the depth that the sculpture has when it stands alone. */
    fun leave(k: Float, w: Float, swell: Float) =
        change(w, swell, { InkHandover.leaving(it, k) }, InkHandover.oldLines(k), InkHandover.loosened(k), behind = 0.03f * k)

    fun arrive(k: Float, w: Float, swell: Float) = change(w, swell, { InkHandover.arriving(it, k) }, InkHandover.newLines(k), 1f, behind = 0f)

    private fun change(w: Float, swell: Float, height: (PaintLayer) -> Float, lines: Float, loose: Float, behind: Float) {
        root.enabled = true
        val depth = (FLAT + (1f - FLAT) * height(PaintLayer.SCULPTURE)).coerceAtMost(swell.coerceAtLeast(FLAT))
        placeSculpture(Vector3(loose, loose, depth), behind)
        for ((layer, entity) in sceneryRoots) PaintedBatchRenderer.setTransform(entity, scale = Vector3(1f, height(layer).coerceAtLeast(InkHandover.GONE), 1f))
        show(0f, w, height, lines)
    }

    /** Back to the way it stands alone. */
    fun standAlone() {
        root.enabled = true
        for (entity in sceneryRoots.values) PaintedBatchRenderer.setTransform(entity)
        moverScale = 1f
        lines.forEach { it.entity.components[ModelComponent::class.java]?.isVisible = false }
    }

    private fun show(p: Float, w: Float, height: (PaintLayer) -> Float, lines: Float) {
        moverScale = height(PaintLayer.MIDDLE)
        reflection?.let { r ->
            val k = smoothstep(0.02f, 0.28f, p)
            val o = w * lines
            r.ink.components[ModelComponent::class.java]?.isVisible = k < 0.995f && o > 0.005f
            r.inkMat.setOpacity(if (k < 0.995f) o else 0f)
            r.color.components[ModelComponent::class.java]?.isVisible = k > 0.005f && o > 0.005f
            r.colorMat.setOpacity(if (k > 0.005f) k * o else 0f)
        }
        for (b in group.batches) {
            val (a, z) = MeadowMount.bloomWindowFor(b.layer)
            PaintedBatchRenderer.applyBloom(b, smoothstep(a, z, p), if (b.layer == PaintLayer.SCULPTURE) w else opacity(height(b.layer), b.transparent, w))
        }
        for (b in group.instancedBatches) {
            val (a, z) = b.bloomWindow
            PaintedBatchRenderer.applyInstancedBloom(b, smoothstep(a, z, p), opacity(height(b.layer), b.transparent, w))
        }
        seaLight?.apply(p, w * height(PaintLayer.MIDDLE))
        if (lines < 1f) dissolve(lines * w) else this.lines.forEach { it.entity.components[ModelComponent::class.java]?.isVisible = false }
        letPetalsFall(p >= 0.995f && w >= 0.995f)
    }

    /** Solid parts only shrink. Soft ones, such as mist and shadows, also fade. */
    private fun opacity(height: Float, transparent: Boolean, w: Float) = if (height <= InkHandover.GONE) 0f else if (transparent) w * height else w

    private fun dissolve(amount: Float) {
        if (lines.isEmpty()) group.batches.filter { it.layer == PaintLayer.SCULPTURE }.mapTo(lines, ::fadingInk)
        for (l in lines) {
            l.of.inkEntity.components[ModelComponent::class.java]?.isVisible = false
            l.entity.components[ModelComponent::class.java]?.isVisible = amount > 0.005f
            l.material.setOpacity(amount)
        }
    }

    private fun fadingInk(batch: MountedBatch): FadingInk {
        val material = PaintedBatchRenderer.makeMaterial(
            environment.resolveTexture(batch.texture, true, null), environment.resolveSampler(batch.texture),
            // With depth, so that the far side of the body does not show through.
            BlendingMode.TRANSPARENT, MaterialCullingMode.BACK, depthWrite = true, opacity = 0f,
        ).also { group.materials += it }
        val entity = ModelEntity(batch.inkEntity.components[ModelComponent::class.java]!!.mesh, material).apply {
            setName("FadingInk")
            batch.inkEntity.components[DrawOrderGroupComponent::class.java]?.let { components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, it.order) }
        }
        swellRoot.addChild(entity)
        group.entities += entity
        return FadingInk(batch, entity, material)
    }

    fun letPetalsFall(fall: Boolean) {
        petals?.setEmitting(fall)
    }

    fun accumulateDrawn(addIfVisible: (Entity?, Int) -> Unit) {
        seaLight?.accumulateDrawn(addIfVisible)
        reflection?.let { r -> addIfVisible(r.ink, r.triangles); addIfVisible(r.color, r.triangles) }
        for (b in group.batches) for (e in listOf(b.inkEntity, b.colorEntity, b.colorOpaqueEntity)) addIfVisible(e, b.triangles)
        for (l in lines) addIfVisible(l.entity, l.of.triangles)
        for (b in group.instancedBatches) for (e in listOf(b.inkEntity, b.colorEntity, b.colorOpaqueEntity)) addIfVisible(e, b.totalTriangles)
    }

    fun animate(timeSec: Float) {
        seaLight?.animate(timeSec)
        for (c in currents.values) c.animate(timeSec)
        if (floats) {
            lift = FLOAT * sin(timeSec * FLOAT_PACE)
            placeSculpture()
        }
        for (mover in group.movers) for ((idx, base) in mover.basePoses.withIndex()) {
            val pose = MoverAnimator.computePose(mover.kind, base, idx, timeSec, mover.turns?.get(idx) ?: 0f)
            mover.instanced.instances.update(idx.toString(), pose.copy(scale = pose.scale * moverScale.coerceAtLeast(InkHandover.GONE)).toTransform())
        }
    }

    fun release() {
        letPetalsFall(false)
        petals = null
        reflection = null
        currents.clear()
        lines.clear()
        group.release()
        seaLight?.release()
        seaLight = null
        skin?.close()
        skin = null
    }

    companion object {
        /** The depth of a drawing that still lies on its plane. */
        const val FLAT = 0.04f

        /** A floating subject rises and sinks by this many metres, once in about 14 seconds. */
        private const val FLOAT = 0.04f
        private const val FLOAT_PACE = 0.45f
    }
}
