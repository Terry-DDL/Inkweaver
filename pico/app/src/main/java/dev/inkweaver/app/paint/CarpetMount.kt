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

/**
 * The mounted carpet: one instanced entity for each sector of each ring, opaque only, so that it costs one draw call and
 * no second ink copy while the world blooms. It grows up out of the ground as the colour arrives.
 */
internal class CarpetMount(private val carpet: Carpet, private var px: Float, private var pz: Float) {
    private class Sector(val entity: Entity, val instances: MeshInstancesResource)
    private val layouts = carpet.rings.mapIndexed { n, ring -> CarpetLayout(ring, carpet.open[n], carpet.ground, carpet.clear) }
    private val sectors = carpet.rings.map { arrayListOf<Sector>() }
    private val ribbons = arrayListOf<Pair<Int, Entity>>()
    private var risen = 0f
    private var laidX = Float.NaN
    private var laidZ = Float.NaN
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
                ).also { group.materials += it }
            }
            for (s in 0 until ring.sectors) queue += UploadTask("carpet_${r}_sector_$s") {
                val shape = mesh ?: return@UploadTask
                val paint = material ?: return@UploadTask
                val copies = List(ring.capacity) { MeshInstancesResource.Instance(id = it.toString(), transform = transform(null)) }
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
        for ((s, models) in meshes.drop(carpet.rings.size).withIndex()) queue += UploadTask("ribbons_${s}_t${models.batch.triangles}") {
            val mesh = PaintedBatchRenderer.uploadBatchRawMesh(models, isInk = false, "ribbons_$s").also { group.meshes += it }
            val material = PaintedBatchRenderer.makeMaterial(
                resolveTexture(models.batch.texture, false), resolveSampler(models.batch.texture),
                BlendingMode.OPAQUE, MaterialCullingMode.NONE, depthWrite = true,
            ).also { group.materials += it }
            val entity = ModelEntity(mesh, material).apply {
                setName("Ribbons_$s")
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, models.order)
            }
            entity.enabled = false
            parent.addChild(entity)
            group.entities += entity
            ribbons.add(models.batch.triangles to entity)
        }
        queue += UploadTask("carpet_lay") { ready = true; lay() }
    }

    /** [head] is the person in the world's metres, and where they look when it has five numbers. */
    fun follow(head: FloatArray?) {
        if (head == null || !ready) return
        px = head[0]; pz = head[2]
        if (laidX.isNaN() || kotlin.math.hypot(px - laidX, pz - laidZ) >= STEP) lay()
        if (head.size < 5) return
        var seen = 0
        var copies = 0
        for ((r, ring) in sectors.withIndex()) for ((s, sector) in ring.withIndex()) {
            val on = risen > 0f && layouts[r].seen(s, head[3], head[4])
            if (sector.entity.enabled != on) sector.entity.enabled = on
            if (on) { seen++; copies += carpet.rings[r].capacity * carpet.rings[r].mesh.triangles }
        }
        for ((s, ribbon) in ribbons.withIndex()) {
            val (triangles, entity) = ribbon
            val on = risen > 0f && Ribbons.seen(s, px, pz, head[3], head[4])
            if (entity.enabled != on) entity.enabled = on
            if (on) { seen++; copies += triangles }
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
            sector.entity.enabled = to > 0f
            for ((n, copy) in layouts[r].copies[s].withIndex()) sector.instances.update(n.toString(), transform(copy))
        }
        // The ribbons come up out of the ground.
        for ((_, entity) in ribbons) {
            entity.enabled = to > 0f
            PaintedBatchRenderer.setTransform(entity, pos = Vector3(0f, (to - 1f) * SUNK, 0f))
        }
        shown = -1
    }

    private fun lay() {
        laidX = px; laidZ = pz
        var written = 0
        for ((r, layout) in layouts.withIndex()) layout.follow(px, pz) { s, n, copy ->
            written++
            sectors[r].getOrNull(s)?.instances?.update(n.toString(), transform(copy))
        }
        Log.i(TAG, String.format(java.util.Locale.US, "carpet_laid at=%.1f,%.1f written=%d", px, pz, written))
    }

    private fun transform(copy: CarpetCopy?): Transform = if (copy == null || risen <= 0f) {
        Transform(Vector3(0f, -10f, 0f), EulerAngles(0f, 0f, 0f), Vector3(0.0001f, 0.0001f, 0.0001f))
    } else {
        Transform(Vector3(copy.x, copy.y, copy.z), EulerAngles(0f, copy.yaw * 180f / PI.toFloat(), 0f), Vector3(1f, (copy.height * risen).coerceAtLeast(0.001f), if (copy.mirrored) -1f else 1f))
    }

    private companion object {
        /** Metres the person moves before the carpet is set again. */
        const val STEP = 0.2f
        const val SUNK = 0.4f
        const val TAG = "InkweaverCarpet"
    }
}
