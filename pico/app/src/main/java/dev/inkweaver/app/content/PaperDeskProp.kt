package dev.inkweaver.app.content

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.PreparedMeshData
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight 3D craft framing the floating Xuan sheet as a real object in the room:
 * dark rosewood top/bottom scroll rods with turned finials, a quiet slate inkstone (`duan yan`)
 * holding a dark ink pool, and a resting bamboo calligraphy brush (`mao bi`).
 * Uses simple low-poly solids and zero external textures.
 */
internal class PaperDeskProp {
    private val drawOrder = DrawOrderGroup.create()
    private val root = Entity().apply { setName("InkPaperDeskProp") }
    private val meshes = ArrayList<MeshResource>()
    private val materials = ArrayList<UnlitMaterial>()
    private val entities = ArrayList<Entity>()
    private var visibleNow = true

    fun attachTo(addEntity: (Entity) -> Unit) {
        val w = ContractToWorldTransform.PAPER_PANEL_WIDTH_M
        val h = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD

        // Top & bottom rosewood scroll rods slightly wider than the sheet, sitting cleanly behind it.
        val rodHalfW = w * 0.545f
        val rodTop = buildCylinderX(rodHalfW, 0.015f, 0x3b2619, 0x62402b)
        val rodBot = buildCylinderX(rodHalfW, 0.017f, 0x332015, 0x563825)
        addPart("ScrollRodTop", rodTop, Vector3(0f, h * 0.510f, -0.016f))
        addPart("ScrollRodBot", rodBot, Vector3(0f, -h * 0.510f, -0.016f))

        // Subtle dark walnut tray backing plate slightly behind the sheet for thickness and cast edge.
        val tray = buildBox(w * 0.525f, h * 0.525f, 0.008f, 0x261911, 0x3e2a1d)
        addPart("ScrollTrayBack", tray, Vector3(0f, 0f, -0.024f))

        // Quiet dark slate inkstone clearly below the bottom-right corner (zero clipping with the paper edge).
        val stoneX = w * 0.36f
        val stoneY = -h * 0.61f
        val inkstone = buildBox(0.088f, 0.020f, 0.052f, 0x1a1d22, 0x30363f)
        addPart("SlateInkstone", inkstone, Vector3(stoneX, stoneY, 0.048f), EulerAngles(-18f, -10f, 0f))
        val pool = buildBox(0.054f, 0.006f, 0.032f, 0x050608, 0x12151a)
        addPart("InkstonePool", pool, Vector3(stoneX - 0.012f, stoneY + 0.018f, 0.046f), EulerAngles(-18f, -10f, 0f))

        // Slender bamboo brush resting cleanly across the slate inkstone, well clear of the sheet.
        val shaft = buildCylinderX(0.115f, 0.0055f, 0x70512a, 0xa8804a)
        addPart("RestingBrushShaft", shaft, Vector3(stoneX - 0.01f, stoneY + 0.034f, 0.072f), EulerAngles(-16f, -8f, -4f))
        val tip = buildConeX(0.026f, 0.0072f, 0x0f0d0c, 0x24201b)
        addPart("RestingBrushTip", tip, Vector3(stoneX - 0.132f, stoneY + 0.043f, 0.090f), EulerAngles(-16f, -8f, -4f))

        PaintedBatchRenderer.setTransform(root, pos = Vector3(c.x, c.y, c.z))
        addEntity(root)
    }

    fun setVisible(show: Boolean, opacity: Float = 1f) {
        val eff = if (show) opacity.coerceIn(0f, 1f) else 0f
        val vis = eff > 0.02f
        if (vis != visibleNow || vis) {
            visibleNow = vis
            for (e in entities) e.components[ModelComponent::class.java]?.isVisible = vis
            for (m in materials) m.setOpacity(eff)
        }
    }

    fun release() {
        entities.forEach { it.destroy(true) }; entities.clear()
        materials.forEach { it.close() }; materials.clear()
        meshes.forEach { it.close() }; meshes.clear()
    }

    private fun addPart(name: String, data: PreparedMeshData, pos: Vector3, euler: EulerAngles = EulerAngles(0f, 0f, 0f)) {
        val mesh = PaintedBatchRenderer.uploadMesh(data, "inkweaver_desk_$name").also { meshes += it }
        val mat = PaintedBatchRenderer.makeMaterial(
            tex = null, sampler = null, blending = BlendingMode.TRANSPARENT,
            culling = MaterialCullingMode.BACK, depthWrite = true, opacity = 1f,
        ).also { materials += it }
        val ent = ModelEntity(mesh, mat).apply {
            setName(name)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrder, 95)
        }
        PaintedBatchRenderer.setTransform(ent, pos = pos, eulerDeg = euler)
        root.addChild(ent)
        entities += ent
    }

    companion object {
        private fun toLin(v: Float): Float = if (v <= 0.04045f) v / 12.92f else Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()

        private fun rgbColor(hex: Int) = Color4(
            toLin(((hex shr 16) and 0xFF) / 255f),
            toLin(((hex shr 8) and 0xFF) / 255f),
            toLin((hex and 0xFF) / 255f),
            1f,
        )

        internal fun buildBox(hx: Float, hy: Float, hz: Float, darkHex: Int, lightHex: Int): PreparedMeshData {
            val cDark = rgbColor(darkHex)
            val cLight = rgbColor(lightHex)
            val p = listOf(
                Vector3(-hx, -hy, hz), Vector3(hx, -hy, hz), Vector3(hx, hy, hz), Vector3(-hx, hy, hz),
                Vector3(-hx, -hy, -hz), Vector3(hx, -hy, -hz), Vector3(hx, hy, -hz), Vector3(-hx, hy, -hz),
            )
            val c = listOf(cDark, cDark, cLight, cLight, cDark, cDark, cLight, cLight)
            val uv = List(8) { Vector2(0.5f, 0.5f) }
            val idx = listOf(
                0, 1, 2, 0, 2, 3,
                5, 4, 7, 5, 7, 6,
                3, 2, 6, 3, 6, 7,
                4, 5, 1, 4, 1, 0,
                1, 5, 6, 1, 6, 2,
                4, 0, 3, 4, 3, 7,
            )
            return PreparedMeshData(MeshModel(positions = p, triangleIndices = idx, normals = null, uv0 = uv, colors = c), BoundingBox(Vector3.ZERO, Vector3(hx, hy, hz)))
        }

        internal fun buildCylinderX(halfLen: Float, r: Float, darkHex: Int, lightHex: Int, segs: Int = 12): PreparedMeshData {
            val cDark = rgbColor(darkHex)
            val cLight = rgbColor(lightHex)
            val pos = ArrayList<Vector3>(segs * 2 + 2)
            val col = ArrayList<Color4>(segs * 2 + 2)
            val uv = ArrayList<Vector2>(segs * 2 + 2)
            val idx = ArrayList<Int>(segs * 12)
            for (i in 0 until segs) {
                val a = (i.toFloat() / segs) * 2f * PI.toFloat()
                val cy = cos(a) * r; val cz = sin(a) * r
                val colV = if (cy > 0f) cLight else cDark
                pos += Vector3(-halfLen, cy, cz); col += colV; uv += Vector2(0.5f, 0.5f)
                pos += Vector3(halfLen, cy, cz); col += colV; uv += Vector2(0.5f, 0.5f)
            }
            val cLeft = pos.size; pos += Vector3(-halfLen, 0f, 0f); col += cDark; uv += Vector2(0.5f, 0.5f)
            val cRight = pos.size; pos += Vector3(halfLen, 0f, 0f); col += cLight; uv += Vector2(0.5f, 0.5f)
            for (i in 0 until segs) {
                val n = (i + 1) % segs
                val l0 = i * 2; val r0 = l0 + 1; val l1 = n * 2; val r1 = l1 + 1
                idx += l0; idx += r0; idx += r1
                idx += l0; idx += r1; idx += l1
                idx += cLeft; idx += l1; idx += l0
                idx += cRight; idx += r0; idx += r1
            }
            return PreparedMeshData(MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col), BoundingBox(Vector3.ZERO, Vector3(halfLen, r, r)))
        }

        internal fun buildConeX(len: Float, baseR: Float, darkHex: Int, lightHex: Int, segs: Int = 10): PreparedMeshData {
            val cDark = rgbColor(darkHex)
            val cLight = rgbColor(lightHex)
            val pos = ArrayList<Vector3>(segs + 2)
            val col = ArrayList<Color4>(segs + 2)
            val uv = ArrayList<Vector2>(segs + 2)
            val idx = ArrayList<Int>(segs * 6)
            pos += Vector3(-len, 0f, 0f); col += cDark; uv += Vector2(0.5f, 0.5f)
            pos += Vector3(0f, 0f, 0f); col += cLight; uv += Vector2(0.5f, 0.5f)
            for (i in 0 until segs) {
                val a = (i.toFloat() / segs) * 2f * PI.toFloat()
                pos += Vector3(0f, cos(a) * baseR, sin(a) * baseR)
                col += if (cos(a) > 0f) cLight else cDark
                uv += Vector2(0.5f, 0.5f)
            }
            for (i in 0 until segs) {
                val n = (i + 1) % segs
                idx += 0; idx += 2 + n; idx += 2 + i
                idx += 1; idx += 2 + i; idx += 2 + n
            }
            return PreparedMeshData(MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col), BoundingBox(Vector3(-len * 0.5f, 0f, 0f), Vector3(len * 0.5f, baseR, baseR)))
        }
    }
}
