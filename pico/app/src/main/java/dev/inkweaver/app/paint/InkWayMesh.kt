package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.touch.InkStroke3d
import dev.inkweaver.app.touch.InkWay

/**
 * The line on the ground as one mesh under [parent], in stage metres (IW-251). Make it once and call [show] every frame
 * on the main thread; [close] takes it away. It writes to the mesh only while the line grows or its flowers open.
 */
internal class InkWayMesh(
    private val parent: Entity,
    private val land: Land,
    /** One of the meadow's open flowers. */
    private val flower: Foliage = Flowers.daisy(),
) : AutoCloseable {
    /** One line's mesh; a second one lets the old line fade while the new one is drawn. */
    private inner class Sheet {
        val shape = InkStroke3d(
            flower.positions,
            FloatArray(flower.colors.size) { WorldLight.srgbToLinear(flower.colors[it]) * GRAIN },
            flower.indices, land,
        )
        var mesh: MeshResource? = null
        var material: UnlitMaterial? = null
        var entity: Entity? = null

        fun upload() {
            val made = mesh
            if (made != null) {
                made.updateRawMeshVertexBuffer(0) { it.asFloatBuffer().put(shape.positions); true }
                made.updateRawMeshVertexBuffer(1) { it.asFloatBuffer().put(shape.colors); true }
                return
            }
            val count = shape.positions.size / 3
            val description = RawMeshDescriptorBuilder().use { builder ->
                builder
                    .streamLayout(RawMeshStreamLayout(bufferSlot = 0, stride = 12))
                    .streamLayout(RawMeshStreamLayout(bufferSlot = 1, stride = 16))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, streamLayoutIndex = 0))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.FLOAT4, streamLayoutIndex = 1))
                    .vertexCount(count)
                    .indexCount(shape.indices.size)
                    .indexType(MeshIndexSizeType.UNSIGNED_SHORT)
                    .isDynamic(true)
                    // The whole stage, so that the bounds never have to follow the line.
                    .boundingBox(BoundingBox(Vector3(0f, 0f, 0f), Vector3(REACH, Land.LIMIT + 2f, REACH)))
                    .addSubMesh(0, shape.indices.size, 0, "main", PrimitiveType.TRIANGLES)
                    .build()
            }
            val resource = description.use { d ->
                RawMesh.create(d).use { raw ->
                    check(raw.populateVertexBuffer(0) { it.asFloatBuffer().put(shape.positions); true })
                    check(raw.populateVertexBuffer(1) { it.asFloatBuffer().put(shape.colors); true })
                    check(raw.populateIndicesBuffer { buffer ->
                        val out = buffer.asShortBuffer()
                        for (i in shape.indices.indices) out.put(i, shape.indices[i].toShort())
                        true
                    })
                    MeshResource.createWithRawMesh(raw, "inkweaver_way")
                }
            }
            val paint = PaintedBatchRenderer.makeMaterial(
                // The water is see-through and may be drawn after the line, which lies above it: only the line's own
                // depth then keeps it from being painted over.
                null, null, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = true,
            )
            mesh = resource
            material = paint
            entity = ModelEntity(resource, paint).also {
                it.setName("inkweaver_way")
                parent.addChild(it)
            }
        }

        fun sink(depth: Float) {
            entity?.components?.get(TransformComponent::class.java)?.setPosition(Vector3(0f, -depth, 0f))
        }

        fun close() {
            entity?.let { parent.removeChild(it) }
            material?.close()
            mesh?.close()
            entity = null; material = null; mesh = null
        }
    }

    private var now = Sheet()
    private var old = Sheet()
    private var stroke = 0
    private var version = 0
    private var open = 0f
    private var age = 0f
    private var sunk = false
    private var oldFade = 0f

    fun show(way: InkWay, dt: Float) {
        val line = way.line ?: return
        if (way.stroke != stroke) {
            stroke = way.stroke
            val spare = old
            old = now
            now = spare
            oldFade = if (old.entity != null && !sunk) 1f else 0f
            if (oldFade == 0f) old.material?.setOpacity(0f)
            now.material?.setOpacity(1f)
            now.sink(0f)
            open = 0f; age = 0f; sunk = false
            version = 0
        }
        if (oldFade > 0f) {
            oldFade = (oldFade - dt / FADE_SEC).coerceAtLeast(0f)
            old.material?.setOpacity(oldFade)
        }
        var dirty = false
        if (way.version != version) {
            version = way.version
            age = 0f
            dirty = true
            if (sunk) { sunk = false; now.material?.setOpacity(1f); now.sink(0f) }
        }
        if (sunk) return
        if (!way.drawing && open < now.shape.blooms) {
            open = (open + dt * BLOOMS_PER_SEC).coerceAtMost(now.shape.blooms.toFloat())
            // Flowers past the end of a short line change nothing.
            if (open - 1f < line.length / InkStroke3d.BLOOM_APART) dirty = true
        }
        if (dirty) {
            now.shape.write(line, open)
            now.upload()
        }
        if (!way.drawing) age += dt
        if (age > STAYS_SEC) {
            val gone = ((age - STAYS_SEC) / SINK_SEC).coerceAtMost(1f)
            now.sink(SINK_DEPTH * gone)
            now.material?.setOpacity(1f - gone)
            sunk = gone >= 1f
        }
    }

    override fun close() {
        now.close()
        old.close()
    }

    private companion object {
        /** The meadow's flowers are dimmed by the grain of their sheet; here there is none. */
        val GRAIN = WorldLight.srgbToLinear(WorldLight.GRAIN_MEAN_SRGB)
        const val REACH = 40f
        const val BLOOMS_PER_SEC = 7f
        const val STAYS_SEC = 40f
        const val SINK_SEC = 4f
        const val SINK_DEPTH = 0.5f
        const val FADE_SEC = 1.5f
    }
}
