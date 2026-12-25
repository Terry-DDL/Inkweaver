package dev.inkweaver.app.paint

import android.graphics.Bitmap
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import dev.inkweaver.app.form.Land
import kotlin.math.sin

/** Pictures and shapes of [SeaLight], made in the background. */
internal class PreparedSeaLight(
    val net: Bitmap,
    val caustics: PreparedMeshData,
    val surface: PreparedMeshData,
    val shafts: List<PreparedMeshData>,
    netTexture: TextureResource? = null,
) {
    private val netTexRef = java.util.concurrent.atomic.AtomicReference<TextureResource?>(netTexture)
    fun takeNetTexture(): TextureResource? = netTexRef.getAndSet(null)

    /**
     * One [PreparedBatchModels] per layer, in the same order the layers mount: caustics, surface, then the shafts.
     * They carry the background-uploaded `RawMesh`, exactly as the batches of #34 do, with a single owner here until
     * [SeaLight.enqueue] takes them. Empty until [preupload] runs; mounting falls back to the boxed path when so.
     */
    private val meshModels: List<PreparedBatchModels> =
        (listOf(caustics, surface) + shafts).map { PaintedBatchRenderer.fromMeshData(it) }

    val causticsMesh: PreparedBatchModels get() = meshModels[0]
    val surfaceMesh: PreparedBatchModels get() = meshModels[1]
    val shaftMeshes: List<PreparedBatchModels> get() = meshModels.subList(2, meshModels.size)

    /** Uploads every layer's colour `RawMesh` in the background alongside the scene. One owner; closed by [closeTextures]. */
    fun preupload(checkCancel: () -> Unit) {
        for ((idx, m) in meshModels.withIndex()) m.preuploadColorOnly("sea_light_$idx", checkCancel)
    }

    /** Frees the net texture and every layer mesh that was pre-uploaded but not taken (cancel, failure, eviction). */
    fun closeTextures() {
        netTexRef.getAndSet(null)?.close()
        for (m in meshModels) m.closeMeshes()
    }
}

/**
 * The light of a painted sea: the water surface overhead, a faint net of light on the seabed and a few broad shafts. Four
 * transparent layers. The materials cannot shift a texture, so whole layers drift by less than their soft edges are wide.
 */
internal class SeaLight private constructor(private val group: BatchGroup, private val drawOrderGroup: DrawOrderGroup) {
    private class Layer(val entity: Entity, val material: UnlitMaterial, val triangles: Int, val strength: Float)

    private var net: TextureResource? = null
    private var caustics: Layer? = null
    private var surface: Layer? = null
    private val shafts = ArrayList<Layer>()
    private var shown = 0f

    private val layers get() = listOfNotNull(caustics, surface) + shafts

    /** At bloom [p] and opacity [w]. Drops quadratically on return so no pale surface band lingers over the room. */
    fun apply(p: Float, w: Float) {
        val fade = if (w < 0.08f) 0f else w * w
        shown = fade * (0.45f + 0.55f * p)
        for (l in layers) {
            l.entity.components[ModelComponent::class.java]?.isVisible = shown > 0.005f
            l.material.setOpacity(shown * l.strength)
        }
    }

    fun animate(timeSec: Float) {
        caustics?.let { PaintedBatchRenderer.setTransform(it.entity, Vector3(DRIFT * sin(timeSec * 0.11f), 0f, DRIFT * cos(timeSec * 0.083f))) }
        surface?.let { PaintedBatchRenderer.setTransform(it.entity, Vector3(2.5f * sin(timeSec * 0.06f), 0f, 2.5f * cos(timeSec * 0.047f)), EulerAngles(0f, 4f * sin(timeSec * 0.03f), 0f)) }
        for ((n, l) in shafts.withIndex()) {
            val side = if (n == 0) 1f else -1f
            PaintedBatchRenderer.setTransform(l.entity, eulerDeg = EulerAngles(0f, side * 2.5f * sin(timeSec * 0.05f + n), 0f))
            l.material.setOpacity(shown * l.strength * (0.8f + 0.2f * sin(timeSec * 0.17f + n * 2.6f)))
        }
    }

    fun accumulateDrawn(addIfVisible: (Entity?, Int) -> Unit) {
        for (l in layers) addIfVisible(l.entity, l.triangles)
    }

    fun release() {
        net?.close()
        net = null
    }

    /** Mounts one layer from its pre-uploaded `RawMesh` when present, or uploads the boxed [data] on the main thread. */
    private fun mount(models: PreparedBatchModels, data: PreparedMeshData, name: String, order: Int, strength: Float, sampler: MaterialTextureSampler?): Layer {
        val mesh = (models.takeColorMesh() ?: PaintedBatchRenderer.uploadMesh(data, "inkweaver_$name")).also { group.meshes += it }
        return finishLayer(mesh, data, name, order, strength, sampler)
    }

    private fun finishLayer(mesh: MeshResource, data: PreparedMeshData, name: String, order: Int, strength: Float, sampler: MaterialTextureSampler?): Layer {
        val material = PaintedBatchRenderer.makeMaterial(net.takeIf { sampler != null }, sampler, BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, false, 0f).also { group.materials += it }
        val entity = ModelEntity(mesh, material).apply {
            setName(name)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, order)
            components[ModelComponent::class.java]?.isVisible = false
        }
        group.rootEntity.addChild(entity)
        group.entities += entity
        return Layer(entity, material, data.model.triangleIndices.size / 3, strength)
    }

    companion object {
        /** How far the net on the seabed wanders, in metres. */
        private const val DRIFT = 1.4f
        private const val SHAFTS = 9
        private const val TOP = 13f
        /** Sand in the sun, for the net of light. */
        private const val SUNLIT = 0xffeeb0

        fun prepare(palette: MoodPalette, seed: Long, land: Land = Land.FLAT): PreparedSeaLight {
            val shapes = shapes(palette, seed, land)
            return PreparedSeaLight(WaterPictures.net(), shapes[0], shapes[1], shapes.drop(2))
        }

        /** Caustics, surface, then the two groups of shafts. */
        internal fun shapes(palette: MoodPalette, seed: Long, land: Land = Land.FLAT): List<PreparedMeshData> {
            val water = checkNotNull(palette.water)
            val above = Painter.rgb(water.above)
            val glow = pale(above, 0.35f)
            val warm = Painter.rgb(SUNLIT).let { sand -> pale(FloatArray(3) { (above[it] + sand[it]) / 2 }, 0.2f) }
            val dice = Dice(seed * 41 + 13)
            val beams = List(SHAFTS) { n -> Beam(2 * PI.toFloat() * (n + dice.range(-0.25f, 0.25f)) / SHAFTS, dice.range(13f, 25f), dice.range(1.5f, 3.4f), dice.range(0f, 90f)) }
            // Under water a composed place has its brightest shafts over the landmark: the light from above (IW-53).
            val over = land.way?.let { way ->
                val at = atan2(way.landmarkZ, way.landmarkX); val far = hypot(way.landmarkX, way.landmarkZ)
                List(3) { Beam(at + (it - 1) * 0.09f, far - 2f + it, 3.6f - it * 0.5f, 20f * it + 7f) }
            }
            return listOf(
                tinted(WorldSkyGround.buildSoftGroundRing(0f, 16f, 0f, 11f, 0f, segU = 48, segR = 6, y = -0.008f, uvRadius = 1.35f, land = land), warm, stretch = 1.3f),
                tinted(WorldSkyGround.buildSoftGroundRing(0f, 42f, 0f, 30f, 0f, segU = 48, segR = 8, y = TOP, uvRadius = 5.5f), glow, stretch = 2.2f),
            ) + beams.withIndex().groupBy({ it.index % 2 }, { it.value }).values.mapIndexed { n, group -> shafts(if (n == 0 && over != null) group + over else group, glow) }
        }

        fun enqueue(queue: ArrayDeque<UploadTask>, group: BatchGroup, drawOrderGroup: DrawOrderGroup, prepared: PreparedSeaLight, sampler: MaterialTextureSampler, preuploadedNet: TextureResource? = null): SeaLight {
            val light = SeaLight(group, drawOrderGroup)
            val preNet = preuploadedNet ?: prepared.takeNetTexture()
            if (preNet != null) {
                light.net = preNet
            } else {
                queue += UploadTask("tex_sea_net") { light.net = WorldTextures.uploadBitmap(prepared.net, "inkweaver_sea_net", premultiplied = false) }
            }
            queue += UploadTask("sea_caustics") { light.caustics = light.mount(prepared.causticsMesh, prepared.caustics, "sea_caustics", EnvironmentOrder.CAUSTICS, 0.24f, sampler) }
            queue += UploadTask("sea_surface") { light.surface = light.mount(prepared.surfaceMesh, prepared.surface, "sea_surface", EnvironmentOrder.SEA_SURFACE, 0.38f, sampler) }
            val shaftMeshes = prepared.shaftMeshes
            for ((n, s) in prepared.shafts.withIndex()) queue += UploadTask("sea_shafts_$n") { light.shafts += light.mount(shaftMeshes[n], s, "sea_shafts_$n", EnvironmentOrder.LIGHT_SHAFTS + n, 1f, null) }
            return light
        }

        private fun pale(c: FloatArray, white: Float): Color4 {
            fun part(k: Int) = Painter.linear(Painter.mix(c[k], 1f, white))
            return Color4(part(0), part(1), part(2), 1f)
        }

        private class Beam(val angle: Float, val far: Float, val wide: Float, val streaks: Float)

        /** Upright ribbons that face the middle, lean with the light and widen toward the seabed. All softness is in the vertices. */
        private fun shafts(beams: List<Beam>, glow: Color4): PreparedMeshData {
            val across = 12; val down = 7
            val pos = ArrayList<Vector3>(); val col = ArrayList<Color4>(); val idx = ArrayList<Int>()
            for (b in beams) {
                val x0 = cos(b.angle) * b.far; val z0 = sin(b.angle) * b.far; val sx = -sin(b.angle); val sz = cos(b.angle)
                val first = pos.size
                for (j in 0..down) for (i in 0..across) {
                    val t = j.toFloat() / down; val s = i * 2f / across - 1; val fall = t * TOP
                    val aside = s * b.wide * (0.55f + 0.75f * t)
                    pos += Vector3(x0 + sx * aside + fall * 0.32f, TOP - fall * 0.97f, z0 + sz * aside + fall * 0.10f)
                    val edge = (1 - s * s).let { it * it }
                    val streak = 0.45f + 0.75f * Noise.value(s * 3.1f + b.streaks, 0.5f, 0.5f)
                    val length = Painter.step(0f, 0.35f, t) * (1 - Painter.step(0.45f, 1f, t))
                    col += Color4(glow.red, glow.green, glow.blue, 0.36f * edge * streak * length)
                }
                for (j in 0 until down) for (i in 0 until across) {
                    val a = first + j * (across + 1) + i; val c = a + across + 1
                    idx += listOf(a, c, a + 1, a + 1, c, c + 1)
                }
            }
            return PreparedMeshData(MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = null, colors = col), BoundingBox(Vector3(0f, TOP / 2, 0f), Vector3(36f, TOP / 2, 36f)))
        }

        /** [stretch] makes the meshes of the net longer than wide, as waves are painted. */
        private fun tinted(mesh: PreparedMeshData, glow: Color4, stretch: Float): PreparedMeshData {
            val m = mesh.model
            return PreparedMeshData(MeshModel(positions = m.positions, triangleIndices = m.triangleIndices, normals = null, uv0 = m.uv0!!.map { Vector2(it.x / stretch, it.y) }, colors = m.colors!!.map { Color4(glow.red, glow.green, glow.blue, it.alpha) }), mesh.bounds)
        }
    }
}
