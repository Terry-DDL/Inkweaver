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
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.MeshBuffer
import kotlin.math.cos
import kotlin.math.sin

/** Where the drops of [InkDrops] are: one slow brush line that circles the sculpture. Pure Kotlin. */
internal object InkDropPath {
    const val COUNT = 14
    private const val RADIUS = 2.75f
    private const val TURN = 0.55f
    private const val GAP = 0.075f

    fun pose(index: Int, timeSec: Float): InstancePose {
        val a = timeSec * TURN - index * GAP
        val tail = 1f - index.toFloat() / COUNT
        return InstancePose(
            x = cos(a) * RADIUS, y = 1.7f + sin(a * 1.7f) * 0.5f + sin(index * 2.3f) * 0.025f, z = sin(a) * RADIUS,
            yawRad = -a, scale = 0.25f + 0.75f * tail * tail,
        )
    }
}

/**
 * The quiet sign that something is being painted. It is one instanced draw. `OrbitAnimation` would need an entity and a draw
 * for each drop, and particles could not end all together when the answer comes.
 */
internal class InkDrops(root: Entity, private val drawOrderGroup: DrawOrderGroup, origin: Vector3) {
    private val holder = Entity().apply { setName("InkDrops") }.also { root.addChild(it); PaintedBatchRenderer.setTransform(it, pos = origin) }
    private var mesh: MeshResource? = null
    private var copies: MeshInstancesResource? = null
    private var material: UnlitMaterial? = null
    private var drops: Entity? = null
    private var strength = 0f
    private var lastSec = 0f

    /** Prepares the drops. They stay out of view until [advance] is asked to show them. */
    fun enqueue(queue: ArrayDeque<UploadTask>) {
        queue += UploadTask("ink_drops") {
            val buffer = BatchBuffer(PaintTexture.SOLID, PaintLayer.SCULPTURE, transparent = true)
            val drop = MeshBuffer().apply { color(INK); ball(0f, 0f, 0f, 0.045f, 0.045f, 0.085f, 5, 8) }.build(dropDegenerate = true)!!
            val rgba = FloatArray(drop.positions.size / 3 * 4) { if (it % 4 == 3) 1f else drop.colors[it / 4 * 3 + it % 4] }
            buffer.addMetric(drop.positions, drop.normals, drop.indices, Paint(rgba, rgba))
            val prepared = PaintedBatchRenderer.prepareModels(buffer.build()!!, EnvironmentOrder.INK_DROPS)
            val shape = PaintedBatchRenderer.uploadMesh(prepared.inkData, "inkweaver_ink_drop").also { mesh = it }
            val line = MeshInstancesResource.create("inkweaver_ink_drops", List(InkDropPath.COUNT) { MeshInstancesResource.Instance(it.toString(), InkDropPath.pose(it, 0f).toTransform()) })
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
        if (!wanted && strength == 0f) return
        strength = (strength + (if (wanted) dt else -dt) / FADE_SECONDS).coerceIn(0f, 1f)
        drops?.components?.get(ModelComponent::class.java)?.isVisible = strength > 0f
        material?.setOpacity(strength * 0.85f)
        for (i in 0 until InkDropPath.COUNT) copies?.update(i.toString(), InkDropPath.pose(i, timeSec).toTransform())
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
        const val INK = 0x241f1c
        const val FADE_SECONDS = 0.9f
    }
}
