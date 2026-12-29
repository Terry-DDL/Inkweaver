package dev.inkweaver.app.content

import androidx.compose.runtime.withFrameNanos
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintTexture
import dev.inkweaver.app.paint.PaintedBatch
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.PreparedBatchModels
import dev.inkweaver.app.touch.BrushAt
import dev.inkweaver.app.touch.HandModel
import dev.inkweaver.app.touch.cross
import dev.inkweaver.app.touch.minus
import dev.inkweaver.app.touch.plus
import dev.inkweaver.app.touch.times
import dev.inkweaver.app.touch.unit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The world has its colour from about here on; before that nothing of the stone is seen. */
private const val STONE_BLOOM = 0.5f
private const val STONE_COMES_SEC = 1f

/** How much of the stone and all on it is there, a frame of [dtSec] after it was [was]: it comes softly and goes at once. */
internal fun stoneShare(was: Float, bloom: Float, dtSec: Float): Float =
    if (bloom < STONE_BLOOM) 0f else (was + dtSec / STONE_COMES_SEC).coerceAtMost(1f)

/** How much of the small things on the desk is there: as much as of the desk itself, none under a whole world. */
internal fun deskThingsShare(worldOpacity: Float, paperOpacity: Float): Float =
    if (worldOpacity > 0.85f) 0f else paperOpacity.coerceIn(0f, 1f)

/** The stone with its mist, and the pot on it with the brush that stands in it. */
internal class StoneThings : AutoCloseable {
    /** At the middle of the stone's top, turned to the person. */
    val root = Entity().apply { setName("InkStone"); enabled = false }
    /** Stands on the stone's top. */
    private val pot = Entity().apply { setName("InkPot") }
    private val brush = Entity().apply { setName("InkPotBrush") }
    private val meshes = ArrayList<MeshResource>()
    private val solid = material(BlendingMode.OPAQUE, MaterialCullingMode.BACK, depthWrite = true)
    private val soft = material(BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false)
    private val rocks = HashMap<Pair<StoneLand, StoneHour>, ModelEntity>()
    private val mists = HashMap<StoneHour, ModelEntity>()
    private var grown: Pair<StoneLand, StoneHour>? = null
    var closed = false
        private set

    init {
        root.addChild(pot)
        pot.stand(POT.x, POT.y, POT.z, scale = StoneShapes.THINGS)
        pot.addChild(entity("InkPotGlaze", batch(StoneShapes.pot()), solid))
        // It leans in the pot, its hair up where the dark tip is seen. The axis runs from the handle's end to the tip.
        val axis = BRUSH_AXIS
        val across = axis.cross(P3(0f, 0f, 1f)).unit()!!
        val grip = BRUSH_HELD
        brush.addChild(entity("InkPotBrushShaft", HandModel.brushAlong(grip, axis, across, BRUSH_WIDE_M), solid))
        pot.addChild(brush)
    }

    /**
     * The rock of the world it floats in, in that world's light, and the mist under it. The rock is shaped beside the
     * main thread, uploaded in a frame of its own and kept: one seen again costs nothing and nothing piles up.
     */
    suspend fun grow(land: StoneLand, hour: StoneHour = StoneHour.DAY) {
        val next = land to hour
        if (next == grown) return
        grown = next
        if (next !in rocks) {
            val mesh = withContext(Dispatchers.Default) { StoneShapes.stone(land, hour) }
            withFrameNanos { }
            if (closed) return
            if (next !in rocks) rocks[next] = entity("InkStoneRock$land$hour", batch(mesh), solid).also { it.enabled = false; root.addChild(it) }
        }
        if (hour !in mists) mists[hour] = entity("InkStoneMist$hour", batch(StoneShapes.mist(hour)), soft).also(root::addChild)
        rocks.forEach { (of, rock) -> rock.enabled = of == grown }
        mists.forEach { (of, mist) -> mist.enabled = of == grown?.second }
    }

    fun brushInPot(there: Boolean) { brush.enabled = there }

    /** Hangs the light of what comes next on the pot and on the brush in it, so that it goes where they go. */
    fun light(make: (name: String, positions: FloatArray, indices: IntArray) -> Entity): List<Entity> {
        val glaze = StoneShapes.pot()
        val axis = BRUSH_AXIS
        val shaft = HandModel.brushAlong(BRUSH_HELD, axis, axis.cross(P3(0f, 0f, 1f)).unit()!!, BRUSH_WIDE_M)
        return listOf(
            make("Pot", glaze.positions, glaze.indices).also(pot::addChild),
            make("PotBrush", shaft.positions, shaft.indices).also(brush::addChild),
        )
    }

    private fun material(blending: BlendingMode, culling: MaterialCullingMode, depthWrite: Boolean) =
        PaintedBatchRenderer.makeMaterial(tex = null, sampler = null, blending = blending, culling = culling, depthWrite = depthWrite)

    private fun batch(mesh: StoneMesh) = PaintedBatch(
        PaintTexture.SOLID, PaintLayer.NEAR, mesh.positions, FloatArray(mesh.positions.size / 3 * 2), mesh.colors, FloatArray(0), mesh.indices,
    )

    private fun entity(name: String, batch: PaintedBatch, material: com.pico.spatial.core.ecs.resource.UnlitMaterial): ModelEntity {
        val prepared = PreparedBatchModels(batch, BoundingBox(Vector3.ZERO, Vector3(1f, 1f, 1f)), order = 0)
        val mesh = PaintedBatchRenderer.uploadBatchRawMesh(prepared, isInk = false, "inkweaver_$name").also { meshes += it }
        return ModelEntity(mesh, material).apply { setName(name) }
    }

    override fun close() {
        closed = true
        root.destroy()
        meshes.forEach { it.close() }
        meshes.clear()
        solid.close()
        soft.close()
    }

    companion object {
        /** The things on the stone, in its own frame; the heights are over its top. The scroll lies in front. */
        val POT = P3(-0.09f, 0f, -0.045f)
        val SEAL = P3(0.09f, 0f, -0.045f)
        val SCROLL = P3(0f, 0.028f, 0.075f)
        /** The rolled scroll's paper is this much longer than the shortest, across the stone. */
        const val SCROLL_LONG = 2.2f
        private val BRUSH_FOOT = P3(0.008f, 0.016f, 0f)
        private val BRUSH_AXIS = P3(-0.12f, 0.99f, 0f).unit()!!
        /** The brush is 0.3 m long on the stone; its width is what every measure of it goes by. */
        private const val BRUSH_WIDE_M = 0.3f / (HandModel.BRUSH_END + HandModel.BRUSH_TIP) / StoneShapes.THINGS
        private val BRUSH_HELD = BRUSH_FOOT + BRUSH_AXIS * (HandModel.BRUSH_END * BRUSH_WIDE_M)

        /** Where the brush stands in the pot of a stone at [stone], in stage metres. */
        fun brushHome(stone: StoneFloat): BrushAt {
            val held = stone.at(POT + BRUSH_HELD * StoneShapes.THINGS)
            val up = stone.at(POT + (BRUSH_HELD + BRUSH_AXIS) * StoneShapes.THINGS) - held
            return BrushAt(held, up.unit()!!, BRUSH_WIDE_M * StoneShapes.THINGS * StoneShapes.SIZE)
        }
    }
}
