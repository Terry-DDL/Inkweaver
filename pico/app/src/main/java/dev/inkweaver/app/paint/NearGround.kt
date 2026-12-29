package dev.inkweaver.app.paint

import android.util.Log
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureParameter
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.Land

/**
 * The finely painted ground within 16 m, laid over the large ground disc. It keeps one pair of pictures on the GPU across
 * Enter and Return, so that the same drawing does not paint it again.
 */
internal class NearGround(private val root: Entity, private val drawOrderGroup: DrawOrderGroup, private val origin: Vector3) {
    private class Part(val entity: Entity, val material: UnlitMaterial, var triangles: Int) {
        var level: Pair<MeshResource, Int>? = null
    }

    private val pictures = SurfacePictures<NearGroundKey, TextureResource>(
        showInk = { bind(parts[INK], it) },
        showColor = { for ((i, p) in parts.withIndex()) if (i != INK) bind(p, it) },
        showCover = { bind(parts[WHOLE], it) },
        close = { it.close() },
    )
    private val meshes = ArrayList<MeshResource>()
    private var parts: List<Part> = emptyList()
    private val sampler = WorldTextures.makeClampSampler()
    private val reveal = Reveal()

    /** The picture that the mounted world needs. Any other one stays hidden. */
    private var wanted: NearGroundKey? = null
    private var bloom = 0f
    private var opacity = 0f
    private var handover = 0f
    private var inColour = false
    private var solidGround = false

    fun holds(key: NearGroundKey) = pictures.key == key

    fun enqueueMeshes(queue: ArrayDeque<UploadTask>, prepared: List<PreparedMeshData>) {
        queue += UploadTask("mesh_near_ground") {
            parts = prepared.mapIndexed { i, data ->
                val mesh = PaintedBatchRenderer.uploadMesh(data, "inkweaver_near_ground_$i").also { it.toGlobal(); meshes += it }
                val isOpaque = i == INNER_OPAQUE
                val material = PaintedBatchRenderer.makeMaterial(
                    null, sampler,
                    if (isOpaque) BlendingMode.OPAQUE else BlendingMode.TRANSPARENT,
                    MaterialCullingMode.NONE,
                    depthWrite = isOpaque,
                    opacity = if (isOpaque) 1f else 0f,
                )
                val entity = ModelEntity(mesh, material).apply {
                    setName("NearGround_$i")
                    components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, if (i == INK) EnvironmentOrder.NEAR_INK else EnvironmentOrder.NEAR_COLOR)
                    components[ModelComponent::class.java]?.isVisible = false
                }
                PaintedBatchRenderer.setTransform(entity, pos = origin)
                root.addChild(entity)
                Part(entity, material, data.model.triangleIndices.size / 3).also { it.level = mesh to it.triangles }
            }
        }
    }

    /** Lays the picture over the hills of a world, or level again with null (IW-53). The caller owns [draped]. */
    fun drape(draped: List<MeshResource>?, triangles: List<Int>?) {
        for ((i, p) in parts.withIndex()) {
            val (mesh, count) = p.level ?: continue
            p.entity.components[ModelComponent::class.java]?.mesh = draped?.get(i) ?: mesh
            p.triangles = triangles?.get(i) ?: count
        }
    }

    /** The draped picture sinks and rises with the hills under it. */
    fun standHills(height: Float) {
        for (p in parts) PaintedBatchRenderer.setTransform(p.entity, pos = origin, scale = Vector3(1f, height, 1f))
    }

    /** Names the picture of the world that is being mounted. */
    fun expect(key: NearGroundKey) {
        wanted = key
        reveal.reset()
        show()
    }

    /** Uploads the pictures of the world that is being mounted. If that fails, it goes on without its near ground. */
    fun enqueuePictures(queue: ArrayDeque<UploadTask>, key: NearGroundKey, bitmaps: WorldTextures.GroundBitmaps) = enqueue(queue, key, bitmaps) {
        pictures.settle()
        reveal.arrived(worldVisible = opacity > 0f)
        show()
    }

    /** Attaches pre-uploaded near-ground textures without blocking the main thread on `TextureResource.create`. */
    fun enqueueUploaded(queue: ArrayDeque<UploadTask>, key: NearGroundKey, pair: WorldTextures.UploadedTexPair) = enqueueUploaded(queue, key, pair) {
        pictures.settle()
        reveal.arrived(worldVisible = opacity > 0f)
        show()
    }

    /** Uploads the pictures of the world that comes next. They stay out of view until [take]. */
    fun enqueueNext(queue: ArrayDeque<UploadTask>, key: NearGroundKey, bitmaps: WorldTextures.GroundBitmaps) = enqueue(queue, key, bitmaps) {}

    /** Attaches pre-uploaded near-ground textures for the next world. They stay out of view until [take]. */
    fun enqueueNextUploaded(queue: ArrayDeque<UploadTask>, key: NearGroundKey, pair: WorldTextures.UploadedTexPair) = enqueueUploaded(queue, key, pair) {}

    private fun enqueueUploaded(queue: ArrayDeque<UploadTask>, key: NearGroundKey, pair: WorldTextures.UploadedTexPair, then: () -> Unit) {
        val col = pair.takeColor() ?: return
        val ink = pair.takeInk() ?: run { col.close(); return }
        pictures.addColor(col)
        pictures.addInk(key, ink)
        val tasks = listOf(UploadTask("tex_near_pair", then))
        queue += optionalTasks("near_ground_upload", tasks, { Log.w("InkweaverWorld", it) }) {
            pictures.dropNext()
            show()
        }
    }

    private fun enqueue(queue: ArrayDeque<UploadTask>, key: NearGroundKey, bitmaps: WorldTextures.GroundBitmaps, then: () -> Unit) {
        val tasks = listOf(
            UploadTask("tex_near_c") { pictures.addColor(WorldTextures.uploadBitmap(bitmaps.color, "inkweaver_near_c", premultiplied = false)) },
            UploadTask("tex_near_m") { pictures.addInk(key, WorldTextures.uploadBitmap(bitmaps.ink, "inkweaver_near_m", premultiplied = false)) },
            UploadTask("tex_near_pair", then),
        )
        queue += optionalTasks("near_ground_upload", tasks, { Log.w("InkweaverWorld", it) }) {
            bitmaps.recycle()
            pictures.dropNext()
            show()
        }
    }

    /** The world with [key] now stands alone, with the pictures that waited for it, if there are any. */
    fun take(key: NearGroundKey) {
        pictures.settle()
        expect(key)
    }

    fun dropNext() = pictures.dropNext()

    /** [handover] goes from 0 to 1 while the next world takes over, in ink or [inColour]. */
    fun apply(bloomProgress: Float, worldOpacity: Float, handover: Float, solidGround: Boolean = false, inColour: Boolean = false) {
        this.inColour = inColour
        bloom = bloomProgress
        opacity = worldOpacity
        this.handover = handover
        this.solidGround = solidGround
        if (handover > 0f) pictures.cover(inColour)
        show()
    }

    /** Fades a picture in that arrived after the world was already in view. */
    fun advance(timeSec: Float) {
        if (reveal.advance(timeSec)) show()
    }

    fun accumulateDrawn(addIfVisible: (Entity?, Int) -> Unit) {
        for (p in parts) addIfVisible(p.entity, p.triangles)
    }

    private fun show() {
        val shown = if (wanted != null && pictures.key == wanted) opacity * reveal.amount else 0f
        val weights = nearGroundWeights(bloom)
        val changing = handover > 0f
        val useSplitOpaque = solidGround && !changing && parts.size >= 6 && weights[WHOLE] * shown >= 0.995f
        for ((i, p) in parts.withIndex()) {
            // The old ink stays under the next one, or goes when there is none.
            val weight = when {
                i == INNER_OPAQUE || i == OUTER_FEATHER -> if (useSplitOpaque) 1f else 0f
                i == WHOLE && useSplitOpaque -> 0f
                !changing -> weights[i] * shown
                // The next colour lies in the ink layer, and the old colour goes off it.
                inColour && pictures.hasNext -> if (i == INK) shown else weights[i] * shown * (1f - handover)
                i == INK -> shown * if (pictures.hasNext) 1f else 1f - handover
                i == WHOLE && pictures.hasNext -> handover * opacity
                else -> 0f
            }
            val o = weight.coerceIn(0f, 1f)
            p.entity.components[ModelComponent::class.java]?.isVisible = o > 0.005f
            if (i != INNER_OPAQUE) p.material.setOpacity(o)
        }
    }

    private fun bind(part: Part, texture: TextureResource) = part.material.setBaseColorTextureParameter(MaterialTextureParameter(texture, sampler))

    fun release() {
        wanted = null
        pictures.release()
        parts.forEach { it.material.close() }
        parts = emptyList()
        meshes.forEach { it.close() }
        meshes.clear()
    }

    companion object {
        private const val INK = 0
        private const val WHOLE = 3
        private const val INNER_OPAQUE = 4
        private const val OUTER_FEATHER = 5

        /** In the order of [nearGroundWeights]: ink, two soft rings that carry the colour outward, whole disc, then steady-state opaque core + feathered rim. */
        fun prepareMeshes(land: Land = Land.FLAT, light: FloatArray = Painter.LIGHT): List<PreparedMeshData> {
            val r = GroundPainting.WIDTH / 2
            fun ring(from: Float, to: Float, featherIn: Float, featherOut: Float, wobble: Float) =
                WorldSkyGround.buildSoftGroundRing(from, to, featherIn, featherOut, wobble, segU = 96, segR = 6, y = HEIGHT, uvRadius = r, land = land, light = light)
            // Inside 10.8 m the near-ground bitmap has alpha 1.0 everywhere, so drawing it opaque lets transparent shadows land on top (IW-64).
            return listOf(
                ring(0f, r, 0f, 0f, 0f),
                ring(0f, 6.5f, 0f, 3.2f, 0.8f),
                ring(3.5f, r, 2.8f, 0f, 0f),
                ring(0f, r, 0f, 0f, 0f),
                ring(0f, 10.8f, 0f, 0f, 0f),
                ring(10.6f, r, 0f, 0f, 0f),
            )
        }

        /** Above the large ground and its rings, below the ripples and everything that stands on y = 0. */
        private const val HEIGHT = -0.012f
    }
}
