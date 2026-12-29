package dev.inkweaver.app.touch

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.paint.PaintedBatch
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.PreparedBatchModels

/** Mount [root] in stage space, with no world-scale transform. Use on the stage thread. */
internal class HandEntity : AutoCloseable {
    val root = Entity().apply { setName("InkweaverHands") }
    private val left = Part("LeftHand")
    private val right = Part("RightHand")
    private val brush = Part("WritingBrush")
    private val leftSkin = HandModel.Skin()
    private val rightSkin = HandModel.Skin()
    private var material: UnlitMaterial? = null
    private var seeThrough: UnlitMaterial? = null
    private var closed = false

    /** Returns the poses displayed, including the pointer fallback when neither tracked hand is present. */
    fun frame(hands: Hands, pointer: HandPose? = null, held: BrushAt? = null, eyes: P3? = null): Hands {
        check(!closed)
        val shown = if (hands.left == null && hands.right == null && pointer != null) {
            if (pointer.side == HandSide.LEFT) Hands(left = pointer) else Hands(right = pointer)
        } else hands
        left.show(shown.left) { leftSkin.mesh(it, eyes) }
        right.show(shown.right) { rightSkin.mesh(it, eyes) }
        brush.show(held)
        return shown
    }

    override fun close() {
        if (closed) return
        closed = true
        root.destroy()
        left.release()
        right.release()
        brush.release()
        material?.close()
        material = null
        seeThrough?.close()
        seeThrough = null
    }

    private fun paint() = material ?: PaintedBatchRenderer.makeMaterial(
        tex = null, sampler = null, blending = BlendingMode.OPAQUE,
        culling = MaterialCullingMode.BACK, depthWrite = true,
    ).also { material = it }

    private fun veil() = seeThrough ?: PaintedBatchRenderer.makeMaterial(
        tex = null, sampler = null, blending = BlendingMode.TRANSPARENT,
        culling = MaterialCullingMode.BACK, depthWrite = true,
    ).also { seeThrough = it }

    /** A part of the stage whose shape is made anew as it moves. */
    private inner class Part(private val name: String) {
        private var brushLast: BrushAt? = null
        private var entity: ModelEntity? = null
        private var mesh: MeshResource? = null
        private var last: HandPose? = null

        fun show(pose: HandPose?, geometry: (HandPose) -> PaintedBatch) {
            if (pose == null) return hide()
            if (last?.side == pose.side && last?.joints == pose.joints) return
            if (put(geometry(pose), pose[HandJoint.WRIST])) last = pose
        }

        fun show(brush: BrushAt?) {
            if (brush == null) return hide()
            if (brush == brushLast) return
            if (put(HandModel.brushAlong(brush.center, brush.axis, brush.across, brush.wide), brush.center)) brushLast = brush
        }

        private fun hide() {
            entity?.components?.get(ModelComponent::class.java)?.isVisible = false
            last = null
            brushLast = null
        }

        private fun put(batch: PaintedBatch, pivot: P3): Boolean {
            center(batch, pivot)
            val existing = mesh
            val model = if (existing == null) {
                // Wrist-local bounds cover the sleeve, extended fingers and brush as the joint angles change.
                val bounds = BoundingBox(Vector3.ZERO, Vector3(2.5f, 2.5f, 2.5f))
                val prepared = PreparedBatchModels(batch, bounds, order = 0, isDynamic = true)
                val upload = PaintedBatchRenderer.uploadBatchRawMesh(prepared, isInk = false, "inkweaver_$name")
                mesh = upload
                ModelEntity(upload, if (batch.transparent) veil() else paint()).also {
                    it.setName(name)
                    root.addChild(it)
                    entity = it
                }
            } else {
                val moved = existing.updateRawMeshVertexBuffer(0) { it.asFloatBuffer().put(batch.positions); true }
                val shaded = existing.updateRawMeshVertexBuffer(2) { it.asFloatBuffer().put(batch.colors); true }
                if (!moved || !shaded) {
                    hide()
                    return false
                }
                requireNotNull(entity)
            }
            PaintedBatchRenderer.setTransform(model, pos = Vector3(pivot.x, pivot.y, pivot.z))
            model.components[ModelComponent::class.java]?.isVisible = true
            return true
        }

        fun release() {
            entity = null
            last = null
            brushLast = null
            mesh?.close()
            mesh = null
        }

        private fun center(batch: PaintedBatch, pivot: P3) {
            val p = batch.positions
            for (i in p.indices step 3) {
                p[i] -= pivot.x
                p[i + 1] -= pivot.y
                p[i + 2] -= pivot.z
            }
        }
    }
}
