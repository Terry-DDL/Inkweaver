package dev.inkweaver.app.paint

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import dev.inkweaver.app.content.smoothstep
import dev.inkweaver.app.form.Ridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * The unpainted landscape in which the sheet waits (IW-201): bare xuan paper for sky and floor and the worlds' own
 * ranges, very pale, with their mist. It owns no texture, so that no world's sky can change it. It never writes depth
 * and is drawn before everything of a world, which therefore fades in and out over it.
 */
internal class PaperPlace(private val drawOrderGroup: DrawOrderGroup, private val rangeOrigin: Vector3 = Vector3.ZERO) {
    val root = Entity().apply { setName("InkPaperPlace") }
    private val meshes = ArrayList<MeshResource>()
    private val materials = ArrayList<UnlitMaterial>()
    private val parts = ArrayList<Entity>()
    private var shown = true
    private var rangesShown = true
    private var released = false

    /** Sky and floor, at once: from the first frame there is paper all round. */
    fun build() {
        val sky = WorldSkyGround.buildSkyDome(segU = 32, segV = 16)
        add("PaperSky", recolour(sky) { PaperPlaceTones.sky(it.x, it.y, it.z) }, BlendingMode.OPAQUE, SKY_ORDER)
        val floor = WorldSkyGround.buildGroundDisc(segU = 48, segR = 8, y = FLOOR_Y)
        add("PaperFloor", recolour(floor) { PaperPlaceTones.floor(it.x, it.z) }, BlendingMode.OPAQUE, FLOOR_ORDER)
    }

    /** The far ranges, worked out off the main thread. */
    suspend fun addRanges() {
        val ranges = withContext(Dispatchers.Default) {
            Ridges.build(Ridge.PEAKS, MoodPalette.DAWN, SEED, detail = DETAIL).map { PaperPlaceTones.pale(it) }
        }
        if (released) return
        ranges.forEachIndexed { i, data -> add("PaperRange_$i", data, BlendingMode.TRANSPARENT, RANGE_ORDER + i, rangeOrigin) }
    }

    /** The pale ranges go while a world pushes up its own in their place (IW-223). */
    fun setRangesShown(show: Boolean) {
        if (show == rangesShown) return
        rangesShown = show
        for (e in parts.drop(SHEETS)) e.components[ModelComponent::class.java]?.isVisible = show && shown
    }

    fun setShown(show: Boolean) {
        if (show == shown) return
        shown = show
        for ((i, e) in parts.withIndex()) e.components[ModelComponent::class.java]?.isVisible = show && (i < SHEETS || rangesShown)
    }

    fun release() {
        released = true
        parts.clear()
        root.destroy(true)
        meshes.forEach { it.close() }; meshes.clear()
        materials.forEach { it.close() }; materials.clear()
    }

    private fun recolour(data: PreparedMeshData, tone: (Vector3) -> Color4): PreparedMeshData {
        val m = data.model
        return PreparedMeshData(
            MeshModel(positions = m.positions, triangleIndices = m.triangleIndices, normals = null, uv0 = m.uv0, colors = m.positions.map(tone)),
            data.bounds,
        )
    }

    private fun add(name: String, data: PreparedMeshData, blending: BlendingMode, order: Int, at: Vector3 = Vector3.ZERO) {
        val mesh = PaintedBatchRenderer.uploadMesh(data, "inkweaver_$name").also { meshes += it }
        val material = PaintedBatchRenderer.makeMaterial(null, null, blending, MaterialCullingMode.NONE, false, 1f).also { materials += it }
        val entity = ModelEntity(mesh, material).apply {
            setName(name)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, order)
            components[ModelComponent::class.java]?.isVisible = shown
        }
        PaintedBatchRenderer.setTransform(entity, pos = at)
        parts += entity
        root.addChild(entity)
    }

    companion object {
        /** The ranges of the waiting world of a drawing are built from the same seed, so that they are these. */
        const val SEED = 201L

        /** Sky and floor come first among the parts. */
        private const val SHEETS = 2

        /** All before [EnvironmentOrder.SKY_INK]. */
        private const val SKY_ORDER = -20
        private const val FLOOR_ORDER = -19
        private const val RANGE_ORDER = -18
        /** Under the ground of a world, so that the two never share a plane. */
        private const val FLOOR_Y = -0.05f
        /** Few strokes: they hardly show this pale. */
        private const val DETAIL = 0.3f
    }
}

/** The tones of the waiting place, all paler than a shade under the sheet. */
internal object PaperPlaceTones {
    /** The sheet is 0xF0E6D2: everything round it is darker than that and lighter than anything drawn. */
    const val HORIZON = 0xE2DAC8
    const val ZENITH = 0xCDC8BC
    const val FLOOR = 0xCFC6B2

    /** How much of a world's ink is left of a range. */
    const val FAINT = 0.3f

    /** Linear r, g, b of the way from [a] to [b]. */
    fun linear(a: Int, b: Int = a, k: Float = 0f): FloatArray {
        val x = Painter.rgb(a); val y = Painter.rgb(b)
        return FloatArray(3) { Painter.linear(x[it] + (y[it] - x[it]) * k) }
    }

    private fun mix(a: Int, b: Int, k: Float): Color4 = linear(a, b, k).let { Color4(it[0], it[1], it[2], 1f) }

    fun sky(x: Float, y: Float, z: Float): Color4 =
        mix(HORIZON, ZENITH, smoothstep(0.05f, 0.9f, y / sqrt(x * x + y * y + z * z).coerceAtLeast(0.001f)))

    /** Quiet underfoot, and the same as the horizon where it meets it. */
    fun floor(x: Float, z: Float): Color4 = mix(FLOOR, HORIZON, smoothstep(4f, 60f, sqrt(x * x + z * z)))

    /** A range of a world in its ink, taken most of the way to the paper. Its mist stays as it is. */
    fun paleColor(inkLinear: Float, paperLinear: Float): Float = paperLinear + (inkLinear - paperLinear) * FAINT

    /** How much of its ink a range keeps in the world where a drawing waits: more than on paper, still soft. */
    const val SOFT = 0.6f

    /** [batch] with its ink taken part of the way to the ink paper of [palette]. */
    fun soften(batch: PaintedBatch, palette: MoodPalette): PaintedBatch {
        val paper = Painter.rgb(palette.inkPaper).let { c -> FloatArray(3) { Painter.linear(c[it]) } }
        val ink = batch.inkColors.copyOf()
        for (i in ink.indices) if (i % 4 != 3) ink[i] = paper[i % 4] + (ink[i] - paper[i % 4]) * SOFT
        return PaintedBatch(
            texture = batch.texture, layer = batch.layer, transparent = batch.transparent, positions = batch.positions,
            uvs = batch.uvs, colors = batch.colors, inkColors = ink, indices = batch.indices,
            twoSided = batch.twoSided, subject = batch.subject, sways = batch.sways,
        )
    }

    fun pale(batch: PaintedBatch): PreparedMeshData {
        val n = batch.positions.size / 3
        val paper = linear(HORIZON)
        val ink = batch.inkColors
        val positions = List(n) { Vector3(batch.positions[it * 3], batch.positions[it * 3 + 1], batch.positions[it * 3 + 2]) }
        val colors = List(n) {
            Color4(paleColor(ink[it * 4], paper[0]), paleColor(ink[it * 4 + 1], paper[1]), paleColor(ink[it * 4 + 2], paper[2]), ink[it * 4 + 3])
        }
        var reach = 0f; var high = 0f
        for (p in positions) { reach = maxOf(reach, kotlin.math.abs(p.x), kotlin.math.abs(p.z)); high = maxOf(high, p.y) }
        return PreparedMeshData(
            MeshModel(
                positions = positions, triangleIndices = batch.indices.toList(), normals = null,
                uv0 = List(n) { Vector2(0.5f, 0.5f) }, colors = colors,
            ),
            BoundingBox(Vector3.ZERO, Vector3(reach, high, reach)),
        )
    }
}
