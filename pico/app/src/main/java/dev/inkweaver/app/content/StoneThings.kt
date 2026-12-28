package dev.inkweaver.app.content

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
import dev.inkweaver.app.touch.HandModel
import dev.inkweaver.app.touch.cross
import dev.inkweaver.app.touch.minus
import dev.inkweaver.app.touch.times
import dev.inkweaver.app.touch.unit

/** The stone with its shadow, and the pot on it with the brush that stands in it. */
internal class StoneThings : AutoCloseable {
    /** Stands where the stone's foot is, turned to the person. */
    val root = Entity().apply { setName("InkStone"); enabled = false }
    /** Stands on the stone's top. */
    private val pot = Entity().apply { setName("InkPot") }
    private val brush = Entity().apply { setName("InkPotBrush") }
    private val meshes = ArrayList<MeshResource>()
    private val solid = material(BlendingMode.OPAQUE, MaterialCullingMode.BACK, depthWrite = true)
    private val soft = material(BlendingMode.TRANSPARENT, MaterialCullingMode.NONE, depthWrite = false)
    private var stone: ModelEntity? = null
    private var land: StoneLand? = null

    init {
        root.addChild(pot)
        pot.stand(POT.x, POT.y, POT.z)
        pot.addChild(entity("InkPotGlaze", batch(StoneShapes.pot()), solid))
        root.addChild(entity("InkStoneShadow", batch(StoneShapes.shadow()), soft))
        // It leans in the pot, hairs down.
        val axis = P3(-0.2f, -0.98f, 0f).unit()!!
        val across = axis.cross(P3(0f, 0f, 1f)).unit()!!
        val grip = BRUSH_FOOT - axis * (HandModel.BRUSH_TIP * BRUSH_WIDE_M)
        brush.addChild(entity("InkPotBrushShaft", HandModel.brushAlong(grip, axis, across, BRUSH_WIDE_M), solid))
        pot.addChild(brush)
        grow(StoneLand.MEADOW)
    }

    /** The grass, the moss and the grey of the world it stands in. */
    fun grow(next: StoneLand) {
        if (next == land) return
        land = next
        stone?.let { root.removeChild(it); it.destroy() }
        stone = entity("InkStoneRock", batch(StoneShapes.stone(next)), solid).also(root::addChild)
    }

    fun brushInPot(there: Boolean) { brush.enabled = there }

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
        root.destroy()
        meshes.forEach { it.close() }
        meshes.clear()
        solid.close()
        soft.close()
    }

    companion object {
        /** The things on the stone, in its own frame; the heights are over the ground. */
        val POT = P3(-0.065f, StoneShapes.TOP_M, -0.035f)
        val SEAL = P3(0.075f, StoneShapes.TOP_M, -0.03f)
        val SCROLL = P3(0f, StoneShapes.TOP_M + 0.02f, 0.07f)
        /** The rolled scroll's paper is this much longer than the shortest, across the stone. */
        const val SCROLL_LONG = 2.2f
        private val BRUSH_FOOT = P3(-0.008f, 0.016f, 0f)
        private const val BRUSH_WIDE_M = 0.125f
    }
}
