package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.TextureResource
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.touch.TouchReaction

/**
 * A short burst of pearls that rises where the seabed is touched (IW-16A). It reuses the pearl mesh and [BubbleColumn],
 * so nothing new is drawn: one hidden instanced batch of [BubbleColumn.COUNT] pearls, moved each frame while the burst
 * lasts and hidden otherwise. One burst at a time, which is enough for one touch at a time.
 */
internal class TouchBubbles private constructor(private val batch: MountedInstancedBatch) {
    private val ids = Array(BubbleColumn.COUNT) { it.toString() }
    private var startSec = 0f
    private var baseX = 0f
    private var baseZ = 0f
    private var running = false

    /** Begins a burst at ([x], [z]) on the seabed at world clock [nowSec]. */
    fun start(x: Float, z: Float, nowSec: Float) {
        baseX = x; baseZ = z; startSec = nowSec; running = true
        setVisible(true)
    }

    /** Ends, hides, and parks any active burst below the seabed when the world leaves its standing state. */
    fun stop() {
        if (!running) return
        running = false
        hideAndPark()
    }

    fun animate(nowSec: Float) {
        if (!running) return
        val since = nowSec - startSec
        val risen = TouchReaction.seabedRise(since)
        if (risen <= 0f && since > 0f) { running = false; hideAndPark(); return }
        val column = WorldItem(WorldKind.BUBBLES, baseX, 0f, baseZ, 0f, 1f)
        val pearls = BubbleColumn.pearls(column)
        for ((i, pearl) in pearls.withIndex()) {
            val pose = BubbleColumn.climb(InstancePose(pearl.x, pearl.y, pearl.z, pearl.yaw, pearl.scale), i, since)
            // Lift the whole column by how far the touch bubbles have risen, on top of each pearl's own climb.
            batch.instances.update(ids[i], pose.copy(y = pose.y + risen * (i.toFloat() / BubbleColumn.COUNT)).toTransform())
        }
    }

    /** Hides pearls and returns them to y = -10 so a bloom pass on Return cannot reveal a finished burst. */
    private fun hideAndPark() {
        setVisible(false)
        val parked = InstancePose(0f, -10f, 0f, 0f, 1f).toTransform()
        for (id in ids) batch.instances.update(id, parked)
    }

    private fun setVisible(on: Boolean) {
        // Toggle entity.enabled so applyInstancedBloom keeps ink/colour visibility intact when bloom is at 1.
        for (e in listOfNotNull(batch.inkEntity, batch.colorEntity, batch.colorOpaqueEntity)) e.enabled = on
    }

    fun triangles(): Int = batch.trianglesPerInstance * batch.count

    companion object {
        /** Mounts the hidden pearl batch for a sea world. The pearls start out of sight below the seabed. */
        fun enqueue(
            queue: ArrayDeque<UploadTask>,
            group: BatchGroup,
            drawOrderGroup: DrawOrderGroup,
            pearl: PreparedBatchModels,
            texture: (PaintTexture, Boolean) -> TextureResource?,
            sampler: (PaintTexture) -> MaterialTextureSampler?,
            onReady: (TouchBubbles) -> Unit,
        ) {
            val poses = List(BubbleColumn.COUNT) { InstancePose(0f, -10f, 0f, 0f, 1f) }
            PaintedBatchRenderer.enqueueInstancedBatch(queue, group, drawOrderGroup, poses, pearl, "touch_bubbles", texture, sampler) { mounted ->
                val bubbles = TouchBubbles(mounted)
                bubbles.setVisible(false)
                onReady(bubbles)
            }
        }
    }
}
