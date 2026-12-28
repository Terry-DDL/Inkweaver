package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.content.smoothstep
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Vertex-coloured triangles of one ink shape. Pure Kotlin. */
internal class InkShape {
    val positions = ArrayList<Vector3>()
    val colors = ArrayList<Color4>()
    val indices = ArrayList<Int>()
    /** One for each point, only for a shape that shows a picture. */
    val uvs = ArrayList<Vector2>()
    val triangles: Int get() = indices.size / 3

    fun point(x: Float, y: Float, z: Float, rgb: FloatArray, alpha: Float): Int {
        positions += Vector3(x, y, z)
        colors += Color4(rgb[0], rgb[1], rgb[2], alpha)
        return positions.size - 1
    }

    fun tri(a: Int, b: Int, c: Int) { indices += a; indices += b; indices += c }
    fun quad(a: Int, b: Int, c: Int, d: Int) { tri(a, b, c); tri(a, c, d) }

    fun data(): PreparedMeshData {
        var x = 0.01f; var y = 0.01f; var z = 0.01f
        for (p in positions) { x = maxOf(x, kotlin.math.abs(p.x)); y = maxOf(y, kotlin.math.abs(p.y)); z = maxOf(z, kotlin.math.abs(p.z)) }
        return PreparedMeshData(
            MeshModel(positions = positions, triangleIndices = indices, normals = null, uv0 = uvs.takeIf { it.size == positions.size }, colors = colors),
            BoundingBox(Vector3.ZERO, Vector3(x, y, z)),
        )
    }
}

/** A drawn ink mesh that is shown only while it can be seen. */
internal class InkPiece(
    name: String, shape: InkShape, order: DrawOrderGroup, at: Int, parent: Entity,
    picture: TextureResource? = null, sampler: MaterialTextureSampler? = null,
) {
    private val mesh: MeshResource = PaintedBatchRenderer.uploadMesh(shape.data(), "inkweaver_$name")
    private val material: UnlitMaterial =
        PaintedBatchRenderer.makeMaterial(picture, sampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f)
    private var opacity = 0f
    private val placement = MountedTransform()
    val triangles = shape.triangles
    val entity: Entity = ModelEntity(mesh, material).apply {
        setName(name)
        components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(order, at)
        components[ModelComponent::class.java]?.isVisible = false
    }.also { parent.addChild(it) }
    val shown: Boolean get() = opacity > 0f

    fun show(alpha: Float, pos: Vector3 = Vector3.ZERO, scale: Vector3 = Vector3.ONE) =
        showAt(alpha, pos.x, pos.y, pos.z, scale.x, scale.y, scale.z)

    fun showAt(alpha: Float, x: Float, y: Float, z: Float, sx: Float = 1f, sy: Float = 1f, sz: Float = 1f) {
        val a = if (alpha < 0.004f) 0f else alpha.coerceAtMost(1f)
        if ((a > 0f) != (opacity > 0f)) entity.components[ModelComponent::class.java]?.isVisible = a > 0f
        if (a != opacity) material.setOpacity(a)
        opacity = a
        if (a > 0f) placement.apply(entity, x = x, y = y, z = z, sx = sx, sy = sy, sz = sz)
    }

    fun release() { material.close(); mesh.close() }
}

/**
 * The wash of ink that runs out softly over the ground while the AI works (IW-223, IW-232). In the world's metres; the
 * person stands at (0, 0, [PERSON_Z]) and looks toward -z. What is written round the person is BrushWriting's.
 */
internal class TheMaking(root: Entity, private val order: DrawOrderGroup) {
    private val holder = Entity().apply { setName("TheMaking") }.also { root.addChild(it) }
    private var wash: InkPiece? = null
    private val holderPlacement = MountedTransform()

    /** The world's own origin within the stage's world root. */
    fun holderAt(origin: Vector3) = holderPlacement.apply(holder, x = origin.x, y = origin.y, z = origin.z)

    fun enqueue(queue: ArrayDeque<UploadTask>) {
        queue += UploadTask("making_ground") { wash = InkPiece("making_wash", disc(), order, EnvironmentOrder.GROUND_INK, holder) }
    }

    /** Everything at [t] seconds of the making, [weight] of it left. */
    fun advance(t: Float, weight: Float) {
        val front = WorldInMaking.front(t)
        wash?.showAt((1f - WorldInMaking.groundShare(t)) * weight * smoothstep(0.1f, 6f, front) * 0.8f, 0f, 0f, PERSON_Z, front, 1f, front)
    }

    fun hide() { wash?.show(0f) }

    fun accumulateDrawn(add: (Entity?, Int) -> Unit) { wash?.let { if (it.shown) add(it.entity, it.triangles) } }

    fun release() {
        wash?.release(); wash = null
        holder.destroy(true)
    }

    private fun disc(): InkShape = InkShape().apply {
        val tone = PaperPlaceTones.linear(0xA79E8D)
        val pale = PaperPlaceTones.linear(0xC4BCA9)
        val centre = point(0f, 0.012f, 0f, pale, 0.75f)
        for (i in 0..AROUND) {
            val a = i * 2f * PI.toFloat() / AROUND
            point(sin(a) * 0.82f, 0.012f, cos(a) * 0.82f, pale, 0.8f)
            point(sin(a) * 0.985f, 0.012f, cos(a) * 0.985f, tone, 0.95f)
        }
        for (i in 0 until AROUND) {
            val k = centre + 1 + i * 2
            tri(centre, k, k + 2)
            quad(k, k + 1, k + 3, k + 2)
        }
    }

    companion object {
        const val PERSON_Z = 7f
        private const val AROUND = 72
    }
}
