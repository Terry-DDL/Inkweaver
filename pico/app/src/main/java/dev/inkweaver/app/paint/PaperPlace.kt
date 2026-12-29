package dev.inkweaver.app.paint

import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import dev.inkweaver.app.content.CocoonMotion
import dev.inkweaver.app.content.smoothstep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.math.abs
import kotlin.math.sin

/**
 * The unpainted landscape in which the sheet waits (IW-201, IW-407): xuan paper for sky and floor, and on it the
 * ink painting of [PaperLand]. It owns no texture, so that no world's sky can change it. It never writes depth
 * and is drawn before everything of a world, which therefore fades in and out over it.
 */
internal class PaperPlace(private val drawOrderGroup: DrawOrderGroup, private val rangeOrigin: Vector3 = Vector3.ZERO) {
    val root = Entity().apply { setName("InkPaperPlace") }
    private val meshes = ArrayList<MeshResource>()
    private val materials = ArrayList<UnlitMaterial>()
    private val sheets = ArrayList<Entity>()
    private class Painted(val entity: Entity, val material: UnlitMaterial) {
        /** How far it has soaked into the paper. */
        var soaked = 0f
    }
    /** Each part by the steps of direction in which it arrives. */
    private val land = LinkedHashMap<InkPart, MutableMap<Int, Painted>>()
    /** Somebody can see the land. */
    private val seen = MutableStateFlow(false)
    private var shown = true
    private var rangesShown = true
    private var share = 1f
    /** The sheet has stood open once: from then on the land may come. */
    private var opened = false
    private var released = false
    /** The sheet's panel has given way to paper that writes no depth. */
    private var sheetAway = false
    private var mask: Entity? = null

    /** Sky and floor, at once: from the first frame there is paper all round. */
    fun build() {
        val sky = WorldSkyGround.buildSkyDome(segU = 44, segV = 22)
        sheets += add("PaperSky", recolour(sky) { PaperPlaceTones.sky(it.x, it.y, it.z) }, BlendingMode.OPAQUE, SKY_ORDER).entity
        val floor = WorldSkyGround.buildGroundDisc(segU = 48, segR = 8, y = FLOOR_Y)
        sheets += add("PaperFloor", recolour(floor) { PaperPlaceTones.floor(it.x, it.z) }, BlendingMode.OPAQUE, FLOOR_ORDER).entity
        buildMask()
    }

    /**
     * Unseen, just behind the sheet: it only writes depth, after the paper all round and before the land, so that no
     * land is drawn over the sheet once the panel that hid it is gone (IW-434).
     */
    private fun buildMask() {
        val columns = PaperPlaceTones.MASK_COLUMNS
        val places = (0..columns).flatMap { c ->
            listOf(-1f, 1f).map { side -> PaperPlaceTones.mask(2f * c / columns - 1f, side).let { Vector3(it[0], it[1], it[2]) } }
        }
        val triangles = (0 until columns).flatMap { c -> (c * 2).let { listOf(it, it + 2, it + 3, it, it + 3, it + 1) } }
        val data = PreparedMeshData(
            MeshModel(positions = places, triangleIndices = triangles, normals = null, uv0 = places.map { Vector2(0.5f, 0.5f) }, colors = places.map { Color4(1f, 1f, 1f, 1f) }),
            BoundingBox(Vector3.ZERO, Vector3(CocoonMotion.RADIUS, places.maxOf { abs(it.y) }, CocoonMotion.RADIUS)),
        )
        val made = add("PaperSheetMask", data, BlendingMode.TRANSPARENT, FLOOR_ORDER, opacity = MASK_OPACITY, depthWrite = true)
        made.entity.components[ModelComponent::class.java]?.isVisible = false
        mask = made.entity
    }

    /** See [sheetAway]. */
    fun setSheetAway(away: Boolean) {
        if (away == sheetAway) return
        sheetAway = away
        showAll()
    }

    /**
     * The painted land, worked out off the main thread. It soaks into the paper once, after [open], outward from
     * behind the sheet, and
     * then stays alive for as long as the caller lets this run: mist drifts, cranes cross, the boat stirs.
     */
    suspend fun addRanges() {
        uploadLand()
        whileSeen(seen, { released }, System::nanoTime, { delay(TICK_MILLIS) }) { time ->
            for ((part, bands) in land) for ((band, painted) in bands) {
                val soaked = PaperPlaceTones.arrival(part, band, time)
                if (soaked != painted.soaked) { painted.soaked = soaked; painted.material.setOpacity(soaked * share) }
            }
            turn(InkPart.MIST, time * MIST_DEGREES)
            // The cranes go to the right, the other way round from the angle.
            turn(InkPart.CRANES, -time * CRANE_DEGREES)
            turn(InkPart.BOAT, BOAT_DEGREES * sin(time * 0.16f))
        }
    }

    /** A function of its own, so that the land's vertices are let go once they are uploaded. */
    private suspend fun uploadLand() {
        val meshes = withContext(Dispatchers.Default) {
            PaperLand(SEED, rangeOrigin.z).build().flatMap { (part, mesh) ->
                mesh.byBand().map { (band, piece) -> Triple(part, band, prepare(piece)) }
            }
        }
        for ((part, band, data) in meshes) {
            if (released) return
            val at = if (part == InkPart.WATER) Vector3(0f, WATER_Y, 0f) else rangeOrigin
            land.getOrPut(part) { LinkedHashMap() }[band] =
                add("Paper_${part}_$band", data, BlendingMode.TRANSPARENT, RANGE_ORDER + part.ordinal, at, opacity = 0f)
            yield()
        }
    }

    private fun turn(part: InkPart, degrees: Float) {
        for (painted in land[part]?.values ?: return) {
            PaintedBatchRenderer.setTransform(painted.entity, pos = rangeOrigin, eulerDeg = EulerAngles(0f, degrees % 360f, 0f))
        }
    }

    /** The pale ranges go while a world pushes up its own in their place (IW-223). */
    fun setRangesShown(show: Boolean) {
        if (show == rangesShown) return
        rangesShown = show
        showAll()
    }

    /** The sheet stands open. */
    fun open() {
        if (opened) return
        opened = true
        Log.i("InkweaverLand", "the land arrives")
        showAll()
    }

    /** How much of the arrived land is seen, see [PaperPlaceTones.landShare]. */
    fun setLandShare(value: Float) {
        if (value == share) return
        share = value
        for (bands in land.values) for (p in bands.values) p.material.setOpacity(p.soaked * share)
        showAll()
    }

    fun setShown(show: Boolean) {
        if (show == shown) return
        shown = show
        showAll()
    }

    private fun showAll() {
        for (e in sheets) e.components[ModelComponent::class.java]?.isVisible = shown
        val landShown = shown && rangesShown && share > UNSEEN
        for (bands in land.values) for (p in bands.values) p.entity.components[ModelComponent::class.java]?.isVisible = landShown
        seen.value = landShown && opened
        // Only while there is land to keep off the sheet: nothing of a world is ever behind it.
        mask?.components?.get(ModelComponent::class.java)?.isVisible = landShown && sheetAway
    }

    fun release() {
        released = true
        // Whoever waits for the land to be seen wakes and ends.
        seen.value = true
        sheets.clear()
        mask = null
        land.clear()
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

    private fun prepare(mesh: InkMesh): PreparedMeshData {
        val n = mesh.vertices
        val p = mesh.positions
        val c = mesh.colors
        var reach = 0f; var high = 0f
        for (i in 0 until n) { reach = maxOf(reach, abs(p[i * 3]), abs(p[i * 3 + 2])); high = maxOf(high, p[i * 3 + 1]) }
        return PreparedMeshData(
            MeshModel(
                positions = List(n) { Vector3(p[it * 3], p[it * 3 + 1], p[it * 3 + 2]) },
                triangleIndices = List(mesh.triangles * 3) { mesh.indices[it] }, normals = null,
                uv0 = List(n) { Vector2(0.5f, 0.5f) },
                colors = List(n) { Color4(c[it * 4], c[it * 4 + 1], c[it * 4 + 2], c[it * 4 + 3]) },
            ),
            BoundingBox(Vector3.ZERO, Vector3(reach, high, reach)),
        )
    }

    private fun add(name: String, data: PreparedMeshData, blending: BlendingMode, order: Int, at: Vector3 = Vector3.ZERO, opacity: Float = 1f, depthWrite: Boolean = false): Painted {
        val mesh = PaintedBatchRenderer.uploadMesh(data, "inkweaver_$name").also { meshes += it }
        val material = PaintedBatchRenderer.makeMaterial(null, null, blending, MaterialCullingMode.NONE, depthWrite, opacity).also { materials += it }
        val entity = ModelEntity(mesh, material).apply {
            setName(name)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrderGroup, order)
            components[ModelComponent::class.java]?.isVisible = shown && (blending == BlendingMode.OPAQUE || (rangesShown && share > UNSEEN))
        }
        PaintedBatchRenderer.setTransform(entity, pos = at)
        root.addChild(entity)
        return Painted(entity, material)
    }

    companion object {
        /** The ranges of the waiting world of a drawing are built from the same seed, so that they are these. */
        const val SEED = 201L

        /** All before [EnvironmentOrder.SKY_INK]. */
        private const val SKY_ORDER = -20
        private const val FLOOR_ORDER = -19
        /** The painted parts follow, in the order of [InkPart]. */
        private const val RANGE_ORDER = -18
        /** Under the ground of a world, so that the two never share a plane. */
        private const val FLOOR_Y = -0.05f
        /** Just over the floor, still under the ground of a world. */
        private const val WATER_Y = -0.045f
        /** Degrees a second: one doubts that the mist moves; the cranes cross what one sees within a minute. */
        private const val MIST_DEGREES = 0.12f
        private const val CRANE_DEGREES = 1.3f
        /** The boat swings by about a hand's breadth at arm's length, either way. */
        private const val BOAT_DEGREES = 0.5f
        private const val TICK_MILLIS = 33L
        private const val UNSEEN = 0.005f
        /** Nobody sees this much white, and nothing skips it as empty. */
        private const val MASK_OPACITY = 0.002f
    }
}
