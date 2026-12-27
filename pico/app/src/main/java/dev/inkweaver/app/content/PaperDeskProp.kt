package dev.inkweaver.app.content

import android.util.Log
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.ResourceLoadingException
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.CollisionComponent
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

internal enum class DeskTouch { SEAL, SHEET }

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
    /** The bar at the head of the sheet, and the rest of its frame: apart, for the sheet comes and goes. */
    private val head = group("InkDeskHead")
    private val frame = group("InkDeskFrame")
    private val roll = group("InkDeskRoll")
    private val blanks = ArrayList<Entity>()
    private val done = ArrayList<Entity>()
    private val seal = group("InkDeskSeal")
    private val cover = group("InkDeskSkip")
    private val shapes = ArrayList<ShapeResource>()
    private var physics: PhysicsMaterialResource? = null
    private var smallScroll: Shared? = null
    private var tie: Shared? = null

    private class Shared(val mesh: MeshResource, val material: UnlitMaterial)

    private fun group(name: String) = Entity().apply { setName(name) }.also { root.addChild(it) }

    fun attachTo(addEntity: (Entity) -> Unit) {
        val w = ContractToWorldTransform.PAPER_PANEL_WIDTH_M
        val h = ContractToWorldTransform.PAPER_PANEL_HEIGHT_M
        val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD

        // Subtle dark walnut backing tray behind the sheet for thickness and cast edge.
        val tray = buildBox(w * 0.514f, h * 0.512f, 0.008f, 0x24170f, 0x3b271a)
        addPart("ScrollTrayBack", tray, Vector3(0f, 0f, -0.018f), parent = frame)

        // Round rosewood top & bottom scroll rods wrapped cleanly along the paper edges, with turned end knobs.
        val rodHalfW = w * 0.522f
        val rodTopY = h * 0.506f
        val rodBotY = -h * 0.506f
        val rodZ = 0.006f
        addPart("ScrollRodTop", buildCylinderX(rodHalfW, 0.016f, 0x2e1b11, 0x6b452d, segs = 20), Vector3(0f, rodTopY, rodZ), parent = head)
        addPart("ScrollRodBot", buildCylinderX(rodHalfW, 0.017f, 0x29180f, 0x603e28, segs = 20), Vector3(0f, rodBotY, rodZ), parent = frame)
        for ((tag, y) in listOf("Top" to rodTopY, "Bot" to rodBotY)) {
            val on = if (tag == "Top") head else frame
            addPart("ScrollKnob${tag}L", buildKnobX(sign = -1f, baseR = 0.015f), Vector3(-rodHalfW, y, rodZ), parent = on)
            addPart("ScrollKnob${tag}R", buildKnobX(sign = 1f, baseR = 0.015f), Vector3(rodHalfW, y, rodZ), parent = on)
        }

        // Solid walnut writing ledge directly under the bottom rod so inkstone, rest, and brush all sit on wood.
        val shelfTopY = rodBotY - 0.017f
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

        addTable(w, c.y)
        addScrolls(rodHalfW)
        addSeal()
        addTouch(w, h)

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

    private fun addScrolls(rodHalfW: Float) {
        val r = DeskLayout.ROLL_R
        // The scroll in flight is as long as the sheet is wide; it shrinks on its way to the desk.
        addPart("RollPaper", buildCylinderX(rodHalfW, r, 0xb9ac92, 0xf0e6d2, segs = 16), Vector3.ZERO, parent = roll)
        addPart("RollKnobL", buildKnobX(sign = -1f, baseR = 0.015f), Vector3(-rodHalfW, 0f, 0f), parent = roll)
        addPart("RollKnobR", buildKnobX(sign = 1f, baseR = 0.015f), Vector3(rodHalfW, 0f, 0f), parent = roll)
        smallScroll = shared("SmallScroll", buildCylinderX(rodHalfW, r, 0xb9ac92, 0xf0e6d2, segs = 12))
        tie = shared("ScrollTie", buildCylinderX(0.05f, r * 1.08f, 0x7a2419, 0xb33626, segs = 12))
        for (i in 0 until DeskLayout.BLANKS) blanks += scroll(DeskLayout.blankSlot(i), tied = false)
    }

    private fun addSeal() {
        addPart("SealStone", buildBox(0.022f, 0.024f, 0.022f, 0x6f6a5e, 0xc9c1ab), Vector3(0f, 0.030f, 0f), parent = seal)
        addPart("SealFoot", buildBox(0.0225f, 0.004f, 0.0225f, 0x8a2a1d, 0xb33626), Vector3(0f, 0.004f, 0f), parent = seal)
        addPart("SealKnob", buildDiscY(0.013f, 0.022f, 0x6f6a5e, 0xc9c1ab, segs = 14), Vector3(0f, 0.065f, 0f), parent = seal)
        placeSeal(taken = false)
    }

    /** What a hand can reach: the seal, and the whole sheet while a scroll is under way. */
    private fun addTouch(w: Float, h: Float) {
        val material = try {
            PhysicsMaterialResource(0f, 0f, 0f)
        } catch (e: ResourceLoadingException) {
            Log.w("InkweaverFreeInk", "desk touch skipped: PhysicsMaterialResource failed")
            return
        }
        physics = material
        fun reach(on: Entity, size: Vector3, at: Vector3) {
            val shape = ShapeResource.createBox(size).also { shapes += it }
            val target = Entity().apply {
                setName(on.getName())
                components[CollisionComponent::class.java] = CollisionComponent(listOf(shape), material)
                components[InteractableComponent::class.java] = InteractableComponent()
            }
            PaintedBatchRenderer.setTransform(target, pos = at)
            on.addChild(target)
        }
        reach(seal, Vector3(0.08f, 0.11f, 0.08f), Vector3(0f, 0.045f, 0f))
        reach(cover, Vector3(w, h, 0.02f), Vector3.ZERO)
        cover.enabled = false
    }

    private fun shared(name: String, data: PreparedMeshData): Shared {
        val mesh = PaintedBatchRenderer.uploadMesh(data, "inkweaver_desk_$name").also { meshes += it }
        return Shared(mesh, solid().also { materials += it })
    }

    private fun scroll(at: RollPose, tied: Boolean): Entity {
        val one = group("InkDeskScroll")
        for (part in listOfNotNull(smallScroll, tie.takeIf { tied })) {
            val entity = ModelEntity(part.mesh, part.material).apply {
                setName("InkDeskScrollPart")
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrder, 95)
                components[ModelComponent::class.java]?.isVisible = visibleNow
            }
            one.addChild(entity)
            entities += entity
        }
        place(one, at)
        return one
    }

    private fun place(entity: Entity, at: RollPose) = PaintedBatchRenderer.setTransform(
        entity, pos = Vector3(at.x, at.y, at.z), eulerDeg = EulerAngles(0f, 90f * at.along, 0f),
        scale = Vector3(at.length, 1f, 1f),
    )

    private fun placeSeal(taken: Boolean) = PaintedBatchRenderer.setTransform(
        seal, pos = Vector3(DeskLayout.SEAL_X, DeskLayout.LEDGE_TOP + if (taken) 0.06f else 0f, DeskLayout.SEAL_Z),
    )

    /** The desk as it is at this moment of [step], with the scroll in flight at [pose]. */
    fun show(step: DeskStep, pose: RollPose?, finished: Int, sealTaken: Boolean) {
        val open = step == DeskStep.OPEN || step == DeskStep.STAMPED
        frame.enabled = open
        head.enabled = open || (pose != null && pose.open >= 0f)
        roll.enabled = pose != null
        pose?.let { place(roll, it) }
        // The top one of the blank pile is the one that rises.
        blanks.lastOrNull()?.enabled = step != DeskStep.OPENING
        if (done.size < finished) {
            while (done.size < finished) done += scroll(DeskLayout.finishedSlot(done.size, finished), tied = true)
            done.forEachIndexed { i, one -> place(one, DeskLayout.finishedSlot(i, finished)) }
        }
        placeSeal(sealTaken)
        cover.enabled = !open && visibleNow
    }

    /** The seal or the covered sheet, if [entity] is one of the desk's. */
    fun touched(entity: Entity?): DeskTouch? = when (entity?.getName()) {
        seal.getName() -> DeskTouch.SEAL
        cover.getName() -> DeskTouch.SHEET
        else -> null
    }

    fun setVisible(show: Boolean, opacity: Float = 1f) {
        val eff = if (show) opacity.coerceIn(0f, 1f) else 0f
        val vis = eff > 0.02f
        if (vis != visibleNow || vis) {
            visibleNow = vis
            for (e in entities) e.components[ModelComponent::class.java]?.isVisible = vis
            for (m in materials) m.setOpacity(eff)
            // Unseen, nothing of the desk takes a touch from the world.
            seal.enabled = vis
            if (!vis) cover.enabled = false
        }
    }

    fun release() {
        entities.forEach { it.destroy(true) }; entities.clear()
        materials.forEach { it.close() }; materials.clear()
        meshes.forEach { it.close() }; meshes.clear()
        shapes.forEach { it.close() }; shapes.clear()
        physics?.close(); physics = null
    }

    private fun solid() = PaintedBatchRenderer.makeMaterial(
        tex = null, sampler = null, blending = BlendingMode.TRANSPARENT,
        culling = MaterialCullingMode.BACK, depthWrite = true, opacity = 1f,
    )

    private fun addPart(name: String, data: PreparedMeshData, pos: Vector3, euler: EulerAngles = EulerAngles(0f, 0f, 0f), parent: Entity = root) {
        val mesh = PaintedBatchRenderer.uploadMesh(data, "inkweaver_desk_$name").also { meshes += it }
        val mat = solid().also { materials += it }
        val ent = ModelEntity(mesh, mat).apply {
            setName(name)
            components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(drawOrder, 95)
        }
        PaintedBatchRenderer.setTransform(ent, pos = pos, eulerDeg = euler)
        parent.addChild(ent)
        entities += ent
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