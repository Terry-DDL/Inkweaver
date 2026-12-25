package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.TextureResource

/** Background-prepared static instanced field (grass, flowers, reeds, snow heaps). */
class PreparedFieldModels(
    val name: String,
    val poses: List<InstancePose>,
    val models: PreparedBatchModels,
    val layer: PaintLayer,
)

/** Draw-order assignment guaranteeing: opaque < fields < transparent < movers < shadows. */
class OrderedWorldPlan<B, F, M>(
    val opaque: List<Pair<B, Int>>,
    val fields: List<Pair<F, Int>>,
    val transparent: List<Pair<B, Int>>,
    val movers: List<Pair<M, Int>>,
    val shadowOrder: Int?,
)

/** Pure helpers for field draw order, bloom windows, and static instanced mounting. */
object MeadowMount {
    val MOVER_BLOOM_WINDOW: Pair<Float, Float> = 0.36f to 0.68f

    fun bloomWindowFor(layer: PaintLayer): Pair<Float, Float> = when (layer) {
        PaintLayer.SCULPTURE -> 0.00f to 0.22f
        PaintLayer.NEAR -> 0.26f to 0.47f
        PaintLayer.MIDDLE -> 0.46f to 0.70f
        PaintLayer.RIDGES -> 0.58f to 0.86f
    }

    fun <B, F, M> assignDrawOrders(
        batches: List<B>,
        isTransparent: (B) -> Boolean,
        fields: List<F>,
        movers: List<M>,
        hasShadows: Boolean,
        startOrder: Int = EnvironmentOrder.WORLD,
        step: Int = 2,
    ): OrderedWorldPlan<B, F, M> {
        var order = startOrder
        val opaqueOut = ArrayList<Pair<B, Int>>()
        for (b in batches) {
            if (!isTransparent(b)) {
                opaqueOut += b to order
                order += step
            }
        }
        val fieldsOut = ArrayList<Pair<F, Int>>(fields.size)
        for (f in fields) {
            fieldsOut += f to order
            order += step
        }
        val transparentOut = ArrayList<Pair<B, Int>>()
        for (b in batches) {
            if (isTransparent(b)) {
                transparentOut += b to order
                order += step
            }
        }
        val moversOut = ArrayList<Pair<M, Int>>(movers.size)
        for (m in movers) {
            moversOut += m to order
            order += step
        }
        val shadowOrder = if (hasShadows) EnvironmentOrder.LIGHT_SHAFTS - 2 else null
        return OrderedWorldPlan(opaqueOut, fieldsOut, transparentOut, moversOut, shadowOrder)
    }

    /** The order of mounting, not of drawing: what is near comes first, so that a slow device never shows an empty foreground. */
    fun <T> nearestFirst(things: List<T>, layerOf: (T) -> PaintLayer): List<T> = things.sortedBy(layerOf)

    fun prepareFields(
        orderedFields: List<Pair<PaintedField, Int>>,
        checkCancel: () -> Unit,
    ): List<PreparedFieldModels> = orderedFields.map { (field, order) ->
        checkCancel()
        val poses = InstancePose.fromFieldCopies(field.copies, PaintedField.STRIDE)
        val models = PaintedBatchRenderer.prepareModels(field.batch, order)
        PreparedFieldModels(field.name, poses, models, field.batch.layer)
    }

    fun enqueueField(
        queue: MutableList<UploadTask>,
        group: BatchGroup,
        drawOrderGroup: DrawOrderGroup,
        field: PreparedFieldModels,
        label: String,
        parent: Entity,
        resolveTexture: (PaintTexture, Boolean) -> TextureResource?,
        resolveSampler: (PaintTexture) -> MaterialTextureSampler?,
        onMounted: ((MountedInstancedBatch) -> Unit)? = null,
    ) {
        PaintedBatchRenderer.enqueueInstancedBatch(
            queue = queue,
            group = group,
            drawOrderGroup = drawOrderGroup,
            poses = field.poses,
            models = field.models,
            label = label,
            resolveTexture = resolveTexture,
            resolveSampler = resolveSampler,
            bloomWindow = bloomWindowFor(field.layer),
            parent = parent,
            onMounted = onMounted,
        )
    }
}
