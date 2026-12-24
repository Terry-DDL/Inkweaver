package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshInstancesResource
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.MeshBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The shape and the way of [InkDrops]: one slow brush line that circles the sculpture as a whole. Pure Kotlin. */
internal object InkDropPath {
    const val COUNT = 14
    private const val RADIUS = 2.75f
    private const val TURN = 0.65f
    private const val GAP = 0.075f

    /** Drop [index] within the line. The first leads and the last is the smallest. */
    fun drop(index: Int): InstancePose {
        val a = -index * GAP
        val tail = 1f - index.toFloat() / COUNT
        return InstancePose(
            x = cos(a) * RADIUS, y = sin(a * 1.7f) * 0.3f + sin(index * 2.3f) * 0.025f, z = sin(a) * RADIUS,
            yawRad = -a, scale = 0.25f + 0.75f * tail * tail,
        )
    }

    /** [timeSec] counts from the moment the line appears, so that it comes in from the front right, in plain view. */
    fun yaw(timeSec: Float) = -(0.3f + timeSec * TURN)

    fun height(timeSec: Float) = 1.7f + sin(timeSec * 0.9f) * 0.4f
}

/**
 * The quiet sign that something is being painted. It is one instanced draw. `OrbitAnimation` would need an entity and a draw
 * for each drop, and particles could not end all together when the answer comes.
 */
internal class InkDrops(root: Entity, private val drawOrderGroup: DrawOrderGroup, private val origin: Vector3) {
    private val holder = Entity().apply { setName("InkDrops") }.also { root.addChild(it) }
    private var mesh: MeshResource? = null
    private var copies: MeshInstancesResource? = null
    private var material: UnlitMaterial? = null
    private var drops: Entity? = null
    private var strength = 0f
    private var lastSec = 0f
    private var sinceSec = 0f

    /** Prepares the drops. They stay out of view until [advance] is asked to show them. */
    fun enqueue(queue: ArrayDeque<UploadTask>) {
        queue += UploadTask("ink_drops") {
            val buffer = BatchBuffer(PaintTexture.SOLID, PaintLayer.SCULPTURE, transparent = true)
            val drop = MeshBuffer().apply { color(INK); ball(0f, 0f, 0f, 0.045f, 0.045f, 0.085f, 5, 8) }.build(dropDegenerate = true)!!
            val rgba = FloatArray(drop.positions.size / 3 * 4) { if (it % 4 == 3) 1f else drop.colors[it / 4 * 3 + it % 4] }
            buffer.addMetric(drop.positions, drop.normals, drop.indices, Paint(rgba, rgba))
            val prepared = PaintedBatchRenderer.prepareModels(buffer.build()!!, EnvironmentOrder.INK_DROPS)
            val shape = PaintedBatchRenderer.uploadMesh(prepared.toMeshData(isInk = true), "inkweaver_ink_drop").also { mesh = it }
            val line = MeshInstancesResource.create("inkweaver_ink_drops", List(InkDropPath.COUNT) { MeshInstancesResource.Instance(it.toString(), InkDropPath.drop(it).toTransform()) })
            copies = line
            val ink = PaintedBatchRenderer.makeMaterial(null, null, BlendingMode.TRANSPARENT, MaterialCullingMode.BACK, depthWrite = false, opacity = 0f).also { material = it }
            drops = ModelEntity(shape, ink).apply {
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, EnvironmentOrder.INK_DROPS)
                components[ModelComponent::class.java]?.apply { meshInstances = line; isVisible = false }
            }.also { holder.addChild(it) }
        }
    }

    /** Moves the line and fades it in or out. A hidden line costs nothing. */
    fun advance(timeSec: Float, wanted: Boolean) {
        val dt = (timeSec - lastSec).coerceIn(0f, 0.1f)
        lastSec = timeSec
        if (strength == 0f) {
            if (!wanted) return
            sinceSec = timeSec
        }
        val t = timeSec - sinceSec
        strength = (strength + (if (wanted) dt else -dt) / FADE_SECONDS).coerceIn(0f, 1f)
        drops?.components?.get(ModelComponent::class.java)?.isVisible = strength > 0f
        material?.setOpacity(strength * 0.85f)
        // The line turns through its parent. Copies that are updated in every frame are not drawn at all in the emulator.
        PaintedBatchRenderer.setTransform(holder, pos = Vector3(origin.x, origin.y + InkDropPath.height(t), origin.z), eulerDeg = EulerAngles(0f, InkDropPath.yaw(t) * 180f / PI.toFloat(), 0f))
    }

    /** Gone at once, for a world that leaves the stage. */
    fun clear() {
        strength = 0f
        drops?.components?.get(ModelComponent::class.java)?.isVisible = false
    }

    fun release() {
        drops = null
        material?.close(); material = null
        copies?.close(); copies = null
        mesh?.close(); mesh = null
    }

    private companion object {
        /** Vertex colours are linear light, so ink this dark shows as the soft black of the brush lines. */
        const val INK = 0x060504
        const val FADE_SECONDS = 0.9f
    }
}
