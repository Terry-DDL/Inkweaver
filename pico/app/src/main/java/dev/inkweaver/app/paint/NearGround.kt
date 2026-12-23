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

/**
 * The finely painted ground within 16 m, laid over the large ground disc. It keeps one pair of pictures on the GPU across
 * Enter and Return, so that the same drawing does not paint it again.
 */
internal class NearGround(private val root: Entity, private val drawOrderGroup: DrawOrderGroup, private val origin: Vector3) {
    private class Part(val entity: Entity, val material: UnlitMaterial, val triangles: Int)

    private val slot = AtomicTextureKey<NearGroundKey>()
    private val textures = ArrayList<TextureResource>()
    private val waiting = ArrayList<TextureResource>()
    private val meshes = ArrayList<MeshResource>()
    private var parts: List<Part> = emptyList()
    private val sampler = WorldTextures.makeClampSampler()
    private val reveal = Reveal()

    /** The picture that the mounted world needs. Any other one stays hidden. */
    private var wanted: NearGroundKey? = null
    private var bloom = 0f
    private var opacity = 0f

    fun holds(key: NearGroundKey) = slot.key == key

    fun enqueueMeshes(queue: ArrayDeque<UploadTask>, prepared: List<PreparedMeshData>) {
        queue += UploadTask("mesh_near_ground") {
            parts = prepared.mapIndexed { i, data ->
                val mesh = PaintedBatchRenderer.uploadMesh(data, "inkweaver_near_ground_$i").also { meshes += it }
                val material = PaintedBatchRenderer.makeMaterial(null, sampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f)
                val entity = ModelEntity(mesh, material).apply {
                    setName("NearGround_$i")
                    components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, if (i == INK) EnvironmentOrder.NEAR_INK else EnvironmentOrder.NEAR_COLOR)
                    components[ModelComponent::class.java]?.isVisible = false
                }
                PaintedBatchRenderer.setTransform(entity, pos = origin)
                root.addChild(entity)
                Part(entity, material, data.model.triangleIndices.size / 3)
            }
        }
    }

    /** Names the picture of the world that is being mounted. */
    fun expect(key: NearGroundKey) {
        wanted = key
        reveal.reset()
        show()
    }

    /** Uploads one picture per task, then binds both in one step. If that fails, the world goes on without its near ground. */
    fun enqueuePictures(queue: ArrayDeque<UploadTask>, key: NearGroundKey, pictures: WorldTextures.GroundBitmaps) {
        val tasks = listOf(
            UploadTask("tex_near_c") {
                dropWaiting()
                waiting += WorldTextures.uploadBitmap(pictures.color, "inkweaver_near_c", premultiplied = false)
            },
            UploadTask("tex_near_m") { waiting += WorldTextures.uploadBitmap(pictures.ink, "inkweaver_near_m", premultiplied = false) },
            UploadTask("tex_near_pair") { bindWaiting(key) },
        )
        queue += optionalTasks("near_ground_upload", tasks, { Log.w("InkweaverWorld", it) }) {
            pictures.recycle()
            dropWaiting()
            show()
        }
    }

    private fun bindWaiting(key: NearGroundKey) {
        val (color, ink) = waiting
        slot.bindPair(
            key,
            bindColor = { for ((i, p) in parts.withIndex()) if (i != INK) p.material.setBaseColorTextureParameter(MaterialTextureParameter(color, sampler)) },
            bindInk = { parts[INK].material.setBaseColorTextureParameter(MaterialTextureParameter(ink, sampler)) },
        )
        textures.forEach { it.close() }
        textures.clear()
        textures += waiting
        waiting.clear()
        reveal.arrived(worldVisible = opacity > 0f)
        show()
    }

    fun apply(bloomProgress: Float, worldOpacity: Float) {
        bloom = bloomProgress
        opacity = worldOpacity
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
        val shown = if (wanted != null && slot.key == wanted) opacity * reveal.amount else 0f
        val weights = nearGroundWeights(bloom)
        for ((i, p) in parts.withIndex()) {
            val o = (weights[i] * shown).coerceIn(0f, 1f)
            p.entity.components[ModelComponent::class.java]?.isVisible = o > 0.005f
            p.material.setOpacity(o)
        }
    }

    private fun dropWaiting() {
        waiting.forEach { it.close() }
        waiting.clear()
    }

    fun release() {
        slot.clear()
        wanted = null
        dropWaiting()
        textures.forEach { it.close() }
        textures.clear()
        parts.forEach { it.material.close() }
        parts = emptyList()
        meshes.forEach { it.close() }
        meshes.clear()
    }

    companion object {
        private const val INK = 0

        /** In the order of [nearGroundWeights]: ink, two soft rings that carry the colour outward, the whole disc. */
        fun prepareMeshes(): List<PreparedMeshData> {
            val r = GroundPainting.WIDTH / 2
            fun ring(from: Float, to: Float, featherIn: Float, featherOut: Float, wobble: Float) =
                WorldSkyGround.buildSoftGroundRing(from, to, featherIn, featherOut, wobble, segU = 96, segR = 6, y = HEIGHT, uvRadius = r)
            // The picture fades out before its edge, so only the inner ring needs a soft one.
            return listOf(ring(0f, r, 0f, 0f, 0f), ring(0f, 6.5f, 0f, 3.2f, 0.8f), ring(3.5f, r, 2.8f, 0f, 0f), ring(0f, r, 0f, 0f, 0f))
        }

        /** Above the large ground and its rings, below the ripples and everything that stands on y = 0. */
        private const val HEIGHT = -0.012f
    }
}
