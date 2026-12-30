package dev.inkweaver.app.paint

import android.util.Log
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.MeshInstancesResource
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Transform
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.roundToInt

/**
 * The mounted carpet: one instanced entity for each sector of each ring, opaque only, so that it costs one draw call and
 * no second ink copy while the world blooms. It grows up out of the ground as the colour arrives.
 */
internal class CarpetMount(private val carpet: Carpet, private var px: Float, private var pz: Float) {
    private class Sector(val entity: Entity, val instances: MeshInstancesResource)
    private class Ribbon(val shape: RibbonMesh, val entity: Entity)
    private val layouts = carpet.rings.mapIndexed { n, ring -> CarpetLayout(ring, carpet.open[n], carpet.ground, carpet.clear) }
    private val sectors = carpet.rings.map { arrayListOf<Sector>() }
    private val ids = carpet.rings.map { ring -> Array(ring.capacity) { it.toString() } }
    private val ribbons = arrayListOf<Ribbon>()
    /** The materials of the grass itself, for what tints it. */
    val materials = arrayListOf<UnlitMaterial>()
    /** How far each copy lies down now, in steps, so that only a change is written. */
    private val lying = carpet.rings.map { ring -> Array(ring.sectors) { IntArray(ring.capacity) } }
    private val frame = CarpetFrame()
    private var risen = 0f
    private var lookX = Float.NaN
    private var lookZ = 0f
    private var hasLook = false
    private var ready = false
    private var shown = -1

    fun enqueue(
        queue: MutableList<UploadTask>, group: BatchGroup, drawOrderGroup: DrawOrderGroup, meshes: List<PreparedBatchModels>, parent: Entity,
        resolveTexture: (PaintTexture, Boolean) -> TextureResource?, resolveSampler: (PaintTexture) -> MaterialTextureSampler?,
    ) {
        for ((r, models) in meshes.take(carpet.rings.size).withIndex()) {
            val ring = carpet.rings[r]
            // One small step each: together they were the longest hold of the main thread on the way in.
            var mesh: MeshResource? = null
            var material: UnlitMaterial? = null
            queue += UploadTask("carpet_${r}_mesh_t${models.batch.triangles}") {
                mesh = PaintedBatchRenderer.uploadBatchRawMesh(models, isInk = false, "carpet_$r").also { group.meshes += it }
            }
            queue += UploadTask("carpet_${r}_material") {
                material = PaintedBatchRenderer.makeMaterial(
                    resolveTexture(models.batch.texture, false), resolveSampler(models.batch.texture),
                    BlendingMode.OPAQUE, MaterialCullingMode.NONE, depthWrite = true,
                ).also { group.materials += it; materials += it }
            }
            for (s in 0 until ring.sectors) queue += UploadTask("carpet_${r}_sector_$s") {
                val shape = mesh ?: return@UploadTask
                val paint = material ?: return@UploadTask
                val copies = List(ring.capacity) { MeshInstancesResource.Instance(id = ids[r][it], transform = transform(null)) }
                val instances = MeshInstancesResource.create("carpet_${r}_$s", copies).also { group.meshInstances += it }
                val entity = ModelEntity(shape, paint).apply {
                    setName("Carpet_${r}_$s")
                    components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, models.order)
                    components[ModelComponent::class.java]?.meshInstances = instances
                }
                entity.enabled = false
                parent.addChild(entity)
                group.entities += entity
                sectors[r].add(Sector(entity, instances))
            }
        }
        for ((index, shape) in carpet.ribbonMeshes.withIndex()) {
            val s = shape.sector
            val models = meshes[carpet.rings.size + index]
            queue += UploadTask("ribbons_${s}_t${models.batch.triangles}") {
                val mesh = PaintedBatchRenderer.uploadBatchRawMesh(models, isInk = false, "ribbons_$s").also { group.meshes += it }
                val material = PaintedBatchRenderer.makeMaterial(
                    resolveTexture(models.batch.texture, false), resolveSampler(models.batch.texture),
                    BlendingMode.OPAQUE, MaterialCullingMode.NONE, depthWrite = true,
                ).also { group.materials += it; materials += it }
                val entity = ModelEntity(mesh, material).apply {
                    setName("Ribbons_$s")
                    components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, models.order)
                }
                entity.enabled = false
                parent.addChild(entity)
                group.entities += entity
                ribbons.add(Ribbon(shape, entity))
            }
        }
        queue += UploadTask("carpet_lay") { ready = true; lay() }
    }

    /** Each tuft lies down as far as [down] says for its place, 0 upright to 1 flat: a roar passes over it. */
    fun press(down: (x: Float, z: Float) -> Float) {
        for ((r, layout) in layouts.withIndex()) for ((s, copies) in layout.copies.withIndex()) {
            val sector = sectors[r].getOrNull(s) ?: continue
            for ((n, copy) in copies.withIndex()) {
                if (copy == null) continue
                val step = (down(copy.x, copy.z).coerceIn(0f, 1f) * LIE_STEPS).roundToInt()
                if (step == lying[r][s][n]) continue
                lying[r][s][n] = step
                sector.instances.update(ids[r][n], transform(copy, step / LIE_STEPS.toFloat()))
            }
        }
    }

    /** [head] is the person in the world's metres, and where they look when it has five numbers. */
    fun follow(head: FloatArray?) {
        if (head == null || !ready) return
        px = head[0]; pz = head[2]
        if (frame.needsLay(px, pz)) lay()
        if (head.size < 5) return
        lookX = head[3]; lookZ = head[4]; hasLook = true
        refreshVisibility()
    }

    private fun refreshVisibility() {
        if (!frame.needsVisibility(px, pz, lookX, lookZ, risen)) return
        var seen = 0
        var copies = 0
        for (r in sectors.indices) for (s in sectors[r].indices) {
            val sector = sectors[r][s]
            val on = risen > 0f && (!hasLook || layouts[r].seen(s, lookX, lookZ))
            if (sector.entity.selfEnabled != on) sector.entity.enabled = on
            if (on) { seen++; copies += carpet.rings[r].capacity * carpet.rings[r].mesh.triangles }
        }
        for (i in ribbons.indices) {
            val ribbon = ribbons[i]
            val on = risen > 0f && (!hasLook || ribbon.shape.seen(px, pz, lookX, lookZ))
            if (ribbon.entity.selfEnabled != on) ribbon.entity.enabled = on
            if (on) { seen++; copies += ribbon.shape.mesh.triangles }
        }
        if (copies != shown) { shown = copies; Log.i(TAG, "carpet_seen sectors=$seen triangles=$copies") }
    }

    /**
     * 0 flat and hidden, 1 full height; [world] is how much of the world is there. It comes after the last layer has its
     * colour, so that it adds nothing to the peak while both the ink and the colour copies are drawn.
     */
    fun rise(bloom: Float, world: Float) {
        val to = kotlin.math.floor(Painter.step(0.88f, 1f, bloom) * world.coerceIn(0f, 1f) * 10f) / 10f
        if (to == risen || !ready) return
        risen = to
        for ((r, ring) in sectors.withIndex()) for ((s, sector) in ring.withIndex()) {
            for ((n, copy) in layouts[r].copies[s].withIndex()) sector.instances.update(ids[r][n], transform(copy))
        }
        // The ribbons come up out of the ground.
        for (ribbon in ribbons) {
            PaintedBatchRenderer.setTransform(ribbon.entity, pos = Vector3(0f, (to - 1f) * SUNK, 0f))
        }
        refreshVisibility()
    }

    private fun lay() {
        frame.laid(px, pz)
        var written = 0
        for ((r, layout) in layouts.withIndex()) layout.follow(px, pz) { s, n, copy ->
            written++
            lying[r][s][n] = 0
            sectors[r].getOrNull(s)?.instances?.update(ids[r][n], transform(copy))
        }
        Log.i(TAG, String.format(java.util.Locale.US, "carpet_laid at=%.1f,%.1f written=%d", px, pz, written))
    }

    private fun transform(copy: CarpetCopy?, down: Float = 0f): Transform = if (copy == null || risen <= 0f) {
        Transform(Vector3(0f, -10f, 0f), EulerAngles(0f, 0f, 0f), Vector3(0.0001f, 0.0001f, 0.0001f))
    } else {
        Transform(Vector3(copy.x, copy.y, copy.z), EulerAngles(0f, copy.yaw * 180f / PI.toFloat(), 0f), Vector3(1f, (copy.height * risen * (1f - LIE_DEPTH * down)).coerceAtLeast(0.001f), if (copy.mirrored) -1f else 1f))
    }

    companion object {
        /** How finely, and how far, grass lies down under a roar. */
        const val LIE_STEPS = 6
        const val LIE_DEPTH = 0.88f

        private const val SUNK = 0.4f
        private const val TAG = "InkweaverCarpet"
    }
}
