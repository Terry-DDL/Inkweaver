package dev.inkweaver.app.paint

import android.util.Log
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ResourceLoadingException
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.touch.TouchShape
import dev.inkweaver.app.touch.TouchTarget

/**
 * Invisible entities that make the touch targets of one world reachable: each carries a simple box, sphere or capsule
 * [CollisionComponent] and an [InteractableComponent], and no model, so nothing is drawn and nothing of the still picture
 * is split. They are children of the world's root, so they move with it and are freed with it in [release].
 *
 * The tap gesture in the stage finds them by the name prefix [NAME] and reads the target back with [targetOf]. A school's
 * collider follows its fish through [follow].
 */
internal class TouchColliders private constructor(
    private val entries: Map<Entity, TouchTarget>,
    private val shapes: List<ShapeResource>,
    private val material: PhysicsMaterialResource?,
) {

    val entities: Set<Entity> get() = entries.keys

    fun targetOf(entity: Entity?): TouchTarget? = entity?.let { entries[it] }

    /** Enables or disables collider entities so targets cannot be hit while the world does not stand. */
    fun setEnabled(enabled: Boolean) {
        for (e in entries.keys) if (e.enabled != enabled) e.enabled = enabled
    }

    /** Moves the collider of [target] to ([x], [y], [z]) so a school's touch area stays over its fish. */
    fun follow(target: TouchTarget, x: Float, y: Float, z: Float, scale: Float = 1f) {
        for ((e, t) in entries) if (t === target) { PaintedBatchRenderer.setTransform(e, pos = Vector3(x, y, z), scale = Vector3(scale, scale, scale)); return }
    }

    fun release() {
        for (e in entries.keys) e.destroy(true)
        for (s in shapes) s.close()
        material?.close()
    }

    companion object {
        const val NAME = "touch_"

        /** Mounts a collider for every [targets] under [parent]. A failed resource is skipped and retried on the next mount. */
        fun mount(parent: Entity, targets: List<TouchTarget>): TouchColliders {
            val mat = try {
                PhysicsMaterialResource(0f, 0f, 0f)
            } catch (e: ResourceLoadingException) {
                Log.w("InkweaverTouch", "touch colliders skipped: PhysicsMaterialResource failed")
                return TouchColliders(emptyMap(), emptyList(), null)
            }
            val map = LinkedHashMap<Entity, TouchTarget>()
            val shapes = ArrayList<ShapeResource>(targets.size)
            val surfaces = targets.flatMap { target ->
                if (target.faces.isEmpty()) listOf(target to target) else target.faces.map {
                    target to target.copy(x = it.x, y = it.y, z = it.z, radius = it.radius)
                }
            }
            for ((i, pair) in surfaces.withIndex()) {
                val (target, t) = pair
                val shape = shapeOf(t) ?: continue
                shapes += shape
                val entity = Entity().apply {
                    setName(NAME + i)
                    components[CollisionComponent::class.java] = CollisionComponent(listOf(shape), mat)
                    components[InteractableComponent::class.java] = InteractableComponent()
                    enabled = false
                }
                PaintedBatchRenderer.setTransform(entity, pos = Vector3(t.x, t.y, t.z))
                parent.addChild(entity)
                map[entity] = target
            }
            return TouchColliders(map, shapes, mat)
        }

        private fun shapeOf(t: TouchTarget): ShapeResource? = try {
            when (t.shape) {
                TouchShape.SPHERE -> ShapeResource.createSphere(t.radius)
                // createCapsule(height, radius): name the arguments so the shape is not built on its side.
                TouchShape.CAPSULE -> ShapeResource.createCapsule(height = t.height, radius = t.radius)
                // createBox takes the whole size, as the SDK example passes boundingBox.size.
                TouchShape.BOX -> ShapeResource.createBox(Vector3(t.radius * 2f, t.height * 2f, t.radius * 2f))
            }
        } catch (e: ResourceLoadingException) {
            Log.w("InkweaverTouch", "touch collider skipped: ${t.kind}")
            null
        }
    }
}
