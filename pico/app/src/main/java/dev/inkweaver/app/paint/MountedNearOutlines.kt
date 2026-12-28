package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.touch.NearAttention
import dev.inkweaver.app.touch.TouchTarget

/** One color pass on the existing silhouette. Moving copies share their shell mesh. */
internal class MountedNearOutlines(private val group: BatchGroup, private val order: DrawOrderGroup) {
    private class Sign(
        val target: TouchTarget, val material: UnlitMaterial, val triangles: Int,
        val entities: List<Entity>, val mover: MountedMover?, val members: List<Int>,
        var opacity: Float = 0f,
    )

    private val signs = ArrayList<Sign>()
    private var attention: NearAttention? = null
    var pointer: Vector3? = null

    fun mount(
        target: TouchTarget, outline: PreparedBatchModels, name: String, parent: Entity,
        mover: MountedMover? = null, members: List<Int> = emptyList(),
    ) {
        val mesh = (outline.takeColorMesh() ?: PaintedBatchRenderer.uploadBatchRawMesh(outline, false, name))
            .also { group.meshes += it }
        val mat = PaintedBatchRenderer.makeMaterial(
            null, null, BlendingMode.TRANSPARENT, MaterialCullingMode.BACK, depthWrite = false, opacity = 0f,
        ).also { group.materials += it }
        val entities = List(if (mover == null) 1 else members.size) { i ->
            ModelEntity(mesh, mat).apply {
                setName("${name}_$i")
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(order, outline.order)
                components[ModelComponent::class.java]?.isVisible = false
                parent.addChild(this)
                group.entities += this
            }
        }
        signs += Sign(target, mat, outline.batch.triangles, entities, mover, members)
    }

    fun ready() {
        attention = NearAttention(signs.map { it.target })
    }

    fun touch(at: Float, target: TouchTarget) { attention?.touched(at, target) }

    fun hide() {
        pointer = null
        attention?.reset()
        for (s in signs) show(s, 0f)
    }

    fun animate(at: Float, head: FloatArray?) {
        val state = attention ?: return
        for (s in signs) {
            val live = s.mover?.frames?.live ?: continue
            var x = 0f; var y = 0f; var z = 0f
            for (i in s.members) { x += live[i].x; y += live[i].y; z += live[i].z }
            val n = s.members.size
            state.move(s.target, x / n, y / n, z / n)
        }
        val pointed = pointer?.let { state.targetAt(it.x, it.y, it.z) }
        state.advance(at, pointed, head, WorldLayout.VIEWER_Z)
        for (s in signs) {
            val weight = state.strength(s.target, at)
            show(s, weight)
            if (weight <= 0f) continue
            val eye = head ?: NearOutline.visitor
            val live = s.mover?.frames?.live
            if (live == null) {
                val d = NearOutline.depthOffset(s.target.x, s.target.y, s.target.z, eye)
                s.entities.single().components[TransformComponent::class.java]?.setPosition(Vector3(d[0], d[1], d[2]))
            } else for ((j, i) in s.members.withIndex()) {
                val member = live[i]
                val d = NearOutline.depthOffset(member.x, member.y, member.z, eye)
                val pose = member.toTransform()
                s.entities[j].components[TransformComponent::class.java]?.apply {
                    setPosition(Vector3(member.x + d[0], member.y + d[1], member.z + d[2]))
                    setQuaternion(pose.quaternion)
                    setScaleVector(pose.scale)
                }
            }
        }
    }

    private fun show(sign: Sign, weight: Float) {
        if (sign.opacity == weight) return
        if ((sign.opacity > 0f) != (weight > 0f)) for (entity in sign.entities) {
            entity.components[ModelComponent::class.java]?.isVisible = weight > 0f
        }
        sign.material.setOpacity(weight)
        sign.opacity = weight
    }

    fun accumulateDrawn(addIfVisible: (Entity?, Int) -> Unit) {
        for (s in signs) for (entity in s.entities) addIfVisible(entity, s.triangles)
    }
}
