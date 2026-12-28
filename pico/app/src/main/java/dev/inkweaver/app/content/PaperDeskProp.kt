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
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.touch.BrushAt
import dev.inkweaver.app.touch.HandModel
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.PreparedMeshData
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight 3D craft framing the floating Xuan sheet as a real object in the room:
 * round rosewood scroll rods with turned finial knobs, a walnut backing tray with a solid
 * front writing sill, a neutral dark inkstone with a round wet ink hollow, a carved brush rest,
 * and a bamboo calligraphy brush resting on the rest — all grounded on the wood with shadows.
 */
internal class PaperDeskProp {
    private val drawOrder = DrawOrderGroup.create()
    private val root = Entity().apply { setName("InkPaperDeskProp") }
    private val meshes = ArrayList<MeshResource>()
    private val materials = ArrayList<UnlitMaterial>()
    private val entities = ArrayList<Entity>()
    private var visibleNow = true
    private var backing: Entity? = null
    /** What backs the open sheet, and its two rods, which part as it opens. */
    private val frame = group("InkDeskFrame")
    private val leftRod = group("InkDeskRodLeft")
    private val rightRod = group("InkDeskRodRight")
    private var rodsTaken = false
    private var rodsThere = false
    /** The scroll in flight closed, blank or with its seal. */
    private lateinit var closedBlank: Entity
    private lateinit var closedSealed: Entity
    private val blanks = ArrayList<Entity>()
    private val lying = LinkedHashMap<Int, Entity>()
    private var plain: Shared? = null
    private var sealed: Shared? = null
    private var shelf = emptyList<Lying>()
    private val raised = HashMap<Int, Float>()

    private class Shared(val mesh: MeshResource, val material: UnlitMaterial)

    private fun group(name: String) = Entity().apply { setName(name) }.also { root.addChild(it) }

    /** Where the desk's brush lies, in the home's metres; null before the desk is there. */
    var brushRest: BrushAt? = null
        private set

    /** The resting brush is here, or a hand has it. */
    fun brushThere(there: Boolean) {
        root.getChildren().forEach { if (it.getName().startsWith("RestingBrush") || it.getName() == "BrushShadow") it.enabled = there }
    }

    fun attachTo(addEntity: (Entity) -> Unit) {
        val w = ContractToWorldTransform.PAPER_PANEL_WIDTH_M
        val h = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD

        // Subtle dark walnut backing tray behind the sheet for thickness and cast edge.
        val tray = buildBox(w * 0.514f, h * 0.512f, 0.008f, 0x24170f, 0x3b271a)
        backing = addPart("ScrollTrayBack", tray, Vector3(0f, 0f, -0.018f), parent = frame)

        // The two upright rods of the hand scroll at the sheet's left and right edge (IW-240), the same wood that goes
        // round the person.
        val rodHalfW = DeskLayout.ROD_HALF_M
        val wood = scrollRod().data()
        for ((i, rod) in listOf(leftRod, rightRod).withIndex()) {
            addPart("ScrollRod$i", wood, Vector3.ZERO, parent = rod)
        }
        standRods(1f)

        // Solid walnut writing ledge directly under the bottom rod so inkstone, rest, and brush all sit on wood.
        val shelfTopY = DeskLayout.LEDGE_TOP
        val shelfHalfH = 0.011f
        val shelfCenterY = shelfTopY - shelfHalfH
        val shelfZ = 0.068f
        val shelf = buildBox(w * 0.535f, shelfHalfH, 0.088f, 0x261810, 0x4b3220)
        addPart("ScrollWoodShelf", shelf, Vector3(0f, shelfCenterY, shelfZ))

        // Soft wood-ledge contact shadow strips directly beneath the bottom scroll rod, inkstone, rest, and brush.
        val shadowY = shelfTopY + 0.0012f
        addShadow("RodShelfShadow", w * 0.52f, 0.018f, Vector3(0f, shadowY, 0.008f), alpha = 0.48f)

        // Neutral warm-charcoal inkstone (zero blue tint) with a carved round hollow and glossy wet ink pool.
        val stoneX = w * 0.34f
        val stoneZ = 0.074f
        val stoneHalfH = 0.010f
        val stoneY = shelfTopY + stoneHalfH
        addShadow("InkstoneShadow", 0.088f, 0.064f, Vector3(stoneX + 0.005f, shadowY, stoneZ + 0.004f), alpha = 0.66f)
        addPart("SlateInkstone", buildBox(0.068f, stoneHalfH, 0.048f, 0x1a1816, 0x2c2926), Vector3(stoneX, stoneY, stoneZ))
        // Raised outer stone rim and round recessed wet ink hollow (`yan chi`).
        val hollowY = shelfTopY + stoneHalfH * 2f + 0.0015f
        addPart("InkstoneHollowRim", buildDiscY(0.036f, 0.0032f, 0x100f0e, 0x23201e, segs = 20), Vector3(stoneX - 0.008f, hollowY, stoneZ))
        addPart("InkstoneWetPool", buildDiscY(0.029f, 0.0018f, 0x050505, 0x0c0b0a, segs = 20), Vector3(stoneX - 0.008f, hollowY + 0.0022f, stoneZ))
        addPart("InkstoneWetSheen", buildDiscY(0.0068f, 0.0008f, 0x22201e, 0x3b3733, segs = 14), Vector3(stoneX - 0.017f, hollowY + 0.0032f, stoneZ - 0.009f))

        // Carved dark-wood brush rest (`bi ge`) cradling the brush cleanly left of the inkstone.
        val restX = w * 0.05f
        val restZ = 0.076f
        val restHalfH = 0.007f
        addShadow("BrushRestShadow", 0.036f, 0.024f, Vector3(restX + 0.003f, shadowY, restZ + 0.003f), alpha = 0.62f)
        addPart("BrushRestBase", buildBox(0.024f, restHalfH, 0.013f, 0x20150e, 0x382518), Vector3(restX, shelfTopY + restHalfH, restZ))
        addPart("BrushRestPeakL", buildBox(0.007f, 0.0036f, 0.011f, 0x1f140d, 0x3c2719), Vector3(restX - 0.014f, shelfTopY + restHalfH * 2f + 0.0032f, restZ))
        addPart("BrushRestPeakR", buildBox(0.007f, 0.0036f, 0.011f, 0x1f140d, 0x3c2719), Vector3(restX + 0.014f, shelfTopY + restHalfH * 2f + 0.0032f, restZ))

        // Bamboo calligraphy brush resting cleanly on top of the brush rest, clear of the inkstone.
        val brushY = shelfTopY + restHalfH * 2f + 0.0102f
        val brushCenterX = restX + 0.012f
        val brushZ = restZ
        addShadow("BrushShadow", 0.145f, 0.015f, Vector3(brushCenterX + 0.012f, shadowY, brushZ + 0.005f), alpha = 0.54f)
        addPart("RestingBrushShaft", buildCylinderX(0.110f, 0.0056f, 0x6c4c26, 0xb68b4e, segs = 16), Vector3(brushCenterX, brushY, brushZ))
        addPart("RestingBrushFerrule", buildCylinderX(0.012f, 0.0063f, 0x191614, 0x352f2a, segs = 16), Vector3(brushCenterX + 0.112f, brushY, brushZ))
        addPart("RestingBrushTip", buildConeX(0.028f, 0.0064f, 0x0d0b0a, 0x26211d, segs = 14, pointRight = true), Vector3(brushCenterX + 0.124f, brushY, brushZ))

        // A hand can take it up: the flying brush is held here, its handle to its hairs along x.
        val wide = 0.262f / (HandModel.BRUSH_END + HandModel.BRUSH_TIP)
        brushRest = BrushAt(P3(c.x + brushCenterX - 0.11f + HandModel.BRUSH_END * wide, c.y + brushY, c.z + brushZ), P3(1f, 0f, 0f), wide)

        addTable(w, c.y)
        addScrolls()

        PaintedBatchRenderer.setTransform(root, pos = Vector3(c.x, c.y, c.z))
        addEntity(root)
    }

    /** The table that carries the ledge, down to the floor [height] below the middle of the sheet. */
    private fun addTable(w: Float, height: Float) {
        val top = DeskLayout.TABLE_TOP
        addPart("DeskTop", buildBox(DeskLayout.TABLE_HALF_W, 0.012f, 0.21f, 0x2a1b12, 0x56392a), Vector3(0f, top - 0.012f, 0.06f))
        val leg = (height + top - 0.024f) * 0.5f
        for ((i, x) in listOf(-1f, 1f).withIndex()) for ((j, z) in listOf(-0.11f, 0.23f).withIndex()) {
            addPart("DeskLeg$i$j", buildBox(0.022f, leg, 0.022f, 0x1d120b, 0x3b271a), Vector3(x * (DeskLayout.TABLE_HALF_W - 0.06f), leg - height, z))
        }
    }

    private fun addScrolls() {
        plain = shared("ScrollPlain", buildScroll(sealed = false))
        sealed = shared("ScrollSealed", buildScroll(sealed = true))
        closedBlank = scroll(plain!!)
        closedSealed = scroll(sealed!!)
        for (i in 0 until DeskLayout.BLANKS) blanks += scroll(plain!!).also { place(it, DeskLayout.blankSlot(i)) }
    }

    private fun shared(name: String, data: PreparedMeshData): Shared {
        val mesh = PaintedBatchRenderer.uploadMesh(data, "inkweaver_desk_$name").also { meshes += it }
        return Shared(mesh, solid().also { materials += it })
    }

    private fun scroll(of: Shared): Entity {
        val one = group("InkDeskScroll")
        val entity = ModelEntity(of.mesh, of.material).apply {
            setName("InkDeskScrollPart")
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrder, 95)
            components[ModelComponent::class.java]?.isVisible = visibleNow
        }
        one.addChild(entity)
        entities += entity
        return one
    }

    private fun discard(one: Entity) {
        entities.removeAll(one.getChildren().toSet())
        one.destroy(true)
    }

    private fun place(entity: Entity, at: RollPose, up: Float = 0f) = PaintedBatchRenderer.setTransform(
        entity, pos = Vector3(at.x, at.y + up, at.z), eulerDeg = EulerAngles(0f, 90f * at.along, 0f),
        scale = Vector3(at.length, 1f, 1f),
    )

    /** The desk as it is at this moment, with the scroll in flight at [pose]. */
    fun show(desk: ScrollDesk, pose: RollPose?) {
        val open = desk.step == DeskStep.OPEN || desk.step == DeskStep.STAMPED
        frame.enabled = open
        val unrolling = pose != null && pose.open >= 0f
        val closed = pose != null && !unrolling
        rodsThere = open || unrolling
        standRods(if (unrolling) pose!!.open else 1f)
        showRods()
        closedBlank.enabled = closed && !desk.flightSealed
        closedSealed.enabled = closed && desk.flightSealed
        pose?.let {
            fly(closedBlank, it)
            fly(closedSealed, it)
        }
        // The top one of the blank pile is the one that is on its way.
        blanks.lastOrNull()?.enabled = !desk.blankAway
        if (desk.shelf != shelf) {
            shelf = desk.shelf
            val there = shelf.map { it.id }.toSet()
            lying.keys.filter { it !in there }.forEach { discard(lying.remove(it)!!) }
            for (one in shelf) lying.getOrPut(one.id) { scroll(if (one.kept.sealed) sealed!! else plain!!) }
            standShelf()
        }
    }

    /** The wood is on its way round the person, or back on the desk. */
    fun takeRods(taken: Boolean) {
        if (taken == rodsTaken) return
        rodsTaken = taken
        showRods()
    }

    private fun showRods() {
        leftRod.enabled = rodsThere && !rodsTaken
        rightRod.enabled = rodsThere && !rodsTaken
    }

    /** [open] 0 both rods side by side in the middle, 1 at the sheet's edges. */
    private fun standRods(open: Float) {
        val half = maxOf(ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f * open, CocoonMotion.ROD_RADIUS)
        PaintedBatchRenderer.setTransform(leftRod, pos = Vector3(-half, 0f, CocoonMotion.ROD_FORWARD))
        PaintedBatchRenderer.setTransform(rightRod, pos = Vector3(half, 0f, CocoonMotion.ROD_FORWARD))
    }

    /** The closed scroll lies on the desk and stands up as it comes to the sheet, between whose edges it then opens. */
    private fun fly(entity: Entity, at: RollPose) {
        val up = 1f - at.along
        val upright = CocoonMotion.ROD_HALF_HIGH / DeskLayout.ROD_HALF_M
        PaintedBatchRenderer.setTransform(
            entity,
            pos = Vector3(at.x, at.y - up * ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.5f, at.z),
            eulerDeg = EulerAngles(0f, 90f * at.along, 90f * up),
            scale = Vector3(at.length * (1f + (upright - 1f) * up), 1f, 1f),
        )
    }

    /** The scroll pointed at rises a little, so that one sees it can be taken; the others sink back. */
    fun lift(pointed: Int?, dtSec: Float) {
        if (pointed != null) raised.getOrPut(pointed) { 0f }
        if (raised.isEmpty()) return
        val step = LIFT_M * dtSec.coerceIn(0f, 0.05f) / LIFT_SEC
        for (id in raised.keys.toList()) {
            val now = raised.getValue(id)
            raised[id] = if (id == pointed) (now + step).coerceAtMost(LIFT_M) else now - step
        }
        standShelf()
        blanks.lastOrNull()?.let { place(it, DeskLayout.blankSlot(DeskLayout.BLANKS - 1), raised[DeskFlow.BLANK]?.coerceAtLeast(0f) ?: 0f) }
        raised.values.removeAll { it <= 0f }
    }

    private fun standShelf() = shelf.forEachIndexed { i, one ->
        lying[one.id]?.let { place(it, DeskLayout.finishedSlot(i, shelf.size), raised[one.id]?.coerceAtLeast(0f) ?: 0f) }
    }

    /** [backed] is false while the sheet is on its way: what backs it would hide it as it sinks. */
    fun setVisible(show: Boolean, opacity: Float = 1f, backed: Boolean = true) {
        backing?.enabled = backed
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

    private fun solid() = PaintedBatchRenderer.makeMaterial(
        tex = null, sampler = null, blending = BlendingMode.TRANSPARENT,
        culling = MaterialCullingMode.BACK, depthWrite = true, opacity = 1f,
    )

    private fun addPart(name: String, data: PreparedMeshData, pos: Vector3, euler: EulerAngles = EulerAngles(0f, 0f, 0f), parent: Entity = root): Entity {
        val mesh = PaintedBatchRenderer.uploadMesh(data, "inkweaver_desk_$name").also { meshes += it }
        val mat = solid().also { materials += it }
        val ent = ModelEntity(mesh, mat).apply {
            setName(name)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrder, 95)
        }
        PaintedBatchRenderer.setTransform(ent, pos = pos, eulerDeg = euler)
        parent.addChild(ent)
        entities += ent
        return ent
    }

    private fun addShadow(name: String, hx: Float, hz: Float, pos: Vector3, alpha: Float) {
        val data = buildShadowQuadY(hx, hz, alpha)
        val mesh = PaintedBatchRenderer.uploadMesh(data, "inkweaver_desk_$name").also { meshes += it }
        val mat = PaintedBatchRenderer.makeMaterial(
            tex = null, sampler = null, blending = BlendingMode.TRANSPARENT,
            culling = MaterialCullingMode.NONE, depthWrite = false, opacity = 1f,
        ).also { materials += it }
        val ent = ModelEntity(mesh, mat).apply {
            setName(name)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrder, 94)
        }
        PaintedBatchRenderer.setTransform(ent, pos = pos)
        root.addChild(ent)
        entities += ent
    }

    companion object {
        private const val LIFT_M = 0.015f
        private const val LIFT_SEC = 0.2f

        private fun toLin(v: Float): Float = if (v <= 0.04045f) v / 12.92f else Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()

        private fun linRgb(hex: Int): FloatArray = floatArrayOf(
            toLin(((hex shr 16) and 0xFF) / 255f),
            toLin(((hex shr 8) and 0xFF) / 255f),
            toLin((hex and 0xFF) / 255f),
        )

        private fun rgbColor(hex: Int, alpha: Float = 1f): Color4 {
            val l = linRgb(hex)
            return Color4(l[0], l[1], l[2], alpha)
        }

        /**
         * A closed scroll as long as the sheet is wide: two dark rods with round ends, the cream paper rolled round each and
         * to be seen between them, a thin cord; a finished one has a red cord and a seal. One mesh of few triangles, lying
         * along x and as wide as [DeskLayout.ROLL_R] on either side.
         */
        internal fun buildScroll(sealed: Boolean): PreparedMeshData {
            val pos = ArrayList<Vector3>()
            val col = ArrayList<Color4>()
            val idx = ArrayList<Int>()
            fun add(part: PreparedMeshData, x: Float, y: Float, z: Float) {
                val base = pos.size
                for (p in part.model.positions) pos += Vector3(p.x + x, p.y + y, p.z + z)
                col += part.model.colors!!
                for (i in part.model.triangleIndices) idx += base + i
            }
            val half = DeskLayout.ROD_HALF_M
            val side = DeskLayout.ROLL_R * 0.52f
            val paper = DeskLayout.ROLL_R - side
            // Lengths along x shrink with the scroll on the desk, so the ends are drawn long.
            val end = half * 0.045f
            for (z in listOf(-side, side)) {
                add(buildCylinderX(half * 0.91f, paper, 0xb9ac92, 0xf0e6d2, segs = 10), 0f, 0f, z)
                add(buildCylinderX(half, paper * 0.5f, 0x2e1b11, 0x6b452d, segs = 8), 0f, 0f, z)
                for (x in listOf(-half, half)) add(buildCylinderX(end, paper * 0.78f, 0x29180f, 0x603e28, segs = 8), x, 0f, z)
            }
            add(buildBox(half * 0.91f, 0.0008f, side, 0xd9cdb2, 0xf3ead8), 0f, -paper * 0.45f, 0f)
            val dark = if (sealed) 0x8c2a1e else 0x3f4a3c
            val light = if (sealed) 0xc23d2b else 0x6a775f
            val wide = half * 0.05f
            add(buildBox(wide, 0.0009f, DeskLayout.ROLL_R, dark, light), 0f, paper + 0.0004f, 0f)
            for (z in listOf(-DeskLayout.ROLL_R, DeskLayout.ROLL_R)) add(buildBox(wide, paper, 0.0007f, dark, light), 0f, 0f, z)
            if (sealed) add(buildBox(half * 0.1f, 0.0016f, 0.009f, 0xa02c1e, 0xd2452f), 0f, paper + 0.0022f, 0f)
            return PreparedMeshData(
                MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = List(pos.size) { Vector2(0.5f, 0.5f) }, colors = col),
                BoundingBox(Vector3.ZERO, Vector3(half + end, DeskLayout.ROLL_R, DeskLayout.ROLL_R)),
            )
        }

        internal fun buildShadowQuadY(hx: Float, hz: Float, alpha: Float): PreparedMeshData {
            val c = rgbColor(0x0b0704, alpha)
            val p = listOf(Vector3(-hx, 0f, -hz), Vector3(hx, 0f, -hz), Vector3(hx, 0f, hz), Vector3(-hx, 0f, hz))
            val idx = listOf(0, 2, 1, 0, 3, 2)
            return PreparedMeshData(
                MeshModel(positions = p, triangleIndices = idx, normals = null, uv0 = List(4) { Vector2(0.5f, 0.5f) }, colors = List(4) { c }),
                BoundingBox(Vector3.ZERO, Vector3(hx, 0.001f, hz)),
            )
        }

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

        internal fun buildCylinderX(halfLen: Float, r: Float, darkHex: Int, lightHex: Int, segs: Int = 20): PreparedMeshData {
            val cDarkL = linRgb(darkHex)
            val cLightL = linRgb(lightHex)
            val cDark = Color4(cDarkL[0], cDarkL[1], cDarkL[2], 1f)
            val pos = ArrayList<Vector3>(segs * 2 + 2)
            val col = ArrayList<Color4>(segs * 2 + 2)
            val uv = ArrayList<Vector2>(segs * 2 + 2)
            val idx = ArrayList<Int>(segs * 12)
            for (i in 0 until segs) {
                val a = (i.toFloat() / segs) * 2f * PI.toFloat()
                val cy = cos(a) * r; val cz = sin(a) * r
                val t = (0.5f + 0.5f * cos(a)).coerceIn(0f, 1f)
                val colV = Color4(
                    cDarkL[0] + (cLightL[0] - cDarkL[0]) * t,
                    cDarkL[1] + (cLightL[1] - cDarkL[1]) * t,
                    cDarkL[2] + (cLightL[2] - cDarkL[2]) * t,
                    1f,
                )
                pos += Vector3(-halfLen, cy, cz); col += colV; uv += Vector2(0.5f, 0.5f)
                pos += Vector3(halfLen, cy, cz); col += colV; uv += Vector2(0.5f, 0.5f)
            }
            val cLeft = pos.size; pos += Vector3(-halfLen, 0f, 0f); col += cDark; uv += Vector2(0.5f, 0.5f)
            val cRight = pos.size; pos += Vector3(halfLen, 0f, 0f); col += cDark; uv += Vector2(0.5f, 0.5f)
            for (i in 0 until segs) {
                val n = (i + 1) % segs
                val l0 = i * 2; val r0 = l0 + 1; val l1 = n * 2; val r1 = l1 + 1
                idx += l0; idx += l1; idx += r1
                idx += l0; idx += r1; idx += r0
                idx += cLeft; idx += l1; idx += l0
                idx += cRight; idx += r0; idx += r1
            }
            return PreparedMeshData(MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col), BoundingBox(Vector3.ZERO, Vector3(halfLen, r, r)))
        }

        /** Small turned knob finial (brass collar + rounded dark wood/horn bead) extending along `sign * +X`. */
        internal fun buildKnobX(sign: Float, baseR: Float, segs: Int = 18): PreparedMeshData {
            val rings = listOf(
                Triple(0.000f, baseR * 0.92f, 0x7b5c2c), // satin brass collar base
                Triple(0.007f, baseR * 0.72f, 0xa8823f), // collar waist
                Triple(0.015f, baseR * 1.18f, 0x3b2416), // rounded bead shoulder
                Triple(0.024f, baseR * 1.24f, 0x623d26), // bead equator
                Triple(0.032f, baseR * 0.88f, 0x331e12), // bead crown
                Triple(0.038f, baseR * 0.25f, 0x24140b), // dome tip
            )
            val pos = ArrayList<Vector3>(rings.size * segs + 2)
            val col = ArrayList<Color4>(rings.size * segs + 2)
            val uv = ArrayList<Vector2>(rings.size * segs + 2)
            val idx = ArrayList<Int>(rings.size * segs * 6)
            for ((dx, r, hex) in rings) {
                val baseL = linRgb(hex)
                for (i in 0 until segs) {
                    val a = (i.toFloat() / segs) * 2f * PI.toFloat()
                    val k = 0.72f + 0.35f * (0.5f + 0.5f * cos(a))
                    pos += Vector3(sign * dx, cos(a) * r, sin(a) * r)
                    col += Color4((baseL[0] * k).coerceAtMost(1f), (baseL[1] * k).coerceAtMost(1f), (baseL[2] * k).coerceAtMost(1f), 1f)
                    uv += Vector2(0.5f, 0.5f)
                }
            }
            val tipCenter = pos.size
            pos += Vector3(sign * 0.040f, 0f, 0f); col += rgbColor(0x24140b); uv += Vector2(0.5f, 0.5f)
            val baseCenter = pos.size
            pos += Vector3(0f, 0f, 0f); col += rgbColor(0x24140b); uv += Vector2(0.5f, 0.5f)
            for (ring in 0 until rings.lastIndex) {
                for (i in 0 until segs) {
                    val n = (i + 1) % segs
                    val a0 = ring * segs + i; val a1 = ring * segs + n
                    val b0 = (ring + 1) * segs + i; val b1 = (ring + 1) * segs + n
                    if (sign > 0f) {
                        idx += a0; idx += b1; idx += b0; idx += a0; idx += a1; idx += b1
                    } else {
                        idx += a0; idx += b0; idx += b1; idx += a0; idx += b1; idx += a1
                    }
                }
            }
            val lastRing = rings.lastIndex * segs
            for (i in 0 until segs) {
                val n = (i + 1) % segs
                if (sign > 0f) {
                    idx += tipCenter; idx += lastRing + i; idx += lastRing + n
                    idx += baseCenter; idx += n; idx += i
                } else {
                    idx += tipCenter; idx += lastRing + n; idx += lastRing + i
                    idx += baseCenter; idx += i; idx += n
                }
            }
            return PreparedMeshData(
                MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col),
                BoundingBox(Vector3(sign * 0.02f, 0f, 0f), Vector3(0.022f, baseR * 1.25f, baseR * 1.25f)),
            )
        }

        internal fun buildDiscY(r: Float, h: Float, darkHex: Int, lightHex: Int, segs: Int = 20): PreparedMeshData {
            val cDark = rgbColor(darkHex)
            val cLight = rgbColor(lightHex)
            val hy = h * 0.5f
            val pos = ArrayList<Vector3>(segs * 2 + 2)
            val col = ArrayList<Color4>(segs * 2 + 2)
            val uv = ArrayList<Vector2>(segs * 2 + 2)
            val idx = ArrayList<Int>(segs * 12)
            for (i in 0 until segs) {
                val a = (i.toFloat() / segs) * 2f * PI.toFloat()
                val cx = cos(a) * r; val cz = sin(a) * r
                pos += Vector3(cx, -hy, cz); col += cDark; uv += Vector2(0.5f, 0.5f)
                pos += Vector3(cx, hy, cz); col += cLight; uv += Vector2(0.5f, 0.5f)
            }
            val cBot = pos.size; pos += Vector3(0f, -hy, 0f); col += cDark; uv += Vector2(0.5f, 0.5f)
            val cTop = pos.size; pos += Vector3(0f, hy, 0f); col += cLight; uv += Vector2(0.5f, 0.5f)
            for (i in 0 until segs) {
                val n = (i + 1) % segs
                val b0 = i * 2; val t0 = b0 + 1; val b1 = n * 2; val t1 = b1 + 1
                idx += b0; idx += t1; idx += b1; idx += b0; idx += t0; idx += t1
                idx += cBot; idx += b0; idx += b1
                idx += cTop; idx += t1; idx += t0
            }
            return PreparedMeshData(MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col), BoundingBox(Vector3.ZERO, Vector3(r, hy, r)))
        }

        internal fun buildConeX(len: Float, baseR: Float, darkHex: Int, lightHex: Int, segs: Int = 12, pointRight: Boolean = false): PreparedMeshData {
            val s = if (pointRight) 1f else -1f
            val cDark = rgbColor(darkHex)
            val cLight = rgbColor(lightHex)
            val pos = ArrayList<Vector3>(segs + 2)
            val col = ArrayList<Color4>(segs + 2)
            val uv = ArrayList<Vector2>(segs + 2)
            val idx = ArrayList<Int>(segs * 6)
            pos += Vector3(s * len, 0f, 0f); col += cDark; uv += Vector2(0.5f, 0.5f)
            pos += Vector3(0f, 0f, 0f); col += cLight; uv += Vector2(0.5f, 0.5f)
            for (i in 0 until segs) {
                val a = (i.toFloat() / segs) * 2f * PI.toFloat()
                pos += Vector3(0f, cos(a) * baseR, sin(a) * baseR)
                col += if (cos(a) > 0f) cLight else cDark
                uv += Vector2(0.5f, 0.5f)
            }
            for (i in 0 until segs) {
                val n = (i + 1) % segs
                if (pointRight) {
                    idx += 0; idx += 2 + i; idx += 2 + n
                    idx += 1; idx += 2 + n; idx += 2 + i
                } else {
                    idx += 0; idx += 2 + n; idx += 2 + i
                    idx += 1; idx += 2 + i; idx += 2 + n
                }
            }
            return PreparedMeshData(MeshModel(positions = pos, triangleIndices = idx, normals = null, uv0 = uv, colors = col), BoundingBox(Vector3(s * len * 0.5f, 0f, 0f), Vector3(len * 0.5f, baseR, baseR)))
        }
    }
}